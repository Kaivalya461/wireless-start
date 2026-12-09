package in.kvapps.wirelessstart.wear.util;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;

import com.google.android.gms.wearable.MessageClient;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.Wearable;
import com.google.gson.Gson;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;

import in.kvapps.wirelessstart.shared.Constants;
import in.kvapps.wirelessstart.shared.model.ActionResultPayload;
import in.kvapps.wirelessstart.shared.model.CommandLogUpsertEventPayload;
import in.kvapps.wirelessstart.shared.model.VehicleNearbyPayload;

public class CommandLogUtil {
    private static final Gson GSON = new Gson();
    private static final String SEND_COMMAND_LOG_UPSERT_TAG = "sendCommandLogUpsertToPhone";
    public static final String COMMAND_LOG_UPSERT_PATH = Constants.COMMAND_LOG_UPSERT_PATH;

    // Optional cache for connected watch nodes
    private static volatile List<Node> cachedNodes = Collections.emptyList();
    private static long lastNodeRefreshMs = 0L;
    private static final long NODE_CACHE_TTL_MS = 10_000L;

    public static void sendCommandLogUpsertToPhone(Context context, @NonNull ActionResultPayload payload, Long timeTaken) {
        if (context == null) {
            Log.d(SEND_COMMAND_LOG_UPSERT_TAG, "ACTION_RESULT received null; skipping watch log report.");
            return;
        }

        Log.i(SEND_COMMAND_LOG_UPSERT_TAG, "sendCommandLogUpsertToPhone triggered, vehicleName: "
                + payload.vehicleName());

        CommandLogUpsertEventPayload commandLogUpsertPayload = new CommandLogUpsertEventPayload(
                payload.commandLogId(),
                payload.vehicleId(),
                timeTaken
        );
        byte[] byteArrayPayload = GSON.toJson(commandLogUpsertPayload).getBytes(StandardCharsets.UTF_8);
        sendMessageToConnectedNodes(context, COMMAND_LOG_UPSERT_PATH, byteArrayPayload);
    }

    private static void sendMessageToConnectedNodes(Context context, String path, byte[] payload) {
        Context appContext = context.getApplicationContext();
        long now = SystemClock.elapsedRealtime();
        List<Node> currentCache = cachedNodes;

        if (!currentCache.isEmpty() && (now - lastNodeRefreshMs) < NODE_CACHE_TTL_MS) {
            dispatchToNodes(appContext, currentCache, path, payload);
            return;
        }

        Wearable.getNodeClient(appContext).getConnectedNodes()
                .addOnSuccessListener(nodes -> {
                    cachedNodes = nodes;
                    lastNodeRefreshMs = SystemClock.elapsedRealtime();
                    dispatchToNodes(appContext, nodes, path, payload);
                });
    }

    private static void dispatchToNodes(Context appContext, List<Node> nodes, String path, byte[] payload) {
        MessageClient messageClient = Wearable.getMessageClient(appContext);
        for (int i = 0, size = nodes.size(); i < size; i++) {
            messageClient.sendMessage(nodes.get(i).getId(), path, payload);
        }
    }
}