package in.kvapps.wirelessstart.repository;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Transformations;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.inject.Inject;
import javax.inject.Singleton;

import dagger.hilt.android.qualifiers.ApplicationContext;
import in.kvapps.wirelessstart.BuildConfig;
import in.kvapps.wirelessstart.db.AppDatabase;
import in.kvapps.wirelessstart.dto.VehicleInitialConfigDto;
import in.kvapps.wirelessstart.dto.VehicleSettingsFirestoreDto;
import in.kvapps.wirelessstart.shared.enums.VehicleControlType;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleSettings;
import in.kvapps.wirelessstart.model.VehicleWithSettings;
import in.kvapps.wirelessstart.shared.constant.VehicleSettingConstants;
import in.kvapps.wirelessstart.util.VehicleUtils;

@Singleton
public class VehicleRepository {

    @FunctionalInterface
    public interface Callback<T> {
        void onResult(@Nullable T result);
    }

    private final AppDatabase db;
    private final ExecutorService dbExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Inject
    public VehicleRepository(@ApplicationContext Context context) {
        db = AppDatabase.getInstance(context);
    }

    // ==========================================
    // ASYNC HELPERS FOR UI / MAIN-THREAD CALLERS
    // ==========================================

    public void runOnDbThread(@NonNull Runnable task) {
        dbExecutor.execute(task);
    }

    private <T> void postResult(@Nullable Callback<T> callback, @Nullable T result) {
        if (callback == null) return;
        mainHandler.post(() -> callback.onResult(result));
    }

    public void getAllVehiclesAsync(@NonNull Callback<List<Vehicle>> callback) {
        dbExecutor.execute(() -> postResult(callback, getAllVehicles()));
    }

    public void getDefaultVehicleAsync(@NonNull Callback<Vehicle> callback) {
        dbExecutor.execute(() -> postResult(callback, getDefaultVehicle()));
    }

    public void setDefaultVehicleAsync(@Nullable String vehicleId, @Nullable Runnable onComplete) {
        dbExecutor.execute(() -> {
            if (vehicleId != null) {
                setDefaultVehicle(vehicleId);
            }
            if (onComplete != null) {
                mainHandler.post(onComplete);
            }
        });
    }

    public void getVehicleByMacAsync(@Nullable String macAddress, @NonNull Callback<Vehicle> callback) {
        dbExecutor.execute(() -> postResult(callback, getVehicleByMac(macAddress)));
    }

    public void getAllTargetMacAddressesAsync(@NonNull Callback<List<String>> callback) {
        dbExecutor.execute(() -> postResult(callback, getAllTargetMacAddresses()));
    }

    public void getAllActiveTargetMacAddressesAsync(@NonNull Callback<List<String>> callback) {
        dbExecutor.execute(() -> postResult(callback, getAllActiveTargetMacAddresses()));
    }

    // ==========================================
    // SYNCHRONOUS METHODS (Keep for usage using background thread)
    // ==========================================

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
    public LiveData<List<VehicleWithSettings>> getAllActiveVehiclesWithSettingsAndLiveState(String tag) {
        LiveData<List<VehicleWithSettings>> rawLiveData = db.vehicleDao().getAllActiveVehiclesWithSettingsLiveData();

        return Transformations.map(rawLiveData, vehicleWithSettingsList -> {
            // Enriches the transient fields (isConnected, statusText) on the fly
            return VehicleUtils.enrichVehiclesWithSettingsLiveState(tag, vehicleWithSettingsList);
        });
    }

    @NonNull
    public LiveData<List<Vehicle>> observeAllVehicles() {
        return db.vehicleDao().observeAllVehicles();
    }

    /**
     * Fetches a specific vehicle by its ID.
     */
    public Vehicle getVehicleById(String vehicleId) {
        return db.vehicleDao().getVehicleById(vehicleId);
    }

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
        return db.vehicleDao().getAllMacAddresses();
    }

    public List<String> getAllActiveTargetMacAddresses() {
        List<String> macs = db.vehicleDao().getAllActiveMacAddresses();
        // Fallback to build config if the database is completely empty
        if (macs.isEmpty() && BuildConfig.ESP32_MAC != null) {
            macs.add(BuildConfig.ESP32_MAC);
        }
        return macs;
    }

    /**
     * Fetches settings for a specific vehicle.
     */
    public VehicleSettings getSettingsForVehicle(String vehicleId) {
        return db.vehicleSettingsDao().getSettingsForVehicle(vehicleId);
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
     * Fetches all active vehicle MAC addresses mapped to their respective connect RSSI thresholds.
     * Fallbacks to BuildConfig.ESP32_MAC if no vehicles exist.
     */
    public Map<String, Integer> getConnectThresholdMap() {
        Map<String, Integer> thresholdMap = new HashMap<>();

        // Single database query fetching vehicles and settings together
        List<VehicleWithSettings> vehiclesWithSettings = db.vehicleDao().getAllActiveVehiclesWithSettings();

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

    private int getDisconnectThreshold(String macAddress) {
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

    private int getConnectThreshold(String macAddress) {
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

    public void getConnectThresholdAsync(@Nullable String macAddress, @NonNull Callback<Integer> callback) {
        dbExecutor.execute(() -> postResult(callback, getConnectThreshold(macAddress)));
    }

    public void getDisconnectThresholdAsync(@Nullable String macAddress, @NonNull Callback<Integer> callback) {
        dbExecutor.execute(() -> postResult(callback, getDisconnectThreshold(macAddress)));
    }
    public static class ThresholdPair {
        @Nullable public final Integer connectThreshold;
        @Nullable public final Integer disconnectThreshold;

        public ThresholdPair(@Nullable Integer connectThreshold, @Nullable Integer disconnectThreshold) {
            this.connectThreshold = connectThreshold;
            this.disconnectThreshold = disconnectThreshold;
        }
    }

    public void getAllVehicleThresholdsAsync(@NonNull Callback<Map<String, ThresholdPair>> callback) {
        dbExecutor.execute(() -> {
            Map<String, ThresholdPair> result = new HashMap<>();
            List<Vehicle> vehicles = getAllVehicles();
            if (vehicles != null) {
                for (Vehicle vehicle : vehicles) {
                    if (vehicle != null && vehicle.getMacAddress() != null) {
                        VehicleSettings settings = getSettingsForVehicle(vehicle.getId());
                        if (settings != null) {
                            result.put(
                                    vehicle.getMacAddress(),
                                    new ThresholdPair(
                                            settings.getConnectRssiThreshold(),
                                            settings.getDisconnectRssiThreshold()
                                    )
                            );
                        }
                    }
                }
            }
            postResult(callback, result);
        });
    }

    public void setInitialConfigComplete(@NonNull String vehicleId, boolean complete) {
        db.vehicleDao().setInitialConfigComplete(vehicleId, complete);
    }

    public void clearAllVehicles() {
        db.vehicleDao().deleteAllVehicles(); // adjust to match VehicleDao's method name
    }

    public void clearAllVehiclesAsync(@Nullable Runnable onComplete) {
        dbExecutor.execute(() -> {
            clearAllVehicles();
            if (onComplete != null) {
                mainHandler.post(onComplete);
            }
        });
    }

    public void setVehicleActive(@NonNull String vehicleId, boolean active) {
        db.vehicleDao().setVehicleActive(vehicleId, active);
    }

    public void setVehicleActiveAsync(@NonNull String vehicleId, boolean active, @Nullable Runnable onComplete) {
        dbExecutor.execute(() -> {
            setVehicleActive(vehicleId, active);
            if (onComplete != null) {
                mainHandler.post(onComplete);
            }
        });
    }

    public void addVehicleWithSettingsAsync(
            @NonNull String vehicleName,
            @NonNull String vehicleMac,
            @Nullable VehicleInitialConfigDto configDto,
            @Nullable Callback<String> callback
    ) {
        dbExecutor.execute(() -> {
            String id = addVehicleWithSettings(vehicleName, vehicleMac, configDto);
            postResult(callback, id);
        });
    }

    /* Used by Owner Claim workflow and Add Trusted User */
    private String addVehicleWithSettings(
            @NonNull String vehicleName,
            @NonNull String vehicleMac,
            @Nullable VehicleInitialConfigDto configDto
    ) {
        String resolvedName = (configDto != null && configDto.vehicleName() != null && !configDto.vehicleName().trim().isEmpty())
                ? configDto.vehicleName().trim()
                : vehicleName;

        String resolvedMac = (configDto != null && configDto.macAddress() != null && !configDto.macAddress().trim().isEmpty())
                ? configDto.macAddress().trim()
                : vehicleMac;

        String vehicleId = String.valueOf(System.currentTimeMillis());

        db.runInTransaction(() -> {
            Vehicle vehicle = new Vehicle(vehicleId, resolvedName, resolvedMac);
            vehicle.setActive(true);
            vehicle.setInitialConfigComplete(true);

            VehicleSettings settings = new VehicleSettings(vehicleId, VehicleSettingConstants.START_SLIDER_DEFAULT_VALUE, VehicleSettingConstants.STOP_SLIDER_DEFAULT_VALUE);
            if (configDto != null) {
                settings.setStartEngineEnabled(configDto.startEn());
                settings.setStopEngineEnabled(configDto.stopEn());
                settings.setPowerSwitchEnabled(configDto.powerSwitchEn());
                if (configDto.powerSwitchEn()) {
                    settings.setControlType(VehicleControlType.LOCK_UNLOCK.name());
                }
                settings.setSupportsAck(configDto.supportsAck());
                // If VehicleSettings has a battery monitor field/setter, set configDto.battEn() here too
            }

            // Insert 1: Vehicle
            db.vehicleDao().insertVehicle(vehicle);
            // Insert 2: VehicleSettings
            db.vehicleSettingsDao().insertSettings(settings);
        });

        return vehicleId;
    }

    public void addVehicleWithSettingsAsync(
            @NonNull String vehicleName,
            @NonNull String vehicleMac,
            @Nullable VehicleSettingsFirestoreDto settingsDto,
            @Nullable Callback<String> callback
    ) {
        dbExecutor.execute(() -> {
            String id = addVehicleWithRestoredSettings(vehicleName, vehicleMac, settingsDto);
            postResult(callback, id);
        });
    }

    @Nullable
    private String addVehicleWithRestoredSettings(
            @NonNull String vehicleName,
            @NonNull String vehicleMac,
            @Nullable VehicleSettingsFirestoreDto settingsDto
    ) {
        String resolvedName = VehicleUtils.resolveVehicleName(vehicleName);
        String resolvedMac = vehicleMac.trim();
        if (resolvedMac.isEmpty()) {
            return null;
        }

        String vehicleId = String.valueOf(System.currentTimeMillis());

        db.runInTransaction(() -> {
            Vehicle vehicle = new Vehicle(vehicleId, resolvedName, resolvedMac);
            boolean isFirstVehicle = db.vehicleDao().getVehicleCount() == 0;
            vehicle.setDefault(isFirstVehicle);
            vehicle.setActive(true);
            vehicle.setInitialConfigComplete(true);

            VehicleSettings settings = settingsDto != null
                    ? settingsDto.toEntity(vehicleId)
                    : new VehicleSettings(
                    vehicleId,
                    VehicleSettingConstants.START_SLIDER_DEFAULT_VALUE,
                    VehicleSettingConstants.STOP_SLIDER_DEFAULT_VALUE
            );
            settings.setVehicleId(vehicleId);

            db.vehicleDao().insertVehicle(vehicle);
            db.vehicleSettingsDao().insertSettings(settings);
        });

        return vehicleId;
    }

    public void getVehicleWithSettingsAsync(@Nullable String macAddress, @NonNull Callback<VehicleWithSettings> callback) {
        dbExecutor.execute(() -> postResult(callback, getVehicleWithSettingsByMac(macAddress)));
    }

    @Nullable
    public VehicleWithSettings getVehicleWithSettingsByMac(@Nullable String macAddress) {
        if (macAddress == null) return null;

        return db.vehicleDao().getVehicleWithSettingsByMac(macAddress);
    }
}