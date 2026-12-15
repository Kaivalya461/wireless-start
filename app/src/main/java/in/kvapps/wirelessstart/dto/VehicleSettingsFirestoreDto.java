package in.kvapps.wirelessstart.dto;

import androidx.annotation.NonNull;

import in.kvapps.wirelessstart.enums.SignalState;
import in.kvapps.wirelessstart.model.VehicleSettings;

public class VehicleSettingsFirestoreDto {

    private int startPulseDuration;
    private int stopPulseDuration;
    private boolean startEngineEnabled = true;
    private boolean stopEngineEnabled;
    private boolean powerSwitchEnabled;

    @NonNull
    private String controlType = "START_STOP";

    private boolean supportsAck;
    private int connectRssiThreshold = SignalState.MEDIUM_HIGH.getRssiLimit();
    private int disconnectRssiThreshold = SignalState.MEDIUM_HIGH.getRssiLimit() - 10;

    public VehicleSettingsFirestoreDto() {
    }

    public VehicleSettingsFirestoreDto(int startPulseDuration,
                                       int stopPulseDuration,
                                       boolean startEngineEnabled,
                                       boolean stopEngineEnabled,
                                       boolean powerSwitchEnabled,
                                       @NonNull String controlType,
                                       boolean supportsAck,
                                       int connectRssiThreshold,
                                       int disconnectRssiThreshold) {
        this.startPulseDuration = startPulseDuration;
        this.stopPulseDuration = stopPulseDuration;
        this.startEngineEnabled = startEngineEnabled;
        this.stopEngineEnabled = stopEngineEnabled;
        this.powerSwitchEnabled = powerSwitchEnabled;
        this.controlType = controlType;
        this.supportsAck = supportsAck;
        this.connectRssiThreshold = connectRssiThreshold;
        this.disconnectRssiThreshold = disconnectRssiThreshold;
    }

    @NonNull
    public static VehicleSettingsFirestoreDto fromEntity(@NonNull VehicleSettings entity) {
        return new VehicleSettingsFirestoreDto(
                entity.getStartPulseDuration(),
                entity.getStopPulseDuration(),
                entity.isStartEngineEnabled(),
                entity.isStopEngineEnabled(),
                entity.isPowerSwitchEnabled(),
                entity.getControlType(),
                entity.isSupportsAck(),
                entity.getConnectRssiThreshold(),
                entity.getDisconnectRssiThreshold()
        );
    }

    @NonNull
    public VehicleSettings toEntity(@NonNull String vehicleId) {
        return new VehicleSettings(
                vehicleId,
                startPulseDuration,
                stopPulseDuration,
                startEngineEnabled,
                stopEngineEnabled,
                powerSwitchEnabled,
                controlType,
                supportsAck,
                connectRssiThreshold,
                disconnectRssiThreshold
        );
    }

    public int getStartPulseDuration() { return startPulseDuration; }
    public void setStartPulseDuration(int startPulseDuration) { this.startPulseDuration = startPulseDuration; }

    public int getStopPulseDuration() { return stopPulseDuration; }
    public void setStopPulseDuration(int stopPulseDuration) { this.stopPulseDuration = stopPulseDuration; }

    public boolean isStartEngineEnabled() { return startEngineEnabled; }
    public void setStartEngineEnabled(boolean startEngineEnabled) { this.startEngineEnabled = startEngineEnabled; }

    public boolean isStopEngineEnabled() { return stopEngineEnabled; }
    public void setStopEngineEnabled(boolean stopEngineEnabled) { this.stopEngineEnabled = stopEngineEnabled; }

    public boolean isPowerSwitchEnabled() { return powerSwitchEnabled; }
    public void setPowerSwitchEnabled(boolean powerSwitchEnabled) { this.powerSwitchEnabled = powerSwitchEnabled; }

    @NonNull
    public String getControlType() { return controlType; }
    public void setControlType(@NonNull String controlType) {
        this.controlType = controlType != null ? controlType : "START_STOP";
    }

    public boolean isSupportsAck() { return supportsAck; }
    public void setSupportsAck(boolean supportsAck) { this.supportsAck = supportsAck; }

    public int getConnectRssiThreshold() { return connectRssiThreshold; }
    public void setConnectRssiThreshold(int connectRssiThreshold) { this.connectRssiThreshold = connectRssiThreshold; }

    public int getDisconnectRssiThreshold() { return disconnectRssiThreshold; }
    public void setDisconnectRssiThreshold(int disconnectRssiThreshold) { this.disconnectRssiThreshold = disconnectRssiThreshold; }
}