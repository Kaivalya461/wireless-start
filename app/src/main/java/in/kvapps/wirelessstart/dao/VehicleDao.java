package in.kvapps.wirelessstart.dao;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import androidx.room.Transaction;
import androidx.room.Update;

import java.util.List;

import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleWithSettings;

@Dao
public interface VehicleDao {
    @Query("SELECT * FROM vehicles")
    List<Vehicle> getAllVehicles();

    @Query("SELECT * FROM vehicles WHERE id = :id")
    Vehicle getVehicleById(String id);

    @Query("SELECT * FROM vehicles WHERE macAddress = :macAddress")
    Vehicle getVehicleByMac(String macAddress);

    @Query("SELECT * FROM vehicles WHERE is_default = 1 LIMIT 1")
    Vehicle getDefaultVehicle();

    @Query("UPDATE vehicles SET is_default = 0")
    void clearAllDefaults();

    @Query("UPDATE vehicles SET is_default = 1 WHERE id = :vehicleId")
    void setVehicleAsDefault(String vehicleId);

    @Query("SELECT * FROM vehicles")
    List<Vehicle> getAllVehiclesRaw();

    @Update
    void updateVehicles(List<Vehicle> vehicles);

    @Transaction
    default void switchDefaultVehicle(String vehicleId) {
        List<Vehicle> vehicles = getAllVehiclesRaw();
        for (Vehicle v : vehicles) {
            v.setDefault(v.getId().equals(vehicleId));
        }
        // Modified VehicleDao default method to update the objects explicitly using Room's @Update
        // in attempts to fix the Default Vehicle Glow sometimes showing for multiple vehicle cards.
        updateVehicles(vehicles);
    }

    @Query("SELECT macAddress FROM vehicles WHERE macAddress IS NOT NULL AND macAddress != ''")
    List<String> getAllMacAddresses();

    @Query("SELECT macAddress FROM vehicles WHERE is_active = 1 AND initial_config_complete = 1 AND macAddress IS NOT NULL AND macAddress != ''")
    List<String> getAllActiveMacAddresses();

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertVehicle(Vehicle vehicle);

    @Update
    void updateVehicle(Vehicle vehicle);

    @Query("DELETE FROM vehicles WHERE id = :id")
    void deleteVehicle(String id);

    @Query("SELECT COUNT(*) FROM vehicles")
    int getVehicleCount();

    // Used in MainActivity
    @Transaction
    @Query("SELECT * FROM vehicles WHERE is_active = 1 AND initial_config_complete = 1")
    LiveData<List<VehicleWithSettings>> getAllActiveVehiclesWithSettingsLiveData();

    @Transaction
    @Query("SELECT * FROM vehicles WHERE is_active = 1 AND initial_config_complete = 1")
    List<VehicleWithSettings> getAllActiveVehiclesWithSettings();

    @Query("UPDATE vehicles SET initial_config_complete = :complete WHERE id = :vehicleId")
    void setInitialConfigComplete(String vehicleId, boolean complete);

    // Used in Account Access Activity
    @Query("SELECT * FROM vehicles ORDER BY name ASC")
    LiveData<List<Vehicle>> observeAllVehicles();

    @Query("DELETE FROM vehicles")
    void deleteAllVehicles();

    @Query("UPDATE vehicles SET is_active = :active WHERE id = :vehicleId")
    void setVehicleActive(@NonNull String vehicleId, boolean active);

    @Transaction
    @Query("SELECT * FROM vehicles WHERE macAddress = :macAddress LIMIT 1")
    @Nullable
    VehicleWithSettings getVehicleWithSettingsByMac(@NonNull String macAddress);
}