package in.kvapps.wirelessstart.enums;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;

public enum AuthRole {
    NONE(0),
    OWNER(1),
    TRUSTED(2);

    private final int code;

    AuthRole(int code) {
        this.code = code;
    }

    public int getCode() {
        return code;
    }

    @NonNull
    public static AuthRole fromWireCode(int code) {
        for (AuthRole r : values()) {
            if (r.code == code) {
                return r;
            }
        }
        return OWNER;
    }

    @NonNull
    public static AuthRole fromString(@Nullable String value) {
        if (value == null) return OWNER;
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if (TRUSTED.name().equals(normalized)) {
            return TRUSTED;
        }
        if (OWNER.name().equals(normalized)) {
            return OWNER;
        }
        try {
            return fromWireCode(Integer.parseInt(normalized));
        } catch (NumberFormatException ignored) {
            return OWNER;
        }
    }
}
