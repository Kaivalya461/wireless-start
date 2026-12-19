package in.kvapps.wirelessstart.enums;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public enum BleResponseCommand {
    NONE(null),
    CONF("CONF:"),
    PWR_STATUS("PWR_STATUS:"),
    SCHEDULE("SCHED_IS:"),
    SLOT("SLOT:"),
    SLOT_PROVISIONED("SLOT_PROVISIONED:"),
    ERR_ALREADY_CLAIMED("ERR:ALREADY_CLAIMED"),
    ERR_SLOT_ALLOC("ERR:SLOT_ALLOC");

    @Nullable
    private final String prefix;

    BleResponseCommand(@Nullable String prefix) {
        this.prefix = prefix;
    }

    @Nullable
    public String getPrefix() {
        return prefix;
    }

    public boolean matches(@Nullable String incomingText) {
        return prefix != null && incomingText != null && incomingText.startsWith(prefix);
    }

    @Nullable
    public String extractValue(@Nullable String incomingText) {
        if (!matches(incomingText) || prefix == null || incomingText == null) {
            return null;
        }
        return incomingText.substring(prefix.length()).trim();
    }

    @NonNull
    public static BleResponseCommand fromPayload(@Nullable String incomingText) {
        if (incomingText != null) {
            String trimmed = incomingText.trim();
            for (BleResponseCommand response : values()) {
                if (response.prefix != null && trimmed.startsWith(response.prefix)) {
                    return response;
                }
            }
        }
        return NONE;
    }
}