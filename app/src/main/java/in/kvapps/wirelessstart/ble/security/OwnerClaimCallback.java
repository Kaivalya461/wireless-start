package in.kvapps.wirelessstart.ble.security;

import androidx.annotation.NonNull;

public interface OwnerClaimCallback {
    void onClaimed(@NonNull ProvisionedSlotResult slotResult);
    void onAlreadyClaimed();
    void onError(@NonNull String reason);
}
