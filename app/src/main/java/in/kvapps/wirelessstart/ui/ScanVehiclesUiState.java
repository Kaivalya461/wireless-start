package in.kvapps.wirelessstart.ui;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.Set;

import in.kvapps.wirelessstart.model.BleDeviceItem;

public class ScanVehiclesUiState {

    public enum Mode {
        SCAN_LIST,
        CONFIRMING_CLAIM,
        TERMINAL_SUCCESS,
        TERMINAL_TIMEOUT
    }

    public enum StatusTone {
        NONE,
        INFO,
        ERROR
    }

    @NonNull
    private final Mode mode;
    private final boolean scanning;
    private final boolean connecting;
    private final boolean confirmingClaimRequest;
    @NonNull
    private final List<BleDeviceItem> devices;
    @Nullable
    private final String selectedMac;
    @NonNull
    private final Set<String> claimedMacs;
    @Nullable
    private final BleDeviceItem pendingClaimDevice;
    private final int countdownSeconds;
    private final int timerProgress;
    @Nullable
    private final String statusMessage;
    @NonNull
    private final StatusTone statusTone;
    @Nullable
    private final String terminalTitle;
    @Nullable
    private final String terminalMessage;

    public ScanVehiclesUiState(@NonNull Mode mode,
                               boolean scanning,
                               boolean connecting,
                               boolean confirmingClaimRequest,
                               @NonNull List<BleDeviceItem> devices,
                               @Nullable String selectedMac,
                               @NonNull Set<String> claimedMacs,
                               @Nullable BleDeviceItem pendingClaimDevice,
                               int countdownSeconds,
                               int timerProgress,
                               @Nullable String statusMessage,
                               @NonNull StatusTone statusTone,
                               @Nullable String terminalTitle,
                               @Nullable String terminalMessage) {
        this.mode = mode;
        this.scanning = scanning;
        this.connecting = connecting;
        this.confirmingClaimRequest = confirmingClaimRequest;
        this.devices = devices;
        this.selectedMac = selectedMac;
        this.claimedMacs = claimedMacs;
        this.pendingClaimDevice = pendingClaimDevice;
        this.countdownSeconds = countdownSeconds;
        this.timerProgress = timerProgress;
        this.statusMessage = statusMessage;
        this.statusTone = statusTone;
        this.terminalTitle = terminalTitle;
        this.terminalMessage = terminalMessage;
    }

    public static ScanVehiclesUiState initial() {
        return new ScanVehiclesUiState(
                Mode.SCAN_LIST,
                true,
                false,
                false,
                Collections.emptyList(),
                null,
                Collections.emptySet(),
                null,
                15,
                1000,
                null,
                StatusTone.NONE,
                null,
                null
        );
    }

    @NonNull public Mode getMode() { return mode; }
    public boolean isScanning() { return scanning; }
    public boolean isConnecting() { return connecting; }
    public boolean isConfirmingClaimRequest() { return confirmingClaimRequest; }
    @NonNull public List<BleDeviceItem> getDevices() { return devices; }
    @Nullable public String getSelectedMac() { return selectedMac; }
    @NonNull public Set<String> getClaimedMacs() { return claimedMacs; }
    @Nullable public BleDeviceItem getPendingClaimDevice() { return pendingClaimDevice; }
    public int getCountdownSeconds() { return countdownSeconds; }
    public int getTimerProgress() { return timerProgress; }
    @Nullable public String getStatusMessage() { return statusMessage; }
    @NonNull public StatusTone getStatusTone() { return statusTone; }
    @Nullable public String getTerminalTitle() { return terminalTitle; }
    @Nullable public String getTerminalMessage() { return terminalMessage; }
}