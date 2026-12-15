package in.kvapps.wirelessstart.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

import in.kvapps.wirelessstart.enums.AuthRole;
import in.kvapps.wirelessstart.enums.ItemKind;

public record VehicleAccessListItemProjection(@NonNull String vehicleName,
                                              @NonNull AuthRole role,
                                              @NonNull String ownerEmail,
                                              @NonNull ItemKind kind,
                                              @Nullable String vehicleId,
                                              @Nullable String inviteId,
                                              @Nullable String rawStatus,
                                              @Nullable String subtitle,
                                              boolean isActive,
                                              boolean initialConfigComplete) {

    /**
     * Primary key / display identifier for list diffing and lookup.
     */
    @NonNull
    public String getPrimaryKey() {
        return vehicleName;
    }

    public boolean isInvite() {
        return kind == ItemKind.INVITE;
    }

    @NonNull
    public static VehicleAccessListItemProjection fromVehicleAccess(
            @NonNull VehicleAccessEntity access,
            @NonNull String vehicleName,
            @NonNull String ownerEmail,
            boolean isActive,
            boolean initialConfigComplete
    ) {
        return new VehicleAccessListItemProjection(
                vehicleName,
                AuthRole.fromString(access.getRole()),
                ownerEmail,
                ItemKind.ACCESS,
                access.getVehicleId(),
                null,
                access.getRole(),
                access.getSubtitle(),
                isActive,
                initialConfigComplete
        );
    }

    @NonNull
    public static VehicleAccessListItemProjection fromTrustedInvite(
            @NonNull TrustedInviteEntity invite
    ) {
        AuthRole mappedRole = AuthRole.fromString(invite.status);
        if (mappedRole == AuthRole.UNKNOWN) {
            mappedRole = AuthRole.INVITED;
        }
        return new VehicleAccessListItemProjection(
                invite.vehicleName,
                mappedRole,
                invite.ownerEmail,
                ItemKind.INVITE,
                invite.vehicleId,
                invite.inviteId,
                invite.status,
                null,
                true,
                false
        );
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof VehicleAccessListItemProjection that)) return false;
        return isActive == that.isActive
                && initialConfigComplete == that.initialConfigComplete
                && Objects.equals(vehicleName, that.vehicleName)
                && role == that.role
                && Objects.equals(ownerEmail, that.ownerEmail)
                && kind == that.kind
                && Objects.equals(vehicleId, that.vehicleId)
                && Objects.equals(inviteId, that.inviteId)
                && Objects.equals(rawStatus, that.rawStatus)
                && Objects.equals(subtitle, that.subtitle);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                vehicleName,
                role,
                ownerEmail,
                kind,
                vehicleId,
                inviteId,
                rawStatus,
                subtitle,
                isActive,
                initialConfigComplete
        );
    }
}