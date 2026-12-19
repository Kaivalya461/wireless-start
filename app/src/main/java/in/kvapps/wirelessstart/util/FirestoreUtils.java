package in.kvapps.wirelessstart.util;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.firebase.firestore.DocumentSnapshot;

import java.util.Locale;
import java.util.Map;

import in.kvapps.wirelessstart.dto.VehicleInitialConfigDto;

public final class FirestoreUtils {

    private FirestoreUtils() {
    }

    @NonNull
    public static String normalizeMac(@NonNull String mac) {
        return mac.trim().toUpperCase(Locale.ROOT);
    }

    @Nullable
    public static String getNonEmptyString(@Nullable DocumentSnapshot doc, @NonNull String field) {
        if (doc == null) return null;
        String value = doc.getString(field);
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    @NonNull
    public static String getStringOrDefault(@Nullable DocumentSnapshot doc,
                                            @NonNull String field,
                                            @NonNull String fallback) {
        String value = getNonEmptyString(doc, field);
        return value != null ? value : fallback;
    }

    @Nullable
    public static VehicleInitialConfigDto parseInitialConfig(@NonNull DocumentSnapshot doc,
                                                             @NonNull String fallbackMac,
                                                             @NonNull String fallbackVehicleName) {
        Object raw = doc.get("initialConfig");
        if (!(raw instanceof Map<?, ?> map)) {
            return null;
        }

        String cfgMac = asTrimmedString(map.get("macAddress"));
        String resolvedMac = !cfgMac.isEmpty() ? normalizeMac(cfgMac) : fallbackMac;
        if (resolvedMac.isEmpty()) {
            resolvedMac = fallbackMac;
        }

        String cfgName = asTrimmedString(map.get("vehicleName"));
        String resolvedName = !cfgName.isEmpty() ? cfgName : fallbackVehicleName;

        return new VehicleInitialConfigDto(
                resolvedMac,
                resolvedName,
                Boolean.TRUE.equals(map.get("startEn")),
                Boolean.TRUE.equals(map.get("stopEn")),
                Boolean.TRUE.equals(map.get("battEn")),
                Boolean.TRUE.equals(map.get("powerSwitchEn")),
                Boolean.TRUE.equals(map.get("supportsAck"))
        );
    }

    @NonNull
    private static String asTrimmedString(@Nullable Object value) {
        return value instanceof String s ? s.trim() : "";
    }
}