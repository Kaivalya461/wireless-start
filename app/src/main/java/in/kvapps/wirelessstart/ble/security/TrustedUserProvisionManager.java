package in.kvapps.wirelessstart.ble.security;

import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.inject.Inject;
import javax.inject.Singleton;

import dagger.hilt.android.qualifiers.ApplicationContext;
import in.kvapps.wirelessstart.ble.BleCommandManager;
import in.kvapps.wirelessstart.ble.BleDeviceSession;
import in.kvapps.wirelessstart.ble.BleManager;
import in.kvapps.wirelessstart.dto.CmdExecResultData;
import in.kvapps.wirelessstart.enums.AckStatus;
import in.kvapps.wirelessstart.enums.BleCommand;
import in.kvapps.wirelessstart.shared.Constants;
import in.kvapps.wirelessstart.util.AppLogger;

@Singleton
public class TrustedUserProvisionManager {

    private static final String TAG = "TrustedUserProvisionMgr";
    private static final long PROVISION_TIMEOUT_MS = 8000L;
    private static class PendingProvision {
        final TrustedUserProvisionCallback callback;
        final Runnable timeoutRunnable;
        boolean commandSent = false;

        PendingProvision(@NonNull TrustedUserProvisionCallback callback,
                         @NonNull Runnable timeoutRunnable) {
            this.callback = callback;
            this.timeoutRunnable = timeoutRunnable;
        }
    }

    private final Context context;
    private final BleCommandManager bleCommandManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Map<String, PendingProvision> pendingProvisions = new ConcurrentHashMap<>();

    @Inject
    public TrustedUserProvisionManager(@NonNull @ApplicationContext Context context,
                                       @NonNull BleCommandManager bleCommandManager) {
        this.context = context.getApplicationContext();
        this.bleCommandManager = bleCommandManager;
    }

    public void provisionTrustedSlotOverBle(@NonNull String macAddress,
                                            @NonNull TrustedUserProvisionCallback callback) {
        String normMac = normalizeMac(macAddress);
        if (normMac.isEmpty() || !BluetoothAdapter.checkBluetoothAddress(normMac)) {
            mainHandler.post(() -> callback.onError("Invalid MAC address"));
            return;
        }

        cancelProvision(normMac);

        Runnable timeoutRunnable = () -> {
            PendingProvision expired = pendingProvisions.remove(normMac);
            if (expired != null) {
                log("Add trusted user timed out for [" + normMac + "]");
                expired.callback.onError("Timeout waiting for firmware response");
            }
        };

        PendingProvision pending = new PendingProvision(callback, timeoutRunnable);
        pendingProvisions.put(normMac, pending);
        mainHandler.postDelayed(timeoutRunnable, PROVISION_TIMEOUT_MS);

        dispatchIfPending(normMac, callback);
    }

    public void dispatchIfPending(@NonNull String rawMac, @NonNull TrustedUserProvisionCallback callback) {
        String normMac = normalizeMac(rawMac);
        PendingProvision pending = pendingProvisions.get(normMac);
        if (pending == null || pending.commandSent) {
            return;
        }

        pending.commandSent = true;
        bleCommandManager.sendSecurityCommand(
                normMac,
                BleCommand.ADD_TRUSTED_USER,
                BleCommand.ADD_TRUSTED_USER.getDisplayText().getBytes(),
                (resultPayload) -> handleAddTrustedUserCommandResult(normMac, resultPayload)
        );
    }

    private void handleAddTrustedUserCommandResult(@NonNull String normMac,
                                                   CmdExecResultData resultPayload) {
        if (resultPayload == null || resultPayload.getResult() == null) {
            return;
        }

        AckStatus ackStatus = resultPayload.getAckStatus();
        if (ackStatus == AckStatus.SUCCESS) {
            log("ACK success for " + BleCommand.ADD_TRUSTED_USER.getDisplayText()
                    + " on [" + normMac + "]; waiting for SLOT_PROVISIONED notification");
        } else if (ackStatus == AckStatus.SLOTS_FULL) {
            failProvision(normMac, "Slots are Full");
        } else {
            String reason = (ackStatus != null && ackStatus != AckStatus.UNKNOWN)
                    ? ackStatus.getReason()
                    : "Failed to provision slot";
            failProvision(normMac, reason);
        }
    }

    public boolean handleNotification(@NonNull String rawMac, @NonNull byte[] data) {
        String normMac = normalizeMac(rawMac);
        PendingProvision pending = pendingProvisions.get(normMac);
        if (pending == null) {
            return false;
        }

        ProvisionedSlotResult provisioned = ProvisionedSlotResult.parseNotification(data);
        if (provisioned != null) {
            PendingProvision removed = pendingProvisions.remove(normMac);
            if (removed != null) {
                mainHandler.removeCallbacks(removed.timeoutRunnable);
                log("Trusted slot provisioned on [" + normMac + "] -> slotId=" + provisioned.getSlotId());
                mainHandler.post(() -> removed.callback.onProvisioned(provisioned));
            }
            return true;
        }

        String text = new String(data, StandardCharsets.UTF_8).trim();
        if ("ERR:NOT_OWNER".equals(text) || "ERR:UNAUTH".equals(text)) {
            failProvision(normMac, "Owner authentication required on device");
            return true;
        }
        if ("ERR:SLOTS_FULL".equals(text) || "ERR:SLOT_ALLOC".equals(text)) {
            failProvision(normMac, "No free auth slots available on device");
            return true;
        }

        return false;
    }

    public void failProvision(@NonNull String rawMac, @NonNull String reason) {
        String normMac = normalizeMac(rawMac);
        PendingProvision removed = pendingProvisions.remove(normMac);
        if (removed != null) {
            mainHandler.removeCallbacks(removed.timeoutRunnable);
            log("Add trusted user failed on [" + normMac + "]: " + reason);
            mainHandler.post(() -> removed.callback.onError(reason));
        }
    }

    public void cancelProvision(@NonNull String rawMac) {
        String normMac = normalizeMac(rawMac);
        PendingProvision removed = pendingProvisions.remove(normMac);
        if (removed != null) {
            mainHandler.removeCallbacks(removed.timeoutRunnable);
        }
    }

    public void cancelAll() {
        for (String mac : new ArrayList<>(pendingProvisions.keySet())) {
            cancelProvision(mac);
        }
    }

    public boolean hasPendingProvision(@NonNull String rawMac) {
        String normMac = normalizeMac(rawMac);
        return !normMac.isEmpty() && pendingProvisions.containsKey(normMac);
    }

    private void log(@NonNull String msg) {
        AppLogger.logToDatabaseAndLogcat(context, TAG, msg);
    }

    @NonNull
    private String normalizeMac(@Nullable String mac) {
        return mac == null ? "" : mac.trim().toUpperCase(Locale.ROOT);
    }
}