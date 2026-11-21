package in.kvapps.wirelessstart.dao;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;

import in.kvapps.wirelessstart.model.VehicleAccessEntity;

@Dao
public interface VehicleAccessDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsertAll(List<VehicleAccessEntity> items);

    @Query("SELECT * FROM vehicle_access WHERE ownerEmail = :ownerEmail ORDER BY slotId ASC")
    List<VehicleAccessEntity> getVehiclesForOwner(String ownerEmail);

    @Query("SELECT * FROM vehicle_access WHERE vehicleId = :vehicleId AND ownerEmail = :ownerEmail LIMIT 1")
    VehicleAccessEntity getAccessForVehicle(String vehicleId, String ownerEmail);

    @Query("DELETE FROM vehicle_access WHERE ownerEmail = :ownerEmail")
    void clearForOwner(String ownerEmail);

    @Query("DELETE FROM vehicle_access WHERE ownerEmail = :ownerEmail AND vehicleId = :vehicleId")
    void deleteAccessForVehicle(String ownerEmail, String vehicleId);
}