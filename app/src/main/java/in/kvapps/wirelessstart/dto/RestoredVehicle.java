package in.kvapps.wirelessstart.dto;

import in.kvapps.wirelessstart.enums.AuthRole;

public record RestoredVehicle(String name, String mac, int slotId, AuthRole authRole) {
}
