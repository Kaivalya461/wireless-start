# Firestore Architecture

This document describes how `WirelessStartFirestoreHelper` and `VehicleCloudSync` structure user accounts, vehicles, access slots, and trusted invites in Cloud Firestore.

## Collection Hierarchy

```text
wirelessStartUsers/{uid}                     # Firebase Auth UID (document ID)
  ├── uid                                    # string
  ├── email                                  # string
  ├── displayName                            # string (derived from email if missing/blank)
  ├── role                                   # string (AuthRole.OWNER.name() for all created entries, user level access is maintained in wirelessStartVehicles/{mac}/slots)
  ├── status                                 # string ("ACTIVE" on initial creation)
  └── createdAt                              # int64 (epoch ms)

wirelessStartVehicles/{mac}                  # Normalized MAC address (document ID)
  ├── macAddress                             # string
  ├── name                                   # string
  ├── ownerUid                               # string
  ├── ownerEmail                             # string (nullable)
  ├── memberUids                             # array<string>
  ├── updatedAt                              # int64 (epoch ms)
  ├── settings                               # map (VehicleSettingsFirestoreDto)
  │     ├── connectRssiThreshold             # int64
  │     ├── controlType                      # string
  │     ├── disconnectRssiThreshold          # int64
  │     ├── powerSwitchEnabled               # boolean
  │     ├── startEngineEnabled               # boolean
  │     ├── startPulseDuration               # int64
  │     ├── stopEngineEnabled                # boolean
  │     ├── stopPulseDuration                # int64
  │     └── supportsAck                      # boolean
  ├── slots                                  # array (empty on vehicle doc; slots live in subcollection)
  └── slots/{uid}                            # Subcollection keyed by Firebase Auth UID
        ├── slotId                           # int64
        ├── role                             # string
        ├── secretHex                        # string
        ├── email                            # string (optional)
        └── updatedAt                        # int64

wirelessStartTrustedInvites/{inviteId}       # Built via AccountUtils.buildInviteId(mac, friendEmail)
  ├── inviteId                               # string
  ├── vehicleId                              # string
  ├── macAddress                             # string
  ├── vehicleName                            # string
  ├── ownerUid                               # string
  ├── ownerEmail                             # string
  ├── friendEmail                            # string
  ├── slotId                                 # int64
  ├── secretHex                              # string
  ├── status                                 # string
  ├── role                                   # string (AuthRole)
  └── initialConfig                          # map (VehicleInitialConfigDto)
```

---

# V5.x Account Access workflows (Uses hmac based security):
```
1. Owner Claim
    - User scans for nearby vehicles (BLE) and selects one.
    - 10sec Unauthenticated connection is made between android app and firmware.
    - CLAIM_OWNER message is sent to firmware
    - Firmware check if unclaimed and return PROVISIONED_SLOT(with a 15sec un-claim owner logic which is disarmed if a GET_CONFIG is arrived within this time window) or ERR:ALREADY_CLAIMED
    - Android responds
        - PROVISIONED_SLOT -> Displays a Confirm Claim button with a 15sec timer shown to user.
        - ERR:ALREADY_CLAIMED -> Displays a respective Error Message.
    - Confirm Claim button -> Sends a GET_CONFIG message which will disarm the un-claim owner logic.
    - Closing cases
        - Success: a Tick icon is display along with the vehicle name. No button displayed in the bottom sheet, forcing the user to close the scan_vehicle_bottom_sheet on their own.
        - 15sec Timeout expired: a X icon is displayed with a message, "Failed to claim the vehicle within allowed 15sec window. Please try again". No button displayed to the user, forcing the user to close the scan_vehicle_bottom_sheet and try from start.
2. Cloud Restore
 - Owned Vehicles
 - Trusted Vehicles
 - Trusted Invites (only for Invitee)
3. Add Trusted User
4. Revoke Trusted-User(only for Vehicle Owner)
```
