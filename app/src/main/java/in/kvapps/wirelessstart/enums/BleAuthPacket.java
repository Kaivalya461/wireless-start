package in.kvapps.wirelessstart.enums;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public enum BleAuthPacket {
    AUTH_REQ("AUTH_REQ"),
    AUTH_CHALLENGE("AUTH_CHALLENGE:"),
    AUTH_RESP("AUTH_RESP:"),
    AUTH_OK("AUTH_OK"),
    AUTH_FAIL("AUTH_FAIL");

    private final String wireValue;
    private final byte[] wireBytes;

    BleAuthPacket(@NonNull String wireValue) {
        this.wireValue = wireValue;
        this.wireBytes = wireValue.getBytes(StandardCharsets.UTF_8);
    }

    @NonNull
    public String getWireValue() {
        return wireValue;
    }

    @NonNull
    public byte[] getWireBytes() {
        return Arrays.copyOf(wireBytes, wireBytes.length);
    }

    public boolean matchesExact(@Nullable byte[] data) {
        return data != null && Arrays.equals(data, wireBytes);
    }

    public boolean startsWith(@Nullable byte[] data) {
        if (data == null || data.length < wireBytes.length) {
            return false;
        }
        for (int i = 0; i < wireBytes.length; i++) {
            if (data[i] != wireBytes[i]) {
                return false;
            }
        }
        return true;
    }

    @Nullable
    public static BleAuthPacket matchAuthSuccess(@Nullable byte[] data) {
        if (AUTH_OK.matchesExact(data)) {
            return AUTH_OK;
        }
        return null;
    }
}