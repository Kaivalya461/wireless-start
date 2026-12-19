package in.kvapps.wirelessstart.ble.security;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothStatusCodes;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import javax.inject.Inject;
import javax.inject.Singleton;

import dagger.hilt.android.qualifiers.ApplicationContext;
import in.kvapps.wirelessstart.ble.BleDeviceSession;
import in.kvapps.wirelessstart.ble.BleManager;
import in.kvapps.wirelessstart.ble.VehicleEventRepository;
import in.kvapps.wirelessstart.dto.VehicleEventData;
import in.kvapps.wirelessstart.dto.VehicleInitialConfigDto;
import in.kvapps.wirelessstart.enums.BleCommand;
import in.kvapps.wirelessstart.enums.VehicleEventType;
import in.kvapps.wirelessstart.util.AppLogger;

@Singleton
public class OwnerClaimManager implements VehicleEventRepository.VehicleEventListener {
    private static final String TAG = "OwnerClaimManager";
    private static final long CLAIM_TIMEOUT_MS = 8000L;
    private static final long CONFIRM_CONFIG_TIMEOUT_MS = 15000L;
    private static final long PENDING_CLAIM_CHECK_WAIT_DELAY_MS = 1000L;

    private static class PendingClaim {
        final OwnerClaimCallback callback;
        Runnable timeoutRunnable;
        boolean commandSent = false;
        boolean configRequested = false;
        @Nullable
        ProvisionedSlotResult provisionedSlot;

        PendingClaim(@NonNull OwnerClaimCallback callback, @NonNull Runnable timeoutRunnable) {
            this.callback = callback;
            this.timeoutRunnable = timeoutRunnable;
        }
    }

    private final Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicInteger seqCounter = new AtomicInteger(1);
    private final Map<String, PendingClaim> pendingClaims = new ConcurrentHashMap<>();
    private final BleManager bleManager;

    @Override
    public void onVehicleEvent(String macAddress, VehicleEventType vehicleEventType, VehicleEventData vehicleEventData) {
        if (vehicleEventType == null || macAddress == null) {
            return;
        }

        handleVehicleBLEEvents(macAddress, vehicleEventType);
    }

    @Inject
    public OwnerClaimManager(@NonNull @ApplicationContext Context context,
                             @NonNull BleManager bleManager) {
        this.context = context.getApplicationContext();
        this.bleManager = bleManager;
        VehicleEventRepository.getInstance().addListener(this);
    }

    public void claimOwnerOverBle(@NonNull String macAddress, @NonNull OwnerClaimCallback callback) {
        String normMac = normalizeMac(macAddress);
        if (normMac.isEmpty() || !BluetoothAdapter.checkBluetoothAddress(normMac)) {
            mainHandler.post(() -> callback.onError("Invalid MAC address"));
            return;
        }

        if (!bleManager.isBluetoothEnabled()) {
            mainHandler.post(() -> callback.onError("Bluetooth is off"));
            return;
        }

        cancelClaim(normMac);

        Runnable timeoutRunnable = () -> {
            PendingClaim expired = pendingClaims.remove(normMac);
            if (expired != null) {
                log("Owner claim timed out for [" + normMac + "]");
                mainHandler.post(() -> expired.callback.onError("Timeout waiting for firmware response"));
            }
        };

        PendingClaim pending = new PendingClaim(callback, timeoutRunnable);
        pendingClaims.put(normMac, pending);
        mainHandler.postDelayed(timeoutRunnable, CLAIM_TIMEOUT_MS);

        bleManager.onboardConnect(normMac);
    }

    public void confirmClaimAndFetchConfig(@NonNull String rawMac) {
        String normMac = normalizeMac(rawMac);
        PendingClaim pending = pendingClaims.get(normMac);
        if (pending == null) {
            mainHandler.post(() -> {
                // No active pending claim session for this MAC
            });
            return;
        }

        if (pending.provisionedSlot == null) {
            failClaim(normMac, "No provisioned slot available to confirm");
            return;
        }

        BleDeviceSession session = bleManager.getSession(normMac);
        if (session != null && session.isConnected()) {
            mainHandler.postDelayed(session::requestVehicleConfig, 1000L);
            pending.configRequested = true;
            rescheduleTimeout(normMac, pending, CONFIRM_CONFIG_TIMEOUT_MS,
                    "Timed out waiting for vehicle configuration");
            return;
        }

        failClaim(normMac, "GATT characteristic unavailable for GET_CONFIG");
    }

    public void dispatchIfPending(@NonNull String rawMac,
                                  @Nullable BluetoothGatt gatt,
                                  @Nullable BluetoothGattCharacteristic characteristic) {
        String normMac = normalizeMac(rawMac);
        PendingClaim pending = pendingClaims.get(normMac);
        if (pending == null || pending.commandSent) {
            return;
        }

        if (gatt == null || characteristic == null) {
            failClaim(normMac, "GATT characteristic unavailable");
            return;
        }

        if (sendTextCommand(normMac, gatt, characteristic, "CLAIM_OWNER")) {
            pending.commandSent = true;
        } else {
            failClaim(normMac, "Failed to write CLAIM_OWNER");
        }
    }

    private boolean sendTextCommand(@NonNull String normMac,
                                    @NonNull BluetoothGatt gatt,
                                    @NonNull BluetoothGattCharacteristic characteristic,
                                    @NonNull String commandText) {
        if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            log("Missing BLUETOOTH_CONNECT permission for [" + normMac + "]");
            return false;
        }

        byte cmdId = BleCommand.GENERIC_TEXT.getCommandId();
        int rawSeq = seqCounter.getAndIncrement() & 0xFF;
        byte seqId = (byte) (rawSeq == 0 ? seqCounter.getAndIncrement() & 0xFF : rawSeq);
        if (seqId == 0) seqId = 1;

        byte[] cmdBytes = commandText.getBytes(StandardCharsets.UTF_8);
        byte[] packet = new byte[2 + cmdBytes.length];
        packet[0] = cmdId;
        packet[1] = seqId;
        System.arraycopy(cmdBytes, 0, packet, 2, cmdBytes.length);

        try {
            boolean written;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                written = (gatt.writeCharacteristic(
                        characteristic,
                        packet,
                        BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                ) == BluetoothStatusCodes.SUCCESS);
            } else {
                characteristic.setValue(packet);
                written = gatt.writeCharacteristic(characteristic);
            }

            if (written) {
                log("Sent " + commandText + " to [" + normMac + "]");
            }
            return written;
        } catch (SecurityException e) {
            log("Security exception writing " + commandText + " to [" + normMac + "]: " + e.getMessage());
            return false;
        }
    }

    public boolean handleNotification(@NonNull String rawMac, @NonNull byte[] data) {
        String normMac = normalizeMac(rawMac);
        PendingClaim pending = pendingClaims.get(normMac);
        if (pending == null) {
            return false;
        }

        ProvisionedSlotResult provisioned = ProvisionedSlotResult.parseNotification(data);
        if (provisioned != null) {
            pending.provisionedSlot = provisioned;
            rescheduleTimeout(normMac, pending, CONFIRM_CONFIG_TIMEOUT_MS,
                    "Failed to claim the vehicle within allowed 15sec window. Please try again");
            log("Received Owner claim slot on [" + normMac + "] -> slotId=" + provisioned.getSlotId());
            mainHandler.post(() -> pending.callback.onOwnerSlotProvisioned(provisioned));
            return true;
        }

        String text = new String(data, StandardCharsets.UTF_8).trim();
        if (ProvisionedSlotResult.ERR_ALREADY_CLAIMED.equals(text)) {
            PendingClaim removed = pendingClaims.remove(normMac);
            if (removed != null) {
                mainHandler.removeCallbacks(removed.timeoutRunnable);
                log("Device [" + normMac + "] is already claimed");
                mainHandler.post(removed.callback::onAlreadyClaimed);
            }
            return true;
        }

        if (ProvisionedSlotResult.ERR_SLOT_ALLOC.equals(text)) {
            failClaim(normMac, "Firmware failed to allocate owner slot");
            return true;
        }

        // Handle Vehicle Configuration Response (CONF:Name,StartEn,StopEn,BattEn,PowerSwitchEn,SupportsAck)
        Log.i(TAG, "before text.startsWith CONF");
        if (text.startsWith("CONF:")) {
            try {
                String configData = text.substring(5);
                String[] parts = configData.split(",");

                if (parts.length >= 4) {
                    String deviceName = parts[0].trim();
                    boolean startEnabled = "1".equals(parts[1].trim());
                    boolean stopEnabled = "1".equals(parts[2].trim());
                    boolean battEnabled = "1".equals(parts[3].trim());
                    boolean powerSwitchEnabled = (parts.length > 4) && "1".equals(parts[4].trim());
                    boolean supportsAck = (parts.length > 5) && "1".equals(parts[5].trim());

                    VehicleInitialConfigDto dto = new VehicleInitialConfigDto(
                            normMac,
                            deviceName,
                            startEnabled,
                            stopEnabled,
                            battEnabled,
                            powerSwitchEnabled,
                            supportsAck
                    );

                    ProvisionedSlotResult slotResult = pending.provisionedSlot;
                    PendingClaim removed = pendingClaims.remove(normMac);
                    if (removed != null) {
                        mainHandler.removeCallbacks(removed.timeoutRunnable);
                    }

                    log("Config received for [" + normMac + "] -> Name: " + deviceName
                            + " | SupportsAck: " + supportsAck + " | Raw: " + text);

                    if (slotResult != null) {
                        mainHandler.post(() -> {
                            // Disconnect the current session so that initialConfig updates are fetched during next connect
                            bleManager.disconnect(dto.macAddress());
                            removed.callback.onInitialConfigReceived(dto, slotResult);
                        });
                    } else {
                        failClaim(normMac, "Configuration received without provisioned slot");
                    }
                } else {
                    failClaim(normMac, "Malformed vehicle configuration payload: " + text);
                }
            } catch (Exception e) {
                failClaim(normMac, "Failed to parse vehicle configuration payload from " + normMac);
            }
            return true;
        }

        return false;
    }

    private void rescheduleTimeout(@NonNull String normMac,
                                   @NonNull PendingClaim pending,
                                   long timeoutMs,
                                   @NonNull String timeoutReason) {
        mainHandler.removeCallbacks(pending.timeoutRunnable);
        Runnable nextTimeout = () -> {
            PendingClaim expired = pendingClaims.remove(normMac);
            if (expired != null) {
                log(timeoutReason + " for [" + normMac + "]");
                mainHandler.post(() -> expired.callback.onError(timeoutReason));
            }
        };
        pending.timeoutRunnable = nextTimeout;
        mainHandler.postDelayed(nextTimeout, timeoutMs);
    }

    public void failClaim(@NonNull String rawMac, @NonNull String reason) {
        String normMac = normalizeMac(rawMac);
        PendingClaim removed = pendingClaims.remove(normMac);
        if (removed != null) {
            mainHandler.removeCallbacks(removed.timeoutRunnable);
            log("Owner claim failed on [" + normMac + "]: " + reason);
            mainHandler.post(() -> removed.callback.onError(reason));
        }
    }

    public void cancelClaim(@NonNull String rawMac) {
        String normMac = normalizeMac(rawMac);
        PendingClaim removed = pendingClaims.remove(normMac);
        if (removed != null) {
            mainHandler.removeCallbacks(removed.timeoutRunnable);
        }
    }

    public void cancelAll() {
        for (String mac : new ArrayList<>(pendingClaims.keySet())) {
            cancelClaim(mac);
        }
    }

    private void log(@NonNull String msg) {
        AppLogger.logToDatabaseAndLogcat(context, "OwnerClaimManager", msg);
    }

    @NonNull
    private String normalizeMac(@Nullable String mac) {
        return mac == null ? "" : mac.trim().toUpperCase(Locale.ROOT);
    }

    public boolean hasPendingClaim(@NonNull String rawMac) {
        String normMac = normalizeMac(rawMac);
        return !normMac.isEmpty() && pendingClaims.containsKey(normMac);
    }

    private void handleVehicleBLEEvents(@NonNull String macAddress,
                                            @NonNull VehicleEventType vehicleEventType) {
        switch (vehicleEventType) {
            case LINK_LOSS_DISCONNECT:
                cancelClaim(macAddress);
                break;

            case CONNECTION_SUCCESS:
                Log.d(TAG, "CONNECTION_SUCCESS with Authentication");
                // Do Nothing
                break;

            case CONNECTION_SUCCESS_NO_AUTH:
                String normMac = normalizeMac(macAddress);
                PendingClaim pending = pendingClaims.get(normMac);
                if (pending != null && !pending.commandSent) {
                    Log.d(TAG, "CONNECTION_SUCCESS_NO_AUTH Received with pending Claim, dispatching.");
                    BleDeviceSession session = bleManager.getSession(normMac);
                    BluetoothGatt gatt = session != null ? session.getGatt() : null;
                    BluetoothGattCharacteristic characteristic =
                            session != null ? session.getCommandCharacteristic() : null;

                    mainHandler.postDelayed(
                            () -> dispatchIfPending(normMac, gatt, characteristic),
                            PENDING_CLAIM_CHECK_WAIT_DELAY_MS
                    );
                }
                break;

            default:
                break;
        }
    }
}