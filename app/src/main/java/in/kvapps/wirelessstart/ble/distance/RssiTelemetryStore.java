package in.kvapps.wirelessstart.ble.distance;

import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/*
* Tracks raw RSSI, connection state, and timestamps per vehicle,
* computes a smoothed RSSI using a sliding median window and EMA,
* and prunes stale entries (along with resetting active debounce streaks).
* */
public class RssiTelemetryStore {
    private static final int MAX_DBM_HISTORY_SIZE = 5;

    // In RssiTelemetryStore (asymmetric EMA: snappier on rising RSSI, steadier on falling RSSI)
    private static final float DBM_EMA_ALPHA_UP = 0.65f;
    private static final float DBM_EMA_ALPHA_DOWN = 0.35f;

    private final long staleRssiMs;
    private final Map<String, Integer> latestRawRssi = new ConcurrentHashMap<>();
    private final Map<String, Integer> filteredRssi = new ConcurrentHashMap<>();
    private final Map<String, Long> lastUpdatedMs = new ConcurrentHashMap<>();
    private final Map<String, Boolean> connectedState = new ConcurrentHashMap<>();
    private final Map<String, List<Integer>> dbmHistory = new ConcurrentHashMap<>();
    private final Map<String, Float> dbmEma = new ConcurrentHashMap<>();

    @FunctionalInterface
    public interface OnVehicleStaleListener {
        void onVehicleStale(String macAddress);
    }

    public RssiTelemetryStore(long staleRssiMs) {
        this.staleRssiMs = staleRssiMs;
    }

    public int recordSample(String macAddress, boolean isConnected, int rawRssi, long nowMs) {
        int filtered = computeFilteredRssi(macAddress, rawRssi);
        latestRawRssi.put(macAddress, rawRssi);
        filteredRssi.put(macAddress, filtered);
        lastUpdatedMs.put(macAddress, nowMs);
        connectedState.put(macAddress, isConnected);
        return filtered;
    }

    private int computeFilteredRssi(String macAddress, int rawRssi) {
        List<Integer> history = dbmHistory.computeIfAbsent(macAddress, k -> new ArrayList<>());
        synchronized (history) {
            history.add(rawRssi);
            if (history.size() > MAX_DBM_HISTORY_SIZE) {
                history.remove(0);
            }

            List<Integer> sorted = new ArrayList<>(history);
            Collections.sort(sorted);
            int size = sorted.size();
            int medianRssi = (size % 2 == 0)
                    ? (sorted.get((size / 2) - 1) + sorted.get(size / 2)) / 2
                    : sorted.get(size / 2);

            Float prevEma = dbmEma.get(macAddress);
            float nextEma;
            if (prevEma == null) {
                nextEma = medianRssi;
            } else {
                float alpha = (medianRssi > prevEma) ? DBM_EMA_ALPHA_UP : DBM_EMA_ALPHA_DOWN;
                nextEma = prevEma + alpha * (medianRssi - prevEma);
            }
            dbmEma.put(macAddress, nextEma);
            return Math.round(nextEma);
        }
    }

    public boolean isTracked(String macAddress) {
        return filteredRssi.containsKey(macAddress);
    }

    public Integer getFilteredRssi(String macAddress) {
        return filteredRssi.get(macAddress);
    }

    public Boolean isConnected(String macAddress) {
        return connectedState.get(macAddress);
    }

    public Map<String, Integer> snapshotFilteredRssi() {
        return new HashMap<>(filteredRssi);
    }

    public void pruneStale(long nowMs, OnVehicleStaleListener listener) {
        lastUpdatedMs.entrySet().removeIf(entry -> {
            boolean stale = (nowMs - entry.getValue()) > staleRssiMs;
            if (stale) {
                String staleMac = entry.getKey();
                remove(staleMac);
                if (listener != null) {
                    listener.onVehicleStale(staleMac);
                }
            }
            return stale;
        });
    }

    public void remove(String macAddress) {
        latestRawRssi.remove(macAddress);
        filteredRssi.remove(macAddress);
        lastUpdatedMs.remove(macAddress);
        connectedState.remove(macAddress);
        dbmHistory.remove(macAddress);
        dbmEma.remove(macAddress);
    }

    private static final String TAG = "RssiTelemetryStore";
    public boolean isFilteredRssiBelow(String macAddress, long nowMs, int minRssiDbm) {
        if (macAddress == null) {
            Log.d(TAG, "isFilteredRssiBelow: macAddress is null -> false");
            return false;
        }

        Long updatedAt = lastUpdatedMs.get(macAddress);
        if (updatedAt == null) {
            Log.d(TAG, "isFilteredRssiBelow: no lastUpdatedMs for mac=" + macAddress + " -> false");
            return false;
        }

        long ageMs = nowMs - updatedAt;
        if (ageMs > staleRssiMs) {
            Log.d(TAG, "isFilteredRssiBelow: stale RSSI for mac=" + macAddress
                    + ", ageMs=" + ageMs + " > staleRssiMs=" + staleRssiMs + " -> false");
            return false;
        }

        Integer latestFiltered = filteredRssi.get(macAddress);
        boolean below = latestFiltered != null && latestFiltered < minRssiDbm;
        Log.d(TAG, "isFilteredRssiBelow: mac=" + macAddress
                + ", filteredRssi=" + latestFiltered
                + ", threshold=" + minRssiDbm
                + ", ageMs=" + ageMs
                + " -> " + below);
        return below;
    }
}