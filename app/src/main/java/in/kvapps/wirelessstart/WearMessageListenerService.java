package in.kvapps.wirelessstart;

import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.gms.wearable.DataEvent;
import com.google.android.gms.wearable.DataEventBuffer;
import com.google.android.gms.wearable.DataItem;
import com.google.android.gms.wearable.DataMap;
import com.google.android.gms.wearable.DataMapItem;
import com.google.android.gms.wearable.MessageEvent;
import com.google.android.gms.wearable.WearableListenerService;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.inject.Inject;

import dagger.hilt.android.AndroidEntryPoint;
import in.kvapps.wirelessstart.ble.BleCommandManager;
import in.kvapps.wirelessstart.ble.BleDeviceSession;
import in.kvapps.wirelessstart.ble.BleForegroundService;
import in.kvapps.wirelessstart.ble.BleManager;
import in.kvapps.wirelessstart.data.PreferenceManager;
import in.kvapps.wirelessstart.enums.CommandActionType;
import in.kvapps.wirelessstart.model.CommandLogEntity;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleSettings;
import in.kvapps.wirelessstart.repository.CommandLogsRepository;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.shared.Constants;
import in.kvapps.wirelessstart.util.AppLogger;
import in.kvapps.wirelessstart.util.FeedbackUtils;
import in.kvapps.wirelessstart.util.VehicleUtils;

// Listener to consume messages and data items sent by the Wear app
@AndroidEntryPoint
public class WearMessageListenerService extends WearableListenerService {
    private static final String TAG = Constants.WEAR_DATA_LAYER_TAG;
    private static final long SCHEDULE_CONFIRM_DELAY_MS = 500L;

    @Inject BleManager bleManager;
    @Inject VehicleRepository vehicleRepository;
    @Inject PreferenceManager preferenceManager;
    @Inject BleCommandManager bleCommandManager;
    @Inject CommandLogsRepository commandLogsRepository;

    private final ExecutorService wearExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate() {
        super.onCreate();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        wearExecutor.shutdown();
    }

    @Override
    public void onMessageReceived(@NonNull MessageEvent messageEvent) {
        String path = messageEvent.getPath();
        Log.d(TAG, "Received watch route path: " + path);

        String vehicleId = parseVehicleId(messageEvent.getData());

        if (Constants.START_PATH.equals(path)) {
            AppLogger.logToDatabaseAndLogcat(this, TAG, "[WATCH] Explicit START path received. vehicleId=" + vehicleId);
            handleControlPath(CommandActionType.PRIMARY, vehicleId, false);
        } else if (Constants.STOP_PATH.equals(path)) {
            AppLogger.logToDatabaseAndLogcat(this, TAG, "[WATCH] Explicit STOP path received. vehicleId=" + vehicleId);
            handleControlPath(CommandActionType.SECONDARY, vehicleId, false);
        } else if (Constants.FLIP_FLOP_PATH.equals(path)) {
            handleControlPath(null, vehicleId, true);
        }
    }

    @Nullable
    private String parseVehicleId(@Nullable byte[] data) {
        if (data == null || data.length == 0) {
            return null;
        }
        String parsed = new String(data, java.nio.charset.StandardCharsets.UTF_8).trim();
        return parsed.isEmpty() ? null : parsed;
    }

    @Override
    public void onDataChanged(@NonNull DataEventBuffer dataEvents) {
        super.onDataChanged(dataEvents);

        for (DataEvent event : dataEvents) {
            if (event.getType() != DataEvent.TYPE_CHANGED) {
                continue;
            }
            DataItem item = event.getDataItem();
            if (!Constants.ENGINE_SCHEDULE_PATH.equals(item.getUri().getPath())) {
                continue;
            }

            DataMap dataMap = DataMapItem.fromDataItem(item).getDataMap();
            long targetEpoch = dataMap.getLong(Constants.KEY_SCHEDULE_EPOCH, -1L);
            if (targetEpoch >= 0L) {
                AppLogger.logToDatabaseAndLogcat(this, TAG, "Received Schedule Epoch from Wear: " + targetEpoch);
                executeScheduledEngineRunEvent(targetEpoch);
            }
        }
    }

    // --- Watch Command Execution ---

    private void handleControlPath(@Nullable CommandActionType explicitAction, @Nullable String vehicleId, boolean isFlipFlop) {
        wearExecutor.execute(() -> {
            Vehicle selectedVehicle = loadSelectedVehicleSync(vehicleId);
            if (selectedVehicle == null) {
                AppLogger.logToDatabaseAndLogcat(this, TAG, "[BLE BACKGROUND] No target vehicle found for watch command.");
                mainHandler.post(() -> FeedbackUtils.sendCmdResultAckToWatch(this, Constants.COMMAND_SYSTEM_FAILURE));
                return;
            }

            String mac = selectedVehicle.getMacAddress();
            CommandActionType actionToRun = isFlipFlop
                    ? resolveFlipFlopActionSync(selectedVehicle, mac)
                    : explicitAction;

            if (actionToRun == null) {
                return;
            }

            mainHandler.post(() -> dispatchWatchCommand(mac, actionToRun));
        });
    }

    private CommandActionType resolveFlipFlopActionSync(@NonNull Vehicle vehicle, @NonNull String mac) {
        VehicleSettings settings = vehicleRepository.getSettingsForVehicle(vehicle.getId());
        String primaryActionText = VehicleUtils.getVehicleActionText(settings, true);
        CommandLogEntity lastLog = commandLogsRepository.getLatestSuccessfulLog(mac);

        boolean lastWasPrimary = primaryActionText != null
                && lastLog != null
                && lastLog.getCommand() != null
                && lastLog.getCommand().toUpperCase().startsWith(primaryActionText.toUpperCase());

        return lastWasPrimary ? CommandActionType.SECONDARY : CommandActionType.PRIMARY;
    }

    private void dispatchWatchCommand(@NonNull String mac, @NonNull CommandActionType action) {
        bleCommandManager.sendCommand(
                mac,
                action,
                resultPayload -> FeedbackUtils.sendCmdResultAckToWatch(this, resultPayload.getResult()),
                true
        );

        if (preferenceManager != null && preferenceManager.isForegroundServiceEnabled()) {
            Intent serviceIntent = new Intent(this, BleForegroundService.class);
            startForegroundService(serviceIntent);
        }
    }

    // --- Engine-Run Schedule Sync ---

    private void executeScheduledEngineRunEvent(long targetEpoch) {
        wearExecutor.execute(() -> {
            Vehicle selectedVehicle = loadSelectedVehicleSync(null);
            if (selectedVehicle == null) {
                return;
            }

            String mac = selectedVehicle.getMacAddress();
            mainHandler.post(() -> syncScheduleWithSession(mac, targetEpoch));
        });
    }

    private void syncScheduleWithSession(@NonNull String mac, long targetEpoch) {
        if (bleManager == null) {
            return;
        }
        BleDeviceSession session = bleManager.getSession(mac);
        if (session == null || !session.isConnected()) {
            return;
        }

        session.sendScheduledEpoch(targetEpoch);
        mainHandler.postDelayed(() -> {
            if (session.isConnected()) {
                session.requestScheduleFromEsp32();
            }
        }, SCHEDULE_CONFIRM_DELAY_MS);
    }

    // --- Background Vehicle Lookup ---

    @Nullable
    private Vehicle loadSelectedVehicleSync(@Nullable String vehicleId) {
        if (vehicleRepository == null) {
            return null;
        }
        Vehicle selectedVehicle = vehicleId != null ? vehicleRepository.getVehicleById(vehicleId)
                : vehicleRepository.getDefaultVehicle();
        if (selectedVehicle == null || selectedVehicle.getMacAddress() == null || selectedVehicle.getMacAddress().trim().isEmpty()) {
            return null;
        }
        return selectedVehicle;
    }
}