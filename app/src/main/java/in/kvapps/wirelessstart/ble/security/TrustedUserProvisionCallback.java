package in.kvapps.wirelessstart.ble.security;

import androidx.annotation.NonNull;

public interface TrustedUserProvisionCallback {
    void onProvisioned(@NonNull ProvisionedSlotResult slotResult);

    void onError(@NonNull String reason);
}