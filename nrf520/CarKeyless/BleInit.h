#ifndef BLE_INIT_H
#define BLE_INIT_H

#include <bluefruit.h>
#include <Arduino.h>

// UUIDs mapped for Adafruit Bluefruit format
#define SERVICE_UUID                  "4fafc201-1fb5-459e-8fcc-c5c9c331914b"
#define CHARACTERISTIC_UUID           "beb5483e-36e1-4688-b7f5-ea07361b26a8"
#define SLOT_CHARACTERISTIC_UUID      "beb5483e-36e1-4688-b7f5-ea07361b26a9"
#define ACK_CHARACTERISTIC_UUID       "beb5483e-36e1-4688-b7f5-ea07361b26aa"
#define HMAC_AUTH_CHARACTERISTIC_UUID "beb5483e-36e1-4688-b7f5-ea07361b26ab"

// Shared BLE service and characteristic instances
extern BLEService scooterService;
extern BLECharacteristic customCharacteristic;
extern BLECharacteristic slotCharacteristic;
extern BLECharacteristic ackCharacteristic;
extern BLECharacteristic hmacAuthChar;

// Shared BLE connection state
extern bool bleConnected;
extern uint16_t currentConnHandle;

// Shared power-relay-off-on-disconnect state
extern bool pendingPowerRelayOff;
extern unsigned long powerRelayOffTriggerTime;
extern const unsigned long POWER_RELAY_OFF_DELAY_MS;
extern const unsigned long DEFAULT_LOCK_PULSE_MS;

void initBle();
void restartBleAdvertisingWithName(const char* name);

#endif