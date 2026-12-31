package in.kvapps.wirelessstart.ble;

import static in.kvapps.wirelessstart.enums.VehicleEventType.*;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import javax.inject.Inject;
import javax.inject.Singleton;

import dagger.hilt.android.qualifiers.ApplicationContext;
import in.kvapps.wirelessstart.data.PreferenceManager;
import in.kvapps.wirelessstart.domain.VehicleVoltageManager;
import in.kvapps.wirelessstart.dto.VehicleEventData;
import in.kvapps.wirelessstart.enums.VehicleEventType;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.repository.VehicleRepository;

@Singleton
public class BackgroundVehicleEventManager implements VehicleEventRepository.VehicleEventListener {
    private static final String TAG = "VehicleEventRouter";

    private final Context context;
    private final BleManager bleManager;
    private final VehicleRepository vehicleRepository;
    private final PreferenceManager preferenceManager;
    private final VehicleVoltageManager vehicleVoltageManager;

    @Inject
    public BackgroundVehicleEventManager(@ApplicationContext Context context,
                                         BleManager bleManager,
                                         VehicleRepository vehicleRepository,
                                         PreferenceManager preferenceManager,
                                         VehicleVoltageManager vehicleVoltageManager) {
        this.context = context.getApplicationContext();
        this.bleManager = bleManager;
        this.vehicleRepository = vehicleRepository;
        this.preferenceManager = preferenceManager;
        this.vehicleVoltageManager = vehicleVoltageManager;
        // Register permanently at the application level
        VehicleEventRepository.getInstance().addListener(this);
    }

    @Override
    public void onVehicleEvent(String macAddress, VehicleEventType vehicleEventType, VehicleEventData vehicleEventData) {
        if (vehicleEventType == null) {
            return;
        }
        if (vehicleRepository == null) {
            Log.w(TAG, "VehicleRepository unavailable for event: " + vehicleEventType + ", MAC: " + macAddress);
            return;
        }

        vehicleRepository.getVehicleByMacAsync(macAddress, vehicle -> {
            if (vehicle == null) {
                Log.w(TAG, "Missing Vehicle object for event: " + vehicleEventType + ", MAC: " + macAddress);
                return;
            }

            handleResolvedVehicleEvent(macAddress, vehicleEventType, vehicle);
        });
    }

    private void handleResolvedVehicleEvent(@Nullable String macAddress,
                                            @NonNull VehicleEventType vehicleEventType,
                                            @NonNull Vehicle vehicle) {
        switch (vehicleEventType) {
            case CLOSEST_VEHICLE_CHANGED:
                // This now executes reliably even when the phone is in your pocket!
                vehicleRepository.setDefaultVehicleAsync(vehicle.getId(), () ->
                        Log.i(TAG, "Default vehicle automatically updated to: " + vehicle.getName()));
                break;

            case LINK_LOSS_DISCONNECT:
                if (vehicleVoltageManager != null) {
                    vehicleVoltageManager.flush(macAddress);
                }
                break;

            case CONNECTION_SUCCESS:
                startOnConnectInitSequence(macAddress);
                break;

            case CONNECTION_SUCCESS_NO_AUTH:
                Log.d(TAG, "CONNECTION_SUCCESS_NO_AUTH Received, Waiting for AUTH_OK from the firmware");
                break;

            case DISCONNECT_THRESHOLD_EXCEEDED:
                String vehicleName = vehicle.getName() != null ? vehicle.getName() : macAddress;
                Log.w(TAG, "Force disconnecting [" + vehicleName + "] due to persistent low RSSI threshold breach.");

                if (vehicleVoltageManager != null) {
                    vehicleVoltageManager.flush(macAddress);
                }

                // Command BleManager to drop the gatt connection cleanly
                if (bleManager != null && macAddress != null) {
                    bleManager.disconnect(macAddress);
                }
                break;

            case VEHICLE_ENABLED:
                if (bleManager != null) {
                    bleManager.refreshVehiclesScan();
                }
                break;

            case VEHICLE_DISABLED:
            case VEHICLE_DELETED:
                // Do Nothing
                break;

            default:
                break;
        }
    }

    private void startOnConnectInitSequence(@Nullable String macAddress) {
        if (bleManager == null || macAddress == null) {
            return;
        }

        BleDeviceSession session = bleManager.getSession(macAddress);
        if (session != null) {
            boolean savedTelemetryState = preferenceManager != null && preferenceManager.isTelemetryEnabled();
            boolean savedFailSafeState = preferenceManager != null && preferenceManager.isFailSafeEnabled();

            Log.i(TAG, "startOnConnectInitSequenceOld triggered");
            session.syncInitializationSequence(
                    session::sendAutoTimeSync,
                    () -> session.requestPowerState(),
                    () -> session.syncTelemetryState(savedTelemetryState),
                    () -> session.syncFailSafeState(savedFailSafeState),
                    () -> session.requestScheduleFromEsp32(),
                    () -> {
                        Log.i(TAG, "READY_FOR_CONTROL triggered");
                        VehicleEventRepository.getInstance().emitEvent(macAddress, READY_FOR_CONTROL);
                    }
            );
        }
    }
}