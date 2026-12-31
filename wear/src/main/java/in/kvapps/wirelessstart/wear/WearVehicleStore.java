package in.kvapps.wirelessstart.wear;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

import in.kvapps.wirelessstart.shared.constant.Constants;
import in.kvapps.wirelessstart.shared.constant.VehicleSettingConstants;
import in.kvapps.wirelessstart.wear.WearVehicleConnectionManager.WearVehicleItem;

public class WearVehicleStore {

    public record VehicleSnapshot(
            @NonNull String macKey,
            @NonNull String displayMac,
            @NonNull String vehicleName,
            boolean isConnected,
            @NonNull String statusText
    ) {}

    private static final String TAG = Constants.PHONE_DATA_LAYER_TAG;

    static final String KEY_VEHICLES_MAP_JSON = "vehicles_map_json";
    static final String KEY_LAST_ACTIVE_VEHICLE_MAC = "last_active_vehicle_mac";
    static final String KEY_IS_CONNECTED = "is_connected";
    static final String KEY_STATUS_TEXT = "status_text";
    static final String KEY_VEHICLE_NAME = "vehicle_name";

    static final String FIELD_VEHICLE_MAC = "vehicle_mac";
    static final String FIELD_VEHICLE_NAME = "vehicle_name";
    static final String FIELD_IS_CONNECTED = "is_connected";
    static final String FIELD_STATUS_TEXT = "status_text";
    static final String FIELD_IS_ACTIVE = "is_active";
    static final String FIELD_CONTROL_TYPE = "control_type";
    static final String FIELD_UPDATED_AT = "updated_at";

    static final String DEFAULT_MAC_KEY = "defaultMac";
    static final String STATUS_CONNECTED = "CONNECTED";
    static final String STATUS_OFFLINE = "OFFLINE";

    private final SharedPreferences prefs;

    public WearVehicleStore(@NonNull SharedPreferences prefs) {
        this.prefs = prefs;
    }

    @NonNull
    public JSONObject loadVehiclesMap() {
        String existingJson = prefs.getString(KEY_VEHICLES_MAP_JSON, "{}");
        if (isBlank(existingJson)) {
            return new JSONObject();
        }
        try {
            return new JSONObject(existingJson);
        } catch (JSONException e) {
            Log.e(TAG, "Failed to parse vehicles_map_json, starting fresh", e);
            return new JSONObject();
        }
    }

    @Nullable
    public JSONObject getVehicleEntry(@NonNull JSONObject map, @Nullable String macKey) {
        String normalized = normalizeMacKey(macKey, "");
        return normalized.isEmpty() ? null : map.optJSONObject(normalized);
    }

    public boolean upsertVehicleEntry(
            @NonNull JSONObject vehiclesMap,
            @NonNull String macKey,
            @NonNull String displayMac,
            @NonNull String resolvedName,
            boolean isConnected,
            @NonNull String resolvedStatus,
            boolean isActive,
            @NonNull String resolvedControlType
    ) {
        try {
            JSONObject entry = new JSONObject();
            entry.put(FIELD_VEHICLE_MAC, displayMac);
            entry.put(FIELD_VEHICLE_NAME, resolvedName);
            entry.put(FIELD_IS_CONNECTED, isConnected);
            entry.put(FIELD_STATUS_TEXT, resolvedStatus);
            entry.put(FIELD_IS_ACTIVE, isActive);
            entry.put(FIELD_CONTROL_TYPE, resolvedControlType);
            entry.put(FIELD_UPDATED_AT, System.currentTimeMillis());
            vehiclesMap.put(macKey, entry);
            return true;
        } catch (JSONException e) {
            Log.e(TAG, "Failed to update vehicles_map_json for mac=" + macKey, e);
            return false;
        }
    }

    @NonNull
    public String persistUpdatedState(@NonNull JSONObject vehiclesMap, @NonNull VehicleSnapshot lastUpdated) {
        String updatedJson = vehiclesMap.toString();
        prefs.edit()
                .putString(KEY_VEHICLES_MAP_JSON, updatedJson)
                .putString(KEY_LAST_ACTIVE_VEHICLE_MAC, lastUpdated.macKey())
                .putBoolean(KEY_IS_CONNECTED, lastUpdated.isConnected())
                .putString(KEY_STATUS_TEXT, lastUpdated.statusText())
                .putString(KEY_VEHICLE_NAME, lastUpdated.vehicleName())
                .apply();
        return updatedJson;
    }

    @NonNull
    public String getVehiclesMapJson() {
        return firstNonBlank(prefs.getString(KEY_VEHICLES_MAP_JSON, "{}"), "{}");
    }

    public boolean isLastConnected() {
        return prefs.getBoolean(KEY_IS_CONNECTED, false);
    }

    @NonNull
    public String getLastStatusText() {
        return firstNonBlank(prefs.getString(KEY_STATUS_TEXT, ""), STATUS_OFFLINE);
    }

    @NonNull
    public String getFallbackVehicleName() {
        return firstNonBlank(
                prefs.getString(KEY_VEHICLE_NAME, ""),
                VehicleSettingConstants.DEFAULT_VEHICLE_NAME
        );
    }

    @NonNull
    public String getStoredVehicleName(@Nullable String vehicleMac) {
        JSONObject map = loadVehiclesMap();

        String exactName = readVehicleName(getVehicleEntry(map, vehicleMac));
        if (exactName != null) {
            return exactName;
        }

        String lastMac = prefs.getString(KEY_LAST_ACTIVE_VEHICLE_MAC, "");
        String lastName = readVehicleName(getVehicleEntry(map, lastMac));
        if (lastName != null) {
            return lastName;
        }

        return getFallbackVehicleName();
    }

    @NonNull
    public List<WearVehicleItem> parseActiveVehiclesList(@Nullable String jsonStr) {
        List<WearVehicleItem> activeResult = new ArrayList<>();
        if (!isBlank(jsonStr)) {
            try {
                JSONObject map = new JSONObject(jsonStr);
                Iterator<String> keys = map.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    JSONObject obj = map.optJSONObject(key);
                    if (obj == null || !obj.optBoolean(FIELD_IS_ACTIVE, true)) {
                        continue;
                    }

                    boolean connected = obj.optBoolean(FIELD_IS_CONNECTED, false);
                    String vMac = firstNonBlank(obj.optString(FIELD_VEHICLE_MAC, ""), key);
                    String vName = firstNonBlank(
                            obj.optString(FIELD_VEHICLE_NAME, ""),
                            VehicleSettingConstants.DEFAULT_VEHICLE_NAME
                    );
                    String status = firstNonBlank(
                            obj.optString(FIELD_STATUS_TEXT, ""),
                            connected ? STATUS_CONNECTED : STATUS_OFFLINE
                    );
                    String cType = firstNonBlank(
                            obj.optString(FIELD_CONTROL_TYPE, ""),
                            VehicleSettingConstants.DEFAULT_CONTROL_TYPE
                    );
                    long updated = obj.optLong(FIELD_UPDATED_AT, 0L);

                    activeResult.add(new WearVehicleItem(vMac, vName, connected, status, true, cType, updated));
                }
            } catch (JSONException e) {
                Log.e(TAG, "Failed to parse vehicles_map_json", e);
            }
        }

        if (activeResult.isEmpty()) {
            activeResult.add(new WearVehicleItem(
                    DEFAULT_MAC_KEY,
                    getFallbackVehicleName(),
                    isLastConnected(),
                    getLastStatusText(),
                    true,
                    VehicleSettingConstants.DEFAULT_CONTROL_TYPE,
                    0L
            ));
        }

        return activeResult;
    }

    @Nullable
    private static String readVehicleName(@Nullable JSONObject vehicleObj) {
        if (vehicleObj == null) {
            return null;
        }
        String name = vehicleObj.optString(FIELD_VEHICLE_NAME, "");
        return isBlank(name) ? null : name.trim();
    }

    @NonNull
    public static String normalizeMacKey(@Nullable String rawMac, @NonNull String fallback) {
        String candidate = firstNonBlank(rawMac, fallback);
        return candidate.isEmpty() ? "" : candidate.toUpperCase(Locale.US);
    }

    public static boolean isBlank(@Nullable String value) {
        return value == null || value.trim().isEmpty();
    }

    @NonNull
    public static String firstNonBlank(@Nullable String... candidates) {
        if (candidates != null) {
            for (String candidate : candidates) {
                if (!isBlank(candidate)) {
                    return candidate.trim();
                }
            }
        }
        return "";
    }
}