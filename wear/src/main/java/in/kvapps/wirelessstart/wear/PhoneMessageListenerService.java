package in.kvapps.wirelessstart.wear;

import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.Log;

import androidx.annotation.NonNull;

import com.google.android.gms.wearable.DataEventBuffer;
import com.google.android.gms.wearable.MessageEvent;
import com.google.android.gms.wearable.WearableListenerService;
import com.google.gson.Gson;

import java.nio.charset.StandardCharsets;

import in.kvapps.wirelessstart.shared.constant.Constants;
import in.kvapps.wirelessstart.shared.enums.CommandSource;
import in.kvapps.wirelessstart.shared.enums.CommandActionType;
import in.kvapps.wirelessstart.shared.enums.VehicleNearbyEvent;
import in.kvapps.wirelessstart.shared.model.ActionResultPayload;
import in.kvapps.wirelessstart.shared.model.VehicleNearbyPayload;
import in.kvapps.wirelessstart.wear.pubsub.NearbyVehicleEventBus;
import in.kvapps.wirelessstart.wear.pubsub.StartEventBus;
import in.kvapps.wirelessstart.wear.util.ActionUtil;
import in.kvapps.wirelessstart.wear.util.CommandLogUtil;

// Listener to consume messages sent by Phone App
public class PhoneMessageListenerService extends WearableListenerService {
    private static final String TAG = Constants.PHONE_DATA_LAYER_TAG;
    private static final long NEARBY_MAX_AGE_MS = 70000L;

    public static final String EXTRA_VEHICLE_MAC = "extra_vehicle_mac";
    public static final String EXTRA_MANUAL_TRIGGER = "extra_manual_trigger";
    public static final String EXTRA_NEARBY_EVENT = "extra_nearby_event";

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

        if (ActionUtil.isActionSuccess(payload)) {
            CommandActionType actionType = ActionUtil.resolveCommandActionType(payload);
            VehicleActionHistoryTracker.getInstance().recordAction(payload.vehicleMac(), actionType);
        }

        NearbyVehicleEventBus.notifyStopPulseEffect(payload);

        if (CommandSource.WATCH.equals(payload.commandSource())) {
            // Evaluate commandStartTime on the watch to avoid cross-device clock skew.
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

            switch (payload.getEvent()) {
                case CONNECT:
                    // Do Nothing until READY
                    break;

                case READY: {
                    Log.d(TAG, "Vehicle event -> READY: " + payload.getVehicleMac());
                    triggerDoubleVibrate(this);

                    if (!MainActivity.isMainActivityInForeground()) {
                        launchNearbyVehicleActivity(
                                payload.getVehicleMac(),
                                VehicleNearbyEvent.READY.name()
                        );
                    } else {
                        Log.d(TAG, "Skipping NearbyVehicleActivity on READY because MainActivity is in foreground");
                    }
                    NearbyVehicleEventBus.notifyConnected(payload);
                    break;
                }

                case DISCONNECT: {
                    Log.d(TAG, "Vehicle event -> DISCONNECT: " + payload.getVehicleMac());
                    triggerDisconnectVibrate(this);

                    if (!MainActivity.isMainActivityInForeground()) {
                        launchNearbyVehicleActivity(
                                payload.getVehicleMac(),
                                VehicleNearbyEvent.DISCONNECT.name()
                        );
                    } else {
                        Log.d(TAG, "Skipping NearbyVehicleActivity on DISCONNECT because MainActivity is in foreground");
                    }

                    NearbyVehicleEventBus.notifyDisconnect(payload);
                    break;
                }

                case ENTERED_NEARBY:
                case EXITED_NEARBY:
                    handleEnteredExitedVehicleNearbyMessage(payload);
                    break;

                case NEARBY_FAR_AWAY:
                    Log.d(TAG, "Vehicle event -> " + payload.getEvent() + " (ignored for now): " + payload.getVehicleMac());
                    break;
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to parse VehicleNearbyPayload", e);
        }
    }

    private void launchNearbyVehicleActivity(
            @NonNull String vehicleMac,
            @NonNull String nearbyEventName
    ) {
        Intent intent = new Intent(this, NearbyVehicleActivity.class);
        intent.putExtra(EXTRA_VEHICLE_MAC, vehicleMac);
        intent.putExtra(EXTRA_MANUAL_TRIGGER, false);
        intent.putExtra(EXTRA_NEARBY_EVENT, nearbyEventName);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        Bundle options = ActivityOptions
                .makeCustomAnimation(this, R.anim.no_anim, R.anim.no_anim)
                .toBundle();
        startActivity(intent, options);
    }

    @Override
    public void onDataChanged(@NonNull DataEventBuffer dataEvents) {
        super.onDataChanged(dataEvents);
        Log.i(TAG, "CONN Status update received ........ ");
        WearVehicleConnectionManager.getInstance(this).handleDataEvents(dataEvents);
    }

    private void triggerDoubleVibrate(Context context) {
        Vibrator vibrator = getVibrator(context);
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

    private static Vibrator getVibrator(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager vibratorManager =
                    (VibratorManager) context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            return vibratorManager != null ? vibratorManager.getDefaultVibrator() : null;
        }
        return (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
    }

    private void handleEnteredExitedVehicleNearbyMessage(
            @NonNull VehicleNearbyPayload nearbyVehicle
    ) {
        try {
            if (VehicleNearbyEvent.EXITED_NEARBY.equals(nearbyVehicle.getEvent())) {
                // Requirement 4: Nearby Vehicle Exited -> nothing happens.
                Log.d(TAG, "Nearby Vehicle EXITED_NEARBY ignored per workflow.");
                return;
            }

            if (nearbyVehicle.isConnected()) {
                long currentTime = System.currentTimeMillis();
                long ageMs = currentTime - nearbyVehicle.getTimestamp();
                if (VehicleNearbyEvent.ENTERED_NEARBY.equals(nearbyVehicle.getEvent())
                        && ageMs <= NEARBY_MAX_AGE_MS) {
                    Log.d(TAG, "Nearby Vehicle ENTERED_NEARBY: " + nearbyVehicle.getVehicleMac()
                            + " (RSSI: " + nearbyVehicle.getRssi() + ", ageMs: " + ageMs + ")");

                    if (!MainActivity.isMainActivityInForeground()) {
                        launchNearbyVehicleActivity(
                                nearbyVehicle.getVehicleMac(),
                                VehicleNearbyEvent.ENTERED_NEARBY.name()
                        );
                    } else {
                        Log.d(TAG, "Skipping NearbyVehicleActivity on ENTERED_NEARBY because MainActivity is in foreground");
                    }

                    NearbyVehicleEventBus.notifyEnteredNearby(nearbyVehicle);
                } else {
                    Log.d(TAG, "Vehicle nearby event ignored: stale timestamp (ageMs: " + ageMs + ")");
                }
            } else {
                Log.d(TAG, "Vehicle nearby event ignored: disconnected.");
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to handle entered/exited vehicle nearby payload", e);
        }
    }
}