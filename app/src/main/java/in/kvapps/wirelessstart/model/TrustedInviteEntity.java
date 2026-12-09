package in.kvapps.wirelessstart.model;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

import in.kvapps.wirelessstart.dto.TrustedInvite;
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
    public String status;
    @NonNull
    public String role;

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
            @NonNull String role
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
    }

    @NonNull
    public TrustedInvite toDto() {
        return new TrustedInvite(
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
                AuthRole.fromString(role)
        );
    }

    @NonNull
    public static TrustedInviteEntity fromDto(@NonNull TrustedInvite dto) {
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
                dto.role().getLabel()
        );
    }
}