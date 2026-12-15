package in.kvapps.wirelessstart.dto;

import in.kvapps.wirelessstart.enums.AuthRole;

public record AccessSlot(String userEmail, AuthRole role, String secretHex, int slotId, long updatedAt) {
}
