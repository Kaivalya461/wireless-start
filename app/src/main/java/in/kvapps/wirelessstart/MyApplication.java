package in.kvapps.wirelessstart;

import androidx.annotation.NonNull;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.ProcessLifecycleOwner;

import com.google.firebase.firestore.FirebaseFirestore;

import java.util.Map;

import in.kvapps.wirelessstart.ble.BleCommandManager;
import in.kvapps.wirelessstart.ble.BleManager;
import in.kvapps.wirelessstart.ble.VehicleDistanceManager;
import in.kvapps.wirelessstart.ble.BackgroundVehicleEventManager;
import in.kvapps.wirelessstart.data.PreferenceManager;
import in.kvapps.wirelessstart.repository.AccountAccessRepository;
import in.kvapps.wirelessstart.repository.CommandLogsRepository;
import in.kvapps.wirelessstart.repository.VehicleAccessRepository;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.util.VehicleCloudSync;

public class MyApplication extends android.app.Application {

    private BleManager bleManager;
    private PreferenceManager preferenceManager;
    private VehicleRepository vehicleRepository;
    private WearSyncManager wearSyncManager;
    private BackgroundVehicleEventManager backgroundVehicleEventManager;
    private BleCommandManager bleCommandManager;
    private CommandLogsRepository commandLogsRepository;
    private AccountAccessRepository accountAccessRepository;
    private VehicleAccessRepository vehicleAccessRepository;
    private VehicleCloudSync vehicleCloudSync;
    private FirebaseFirestore firestore;

    @Override
    public void onCreate() {
        super.onCreate();

        preferenceManager = new PreferenceManager(this);

        // Initialize VehicleRepository once globally
        vehicleRepository = new VehicleRepository(this);

        // Centralize BleManager initialization here once at application startup
        bleManager = new BleManager(this, null);

        // Initialize BackgroundVehicleEventManager as a single instance app-wide
        backgroundVehicleEventManager = BackgroundVehicleEventManager.getInstance(this);

        // Initialize BleCommandManager as a single instance app-wide
        bleCommandManager = BleCommandManager.getInstance(this);

        // Initialize WearSyncManager as a single instance app-wide
        wearSyncManager = WearSyncManager.getInstance(this);

        VehicleDistanceManager distanceManager = VehicleDistanceManager.getInstance(this);
        preloadVehicleThresholdsAsync(distanceManager);

        commandLogsRepository = CommandLogsRepository.getInstance(this);

        accountAccessRepository = AccountAccessRepository.getInstance(this);
        vehicleAccessRepository = VehicleAccessRepository.getInstance(this);
        vehicleCloudSync = VehicleCloudSync.getInstance(this);
        firestore = FirebaseFirestore.getInstance();

        // Observe when the app comes to the foreground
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

    public BleManager getBleManager() {
        return bleManager;
    }

    public PreferenceManager getPreferenceManager() {
        return preferenceManager;
    }

    public VehicleRepository getVehicleRepository() {
        return vehicleRepository;
    }

    public WearSyncManager getWearSyncManager() {
        return wearSyncManager;
    }

    public BackgroundVehicleEventManager getBackgroundVehicleEventManager() {
        return backgroundVehicleEventManager;
    }
    public BleCommandManager getBleCommandManager() {
        return bleCommandManager;
    }

    public CommandLogsRepository getCommandLogsRepository() {
        return commandLogsRepository;
    }

    public AccountAccessRepository getAccountAccessRepository() {
        return accountAccessRepository;
    }

    public VehicleAccessRepository getVehicleAccessRepository() {
        return vehicleAccessRepository;
    }

    public VehicleCloudSync getVehicleCloudSync() {
        return vehicleCloudSync;
    }

    private void preloadVehicleThresholdsAsync(VehicleDistanceManager distanceManager) {
        if (vehicleRepository == null || distanceManager == null) {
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