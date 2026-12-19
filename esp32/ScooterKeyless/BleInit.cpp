#include "BleInit.h"

BleInitHandles bleInitStack(const char *deviceName,
                            NimBLEServerCallbacks *serverCallbacks,
                            NimBLECharacteristicCallbacks *mainCharCallbacks) {
    BleInitHandles handles;
    const char *safeName = (deviceName != nullptr && deviceName[0] != '\0')
                           ? deviceName
                           : "ScooterKeyless";

    NimBLEDevice::init(safeName);
    NimBLEDevice::setMTU(247);
    NimBLEDevice::setPower(9);

    handles.server = NimBLEDevice::createServer();
    if (handles.server != nullptr && serverCallbacks != nullptr) {
        handles.server->setCallbacks(serverCallbacks);
    }

    handles.service = (handles.server != nullptr)
                      ? handles.server->createService(BLE_SERVICE_UUID)
                      : nullptr;

    if (handles.service != nullptr) {
        handles.mainChar = handles.service->createCharacteristic(
            BLE_CHARACTERISTIC_UUID,
            NIMBLE_PROPERTY::WRITE  |
            NIMBLE_PROPERTY::WRITE_NR |
            NIMBLE_PROPERTY::READ   |
            NIMBLE_PROPERTY::NOTIFY
        );
        if (handles.mainChar != nullptr && mainCharCallbacks != nullptr) {
            handles.mainChar->setCallbacks(mainCharCallbacks);
        }

        handles.slotChar = handles.service->createCharacteristic(
            BLE_SLOT_CHARACTERISTIC_UUID,
            NIMBLE_PROPERTY::READ |
            NIMBLE_PROPERTY::NOTIFY
        );

        handles.ackChar = handles.service->createCharacteristic(
            BLE_ACK_CHARACTERISTIC_UUID,
            NIMBLE_PROPERTY::READ |
            NIMBLE_PROPERTY::NOTIFY
        );

        handles.hmacAuthChar = handles.service->createCharacteristic(
            BLE_HMAC_AUTH_CHARACTERISTIC_UUID,
            NIMBLE_PROPERTY::READ |
            NIMBLE_PROPERTY::NOTIFY
        );

        handles.service->start();
    }

    NimBLEAdvertising *pAdvertising = NimBLEDevice::getAdvertising();
    if (pAdvertising != nullptr) {
        pAdvertising->setName(safeName);
        pAdvertising->addServiceUUID(BLE_SERVICE_UUID);
        pAdvertising->enableScanResponse(true);
        pAdvertising->setPreferredParams(0x06, 0x12);
        pAdvertising->setMinInterval(BLE_FAST_MIN_INTERVAL);
        pAdvertising->setMaxInterval(BLE_FAST_MAX_INTERVAL);
        pAdvertising->start();
    }

    if (Serial) {
        Serial.println(">>> NimBLE Initialized & Advertising Started.");
    }

    return handles;
}

void bleApplyAdvertisingInterval(const char *deviceName,
                                 unsigned long minInterval,
                                 unsigned long maxInterval,
                                 bool restartAdvertising) {
    NimBLEAdvertising *pAdvertising = NimBLEDevice::getAdvertising();
    if (pAdvertising == nullptr) return;

    if (restartAdvertising) {
        NimBLEDevice::stopAdvertising();
    }

    if (deviceName != nullptr && deviceName[0] != '\0') {
        NimBLEDevice::setDeviceName(deviceName);
        pAdvertising->setName(deviceName);
    }

    pAdvertising->setMinInterval(minInterval);
    pAdvertising->setMaxInterval(maxInterval);

    if (restartAdvertising) {
        pAdvertising->start();
    }
}