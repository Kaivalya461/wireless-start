#pragma once

#include <Arduino.h>
#include <NimBLEDevice.h>

#define BLE_SERVICE_UUID                  "4fafc201-1fb5-459e-8fcc-c5c9c331914b"
#define BLE_CHARACTERISTIC_UUID           "beb5483e-36e1-4688-b7f5-ea07361b26a8"
#define BLE_SLOT_CHARACTERISTIC_UUID      "beb5483e-36e1-4688-b7f5-ea07361b26a9"
#define BLE_ACK_CHARACTERISTIC_UUID       "beb5483e-36e1-4688-b7f5-ea07361b26aa"
#define BLE_HMAC_AUTH_CHARACTERISTIC_UUID "beb5483e-36e1-4688-b7f5-ea07361b26ab"

static const unsigned long BLE_FAST_MIN_INTERVAL = 200; // 125ms (0.625ms units)
static const unsigned long BLE_FAST_MAX_INTERVAL = 400; // 250ms (0.625ms units)
static const unsigned long BLE_ECO_MIN_INTERVAL  = 1200; // 750ms (0.625ms units)
static const unsigned long BLE_ECO_MAX_INTERVAL  = 1600; // 1000ms (0.625ms units)

struct BleInitHandles {
    NimBLEServer *server = nullptr;
    NimBLEService *service = nullptr;
    NimBLECharacteristic *mainChar = nullptr;
    NimBLECharacteristic *slotChar = nullptr;
    NimBLECharacteristic *ackChar = nullptr;
    NimBLECharacteristic *hmacAuthChar = nullptr;
};

BleInitHandles bleInitStack(const char *deviceName,
                            NimBLEServerCallbacks *serverCallbacks,
                            NimBLECharacteristicCallbacks *mainCharCallbacks);

void bleApplyAdvertisingInterval(const char *deviceName,
                                 unsigned long minInterval,
                                 unsigned long maxInterval,
                                 bool restartAdvertising);