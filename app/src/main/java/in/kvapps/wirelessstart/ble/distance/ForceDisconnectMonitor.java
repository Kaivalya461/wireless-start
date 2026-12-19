package in.kvapps.wirelessstart.ble.distance;

import static in.kvapps.wirelessstart.enums.VehicleEventType.DISCONNECT_THRESHOLD_EXCEEDED;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import in.kvapps.wirelessstart.ble.VehicleEventRepository;
import in.kvapps.wirelessstart.dto.VehicleEventData;

/*
* Monitors connected vehicles for sustained low RSSI below the disconnect threshold
* and emits DISCONNECT_THRESHOLD_EXCEEDED once the required consecutive reading count is met.
* */
public class ForceDisconnectMonitor {
    private final ThresholdCoordinator thresholdCoordinator;
    private final VehicleEventRepository eventRepository;
    private final int requiredLowReadings;

    private final Map<String, Integer> consecutiveLowRssiCounts = new ConcurrentHashMap<>();

    public ForceDisconnectMonitor(
            ThresholdCoordinator thresholdCoordinator,
            VehicleEventRepository eventRepository,
            int requiredLowReadings) {
        this.thresholdCoordinator = thresholdCoordinator;
        this.eventRepository = eventRepository;
        this.requiredLowReadings = requiredLowReadings;
    }

    public void evaluate(String macAddress, boolean isConnected, int rssi) {
        if (!isConnected) {
            consecutiveLowRssiCounts.remove(macAddress);
            return;
        }

        Integer disconnectThreshold = thresholdCoordinator.getOrRequestDisconnectThreshold(macAddress);
        if (disconnectThreshold == null) {
            return;
        }

        if (rssi < disconnectThreshold) {
            int lowCount = consecutiveLowRssiCounts.merge(macAddress, 1, Integer::sum);
            if (lowCount >= requiredLowReadings) {
                consecutiveLowRssiCounts.remove(macAddress);
                var disconnectData = new VehicleEventData(
                        macAddress, isConnected, rssi, DISCONNECT_THRESHOLD_EXCEEDED);
                eventRepository.emitEvent(macAddress, DISCONNECT_THRESHOLD_EXCEEDED, disconnectData);
            }
        } else {
            consecutiveLowRssiCounts.remove(macAddress);
        }
    }

    public void resetStreaks(String macAddress) {
        consecutiveLowRssiCounts.remove(macAddress);
    }

    public void resetVehicle(String macAddress) {
        consecutiveLowRssiCounts.remove(macAddress);
    }
}