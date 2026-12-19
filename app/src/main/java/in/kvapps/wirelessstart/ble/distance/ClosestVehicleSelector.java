package in.kvapps.wirelessstart.ble.distance;

import static in.kvapps.wirelessstart.enums.VehicleEventType.CLOSEST_VEHICLE_CHANGED;

import java.util.Map;
import java.util.Objects;

import in.kvapps.wirelessstart.ble.VehicleEventRepository;
import in.kvapps.wirelessstart.data.PreferenceManager;

/*
* Picks and switches the active closest vehicle (CLOSEST_VEHICLE_CHANGED)
* when auto-default vehicle selection is enabled,
* applying a minimum RSSI floor, hysteresis margin, and challenger poll debouncing.
* */
public class ClosestVehicleSelector {
    private final PreferenceManager prefs;
    private final RssiTelemetryStore telemetryStore;
    private final VehicleEventRepository eventRepository;
    private final RssiTelemetryStore.OnVehicleStaleListener staleListener;
    private final int hysteresisDbm;
    private final int requiredSwitchPolls;
    private final int minClosestRssiDbm;

    private volatile String closestMac = null;
    private String pendingChallengerMac = null;
    private int consecutiveChallengerPolls = 0;

    public ClosestVehicleSelector(
            PreferenceManager prefs,
            RssiTelemetryStore telemetryStore,
            VehicleEventRepository eventRepository,
            RssiTelemetryStore.OnVehicleStaleListener staleListener,
            int hysteresisDbm,
            int requiredSwitchPolls,
            int minClosestRssiDbm) {
        this.prefs = prefs;
        this.telemetryStore = telemetryStore;
        this.eventRepository = eventRepository;
        this.staleListener = staleListener;
        this.hysteresisDbm = hysteresisDbm;
        this.requiredSwitchPolls = requiredSwitchPolls;
        this.minClosestRssiDbm = minClosestRssiDbm;
    }

    public String getClosestVehicleMac() {
        return closestMac;
    }

    public void onVehicleRemoved(String macAddress, long nowMs) {
        synchronized (this) {
            if (Objects.equals(pendingChallengerMac, macAddress)) {
                pendingChallengerMac = null;
                consecutiveChallengerPolls = 0;
            }
            if (Objects.equals(closestMac, macAddress)) {
                closestMac = null;
                evaluate(nowMs);
            }
        }
    }

    public void evaluate(long nowMs) {
        synchronized (this) {
            if (prefs != null && !prefs.isAutoDefaultVehicleEnabled()) {
                reset();
                return;
            }

            telemetryStore.pruneStale(nowMs, staleListener);

            Map<String, Integer> candidates = telemetryStore.snapshotFilteredRssi();
            if (candidates.isEmpty()) {
                reset();
                return;
            }

            if (closestMac != null && !candidates.containsKey(closestMac)) {
                reset();
            }

            if (closestMac == null) {
                String strongestMac = null;
                int strongestRssi = minClosestRssiDbm - 1;
                for (Map.Entry<String, Integer> entry : candidates.entrySet()) {
                    if (entry.getValue() > strongestRssi) {
                        strongestRssi = entry.getValue();
                        strongestMac = entry.getKey();
                    }
                }
                if (strongestMac != null) {
                    closestMac = strongestMac;
                    pendingChallengerMac = null;
                    consecutiveChallengerPolls = 0;
                    eventRepository.emitEvent(closestMac, CLOSEST_VEHICLE_CHANGED);
                }
                return;
            }

            Integer currentClosestRssi = candidates.get(closestMac);
            if (currentClosestRssi == null) {
                reset();
                evaluate(nowMs);
                return;
            }

            String bestChallenger = null;
            int challengerThreshold = Math.max(currentClosestRssi + hysteresisDbm, minClosestRssiDbm);
            int bestChallengerRssi = challengerThreshold - 1;

            for (Map.Entry<String, Integer> entry : candidates.entrySet()) {
                String mac = entry.getKey();
                int rssi = entry.getValue();
                if (!mac.equals(closestMac) && rssi >= challengerThreshold && rssi > bestChallengerRssi) {
                    bestChallengerRssi = rssi;
                    bestChallenger = mac;
                }
            }

            if (bestChallenger != null) {
                if (bestChallenger.equals(pendingChallengerMac)) {
                    consecutiveChallengerPolls++;
                } else {
                    pendingChallengerMac = bestChallenger;
                    consecutiveChallengerPolls = 1;
                }

                if (consecutiveChallengerPolls >= requiredSwitchPolls) {
                    closestMac = bestChallenger;
                    pendingChallengerMac = null;
                    consecutiveChallengerPolls = 0;
                    eventRepository.emitEvent(closestMac, CLOSEST_VEHICLE_CHANGED);
                }
            } else {
                pendingChallengerMac = null;
                consecutiveChallengerPolls = 0;
            }
        }
    }

    private void reset() {
        closestMac = null;
        pendingChallengerMac = null;
        consecutiveChallengerPolls = 0;
    }
}