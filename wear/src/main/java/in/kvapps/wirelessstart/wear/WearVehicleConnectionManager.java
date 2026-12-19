package in.kvapps.wirelessstart.wear;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester;

import com.google.android.gms.wearable.DataEvent;
import com.google.android.gms.wearable.DataEventBuffer;
import com.google.android.gms.wearable.DataMapItem;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import in.kvapps.wirelessstart.shared.constant.Constants;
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
        vehicleNameLiveData.setValue(prefs.getString(KEY_VEHICLE_NAME, "DefaultVehicle"));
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
                        String vName = obj.optString("vehicle_name", "DefaultVehicle");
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
            String fallbackName = prefs.getString(KEY_VEHICLE_NAME, "DefaultVehicle");
            String fallbackStatus = prefs.getString(KEY_STATUS_TEXT, "OFFLINE");
            activeResult.add(new WearVehicleItem(
                    "default",
                    fallbackName != null ? fallbackName : "DefaultVehicle",
                    fallbackConn,
                    fallbackStatus != null ? fallbackStatus : "OFFLINE",
                    true,
                    0L
            ));
        }

        return activeResult;
    }

    public void handleDataEvents(@NonNull DataEventBuffer dataEvents) {
        boolean updatedAnyVehicle = false;

        for (DataEvent event : dataEvents) {
            if (event.getType() == DataEvent.TYPE_CHANGED) {
                String path = event.getDataItem().getUri().getPath();
                String prefix = Constants.TARGET_DEVICE_CONNECTION_STATUS + "/";
                if (path != null && path.startsWith(prefix)) {
                    DataMapItem dataMapItem = DataMapItem.fromDataItem(event.getDataItem());
                    String fallbackMac = path.substring(prefix.length());
                    String vehicleMac = dataMapItem.getDataMap().getString("vehicle_mac");
                    boolean isConnected = dataMapItem.getDataMap().getBoolean("is_connected");
                    String statusText = dataMapItem.getDataMap().getString("status_text");
                    String vehicleName = dataMapItem.getDataMap().getString("vehicle_name");
                    boolean isActive = dataMapItem.getDataMap().getBoolean("is_active", true);

                    String resolvedMac = !vehicleMac.trim().isEmpty()
                            ? vehicleMac.trim()
                            : fallbackMac;
                    String resolvedName = (vehicleName != null && !vehicleName.trim().isEmpty())
                            ? vehicleName.trim()
                            : "DefaultVehicle";
                    String resolvedStatus = (statusText != null && !statusText.trim().isEmpty())
                            ? statusText.trim()
                            : (isConnected ? "CONNECTED" : "OFFLINE");

                    // Save state locally on the watch
                    String existingJson = prefs.getString(KEY_VEHICLES_MAP_JSON, "{}");
                    try {
                        JSONObject vehiclesMap = new JSONObject(existingJson);
                        JSONObject entry = new JSONObject();
                        entry.put("vehicle_mac", resolvedMac);
                        entry.put("vehicle_name", resolvedName);
                        entry.put("is_connected", isConnected);
                        entry.put("status_text", resolvedStatus);
                        entry.put("is_active", isActive);
                        entry.put("updated_at", System.currentTimeMillis());
                        vehiclesMap.put(resolvedMac, entry);

                        String updatedJson = vehiclesMap.toString();
                        prefs.edit()
                                .putString(KEY_VEHICLES_MAP_JSON, updatedJson)
                                .putString(KEY_LAST_ACTIVE_VEHICLE_MAC, resolvedMac)
                                .putBoolean(KEY_IS_CONNECTED, isConnected)
                                .putString(KEY_STATUS_TEXT, resolvedStatus)
                                .putString(KEY_VEHICLE_NAME, resolvedName)
                                .apply();

                        isConnectedLiveData.postValue(isConnected);
                        statusTextLiveData.postValue(resolvedStatus);
                        vehicleNameLiveData.postValue(resolvedName);
                        vehiclesMapJsonLiveData.postValue(updatedJson);
                        activeVehiclesLiveData.postValue(parseActiveVehiclesList(updatedJson));
                        updatedAnyVehicle = true;
                    } catch (JSONException e) {
                        Log.e(TAG, "Failed to update vehicles_map_json for mac=" + resolvedMac, e);
                    }
                }
            }
        }

        if (updatedAnyVehicle) {
            // Force update the watch complication using requestUpdateAll()
            ComplicationDataSourceUpdateRequester.create(
                    appContext,
                    new ComponentName(appContext, WirelessStartComplicationService.class)
            ).requestUpdateAll();
        }
    }
}