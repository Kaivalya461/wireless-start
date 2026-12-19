package in.kvapps.wirelessstart.shared.model;

import in.kvapps.wirelessstart.shared.enums.VehicleNearbyEvent;

public class VehicleNearbyPayload {
    private final String vehicleId;
    private final String vehicleName;
    private final VehicleNearbyEvent event;
    private final int rssi;
    private final boolean isConnected;
    private final long timestamp;

    public VehicleNearbyPayload(String vehicleId,
                                String vehicleName,
                                VehicleNearbyEvent event,
                                int rssi,
                                boolean isConnected) {
        this.vehicleId = vehicleId;
        this.vehicleName = vehicleName;
        this.event = event;
        this.rssi = rssi;
        this.isConnected = isConnected;
        this.timestamp = System.currentTimeMillis();
    }

    public String getVehicleId() {
        return vehicleId;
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