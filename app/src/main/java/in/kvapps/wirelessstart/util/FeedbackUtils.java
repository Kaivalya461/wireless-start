package in.kvapps.wirelessstart.util;

import static androidx.core.app.NotificationCompat.PRIORITY_DEFAULT;
import static androidx.core.app.NotificationCompat.PRIORITY_HIGH;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat.*;

import com.google.android.gms.wearable.MessageClient;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.Wearable;
import com.google.gson.Gson;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import in.kvapps.wirelessstart.BuildConfig;
import in.kvapps.wirelessstart.MainActivity;
import in.kvapps.wirelessstart.R;
import in.kvapps.wirelessstart.shared.constant.Constants;
import in.kvapps.wirelessstart.shared.model.ActionResultPayload;
import in.kvapps.wirelessstart.shared.model.VehicleNearbyPayload;

public class FeedbackUtils {
    private static final Gson GSON = new Gson();
    private static final String TAG = "sendVehicleNearbyToWatch";

    // Optional cache for connected watch nodes
    private static volatile List<Node> cachedNodes = Collections.emptyList();
    private static long lastNodeRefreshMs = 0L;
    private static final long NODE_CACHE_TTL_MS = 10_000L;

    public static void triggerDoubleVibrate(Context context) {
        Vibrator vibrator;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager vibratorManager = (VibratorManager) context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            vibrator = vibratorManager != null ? vibratorManager.getDefaultVibrator() : null;
        } else {
            vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
        }

        if (vibrator != null && vibrator.hasVibrator()) {
            // Double Vibrate pattern: Wait 0ms, Vibrate 80ms, Pause 80ms, Vibrate 80ms
            long[] timings = {0, 80, 80, 80};
            int[] amplitudes = {0, 255, 0, 255}; // Full intensity
            vibrator.vibrate(android.os.VibrationEffect.createWaveform(timings, amplitudes, -1));
        }
    }

    /**
     * Triggers a distinct disconnect vibration pattern optimized for standard haptic motors.
     * Pattern: Strong snap, brief pause, lighter click.
     */
    public static void triggerDisconnectVibrate(Context context) {
        Vibrator vibrator;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager vibratorManager = (VibratorManager) context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            vibrator = vibratorManager != null ? vibratorManager.getDefaultVibrator() : null;
        } else {
            vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
        }

        if (vibrator != null && vibrator.hasVibrator()) {
            // Snap-Thud pattern:
            // Wait 0ms | Vibrate 70ms (Amp: 255) | Pause 50ms | Vibrate 40ms (Amp: 120)
            long[] timings = {0, 70, 50, 40};
            int[] amplitudes = {0, 255, 0, 120};
            vibrator.vibrate(android.os.VibrationEffect.createWaveform(timings, amplitudes, -1));
        }
    }

    /**
     * Sends the command result acknowledgment payload (Success or Failure) to the watch.
     * @param context The application context
     * @param resultPayload Constants.START_SUCCESS or Constants.START_FAILURE
     */
    // Deprecated
    private static void sendCmdResultAckToWatch(Context context, String resultPayload) {
        if (context == null) return;
        byte[] payload = resultPayload != null
                ? resultPayload.getBytes(StandardCharsets.UTF_8)
                : new byte[0];
        sendMessageToConnectedNodes(context, Constants.START_COMMAND_RESULT_PATH, payload);
    }

    /**
     * Informs the watch that the user is nearby a vehicle, passing rich vehicle details.
     *
     * @param context The application context
     * @param payloadObj The VehicleNearbyPayload container object
     */
    public static void sendVehicleNearbyToWatch(Context context, VehicleNearbyPayload payloadObj) {
        if (context == null || payloadObj == null) return;

        if (BuildConfig.DEBUG) {
            Log.i(TAG, "sendVehicleNearbyToWatch triggered, vehicleName: "
                    + payloadObj.getVehicleMac() + ", Rssi: " + payloadObj.getRssi());
        }

        byte[] payload = GSON.toJson(payloadObj).getBytes(StandardCharsets.UTF_8);
        sendMessageToConnectedNodes(context, Constants.VEHICLE_NEARBY_EVENT_PATH, payload);
    }

    public static void sendActionResultToWatch(Context context, ActionResultPayload payloadObj) {
        if (context == null || payloadObj == null) return;

        if (BuildConfig.DEBUG) {
            Log.i(TAG, "sendActionResultToWatch triggered, vehicleName: "
                    + payloadObj.vehicleName());
        }

        byte[] payload = GSON.toJson(payloadObj).getBytes(StandardCharsets.UTF_8);
        sendMessageToConnectedNodes(context, Constants.ACTION_RESULT_EVENT_PATH, payload);
    }


    public static void showConnectionNotification(Context context, boolean isConnected, long uptimeMillis,
                                                  boolean isAppInForeground) {
        // Skip Notification in case of,
        // 1. App is in foreground
        // 2. Disconnect event and connection time was 0 sec (i.e. Failed Connection Attempts)
        if (isAppInForeground || (!isConnected && uptimeMillis == 0)) {
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return;
            }
        }

        String channelId = "connection_status_channel";
        String groupKey = "wireless_status_group";
        int summaryNotificationId = Constants.SUMMARY_NOTIFICATION_ID;

        NotificationManager notificationManager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    channelId,
                    "Connection Status Alerts",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Notifies when wireless starter connects or disconnects");
            notificationManager.createNotificationChannel(channel);
        }

        Intent intent = new Intent(context, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);

        PendingIntent pendingIntent = PendingIntent.getActivity(
                context,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        String timeStamp = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        String notificationTitle = isConnected ? "Connected" : "Disconnected";

        // Format content text based on connection state
        String contentText;
        if (isConnected) {
            contentText = "At: " + timeStamp;
        } else {
            String formattedUptime = formatUptime(uptimeMillis);
            contentText = "At: " + timeStamp + " | Uptime: " + formattedUptime;
        }

        Builder childBuilder = new Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(notificationTitle)
                .setContentText(contentText)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .setGroup(groupKey)
                .setPriority(PRIORITY_DEFAULT);

        int uniqueEventId = (int) System.currentTimeMillis();
        notificationManager.notify(uniqueEventId, childBuilder.build());

        Builder summaryBuilder = new Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Wireless Start Activity")
                .setContentText("Recent connection updates")
                .setContentIntent(pendingIntent)
                .setGroup(groupKey)
                .setGroupSummary(true)
                .setAutoCancel(true)
                .setPriority(PRIORITY_DEFAULT);

        notificationManager.notify(summaryNotificationId, summaryBuilder.build());
    }

    public static void showLowBatteryNotification(Context context, @NonNull String macAddress, @Nullable String vehicleName,
                                                  float voltage) {
        if (context == null) return;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return;
            }
        }

        String channelId = "low_battery_channel";
        String groupKey = "wireless_status_group";
        int summaryNotificationId = Constants.SUMMARY_NOTIFICATION_ID;

        NotificationManager notificationManager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (notificationManager == null) return;

        NotificationChannel channel = new NotificationChannel(
                channelId,
                "Low Battery Alerts",
                NotificationManager.IMPORTANCE_HIGH
        );
        channel.setDescription("Notifies when vehicle battery voltage drops below threshold");
        notificationManager.createNotificationChannel(channel);

        Intent intent = new Intent(context, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);

        PendingIntent pendingIntent = PendingIntent.getActivity(
                context,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        String targetLabel = vehicleName != null && !vehicleName.trim().isEmpty()
                ? vehicleName.trim()
                : macAddress;

        String notificationTitle = "⚠️ Low Battery: " + targetLabel;
        String contentText = String.format(Locale.getDefault(), "Voltage seen: %.2fV", voltage);

        Builder childBuilder = new Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(notificationTitle)
                .setContentText(contentText)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .setGroup(groupKey)
                .setPriority(PRIORITY_HIGH);

        int notificationId = macAddress.toUpperCase(Locale.ROOT).hashCode();
        notificationManager.notify(notificationId, childBuilder.build());

        Builder summaryBuilder = new Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Wireless Start Alerts")
                .setContentText("Battery and vehicle alerts")
                .setContentIntent(pendingIntent)
                .setGroup(groupKey)
                .setGroupSummary(true)
                .setAutoCancel(true)
                .setPriority(PRIORITY_HIGH);

        notificationManager.notify(summaryNotificationId, summaryBuilder.build());
    }

    // Helper method to format milliseconds into HH:mm:ss or mm:ss
    private static String formatUptime(long millis) {
        if (millis <= 0) return "0s";
        long seconds = millis / 1000;
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        long secs = seconds % 60;

        if (hours > 0) {
            return String.format(Locale.getDefault(), "%dh %dm %ds", hours, minutes, secs);
        } else if (minutes > 0) {
            return String.format(Locale.getDefault(), "%dm %ds", minutes, secs);
        } else {
            return String.format(Locale.getDefault(), "%ds", secs);
        }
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