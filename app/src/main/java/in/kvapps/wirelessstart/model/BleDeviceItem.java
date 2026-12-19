package in.kvapps.wirelessstart.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public class BleDeviceItem {

    private final String name;
    private final String macAddress;
    private final int rssi;

    public BleDeviceItem(@Nullable String name, @NonNull String macAddress, int rssi) {
        this.name = (name == null || name.trim().isEmpty()) ? "Unknown BLE Device" : name.trim();
        this.macAddress = macAddress.trim().toUpperCase(java.util.Locale.ROOT);
        this.rssi = rssi;
    }

    @NonNull
    public String getName() {
        return name;
    }

    @NonNull
    public String getMacAddress() {
        return macAddress;
    }

    public int getRssi() {
        return rssi;
    }
}