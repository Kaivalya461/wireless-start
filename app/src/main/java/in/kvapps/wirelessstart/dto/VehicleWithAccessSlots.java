package in.kvapps.wirelessstart.dto;

import java.util.List;

public record VehicleWithAccessSlots(String name, String mac, String ownerEmail, List<AccessSlot> slots) {
}
