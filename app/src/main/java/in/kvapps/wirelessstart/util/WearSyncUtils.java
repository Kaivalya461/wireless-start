package in.kvapps.wirelessstart.util;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.gms.wearable.PutDataMapRequest;
import com.google.android.gms.wearable.PutDataRequest;
import com.google.android.gms.wearable.Wearable;
import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import in.kvapps.wirelessstart.shared.constant.Constants;
import in.kvapps.wirelessstart.shared.constant.VehicleSettingConstants;
import in.kvapps.wirelessstart.shared.model.CommandLogUpsertEventPayload;

public class WearSyncUtils {
    private static final String TAG = "WearSyncUtils";
    private static final Gson GSON = new Gson();

    @NonNull
    public static String buildVehicleConnectionPath(@NonNull String vehicleMac) {
        String safeKey = vehicleMac.trim().replaceAll("[^a-zA-Z0-9._-]", "_");
        if (safeKey.isEmpty()) {
            safeKey = "unknown";
        }
        return Constants.TARGET_DEVICE_CONNECTION_STATUS + "/" + safeKey;
    }

    public static void syncVehicleConnectionState(Context context,
                                        @NonNull String vehicleMac,
                                        boolean isConnected,
                                        String statusText) {
        String path = buildVehicleConnectionPath(vehicleMac);
        PutDataMapRequest dataMap = PutDataMapRequest.create(path);

        dataMap.getDataMap().putString("vehicle_mac", vehicleMac);
        dataMap.getDataMap().putBoolean("is_connected", isConnected);
        dataMap.getDataMap().putString("status_text", statusText);
        dataMap.getDataMap().putLong("timestamp", System.currentTimeMillis());

        PutDataRequest request = dataMap.asPutDataRequest();
        request.setUrgent();

        Wearable.getDataClient(context).putDataItem(request);
    }

    public static void syncVehicleState(Context context,
                                        @NonNull String vehicleMac,
                                        boolean isConnected,
                                        String statusText,
                                        @NonNull String vehicleName,
                                        boolean isActive,
                                        @Nullable String controlType) {
        String resolvedVehicleName = !vehicleName.trim().isEmpty()
                ? vehicleName.trim()
                : VehicleSettingConstants.DEFAULT_VEHICLE_NAME;

        String path = buildVehicleConnectionPath(vehicleMac);
        PutDataMapRequest dataMap = PutDataMapRequest.create(path);

        dataMap.getDataMap().putString("vehicle_mac", vehicleMac);
        dataMap.getDataMap().putBoolean("is_connected", isConnected);
        dataMap.getDataMap().putString("status_text", statusText);
        dataMap.getDataMap().putString("vehicle_name", resolvedVehicleName);
        dataMap.getDataMap().putBoolean("is_active", isActive);
        if (controlType != null && !controlType.trim().isEmpty()) {
            dataMap.getDataMap().putString("control_type", controlType.trim());
        }
        dataMap.getDataMap().putLong("timestamp", System.currentTimeMillis());

        PutDataRequest request = dataMap.asPutDataRequest();
        request.setUrgent();

        Wearable.getDataClient(context).putDataItem(request);
    }

    // Sync Engine Run Schedule Time, Phone to Wear
    public static void syncScheduleToWear(Context context, long epochSeconds) {
        PutDataMapRequest dataMap = PutDataMapRequest.create(Constants.SYNC_ENGINE_SCHEDULE_PATH);

        // Put the long value into the DataMap (this call returns void)
        dataMap.getDataMap().putLong(Constants.KEY_SAVED_SCHEDULE_EPOCH, epochSeconds);

        PutDataRequest request = dataMap.asPutDataRequest();
        request.setUrgent();

        Wearable.getDataClient(context).putDataItem(request);
    }

    public record ParsedActionPayload(@Nullable String vehicleMac, long actionStartTime) {
    }

    @NonNull
    public static ParsedActionPayload parseActionPayload(@Nullable byte[] data) {
        long fallbackStartTime = System.currentTimeMillis();
        if (data == null || data.length == 0) {
            return new ParsedActionPayload(null, fallbackStartTime);
        }

        String raw = new String(data, StandardCharsets.UTF_8).trim();
        int sepIndex = raw.lastIndexOf('|');
        if (sepIndex < 0) {
            return new ParsedActionPayload(raw.isEmpty() ? null : raw, fallbackStartTime);
        }

        String idPart = raw.substring(0, sepIndex).trim();
        String timePart = raw.substring(sepIndex + 1).trim();

        long actionStartTime = fallbackStartTime;
        try {
            long parsedTime = Long.parseLong(timePart);
            if (parsedTime > 0) {
                actionStartTime = parsedTime;
            }
        } catch (NumberFormatException ignored) {
            // No fallback ActionStartTime
        }

        return new ParsedActionPayload(idPart.isEmpty() ? null : idPart, actionStartTime);
    }

    @NonNull
    public static Optional<CommandLogUpsertEventPayload> parseCommandLogUpsertEventPayload(@Nullable byte[] data) {
        if (data == null || data.length == 0) {
            return Optional.empty();
        }

        String json = new String(data, StandardCharsets.UTF_8).trim();
        if (json.isEmpty()) {
            return Optional.empty();
        }

        try {
            CommandLogUpsertEventPayload payload = GSON.fromJson(json, CommandLogUpsertEventPayload.class);
            if (payload == null) {
                Log.w(TAG, "Null CommandLogUpsertEventPayload JSON: " + json);
                return Optional.empty();
            }
            return Optional.of(payload);
        } catch (JsonSyntaxException e) {
            Log.e(TAG, "Failed to parse CommandLogUpsertEventPayload JSON", e);
            return Optional.empty();
        }
    }
}