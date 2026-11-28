package in.kvapps.wirelessstart;

import androidx.annotation.NonNull;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.ProcessLifecycleOwner;

import java.util.Map;
import java.util.concurrent.TimeUnit;

import javax.inject.Inject;

import dagger.hilt.android.HiltAndroidApp;
import in.kvapps.wirelessstart.ble.BackgroundVehicleEventManager;
import in.kvapps.wirelessstart.ble.BleCommandManager;
import in.kvapps.wirelessstart.ble.BleManager;
import in.kvapps.wirelessstart.ble.VehicleDistanceManager;
import in.kvapps.wirelessstart.ble.security.BleAuthCoordinator;
import in.kvapps.wirelessstart.ble.security.TrustedUserStore;
import in.kvapps.wirelessstart.data.PreferenceManager;
import in.kvapps.wirelessstart.domain.DeviceProtocolHandler;
import in.kvapps.wirelessstart.repository.CommandLogsRepository;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.util.VehicleCloudSync;

@HiltAndroidApp
public class MyApplication extends android.app.Application {

    @Inject BleManager bleManager;
    @Inject PreferenceManager preferenceManager;
    @Inject VehicleRepository vehicleRepository;
    @Inject BackgroundVehicleEventManager backgroundVehicleEventManager;
    @Inject TrustedUserStore trustedUserStore;
    @Inject BleCommandManager bleCommandManager;
    @Inject VehicleDistanceManager vehicleDistanceManager;
    @Inject WearSyncManager wearSyncManager;
    @Inject CommandLogsRepository commandLogsRepository;
    @Inject VehicleCloudSync vehicleCloudSync;
    @Inject BleAuthCoordinator bleAuthCoordinator;
    @Inject DeviceProtocolHandler deviceProtocolHandler;

    @Override
    public void onCreate() {
        super.onCreate();

        preloadVehicleThresholdsAsync(vehicleDistanceManager, vehicleRepository);

        observeForegroundLifecycle();
    }

    private void observeForegroundLifecycle() {
        ProcessLifecycleOwner.get().getLifecycle().addObserver(new DefaultLifecycleObserver() {
            @Override
            public void onStart(@NonNull LifecycleOwner owner) {
                DefaultLifecycleObserver.super.onStart(owner);

                if (!preferenceManager.isForegroundServiceEnabled() && bleManager != null) {
                    bleManager.startMultiVehicleScan();
                }
            }
        });
    }

    public VehicleCloudSync getVehicleCloudSync() {
        return vehicleCloudSync;
    }

    private void preloadVehicleThresholdsAsync(VehicleDistanceManager distanceManager,
                                               VehicleRepository vehicleRepository) {
        if (distanceManager == null) {
            return;
        }

        vehicleRepository.getAllVehicleThresholdsAsync(thresholdMap -> {
            if (thresholdMap == null || thresholdMap.isEmpty()) {
                return;
            }
            for (Map.Entry<String, VehicleRepository.ThresholdPair> entry : thresholdMap.entrySet()) {
                String mac = entry.getKey();
                VehicleRepository.ThresholdPair pair = entry.getValue();
                if (mac != null && pair != null) {
                    distanceManager.preloadVehicleThresholds(
                            mac,
                            pair.connectThreshold,
                            pair.disconnectThreshold
                    );
                }
            }
        });
    }
}