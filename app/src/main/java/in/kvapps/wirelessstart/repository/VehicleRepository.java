package in.kvapps.wirelessstart.repository;

import android.content.Context;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.Transformations;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import in.kvapps.wirelessstart.BuildConfig;
import in.kvapps.wirelessstart.db.AppDatabase;
import in.kvapps.wirelessstart.enums.VehicleControlType;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleSettings;
import in.kvapps.wirelessstart.model.VehicleWithSettings;
import in.kvapps.wirelessstart.util.VehicleUtils;

public class VehicleRepository {
    private final AppDatabase db;

    public VehicleRepository(Context context) {
        db = AppDatabase.getInstance(context);
    }

    public List<Vehicle> getAllVehicles() {
        return db.vehicleDao().getAllVehicles();
    }

    /**
     * Fetches all vehicles and enriches them with their live BLE connection states.
     */
    public List<Vehicle> getAllVehiclesWithLiveState(String tag) {
        List<Vehicle> vehicles = db.vehicleDao().getAllVehicles();
        return VehicleUtils.enrichVehiclesWithLiveState(tag, vehicles);
    }

    /**
     * Fetches vehicles with settings as LiveData, and enriches them with live BLE connection states.
     */
    public LiveData<List<VehicleWithSettings>> getAllVehiclesWithSettingsAndLiveState(String tag) {
        LiveData<List<VehicleWithSettings>> rawLiveData = db.vehicleDao().getAllVehiclesWithSettingsLiveData();

        return Transformations.map(rawLiveData, vehicleWithSettingsList -> {
            // Enriches the transient fields (isConnected, statusText) on the fly
            return VehicleUtils.enrichVehiclesWithSettingsLiveState(tag, vehicleWithSettingsList);
        });
    }

    /**
     * Fetches a specific vehicle by its ID.
     */
    public Vehicle getVehicleById(String vehicleId) {
        return db.vehicleDao().getVehicleById(vehicleId);
    }

    // ==========================================
    // NEW METHODS FOR DEFAULT VEHICLE MANAGEMENT
    // ==========================================

    /**
     * Fetches the designated default vehicle. If none is explicitly marked,
     * it falls back to the first available vehicle in the database and makes it default.
     */
    public Vehicle getDefaultVehicle() {
        Vehicle defaultVehicle = db.vehicleDao().getDefaultVehicle();
        if (defaultVehicle == null) {
            List<Vehicle> allVehicles = db.vehicleDao().getAllVehicles();
            if (!allVehicles.isEmpty()) {
                defaultVehicle = allVehicles.get(0);
                setDefaultVehicle(defaultVehicle.getId());
            }
        }
        return defaultVehicle;
    }

    /**
     * Sets a specific vehicle as the default and clears the flag from all others.
     */
    public void setDefaultVehicle(String vehicleId) {
        db.vehicleDao().switchDefaultVehicle(vehicleId);
    }

    public Vehicle getVehicleByMac(String macAddress) {
        if (macAddress == null) return null;
        return db.vehicleDao().getVehicleByMac(macAddress);
    }

    public List<String> getAllTargetMacAddresses() {
        List<String> macs = db.vehicleDao().getAllMacAddresses();
        // Fallback to build config if the database is completely empty
        if (macs.isEmpty() && BuildConfig.ESP32_MAC != null) {
            macs.add(BuildConfig.ESP32_MAC);
        }
        return macs;
    }

    // ==========================================

    /**
     * Fetches settings for a specific vehicle.
     */
    public VehicleSettings getSettingsForVehicle(String vehicleId) {
        return db.vehicleSettingsDao().getSettingsForVehicle(vehicleId);
    }

    // Handles adding vehicle + default settings together cleanly
    public String addVehicleWithSettings(String name, String mac, int defaultStartMs, int defaultStopMs) {
        String vehicleId = String.valueOf(System.currentTimeMillis());

        Vehicle vehicle = new Vehicle(vehicleId, name, mac);

        // If this is the very first vehicle being added, make it default automatically
        boolean isFirstVehicle = db.vehicleDao().getVehicleCount() == 0;
        vehicle.setDefault(isFirstVehicle);

        db.vehicleDao().insertVehicle(vehicle);

        VehicleSettings settings = new VehicleSettings(vehicleId, defaultStartMs, defaultStopMs);
        db.vehicleSettingsDao().insertSettings(settings);

        return vehicleId;
    }

    // Handles updating vehicle settings
    public void saveVehicleSettings(String vehicleId, int startMs, int stopMs, int connectRssiThreshold, int disconnectRssiThreshold) {
        VehicleSettings settings = db.vehicleSettingsDao().getSettingsForVehicle(vehicleId);
        if (settings == null) {
            settings = new VehicleSettings(vehicleId, startMs, stopMs);
            db.vehicleSettingsDao().insertSettings(settings);
        } else {
            settings.setStartPulseDuration(startMs);
            settings.setStopPulseDuration(stopMs);
            settings.setConnectRssiThreshold(connectRssiThreshold);
            settings.setDisconnectRssiThreshold(disconnectRssiThreshold);
            db.vehicleSettingsDao().updateSettings(settings);
        }
    }

    public void saveVehicleConfigSettings(String vehicleId, boolean startEn, boolean stopEn, boolean powerEn, boolean supportsAck) {
        VehicleSettings settings = db.vehicleSettingsDao().getSettingsForVehicle(vehicleId);
        if (settings != null) {
            settings.setStartEngineEnabled(startEn);
            settings.setStopEngineEnabled(stopEn);
            settings.setPowerSwitchEnabled(powerEn);
            if (powerEn) {
                settings.setControlType(VehicleControlType.LOCK_UNLOCK.name());
            }
            settings.setSupportsAck(supportsAck);
            db.vehicleSettingsDao().updateSettings(settings);
        }
    }

    public void deleteVehicle(Vehicle vehicle) {
        // Room cascade delete handles the settings automatically
        db.vehicleDao().deleteVehicle(vehicle.getId());

        // If the deleted vehicle was the default, pick a new default if any remain
        if (vehicle.isDefault()) {
            List<Vehicle> remainingVehicles = db.vehicleDao().getAllVehicles();
            if (!remainingVehicles.isEmpty()) {
                setDefaultVehicle(remainingVehicles.get(0).getId());
            }
        }
    }

    public boolean doesVehicleSupportAck(String macAddress) {
        if (macAddress == null) return false;
        return db.vehicleSettingsDao().doesVehicleSupportAck(macAddress);
    }

    /**
     * Fetches all vehicle MAC addresses mapped to their respective connect RSSI thresholds.
     * Fallbacks to BuildConfig.ESP32_MAC if no vehicles exist.
     */
    public Map<String, Integer> getConnectThresholdMap() {
        Map<String, Integer> thresholdMap = new HashMap<>();

        // Single database query fetching vehicles and settings together
        List<VehicleWithSettings> vehiclesWithSettings = db.vehicleDao().getAllVehiclesWithSettings();

        if (vehiclesWithSettings != null) {
            for (VehicleWithSettings vws : vehiclesWithSettings) {
                if (vws.getVehicle() != null && vws.getVehicle().getMacAddress() != null) {
                    String mac = vws.getVehicle().getMacAddress();
                    int threshold = (vws.getVehicleSettings() != null) ? vws.getVehicleSettings().getConnectRssiThreshold() : -999;
                    thresholdMap.put(mac, threshold);
                }
            }
        }

        return thresholdMap;
    }

    public int getDisconnectThreshold(String macAddress) {
        if (macAddress == null) return -999; // Default fallback
        Vehicle vehicle = db.vehicleDao().getVehicleByMac(macAddress);
        if (vehicle != null) {
            VehicleSettings settings = db.vehicleSettingsDao().getSettingsForVehicle(vehicle.getId());
            if (settings != null) {
                return settings.getDisconnectRssiThreshold();
            }
        }
        return -999; // Default fallback if settings aren't found
    }

    public int getConnectThreshold(String macAddress) {
        if (macAddress == null) return -55; // Default fallback
        Vehicle vehicle = db.vehicleDao().getVehicleByMac(macAddress);
        if (vehicle != null) {
            VehicleSettings settings = db.vehicleSettingsDao().getSettingsForVehicle(vehicle.getId());
            if (settings != null) {
                return settings.getConnectRssiThreshold();
            }
        }
        return -55; // Default fallback if settings aren't found
    }
}