package in.kvapps.wirelessstart.enums;

import androidx.annotation.NonNull;

public enum AckStatus {
    SUCCESS(0x00, "Command succeeded"),
    FAILED(0x81, "Command execution failed"),
    AUTH_FAILED(0x82, "Authentication failed"),
    SLOTS_FULL(0x83, "All slots are full"),
    UNAUTHORIZED(0x84, "Error! You are not authorized."),
    UNAUTHENTICATED(0x85, "Error! You are not authenticated."),
    UNKNOWN(-1, "Unknown status");

    private final int code;
    private final String reason;

    AckStatus(int code, String reason) {
        this.code = code;
        this.reason = reason;
    }

    public int getCode() {
        return code;
    }

    @NonNull
    public String getReason() {
        return reason;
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