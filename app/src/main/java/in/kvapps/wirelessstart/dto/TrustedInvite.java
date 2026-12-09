package in.kvapps.wirelessstart.dto;

import androidx.annotation.NonNull;

import in.kvapps.wirelessstart.enums.AuthRole;

public record TrustedInvite(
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
        @NonNull AuthRole role
) {}