package in.kvapps.wirelessstart;

import static in.kvapps.wirelessstart.enums.ConnectionState.CONNECTED;
import static in.kvapps.wirelessstart.enums.ConnectionState.DISCONNECTED;

import android.content.Context;
import android.util.Log;

import androidx.annotation.Nullable;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import in.kvapps.wirelessstart.ble.VehicleEventRepository;
import in.kvapps.wirelessstart.data.PreferenceManager;
import in.kvapps.wirelessstart.dto.VehicleEventData;
import in.kvapps.wirelessstart.enums.VehicleEventType;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.shared.Constants;
import in.kvapps.wirelessstart.shared.model.VehicleNearbyPayload;
import in.kvapps.wirelessstart.util.FeedbackUtils;
import in.kvapps.wirelessstart.util.WearSyncUtils;

public class WearSyncManager implements VehicleEventRepository.VehicleEventListener {
    private static final String TAG = "WearSyncManager";
    private static final SimpleDateFormat LOG_TIME_FORMAT =
            new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);

    private static WearSyncManager instance;
    private final Context context;
    private final VehicleRepository vehicleRepository;
    private final PreferenceManager preferenceManager;

    private WearSyncManager(Context context) {
        this.context = context.getApplicationContext();
        MyApplication app = (MyApplication) context.getApplicationContext();
        this.vehicleRepository = app.getVehicleRepository();
        this.preferenceManager = app.getPreferenceManager();
        VehicleEventRepository.getInstance().addListener(this);
    }

    // Thread-safe singleton getter
    public static synchronized WearSyncManager getInstance(Context context) {
        if (instance == null) {
            instance = new WearSyncManager(context);
        }
        return instance;
    }

    @Override
    public void onVehicleEvent(String macAddress, VehicleEventType vehicleEventType, VehicleEventData vehicleEventData) {
        // Guard check: Exit immediately if the user has disabled syncing events to the watch
        if (preferenceManager == null || !preferenceManager.isWatchSyncEnabled() || vehicleEventType == null) {
            return;
        }

        String now = formatTimestamp(System.currentTimeMillis());
        Log.i(TAG, "[" + now + "] Received vehicle event for MAC: " + macAddress + " | Event: " + vehicleEventType);

        // React based on the event type for Wear OS syncing
        switch (vehicleEventType) {
            case CONNECTION_SUCCESS:
                // Do Nothing
                break;
            case READY_FOR_CONTROL:
                WearSyncUtils.syncBleStatusToWatch(context, true, CONNECTED.getDisplayName());
                FeedbackUtils.sendHapticToWatch(context, Constants.HAPTIC_CONNECT);
                break;
            case LINK_LOSS_DISCONNECT:
                WearSyncUtils.syncBleStatusToWatch(context, false, DISCONNECTED.getDisplayName());
                FeedbackUtils.sendHapticToWatch(context, Constants.HAPTIC_DISCONNECT);
                break;
            case ENTERED_NEARBY:
                sendNearbyUpdateAsync(macAddress, vehicleEventData, true);
                break;
            case EXITED_NEARBY:
                sendNearbyUpdateAsync(macAddress, vehicleEventData, false);
                break;
        }
    }

    private void sendNearbyUpdateAsync(@Nullable String macAddress,
                                       @Nullable VehicleEventData vehicleEventData,
                                       boolean isNearby) {
        if (vehicleRepository == null || vehicleEventData == null || macAddress == null) {
            return;
        }

        long startMs = System.currentTimeMillis();
        Log.d(TAG, "[" + formatTimestamp(startMs) + "] Requesting vehicle for nearby event"
                + " | mac=" + macAddress
                + " | isNearby=" + isNearby
                + " | rssi=" + vehicleEventData.getRssi());

        vehicleRepository.getVehicleByMacAsync(macAddress, vehicle -> {
            long callbackMs = System.currentTimeMillis();
            if (vehicle == null) {
                Log.w(TAG, "[" + formatTimestamp(callbackMs) + "] No vehicle found for nearby event MAC: "
                        + macAddress + " (dbLookupMs=" + (callbackMs - startMs) + ")");
                return;
            }
            VehicleNearbyPayload payload = new VehicleNearbyPayload(
                    vehicle.getId(),
                    vehicle.getName(),
                    vehicleEventData.getRssi(),
                    vehicleEventData.isConnected(),
                    isNearby
            );
            Log.d(TAG, "[" + formatTimestamp(callbackMs) + "] Calling sendVehicleNearbyToWatch"
                    + " | vehicle=" + vehicle.getName()
                    + " | isNearby=" + isNearby
                    + " | rssi=" + vehicleEventData.getRssi()
                    + " | dbLookupMs=" + (callbackMs - startMs));
            FeedbackUtils.sendVehicleNearbyToWatch(context, payload);
        });
    }

    private static String formatTimestamp(long epochMs) {
        synchronized (LOG_TIME_FORMAT) {
            return LOG_TIME_FORMAT.format(new Date(epochMs));
        }
    }
}