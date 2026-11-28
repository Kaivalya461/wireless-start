package in.kvapps.wirelessstart.ble.security;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public class ProvisionedSlotResult {
    public static final String PREFIX_SLOT_PROVISIONED = "SLOT_PROVISIONED:";
    public static final String ERR_ALREADY_CLAIMED     = "ERR:ALREADY_CLAIMED";
    public static final int SECRET_LEN                 = 32;

    private final int slotId;
    private final int role;
    private final byte[] secret;

    public ProvisionedSlotResult(int slotId, int role, @NonNull byte[] secret) {
        this.slotId = slotId;
        this.role = role;
        this.secret = Arrays.copyOf(secret, secret.length);
    }

    public int getSlotId() {
        return slotId;
    }

    public int getRole() {
        return role;
    }

    @NonNull
    public byte[] getSecret() {
        return Arrays.copyOf(secret, secret.length);
    }

    @NonNull
    public String getSecretHex() {
        StringBuilder sb = new StringBuilder(secret.length * 2);
        for (byte b : secret) {
            sb.append(String.format("%02x", b & 0xFF));
        }
        return sb.toString();
    }

    @Nullable
    public static ProvisionedSlotResult parseNotification(@Nullable byte[] data) {
        if (data == null) return null;
        byte[] prefixBytes = PREFIX_SLOT_PROVISIONED.getBytes(StandardCharsets.US_ASCII);
        int expectedLen = prefixBytes.length + 1 + 1 + SECRET_LEN; // 17 + 1 + 1 + 32 = 51
        if (data.length < expectedLen) {
            android.util.Log.w("ProvisionedSlotResult", "Short notification len=" + data.length + " expected=" + expectedLen);
            return null;
        }

        for (int i = 0; i < prefixBytes.length; i++) {
            if (data[i] != prefixBytes[i]) return null;
        }

        int slotId = data[prefixBytes.length] & 0xFF;
        int role = data[prefixBytes.length + 1] & 0xFF;
        byte[] secret = Arrays.copyOfRange(data, prefixBytes.length + 2, prefixBytes.length + 2 + SECRET_LEN);
        return new ProvisionedSlotResult(slotId, role, secret);
    }
}