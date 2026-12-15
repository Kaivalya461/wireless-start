package in.kvapps.wirelessstart.dto;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import in.kvapps.wirelessstart.enums.AuthRole;

public record TrustedInviteFirestoreDto(
        @NonNull String inviteId,
        @NonNull String vehicleId,
        @NonNull String macAddress,
        @NonNull String vehicleName,
        @NonNull String ownerUid,
        @NonNull String ownerEmail,
        @NonNull String friendEmail,
        int slotId,
        @NonNull String secretHex,
        @NonNull String status,
        @NonNull AuthRole role,
        @Nullable VehicleInitialConfigDto initialConfig
) {
    // JavaBean-style getters so Firestore .set(invite) serializes every field
    public String getInviteId() { return inviteId; }
    public String getVehicleId() { return vehicleId; }
    public String getMacAddress() { return macAddress; }
    public String getVehicleName() { return vehicleName; }
    public String getOwnerUid() { return ownerUid; }
    public String getOwnerEmail() { return ownerEmail; }
    public String getFriendEmail() { return friendEmail; }
    public int getSlotId() { return slotId; }
    public String getSecretHex() { return secretHex; }
    public String getStatus() { return status; }
    public String getRole() { return role.name(); }
    public VehicleInitialConfigDto getInitialConfig() { return initialConfig; }
}