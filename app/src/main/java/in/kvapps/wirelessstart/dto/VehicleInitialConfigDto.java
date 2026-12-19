package in.kvapps.wirelessstart.dto;

import androidx.room.Ignore;

public record VehicleInitialConfigDto(String macAddress,
                                      String vehicleName,
                                      boolean startEn,
                                      boolean stopEn,
                                      boolean battEn,
                                      boolean powerSwitchEn,
                                      boolean supportsAck) {

    @Ignore
    public String getMacAddress() {
        return macAddress;
    }

    @Ignore
    public String getVehicleName() {
        return vehicleName;
    }

    @Ignore
    public boolean getStartEn() {
        return startEn;
    }

    @Ignore
    public boolean getStopEn() {
        return stopEn;
    }

    @Ignore
    public boolean getBattEn() {
        return battEn;
    }

    @Ignore
    public boolean getPowerSwitchEn() {
        return powerSwitchEn;
    }

    @Ignore
    public boolean getSupportsAck() {
        return supportsAck;
    }
}