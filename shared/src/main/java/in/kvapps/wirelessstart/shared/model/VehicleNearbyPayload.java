package in.kvapps.wirelessstart.shared.model;

import androidx.annotation.NonNull;

import in.kvapps.wirelessstart.shared.enums.VehicleNearbyEvent;

public class VehicleNearbyPayload {
    private final String vehicleId;
    @NonNull
    private final String vehicleMac;
    private final String vehicleName;
    private final VehicleNearbyEvent event;
    private final int rssi;
    private final boolean isConnected;
    private final long timestamp;

    public VehicleNearbyPayload(String vehicleId,
                                @NonNull String vehicleMac,
                                String vehicleName,
                                VehicleNearbyEvent event,
                                int rssi,
                                boolean isConnected) {
        this.vehicleId = vehicleId;
        this.vehicleMac = vehicleMac != null ? vehicleMac : "";
        this.vehicleName = vehicleName;
        this.event = event;
        this.rssi = rssi;
        this.isConnected = isConnected;
        this.timestamp = System.currentTimeMillis();
    }

    public String getVehicleId() {
        return vehicleId;
    }

    @NonNull
    public String getVehicleMac() {
        return vehicleMac;
    }

    public String getVehicleName() {
        return vehicleName;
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