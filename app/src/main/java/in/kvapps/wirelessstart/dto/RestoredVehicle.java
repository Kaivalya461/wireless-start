package in.kvapps.wirelessstart.dto;

import in.kvapps.wirelessstart.enums.AuthRole;
import in.kvapps.wirelessstart.enums.ItemKind;

public record RestoredVehicle(String name, String mac, int slotId, AuthRole authRole, ItemKind kind) {
}
