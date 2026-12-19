package in.kvapps.wirelessstart.ble.security;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import in.kvapps.wirelessstart.enums.BleResponseCommand;

public class ProvisionedSlotResult {
    public static final String PREFIX_SLOT_PROVISIONED = BleResponseCommand.SLOT_PROVISIONED.getPrefix();
    public static final String ERR_ALREADY_CLAIMED     = BleResponseCommand.ERR_ALREADY_CLAIMED.getPrefix();
    public static final String ERR_SLOT_ALLOC     = BleResponseCommand.ERR_SLOT_ALLOC.getPrefix();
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
        if (data == null) {
            android.util.Log.d("ProvisionedSlotResult", "parseNotification: data is null");
            return null;
        }

        StringBuilder hex = new StringBuilder(data.length * 2);
        StringBuilder ascii = new StringBuilder(data.length);
        for (byte b : data) {
            int v = b & 0xFF;
            hex.append(String.format("%02x", v));
            ascii.append((v >= 32 && v < 127) ? (char) v : '.');
        }
        android.util.Log.d("ProvisionedSlotResult",
                "RX len=" + data.length + " ascii=\"" + ascii + "\" hex=" + hex);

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

    @NonNull
    public static byte[] decodeHexOrUtf8(@Nullable String hex) {
        if (hex == null) return new byte[0];
        String clean = hex.trim();
        if (clean.length() % 2 != 0 || !clean.matches("[0-9a-fA-F]+")) {
            return clean.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }
        int len = clean.length();
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            out[i / 2] = (byte) ((Character.digit(clean.charAt(i), 16) << 4)
                    + Character.digit(clean.charAt(i + 1), 16));
        }
        return out;
    }
}