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

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

import javax.inject.Inject;

import dagger.hilt.android.AndroidEntryPoint;
import in.kvapps.wirelessstart.ble.BleCommandManager;
import in.kvapps.wirelessstart.ble.BleDeviceSession;
import in.kvapps.wirelessstart.ble.BleForegroundService;
import in.kvapps.wirelessstart.ble.BleManager;
import in.kvapps.wirelessstart.ble.VehicleDistanceManager;
import in.kvapps.wirelessstart.data.PreferenceManager;
import in.kvapps.wirelessstart.dto.CmdRequestDto;
import in.kvapps.wirelessstart.shared.enums.CommandActionType;
import in.kvapps.wirelessstart.model.CommandLogEntity;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleSettings;
import in.kvapps.wirelessstart.repository.CommandLogsRepository;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.shared.constant.Constants;
import in.kvapps.wirelessstart.shared.enums.CommandSource;
import in.kvapps.wirelessstart.shared.model.CommandLogUpsertEventPayload;
import in.kvapps.wirelessstart.util.AppLogger;
import in.kvapps.wirelessstart.util.VehicleUtils;
import in.kvapps.wirelessstart.util.WearSyncUtils;

// Listener to consume messages and data items sent by the Wear app
@AndroidEntryPoint
public class WearMessageListenerService extends WearableListenerService {
    private static final String TAG = Constants.WEAR_DATA_LAYER_TAG;
    private static final long SCHEDULE_CONFIRM_DELAY_MS = 500L;
    private static final int IO_THREAD_POOL_SIZE = 2;

    @Inject BleManager bleManager;
    @Inject VehicleRepository vehicleRepository;
    @Inject PreferenceManager preferenceManager;
    @Inject BleCommandManager bleCommandManager;
    @Inject CommandLogsRepository commandLogsRepository;
    @Inject VehicleDistanceManager vehicleDistanceManager;

    private ExecutorService wearExecutor;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate() {
        super.onCreate();
        wearExecutor = createWearExecutor();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        shutdownExecutor(wearExecutor);
    }

    @Override
    public void onMessageReceived(@NonNull MessageEvent messageEvent) {
        String path = messageEvent.getPath();
        Log.d(TAG, "Received watch route path: " + path);

        WearSyncUtils.ParsedActionPayload parsed = WearSyncUtils.parseActionPayload(messageEvent.getData());
        String vehicleMac = parsed.vehicleMac();
        long actionStartTime = parsed.actionStartTime();

        if (Constants.START_PATH.equals(path)) {
            AppLogger.logToDatabaseAndLogcat(this, TAG,
                    "[WATCH] Explicit START path received. vehicleMac=" + vehicleMac + ", actionStartTime=" + actionStartTime);
            handleControlPath(CommandActionType.PRIMARY, vehicleMac, false, actionStartTime);
        } else if (Constants.STOP_PATH.equals(path)) {
            AppLogger.logToDatabaseAndLogcat(this, TAG,
                    "[WATCH] Explicit STOP path received. vehicleMac=" + vehicleMac + ", actionStartTime=" + actionStartTime);
            handleControlPath(CommandActionType.SECONDARY, vehicleMac, false, actionStartTime);
        } else if (Constants.FLIP_FLOP_PATH.equals(path)) {
            handleControlPath(null, vehicleMac, true, actionStartTime);
        } else if (Constants.COMMAND_LOG_UPSERT_PATH.equals(path)) {
            Optional<CommandLogUpsertEventPayload> incomingPayloadOpt = WearSyncUtils.parseCommandLogUpsertEventPayload(messageEvent.getData());
            incomingPayloadOpt.ifPresent(
                    this::handleCommandLogUpsertEntry
            );
        }
    }

    private void handleCommandLogUpsertEntry(CommandLogUpsertEventPayload payload) {
        Log.i("Elapsed Time Check (WATCH Event)", "timeTaken -> " + payload.timeTaken() + ", payload.commandLogId() -> " + payload.commandLogId());
        if (payload.timeTaken() != null) {
            commandLogsRepository.updateTimeTakenAsync(payload.commandLogId(), payload.timeTaken());
        }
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

    private void handleControlPath(@Nullable CommandActionType explicitAction, @Nullable String vehicleMac, boolean isFlipFlop, long actionStartTime) {
        runOnWearExecutor(() -> {
            Vehicle selectedVehicle = loadSelectedVehicleSync(vehicleMac);
            if (selectedVehicle == null) {
                AppLogger.logToDatabaseAndLogcat(this, TAG, "[BLE BACKGROUND] No target vehicle found for watch command.");
                return;
            }

            String mac = selectedVehicle.getMacAddress();
            VehicleSettings settings = null;
            CommandActionType actionToRun = explicitAction;

            if (isFlipFlop) {
                CompletableFuture<CommandLogEntity> latestLogFuture = CompletableFuture.supplyAsync(
                        () -> commandLogsRepository.getLatestSuccessfulLog(mac),
                        wearExecutor
                );

                settings = vehicleRepository.getSettingsForVehicle(selectedVehicle.getId());
                CommandLogEntity lastLog = awaitLatestLog(latestLogFuture);

                actionToRun = resolveFlipFlopActionSync(settings, lastLog);
                if (vehicleDistanceManager != null && vehicleDistanceManager.isFlipFlopBlockedByDistance(mac)) {
                    AppLogger.logToDatabaseAndLogcat(this, TAG,
                            "[WATCH] FLIP_FLOP blocked: vehicle RSSI < threshold for vehicle=" + selectedVehicle.getName());
                    if (bleCommandManager != null) {
                        bleCommandManager.logFailedCommand(
                                selectedVehicle,
                                settings,
                                actionToRun,
                                Constants.COMMAND_OUT_OF_RANGE,
                                actionStartTime,
                                CommandSource.WATCH
                        );
                    }
                    return;
                }
            }

            if (actionToRun == null) {
                return;
            }

            VehicleSettings resolvedSettings = settings;
            CommandActionType finalActionToRun = actionToRun;
            mainHandler.post(() -> dispatchWatchCommand(selectedVehicle, resolvedSettings, finalActionToRun, actionStartTime));
        });
    }

    @Nullable
    private CommandLogEntity awaitLatestLog(@NonNull CompletableFuture<CommandLogEntity> latestLogFuture) {
        try {
            return latestLogFuture.get(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            AppLogger.logToDatabaseAndLogcat(this, TAG, "[WATCH] Interrupted waiting for latest command log: " + e.getMessage());
            return null;
        } catch (Exception e) {
            AppLogger.logToDatabaseAndLogcat(this, TAG, "[WATCH] Failed to fetch latest command log in parallel: " + e.getMessage());
            return null;
        }
    }

    private CommandActionType resolveFlipFlopActionSync(@Nullable VehicleSettings settings, @Nullable CommandLogEntity lastLog) {
        String primaryActionText = VehicleUtils.getVehicleActionText(settings, true);

        boolean lastWasPrimary = primaryActionText != null
                && lastLog != null
                && lastLog.getCommand() != null
                && lastLog.getCommand().toUpperCase().startsWith(primaryActionText.toUpperCase());

        return lastWasPrimary ? CommandActionType.SECONDARY : CommandActionType.PRIMARY;
    }

    private void dispatchWatchCommand(
            @NonNull Vehicle vehicle,
            @Nullable VehicleSettings settings,
            @NonNull CommandActionType action,
            long actionStartedAt
    ) {
        ensureBleForegroundServiceStarted();

        var request = new CmdRequestDto(
                vehicle.getMacAddress(),
                action,
                false,
                resultPayload -> Log.d(TAG, "dispatchWatchCommand sendCommand Callback -> Result: " + resultPayload.getResult()),
                actionStartedAt,
                CommandSource.WATCH
        );
        bleCommandManager.sendCommand(request, vehicle, settings);
    }

    // --- Engine-Run Schedule Sync ---

    private void executeScheduledEngineRunEvent(long targetEpoch) {
        runOnWearExecutor(() -> {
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
    private Vehicle loadSelectedVehicleSync(@Nullable String vehicleMac) {
        if (vehicleRepository == null) {
            return null;
        }
        Vehicle selectedVehicle = vehicleMac != null ? vehicleRepository.getVehicleByMac(vehicleMac)
                : vehicleRepository.getDefaultVehicle();
        if (selectedVehicle == null || selectedVehicle.getMacAddress() == null || selectedVehicle.getMacAddress().trim().isEmpty()) {
            return null;
        }
        return selectedVehicle;
    }

    private void ensureBleForegroundServiceStarted() {
        if (preferenceManager == null || !preferenceManager.isForegroundServiceEnabled()) {
            return;
        }
        try {
            Intent serviceIntent = new Intent(this, BleForegroundService.class);
            startForegroundService(serviceIntent);
        } catch (Exception ex) {
            AppLogger.logToDatabaseAndLogcat(
                    this,
                    TAG,
                    "[BLE BACKGROUND] Unable to start BleForegroundService: " + ex.getMessage()
            );
        }
    }

    private ExecutorService createWearExecutor() {
        return Executors.newFixedThreadPool(IO_THREAD_POOL_SIZE, runnable -> {
            Thread thread = new Thread(runnable, "WearCommandWorker");
            thread.setPriority(Thread.NORM_PRIORITY);
            return thread;
        });
    }

    private void shutdownExecutor(@Nullable ExecutorService executor) {
        if (executor == null) {
            return;
        }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(500, TimeUnit.MILLISECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
    }

    private void runOnWearExecutor(@NonNull Runnable task) {
        if (wearExecutor == null || wearExecutor.isShutdown() || wearExecutor.isTerminated()) {
            AppLogger.logToDatabaseAndLogcat(this, TAG, "[WATCH] wearExecutor unavailable; skipping task.");
            return;
        }
        try {
            wearExecutor.execute(task);
        } catch (RejectedExecutionException ex) {
            AppLogger.logToDatabaseAndLogcat(this, TAG, "[WATCH] wearExecutor rejected task: " + ex.getMessage());
        }
    }
}