package in.kvapps.wirelessstart.domain;

import static in.kvapps.wirelessstart.enums.VehicleEventType.POWER_RELAY_STATE_EVENT;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import javax.inject.Inject;
import javax.inject.Singleton;

import dagger.hilt.android.qualifiers.ApplicationContext;
import in.kvapps.wirelessstart.ble.BleManager;
import in.kvapps.wirelessstart.ble.VehicleEventRepository;
import in.kvapps.wirelessstart.ble.security.OwnerClaimManager;
import in.kvapps.wirelessstart.ble.security.TrustedUserProvisionManager;
import in.kvapps.wirelessstart.data.PreferenceManager;
import in.kvapps.wirelessstart.dto.VehicleEventData;
import in.kvapps.wirelessstart.enums.BleResponseCommand;
import in.kvapps.wirelessstart.util.WearSyncUtils;

@Singleton
public class DeviceProtocolHandler implements BleManager.BleListener {
    private static final String TAG = "ProtocolHandler";
    private final Context context;
    private final BleManager bleManager;
    private final PreferenceManager preferenceManager;
    private final OwnerClaimManager ownerClaimManager;
    private final TrustedUserProvisionManager trustedUserProvisionManager;
    private final VehicleVoltageManager vehicleVoltageManager;

    @Nullable
    private ProtocolListener listener;

    public interface ProtocolListener {
        void onVoltageReady(String macAddress, float voltage);
        void onProtocolLog(String message);
        void onPowerStateReceived(String macAddress, boolean isPoweredOn);
        void onSlotReceived(String macAddress, int slotId, int role);
    }

    @Inject
    public DeviceProtocolHandler(@ApplicationContext Context context,
                                 BleManager bleManager,
                                 PreferenceManager preferenceManager,
                                 OwnerClaimManager ownerClaimManager,
                                 TrustedUserProvisionManager trustedUserProvisionManager,
                                 VehicleVoltageManager vehicleVoltageManager) {
        this.context = context.getApplicationContext();
        this.bleManager = bleManager;
        this.preferenceManager = preferenceManager;
        this.ownerClaimManager = ownerClaimManager;
        this.trustedUserProvisionManager = trustedUserProvisionManager;
        this.vehicleVoltageManager = vehicleVoltageManager;

        bleManager.addListener(this);
    }

    public void setListener(@NonNull ProtocolListener listener) {
        this.listener = listener;
    }

    @Override
    public void onDataReceived(@NonNull String macAddress, byte[] rawData) {
        parseIncomingData(macAddress, rawData);
    }

    // Process incoming raw BLE byte arrays mapped to the specific vehicle MAC address
    public void parseIncomingData(@NonNull String macAddress, byte[] data) {
        if (data == null || data.length == 0) return;

        String payloadString = new String(data, StandardCharsets.UTF_8).trim();
        BleResponseCommand responseCommand = BleResponseCommand.fromPayload(payloadString);

        switch (responseCommand) {
//            case CONF:
                // 1. Handle Vehicle Configuration Response (CONF:Name,StartEn,StopEn,BattEn,PowerSwitchEn,SupportsAck)
                // Vehicle Config moved to OwnerClaimManager and only happens during initial setup.
//                handleConfigResponse(macAddress, responseCommand.extractValue(payloadString));
//                return;

            case PWR_STATUS:
                handlePowerStatusResponse(macAddress, responseCommand.extractValue(payloadString));
                return;

            case SCHEDULE:
                handleScheduleResponse(macAddress, responseCommand.extractValue(payloadString));
                return;

            case SLOT:
                handleSlotResponse(macAddress, responseCommand.extractValue(payloadString));
                return;

            case NONE:
            default:
                break;
        }

        if (ownerClaimManager != null && ownerClaimManager.hasPendingClaim(macAddress)) {
            ownerClaimManager.handleNotification(macAddress, data);
        }

        if (trustedUserProvisionManager != null && trustedUserProvisionManager.hasPendingProvision(macAddress)) {
            trustedUserProvisionManager.handleNotification(macAddress, data);
        }

        // Handle Binary Telemetry Payload (Voltage: High Byte + Low Byte in mV)
        if (data.length >= 2) {
            int highByte = data[0] & 0xFF;
            int lowByte = data[1] & 0xFF;
            int milliVolts = (highByte << 8) | lowByte;
            float finalVoltage = milliVolts / 1000.0f;

            vehicleVoltageManager.handleVoltageReading(macAddress, finalVoltage);

            if (listener != null) {
                listener.onVoltageReady(macAddress, finalVoltage);
            }
        }
    }

    private void handlePowerStatusResponse(String macAddress, @Nullable String stateValue) {
        if (stateValue == null) {
            notifyProtocolLog("Failed to parse power role payload from " + macAddress);
            return;
        }
        try {
            boolean isPoweredOn = stateValue.equalsIgnoreCase("ON");
            var powerRelayStateData = new VehicleEventData(macAddress, true, -999, POWER_RELAY_STATE_EVENT, isPoweredOn);
            VehicleEventRepository.getInstance().emitEvent(macAddress, POWER_RELAY_STATE_EVENT, powerRelayStateData);
            if (listener != null) {
                listener.onPowerStateReceived(macAddress, isPoweredOn);
            }
        } catch (Exception e) {
            notifyProtocolLog("Failed to parse power role payload from " + macAddress);
        }
    }

    private void handleScheduleResponse(String macAddress, @Nullable String epochStr) {
        if (!preferenceManager.isEngineScheduleEnabled()) {
            return;
        }
        if (epochStr == null) {
            notifyProtocolLog("Failed to parse schedule epoch from nRF52 [" + macAddress + "].");
            return;
        }

        try {
            long serverEpoch = Long.parseLong(epochStr);
            if (listener == null) {
                Log.e(TAG, "ERROR -> DeviceProtocolHandler.listener is null");
                return;
            }

            preferenceManager.saveEngineScheduledRunTime(serverEpoch);
            WearSyncUtils.syncScheduleToWear(context, serverEpoch);

            if (serverEpoch == 0) {
                return;
            }

            String formattedDate = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                    .withZone(ZoneId.systemDefault())
                    .format(Instant.ofEpochMilli(serverEpoch * 1000));
            Log.d(TAG, "[" + macAddress + "] Engine-Run Schedule -> " + formattedDate);
        } catch (NumberFormatException e) {
            notifyProtocolLog("Failed to parse schedule epoch from nRF52 [" + macAddress + "].");
        }
    }

    private void handleSlotResponse(String macAddress, @Nullable String slotBody) {
        if (slotBody == null) {
            notifyProtocolLog("Failed to parse slot payload from " + macAddress);
            return;
        }
        try {
            String[] parts = slotBody.split(",");
            if (parts.length >= 2) {
                int slotId = Integer.parseInt(parts[0].trim());
                int role = Integer.parseInt(parts[1].trim());
                if (listener != null) {
                    listener.onSlotReceived(macAddress, slotId, role);
                }
            }
        } catch (NumberFormatException e) {
            notifyProtocolLog("Failed to parse slot payload from " + macAddress);
        }
    }

    private void notifyProtocolLog(@NonNull String message) {
        if (listener != null) {
            listener.onProtocolLog(message);
        }
    }
}