package in.kvapps.wirelessstart.viewmodel;

import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import in.kvapps.wirelessstart.model.BleDeviceItem;
import in.kvapps.wirelessstart.ui.ScanVehiclesUiState;

public class ScanVehiclesViewModel extends ViewModel {

    public static final long UPDATE_DEBOUNCE_MS = 180L;
    public static final long CLAIM_WINDOW_MS = 15_000L;
    public static final int TIMER_PROGRESS_MAX = 1000;

    private final MutableLiveData<ScanVehiclesUiState> uiState =
            new MutableLiveData<>(ScanVehiclesUiState.initial());

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Map<String, BleDeviceItem> devicesByMac = new LinkedHashMap<>();
    private final Set<String> claimedMacs = new HashSet<>();

    private ScanVehiclesUiState.Mode mode = ScanVehiclesUiState.Mode.SCAN_LIST;
    private boolean scanning = true;
    private boolean connecting = false;
    private boolean confirmingClaimRequest = false;
    @Nullable
    private String selectedMac;
    @Nullable
    private BleDeviceItem pendingClaimDevice;
    private int countdownSeconds = 15;
    private int timerProgress = TIMER_PROGRESS_MAX;
    @Nullable
    private String statusMessage;
    private ScanVehiclesUiState.StatusTone statusTone = ScanVehiclesUiState.StatusTone.NONE;
    @Nullable
    private String terminalTitle;
    @Nullable
    private String terminalMessage;

    private boolean flushScheduled = false;
    @Nullable
    private CountDownTimer claimTimer;

    private final Runnable flushDevicesRunnable = () -> {
        flushScheduled = false;
        if (mode != ScanVehiclesUiState.Mode.SCAN_LIST) return;
        publishState();
    };

    @NonNull
    public LiveData<ScanVehiclesUiState> getUiState() {
        return uiState;
    }

    public void startFreshScan() {
        if (isTerminal()) return;
        cancelClaimTimer();
        cancelPendingFlush();
        devicesByMac.clear();
        claimedMacs.clear();
        selectedMac = null;
        pendingClaimDevice = null;
        connecting = false;
        confirmingClaimRequest = false;
        scanning = true;
        mode = ScanVehiclesUiState.Mode.SCAN_LIST;
        clearStatusInternal();
        publishState();
    }

    public void setScanning(boolean isScanning) {
        if (isTerminal() || mode != ScanVehiclesUiState.Mode.SCAN_LIST) return;
        this.scanning = isScanning;
        publishState();
    }

    public void addOrUpdateDevice(@NonNull BleDeviceItem item) {
        if (isTerminal() || mode != ScanVehiclesUiState.Mode.SCAN_LIST) return;
        String normMac = normalizeMac(item.getMacAddress());
        if (normMac.isEmpty()) return;
        devicesByMac.put(normMac, item);
        scheduleFlush();
    }

    public void selectDevice(@NonNull BleDeviceItem item) {
        if (isTerminal() || mode != ScanVehiclesUiState.Mode.SCAN_LIST) return;
        String normMac = normalizeMac(item.getMacAddress());
        if (normMac.isEmpty()) return;
        selectedMac = item.getMacAddress();
        connecting = false;
        clearStatusInternal();
        publishState();
    }

    @Nullable
    public BleDeviceItem getSelectedDevice() {
        if (selectedMac == null) return null;
        return devicesByMac.get(normalizeMac(selectedMac));
    }

    public void markConnecting() {
        if (isTerminal() || mode != ScanVehiclesUiState.Mode.SCAN_LIST || selectedMac == null) return;
        connecting = true;
        clearStatusInternal();
        publishState();
    }

    public void resetConnecting() {
        if (isTerminal() || mode != ScanVehiclesUiState.Mode.SCAN_LIST) return;
        connecting = false;
        publishState();
    }

    public void showConnectError(@NonNull String message, boolean clearSelection) {
        if (isTerminal()) return;
        if (clearSelection) {
            selectedMac = null;
        }
        connecting = false;
        statusMessage = message;
        statusTone = ScanVehiclesUiState.StatusTone.ERROR;
        publishState();
    }

    public void clearStatus() {
        if (statusTone == ScanVehiclesUiState.StatusTone.NONE && statusMessage == null) return;
        clearStatusInternal();
        publishState();
    }

    public void markDeviceClaimed(@NonNull String macAddress) {
        if (isTerminal()) return;
        String normMac = normalizeMac(macAddress);
        if (normMac.isEmpty()) return;
        claimedMacs.add(normMac);
        publishState();
    }

    public boolean isDeviceClaimed(@Nullable String macAddress) {
        String normMac = normalizeMac(macAddress);
        return !normMac.isEmpty() && claimedMacs.contains(normMac);
    }

    public void enterClaimCountdown(@NonNull BleDeviceItem device) {
        if (isTerminal()) return;
        cancelPendingFlush();
        cancelClaimTimer();

        mode = ScanVehiclesUiState.Mode.CONFIRMING_CLAIM;
        scanning = false;
        connecting = false;
        confirmingClaimRequest = false;
        pendingClaimDevice = device;
        selectedMac = device.getMacAddress();
        countdownSeconds = (int) (CLAIM_WINDOW_MS / 1000L);
        timerProgress = TIMER_PROGRESS_MAX;
        clearStatusInternal();
        publishState();

        claimTimer = new CountDownTimer(CLAIM_WINDOW_MS, 50L) {
            @Override
            public void onTick(long millisUntilFinished) {
                if (isTerminal() || mode != ScanVehiclesUiState.Mode.CONFIRMING_CLAIM) return;
                countdownSeconds = (int) Math.max(1L, (millisUntilFinished + 999L) / 1000L);
                timerProgress = (int) Math.max(
                        0L,
                        Math.min(TIMER_PROGRESS_MAX, (millisUntilFinished * TIMER_PROGRESS_MAX) / CLAIM_WINDOW_MS)
                );
                publishState();
            }

            @Override
            public void onFinish() {
                if (isTerminal() || mode != ScanVehiclesUiState.Mode.CONFIRMING_CLAIM) return;
                countdownSeconds = 0;
                timerProgress = 0;
                showClaimTimeout("Failed to claim the vehicle within the allowed time. Please try again");
            }
        }.start();
    }

    @Nullable
    public BleDeviceItem getDeviceForConfirmClaim() {
        if (pendingClaimDevice != null) return pendingClaimDevice;
        return getSelectedDevice();
    }

    public void markConfirmingClaim() {
        if (isTerminal()) return;
        cancelClaimTimer();
        confirmingClaimRequest = true;
        statusMessage = "Sending configuration request...";
        statusTone = ScanVehiclesUiState.StatusTone.INFO;
        publishState();
    }

    public void showClaimSuccess(@NonNull String vehicleName) {
        cancelClaimTimer();
        cancelPendingFlush();
        mode = ScanVehiclesUiState.Mode.TERMINAL_SUCCESS;
        scanning = false;
        connecting = false;
        confirmingClaimRequest = false;
        clearStatusInternal();
        terminalTitle = null;
        terminalMessage = vehicleName + " added successfully";
        publishState();
    }

    public void showClaimTimeout(@NonNull String message) {
        cancelClaimTimer();
        cancelPendingFlush();
        mode = ScanVehiclesUiState.Mode.TERMINAL_TIMEOUT;
        scanning = false;
        connecting = false;
        confirmingClaimRequest = false;
        clearStatusInternal();
        terminalTitle = null;
        terminalMessage = message;
        publishState();
    }

    private boolean isTerminal() {
        return mode == ScanVehiclesUiState.Mode.TERMINAL_SUCCESS
                || mode == ScanVehiclesUiState.Mode.TERMINAL_TIMEOUT;
    }

    private void clearStatusInternal() {
        statusMessage = null;
        statusTone = ScanVehiclesUiState.StatusTone.NONE;
    }

    private void scheduleFlush() {
        if (flushScheduled) return;
        flushScheduled = true;
        mainHandler.postDelayed(flushDevicesRunnable, UPDATE_DEBOUNCE_MS);
    }

    private void cancelPendingFlush() {
        mainHandler.removeCallbacks(flushDevicesRunnable);
        flushScheduled = false;
    }

    private void cancelClaimTimer() {
        if (claimTimer != null) {
            claimTimer.cancel();
            claimTimer = null;
        }
    }

    private void publishState() {
        ScanVehiclesUiState snapshot = new ScanVehiclesUiState(
                mode,
                scanning,
                connecting,
                confirmingClaimRequest,
                Collections.unmodifiableList(new ArrayList<>(devicesByMac.values())),
                selectedMac,
                Collections.unmodifiableSet(new HashSet<>(claimedMacs)),
                pendingClaimDevice,
                countdownSeconds,
                timerProgress,
                statusMessage,
                statusTone,
                terminalTitle,
                terminalMessage
        );
        uiState.setValue(snapshot);
    }

    @Override
    protected void onCleared() {
        cancelClaimTimer();
        cancelPendingFlush();
        super.onCleared();
    }

    @NonNull
    private static String normalizeMac(@Nullable String mac) {
        return mac == null ? "" : mac.trim().toUpperCase(Locale.ROOT);
    }
}