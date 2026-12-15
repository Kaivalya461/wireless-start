package in.kvapps.wirelessstart.db;

import android.content.Context;

import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;

import in.kvapps.wirelessstart.dao.AccountAccessDao;
import in.kvapps.wirelessstart.dao.CommandLogDao;
import in.kvapps.wirelessstart.dao.TrustedInviteDao;
import in.kvapps.wirelessstart.dao.VehicleAccessDao;
import in.kvapps.wirelessstart.dao.VehicleDao;
import in.kvapps.wirelessstart.dao.VehicleSettingsDao;
import in.kvapps.wirelessstart.model.AccountAccessEntity;
import in.kvapps.wirelessstart.model.CommandLogEntity;
import in.kvapps.wirelessstart.model.TrustedInviteEntity;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleAccessEntity;
import in.kvapps.wirelessstart.model.VehicleSettings;

@Database(
        entities = {
                Vehicle.class,
                VehicleSettings.class,
                CommandLogEntity.class,
                AccountAccessEntity.class,
                VehicleAccessEntity.class,
                TrustedInviteEntity.class
        },
        version = 18,
        exportSchema = false
)
public abstract class AppDatabase extends RoomDatabase {
    public abstract VehicleDao vehicleDao();
    public abstract VehicleSettingsDao vehicleSettingsDao();
    public abstract CommandLogDao commandLogDao();
    public abstract AccountAccessDao accountAccessDao();
    public abstract VehicleAccessDao vehicleAccessDao();
    public abstract TrustedInviteDao trustedInviteDao();

    private static volatile AppDatabase INSTANCE;

    public static AppDatabase getInstance(Context context) {
        if (INSTANCE == null) {
            synchronized (AppDatabase.class) {
                if (INSTANCE == null) {
                    INSTANCE = Room.databaseBuilder(
                                    context.getApplicationContext(),
                                    AppDatabase.class,
                                    "wireless_start_db"
                            )
                            .addMigrations(
                                    DatabaseMigrations.MIGRATION_1_2,
                                    DatabaseMigrations.MIGRATION_2_3,
                                    DatabaseMigrations.MIGRATION_3_4,
                                    DatabaseMigrations.MIGRATION_4_5,
                                    DatabaseMigrations.MIGRATION_5_6,
                                    DatabaseMigrations.MIGRATION_6_7,
                                    DatabaseMigrations.MIGRATION_7_8,
                                    DatabaseMigrations.MIGRATION_8_9,
                                    DatabaseMigrations.MIGRATION_9_10,
                                    DatabaseMigrations.MIGRATION_10_11,
                                    DatabaseMigrations.MIGRATION_11_12,
                                    DatabaseMigrations.MIGRATION_12_13,
                                    DatabaseMigrations.MIGRATION_13_14,
                                    DatabaseMigrations.MIGRATION_14_15,
                                    DatabaseMigrations.MIGRATION_15_16,
                                    DatabaseMigrations.MIGRATION_16_17,
                                    DatabaseMigrations.MIGRATION_17_18
                            )
                            .build();
                }
            }
        }
        return INSTANCE;
    }
}