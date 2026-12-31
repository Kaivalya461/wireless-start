package in.kvapps.wirelessstart.shared.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import in.kvapps.wirelessstart.shared.enums.CommandSource;

public record ActionResultPayload(
        long commandLogId,
        long commandStartTime,
        @NonNull String command,
        @NonNull String status,
        @NonNull String vehicleId,
        @Nullable String vehicleMac,
        @Nullable String vehicleName,
        CommandSource commandSource
        ) {
}
