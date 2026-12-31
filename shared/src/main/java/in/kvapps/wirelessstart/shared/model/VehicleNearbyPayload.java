package in.kvapps.wirelessstart.shared.model;

import androidx.annotation.NonNull;

import in.kvapps.wirelessstart.shared.enums.VehicleNearbyEvent;

public class VehicleNearbyPayload {
    @NonNull
    private final String vehicleMac;
    private final VehicleNearbyEvent event;
    private final int rssi;
    private final boolean isConnected;
    private final long timestamp;

    public VehicleNearbyPayload(@NonNull String vehicleMac,
                                VehicleNearbyEvent event,
                                int rssi,
                                boolean isConnected) {
        this.vehicleMac = vehicleMac;
        this.event = event;
        this.rssi = rssi;
        this.isConnected = isConnected;
        this.timestamp = System.currentTimeMillis();
    }

    @NonNull
    public String getVehicleMac() {
        return vehicleMac;
    }

    public VehicleNearbyEvent getEvent() {
        return event;
    }

    public int getRssi() {
        return rssi;
    }

    public boolean isConnected() {
        return isConnected;
    }

    public long getTimestamp() {
        return timestamp;
    }
}