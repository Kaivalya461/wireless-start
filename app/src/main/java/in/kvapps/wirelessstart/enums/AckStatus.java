package in.kvapps.wirelessstart.enums;

import androidx.annotation.NonNull;

public enum AckStatus {
    SUCCESS(0x00, "Command succeeded", "Success"),
    FAILED(0x81, "Command execution failed", "Failed"),
    AUTH_FAILED(0x82, "Authentication failed", "Authentication Failed"),
    SLOTS_FULL(0x83, "All slots are full", "Slots Full"),
    UNAUTHORIZED(0x84, "Error! You are not authorized.", "Unauthorized"),
    UNAUTHENTICATED(0x85, "Error! You are not authenticated.", "Unauthenticated"),
    UNKNOWN(0x91, "Unknown status", "Unknown");

    private final int code;
    private final String reason;
    private final String displayName;

    AckStatus(int code, String reason, String displayName) {
        this.code = code;
        this.reason = reason;
        this.displayName = displayName;
    }

    public int getCode() {
        return code;
    }

    @NonNull
    public String getReason() {
        return reason;
    }

    @NonNull
    public String getDisplayName() {
        return displayName;
    }

    @NonNull
    public static AckStatus fromCode(int code) {
        int normalized = code & 0xFF;
        for (AckStatus status : values()) {
            if (status != UNKNOWN && status.code == normalized) {
                return status;
            }
        }
        return UNKNOWN;
    }
}