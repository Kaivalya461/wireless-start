package in.kvapps.wirelessstart.dao;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import androidx.room.Upsert;

import java.util.List;

import in.kvapps.wirelessstart.model.VehicleAccessEntity;
import in.kvapps.wirelessstart.model.VehicleAccessWithUser;

@Dao
public interface VehicleAccessDao {

    @Upsert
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
               va.updatedAt,
               va.role
        FROM vehicle_access va
        LEFT JOIN account_access aa ON va.userEmail = aa.email
        WHERE va.vehicleId = :vehicleId
        ORDER BY CASE va.role
                     WHEN 'Owner' THEN 0
                     WHEN 'Trusted' THEN 1
                     WHEN 'Revoked' THEN 2
                     WHEN 'None' THEN 3
                     ELSE 2
                 END,
                 va.slotId ASC
    """)
    LiveData<List<VehicleAccessWithUser>> observeAccessListForVehicle(String vehicleId);

    @Query("""
        UPDATE vehicle_access
        SET role = 'Revoked',
            hmacSecret = NULL,
            updatedAt = :updatedAt
        WHERE vehicleId = :vehicleId AND slotId = :slotId
    """)
    void markSlotRevoked(String vehicleId, int slotId, long updatedAt);

    @Query("UPDATE vehicle_access SET role = :role, updatedAt = :updatedAt WHERE vehicleId = :vehicleId AND slotId = :slotId")
    int updateRoleBySlotId(String vehicleId, int slotId, String role, long updatedAt);

    @Query("SELECT * FROM vehicle_access WHERE vehicleId = :vehicleId AND userEmail = :userEmail  LIMIT 1")
    @Nullable
    VehicleAccessEntity findByVehicleIdAndUserEmail(@NonNull String vehicleId, @NonNull String userEmail);
}