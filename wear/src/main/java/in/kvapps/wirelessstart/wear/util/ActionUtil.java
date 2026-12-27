package in.kvapps.wirelessstart.wear.util;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.wearable.CapabilityClient;
import com.google.android.gms.wearable.CapabilityInfo;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.PutDataMapRequest;
import com.google.android.gms.wearable.PutDataRequest;
import com.google.android.gms.wearable.Wearable;

import java.nio.charset.StandardCharsets;
import java.util.Set;

import in.kvapps.wirelessstart.shared.constant.Constants;
import in.kvapps.wirelessstart.shared.enums.CommandActionType;
import in.kvapps.wirelessstart.shared.model.ActionResultPayload;

public class ActionUtil {
    public static final String STOP_PATH = Constants.STOP_PATH;

    public static void transmitActionToPhone(@NonNull Context context,
                                             @NonNull String targetPath,
                                             @Nullable String promptText,
                                             @Nullable String vehicleMac) {
        long effectiveStartTime = SystemClock.elapsedRealtime();
        byte[] payload = buildActionPayload(vehicleMac, effectiveStartTime);

        Task<CapabilityInfo> lookupTask = Wearable.getCapabilityClient(context)
                .getCapability("dio_phone_app", CapabilityClient.FILTER_REACHABLE);

        lookupTask.addOnSuccessListener(capabilityInfo -> {
            Set<Node> availableNodes = capabilityInfo.getNodes();

            if (availableNodes.isEmpty()) {
                Toast.makeText(context, "Error: Phone Gateway Offline", Toast.LENGTH_SHORT).show();
                return;
            }

            for (Node communicationNode : availableNodes) {
                Wearable.getMessageClient(context)
                        .sendMessage(communicationNode.getId(), targetPath, payload)
                        .addOnSuccessListener(aVoid -> {
                            if (promptText != null && !promptText.isEmpty()) {
                                Toast.makeText(context, promptText, Toast.LENGTH_SHORT).show();
                            }
                        });
            }
        });

        lookupTask.addOnFailureListener(e ->
                Toast.makeText(context, "Pipeline Connection Failure", Toast.LENGTH_SHORT).show());
    }

    public static void transmitScheduleToPhone(Context context, long epochSeconds) {
        // 1. Create the request builder instance
        PutDataMapRequest dataMapRequest = PutDataMapRequest.create(Constants.ENGINE_SCHEDULE_PATH);

        // 2. Insert your payload data into the data map
        dataMapRequest.getDataMap().putLong(Constants.KEY_SCHEDULE_EPOCH, epochSeconds);

        // 3. Generate the actual PutDataRequest from the builder instance
        PutDataRequest request = dataMapRequest.asPutDataRequest();

        // Optional: Mark as urgent if you need immediate delivery sync
        request.setUrgent();

        Log.i("ActionUtil", "transmitScheduleToPhone triggered");
        // 4. Submit it to the Wearable DataClient API
        Wearable.getDataClient(context).putDataItem(request)
                .addOnSuccessListener(dataItem ->
                        Log.d("ActionUtil", "Schedule successfully synced to Data Layer ->  epochSeconds: " + epochSeconds)
                )
                .addOnFailureListener(e ->
                        Log.e("ActionUtil", "Failed to sync schedule to Data Layer", e)
                );
    }

    @NonNull
    private static byte[] buildActionPayload(@Nullable String vehicleMac, long actionStartTime) {
        String cleanId = (vehicleMac != null) ? vehicleMac.trim() : "";
        String wireValue = cleanId + "|" + actionStartTime;
        return wireValue.getBytes(StandardCharsets.UTF_8);
    }

    /**
    * Strips out the time values from the Command.
    * eg: START:1000 -> START, STOP:3000 -> STOP, etc.
    * */
    @NonNull
    public static String extractCommandLabel(@Nullable String command) {
        if (command == null) {
            return "";
        }
        String trimmed = command.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        int colonIndex = trimmed.indexOf(':');
        String prefix = colonIndex >= 0 ? trimmed.substring(0, colonIndex) : trimmed;
        return prefix.trim();
    }

    @NonNull
    public static CommandActionType resolveCommandActionType(@NonNull ActionResultPayload payload) {
        // Otherwise map from an action/command string on ActionResultPayload:
        String rawCommand = ActionUtil.extractCommandLabel(payload.command());
        return switch (rawCommand.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "START", "UNLOCK" -> CommandActionType.PRIMARY;
            case "STOP", "LOCK" -> CommandActionType.SECONDARY;
            case "PWR", "PWR:ON", "PWR:OFF" -> CommandActionType.TERTIARY;
            default -> CommandActionType.UNKNOWN;
        };
    }

    public static boolean isActionSuccess(@NonNull ActionResultPayload payload) {
        return Constants.COMMAND_SUCCESS.equals(payload.status());
    }

    public static boolean isActionFailure(@NonNull ActionResultPayload payload) {
        return Constants.COMMAND_FAILURE.equals(payload.status());
    }
}