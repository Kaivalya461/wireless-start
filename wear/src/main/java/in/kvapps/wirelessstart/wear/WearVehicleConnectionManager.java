package in.kvapps.wirelessstart.wear;

import android.content.ComponentName;
import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester;

import com.google.android.gms.wearable.DataEvent;
import com.google.android.gms.wearable.DataEventBuffer;
import com.google.android.gms.wearable.DataMap;
import com.google.android.gms.wearable.DataMapItem;

import org.json.JSONObject;

import java.util.List;

import in.kvapps.wirelessstart.shared.constant.Constants;
import in.kvapps.wirelessstart.shared.constant.VehicleSettingConstants;
import in.kvapps.wirelessstart.wear.WearVehicleStore.VehicleSnapshot;
import in.kvapps.wirelessstart.wear.complication.WirelessStartComplicationService;

public class WearVehicleConnectionManager {

    public record WearVehicleItem(
            @NonNull String vehicleMac,
            @NonNull String vehicleName,
            boolean isConnected,
            @NonNull String statusText,
            boolean isActive,
            @NonNull String controlType,
            long updatedAt
    ) {}

    @VisibleForTesting
    interface ComplicationUpdater {
        void requestUpdateAll();
    }

    private static final String TAG = Constants.PHONE_DATA_LAYER_TAG;
    private static final String PREFS_NAME = "wear_prefs";

    private static volatile WearVehicleConnectionManager instance;

    private final WearVehicleStore store;
    private final ComplicationUpdater complicationUpdater;

    private final MutableLiveData<Boolean> isConnectedLiveData = new MutableLiveData<>();
    private final MutableLiveData<String> statusTextLiveData = new MutableLiveData<>();
    private final MutableLiveData<String> vehicleNameLiveData = new MutableLiveData<>();
    private final MutableLiveData<String> vehiclesMapJsonLiveData = new MutableLiveData<>();
    private final MutableLiveData<List<WearVehicleItem>> activeVehiclesLiveData = new MutableLiveData<>();

    private WearVehicleConnectionManager(@NonNull Context context) {
        Context appContext = context.getApplicationContext();
        WearVehicleStore prefsStore = new WearVehicleStore(
                appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        );
        ComplicationUpdater requester = () -> ComplicationDataSourceUpdateRequester.create(
                appContext,
                new ComponentName(appContext, WirelessStartComplicationService.class)
        ).requestUpdateAll();

        this.store = prefsStore;
        this.complicationUpdater = requester;
        initializeFromStore();
    }

    @VisibleForTesting
    WearVehicleConnectionManager(
            @NonNull WearVehicleStore store,
            @NonNull ComplicationUpdater complicationUpdater
    ) {
        this.store = store;
        this.complicationUpdater = complicationUpdater;
        initializeFromStore();
    }

    private void initializeFromStore() {
        String initialVehiclesJson = store.getVehiclesMapJson();
        isConnectedLiveData.setValue(store.isLastConnected());
        statusTextLiveData.setValue(store.getLastStatusText());
        vehicleNameLiveData.setValue(store.getFallbackVehicleName());
        vehiclesMapJsonLiveData.setValue(initialVehiclesJson);
        activeVehiclesLiveData.setValue(store.parseActiveVehiclesList(initialVehiclesJson));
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

    public void handleDataEvents(@NonNull DataEventBuffer dataEvents) {
        JSONObject vehiclesMap = store.loadVehiclesMap();
        VehicleSnapshot lastUpdated = null;

        for (DataEvent event : dataEvents) {
            if (event.getType() != DataEvent.TYPE_CHANGED) {
                continue;
            }
            VehicleSnapshot updated = mergeVehicleEvent(vehiclesMap, event);
            if (updated != null) {
                lastUpdated = updated;
            }
        }

        if (lastUpdated != null) {
            String updatedJson = store.persistUpdatedState(vehiclesMap, lastUpdated);
            publishStateUpdates(updatedJson, lastUpdated);
            complicationUpdater.requestUpdateAll();
        }
    }

    @NonNull
    public String getStoredVehicleName(@Nullable String vehicleMac) {
        return store.getStoredVehicleName(vehicleMac);
    }

    @Nullable
    private VehicleSnapshot mergeVehicleEvent(@NonNull JSONObject vehiclesMap, @NonNull DataEvent event) {
        String path = event.getDataItem().getUri().getPath();
        String prefix = Constants.TARGET_DEVICE_CONNECTION_STATUS + "/";
        if (path == null || !path.startsWith(prefix)) {
            return null;
        }

        DataMap dataMap = DataMapItem.fromDataItem(event.getDataItem()).getDataMap();
        String fallbackMac = path.substring(prefix.length());
        String rawMac = dataMap.getString(WearVehicleStore.FIELD_VEHICLE_MAC);
        String macKey = WearVehicleStore.normalizeMacKey(rawMac, fallbackMac);
        String displayMac = WearVehicleStore.firstNonBlank(rawMac, macKey);

        JSONObject prev = store.getVehicleEntry(vehiclesMap, macKey);

        boolean isConnected = dataMap.containsKey(WearVehicleStore.FIELD_IS_CONNECTED)
                ? dataMap.getBoolean(WearVehicleStore.FIELD_IS_CONNECTED)
                : prev != null && prev.optBoolean(WearVehicleStore.FIELD_IS_CONNECTED, false);

        String resolvedName = WearVehicleStore.firstNonBlank(
                dataMap.containsKey(WearVehicleStore.FIELD_VEHICLE_NAME)
                        ? dataMap.getString(WearVehicleStore.FIELD_VEHICLE_NAME)
                        : null,
                prev != null ? prev.optString(WearVehicleStore.FIELD_VEHICLE_NAME, "") : null,
                VehicleSettingConstants.DEFAULT_VEHICLE_NAME
        );

        String resolvedStatus = resolveStatusText(dataMap, prev, isConnected);

        boolean isActive = dataMap.containsKey(WearVehicleStore.FIELD_IS_ACTIVE)
                ? dataMap.getBoolean(WearVehicleStore.FIELD_IS_ACTIVE)
                : prev == null || prev.optBoolean(WearVehicleStore.FIELD_IS_ACTIVE, true);

        String resolvedControlType = WearVehicleStore.firstNonBlank(
                dataMap.containsKey(WearVehicleStore.FIELD_CONTROL_TYPE)
                        ? dataMap.getString(WearVehicleStore.FIELD_CONTROL_TYPE)
                        : null,
                prev != null ? prev.optString(WearVehicleStore.FIELD_CONTROL_TYPE, "") : null,
                VehicleSettingConstants.DEFAULT_CONTROL_TYPE
        );

        Log.d(TAG, "Resolved control_type for mac=" + macKey + " -> " + resolvedControlType);

        boolean saved = store.upsertVehicleEntry(
                vehiclesMap,
                macKey,
                displayMac,
                resolvedName,
                isConnected,
                resolvedStatus,
                isActive,
                resolvedControlType
        );

        return saved
                ? new VehicleSnapshot(macKey, displayMac, resolvedName, isConnected, resolvedStatus)
                : null;
    }

    @NonNull
    private String resolveStatusText(@NonNull DataMap dataMap, @Nullable JSONObject prev, boolean isConnected) {
        String incomingStatus = dataMap.containsKey(WearVehicleStore.FIELD_STATUS_TEXT)
                ? dataMap.getString(WearVehicleStore.FIELD_STATUS_TEXT)
                : null;
        if (!WearVehicleStore.isBlank(incomingStatus)) {
            return incomingStatus.trim();
        }
        if (dataMap.containsKey(WearVehicleStore.FIELD_IS_CONNECTED)) {
            return isConnected ? WearVehicleStore.STATUS_CONNECTED : WearVehicleStore.STATUS_OFFLINE;
        }
        String prevStatus = prev != null ? prev.optString(WearVehicleStore.FIELD_STATUS_TEXT, "") : null;
        if (!WearVehicleStore.isBlank(prevStatus)) {
            return prevStatus.trim();
        }
        return isConnected ? WearVehicleStore.STATUS_CONNECTED : WearVehicleStore.STATUS_OFFLINE;
    }

    private void publishStateUpdates(@NonNull String updatedJson, @NonNull VehicleSnapshot lastUpdated) {
        isConnectedLiveData.postValue(lastUpdated.isConnected());
        statusTextLiveData.postValue(lastUpdated.statusText());
        vehicleNameLiveData.postValue(lastUpdated.vehicleName());
        vehiclesMapJsonLiveData.postValue(updatedJson);
        activeVehiclesLiveData.postValue(store.parseActiveVehiclesList(updatedJson));
    }
}