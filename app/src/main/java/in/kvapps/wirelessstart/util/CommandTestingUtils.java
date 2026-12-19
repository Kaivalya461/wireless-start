package in.kvapps.wirelessstart.util;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;

import in.kvapps.wirelessstart.enums.BleCommand;

public class CommandTestingUtils {
    @NonNull
    public static byte[] encodePayloadForCommand(@NonNull BleCommand command, @Nullable String text) {
        String trimmed = text != null ? text.trim() : "";
        if (command == BleCommand.SCHEDULED_RUN && !trimmed.isEmpty()) {
            try {
                long epochSeconds = Long.parseLong(trimmed);
                int epochInt = (int) epochSeconds;
                return new byte[]{
                        (byte) (epochInt >> 24),
                        (byte) (epochInt >> 16),
                        (byte) (epochInt >> 8),
                        (byte) epochInt
                };
            } catch (NumberFormatException ignored) {
                // Fall back to UTF-8 bytes if user typed a custom/raw string like "SCHED_RUN:..." or "0"
            }
        }
        return trimmed.getBytes(StandardCharsets.UTF_8);
    }
}
