package in.kvapps.wirelessstart.ble;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.inject.Inject;
import javax.inject.Singleton;

import dagger.hilt.android.qualifiers.ApplicationContext;
import in.kvapps.wirelessstart.dto.CmdExecResultData;
import in.kvapps.wirelessstart.dto.CmdRequestDto;
import in.kvapps.wirelessstart.dto.VehicleEventData;
import in.kvapps.wirelessstart.enums.AckStatus;
import in.kvapps.wirelessstart.enums.BleCommand;
import in.kvapps.wirelessstart.shared.enums.CommandActionType;
import in.kvapps.wirelessstart.enums.VehicleEventType;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleSettings;
import in.kvapps.wirelessstart.repository.CommandEventRepository;
import in.kvapps.wirelessstart.repository.CommandLogsRepository;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.shared.constant.Constants;
import in.kvapps.wirelessstart.shared.enums.CommandSource;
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
    private CommandSource pendingCommandSource = CommandSource.UNKNOWN;
    private Long pendingCommandLogUpdateId = null;
    private CommandCallback activeCallback;

    // Handler and Timeout Runnable for offline/out-of-range connection attempts
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable connectionTimeoutRunnable = new Runnable() {
        @Override
        public void run() {
            if (pendingCommand != null && pendingMacAddress != null) {
                AppLogger.logToDatabaseAndLogcat(context, TAG, "[COMMAND] Connection timeout waiting for device: " + pendingMacAddress);
                handleResult(pendingCommand, Constants.COMMAND_CONN_TIMED_OUT, AckStatus.UNKNOWN);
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
        VehicleEventRepository.getInstance().addListener(this);
    }

    public void sendCommand(@NonNull CmdRequestDto request, @NonNull Vehicle vehicle) {
        sendCommand(request, vehicle, null);
    }

    /**
     * Parameterized entry point: Caller passes a CmdRequestDto with MAC, logical action type, and optional start timestamp.
     */
    public void sendCommand(@NonNull CmdRequestDto request,
                            @NonNull Vehicle vehicle,
                            @Nullable VehicleSettings vehicleSettings) {
        String macAddress = request.macAddress();
        CommandCallback callback = request.commandCallback();
        long startTime = request.actionStartedAt() > 0 ? request.actionStartedAt() : System.currentTimeMillis();
        CommandSource commandSource = request.commandSource();

        if (macAddress.isEmpty()) {
            notifyCallback(callback, new CmdExecResultData(null, Constants.COMMAND_SYSTEM_FAILURE, 0, AckStatus.UNKNOWN));
            return;
        }

        final VehicleSettings incomingVehicleSettings = vehicleSettings;
        commandExecutor.execute(() -> {
            // 1. Resolve vehicleSettings off the main thread
            VehicleSettings resolvedSettings = incomingVehicleSettings != null
                    ? incomingVehicleSettings
                    : vehicleRepository.getSettingsForVehicle(vehicle.getId());

            // 2. Automatically determine the correct physical command string based on VehicleControlType
            String resolvedCommand = resolveCommandString(resolvedSettings, request.actionType(), request.tertiaryState());
            if (resolvedCommand == null) {
                AppLogger.logToDatabaseAndLogcat(context, TAG, "[COMMAND] Failed to resolve command string for action type.");
                notifyCallback(callback, new CmdExecResultData(null, Constants.COMMAND_SYSTEM_FAILURE, 0, AckStatus.UNKNOWN));
                return;
            }

            handler.post(() -> {
                // Cancel any previous pending timeout
                handler.removeCallbacks(connectionTimeoutRunnable);

                this.pendingMacAddress = macAddress;
                this.pendingCommand = resolvedCommand;
                this.commandStartTime = startTime;
                this.activeCallback = callback;
                long timestamp = System.currentTimeMillis();
                this.pendingCommandSource = commandSource;
                commandLogsRepository.insertCommandLogAsync(
                        macAddress,
                        pendingCommand,
                        Constants.COMMAND_INITIATED,
                        timestamp,
                        0L,
                        commandLogId -> this.pendingCommandLogUpdateId = commandLogId
                );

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

    public void sendSecurityCommand(@NonNull String macAddress,
                                    @NonNull BleCommand command,
                                    @Nullable byte[] payload,
                                    @Nullable CommandCallback callback) {
        if (macAddress.isEmpty()) {
            finishSecurityCommand(macAddress, command, Constants.SECURITY_COMMAND_FAILURE, 0L, callback, AckStatus.UNKNOWN);
            return;
        }

        final long startTime = System.currentTimeMillis();

        handler.post(() -> {
            BleDeviceSession session = bleManager != null ? bleManager.getSession(macAddress) : null;
            if (session == null || !session.isConnected()) {
                AppLogger.logToDatabaseAndLogcat(context, TAG,
                        "[SECURITY_CMD] Session null or disconnected for " + macAddress);
                long elapsed = System.currentTimeMillis() - startTime;
                finishSecurityCommand(macAddress, command, Constants.SECURITY_COMMAND_FAILURE, elapsed, callback, AckStatus.UNKNOWN);
                return;
            }

            BleDeviceSession.AckStatusCallback ackStatusCallback = new BleDeviceSession.AckStatusCallback() {
                @Override
                public void onSuccess(@NonNull AckStatus ackStatus) {
                    long elapsed = System.currentTimeMillis() - startTime;
                    finishSecurityCommand(macAddress, command, Constants.COMMAND_SUCCESS, elapsed, callback, ackStatus);
                }

                @Override
                public void onFailure(@NonNull AckStatus ackStatus) {
                    long elapsed = System.currentTimeMillis() - startTime;
                    finishSecurityCommand(macAddress, command, Constants.COMMAND_FAILURE, elapsed, callback, ackStatus);
                }
            };

            session.sendSecurityCommand(command, payload, ackStatusCallback);
        });
    }

    // This function is used in case command is failed/unable to proceed even before triggering the sendCommand.
    // This function ensures the failed events are also logged in CommandLog Repo which never reached till the sendCommand function.
    public void logFailedCommand(@NonNull Vehicle vehicle,
                                 @NonNull VehicleSettings vehicleSettings,
                                 @NonNull CommandActionType actionType,
                                 @NonNull String result,
                                 long actionStartTime,
                                 @NonNull CommandSource commandSource) {
        if (vehicle.getMacAddress() == null || vehicle.getMacAddress().trim().isEmpty()) {
            AppLogger.logToDatabaseAndLogcat(context, TAG, "[COMMAND] Cannot log failed command: missing vehicle MAC.");
            return;
        }

        final String macAddress = vehicle.getMacAddress();
        final long startTime = actionStartTime > 0 ? actionStartTime : System.currentTimeMillis();
        final long timestamp = System.currentTimeMillis();
        final long timeTaken = Math.max(0L, timestamp - startTime);

        commandExecutor.execute(() -> {
            String resolvedCommand = resolveCommandString(vehicleSettings, actionType, false);
            if (resolvedCommand == null || resolvedCommand.trim().isEmpty()) {
                AppLogger.logToDatabaseAndLogcat(context, TAG, "[COMMAND] Cannot log failed command: resolvedCommand is invalid");
                return;
            }

            final String finalCommand = resolvedCommand;
            commandLogsRepository.insertCommandLogAsync(
                    macAddress,
                    finalCommand,
                    result,
                    timestamp,
                    timeTaken,
                    commandLogId -> {
                        if (commandEventRepository != null && commandLogId != null) {
                            commandEventRepository.emitCommandEvent(
                                    macAddress,
                                    finalCommand,
                                    result,
                                    commandLogId,
                                    startTime,
                                    commandSource
                            );
                        }
                    }
            );
        });
    }

    private void finishSecurityCommand(@NonNull String macAddress,
                                       @NonNull BleCommand command,
                                       String result,
                                       long timeTaken,
                                       @Nullable CommandCallback callback,
                                       AckStatus ackStatus) {
        final long timestamp = System.currentTimeMillis();

        AppLogger.logToDatabaseAndLogcat(context, TAG,
                "[SECURITY_CMD] " + command.name() + " (0x"
                        + Integer.toHexString(command.getCommandId() & 0xFF)
                        + ") -> " + ackStatus.getReason());

        commandLogsRepository.insertCommandLogAsync(
                macAddress,
                command.name(),
                ackStatus.getDisplayName(),
                timestamp,
                timeTaken,
                commandLogId -> {
                    // Don't send command events for Security Commands to keep it simple.
//                    if (commandEventRepository != null && commandLogId != null) {
//                        commandEventRepository.emitCommandEvent(macAddress, command.name(), result, commandLogId, commandStartTime);
//                    }
                }
        );


        notifyCallback(callback, new CmdExecResultData(command.name(), result, timeTaken, ackStatus));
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
            case UNKNOWN -> null;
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
                        BleDeviceSession.AckStatusCallback ackStatusCallback = new BleDeviceSession.AckStatusCallback() {
                            @Override
                            public void onSuccess(@NonNull AckStatus ackStatus) {
                                handleResult(formattedCommand, Constants.COMMAND_SUCCESS, ackStatus);
                            }

                            @Override
                            public void onFailure(@NonNull AckStatus ackStatus) {
                                handleResult(formattedCommand, Constants.COMMAND_FAILURE, ackStatus);
                            }
                        };

                        currentSession.sendTextCommand(formattedCommand, ackStatusCallback);
                    } else {
                        AppLogger.logToDatabaseAndLogcat(context, TAG, "[COMMAND] Failed to execute: Session is null or disconnected.");
                        handleResult(commandToSend, Constants.COMMAND_SYSTEM_FAILURE, AckStatus.UNKNOWN);
                    }
                });
            });
        } else {
            AppLogger.logToDatabaseAndLogcat(context, TAG, "[COMMAND] Failed to execute: Session is null or disconnected.");
            handleResult(commandToSend, Constants.COMMAND_SYSTEM_FAILURE, AckStatus.UNKNOWN);
        }
    }

    private void handleResult(String executedCommand, String result, AckStatus ackStatus) {
        handler.removeCallbacks(connectionTimeoutRunnable);

        long timeTaken = commandStartTime > 0 ? Math.max(0L, System.currentTimeMillis() - commandStartTime) : 0L;

        final String targetMac = pendingMacAddress;
        final CommandSource commandSource = pendingCommandSource;
        final CommandCallback callbackToInvoke = activeCallback;
        final Long logIdToUpdate = pendingCommandLogUpdateId;
        final long startTimeMs = commandStartTime;

        if (logIdToUpdate != null) {
            final long nonNullLogId = logIdToUpdate;
            commandLogsRepository.updateCommandLogAsync(
                    nonNullLogId,
                    executedCommand,
                    result,
                    timeTaken,
                    () -> {
                        if (commandEventRepository != null) {
                            commandEventRepository.emitCommandEvent(targetMac, executedCommand, result, nonNullLogId, startTimeMs, commandSource);
                        }
                    }
            );
        }

        // Reset state
        pendingCommand = null;
        pendingMacAddress = null;
        commandStartTime = 0;
        activeCallback = null;
        pendingCommandSource = CommandSource.UNKNOWN;
        pendingCommandLogUpdateId = null;

        notifyCallback(callbackToInvoke, new CmdExecResultData(executedCommand, result, timeTaken, ackStatus));
    }

    private void notifyCallback(@Nullable CommandCallback callback, @NonNull CmdExecResultData payload) {
        if (callback != null) {
            handler.post(() -> callback.onCommandFinished(payload));
        }
    }
}