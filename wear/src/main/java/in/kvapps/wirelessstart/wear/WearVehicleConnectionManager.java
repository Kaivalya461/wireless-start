package in.kvapps.wirelessstart.wear;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester;

import com.google.android.gms.wearable.DataEvent;
import com.google.android.gms.wearable.DataEventBuffer;
import com.google.android.gms.wearable.DataMap;
import com.google.android.gms.wearable.DataMapItem;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

import in.kvapps.wirelessstart.shared.constant.Constants;
import in.kvapps.wirelessstart.shared.constant.VehicleSettingConstants;
import in.kvapps.wirelessstart.wear.complication.WirelessStartComplicationService;

public class WearVehicleConnectionManager {

    public static class WearVehicleItem {
        public final String vehicleMac;
        public final String vehicleName;
        public final boolean isConnected;
        public final String statusText;
        public final boolean isActive;
        public final long updatedAt;

        public WearVehicleItem(@NonNull String vehicleMac,
                               @NonNull String vehicleName,
                               boolean isConnected,
                               @NonNull String statusText,
                               boolean isActive,
                               long updatedAt) {
            this.vehicleMac = vehicleMac;
            this.vehicleName = vehicleName;
            this.isConnected = isConnected;
            this.statusText = statusText;
            this.isActive = isActive;
            this.updatedAt = updatedAt;
        }
    }

    private static final String TAG = Constants.PHONE_DATA_LAYER_TAG;
    private static final String PREFS_NAME = "wear_prefs";
    private static final String KEY_VEHICLES_MAP_JSON = "vehicles_map_json";
    private static final String KEY_LAST_ACTIVE_VEHICLE_MAC = "last_active_vehicle_mac";
    private static final String KEY_IS_CONNECTED = "is_connected";
    private static final String KEY_STATUS_TEXT = "status_text";
    private static final String KEY_VEHICLE_NAME = "vehicle_name";

    private static volatile WearVehicleConnectionManager instance;

    private final Context appContext;
    private final SharedPreferences prefs;
    private final MutableLiveData<Boolean> isConnectedLiveData = new MutableLiveData<>();
    private final MutableLiveData<String> statusTextLiveData = new MutableLiveData<>();
    private final MutableLiveData<String> vehicleNameLiveData = new MutableLiveData<>();
    private final MutableLiveData<String> vehiclesMapJsonLiveData = new MutableLiveData<>();
    private final MutableLiveData<List<WearVehicleItem>> activeVehiclesLiveData = new MutableLiveData<>();

    private WearVehicleConnectionManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);

        String initialVehiclesJson = prefs.getString(KEY_VEHICLES_MAP_JSON, "{}");
        isConnectedLiveData.setValue(prefs.getBoolean(KEY_IS_CONNECTED, false));
        statusTextLiveData.setValue(prefs.getString(KEY_STATUS_TEXT, "OFFLINE"));
        vehicleNameLiveData.setValue(prefs.getString(KEY_VEHICLE_NAME, VehicleSettingConstants.DEFAULT_VEHICLE_NAME));
        vehiclesMapJsonLiveData.setValue(initialVehiclesJson);
        activeVehiclesLiveData.setValue(parseActiveVehiclesList(initialVehiclesJson));
    }

    @NonNull
    public static WearVehicleConnectionManager getInstance(@NonNull Context context) {
        if (instance == null) {
            synchronized (WearVehicleConnectionManager.class) {
                if (instance == null) {
                    instance = new WearVehicleConnectionManager(context);
                }
            }
        }
        return instance;
    }

    public LiveData<Boolean> isConnected() {
        return isConnectedLiveData;
    }

    public LiveData<String> getStatusText() {
        return statusTextLiveData;
    }

    public LiveData<String> getVehicleName() {
        return vehicleNameLiveData;
    }

    public LiveData<String> getVehiclesMapJson() {
        return vehiclesMapJsonLiveData;
    }

    public LiveData<List<WearVehicleItem>> getActiveVehicles() {
        return activeVehiclesLiveData;
    }

    @NonNull
    private List<WearVehicleItem> parseActiveVehiclesList(String jsonStr) {
        List<WearVehicleItem> activeResult = new ArrayList<>();
        if (jsonStr != null && !jsonStr.trim().isEmpty()) {
            try {
                JSONObject map = new JSONObject(jsonStr);
                Iterator<String> keys = map.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    JSONObject obj = map.optJSONObject(key);
                    if (obj != null) {
                        boolean active = obj.optBoolean("is_active", true);
                        if (!active) {
                            continue;
                        }
                        String vMac = obj.optString("vehicle_mac", obj.optString("vehicle_mac", key));
                        String vName = obj.optString("vehicle_name", VehicleSettingConstants.DEFAULT_VEHICLE_NAME);
                        boolean connected = obj.optBoolean("is_connected", false);
                        String status = obj.optString("status_text", connected ? "CONNECTED" : "OFFLINE");
                        long updated = obj.optLong("updated_at", 0L);
                        activeResult.add(new WearVehicleItem(vMac, vName, connected, status, true, updated));
                    }
                }
            } catch (JSONException e) {
                Log.e(TAG, "Failed to parse vehicles_map_json", e);
            }
        }

        if (activeResult.isEmpty()) {
            boolean fallbackConn = prefs.getBoolean(KEY_IS_CONNECTED, false);
            String fallbackName = prefs.getString(KEY_VEHICLE_NAME, VehicleSettingConstants.DEFAULT_VEHICLE_NAME);
            String fallbackStatus = prefs.getString(KEY_STATUS_TEXT, "OFFLINE");
            activeResult.add(new WearVehicleItem(
                    "defaultMac",
                    fallbackName,
                    fallbackConn,
                    fallbackStatus,
                    true,
                    0L
            ));
        }

        return activeResult;
    }

    public void handleDataEvents(@NonNull DataEventBuffer dataEvents) {
        boolean updatedAnyVehicle = false;
        String existingJson = prefs.getString(KEY_VEHICLES_MAP_JSON, "{}");
        JSONObject vehiclesMap;

        try {
            vehiclesMap = new JSONObject(existingJson);
        } catch (JSONException e) {
            Log.e(TAG, "Failed to parse existing vehicles_map_json, starting fresh", e);
            vehiclesMap = new JSONObject();
        }

        String lastMac = null;
        boolean lastConnected = false;
        String lastStatus = null;
        String lastName = null;

        for (DataEvent event : dataEvents) {
            if (event.getType() != DataEvent.TYPE_CHANGED) {
                continue;
            }
            String path = event.getDataItem().getUri().getPath();
            String prefix = Constants.TARGET_DEVICE_CONNECTION_STATUS + "/";
            if (path == null || !path.startsWith(prefix)) {
                continue;
            }

            DataMap dataMap = DataMapItem.fromDataItem(event.getDataItem()).getDataMap();
            String fallbackMac = path.substring(prefix.length());
            String rawMac = dataMap.getString("vehicle_mac");
            String macKey = normalizeMacKey(rawMac, fallbackMac);
            String displayMac = (rawMac != null && !rawMac.trim().isEmpty()) ? rawMac.trim() : macKey;

            JSONObject prev = vehiclesMap.optJSONObject(macKey);

            boolean prevConnected = prev != null && prev.optBoolean("is_connected", false);
            boolean isConnected = dataMap.containsKey("is_connected")
                    ? dataMap.getBoolean("is_connected")
                    : prevConnected;

            String prevName = prev != null ? prev.optString("vehicle_name", "").trim() : "";
            String incomingName = dataMap.containsKey("vehicle_name") ? dataMap.getString("vehicle_name") : null;
            String resolvedName;
            if (incomingName != null && !incomingName.trim().isEmpty()) {
                resolvedName = incomingName.trim();
            } else if (!prevName.isEmpty()) {
                resolvedName = prevName;
            } else {
                resolvedName = VehicleSettingConstants.DEFAULT_VEHICLE_NAME;
            }

            String prevStatus = prev != null ? prev.optString("status_text", "").trim() : "";
            String incomingStatus = dataMap.containsKey("status_text") ? dataMap.getString("status_text") : null;
            String resolvedStatus;
            if (incomingStatus != null && !incomingStatus.trim().isEmpty()) {
                resolvedStatus = incomingStatus.trim();
            } else if (dataMap.containsKey("is_connected")) {
                resolvedStatus = isConnected ? "CONNECTED" : "OFFLINE";
            } else if (!prevStatus.isEmpty()) {
                resolvedStatus = prevStatus;
            } else {
                resolvedStatus = isConnected ? "CONNECTED" : "OFFLINE";
            }

            boolean prevActive = prev == null || prev.optBoolean("is_active", true);
            boolean isActive = dataMap.containsKey("is_active")
                    ? dataMap.getBoolean("is_active")
                    : prevActive;

            try {
                JSONObject entry = new JSONObject();
                entry.put("vehicle_mac", displayMac);
                entry.put("vehicle_name", resolvedName);
                entry.put("is_connected", isConnected);
                entry.put("status_text", resolvedStatus);
                entry.put("is_active", isActive);
                entry.put("updated_at", System.currentTimeMillis());
                vehiclesMap.put(macKey, entry);

                lastMac = macKey;
                lastConnected = isConnected;
                lastStatus = resolvedStatus;
                lastName = resolvedName;
                updatedAnyVehicle = true;
            } catch (JSONException e) {
                Log.e(TAG, "Failed to update vehicles_map_json for mac=" + macKey, e);
            }
        }

        if (updatedAnyVehicle) {
            String updatedJson = vehiclesMap.toString();
            SharedPreferences.Editor editor = prefs.edit()
                    .putString(KEY_VEHICLES_MAP_JSON, updatedJson);

            if (lastMac != null) {
                editor.putString(KEY_LAST_ACTIVE_VEHICLE_MAC, lastMac)
                        .putBoolean(KEY_IS_CONNECTED, lastConnected)
                        .putString(KEY_STATUS_TEXT, lastStatus)
                        .putString(KEY_VEHICLE_NAME, lastName);
                isConnectedLiveData.postValue(lastConnected);
                statusTextLiveData.postValue(lastStatus);
                vehicleNameLiveData.postValue(lastName);
            }
            editor.apply();

            vehiclesMapJsonLiveData.postValue(updatedJson);
            activeVehiclesLiveData.postValue(parseActiveVehiclesList(updatedJson));

            ComplicationDataSourceUpdateRequester.create(
                    appContext,
                    new ComponentName(appContext, WirelessStartComplicationService.class)
            ).requestUpdateAll();
        }
    }

    @NonNull
    public String getStoredVehicleName(@Nullable String vehicleMac) {
        String normalizedTargetMac = vehicleMac != null ? vehicleMac.trim() : "";
        String vehiclesJson = prefs.getString(KEY_VEHICLES_MAP_JSON, "{}");

        if (!vehiclesJson.trim().isEmpty()) {
            try {
                JSONObject map = new JSONObject(vehiclesJson);
                if (!normalizedTargetMac.isEmpty()) {
                    JSONObject exact = map.optJSONObject(normalizedTargetMac);
                    if (exact != null) {
                        String exactName = exact.optString("vehicle_name", "").trim();
                        if (!exactName.isEmpty()) {
                            return exactName;
                        }
                    }
                }

                String lastMac = prefs.getString(KEY_LAST_ACTIVE_VEHICLE_MAC, "");
                if (!lastMac.trim().isEmpty()) {
                    JSONObject lastObj = map.optJSONObject(lastMac.trim());
                    if (lastObj != null) {
                        String lastName = lastObj.optString("vehicle_name", "").trim();
                        if (!lastName.isEmpty()) {
                            return lastName;
                        }
                    }
                }
            } catch (JSONException e) {
                Log.e(TAG, "Failed to read vehicle name from vehicles_map_json", e);
            }
        }

        String fallbackName = prefs.getString(KEY_VEHICLE_NAME, VehicleSettingConstants.DEFAULT_VEHICLE_NAME);
        return !fallbackName.trim().isEmpty()
                ? fallbackName.trim()
                : VehicleSettingConstants.DEFAULT_VEHICLE_NAME;
    }

    @NonNull
    private static String normalizeMacKey(@Nullable String rawMac, @NonNull String fallback) {
        String candidate = (rawMac != null && !rawMac.trim().isEmpty()) ? rawMac.trim() : fallback.trim();
        return candidate.isEmpty() ? "defaultMac" : candidate.toUpperCase(Locale.US);
    }
}