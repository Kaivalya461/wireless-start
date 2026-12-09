package in.kvapps.wirelessstart.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public class VehicleAccessWithUser {
    @NonNull public String vehicleId;
    @NonNull public String userEmail;
    @Nullable public String displayName;
    @Nullable public String subtitle;
    public int slotId;
    @Nullable public String status; // OWNER, TRUSTED, REVOKED
    public long updatedAt;
}
