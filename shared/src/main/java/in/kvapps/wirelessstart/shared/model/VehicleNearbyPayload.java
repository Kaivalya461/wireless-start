package in.kvapps.wirelessstart.shared.model;

import in.kvapps.wirelessstart.shared.enums.VehicleNearbyEvent;

public class VehicleNearbyPayload {
    private final String vehicleId;
    private final String vehicleName;
    private final VehicleNearbyEvent event;
    private final int rssi;
    private final boolean isConnected;
    private final ActionResult actionResult;
    private final long timestamp;

    public VehicleNearbyPayload(String vehicleId,
                                String vehicleName,
                                VehicleNearbyEvent event,
                                int rssi,
                                boolean isConnected,
                                ActionResult actionResult) {
        this.vehicleId = vehicleId;
        this.vehicleName = vehicleName;
        this.event = event;
        this.rssi = rssi;
        this.isConnected = isConnected;
        this.actionResult = actionResult;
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

    public ActionResult getActionResult() {
        return actionResult;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public static class ActionResult {
        private final String command;
        private final String status;

        public ActionResult(String command, String status) {
            this.command = command;
            this.status = status;
        }

        public String getCommand() {
            return command;
        }

        public String getStatus() {
            return status;
        }
    }
}