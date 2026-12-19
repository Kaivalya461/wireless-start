package in.kvapps.wirelessstart.ble.security;

import androidx.annotation.NonNull;

import in.kvapps.wirelessstart.dto.VehicleInitialConfigDto;

public interface OwnerClaimCallback {
    void onInitialConfigReceived(@NonNull VehicleInitialConfigDto vehicleInitialConfigDto,
                                 @NonNull ProvisionedSlotResult provisionedSlotResult);
    void onOwnerSlotProvisioned(@NonNull ProvisionedSlotResult slotResult);
    void onAlreadyClaimed();
    void onError(@NonNull String reason);
}
