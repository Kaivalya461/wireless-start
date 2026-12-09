package in.kvapps.wirelessstart.domain;

import static in.kvapps.wirelessstart.enums.VehicleEventType.POWER_RELAY_STATE_EVENT;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.time.format.DateTimeFormatter;
import java.util.function.Function;

import javax.inject.Inject;
import javax.inject.Singleton;

import dagger.hilt.android.qualifiers.ApplicationContext;
import in.kvapps.wirelessstart.ble.BleDeviceSession;
import in.kvapps.wirelessstart.ble.VehicleEventRepository;
import in.kvapps.wirelessstart.ble.security.BleAuthCoordinator;
import in.kvapps.wirelessstart.ble.security.OwnerClaimManager;
import in.kvapps.wirelessstart.ble.security.TrustedUserProvisionManager;
import in.kvapps.wirelessstart.data.PreferenceManager;
import in.kvapps.wirelessstart.dto.VehicleEventData;
import in.kvapps.wirelessstart.util.WearSyncUtils;

@Singleton
public class DeviceProtocolHandler {
    private static final String TAG = "ProtocolHandler";
    private final Context context;
    private final PreferenceManager preferenceManager;
    private final OwnerClaimManager ownerClaimManager;
    private final TrustedUserProvisionManager trustedUserProvisionManager;

    @Nullable
    private ProtocolListener listener;

    public interface ProtocolListener {
        void onVoltageReady(String macAddress, float voltage);
        void onProtocolLog(String message);
        void onVehicleConfigReceived(String macAddress, String deviceName, boolean startEnabled,
                                     boolean stopEnabled, boolean battEnabled, boolean powerSwitchEnabled,
                                     boolean supportsAck);
        void onPowerStateReceived(String macAddress, boolean isPoweredOn);
        void onSlotReceived(String macAddress, int slotId, int role);
    }

    @Inject
    public DeviceProtocolHandler(@ApplicationContext Context context,
                                 PreferenceManager preferenceManager,
                                 OwnerClaimManager ownerClaimManager,
                                 TrustedUserProvisionManager trustedUserProvisionManager) {
        this.context = context.getApplicationContext();
        this.preferenceManager = preferenceManager;
        this.ownerClaimManager = ownerClaimManager;
        this.trustedUserProvisionManager = trustedUserProvisionManager;
    }

    public void setListener(@NonNull ProtocolListener listener) {
        this.listener = listener;
    }

    // Process incoming raw BLE byte arrays mapped to the specific vehicle MAC address
    public void parseIncomingData(String macAddress, byte[] data) {
        if (data == null || data.length == 0) return;

        String payloadString = new String(data).trim();

        // 1. Handle Vehicle Configuration Response (CONF:Name,StartEn,StopEn,BattEn,PowerSwitchEn,SupportsAck)
        if (payloadString.startsWith("CONF:")) {
            try {
                String configData = payloadString.substring(5);
                String[] parts = configData.split(",");

                if (parts.length >= 4) {
                    String deviceName = parts[0];
                    boolean startEnabled = parts[1].equals("1");
                    boolean stopEnabled = parts[2].equals("1");
                    boolean battEnabled = parts[3].equals("1");

                    // Optional PowerSwitchEn (default to false if legacy firmware omitted it)
                    boolean powerSwitchEnabled = (parts.length > 4) && parts[4].equals("1");

                    // Optional SupportsAck (default to false if legacy firmware omitted it)
                    boolean supportsAck = (parts.length > 5) && parts[5].equals("1");

                    if (listener != null) {
                        listener.onVehicleConfigReceived(macAddress, deviceName, startEnabled,
                                stopEnabled, battEnabled, powerSwitchEnabled,
                                supportsAck);
//                        listener.onProtocolLog("[nRF52 RX][" + macAddress + "] Config Synced -> Name: " + deviceName + " | SupportsAck: " + supportsAck);
                        listener.onProtocolLog("Config from target device: " + deviceName + ", Raw String -> " + payloadString);
                    }
                }
            } catch (Exception e) {
                if (listener != null) {
                    listener.onProtocolLog("Failed to parse vehicle configuration payload from " + macAddress);
                }
            }
            return;
        }

        // 2. Handle Explicit Power Status Response (PWR_STATUS:ON or PWR_STATUS:OFF)
        if (payloadString.startsWith("PWR_STATUS:")) {
            try {
                boolean isPoweredOn = payloadString.substring(11).trim().equalsIgnoreCase("ON");
                var powerRelayStateData = new VehicleEventData(macAddress, true, -999, POWER_RELAY_STATE_EVENT, isPoweredOn);
                VehicleEventRepository.getInstance().emitEvent(macAddress, POWER_RELAY_STATE_EVENT, powerRelayStateData);
                if (listener != null) {
                    listener.onPowerStateReceived(macAddress, isPoweredOn);
//                    listener.onProtocolLog("[nRF52 RX][" + macAddress + "] Power State Synced -> " + (isPoweredOn ? "ON" : "OFF"));
                }
            } catch (Exception e) {
                if (listener != null) {
                    listener.onProtocolLog("Failed to parse power role payload from " + macAddress);
                }
            }
            return;
        }

        // 3. Handle Text / Command Protocol Responses (e.g. Schedule sync from ESP32/nRF52)
        if (payloadString.startsWith("SCHED_IS:")) {
            // Only process schedule updates if the toggle is enabled in preferences
            if (!preferenceManager.isEngineScheduleEnabled()) {
                return;
            }

            try {
                long serverEpoch = Long.parseLong(payloadString.substring(9).trim());
                if (listener == null) {
                    Log.e(TAG, "ERROR -> DeviceProtocolHandler.listener is null");
                    return;
                }

                // Save locally and push down to watch via Data Layer
                preferenceManager.saveEngineScheduledRunTime(serverEpoch);
                WearSyncUtils.syncScheduleToWear(context, serverEpoch);

                // Handle cancellation / empty schedule explicitly
                if (serverEpoch == 0) {
//                    listener.onProtocolLog("[nRF52 RX][" + macAddress + "] Engine-Run Schedule Cancelled");
                    return;
                }

                // Convert epoch (seconds) to a readable formatted date/time string
                String formattedDate = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                        .withZone(java.time.ZoneId.systemDefault())
                        .format(java.time.Instant.ofEpochMilli(serverEpoch * 1000));

//                listener.onProtocolLog("[nRF52 RX][" + macAddress + "] Engine-Run Schedule Completed -> " + formattedDate);

            } catch (NumberFormatException e) {
                if (listener != null) listener.onProtocolLog("Failed to parse schedule epoch from nRF52 [" + macAddress + "].");
            }
            return;
        }

        if (payloadString.startsWith("SLOT:")) {
            try {
                String[] parts = payloadString.substring(5).trim().split(",");
                if (parts.length >= 2) {
                    int slotId = Integer.parseInt(parts[0].trim());
                    int role = Integer.parseInt(parts[1].trim());
                    if (listener != null) {
                        listener.onSlotReceived(macAddress, slotId, role);
                    }
                }
            } catch (NumberFormatException e) {
                if (listener != null) {
                    listener.onProtocolLog("Failed to parse slot payload from " + macAddress);
                }
            }
            return;
        }

        if (ownerClaimManager != null && ownerClaimManager.hasPendingClaim(macAddress)) {
            ownerClaimManager.handleNotification(macAddress, data);
        }

        if (trustedUserProvisionManager != null && trustedUserProvisionManager.hasPendingProvision(macAddress)) {
            trustedUserProvisionManager.handleNotification(macAddress, data);
        }

        // 3. Handle Binary Telemetry Payload (Voltage: High Byte + Low Byte)
        if (data.length >= 2) {
            int highByte = data[0] & 0xFF;
            int lowByte = data[1] & 0xFF;
            int milliVolts = (highByte << 8) | lowByte;
            float finalVoltage = milliVolts / 1000.0f;

            if (listener != null) {
                listener.onVoltageReady(macAddress, finalVoltage);
            }
        }
    }
}