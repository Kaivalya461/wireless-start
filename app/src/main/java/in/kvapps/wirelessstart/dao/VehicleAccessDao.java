package in.kvapps.wirelessstart.dao;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;

import in.kvapps.wirelessstart.model.VehicleAccessEntity;
import in.kvapps.wirelessstart.model.VehicleAccessWithUser;

@Dao
public interface VehicleAccessDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsertAll(List<VehicleAccessEntity> items);

    @Query("SELECT * FROM vehicle_access WHERE userEmail = :userEmail ORDER BY slotId ASC")
    LiveData<List<VehicleAccessEntity>> observeAccessEntitiesForUser(String userEmail);

    @Query("DELETE FROM vehicle_access WHERE userEmail = :userEmail")
    void clearForUser(String userEmail);

    @Query("DELETE FROM vehicle_access WHERE userEmail = :userEmail AND vehicleId = :vehicleId")
    void deleteAccessForVehicle(String userEmail, String vehicleId);

    @Query("""
        SELECT va.vehicleId,
               va.userEmail,
               aa.displayName,
               va.subtitle,
               va.slotId,
               va.status,
               va.updatedAt
        FROM vehicle_access va
        LEFT JOIN account_access aa ON va.userEmail = aa.email
        WHERE va.vehicleId = :vehicleId
        ORDER BY CASE va.status
                     WHEN 'OWNER' THEN 0
                     WHEN 'TRUSTED' THEN 1
                     ELSE 2
                 END,
                 va.slotId ASC
    """)
    LiveData<List<VehicleAccessWithUser>> observeAccessListForVehicle(String vehicleId);

    @Query("""
        UPDATE vehicle_access
        SET status = 'REVOKED',
            hmacSecret = NULL,
            updatedAt = :updatedAt
        WHERE vehicleId = :vehicleId AND slotId = :slotId
    """)
    void markSlotRevoked(String vehicleId, int slotId, long updatedAt);

    @Query("UPDATE vehicle_access SET status = :status, updatedAt = :updatedAt WHERE vehicleId = :vehicleId AND slotId = :slotId")
    int updateStatusBySlotId(String vehicleId, int slotId, String status, long updatedAt);
}