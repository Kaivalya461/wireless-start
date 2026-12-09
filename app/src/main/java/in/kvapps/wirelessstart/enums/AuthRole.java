package in.kvapps.wirelessstart.enums;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;

public enum AuthRole {
    NONE(0, "None", "No Access"),
    OWNER(1, "Owner", "Owner Access"),
    TRUSTED(2, "Trusted", "Trusted Access"),
    REVOKED(3, "Revoked", "Revoked Access"),
    INVITED(4, "Invited", "Invited Access"),
    UNKNOWN(-1, "Unknown", "Unknown Access");

    private final int code;
    private final String label;
    private final String roleLabel;

    AuthRole(int code, String label, String roleLabel) {
        this.code = code;
        this.label = label;
        this.roleLabel = roleLabel;
    }

    public int getCode() {
        return code;
    }

    @NonNull
    public String getLabel() {
        return label;
    }

    @NonNull
    public String getRoleLabel() {
        return roleLabel;
    }

    @NonNull
    public static AuthRole fromCode(int code) {
        for (AuthRole role : values()) {
            if (role.code == code) {
                return role;
            }
        }
        return UNKNOWN;
    }

    @NonNull
    public static AuthRole fromString(@Nullable String value) {
        if (value == null) {
            return UNKNOWN;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        for (AuthRole role : values()) {
            if (role.name().equals(normalized)
                    || role.label.toUpperCase(Locale.ROOT).equals(normalized)
                    || role.roleLabel.toUpperCase(Locale.ROOT).equals(normalized)) {
                return role;
            }
        }
        try {
            return fromCode(Integer.parseInt(normalized));
        } catch (NumberFormatException ignored) {
            return UNKNOWN;
        }
    }
}