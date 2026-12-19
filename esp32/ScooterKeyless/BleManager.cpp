// ESP32 ScooterKeyless BleManager.cpp
#include "BleManager.h"
#include "BleInit.h"
#include "AuthManager.h"
#include <NimBLEDevice.h>
#include "ConfigManager.h"
#include "Relay.h"
#include "Battery.h"
#include <time.h>
#include <string.h>

const unsigned long DEFAULT_START_PULSE_MS = 1700;
const unsigned long DEFAULT_STOP_PULSE_MS  = 1700;

static const uint8_t CMD_ADD_TRUSTED_USER = 0x21;
static const uint8_t CMD_REVOKE_SLOT      = 0x22;
static const uint8_t CMD_GET_ALL_SLOTS    = 0x23;
static const uint8_t CMD_RESET_ALL_SLOTS  = 0x24;

static const uint8_t ACK_STATUS_SUCCESS     = 0x00;
static const uint8_t ACK_STATUS_FAILED      = 0x81;
static const uint8_t ACK_STATUS_AUTH_FAILED = 0x82;
static const uint8_t ACK_STATUS_SLOTS_FULL  = 0x83;
static const uint8_t ACK_STATUS_UNAUTHORIZED  = 0x84;
static const uint8_t ACK_STATUS_UNAUTHENTICATED  = 0x85;

NimBLECharacteristic *pCharacteristic = nullptr;
NimBLECharacteristic *pSlotCharacteristic = nullptr;
NimBLECharacteristic *pAckCharacteristic = nullptr;
NimBLECharacteristic *pHmacAuthChar = nullptr;
bool bleConnected = false;

// Save server pointer at module scope so timeout logic can disconnect the peer
static NimBLEServer *pServer = nullptr;
static uint16_t currentConnHandle = BLE_HS_CONN_HANDLE_NONE;

// Unauthenticated connection timeout (10 seconds)
static bool unauthDisconnectArmed = false;
static unsigned long unauthConnectTime = 0;
static const unsigned long UNAUTH_TIMEOUT_MS = 10000UL;

// First-boot CLAIM_OWNER confirmation window (must receive GET_CONFIG)
static bool pendingOwnerClaimConfirm = false;
static unsigned long ownerClaimDeadlineMs = 0;
static const unsigned long CLAIM_GET_CONFIG_TIMEOUT_MS = 15000UL;

// Non-blocking slot notification queue state
struct QueuedSlotPayload {
    uint8_t slotId;
    uint8_t role;
    char text[24];
    size_t len;
};

static QueuedSlotPayload slotQueue[MAX_AUTH_SLOTS];
static uint8_t slotQueueHead = 0;
static uint8_t slotQueueTail = 0;
static uint8_t slotQueueCount = 0;
static unsigned long lastSlotNotifyMs = 0;
static const unsigned long SLOT_SEND_INTERVAL_MS = 40UL;

// Eco Mode tracking variables encapsulated inside BleManager
static unsigned long disconnectionTime = 0;
static bool isFastAdvertising = true;
const unsigned long ECO_MODE_DELAY_MS = 70UL * 60UL * 1000UL; // 70 minutes
const unsigned long FAST_BLE_MIN_INTERVAL = BLE_FAST_MIN_INTERVAL;
const unsigned long FAST_BLE_MAX_INTERVAL = BLE_FAST_MAX_INTERVAL;

// Forward declarations
void handleIncomingCommand(const uint8_t* data, size_t length);
void sendAppAck(uint8_t cmdId, uint8_t seqId, uint8_t status);
void transmitConfigToApp();
static void updateAuthTimeout();
static void updateOwnerClaimTimeout();
static void updateSlotNotificationQueue();

static uint16_t getCccdSubValue(NimBLECharacteristic* chr) {
    if (chr == nullptr) return 0;
    NimBLEDescriptor* pCccd = chr->getDescriptorByUUID("2902");
    if (pCccd == nullptr) return 0;
    NimBLEAttValue val = pCccd->getValue();
    if (val.length() >= 2) {
        return (uint16_t)val[0] | ((uint16_t)val[1] << 8);
    }
    if (val.length() == 1) {
        return (uint16_t)val[0];
    }
    return 0;
}

static void notifyCharacteristic(NimBLECharacteristic* chr, const uint8_t* buf, size_t len, const char* name) {
    if (!bleConnected || chr == nullptr || buf == nullptr || len == 0) {
        return;
    }

    chr->setValue(buf, len);
    if (!chr->notify()) {
        if (Serial) {
            Serial.print(">>> WARNING: ");
            Serial.print(name);
            Serial.println(" notify() failed or CCCD disabled.");
        }
    }
}

static void notifyBytes(const uint8_t* buf, size_t len) {
    notifyCharacteristic(pCharacteristic, buf, len, "pCharacteristic");
}

static void notifyText(const char* str) {
    if (str == nullptr) return;
    notifyBytes((const uint8_t*)str, strlen(str));
}

static void notifySlotPayload(const uint8_t* data, size_t len) {
    notifyCharacteristic(pSlotCharacteristic, data, len, "pSlotCharacteristic");
}

static void notifyAuthPayload(const uint8_t* data, size_t len) {
    notifyCharacteristic(pHmacAuthChar, data, len, "pHmacAuthChar");
}

static void clearSlotQueue() {
    slotQueueHead = 0;
    slotQueueTail = 0;
    slotQueueCount = 0;
}

static void enqueueSlotPayload(uint8_t slotId, uint8_t role, const char* payload) {
    if (payload == nullptr || slotQueueCount >= MAX_AUTH_SLOTS) return;

    size_t len = strlen(payload);
    if (len >= sizeof(slotQueue[0].text)) {
        len = sizeof(slotQueue[0].text) - 1;
    }

    QueuedSlotPayload& item = slotQueue[slotQueueTail];
    item.slotId = slotId;
    item.role = role;
    memcpy(item.text, payload, len);
    item.text[len] = '\0';
    item.len = len;

    slotQueueTail = (uint8_t)((slotQueueTail + 1) % MAX_AUTH_SLOTS);
    slotQueueCount++;
}

static void updateSlotNotificationQueue() {
    if (!bleConnected || slotQueueCount == 0) {
        if (!bleConnected && slotQueueCount > 0) {
            clearSlotQueue();
        }
        return;
    }

    unsigned long now = millis();
    if ((unsigned long)(now - lastSlotNotifyMs) < SLOT_SEND_INTERVAL_MS) {
        return;
    }

    QueuedSlotPayload item = slotQueue[slotQueueHead];
    slotQueueHead = (uint8_t)((slotQueueHead + 1) % MAX_AUTH_SLOTS);
    slotQueueCount--;
    lastSlotNotifyMs = now;

    notifySlotPayload((const uint8_t*)item.text, item.len);
}

static void disarmUnauthTimeout() {
    unauthDisconnectArmed = false;
}

static void armOwnerClaimConfirmTimeout() {
    pendingOwnerClaimConfirm = true;
    ownerClaimDeadlineMs = millis() + CLAIM_GET_CONFIG_TIMEOUT_MS;
}

static void disarmOwnerClaimConfirmTimeout() {
    pendingOwnerClaimConfirm = false;
}

static void resetUnconfirmedOwnerClaim(const char* reason) {
    if (!pendingOwnerClaimConfirm) return;
    pendingOwnerClaimConfirm = false;
    authRollbackPendingClaim();

    uint16_t hdl = currentConnHandle;
    bool shouldDisconnect = bleConnected && (pServer != nullptr) && (hdl != BLE_HS_CONN_HANDLE_NONE);

    if (Serial) {
        Serial.print(">>> CLAIM_OWNER reset (");
        Serial.print(reason);
        Serial.println("). Device is unclaimed again.");
    }

    if (shouldDisconnect) {
        pServer->disconnect(hdl);
    }
}

// --- Auth & Provisioning Wire Responses ---

static void sendAuthChallenge() {
    if (!bleConnected) return;

    uint8_t nonce[NONCE_LEN];
    if (!authGenerateChallenge(nonce)) {
        if (Serial) Serial.println(">>> Failed to generate challenge nonce.");
        return;
    }

    const char prefix[] = "AUTH_CHALLENGE:";
    const size_t prefixLen = sizeof(prefix) - 1;
    uint8_t pkt[prefixLen + NONCE_LEN];
    memcpy(pkt, prefix, prefixLen);
    memcpy(pkt + prefixLen, nonce, NONCE_LEN);
    memset(nonce, 0, NONCE_LEN);

    notifyAuthPayload(pkt, sizeof(pkt));
    memset(pkt, 0, sizeof(pkt));
    if (Serial) Serial.println(">>> Sent AUTH_CHALLENGE nonce on pHmacAuthChar");
}

static void sendAuthResult(bool ok) {
    if (!bleConnected) return;
    const char* msg = ok ? "AUTH_OK" : "AUTH_FAIL";
    notifyAuthPayload((const uint8_t*)msg, strlen(msg));
    if (Serial) {
        Serial.print(">>> Sent ");
        Serial.print(msg);
        Serial.println(" on pHmacAuthChar");
    }
}

static void sendSlotProvisioned(const AuthSlot* slot) {
    if (!bleConnected || slot == nullptr) return;

    const char prefix[] = "SLOT_PROVISIONED:";
    const size_t prefixLen = sizeof(prefix) - 1;
    uint8_t pkt[prefixLen + 1 + 1 + HMAC_KEY_LEN];

    memcpy(pkt, prefix, prefixLen);
    pkt[prefixLen] = slot->slotId;
    pkt[prefixLen + 1] = slot->role;
    memcpy(pkt + prefixLen + 2, slot->secret, HMAC_KEY_LEN);

    notifySlotPayload(pkt, sizeof(pkt));
    memset(pkt, 0, sizeof(pkt));

    if (Serial) {
        Serial.print(">>> Sent SLOT_PROVISIONED -> SlotID: ");
        Serial.print(slot->slotId);
        Serial.print(" | Role: ");
        Serial.println(slot->role);
    }
}

static void sendAllSlots() {
    if (!bleConnected) return;

    clearSlotQueue();

    // Queues slotId and role only for every slot index (never secret keys)
    for (uint8_t i = 0; i < MAX_AUTH_SLOTS; i++) {
        const AuthSlot& slot = currentConfig.authSlots[i];
        uint8_t slotId = (slot.slotId != 0) ? slot.slotId : (uint8_t)(i + 1);
        uint8_t role   = slot.role;

        char entry[24];
        snprintf(entry, sizeof(entry), "SLOT:%u,%u", (unsigned)slotId, (unsigned)role);
        enqueueSlotPayload(slotId, role, entry);
    }

    // Trigger first notification immediately if interval has elapsed
    lastSlotNotifyMs = millis() - SLOT_SEND_INTERVAL_MS;
    updateSlotNotificationQueue();
}

void sendAppAck(uint8_t cmdId, uint8_t seqId, uint8_t status) {
    if (!bleConnected || seqId == 0) return;

    bool isErrorStatus = (status == ACK_STATUS_FAILED
                          || status == ACK_STATUS_AUTH_FAILED
                          || status == ACK_STATUS_SLOTS_FULL
                          || status == ACK_STATUS_UNAUTHORIZED
                          || status == ACK_STATUS_UNAUTHENTICATED);
    if (!isErrorStatus && !authIsAuthenticated()) return;

    uint8_t ackPayload[3] = { cmdId, seqId, status };
    notifyCharacteristic(pAckCharacteristic, ackPayload, sizeof(ackPayload), "pAckCharacteristic");

    if (Serial) {
        Serial.print("Sent ACK -> Cmd: 0x"); Serial.print(cmdId, HEX);
        Serial.print(" | Seq: "); Serial.print(seqId);
        Serial.print(" | Status: 0x"); Serial.println(status, HEX);
    }
}

// --- Workflow Handlers ---

// 1. Challenge-Response: [ "AUTH_RESP:" (10B), slotId (1B), hmac[32] (32B) ] = 43 bytes
static void handleAuthResponse(const uint8_t* data, size_t length) {
    const char prefix[] = "AUTH_RESP:";
    const size_t prefixLen = sizeof(prefix) - 1;
    const size_t expectedLen = prefixLen + 1 + HMAC_TAG_LEN;

    if (length != expectedLen || memcmp(data, prefix, prefixLen) != 0) {
        authResetSession();
        sendAuthResult(false);
        return;
    }

    uint8_t slotId = data[prefixLen];
    const uint8_t* providedMac = data + prefixLen + 1;

    bool ok = authVerifyResponse(slotId, providedMac);
    if (ok) {
        disarmUnauthTimeout();
    }
    sendAuthResult(ok);
}

// 4. First-Boot Owner Claim: allowed ONLY when 0 active slots exist in NVS
static bool handleClaimOwner() {
    if (authCountActiveSlots() != 0) {
        notifyText("ERR:ALREADY_CLAIMED");
        return false;
    }

    AuthSlot provisioned;
    memset(&provisioned, 0, sizeof(provisioned));
    if (!authClaimOwner(&provisioned)) {
        notifyText("ERR:SLOT_ALLOC");
        return false;
    }

    sendSlotProvisioned(&provisioned);
    memset(&provisioned, 0, sizeof(provisioned));
    armOwnerClaimConfirmTimeout();
    return true;
}

class MyServerCallbacks: public NimBLEServerCallbacks {
    void onConnect(NimBLEServer* server, NimBLEConnInfo& connInfo) override {
        pServer = server;
        currentConnHandle = connInfo.getConnHandle();
        bleConnected = true;
        clearSlotQueue();
        disarmOwnerClaimConfirmTimeout();
        authResetSession();

        unauthConnectTime = millis();
        unauthDisconnectArmed = true;

        Serial.println(">>> App Connected! 10s auth window armed; restoring Fast BLE Advertising.");

        disconnectionTime = millis();
        isFastAdvertising = true;

        bleApplyAdvertisingInterval(nullptr, FAST_BLE_MIN_INTERVAL, FAST_BLE_MAX_INTERVAL, false);
    }

    void onDisconnect(NimBLEServer* server, NimBLEConnInfo& connInfo, int reason) override {
        resetUnconfirmedOwnerClaim("BLE disconnected");
        clearSlotQueue();
        bleConnected = false;
        currentConnHandle = BLE_HS_CONN_HANDLE_NONE;
        unauthDisconnectArmed = false;
        authResetSession();

        Serial.println(">>> App Disconnected! Restarting with Fast BLE Advertising...");

        disconnectionTime = millis();
        isFastAdvertising = true;

        bleApplyAdvertisingInterval(nullptr, FAST_BLE_MIN_INTERVAL, FAST_BLE_MAX_INTERVAL, true);
    }

    void onMTUChange(uint16_t MTU, NimBLEConnInfo& connInfo) override {
        if (Serial) {
            Serial.print(">>> Negotiated BLE MTU: ");
            Serial.print(MTU);
            Serial.print(" (connHandle: ");
            Serial.print(connInfo.getConnHandle());
            Serial.println(")");
        }
    }
};

class MyCallbacks: public NimBLECharacteristicCallbacks {
    void onWrite(NimBLECharacteristic *pCharacteristic, NimBLEConnInfo& connInfo) override {
        NimBLEAttValue rawValue = pCharacteristic->getValue();
        size_t valueLength = rawValue.length();
        if (valueLength == 0) return;

        const uint8_t* data = rawValue.data();
        handleIncomingCommand(data, valueLength);
    }
};

void transmitConfigToApp() {
    if (!bleConnected) return;

    // Format: CONF:Name,StartEn(0/1),StopEn(0/1),BattEn(0/1),PowerEn(0/1),SupportsAck(0/1)
    String configPayload = "CONF:" + String(currentConfig.deviceName) + "," +
                           (currentConfig.isStartEnabled ? 1 : 0) + "," +
                           (currentConfig.isStopEnabled ? 1 : 0) + "," +
                           (currentConfig.liveBatteryVoltageEnabled ? 1 : 0) + "," +
                           (currentConfig.isPowerSwitchEnabled ? 1 : 0) + "," +
                           (currentConfig.ackNotificationsEnabled ? 1 : 0);

    notifyText(configPayload.c_str());

    if (Serial) {
        Serial.print("Transmitted Config to App: ");
        Serial.println(configPayload);
    }
}

void handleIncomingCommand(const uint8_t* data, size_t length) {
    if (!bleConnected || data == nullptr || length == 0) return;

    // 1. Challenge-Response Auth packet
    const char authPrefix[] = "AUTH_RESP:";
    const size_t authPrefixLen = sizeof(authPrefix) - 1;
    if (length >= authPrefixLen && memcmp(data, authPrefix, authPrefixLen) == 0) {
        handleAuthResponse(data, length);
        return;
    }

    // 1b. Explicit challenge request after CCCD notifications are enabled
    const char authReq[] = "AUTH_REQ";
    const size_t authReqLen = sizeof(authReq) - 1;
    if (length == authReqLen && memcmp(data, authReq, authReqLen) == 0) {
        if (Serial) Serial.println(">>> Received AUTH_REQ; re-issuing challenge...");
        sendAuthChallenge();
        return;
    }

    // Require structured ACK-tracked packet format: [cmdId (0x01..0x30), seqId, ...payload]
    if (length < 2 || data[0] < 0x01 || data[0] > 0x30) {
        if (Serial) Serial.println(">>> Rejected malformed or unframed packet.");
        return;
    }

    uint8_t cmdId = data[0];
    uint8_t seqId = data[1];

    String command = "";
    for (size_t i = 2; i < length; i++) {
        command += (char)data[i];
    }
    command.trim();

    // 2. First-boot owner claim (only succeeds when 0 slots exist)
    if (command.equals("CLAIM_OWNER")) {
        bool claimed = handleClaimOwner();
        if (claimed) {
            disarmUnauthTimeout();
        }
        return;
    }

    // 3. Gate all authenticated/owner commands behind authentication
    if (!authIsAuthenticated()) {
        if (Serial) Serial.println(">>> Rejected unauthenticated command.");
        sendAppAck(cmdId, seqId, ACK_STATUS_UNAUTHENTICATED);
        return;
    }

    if (Serial) {
        Serial.print("Received Command [CmdID: 0x"); Serial.print(cmdId, HEX);
        Serial.print("] "); Serial.print(command);
        Serial.print(" [SeqId: "); Serial.print(seqId); Serial.println("]");
    }

    bool executionSuccess = true;
    uint8_t ackStatus = ACK_STATUS_SUCCESS;

    switch (cmdId) {
        case 0x01: // START
            if (!currentConfig.isStartEnabled) {
                executionSuccess = false;
            } else {
                unsigned long duration = DEFAULT_START_PULSE_MS;
                if (command.startsWith("START:")) {
                    duration = getValidatedDuration(command.substring(6).toInt());
                }
                requestRelayPulse(START_RELAY_PIN, duration);
            }
            break;

        case 0x02: // STOP
            if (!currentConfig.isStopEnabled) {
                executionSuccess = false;
            } else {
                unsigned long duration = DEFAULT_STOP_PULSE_MS;
                if (command.startsWith("STOP:")) {
                    duration = getValidatedDuration(command.substring(5).toInt());
                }
                requestRelayPulse(STOP_RELAY_PIN, duration);
            }
            break;

        case 0x03: // POWER_STATE
            // Handle power state command if applicable
            break;

        case 0x10: // TIME_SYNC
            if (command.startsWith("TIME:")) {
                unsigned long epoch = command.substring(5).toInt();
                setenv("TZ", "IST-5:30", 1);
                tzset();
                syncTime(epoch);
            } else {
                executionSuccess = false;
            }
            break;

        case 0x11: // FAILSAFE_STATE
            if (command.equals("FAILSAFE:OFF")) {
                setStopFailSafeActive(false);
                Serial.println(">>> App Command: Fail-Safe Stop Relay DISABLED.");
            } else if (command.equals("FAILSAFE:ON")) {
                setStopFailSafeActive(true);
                Serial.println(">>> App Command: Fail-Safe Stop Relay ENABLED.");
            } else {
                executionSuccess = false;
            }
            break;

        case 0x12: // SCHEDULED_RUN
            if (length >= 6) { // 2 bytes header + 4 bytes epoch
                uint32_t epoch = ((uint32_t)data[2] << 24) |
                                 ((uint32_t)data[3] << 16) |
                                 ((uint32_t)data[4] << 8)  |
                                 (uint32_t)data[5];
                setScheduledTaskEpoch(epoch);
            } else {
                executionSuccess = false;
            }
            break;

        case 0x13: // GET_ENGINE_SCHEDULE
            if (command.equals("GET_ENG_SCH")) {
                transmitEngineScheduleTime(getScheduledTaskEpoch());
            } else {
                executionSuccess = false;
            }
            break;

        case 0x14: // GET_CONFIG
            if (command.equals("GET_CONFIG")) {
                disarmOwnerClaimConfirmTimeout();
                transmitConfigToApp();
            } else {
                executionSuccess = false;
            }
            break;

        case 0x16: // GET_PWR_STATE
            // Handle get power state command if applicable
            executionSuccess = false;
            break;

        case 0x17: // TELEMETRY_STATE
            if (command.equals("TELEMETRY:OFF")) {
                setTelemetryActive(false);
                Serial.println(">>> App Command: Battery Telemetry Stream DISABLED.");
            } else if (command.equals("TELEMETRY:ON")) {
                setTelemetryActive(true);
                Serial.println(">>> App Command: Battery Telemetry Stream ENABLED.");
            } else {
                executionSuccess = false;
            }
            break;

        case CMD_ADD_TRUSTED_USER: // 0x21
            if (!authIsOwner()) {
                executionSuccess = false;
                ackStatus = ACK_STATUS_UNAUTHORIZED;
            } else {
                AuthSlot provisioned;
                memset(&provisioned, 0, sizeof(provisioned));
                bool ok = authAddTrustedUser(&provisioned);
                if (ok) {
                    sendSlotProvisioned(&provisioned);
                } else {
                    executionSuccess = false;
                    ackStatus = (authCountActiveSlots() >= MAX_AUTH_SLOTS)
                                ? ACK_STATUS_SLOTS_FULL
                                : ACK_STATUS_FAILED;
                }
                memset(&provisioned, 0, sizeof(provisioned));
            }
            break;

        case CMD_REVOKE_SLOT: // 0x22
            if (!authIsOwner()) {
                executionSuccess = false;
                ackStatus = ACK_STATUS_UNAUTHORIZED;
            } else {
                uint8_t slotId = 0;
                if (length >= 3) {
                    slotId = (data[2] >= '1' && data[2] <= (uint8_t)('0' + MAX_AUTH_SLOTS))
                             ? (uint8_t)(data[2] - '0')
                             : data[2];
                }
                if (Serial) {
                    Serial.print(">>> Revoke request len="); Serial.print(length);
                    Serial.print(" slotId="); Serial.println(slotId);
                }
                bool ok = (slotId > 0 && slotId <= MAX_AUTH_SLOTS && authRevokeSlot(slotId));
                if (ok) {
                    String resp = "SLOT_REVOKED:" + String(slotId);
                    notifySlotPayload((const uint8_t*)resp.c_str(), resp.length());
                } else {
                    executionSuccess = false;
                }
            }
            break;

        case CMD_GET_ALL_SLOTS: // 0x23
            if (!authIsOwner()) {
                executionSuccess = false;
                ackStatus = ACK_STATUS_UNAUTHORIZED;
            } else {
                sendAllSlots();
            }
            break;

        case CMD_RESET_ALL_SLOTS: // 0x24
            if (!authIsOwner()) {
                executionSuccess = false;
                ackStatus = ACK_STATUS_UNAUTHORIZED;
            } else {
                bool ok = authResetAllSlots();
                if (ok) {
                    sendAppAck(cmdId, seqId, ackStatus); // Send Success Ack.
                    authResetSession();
                    delay(25);
                    uint16_t hdl = currentConnHandle;
                    if (bleConnected && pServer != nullptr && hdl != BLE_HS_CONN_HANDLE_NONE) {
                        pServer->disconnect(hdl);
                    }
                    return;
                } else {
                    executionSuccess = false;
                }
            }
            break;

        default:
            executionSuccess = false;
            break;
    }

    if (!executionSuccess && ackStatus == ACK_STATUS_SUCCESS) {
        ackStatus = ACK_STATUS_FAILED;
    }
    sendAppAck(cmdId, seqId, ackStatus);
}

void initBle() {
    static MyServerCallbacks serverCbs;
    static MyCallbacks charCbs;

    BleInitHandles handles = bleInitStack(currentConfig.deviceName, &serverCbs, &charCbs);
    pServer = handles.server;
    pCharacteristic = handles.mainChar;
    pSlotCharacteristic = handles.slotChar;
    pAckCharacteristic = handles.ackChar;
    pHmacAuthChar = handles.hmacAuthChar;

    disconnectionTime = millis();
    isFastAdvertising = true;
}

bool isBleClientConnected() {
    return bleConnected;
}

bool isBleClientAuthenticated() {
    return bleConnected && authIsAuthenticated();
}

unsigned long getDisconnectionTime() {
    return disconnectionTime;
}

void updateBleAdvertisingState() {
    updateAuthTimeout();
    updateOwnerClaimTimeout();
    updateSlotNotificationQueue();

    if (!bleConnected) {
        if (isFastAdvertising && (millis() - disconnectionTime > ECO_MODE_DELAY_MS)) {
            Serial.println(">>> Switching BLE Advertising to Eco Mode (Slow Interval) to save battery.");
            isFastAdvertising = false;
            bleApplyAdvertisingInterval(nullptr, BLE_ECO_MIN_INTERVAL, BLE_ECO_MAX_INTERVAL, true);
        }
    }
}

void transmitBatteryTelemetry(uint16_t mvPayload) {
    if (!bleConnected || !authIsAuthenticated()) return;
    if (!currentConfig.liveBatteryVoltageEnabled) return;

    uint8_t payloadBuffer[2];
    payloadBuffer[0] = (mvPayload >> 8) & 0xFF;
    payloadBuffer[1] = mvPayload & 0xFF;

    notifyBytes(payloadBuffer, sizeof(payloadBuffer));
}

void transmitEngineScheduleTime(unsigned long epochPayload) {
    if (!bleConnected || !authIsAuthenticated()) return;

    String response = "SCHED_IS:" + String(epochPayload);
    notifyText(response.c_str());

    Serial.print("Transmitted active schedule to phone: ");
    Serial.println(response);
}

void setDeviceName(String newName) {
    newName.toCharArray(currentConfig.deviceName, sizeof(currentConfig.deviceName));
    saveConfig();
    bleApplyAdvertisingInterval(
        currentConfig.deviceName,
        isFastAdvertising ? BLE_FAST_MIN_INTERVAL : BLE_ECO_MIN_INTERVAL,
        isFastAdvertising ? BLE_FAST_MAX_INTERVAL : BLE_ECO_MAX_INTERVAL,
        true
    );

    if (Serial) {
        Serial.print(">>> Device Name updated live & saved to NVS: ");
        Serial.println(currentConfig.deviceName);
    }
}

static void updateAuthTimeout() {
    if (bleConnected && unauthDisconnectArmed && !authIsAuthenticated() &&
        (millis() - unauthConnectTime >= UNAUTH_TIMEOUT_MS)) {
        unauthDisconnectArmed = false;
        uint16_t hdl = currentConnHandle;

        if (Serial) {
            Serial.println(">>> Unauthenticated client timed out after 10s. Disconnecting...");
        }

        if (pServer != nullptr && hdl != BLE_HS_CONN_HANDLE_NONE) {
            pServer->disconnect(hdl);
        }
    }
}

static void updateOwnerClaimTimeout() {
    if (pendingOwnerClaimConfirm && (long)(millis() - ownerClaimDeadlineMs) >= 0) {
        resetUnconfirmedOwnerClaim("GET_CONFIG timeout");
        if (bleConnected) {
            notifyText("ERR:CLAIM_TIMEOUT");
        }
    }
}