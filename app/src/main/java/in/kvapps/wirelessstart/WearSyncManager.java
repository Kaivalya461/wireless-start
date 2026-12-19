package in.kvapps.wirelessstart;

import static in.kvapps.wirelessstart.enums.ConnectionState.CONNECTED;
import static in.kvapps.wirelessstart.enums.ConnectionState.DISCONNECTED;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import javax.inject.Inject;
import javax.inject.Singleton;

import dagger.hilt.android.qualifiers.ApplicationContext;
import in.kvapps.wirelessstart.ble.VehicleEventRepository;
import in.kvapps.wirelessstart.data.PreferenceManager;
import in.kvapps.wirelessstart.dto.VehicleEventData;
import in.kvapps.wirelessstart.enums.VehicleEventType;
import in.kvapps.wirelessstart.repository.CommandEventRepository;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.shared.enums.CommandSource;
import in.kvapps.wirelessstart.shared.enums.VehicleNearbyEvent;
import in.kvapps.wirelessstart.shared.model.ActionResultPayload;
import in.kvapps.wirelessstart.shared.model.VehicleNearbyPayload;
import in.kvapps.wirelessstart.util.FeedbackUtils;
import in.kvapps.wirelessstart.util.WearSyncUtils;

@Singleton
public class WearSyncManager implements VehicleEventRepository.VehicleEventListener, CommandEventRepository.CommandEventListener {
    private static final String TAG = "WearSyncManager";
    private static final SimpleDateFormat LOG_TIME_FORMAT =
            new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);

    private final Context context;
    private final VehicleRepository vehicleRepository;
    private final PreferenceManager preferenceManager;
    private final CommandEventRepository commandEventRepository;

    @Inject
    public WearSyncManager(@ApplicationContext Context context,
                           VehicleRepository vehicleRepository,
                           PreferenceManager preferenceManager,
                           CommandEventRepository commandEventRepository) {
        this.context = context;
        this.vehicleRepository = vehicleRepository;
        this.preferenceManager = preferenceManager;
        this.commandEventRepository = commandEventRepository;

        VehicleEventRepository.getInstance().addListener(this);
        this.commandEventRepository.addListener(this);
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
                WearSyncUtils.syncConnComplicationState(context, true, CONNECTED.getDisplayName());
                sendVehicleEventToWatchAsync(
                        macAddress,
                        VehicleNearbyEvent.READY,
                        vehicleEventData != null ? vehicleEventData.getRssi() : 0,
                        true
                );
                break;
            case LINK_LOSS_DISCONNECT:
                WearSyncUtils.syncConnComplicationState(context, false, DISCONNECTED.getDisplayName());
                sendVehicleEventToWatchAsync(
                        macAddress,
                        VehicleNearbyEvent.DISCONNECT,
                        vehicleEventData != null ? vehicleEventData.getRssi() : 0,
                        false
                );
                break;
            case ENTERED_NEARBY:
                sendVehicleEventToWatchAsync(
                        macAddress,
                        VehicleNearbyEvent.ENTERED_NEARBY,
                        vehicleEventData != null ? vehicleEventData.getRssi() : 0,
                        vehicleEventData != null && vehicleEventData.isConnected()
                );
                break;
            case EXITED_NEARBY:
                sendVehicleEventToWatchAsync(
                        macAddress,
                        VehicleNearbyEvent.EXITED_NEARBY,
                        vehicleEventData != null ? vehicleEventData.getRssi() : 0,
                        vehicleEventData != null && vehicleEventData.isConnected()
                );
                break;
        }
    }

    @Override
    public void onCommandEvent(@NonNull String macAddress,
                               @NonNull String command,
                               @NonNull String result,
                               long commandLogId,
                               long commandStartTime,
                               CommandSource commandSource) {
        if (preferenceManager == null || !preferenceManager.isWatchSyncEnabled()) {
            return;
        }

        sendActionResponseToWatchAsync(macAddress, command, result, commandLogId, commandStartTime, commandSource);
    }

    private static String formatTimestamp(long epochMs) {
        synchronized (LOG_TIME_FORMAT) {
            return LOG_TIME_FORMAT.format(new Date(epochMs));
        }
    }

    private void sendVehicleEventToWatchAsync(@Nullable String macAddress,
                                              @NonNull VehicleNearbyEvent event,
                                              int rssi,
                                              boolean isConnected) {
        if (vehicleRepository == null || macAddress == null) {
            return;
        }

        vehicleRepository.getVehicleByMacAsync(macAddress, vehicle -> {
            String vehicleId = vehicle != null ? vehicle.getId() : "";
            String vehicleName = vehicle != null ? vehicle.getName() : macAddress;

            VehicleNearbyPayload payload = new VehicleNearbyPayload(
                    vehicleId,
                    vehicleName,
                    event,
                    rssi,
                    isConnected
            );

            FeedbackUtils.sendVehicleNearbyToWatch(context, payload);
        });
    }

    private void sendActionResponseToWatchAsync(@NonNull String macAddress,
                                                @NonNull String command,
                                                @NonNull String result,
                                                long commandLogId,
                                                long commandStartTime,
                                                CommandSource commandSource) {
        if (vehicleRepository == null) {
            return;
        }

        vehicleRepository.getVehicleByMacAsync(macAddress, vehicle -> {
            String vehicleId = vehicle != null ? vehicle.getId() : "";
            String vehicleName = vehicle != null ? vehicle.getName() : macAddress;

            ActionResultPayload payload = new ActionResultPayload(
                    commandLogId,
                    commandStartTime,
                    command,
                    result,
                    vehicleId,
                    vehicleName,
                    commandSource
            );

            FeedbackUtils.sendActionResultToWatch(context, payload);
        });
    }
}