package in.kvapps.wirelessstart.dto;

import androidx.annotation.NonNull;

import in.kvapps.wirelessstart.ble.BleCommandManager;
import in.kvapps.wirelessstart.shared.enums.CommandActionType;
import in.kvapps.wirelessstart.shared.enums.CommandSource;

public record CmdRequestDto(
        @NonNull String macAddress,
        @NonNull CommandActionType actionType,
        boolean tertiaryState,
        @NonNull BleCommandManager.CommandCallback commandCallback,
        long actionStartedAt,
        CommandSource commandSource) {
}
