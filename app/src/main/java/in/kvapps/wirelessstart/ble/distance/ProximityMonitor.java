package in.kvapps.wirelessstart.ble.distance;

import static in.kvapps.wirelessstart.enums.VehicleEventType.ENTERED_NEARBY;
import static in.kvapps.wirelessstart.enums.VehicleEventType.EXITED_NEARBY;

import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import in.kvapps.wirelessstart.ble.VehicleEventRepository;
import in.kvapps.wirelessstart.dto.VehicleEventData;

/*
- Evaluates ENTERED_NEARBY and EXITED_NEARBY transitions
- using a hysteresis gap between enter and exit thresholds
- and poll-count debouncing to prevent flutter.
- */
public class ProximityMonitor {
    private static final String TAG = "ProximityMonitor";
    private static final SimpleDateFormat LOG_TIME_FORMAT =
            new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);

    private final ThresholdCoordinator thresholdCoordinator;
    private final VehicleEventRepository eventRepository;
    private final int exitHysteresisDbm;
    private final int requiredReadings;

    private final Set<String> nearbySentVehicles = ConcurrentHashMap.newKeySet();
    private final Set<String> exitedSentVehicles = ConcurrentHashMap.newKeySet();
    private final Map<String, Integer> consecutiveNearbyCounts = new ConcurrentHashMap<>();
    private final Map<String, Integer> consecutiveFarCounts = new ConcurrentHashMap<>();

    public ProximityMonitor(
            ThresholdCoordinator thresholdCoordinator,
            VehicleEventRepository eventRepository,
            int exitHysteresisDbm,
            int requiredReadings) {
        this.thresholdCoordinator = thresholdCoordinator;
        this.eventRepository = eventRepository;
        this.exitHysteresisDbm = exitHysteresisDbm;
        this.requiredReadings = requiredReadings;
    }

    public void evaluate(String macAddress, boolean isConnected, int rssi) {
        Integer nearbyThreshold = thresholdCoordinator.getOrRequestNearbyThreshold(macAddress);
        if (nearbyThreshold == null) {
            return;
        }

        int exitThreshold = nearbyThreshold - exitHysteresisDbm;

        if (rssi >= nearbyThreshold) {
            consecutiveFarCounts.remove(macAddress);
            int strongCount = consecutiveNearbyCounts.merge(macAddress, 1, Integer::sum);

            if (strongCount >= requiredReadings && !nearbySentVehicles.contains(macAddress)) {
                nearbySentVehicles.add(macAddress);
                exitedSentVehicles.remove(macAddress);

                var enteredData = new VehicleEventData(macAddress, isConnected, rssi, ENTERED_NEARBY);
//                logEventEmitted("ENTERED_NEARBY", macAddress, isConnected, rssi, nearbyThreshold);
                eventRepository.emitEvent(macAddress, ENTERED_NEARBY, enteredData);
            }
        } else {
            consecutiveNearbyCounts.remove(macAddress);

            if (rssi < exitThreshold) {
                int farCount = consecutiveFarCounts.merge(macAddress, 1, Integer::sum);

                if (farCount >= requiredReadings) {
                    consecutiveFarCounts.remove(macAddress);
                    if (nearbySentVehicles.remove(macAddress) && exitedSentVehicles.add(macAddress)) {
                        var exitedData = new VehicleEventData(macAddress, isConnected, rssi, EXITED_NEARBY);
//                        logEventEmitted("EXITED_NEARBY", macAddress, isConnected, rssi, exitThreshold);
                        eventRepository.emitEvent(macAddress, EXITED_NEARBY, exitedData);
                    }
                }
            } else {
                consecutiveFarCounts.remove(macAddress);
            }
        }
    }

    private void logEventEmitted(
            String eventName,
            String macAddress,
            boolean isConnected,
            int rssi,
            int thresholdDbm) {
        String timestamp = formatTimestamp(System.currentTimeMillis());
        Log.i(TAG, "[" + timestamp + "] Emitting " + eventName
                + " | mac=" + macAddress
                + " | rssi=" + rssi + " dBm"
                + " | threshold=" + thresholdDbm + " dBm"
                + " | connected=" + isConnected);
    }

    private static String formatTimestamp(long epochMs) {
        synchronized (LOG_TIME_FORMAT) {
            return LOG_TIME_FORMAT.format(new Date(epochMs));
        }
    }

    public void resetStreaks(String macAddress) {
        consecutiveNearbyCounts.remove(macAddress);
        consecutiveFarCounts.remove(macAddress);
    }

    public void resetVehicle(String macAddress) {
        nearbySentVehicles.remove(macAddress);
        exitedSentVehicles.remove(macAddress);
        resetStreaks(macAddress);
    }
}