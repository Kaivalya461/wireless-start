package in.kvapps.wirelessstart.ble.distance;

import android.util.Log;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import in.kvapps.wirelessstart.enums.SignalState;
import in.kvapps.wirelessstart.repository.VehicleRepository;


/*
* Caches connect and disconnect RSSI thresholds per vehicle,
* deduplicates and runs async database lookups when needed,
* guards callbacks against removed vehicles,
* and supports startup/settings preloading.
* */
public class ThresholdCoordinator {
    private static final String TAG = "ThresholdCoordinator";

    private final VehicleRepository repository;
    private final RssiTelemetryStore telemetryStore;
    private final VehicleReevaluator reevaluator;
    private final int nearbyOffsetDbm;
    private final int defaultDisconnectThresholdDbm;

    private final Map<String, Integer> disconnectCache = new ConcurrentHashMap<>();
    private final Map<String, Integer> connectCache = new ConcurrentHashMap<>();
    private final Set<String> pendingDisconnectLookups = ConcurrentHashMap.newKeySet();
    private final Set<String> pendingConnectLookups = ConcurrentHashMap.newKeySet();

    @FunctionalInterface
    public interface VehicleReevaluator {
        void reevaluateVehicle(String macAddress);
    }

    public ThresholdCoordinator(
            VehicleRepository repository,
            RssiTelemetryStore telemetryStore,
            VehicleReevaluator reevaluator,
            int nearbyOffsetDbm,
            int defaultDisconnectThresholdDbm) {
        this.repository = repository;
        this.telemetryStore = telemetryStore;
        this.reevaluator = reevaluator;
        this.nearbyOffsetDbm = nearbyOffsetDbm;
        this.defaultDisconnectThresholdDbm = defaultDisconnectThresholdDbm;
    }

    public Integer getOrRequestDisconnectThreshold(String macAddress) {
        Integer cached = disconnectCache.get(macAddress);
        if (cached != null) {
            return cached;
        }
        requestDisconnectAsync(macAddress);
        return null;
    }

    public Integer getOrRequestNearbyThreshold(String macAddress) {
        Integer connectThreshold = connectCache.get(macAddress);
        if (connectThreshold == null) {
            requestConnectAsync(macAddress);
            return null;
        }
        return connectThreshold + nearbyOffsetDbm;
    }

    private void requestDisconnectAsync(String macAddress) {
        if (!pendingDisconnectLookups.add(macAddress)) {
            return;
        }
        Log.i(TAG, "Cache miss for " + macAddress + ". Querying DB asynchronously for disconnect threshold.");

        if (repository == null) {
            pendingDisconnectLookups.remove(macAddress);
            if (telemetryStore.isTracked(macAddress)) {
                disconnectCache.put(macAddress, defaultDisconnectThresholdDbm);
            }
            return;
        }

        repository.getDisconnectThresholdAsync(macAddress, threshold -> {
            pendingDisconnectLookups.remove(macAddress);
            if (!telemetryStore.isTracked(macAddress)) {
                return;
            }
            int resolved = threshold != null ? threshold : defaultDisconnectThresholdDbm;
            disconnectCache.put(macAddress, resolved);

            if (reevaluator != null) {
                reevaluator.reevaluateVehicle(macAddress);
            }
        });
    }

    private void requestConnectAsync(String macAddress) {
        if (!pendingConnectLookups.add(macAddress)) {
            return;
        }
        Log.i(TAG, "Cache miss for " + macAddress + ". Querying DB asynchronously for CONNECT threshold.");

        if (repository == null) {
            pendingConnectLookups.remove(macAddress);
            if (telemetryStore.isTracked(macAddress)) {
                connectCache.put(macAddress, SignalState.SUPER_STRONG.getRssiLimit());
            }
            return;
        }

        repository.getConnectThresholdAsync(macAddress, threshold -> {
            pendingConnectLookups.remove(macAddress);
            if (!telemetryStore.isTracked(macAddress)) {
                return;
            }
            int resolved = threshold != null ? threshold : SignalState.SUPER_STRONG.getRssiLimit();
            connectCache.put(macAddress, resolved);

            if (reevaluator != null) {
                reevaluator.reevaluateVehicle(macAddress);
            }
        });
    }

    public void removeVehicle(String macAddress) {
        disconnectCache.remove(macAddress);
        connectCache.remove(macAddress);
        pendingDisconnectLookups.remove(macAddress);
        pendingConnectLookups.remove(macAddress);
    }

    public void clearAll() {
        disconnectCache.clear();
        connectCache.clear();
        pendingDisconnectLookups.clear();
        pendingConnectLookups.clear();
    }

    public void preloadThresholds(String macAddress, Integer connectThreshold, Integer disconnectThreshold) {
        if (macAddress == null) {
            return;
        }
        if (connectThreshold != null) {
            connectCache.put(macAddress, connectThreshold);
            pendingConnectLookups.remove(macAddress);
        }
        if (disconnectThreshold != null) {
            disconnectCache.put(macAddress, disconnectThreshold);
            pendingDisconnectLookups.remove(macAddress);
        }
    }

    public Integer getOrRequestConnectThreshold(String macAddress) {
        Integer cached = connectCache.get(macAddress);
        if (cached != null) {
            return cached;
        }
        requestConnectAsync(macAddress);
        return null;
    }
}