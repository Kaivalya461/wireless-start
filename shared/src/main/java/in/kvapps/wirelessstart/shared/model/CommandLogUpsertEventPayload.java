package in.kvapps.wirelessstart.shared.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public record CommandLogUpsertEventPayload(
        long commandLogId,
        @Nullable String vehicleId, // TODO: Update to VehicleMac
        Long timeTaken
) {
}