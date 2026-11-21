package in.kvapps.wirelessstart.model;

import in.kvapps.wirelessstart.enums.AccessStatus;

public record VehicleAccessItem(String vehicleId, String vehicleName, String subtitle,
                                AccessStatus status) {
}
