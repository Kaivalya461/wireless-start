package in.kvapps.wirelessstart.ble;

import android.content.Context;
import android.os.SystemClock;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import in.kvapps.wirelessstart.MyApplication;
import in.kvapps.wirelessstart.ble.distance.ClosestVehicleSelector;
import in.kvapps.wirelessstart.ble.distance.ForceDisconnectMonitor;
import in.kvapps.wirelessstart.ble.distance.ProximityMonitor;
import in.kvapps.wirelessstart.ble.distance.RssiTelemetryStore;
import in.kvapps.wirelessstart.ble.distance.ThresholdCoordinator;
import in.kvapps.wirelessstart.data.PreferenceManager;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.util.RssiFilter;

public class VehicleDistanceManager {
    private static final long STALE_RSSI_MS = 2000L;

    private static final int NEARBY_OFFSET_DBM = 9;
    private static final int EXIT_HYSTERESIS_DBM = 11;
    private static final int REQUIRED_PROXIMITY_READINGS = 3; // ~0.8s - 1.2s at 400ms/poll

    private static final int DEFAULT_DISCONNECT_THRESHOLD_DBM = -85;
    private static final int REQUIRED_CONSECUTIVE_LOW_READINGS = 2; // ~0.8s at 400ms/poll

    private static final int HYSTERESIS_DBM = 5;
    private static final int REQUIRED_CLOSEST_SWITCH_POLLS = 2; // ~0.8s at 400ms/poll
    private static final int MIN_CLOSEST_RSSI_DBM = -80;

    private static volatile VehicleDistanceManager instance;

    private final Context context;
    private final PreferenceManager preferenceManager;
    private final VehicleRepository vehicleRepository;

    private final Map<String, Object> vehicleLocks = new ConcurrentHashMap<>();
    private final Map<String, RssiFilter> uiWidthFilters = new ConcurrentHashMap<>();

    private final RssiTelemetryStore telemetryStore;
    private final ThresholdCoordinator thresholdCoordinator;
    private final ProximityMonitor proximityMonitor;
    private final ForceDisconnectMonitor forceDisconnectMonitor;
    private final ClosestVehicleSelector closestVehicleSelector;

    private VehicleDistanceManager(Context context) {
        this.context = context.getApplicationContext();
        MyApplication app = (MyApplication) this.context;
        this.preferenceManager = app.getPreferenceManager();
        this.vehicleRepository = app.getVehicleRepository();

        VehicleEventRepository eventRepository = VehicleEventRepository.getInstance();

        this.telemetryStore = new RssiTelemetryStore(STALE_RSSI_MS);
        this.thresholdCoordinator = new ThresholdCoordinator(
                this.vehicleRepository,
                this.telemetryStore,
                this::reevaluateSingleVehicle,
                NEARBY_OFFSET_DBM,
                DEFAULT_DISCONNECT_THRESHOLD_DBM
        );
        this.proximityMonitor = new ProximityMonitor(
                this.thresholdCoordinator,
                eventRepository,
                EXIT_HYSTERESIS_DBM,
                REQUIRED_PROXIMITY_READINGS
        );
        this.forceDisconnectMonitor = new ForceDisconnectMonitor(
                this.thresholdCoordinator,
                eventRepository,
                REQUIRED_CONSECUTIVE_LOW_READINGS
        );
        this.closestVehicleSelector = new ClosestVehicleSelector(
                this.preferenceManager,
                this.telemetryStore,
                eventRepository,
                staleMac -> {
                    proximityMonitor.resetStreaks(staleMac);
                    forceDisconnectMonitor.resetStreaks(staleMac);
                },
                HYSTERESIS_DBM,
                REQUIRED_CLOSEST_SWITCH_POLLS,
                MIN_CLOSEST_RSSI_DBM
        );
    }

    public static VehicleDistanceManager getInstance(Context context) {
        VehicleDistanceManager local = instance;
        if (local == null) {
            synchronized (VehicleDistanceManager.class) {
                local = instance;
                if (local == null) {
                    local = new VehicleDistanceManager(context);
                    instance = local;
                }
            }
        }
        return local;
    }

    public static VehicleDistanceManager getInstance() {
        VehicleDistanceManager local = instance;
        if (local == null) {
            throw new IllegalStateException(
                    "VehicleDistanceManager must be initialized with context first via getInstance(Context)");
        }
        return local;
    }

    public void updateVehicleRssi(String macAddress, boolean isConnected, int rawRssi) {
        if (macAddress == null || rawRssi >= 0 || rawRssi == -999) {
            return;
        }

        long now = SystemClock.elapsedRealtime();
        Object lock = lockFor(macAddress);

        synchronized (lock) {
            int filteredRssi = telemetryStore.recordSample(macAddress, isConnected, rawRssi, now);
            forceDisconnectMonitor.evaluate(macAddress, isConnected, filteredRssi);
            proximityMonitor.evaluate(macAddress, isConnected, filteredRssi);
        }

        closestVehicleSelector.evaluate(now);
    }

    private void reevaluateSingleVehicle(String macAddress) {
        Object lock = lockFor(macAddress);
        synchronized (lock) {
            Integer latestFiltered = telemetryStore.getFilteredRssi(macAddress);
            Boolean latestConnected = telemetryStore.isConnected(macAddress);
            if (latestFiltered != null) {
                boolean connected = Boolean.TRUE.equals(latestConnected);
                forceDisconnectMonitor.evaluate(macAddress, connected, latestFiltered);
                proximityMonitor.evaluate(macAddress, connected, latestFiltered);
            }
        }
    }

    public int getSmoothedWidth(String macAddress, int rawRssi, int parentWidth, int connectRssiThreshold) {
        RssiFilter filter = uiWidthFilters.computeIfAbsent(macAddress, k -> new RssiFilter());
        return filter.filterAndSmooth(rawRssi, parentWidth, connectRssiThreshold);
    }

    public void removeVehicle(String macAddress) {
        if (macAddress == null) {
            return;
        }
        Object lock = lockFor(macAddress);
        synchronized (lock) {
            uiWidthFilters.remove(macAddress);
            telemetryStore.remove(macAddress);
            thresholdCoordinator.removeVehicle(macAddress);
            proximityMonitor.resetVehicle(macAddress);
            forceDisconnectMonitor.resetVehicle(macAddress);
        }
        vehicleLocks.remove(macAddress);
        closestVehicleSelector.onVehicleRemoved(macAddress, SystemClock.elapsedRealtime());
    }

    public String getClosestVehicleMac() {
        return closestVehicleSelector.getClosestVehicleMac();
    }

    private Object lockFor(String macAddress) {
        return vehicleLocks.computeIfAbsent(macAddress, k -> new Object());
    }

    // Inside VehicleDistanceManager.java
    public void preloadVehicleThresholds(String macAddress, Integer connectThreshold, Integer disconnectThreshold) {
        if (macAddress == null) {
            return;
        }
        thresholdCoordinator.preloadThresholds(macAddress, connectThreshold, disconnectThreshold);
    }
}