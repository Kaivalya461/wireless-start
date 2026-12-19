package in.kvapps.wirelessstart.wear;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester;

import com.google.android.gms.wearable.DataEvent;
import com.google.android.gms.wearable.DataEventBuffer;
import com.google.android.gms.wearable.DataMapItem;
import com.google.android.gms.wearable.MessageEvent;
import com.google.android.gms.wearable.WearableListenerService;
import com.google.gson.Gson;

import java.nio.charset.StandardCharsets;

import in.kvapps.wirelessstart.shared.constant.Constants;
import in.kvapps.wirelessstart.shared.enums.CommandSource;
import in.kvapps.wirelessstart.shared.enums.VehicleNearbyEvent;
import in.kvapps.wirelessstart.shared.model.ActionResultPayload;
import in.kvapps.wirelessstart.shared.model.VehicleNearbyPayload;
import in.kvapps.wirelessstart.wear.complication.WirelessStartComplicationService;
import in.kvapps.wirelessstart.wear.pubsub.NearbyVehicleEventBus;
import in.kvapps.wirelessstart.wear.pubsub.StartEventBus;
import in.kvapps.wirelessstart.wear.util.CommandLogUtil;

// Listener to consume messages sent by Phone App
public class PhoneMessageListenerService extends WearableListenerService {
    private static final String TAG = Constants.PHONE_DATA_LAYER_TAG;
    public static final String EXTRA_VEHICLE_ID = "extra_vehicle_id";
    public static final String EXTRA_VEHICLE_NAME = "extra_vehicle_name";
    public static final String EXTRA_MANUAL_TRIGGER = "extra_manual_trigger";
    public static final String EXTRA_DISCONNECT_ONLY = "extra_disconnect_only";

    @Override
    public void onMessageReceived(@NonNull MessageEvent messageEvent) {
        super.onMessageReceived(messageEvent);
        String path = messageEvent.getPath();

        switch (path) {
            case Constants.START_COMMAND_RESULT_PATH:
                handleStartCommandResult(messageEvent);
                break;

            case Constants.VEHICLE_NEARBY_EVENT_PATH:
                handleVehicleNearbyEventMessage(messageEvent);
                break;

            case Constants.ACTION_RESULT_EVENT_PATH:
                handleActionResultEventMessage(messageEvent);
                break;

            default:
                break;
        }
    }

    private void handleActionResultEventMessage(@NonNull MessageEvent messageEvent) {
        Log.d(TAG, "ACTION_RESULT message received from phone.");
        String jsonPayload = new String(messageEvent.getData(), StandardCharsets.UTF_8);
        ActionResultPayload payload = new Gson().fromJson(jsonPayload, ActionResultPayload.class);
        if (payload == null) {
            Log.w(TAG, "null ActionResultPayload received on ACTION_RESULT_EVENT_PATH");
            return;
        }

        NearbyVehicleEventBus.notifyStopPulseEffect(payload);

        if (CommandSource.WATCH.equals(payload.commandSource())) {
            // Send an event back to Phone layer with action timeTaken data, eventually inserts the CommandLog Entry.
            // ActionStartTime must be evaluated in same device to avoid cross-device wall clock discrepancies.
            Long timeTaken = payload.commandStartTime() > 0L
                    ? Math.abs(SystemClock.elapsedRealtime() - payload.commandStartTime())
                    : null;
            CommandLogUtil.sendCommandLogUpsertToPhone(this, payload, timeTaken);
        }
    }

    private void handleStartCommandResult(@NonNull MessageEvent messageEvent) {
        Log.d(TAG, "Start_Success message received from phone. Triggering command completion watch feedback.");
        String command = new String(messageEvent.getData(), StandardCharsets.UTF_8);

        if (Constants.COMMAND_SUCCESS.equals(command)) {
            triggerDoubleVibrate(this);
            StartEventBus.notifySuccess();
        } else if (Constants.COMMAND_FAILURE.equals(command)) {
            StartEventBus.notifyFailure();
        }
    }

    private void handleVehicleNearbyEventMessage(@NonNull MessageEvent messageEvent) {
        try {
            String jsonPayload = new String(messageEvent.getData(), StandardCharsets.UTF_8);
            VehicleNearbyPayload payload = new Gson().fromJson(jsonPayload, VehicleNearbyPayload.class);
            if (payload == null || payload.getEvent() == null) {
                Log.w(TAG, "Invalid or null VehicleNearbyPayload received on VEHICLE_EVENT_PATH");
                return;
            }

            String vehicleName = payload.getVehicleName() != null
                    ? payload.getVehicleName()
                    : payload.getVehicleId();

            switch (payload.getEvent()) {
                case CONNECT:
                    // Do Nothing
                    break;
                case READY:
                    Log.d(TAG, "Vehicle event -> READY: " + vehicleName);

                    // Trigger animation activity on connection
                    Intent intent = new Intent(this, NearbyVehicleActivity.class);
                    intent.putExtra(EXTRA_VEHICLE_ID, payload.getVehicleId());
                    intent.putExtra(EXTRA_VEHICLE_NAME, vehicleName);
                    intent.putExtra(EXTRA_MANUAL_TRIGGER, false);
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    android.os.Bundle readyOptions = android.app.ActivityOptions
                            .makeCustomAnimation(this, R.anim.no_anim, R.anim.no_anim)
                            .toBundle();
                    startActivity(intent, readyOptions);

                    triggerDoubleVibrate(this);
                    break;

                case DISCONNECT: {
                    Log.d(TAG, "Vehicle event -> DISCONNECT: " + vehicleName);
                    triggerDisconnectVibrate(this);

                    Intent disconnectIntent = new Intent(this, NearbyVehicleActivity.class);
                    disconnectIntent.putExtra(EXTRA_VEHICLE_ID, payload.getVehicleId());
                    disconnectIntent.putExtra(EXTRA_VEHICLE_NAME, vehicleName);
                    disconnectIntent.putExtra(EXTRA_MANUAL_TRIGGER, false);
                    disconnectIntent.putExtra(EXTRA_DISCONNECT_ONLY, true);
                    disconnectIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    android.os.Bundle disconnectOptions = android.app.ActivityOptions
                            .makeCustomAnimation(this, R.anim.no_anim, R.anim.no_anim)
                            .toBundle();
                    startActivity(disconnectIntent, disconnectOptions);

                    NearbyVehicleEventBus.notifyDisconnect(payload);
                    break;
                }

                case ENTERED_NEARBY:
                case EXITED_NEARBY:
                    handleEnteredExitedVehicleNearbyMessage(payload);
                    break;

                case NEARBY_FAR_AWAY:
                    // Added for future use; maybe real time rssi based vehicle distance indicator on watch
                    Log.d(TAG, "Vehicle event -> " + payload.getEvent() + " (ignored for now): " + vehicleName);
                    break;
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to parse VehicleNearbyPayload", e);
        }
    }

    @Override
    public void onDataChanged(@NonNull DataEventBuffer dataEvents) {
        super.onDataChanged(dataEvents);
        Log.i(TAG, "CONN Status update received ........ ");

        for (DataEvent event : dataEvents) {
            if (event.getType() == DataEvent.TYPE_CHANGED) {
                String path = event.getDataItem().getUri().getPath();
                if (Constants.TARGET_DEVICE_CONNECTION_STATUS.equals(path)) {

                    DataMapItem dataMapItem = DataMapItem.fromDataItem(event.getDataItem());
                    boolean isConnected = dataMapItem.getDataMap().getBoolean("is_connected");
                    String statusText = dataMapItem.getDataMap().getString("status_text");

                    // Save state locally on the watch
                    SharedPreferences prefs = getSharedPreferences("wear_prefs", Context.MODE_PRIVATE);
                    prefs.edit()
                            .putBoolean("is_connected", isConnected)
                            .putString("status_text", statusText)
                            .apply();

                    // Force update the watch complication using requestUpdateAll()
                    ComplicationDataSourceUpdateRequester.create(
                            this,
                            new ComponentName(this, WirelessStartComplicationService.class)
                    ).requestUpdateAll();
                }
            }
        }
    }

    private void triggerDoubleVibrate(Context context) {
        Vibrator vibrator;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager vibratorManager = (VibratorManager) context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            vibrator = vibratorManager != null ? vibratorManager.getDefaultVibrator() : null;
        } else {
            vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
        }

        if (vibrator != null && vibrator.hasVibrator()) {
            long[] timings = {0, 80, 80, 80};
            int[] amplitudes = {0, 255, 0, 255};
            vibrator.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1));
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

    private void handleEnteredExitedVehicleNearbyMessage(VehicleNearbyPayload nearbyVehicle) {
        try {
//            if (nearbyVehicle != null) {
//                Log.d(TAG, "NearbyVehicle details -> "
//                        + ", vehicleName=" + nearbyVehicle.getVehicleName()
//                        + ", rssi=" + nearbyVehicle.getRssi()
//                        + ", event=" + nearbyVehicle.getEvent());
//            } else {
//                Log.w(TAG, "Parsed nearbyVehicle is null");
//            }

            // Check if payload is valid, connected,
            // If enteredNearby event and received within the last 70 seconds -> Start the NearbyVehiclePulse Animation
            // else if exitedNearby event -> Notify to stop the NearbyVehiclePulse Animation
            // Extended to 70secs, for some reason the watch and phone wall clocks are more than 10sec apart
            if (nearbyVehicle != null && nearbyVehicle.isConnected()) {
                long currentTime = System.currentTimeMillis();
                long ageMs = currentTime - nearbyVehicle.getTimestamp();
                if (VehicleNearbyEvent.ENTERED_NEARBY.equals(nearbyVehicle.getEvent()) && (ageMs <= 70000L)) {
                    Log.d(TAG, "Nearby Vehicle: " + nearbyVehicle.getVehicleName()
                            + " (RSSI: " + nearbyVehicle.getRssi() + ", ageMs: " + ageMs + ")");
                    // Trigger animation activity on connection

                    // Trigger entered nearby effect -> Change Pulsing Glow to Electric Blue using EventBus.notifyEnteredNearby
                    NearbyVehicleEventBus.notifyEnteredNearby(nearbyVehicle);
                } else if (VehicleNearbyEvent.EXITED_NEARBY.equals(nearbyVehicle.getEvent())) {
                    Log.d(TAG, "Nearby Vehicle: enteredNearby is false (ageMs: " + ageMs + ")");
//                NearbyVehicleEventBus.notifyStopPulseEffect();
                } else {
                    Log.d(TAG, "Vehicle nearby event ignored: stale timestamp (ageMs: " + ageMs + ")");
                }
            } else {
                Log.d(TAG, "Vehicle nearby event ignored: either null or disconnected.");
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to parse vehicle nearby payload", e);
        }
    }
}