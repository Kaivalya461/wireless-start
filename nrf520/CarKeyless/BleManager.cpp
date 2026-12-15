#include "BleManager.h"
#include "AuthManager.h"
#include <bluefruit.h>
#include "Relay.h"
#include "ConfigManager.h"
#include <time.h>
#include <string.h>
#include "BatteryManager.h"

// UUIDs mapped for Adafruit Bluefruit format
#define SERVICE_UUID        "4fafc201-1fb5-459e-8fcc-c5c9c331914b"
#define CHARACTERISTIC_UUID "beb5483e-36e1-4688-b7f5-ea07361b26a8"

const unsigned long DEFAULT_UNLOCK_PULSE_MS = 500;
const unsigned long DEFAULT_LOCK_PULSE_MS   = 500;

static const uint8_t CMD_ADD_TRUSTED_USER = 0x21;
static const uint8_t CMD_REVOKE_SLOT      = 0x22;
static const uint8_t CMD_GET_ALL_SLOTS    = 0x23;

static const uint8_t ACK_STATUS_SUCCESS     = 0x00;
static const uint8_t ACK_STATUS_FAILED      = 0x81;
static const uint8_t ACK_STATUS_AUTH_FAILED = 0x82;
static const uint8_t ACK_STATUS_SLOTS_FULL  = 0x83;
static const uint8_t ACK_STATUS_UNAUTHORIZED    = 0x84;
static const uint8_t ACK_STATUS_UNAUTHENTICATED = 0x85;

// BLE Service and Characteristic
BLEService scooterService(SERVICE_UUID);
BLECharacteristic customCharacteristic(CHARACTERISTIC_UUID);

bool bleConnected = false;
static uint16_t currentConnHandle = BLE_CONN_HANDLE_INVALID;

// Unauthenticated connection timeout (10 seconds)
static bool unauthDisconnectArmed = false;
static unsigned long unauthConnectTime = 0;
static const unsigned long UNAUTH_TIMEOUT_MS = 10000UL;

// First-boot CLAIM_OWNER confirmation window (must receive GET_CONFIG)
static bool pendingOwnerClaimConfirm = false;
static unsigned long ownerClaimDeadlineMs = 0;
static const unsigned long CLAIM_GET_CONFIG_TIMEOUT_MS = 15000UL;

// Config to Lock and set Power Relay OFF on ble disconnect
bool pendingPowerRelayOff = false;
unsigned long powerRelayOffTriggerTime = 0;
const unsigned long POWER_RELAY_OFF_DELAY_MS = 1200;

// Forward declarations
void handleIncomingCommand(const uint8_t* data, size_t length);
void transmitPowerStateToApp();

String getStoredDeviceName() {
    return String(currentConfig.deviceName);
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
    bool shouldDisconnect = bleConnected && (hdl != BLE_CONN_HANDLE_INVALID);

    if (Serial) {
        Serial.print(">>> CLAIM_OWNER reset (");
        Serial.print(reason);
        Serial.println("). Device is unclaimed again.");
    }

    if (shouldDisconnect) {
        Bluefruit.disconnect(hdl);
    }
}

// --- Auth & Provisioning Wire Responses ---

static void sendAuthChallenge() {
    if (!bleConnected) return;

    uint8_t nonce[NONCE_LEN];
    if (!authGenerateChallenge(nonce)) {
        if (Serial) Serial.println(">>> RNG pool low; failed to generate challenge nonce.");
        return;
    }

    const char prefix[] = "AUTH_CHALLENGE:";
    const size_t prefixLen = sizeof(prefix) - 1;
    uint8_t pkt[prefixLen + NONCE_LEN];
    memcpy(pkt, prefix, prefixLen);
    memcpy(pkt + prefixLen, nonce, NONCE_LEN);
    memset(nonce, 0, NONCE_LEN);

    customCharacteristic.notify(pkt, sizeof(pkt));
    if (Serial) Serial.println(">>> Sent AUTH_CHALLENGE nonce");
}

static void sendAuthResult(bool ok) {
    if (!bleConnected) return;
    const char* msg = ok ? "AUTH_OK" : "AUTH_FAIL";
    customCharacteristic.notify((const uint8_t*)msg, strlen(msg));
    if (Serial) {
        Serial.print(">>> Sent ");
        Serial.println(msg);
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

    customCharacteristic.notify(pkt, sizeof(pkt));
}

static void sendAllSlots() {
    if (!bleConnected) return;

    // Sends slotId and role only for every slot index (never secret keys)
    for (uint8_t i = 0; i < MAX_AUTH_SLOTS; i++) {
        const AuthSlot& slot = currentConfig.authSlots[i];
        uint8_t slotId = (slot.slotId != 0) ? slot.slotId : (uint8_t)(i + 1);
        uint8_t role   = slot.active ? slot.role : slot.role; // AUTH_ROLE_OWNER/TRUSTED when active, AUTH_ROLE_REVOKED or AUTH_ROLE_NONE when inactive

        String entry = "SLOT:" + String(slotId) + "," + String(role);
        customCharacteristic.notify((const uint8_t*)entry.c_str(), entry.length());
        delay(15);
    }
}

void sendAppAck(uint8_t cmdId, uint8_t seqId, uint8_t status) {
    if (!bleConnected || seqId == 0) return;
    bool isErrorStatus = (status == ACK_STATUS_FAILED
                          || status == ACK_STATUS_AUTH_FAILED
                          || status == ACK_STATUS_SLOTS_FULL);
    if (!isErrorStatus && !authIsAuthenticated()) return;

    uint8_t ackPayload[3] = { cmdId, seqId, status };
    customCharacteristic.notify(ackPayload, sizeof(ackPayload));

    if (Serial) {
        Serial.print("Sent ACK -> Cmd: 0x"); Serial.print(cmdId, HEX);
        Serial.print(" | Seq: "); Serial.print(seqId);
        Serial.print(" | Status: 0x"); Serial.println(status, HEX);
    }
}

void characteristic_write_callback(uint16_t conn_hdl, BLECharacteristic* chr, uint8_t* data, uint16_t length) {
    if (conn_hdl != BLE_CONN_HANDLE_INVALID) {
        currentConnHandle = conn_hdl;
    }
    handleIncomingCommand(data, length);
}

void transmitConfigToApp() {
    if (!bleConnected) return;

    // Format properties neatly as text/JSON payload so app can parse easily:
    // Format: CONF:Name,UnlockEn(0/1),LockEn(0/1),BattEn(0/1),PowerEn(0/1),SupportsAck(0/1)
    String configPayload = "CONF:" + String(currentConfig.deviceName) + "," +
                           String(currentConfig.isUnlockEnabled ? 1 : 0) + "," +
                           String(currentConfig.isLockEnabled ? 1 : 0) + "," +
                           String(currentConfig.liveBatteryVoltageEnabled ? 1 : 0) + "," +
                           String(currentConfig.isPowerSwitchEnabled ? 1 : 0) + "," +
                           String(currentConfig.ackNotificationsEnabled ? 1 : 0);

    customCharacteristic.notify((const uint8_t*)configPayload.c_str(), configPayload.length());

    if (Serial) {
        Serial.print("Transmitted Config to App: ");
        Serial.println(configPayload);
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

// 4. First-Boot Owner Claim: allowed ONLY when 0 active slots exist in flash
static bool handleClaimOwner() {
    if (authCountActiveSlots() != 0) {
        const char* err = "ERR:ALREADY_CLAIMED";
        customCharacteristic.notify((const uint8_t*)err, strlen(err));
        return false;
    }

    AuthSlot provisioned;
    memset(&provisioned, 0, sizeof(provisioned));
    if (!authClaimOwner(&provisioned)) {
        const char* err = "ERR:SLOT_ALLOC";
        customCharacteristic.notify((const uint8_t*)err, strlen(err));
        return false;
    }

    sendSlotProvisioned(&provisioned);
    memset(&provisioned, 0, sizeof(provisioned));
    armOwnerClaimConfirmTimeout();
    return true;
}

/// handleIncomingCommand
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

    // 1c. Plain-text GET_CONFIG (without [cmdId, seqId] framing)
    const char getCfgText[] = "GET_CONFIG";
    const size_t getCfgLen = sizeof(getCfgText) - 1;
    if (length == getCfgLen && memcmp(data, getCfgText, getCfgLen) == 0) {
        disarmOwnerClaimConfirmTimeout();
        transmitConfigToApp(); // works with unauthenticated
        return;
    }

    // Require structured ACK-tracked packet format: [cmdId (0x01..0x30), seqId, ...payload]
    if (length < 2 || data[0] < 0x01 || data[0] > 0x30) {
        if (Serial) Serial.println(">>> Rejected malformed or unframed packet.");
        return;
    }

    uint8_t cmdId = data[0];
    uint8_t seqId = data[1];

    // Extract command string payload based on packet type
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
        // No need to send AckStatus in case of CLAIM_OWNER, handleClaimOwner sends it's own notification
        // sendAppAck(cmdId, seqId, claimed ? ACK_STATUS_SUCCESS : ACK_STATUS_AUTH_FAILED);
        return;
    }

    // 3. Gate all authenticated/owner commands behind authentication
    if (!authIsAuthenticated()) {
        if (Serial) Serial.println(">>> Rejected unauthenticated command.");
        const char* err = "ERR:UNAUTHENTICATED";
        customCharacteristic.notify((const uint8_t*)err, strlen(err));
        sendAppAck(cmdId, seqId, ACK_STATUS_AUTH_FAILED); // Should send UNAUTHENTICATED instead of AUTH_FAILED
        return;
    }

    if (Serial) {
        Serial.print("Received Command [CmdID: 0x"); Serial.print(cmdId, HEX);
        Serial.print("] "); Serial.print(command);
        Serial.print(" [SeqId: "); Serial.print(seqId); Serial.println("]");
    }

    bool executionSuccess = true;
    uint8_t ackStatus = ACK_STATUS_SUCCESS;

/// Vehicle Control Commands
    switch (cmdId) {
        case 0x01: // UNLOCK
            if (!currentConfig.isUnlockEnabled) {
                executionSuccess = false;
            } else {
                unsigned long duration = DEFAULT_UNLOCK_PULSE_MS;
                if (command.startsWith("UNLOCK:")) {
                    duration = getValidatedDuration(command.substring(7).toInt());
                }
                setRelayState(POWER_RELAY_PIN, true);
                transmitPowerStateToApp();
                delay(50);
                requestRelayPulse(UNLOCK_RELAY_PIN, duration);
                delay(duration + 50);
            }
            break;

        case 0x02: // LOCK
            if (!currentConfig.isLockEnabled) {
                executionSuccess = false;
            } else {
                unsigned long duration = DEFAULT_LOCK_PULSE_MS;
                if (command.startsWith("LOCK:")) {
                    duration = getValidatedDuration(command.substring(5).toInt());
                }
                setRelayState(POWER_RELAY_PIN, true);
                transmitPowerStateToApp();
                delay(50);
                requestRelayPulse(LOCK_RELAY_PIN, duration);
                delay(duration + 100);
                setRelayState(POWER_RELAY_PIN, false);
                transmitPowerStateToApp();
            }
            break;

        case 0x03: // POWER_STATE
            if (command.equals("PWR:ON")) {
                setRelayState(POWER_RELAY_PIN, true);
                transmitPowerStateToApp();
            } else if (command.equals("PWR:OFF")) {
                setRelayState(POWER_RELAY_PIN, false);
                transmitPowerStateToApp();
            } else {
                executionSuccess = false;
            }
            break;

        case 0x10: // TIME SYNC
            if (command.startsWith("TIME:")) {
                unsigned long epoch = command.substring(5).toInt();
                setenv("TZ", "IST-5:30", 1);
                tzset();
                syncTime(epoch);
            } else {
                executionSuccess = false;
            }
            break;

        case 0x14: // GET CONFIG
            if (command.equals("GET_CONFIG")) {
                disarmOwnerClaimConfirmTimeout();
                transmitConfigToApp();
            } else {
                executionSuccess = false;
            }
            break;

        case 0x16: // GET_PWR_STATE
            if (command.equals("GET_PWR_STATE")) {
                transmitPowerStateToApp();
            } else {
                executionSuccess = false;
            }
            break;

        case CMD_ADD_TRUSTED_USER: // 0x21
            if (!authIsOwner()) {
                const char* err = "ERR:UNAUTHORIZED";
                customCharacteristic.notify((const uint8_t*)err, strlen(err));
                executionSuccess = false;
                ackStatus = ACK_STATUS_AUTH_FAILED;
            } else {
                AuthSlot provisioned;
                memset(&provisioned, 0, sizeof(provisioned));
                bool ok = authAddTrustedUser(&provisioned);
                if (ok) {
                    sendSlotProvisioned(&provisioned);
                } else {
                    const char* err = "ERR:NO_FREE_SLOT";
                    customCharacteristic.notify((const uint8_t*)err, strlen(err));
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
                const char* err = "ERR:UNAUTHORIZED";
                customCharacteristic.notify((const uint8_t*)err, strlen(err));
                executionSuccess = false;
                ackStatus = ACK_STATUS_AUTH_FAILED;
            } else {
                uint8_t slotId = 0;
                if (length >= 3) {
                    slotId = (data[2] >= '1' && data[2] <= MAX_AUTH_SLOTS) ? (uint8_t)(data[2] - '0') : data[2];
                }
                if (Serial) {
                    Serial.print(">>> Revoke request len="); Serial.print(length);
                    Serial.print(" slotId="); Serial.println(slotId);
                }
                bool ok = (slotId > 0 && slotId <= MAX_AUTH_SLOTS && authRevokeSlot(slotId));
                if (ok) {
                    String resp = "SLOT_REVOKED:" + String(slotId);
                    customCharacteristic.notify((const uint8_t*)resp.c_str(), resp.length());
                } else {
                    const char* err = "ERR:SLOT_NOT_FOUND";
                    customCharacteristic.notify((const uint8_t*)err, strlen(err));
                    executionSuccess = false;
                }
            }
            break;

        case CMD_GET_ALL_SLOTS: // 0x23
            if (!authIsOwner()) {
                const char* err = "ERR:UNAUTHORIZED";
                customCharacteristic.notify((const uint8_t*)err, strlen(err));
                executionSuccess = false;
                ackStatus = ACK_STATUS_AUTH_FAILED;
            } else {
                sendAllSlots();
            }
            break;

        default:
            executionSuccess = false;
            break;
    }

    if (cmdId != 0x14 && cmdId != 0x16) {
        if (!executionSuccess && ackStatus == ACK_STATUS_SUCCESS) {
            ackStatus = ACK_STATUS_FAILED;
        }
        sendAppAck(cmdId, seqId, ackStatus);
    }
}

void connect_callback(uint16_t conn_handle) {
    BLEConnection* conn = Bluefruit.Connection(conn_handle);

    currentConnHandle = conn_handle;
    bleConnected = true;
    disarmOwnerClaimConfirmTimeout();
    authResetSession();
    pendingPowerRelayOff = false;

    unauthConnectTime = millis();
    unauthDisconnectArmed = true;

    if (Serial) Serial.println(">>> App Connected! Waiting for AUTH_REQ (10s auth window)...");
}

void disconnect_callback(uint16_t conn_handle, uint8_t reason) {
    bool wasPowerOn = (digitalRead(POWER_RELAY_PIN) != LOW);

    resetUnconfirmedOwnerClaim("BLE disconnected");
    bleConnected = false;
    currentConnHandle = BLE_CONN_HANDLE_INVALID;
    unauthDisconnectArmed = false;
    authResetSession();

    if (wasPowerOn) {
        requestRelayPulse(LOCK_RELAY_PIN, DEFAULT_LOCK_PULSE_MS);
        pendingPowerRelayOff = true;
        powerRelayOffTriggerTime = millis();
        if (Serial) {
            Serial.println(">>> Power was ON on disconnect; LOCK triggered. Power relay will turn OFF in 1.2s...");
        }
    } else if (Serial) {
        Serial.println(">>> Power already OFF on disconnect; skipping LOCK sequence.");
    }
}

void initBle() {
    Bluefruit.configPrphBandwidth(BANDWIDTH_MAX);
    Bluefruit.configPrphConn(247, BLE_GAP_EVENT_LENGTH_DEFAULT, BLE_GATTS_HVN_TX_QUEUE_SIZE_DEFAULT, BLE_GATTC_WRITE_CMD_TX_QUEUE_SIZE_DEFAULT);
    Bluefruit.begin();
    Bluefruit.setTxPower(4);

    // --- POWER OPTIMIZATION: Disable the automatic connection/status LED ---
    Bluefruit.autoConnLed(false);

    String savedDeviceName = getStoredDeviceName();
    Bluefruit.setName(savedDeviceName.c_str());

    Bluefruit.Periph.setConnectCallback(connect_callback);
    Bluefruit.Periph.setDisconnectCallback(disconnect_callback);

    scooterService.begin();

    customCharacteristic.setProperties(CHR_PROPS_READ | CHR_PROPS_WRITE | CHR_PROPS_WRITE_WO_RESP | CHR_PROPS_NOTIFY);
    customCharacteristic.setPermission(SECMODE_OPEN, SECMODE_OPEN);
    customCharacteristic.setMaxLen(247);
    customCharacteristic.setWriteCallback(characteristic_write_callback);
    customCharacteristic.begin();

    Bluefruit.Advertising.addFlags(BLE_GAP_ADV_FLAGS_LE_ONLY_GENERAL_DISC_MODE);
    Bluefruit.Advertising.addTxPower();
    Bluefruit.Advertising.addService(scooterService);
    Bluefruit.ScanResponse.addName();

    Bluefruit.Advertising.restartOnDisconnect(true);
    Bluefruit.Advertising.setInterval(160, 320); // 100ms - 200ms interval
    Bluefruit.Advertising.setFastTimeout(30);
    Bluefruit.Advertising.start(0);

    if (Serial) {
        Serial.print(">>> Ultra-Low Power BLE Initialized: ");
        Serial.println(savedDeviceName);
    }
}

bool isBleClientConnected() {
    return bleConnected;
}

bool isBleClientAuthenticated() {
    return bleConnected && authIsAuthenticated();
}

void updateBleAdvertisingState() {
    // Handled automatically via async Bluefruit callbacks
}

void transmitBatteryTelemetry(uint16_t mvPayload) {
    if (!bleConnected || !authIsAuthenticated()) return;
    if (!currentConfig.liveBatteryVoltageEnabled) return;

    uint8_t payloadBuffer[2];
    payloadBuffer[0] = (mvPayload >> 8) & 0xFF; // High Byte
    payloadBuffer[1] = mvPayload & 0xFF;        // Low Byte

    customCharacteristic.notify(payloadBuffer, 2);
}

void setDeviceName(String newName) {
    newName.toCharArray(currentConfig.deviceName, sizeof(currentConfig.deviceName));
    saveConfig(); // Save permanently to flash

    // --- Instantly update BLE advertising name live ---
    Bluefruit.setName(currentConfig.deviceName);

    // Optional: Restart advertising so nearby phones see the new name immediately
    if (Bluefruit.Advertising.isRunning()) {
        Bluefruit.Advertising.stop();
        Bluefruit.Advertising.start(0);
    }

    if (Serial) {
        Serial.print(">>> Device Name updated live & saved to flash: ");
        Serial.println(currentConfig.deviceName);
    }
}

// Helper function to transmit current power state back to the app
void transmitPowerStateToApp() {
    if (!bleConnected || !authIsAuthenticated()) return;

    // Read the actual physical state of the power relay pin
    bool currentPowerState = digitalRead(POWER_RELAY_PIN);

    // Format: PWR_STATUS:ON or PWR_STATUS:OFF
    String powerPayload = "PWR_STATUS:" + String(currentPowerState ? "ON" : "OFF");

    customCharacteristic.notify((const uint8_t*)powerPayload.c_str(), powerPayload.length());

    if (Serial) {
        Serial.print("Transmitted Power State to App: ");
        Serial.println(powerPayload);
    }
}

void updateAuthTimeout() {
    if (bleConnected && unauthDisconnectArmed && !authIsAuthenticated() &&
        (millis() - unauthConnectTime >= UNAUTH_TIMEOUT_MS)) {
        unauthDisconnectArmed = false;
        uint16_t hdl = currentConnHandle;

        if (Serial) {
            Serial.println(">>> Unauthenticated client timed out after 10s. Disconnecting...");
        }

        if (hdl != BLE_CONN_HANDLE_INVALID) {
            Bluefruit.disconnect(hdl);
        }
    }
}

void updateOwnerClaimTimeout() {
    if (pendingOwnerClaimConfirm && (long)(millis() - ownerClaimDeadlineMs) >= 0) {
        resetUnconfirmedOwnerClaim("GET_CONFIG timeout");
        if (bleConnected) {
            const char* msg = "ERR:CLAIM_TIMEOUT";
            customCharacteristic.notify((const uint8_t*)msg, strlen(msg));
        }
    }
}

void updateOnDisconnect() {
    updateAuthTimeout();
    updateOwnerClaimTimeout();

    if (pendingPowerRelayOff && (millis() - powerRelayOffTriggerTime >= POWER_RELAY_OFF_DELAY_MS)) {
        pendingPowerRelayOff = false;

        // Safely cut power after the lock pulse has completely finished
        setRelayState(POWER_RELAY_PIN, false);
        transmitPowerStateToApp();

        if (Serial) {
            Serial.println(">>> Safety Shutdown Complete: Power relay turned OFF.");
        }
    }
}