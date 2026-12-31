package in.kvapps.wirelessstart.model;

import androidx.annotation.Nullable;

public class VoltageEntry {
    @Nullable
    private final String macAddress;
    private final long timestamp;
    private final float voltage;

    public VoltageEntry(@Nullable String macAddress, long timestamp, float voltage) {
        this.macAddress = macAddress;
        this.timestamp = timestamp;
        this.voltage = voltage;
    }

    @Nullable
    public String getMacAddress() {
        return macAddress;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public float getVoltage() {
        return voltage;
    }
}