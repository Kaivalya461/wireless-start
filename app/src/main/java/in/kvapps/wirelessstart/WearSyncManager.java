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
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.repository.CommandEventRepository;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.shared.constant.VehicleSettingConstants;
import in.kvapps.wirelessstart.shared.enums.CommandSource;
import in.kvapps.wirelessstart.shared.enums.VehicleNearbyEvent;
import in.kvapps.wirelessstart.shared.model.ActionResultPayload;
import in.kvapps.wirelessstart.shared.model.VehicleNearbyPayload;
import in.kvapps.wirelessstart.util.FeedbackUtils;
import in.kvapps.wirelessstart.util.VehicleUtils;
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
                syncVehicleConnectionStateAsync(
                        macAddress,
                        true,
                        CONNECTED.getDisplayName(),
                        VehicleNearbyEvent.READY,
                        vehicleEventData != null ? vehicleEventData.getRssi() : 0
                );
                break;
            case LINK_LOSS_DISCONNECT:
                syncVehicleConnectionStateAsync(
                        macAddress,
                        false,
                        DISCONNECTED.getDisplayName(),
                        VehicleNearbyEvent.DISCONNECT,
                        vehicleEventData != null ? vehicleEventData.getRssi() : 0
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

            case VEHICLE_ENABLED:
            case VEHICLE_DISABLED:
                if (vehicleRepository == null || macAddress == null) {
                    Log.e(TAG, "Cannot sync vehicle active state: missing "
                            + (vehicleRepository == null ? "vehicleRepository" : "macAddress")
                            + " | event=" + vehicleEventType);
                    return;
                }
                vehicleRepository.getVehicleByMacAsync(macAddress, vehicle -> {
                    if (vehicle == null) {
                        Log.e(TAG, "Cannot sync vehicle active state: missing vehicle for macAdd:" + macAddress);
                        return;
                    }

                    String resolvedName = vehicle.getName() != null && !vehicle.getName().trim().isEmpty()
                            ? vehicle.getName().trim()
                            : VehicleSettingConstants.DEFAULT_VEHICLE_NAME;

                    WearSyncUtils.syncVehicleState(
                            context,
                            macAddress,
                            false,
                            "Unknown",
                            resolvedName,
                            vehicle.isActive(),
                            null
                    );
                });
                break;

            case VEHICLE_ADDED:
                if (vehicleRepository == null || macAddress == null) {
                    Log.e(TAG, "Cannot handle VEHICLE_ADDED: missing "
                            + (vehicleRepository == null ? "vehicleRepository" : "macAddress"));
                    return;
                }
                vehicleRepository.getVehicleWithSettingsAsync(macAddress, vehicleWithSettings -> {
                    Vehicle vehicle = vehicleWithSettings != null ? vehicleWithSettings.getVehicle() : null;
                    if (vehicle == null) {
                        Log.e(TAG, "Vehicle not found in repository for VEHICLE_ADDED MAC: " + macAddress);
                        return;
                    }

                    String controlType = VehicleUtils.resolveControlType(vehicleWithSettings);
                    Log.i(TAG, "Vehicle added for MAC: " + macAddress + " | controlType: " + controlType);
                    WearSyncUtils.syncVehicleState(
                            context,
                            macAddress,
                            false,
                            DISCONNECTED.getDisplayName(),
                            VehicleUtils.resolveVehicleName(vehicle.getName()),
                            vehicle.isActive(),
                            controlType
                    );
                });
                break;

            case VEHICLE_DELETED:
                if (macAddress == null) {
                    Log.e(TAG, "Cannot sync VEHICLE_DELETED: missing macAddress");
                    return;
                }
                WearSyncUtils.syncVehicleState(
                        context,
                        macAddress,
                        false,
                        "Unknown",
                        "DeletedVehicle",
                        false,
                        null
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

    private void syncVehicleConnectionStateAsync(@Nullable String macAddress,
                                                 boolean isConnected,
                                                 String statusText,
                                                 @NonNull VehicleNearbyEvent vehicleNearbyEventType,
                                                 int rssi) {
        if (vehicleRepository == null || macAddress == null) {
            Log.e(TAG, "Cannot sync vehicle connection state: missing "
                    + (vehicleRepository == null ? "vehicleRepository" : "macAddress")
                    + " | vehicleNearbyEventType=" + vehicleNearbyEventType
                    + " | isConnected=" + isConnected);
            return;
        }

        WearSyncUtils.syncVehicleConnectionState(
                context,
                macAddress,
                isConnected,
                statusText
        );

        VehicleNearbyPayload payload = new VehicleNearbyPayload(
                macAddress,
                vehicleNearbyEventType,
                rssi,
                isConnected
        );

        FeedbackUtils.sendVehicleNearbyToWatch(context, payload);
    }

    private void sendVehicleEventToWatchAsync(@Nullable String macAddress,
                                              @NonNull VehicleNearbyEvent event,
                                              int rssi,
                                              boolean isConnected) {
        if (vehicleRepository == null || macAddress == null) {
            Log.e(TAG, "Cannot send vehicle nearby event: missing "
                    + (vehicleRepository == null ? "vehicleRepository" : "macAddress")
                    + " | event=" + event
                    + " | isConnected=" + isConnected);
            return;
        }

        VehicleNearbyPayload payload = new VehicleNearbyPayload(
                macAddress,
                event,
                rssi,
                isConnected
        );

        FeedbackUtils.sendVehicleNearbyToWatch(context, payload);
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
            if (vehicle == null) {
                Log.e(TAG, "Vehicle not found in repository for MAC: " + macAddress
                        + " | command=" + command
                        + " | result=" + result);
                return;
            }

            String vehicleId = vehicle.getId();
            String vehicleName = vehicle.getName() != null && !vehicle.getName().trim().isEmpty()
                    ? vehicle.getName().trim()
                    : VehicleSettingConstants.DEFAULT_VEHICLE_NAME;

            ActionResultPayload payload = new ActionResultPayload(
                    commandLogId,
                    commandStartTime,
                    command,
                    result,
                    vehicleId,
                    vehicle.getMacAddress(),
                    vehicleName,
                    commandSource
            );

            FeedbackUtils.sendActionResultToWatch(context, payload);
        });
    }
}