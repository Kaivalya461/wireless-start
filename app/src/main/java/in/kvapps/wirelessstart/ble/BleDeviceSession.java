package in.kvapps.wirelessstart.ble;

import android.content.Context;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import in.kvapps.wirelessstart.enums.AckStatus;
import in.kvapps.wirelessstart.enums.BleAuthPacket;
import in.kvapps.wirelessstart.enums.BleCommand;
import in.kvapps.wirelessstart.shared.constant.Constants;

public class BleDeviceSession {
    private static final String TAG = Constants.BLE_DEVICE_SESSION_TAG;

    private static final AtomicInteger sequenceCounter = new AtomicInteger(0);
    private final Map<Integer, PendingAck> pendingAcks = new ConcurrentHashMap<>();
    private final Handler timeoutHandler = new Handler(Looper.getMainLooper());

    private final Context context;
    private final BluetoothGatt gatt;
    private final BluetoothGattCharacteristic commandCharacteristic;
    private final String macAddress;
    private final boolean supportsAck;
    private final Handler rssiHandler = new Handler(Looper.getMainLooper());
    private Runnable rssiRunnable;

    public interface AckStatusCallback {
        void onSuccess(AckStatus ackStatus);
        void onFailure(AckStatus ackStatus);
    }

    private record PendingAck(AckStatusCallback callback, Runnable timeoutRunnable) {
    }

    // Updated constructor accepting supportsAck flag
    public BleDeviceSession(Context context, BluetoothGatt gatt, BluetoothGattCharacteristic commandCharacteristic, boolean supportsAck) {
        this.context = context;
        this.gatt = gatt;
        this.commandCharacteristic = commandCharacteristic;
        this.macAddress = gatt != null ? gatt.getDevice().getAddress() : "";
        this.supportsAck = supportsAck;
    }

    public String getMacAddress() {
        return macAddress;
    }

    public BluetoothGatt getGatt() {
        return gatt;
    }

    public boolean isConnected() {
        return gatt != null && commandCharacteristic != null;
    }

    public AckStatusCallback createAckCallback(@Nullable String label,
                                               @Nullable Runnable onSuccess,
                                               @Nullable Runnable onFailure) {
        return new AckStatusCallback() {
            @Override
            public void onSuccess(AckStatus ackStatus) {
                if (label != null) {
                    Log.d(TAG, label + " command ACKed on " + macAddress);
                }
                safeRun(onSuccess);
            }

            @Override
            public void onFailure(AckStatus ackStatus) {
                if (ackStatus == AckStatus.SLOTS_FULL) {
                    String prefix = label != null ? label + " " : "";
                    Log.w(TAG, prefix + "failed: slots full (0x83) on " + macAddress);
                } else if (label != null) {
                    Log.e(TAG, label + " failed/timed out (response code "
                            + ackStatus.getCode() + ") on " + macAddress);
                }
                safeRun(onFailure);
            }
        };
    }

    public void sendCommandWithStatus(byte commandId, byte[] payloadData, AckStatusCallback callback) {
        if (!isConnected()) {
            safeFailure(callback);
            return;
        }

        if (supportsAck) {
            sendAckTrackedCommand(commandId, payloadData, callback);
        } else {
            sendLegacyCommand(commandId, payloadData, callback);
        }
    }

    private void sendAckTrackedCommand(byte commandId, byte[] payloadData, AckStatusCallback callback) {
        int rawSeq = sequenceCounter.incrementAndGet() & 0xFF;
        int seqId = (rawSeq == 0) ? (sequenceCounter.incrementAndGet() & 0xFF) : rawSeq;
        if (seqId == 0) seqId = 1;

        byte[] finalPayload = buildAckPayload(commandId, seqId, payloadData);

        registerPendingAck(seqId, callback);

        boolean success = writePayloadToGatt(finalPayload);
        if (!success) {
            cancelPendingAck(seqId);
            safeFailure(callback);
        }
    }

    private void sendLegacyCommand(byte commandId, byte[] payloadData, AckStatusCallback callback) {
        byte[] finalPayload = buildLegacyPayload(commandId, payloadData);
        boolean success = writePayloadToGatt(finalPayload);

        if (success) {
            if (callback != null) callback.onSuccess(AckStatus.SUCCESS);
        } else {
            safeFailure(callback);
        }
    }

    private byte[] buildAckPayload(byte commandId, int seqId, byte[] payloadData) {
        int payloadLen = (payloadData != null) ? payloadData.length : 0;
        byte[] finalPayload = new byte[2 + payloadLen];
        finalPayload[0] = commandId;
        finalPayload[1] = (byte) seqId;
        if (payloadLen > 0) {
            System.arraycopy(payloadData, 0, finalPayload, 2, payloadLen);
        }
        return finalPayload;
    }

    private byte[] buildLegacyPayload(byte commandId, byte[] payloadData) {
        if (payloadData != null && payloadData.length > 0) {
            return payloadData;
        }
        return new byte[]{commandId};
    }

    private void registerPendingAck(int seqId, AckStatusCallback callback) {
        Runnable timeoutRunnable = () -> {
            pendingAcks.remove(seqId);
            Log.w(TAG, "Command ACK timeout for seqId: " + seqId + " on device " + macAddress);
            safeFailure(callback);
        };

        pendingAcks.put(seqId, new PendingAck(callback, timeoutRunnable));
        timeoutHandler.postDelayed(timeoutRunnable, 2000); // 2-second timeout
    }

    private boolean writePayloadToGatt(byte[] payload) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                int status = gatt.writeCharacteristic(
                        commandCharacteristic,
                        payload,
                        BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                );
                return (status == BluetoothGatt.GATT_SUCCESS);
            } else {
                commandCharacteristic.setValue(payload);
                return gatt.writeCharacteristic(commandCharacteristic);
            }
        } catch (SecurityException e) {
            Log.e(TAG, "Security Exception writing characteristic for " + macAddress, e);
            return false;
        }
    }

    private void safeRun(Runnable action) {
        if (action != null) {
            action.run();
        }
    }

    private void safeFailure(AckStatusCallback callback) {
        if (callback != null) {
            callback.onFailure(AckStatus.FAILED);
        }
    }

    private void cancelPendingAck(int seqId) {
        PendingAck ack = pendingAcks.remove(seqId);
        if (ack != null) {
            timeoutHandler.removeCallbacks(ack.timeoutRunnable);
        }
    }

    public void handleIncomingAck(byte[] data) {
        if (!supportsAck || data == null || data.length < 3) return;

        int cmdId = data[0] & 0xFF;
        int seqId = data[1] & 0xFF;
        int status = data[2] & 0xFF;

        PendingAck pendingAck = pendingAcks.remove(seqId);
        if (pendingAck != null) {
            timeoutHandler.removeCallbacks(pendingAck.timeoutRunnable);

            AckStatus ackStatus = AckStatus.fromCode(data[2]);
            if (ackStatus == AckStatus.SUCCESS) {
                if (pendingAck.callback != null) pendingAck.callback.onSuccess(AckStatus.SUCCESS);
            } else {
                if (ackStatus == AckStatus.SLOTS_FULL) {
                    Log.w(TAG, "Cmd 0x" + Integer.toHexString(cmdId)
                            + " rejected: " + ackStatus.getReason() + " on " + macAddress);
                }
                if (pendingAck.callback != null) pendingAck.callback.onFailure(ackStatus);
            }
        }
    }

    // Force-sync telemetry state to ESP32 using structured ACK tracking
    public void syncTelemetryState(boolean isEnabled) {
        String command = isEnabled ? "TELEMETRY:ON" : "TELEMETRY:OFF";
        sendCommandWithStatus(
                BleCommand.TELEMETRY_STATE.getCommandId(),
                command.getBytes(),
                createAckCallback("Telemetry sync", null, null)
        );
    }

    // Automatically sync current Unix timestamp to ESP32
    public void sendAutoTimeSync() {
        long currentEpochSeconds = System.currentTimeMillis() / 1000;
        String syncCommand = "TIME:" + currentEpochSeconds;
        sendCommandWithStatus(BleCommand.TIME_SYNC.getCommandId(), syncCommand.getBytes(), null);
    }

    // Send Fail-Safe state
    public void syncFailSafeState(boolean isEnabled) {
        String command = isEnabled ? "FAILSAFE:ON" : "FAILSAFE:OFF";
        sendCommandWithStatus(
                BleCommand.FAILSAFE_STATE.getCommandId(),
                command.getBytes(),
                createAckCallback("syncFailSafeState", null, null)
        );
    }

    public void sendScheduledEpoch(long epochSeconds) {
        // Pack epoch into a 4-byte big-endian or little-endian array
        byte[] epochBytes = new byte[4];
        int epochInt = (int) epochSeconds;
        epochBytes[0] = (byte) (epochInt >> 24);
        epochBytes[1] = (byte) (epochInt >> 16);
        epochBytes[2] = (byte) (epochInt >> 8);
        epochBytes[3] = (byte) (epochInt);

        sendCommandWithStatus(
                BleCommand.SCHEDULED_RUN.getCommandId(),
                epochBytes,
                createAckCallback("Scheduled Epoch", null, null)
        );
    }

    public void requestScheduleFromEsp32() {
        sendCommandWithStatus(
                BleCommand.GET_SCHEDULE.getCommandId(),
                "GET_ENG_SCH".getBytes(),
                createAckCallback("GET_ENG_SCH", null, null)
        );
    }

    /**
     * Request the current persistent configuration from the esp32/nRF52 device.
     */
    public void requestVehicleConfig() {
        sendCommandWithStatus(
                BleCommand.GET_CONFIG.getCommandId(),
                "GET_CONFIG".getBytes(),
                createAckCallback("GET_CONFIG", null, null)
        );
    }

    /**
     * Request the current power state from the hardware device.
     */
    public void requestPowerState(Runnable onSuccess, Runnable onFailure) {
        sendCommandWithStatus(
                BleCommand.GET_PWR_STATE.getCommandId(),
                "GET_PWR_STATE".getBytes(),
                createAckCallback("GET_POWER_STATE", onSuccess, onFailure)
        );
    }

    public void resetAllSlots() {
        sendCommandWithStatus(
                BleCommand.RESET_ALL_SLOTS.getCommandId(),
                null,
                createAckCallback("GET_POWER_STATE", null, null)
        );
    }

    /**
     * Send security commands (e.g., ADD_TRUSTED_USER, REVOKE_SLOT, GET_ALL_SLOTS)
     * with optional payload and detailed ACK role codes.
     */
    public void sendSecurityCommand(@NonNull BleCommand bleCommand,
                                    @Nullable byte[] payload,
                                    AckStatusCallback ackStatusCallback) {
        sendCommandWithStatus(
                bleCommand.getCommandId(),
                payload,
                ackStatusCallback
        );
    }

    // Overloaded variant without explicit parameters
    public void requestPowerState() {
        requestPowerState(null, null);
    }

    public boolean requestAuthChallenge() {
        byte[] authReq = BleAuthPacket.AUTH_REQ.getWireBytes();
        return writePayloadToGatt(authReq);
    }

    public boolean sendAuthChallengeResponse(byte[] payload) {
        return writePayloadToGatt(payload);
    }

    public void sendTextCommand(String commandText, AckStatusCallback ackStatusCallback) {
        if (commandText == null || commandText.isEmpty()) {
            return;
        }

        // Resolve string to enum, then grab its byte ID
        BleCommand command = BleCommand.resolve(commandText);
        sendCommandWithStatus(
                command.getCommandId(),
                commandText.getBytes(),
                ackStatusCallback
        );
    }

    public void startRssiPolling() {
        if (rssiRunnable != null) return;

        rssiRunnable = new Runnable() {
            @Override
            public void run() {
                if (gatt != null) {
                    try { gatt.readRemoteRssi(); } catch (SecurityException ignored) {}
                }
                rssiHandler.postDelayed(this, 400);
            }
        };
        rssiHandler.post(rssiRunnable);
    }

    public void stopRssiPolling() {
        if (rssiHandler != null && rssiRunnable != null) {
            rssiHandler.removeCallbacks(rssiRunnable);
            rssiRunnable = null;
        }
    }

    // Executes initialization commands sequentially with built-in spacing
    public void syncInitializationSequence(Runnable... tasks) {
        if (tasks == null || tasks.length == 0) return;

        long delayInMillis = 40L;
        Log.i(TAG, "syncInitializationSequence triggered, No. of Tasks: " + tasks.length + ", Delay in Millis between each: " + delayInMillis);
        Handler handler = new Handler(Looper.getMainLooper());
        for (int i = 0; i < tasks.length; i++) {
            final Runnable task = tasks[i];
            long delayMillis = i * delayInMillis;
            handler.postDelayed(() -> {
                if (isConnected()) {
                    task.run();
                }
            }, delayMillis);
        }
    }

    public BluetoothGattCharacteristic getCommandCharacteristic() {
        return commandCharacteristic;
    }
}