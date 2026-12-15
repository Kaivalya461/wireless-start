package in.kvapps.wirelessstart.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Ignore;
import androidx.room.Index;

@Entity(
        tableName = "vehicle_access",
        primaryKeys = {"vehicleId", "userEmail"},
        foreignKeys = {
                @ForeignKey(
                        entity = Vehicle.class,
                        parentColumns = "id",
                        childColumns = "vehicleId",
                        onDelete = ForeignKey.CASCADE
                ),
                @ForeignKey(
                        entity = AccountAccessEntity.class,
                        parentColumns = "email",
                        childColumns = "userEmail",
                        onDelete = ForeignKey.CASCADE
                )
        },
        indices = {
                @Index("vehicleId"),
                @Index("userEmail")
        }
)
public class VehicleAccessEntity {

    @NonNull
    private String vehicleId;

    @NonNull
    private String userEmail;

    private String subtitle;
    private int slotId;
    private String status; // Currently not used.
    private String hmacSecret;
    private long updatedAt;
    @Nullable
    private String ownerEmail;
    private String role; // OWNER, TRUSTED, REVOKED

    public VehicleAccessEntity(@NonNull String vehicleId,
                               @NonNull String userEmail,
                               String subtitle,
                               int slotId,
                               String status,
                               String hmacSecret,
                               long updatedAt,
                               @Nullable String ownerEmail,
                               String role) {
        this.vehicleId = vehicleId;
        this.userEmail = userEmail;
        this.subtitle = subtitle;
        this.slotId = slotId;
        this.status = status;
        this.hmacSecret = hmacSecret;
        this.updatedAt = updatedAt;
        this.ownerEmail = ownerEmail;
        this.role = role;
    }

    @NonNull
    public String getVehicleId() {
        return vehicleId;
    }

    public void setVehicleId(@NonNull String vehicleId) {
        this.vehicleId = vehicleId;
    }

    @NonNull
    public String getUserEmail() {
        return userEmail;
    }

    public void setUserEmail(@NonNull String userEmail) {
        this.userEmail = userEmail;
    }

    public String getSubtitle() {
        return subtitle;
    }

    public void setSubtitle(String subtitle) {
        this.subtitle = subtitle;
    }

    public int getSlotId() {
        return slotId;
    }

    public void setSlotId(int slotId) {
        this.slotId = slotId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getHmacSecret() {
        return hmacSecret;
    }

    public void setHmacSecret(String hmacSecret) {
        this.hmacSecret = hmacSecret;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(long updatedAt) {
        this.updatedAt = updatedAt;
    }

    @Nullable
    public String getOwnerEmail() {
        return ownerEmail;
    }

    public void setOwnerEmail(@Nullable String ownerEmail) {
        this.ownerEmail = ownerEmail;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    @Override
    @NonNull
    public String toString() {
        return "VehicleAccessEntity{" +
                "vehicleId='" + vehicleId + '\'' +
                ", userEmail='" + userEmail + '\'' +
                ", subtitle='" + subtitle + '\'' +
                ", slotId=" + slotId +
                ", status='" + status + '\'' +
                ", hmacSecret=" + (hmacSecret != null ? "[REDACTED]" : null) +
                ", updatedAt=" + updatedAt +
                ", ownerEmail='" + ownerEmail + '\'' +
                ", role='" + role + '\'' +
                '}';
    }
}