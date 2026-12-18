#include "BleInit.h"
#include "AuthManager.h"
#include "ConfigManager.h"
#include "Relay.h"

// External hooks provided by BleManager.cpp
extern void characteristic_write_callback(uint16_t conn_hdl, BLECharacteristic* chr, uint8_t* data, uint16_t length);
extern void disarmOwnerClaimConfirmTimeout();
extern void resetUnconfirmedOwnerClaim(const char* reason);
extern void disarmUnauthTimeout();
extern void armUnauthTimeout();

BLEService scooterService(SERVICE_UUID);
BLECharacteristic customCharacteristic(CHARACTERISTIC_UUID);
BLECharacteristic slotCharacteristic(SLOT_CHARACTERISTIC_UUID);
BLECharacteristic ackCharacteristic(ACK_CHARACTERISTIC_UUID);
BLECharacteristic hmacAuthChar(HMAC_AUTH_CHARACTERISTIC_UUID);

bool bleConnected = false;
uint16_t currentConnHandle = BLE_CONN_HANDLE_INVALID;

bool pendingPowerRelayOff = false;
unsigned long powerRelayOffTriggerTime = 0;
const unsigned long POWER_RELAY_OFF_DELAY_MS = 1200;
const unsigned long DEFAULT_LOCK_PULSE_MS = 500;

static void connect_callback(uint16_t conn_handle) {
    currentConnHandle = conn_handle;
    bleConnected = true;
    disarmOwnerClaimConfirmTimeout();
    authResetSession();
    pendingPowerRelayOff = false;

    armUnauthTimeout();

    if (Serial) Serial.println(">>> App Connected! Waiting for AUTH_REQ (10s auth window)...");
}

static void disconnect_callback(uint16_t conn_handle, uint8_t reason) {
    (void)conn_handle;
    (void)reason;

    bool wasPowerOn = (digitalRead(POWER_RELAY_PIN) != LOW);

    resetUnconfirmedOwnerClaim("BLE disconnected");
    bleConnected = false;
    currentConnHandle = BLE_CONN_HANDLE_INVALID;
    disarmUnauthTimeout();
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

    const char* savedDeviceName = currentConfig.deviceName;
    Bluefruit.setName(savedDeviceName);

    Bluefruit.Periph.setConnectCallback(connect_callback);
    Bluefruit.Periph.setDisconnectCallback(disconnect_callback);

    scooterService.begin();

    customCharacteristic.setProperties(CHR_PROPS_READ | CHR_PROPS_WRITE | CHR_PROPS_WRITE_WO_RESP | CHR_PROPS_NOTIFY);
    customCharacteristic.setPermission(SECMODE_OPEN, SECMODE_OPEN);
    customCharacteristic.setMaxLen(247);
    customCharacteristic.setWriteCallback(characteristic_write_callback);
    customCharacteristic.begin();

    slotCharacteristic.setProperties(CHR_PROPS_READ | CHR_PROPS_NOTIFY);
    slotCharacteristic.setPermission(SECMODE_OPEN, SECMODE_OPEN);
    slotCharacteristic.setMaxLen(247);
    slotCharacteristic.begin();

    ackCharacteristic.setProperties(CHR_PROPS_READ | CHR_PROPS_NOTIFY);
    ackCharacteristic.setPermission(SECMODE_OPEN, SECMODE_OPEN);
    ackCharacteristic.setMaxLen(20);
    ackCharacteristic.begin();

    hmacAuthChar.setProperties(CHR_PROPS_READ | CHR_PROPS_NOTIFY);
    hmacAuthChar.setPermission(SECMODE_OPEN, SECMODE_OPEN);
    hmacAuthChar.setMaxLen(64);
    hmacAuthChar.begin();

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

void restartBleAdvertisingWithName(const char* name) {
    Bluefruit.setName(name);

    if (Bluefruit.Advertising.isRunning()) {
        Bluefruit.Advertising.stop();
        Bluefruit.Advertising.start(0);
    }
}