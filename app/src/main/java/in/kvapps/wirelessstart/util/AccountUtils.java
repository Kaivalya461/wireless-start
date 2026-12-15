package in.kvapps.wirelessstart.util;

import androidx.annotation.NonNull;

import java.util.Set;

import in.kvapps.wirelessstart.enums.AuthRole;
import in.kvapps.wirelessstart.enums.ItemKind;

public class AccountUtils {
    private static final Set<AuthRole> allowedShowOwnerDetailsRoles = Set.of(AuthRole.TRUSTED, AuthRole.INVITED);

    public static String getSubtitle(AuthRole authRole, int slotId) {
        var prefix = AuthRole.OWNER == authRole ? "Owner Access • Slot " : "Trusted Access • Slot ";
        return prefix + slotId;
    }

    @NonNull
    public static String buildInviteId(@NonNull String normalizedMac, @NonNull String normalizedEmail) {
        String safeEmail = normalizedEmail.replaceAll("[^a-z0-9._-]", "_");
        return normalizedMac + "_" + safeEmail;
    }

    public static boolean showOwnerDetails(ItemKind itemKind, AuthRole authRole) {
        boolean show = ItemKind.INVITE.equals(itemKind);

//        if (allowedShowOwnerDetailsRoles.contains(authRole)) {
//            show = true;
//        }

        return show;
    }
}
