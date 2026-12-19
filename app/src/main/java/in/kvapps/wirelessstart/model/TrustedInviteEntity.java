package in.kvapps.wirelessstart.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.Embedded;
import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

import in.kvapps.wirelessstart.dto.TrustedInviteFirestoreDto;
import in.kvapps.wirelessstart.dto.VehicleInitialConfigDto;
import in.kvapps.wirelessstart.enums.AuthRole;

@Entity(
        tableName = "trusted_invites",
        indices = {
                @Index(value = {"vehicleId"}),
                @Index(value = {"role"})
        }
)
public class TrustedInviteEntity {

    @PrimaryKey
    @NonNull
    public String inviteId;

    @NonNull
    public String vehicleId;

    @NonNull
    public String macAddress;

    @NonNull
    public String vehicleName;

    @NonNull
    public String ownerUid;

    @NonNull
    public String ownerEmail;

    @NonNull
    public String friendEmail;

    public int slotId;

    @NonNull
    public String secretHex;

    @NonNull
    public String status; // PENDING, ACCEPTED, DECLINED

    @NonNull
    public String role;

    @Nullable
    @Embedded(prefix = "init_cfg_")
    public VehicleInitialConfigDto initialConfig;

    public TrustedInviteEntity(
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
            @NonNull String role,
            @Nullable VehicleInitialConfigDto initialConfig
    ) {
        this.inviteId = inviteId;
        this.vehicleId = vehicleId;
        this.macAddress = macAddress;
        this.vehicleName = vehicleName;
        this.ownerUid = ownerUid;
        this.ownerEmail = ownerEmail;
        this.friendEmail = friendEmail;
        this.slotId = slotId;
        this.secretHex = secretHex;
        this.status = status;
        this.role = role;
        this.initialConfig = initialConfig;
    }

    @NonNull
    public TrustedInviteFirestoreDto toDto() {
        return new TrustedInviteFirestoreDto(
                inviteId,
                vehicleId,
                macAddress,
                vehicleName,
                ownerUid,
                ownerEmail,
                friendEmail,
                slotId,
                secretHex,
                status,
                AuthRole.fromString(role),
                initialConfig
        );
    }

    @NonNull
    public static TrustedInviteEntity fromDto(@NonNull TrustedInviteFirestoreDto dto) {
        return new TrustedInviteEntity(
                dto.inviteId(),
                dto.vehicleId(),
                dto.macAddress(),
                dto.vehicleName(),
                dto.ownerUid(),
                dto.ownerEmail(),
                dto.friendEmail(),
                dto.slotId(),
                dto.secretHex(),
                dto.status(),
                dto.role().getLabel(),
                dto.initialConfig()
        );
    }
}