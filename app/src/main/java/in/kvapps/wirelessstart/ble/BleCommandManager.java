package in.kvapps.wirelessstart.ble;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.inject.Inject;
import javax.inject.Singleton;

import dagger.hilt.android.qualifiers.ApplicationContext;
import in.kvapps.wirelessstart.MyApplication;
import in.kvapps.wirelessstart.dto.CmdExecResultData;
import in.kvapps.wirelessstart.dto.VehicleEventData;
import in.kvapps.wirelessstart.enums.CommandActionType;
import in.kvapps.wirelessstart.enums.VehicleEventType;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleSettings;
import in.kvapps.wirelessstart.repository.CommandEventRepository;
import in.kvapps.wirelessstart.repository.CommandLogsRepository;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.shared.Constants;
import in.kvapps.wirelessstart.util.AppLogger;
import in.kvapps.wirelessstart.util.VehicleUtils;

@Singleton
public class BleCommandManager implements VehicleEventRepository.VehicleEventListener {
    private static final String TAG = "BleCommandManager";
    private final Context context;
    private final BleManager bleManager;
    private final VehicleRepository vehicleRepository;
    private final CommandLogsRepository commandLogsRepository;
    private final CommandEventRepository commandEventRepository;
    private final ExecutorService commandExecutor = Executors.newSingleThreadExecutor();

    private String pendingCommand;
    private String pendingMacAddress;
    private long commandStartTime = 0;
    private CommandCallback activeCallback;

    // Handler and Timeout Runnable for offline/out-of-range connection attempts
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable connectionTimeoutRunnable = new Runnable() {
        @Override
        public void run() {
            if (pendingCommand != null && pendingMacAddress != null) {
                AppLogger.logToDatabaseAndLogcat(context, TAG, "[COMMAND] Connection timeout waiting for device: " + pendingMacAddress);
                handleResult(pendingCommand, Constants.COMMAND_SYSTEM_FAILURE);
            }
        }
    };

    public interface CommandCallback {
        void onCommandFinished(CmdExecResultData cmdExecResultData);
    }

    @Inject
    public BleCommandManager(@ApplicationContext Context context,
                             BleManager bleManager,
                             VehicleRepository vehicleRepository,
                             CommandLogsRepository commandLogsRepository,
                             CommandEventRepository commandEventRepository) {
        this.context = context.getApplicationContext();
        this.bleManager = bleManager;
        this.vehicleRepository = vehicleRepository;
        this.commandLogsRepository = commandLogsRepository;
        this.commandEventRepository = commandEventRepository;
    }

    /**
     * Unified entry point: Caller passes the vehicle MAC and logical action type.
     */
    public void sendCommand(String macAddress, CommandActionType actionType, boolean tertiaryState, CommandCallback callback, boolean isWatch) {
        if (macAddress == null || macAddress.isEmpty()) {
            if (callback != null) {
                handler.post(() -> callback.onCommandFinished(new CmdExecResultData(null, Constants.COMMAND_SYSTEM_FAILURE, 0)));
            }
            return;
        }

        commandExecutor.execute(() -> {
            // 1. Resolve vehicle and settings off the main thread
            Vehicle vehicle = vehicleRepository.getVehicleByMac(macAddress);
            if (vehicle == null) {
                AppLogger.logToDatabaseAndLogcat(context, TAG, "[COMMAND] Vehicle not found for MAC: " + macAddress);
                if (callback != null) {
                    handler.post(() -> callback.onCommandFinished(new CmdExecResultData(null, Constants.COMMAND_SYSTEM_FAILURE, 0)));
                }
                return;
            }

            VehicleSettings vehicleSettings = vehicleRepository.getSettingsForVehicle(vehicle.getId());

            // 2. Automatically determine the correct physical command string based on VehicleControlType
            String resolvedCommand = resolveCommandString(vehicleSettings, actionType, tertiaryState);
            if (resolvedCommand == null) {
                AppLogger.logToDatabaseAndLogcat(context, TAG, "[COMMAND] Failed to resolve command string for action type.");
                if (callback != null) {
                    handler.post(() -> callback.onCommandFinished(new CmdExecResultData(null, Constants.COMMAND_SYSTEM_FAILURE, 0)));
                }
                return;
            }

            handler.post(() -> {
                // Cancel any previous pending timeout
                handler.removeCallbacks(connectionTimeoutRunnable);

                this.pendingMacAddress = macAddress;
                this.pendingCommand = resolvedCommand;
                this.commandStartTime = System.currentTimeMillis();
                this.activeCallback = callback;

                if (bleManager != null && bleManager.isConnected(macAddress)) {
                    flushAndExecutePendingCommand();
                } else {
                    AppLogger.logToDatabaseAndLogcat(context, TAG, "[COMMAND] Device not connected. Initiating connection for: " + resolvedCommand);
                    if (bleManager != null) {
                        bleManager.connect(macAddress, false);
                    }

                    // Start connection timeout (7 seconds) in case device is powered off or out of range
                    handler.postDelayed(connectionTimeoutRunnable, 7000);
                }
            });
        });
    }

    // Overload for primary/secondary actions that don't need a boolean toggle state
    public void sendCommand(String macAddress, CommandActionType actionType, CommandCallback callback, boolean isWatch) {
        sendCommand(macAddress, actionType, false, callback, isWatch);
    }

    private String resolveCommandString(VehicleSettings vehicleSettings, CommandActionType actionType, boolean tertiaryState) {
        return switch (actionType) {
            case PRIMARY ->
                // Resolves to START or UNLOCK
                    VehicleUtils.getVehicleActionText(vehicleSettings, true);
            case SECONDARY ->
                // Resolves to STOP or LOCK
                    VehicleUtils.getVehicleActionText(vehicleSettings, false);
            case TERTIARY ->
                // Resolves to PWR:ON / PWR:OFF
                    VehicleUtils.getVehicleTertiaryActionText(tertiaryState);
        };
    }

    @Override
    public void onVehicleEvent(String macAddress, VehicleEventType vehicleEventType, VehicleEventData vehicleEventData) {
        if (vehicleEventType == VehicleEventType.READY_FOR_CONTROL) {
            handler.post(() -> {
                if (pendingCommand != null && pendingMacAddress != null && pendingMacAddress.equalsIgnoreCase(macAddress)) {
                    handler.removeCallbacks(connectionTimeoutRunnable);
                    flushAndExecutePendingCommand();
                }
            });
        }
    }

    private void flushAndExecutePendingCommand() {
        if (pendingCommand == null || pendingMacAddress == null) return;

        final String commandToSend = pendingCommand;
        final String mac = pendingMacAddress;

        BleDeviceSession session = bleManager != null ? bleManager.getSession(mac) : null;
        if (session != null && session.isConnected()) {
            commandExecutor.execute(() -> {
                Vehicle vehicle = vehicleRepository.getVehicleByMac(mac);
                VehicleSettings vehicleSettings = (vehicle != null)
                        ? vehicleRepository.getSettingsForVehicle(vehicle.getId())
                        : null;
                String formattedCommand = VehicleUtils.getFormattedCommand(commandToSend, vehicleSettings);

                handler.post(() -> {
                    BleDeviceSession currentSession = bleManager != null ? bleManager.getSession(mac) : null;
                    if (currentSession != null && currentSession.isConnected()) {
                        currentSession.sendTextCommand(formattedCommand,
                                () -> handleResult(formattedCommand, Constants.COMMAND_SUCCESS),
                                () -> handleResult(formattedCommand, Constants.COMMAND_FAILURE)
                        );
                    } else {
                        AppLogger.logToDatabaseAndLogcat(context, TAG, "[COMMAND] Failed to execute: Session is null or disconnected.");
                        handleResult(commandToSend, Constants.COMMAND_SYSTEM_FAILURE);
                    }
                });
            });
        } else {
            AppLogger.logToDatabaseAndLogcat(context, TAG, "[COMMAND] Failed to execute: Session is null or disconnected.");
            handleResult(commandToSend, Constants.COMMAND_SYSTEM_FAILURE);
        }
    }

    private void handleResult(String executedCommand, String result) {
        handler.removeCallbacks(connectionTimeoutRunnable);

        long timeTaken = commandStartTime > 0 ? (System.currentTimeMillis() - commandStartTime) : 0L;
        long timestamp = System.currentTimeMillis();

        final String targetMac = pendingMacAddress;
        final CommandCallback callbackToInvoke = activeCallback;

        // Reset state
        pendingCommand = null;
        pendingMacAddress = null;
        commandStartTime = 0;
        activeCallback = null;

        if (targetMac != null) {
            if (commandEventRepository != null) {
                commandEventRepository.emitCommandEvent(targetMac, executedCommand, result);
            }
            commandExecutor.execute(() -> commandLogsRepository.insertLog(
                    targetMac,
                    executedCommand,
                    result,
                    timestamp,
                    timeTaken
            ));
        }

        if (callbackToInvoke != null) {
            CmdExecResultData resultPayload = new CmdExecResultData(executedCommand, result, timeTaken);
            handler.post(() -> callbackToInvoke.onCommandFinished(resultPayload));
        }
    }
}