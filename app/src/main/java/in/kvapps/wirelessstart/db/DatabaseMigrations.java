package in.kvapps.wirelessstart.db;

import androidx.annotation.NonNull;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;

import in.kvapps.wirelessstart.enums.SignalState;

public class DatabaseMigrations {

    // Migration from version 1 to version 2 (adds the vehicle_settings table)
    public static final Migration MIGRATION_1_2 = new Migration(1, 2) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase database) {
            database.execSQL("CREATE TABLE IF NOT EXISTS `vehicle_settings` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`vehicleId` TEXT NOT NULL, " + // Changed INTEGER to TEXT
                    "`startPulseDuration` INTEGER NOT NULL, " +
                    "`stopPulseDuration` INTEGER NOT NULL, " +
                    "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) ON DELETE CASCADE)");

            database.execSQL("CREATE INDEX IF NOT EXISTS `index_vehicle_settings_vehicleId` ON `vehicle_settings` (`vehicleId`)");
        }
    };

    // New migration from version 2 to version 3 (Adding the two startEnabled and stopEnabled flags)
    public static final Migration MIGRATION_2_3 = new Migration(2, 3) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase database) {
            database.execSQL(
                    "ALTER TABLE vehicle_settings ADD COLUMN isStartEngineEnabled INTEGER NOT NULL DEFAULT 1"
            );
            database.execSQL(
                    "ALTER TABLE vehicle_settings ADD COLUMN isStopEngineEnabled INTEGER NOT NULL DEFAULT 0"
            );
        }
    };

    public static final Migration MIGRATION_3_4 = new Migration(3, 4) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase database) {
            // Add the new column to the existing 'vehicles' table
            database.execSQL("ALTER TABLE vehicles ADD COLUMN is_default INTEGER NOT NULL DEFAULT 0");
        }
    };

    public static final Migration MIGRATION_4_5 = new Migration(4, 5) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase database) {
            // Add the new isPowerSwitchEnabled column with a default value of 0 (false)
            database.execSQL("ALTER TABLE vehicle_settings ADD COLUMN isPowerSwitchEnabled INTEGER NOT NULL DEFAULT 0");
        }
    };

    public static final Migration MIGRATION_5_6 = new Migration(5, 6) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase database) {
            database.execSQL("ALTER TABLE vehicle_settings ADD COLUMN controlType TEXT NOT NULL DEFAULT 'START_STOP'");
        }
    };

    static final Migration MIGRATION_6_7 = new Migration(6, 7) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase database) {
            database.execSQL("ALTER TABLE vehicle_settings ADD COLUMN supportsAck INTEGER NOT NULL DEFAULT 0");
        }
    };

    public static final Migration MIGRATION_7_8 = new Migration(7, 8) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase database) {
            database.execSQL("ALTER TABLE vehicle_settings ADD COLUMN connect_rssi_threshold INTEGER NOT NULL DEFAULT -75");
            database.execSQL("ALTER TABLE vehicle_settings ADD COLUMN disconnect_rssi_threshold INTEGER NOT NULL DEFAULT -85");
        }
    };

    public static final Migration MIGRATION_8_9 = new Migration(8, 9) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase database) {
            database.execSQL("CREATE TABLE IF NOT EXISTS `command_logs` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`macAddress` TEXT, " +
                    "`command` TEXT, " +
                    "`result` TEXT, " +
                    "`timestamp` INTEGER NOT NULL, " +
                    "`timeTaken` INTEGER NOT NULL)");
        }
    };

    public static final Migration MIGRATION_9_10 = new Migration(9, 10) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `account_access` (" +
                            "`email` TEXT NOT NULL, " +
                            "`displayName` TEXT, " +
                            "`role` TEXT, " +
                            "`updatedAt` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`email`))"
            );

            db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `vehicle_access` (" +
                            "`vehicleId` TEXT NOT NULL, " +
                            "`ownerEmail` TEXT NOT NULL, " +
                            "`subtitle` TEXT, " +
                            "`slotId` INTEGER NOT NULL, " +
                            "`status` TEXT, " +
                            "`hmacSecret` TEXT, " +
                            "`updatedAt` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`vehicleId`), " +
                            "FOREIGN KEY(`ownerEmail`) REFERENCES `account_access`(`email`) ON DELETE CASCADE)"
            );

            db.execSQL("CREATE INDEX IF NOT EXISTS `index_vehicle_access_ownerEmail` ON `vehicle_access` (`ownerEmail`)");
        }
    };

    public static final Migration MIGRATION_10_11 = new Migration(10, 11) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE vehicles ADD COLUMN is_active INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE vehicles ADD COLUMN pending_initial_config INTEGER NOT NULL DEFAULT 0");
        }
    };

    public static final Migration MIGRATION_11_12 = new Migration(11, 12) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE `vehicles` ADD COLUMN `initial_config_complete` INTEGER NOT NULL DEFAULT 0");
        }
    };

    public static final Migration MIGRATION_12_13 = new Migration(12, 13) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `vehicle_access_new` (" +
                            "`vehicleId` TEXT NOT NULL, " +
                            "`userEmail` TEXT NOT NULL, " +
                            "`subtitle` TEXT, " +
                            "`slotId` INTEGER NOT NULL, " +
                            "`status` TEXT, " +
                            "`hmacSecret` TEXT, " +
                            "`updatedAt` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`vehicleId`, `userEmail`), " +
                            "FOREIGN KEY(`vehicleId`) REFERENCES `vehicles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, " +
                            "FOREIGN KEY(`userEmail`) REFERENCES `account_access`(`email`) ON UPDATE NO ACTION ON DELETE CASCADE)"
            );

            db.execSQL(
                    "INSERT OR IGNORE INTO `vehicle_access_new` " +
                            "(`vehicleId`, `userEmail`, `subtitle`, `slotId`, `status`, `hmacSecret`, `updatedAt`) " +
                            "SELECT va.`vehicleId`, va.`ownerEmail`, va.`subtitle`, va.`slotId`, va.`status`, va.`hmacSecret`, va.`updatedAt` " +
                            "FROM `vehicle_access` va " +
                            "INNER JOIN `vehicles` v ON va.`vehicleId` = v.`id` " +
                            "INNER JOIN `account_access` a ON va.`ownerEmail` = a.`email`"
            );

            db.execSQL("DROP TABLE `vehicle_access`");
            db.execSQL("ALTER TABLE `vehicle_access_new` RENAME TO `vehicle_access`");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_vehicle_access_vehicleId` ON `vehicle_access` (`vehicleId`)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_vehicle_access_userEmail` ON `vehicle_access` (`userEmail`)");
        }
    };

    public static final Migration MIGRATION_13_14 = new Migration(13, 14) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `trusted_invites` (" +
                            "`inviteId` TEXT NOT NULL, " +
                            "`vehicleId` TEXT NOT NULL, " +
                            "`macAddress` TEXT NOT NULL, " +
                            "`vehicleName` TEXT NOT NULL, " +
                            "`ownerUid` TEXT NOT NULL, " +
                            "`ownerEmail` TEXT NOT NULL, " +
                            "`friendEmail` TEXT NOT NULL, " +
                            "`slotId` INTEGER NOT NULL, " +
                            "`secretHex` TEXT NOT NULL, " +
                            "`status` TEXT NOT NULL, " +
                            "PRIMARY KEY(`inviteId`))"
            );
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_trusted_invites_vehicleId` ON `trusted_invites` (`vehicleId`)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_trusted_invites_status` ON `trusted_invites` (`status`)");
        }
    };

    public static final Migration MIGRATION_14_15 = new Migration(14, 15) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("DROP INDEX IF EXISTS `index_trusted_invites_status`");
            db.execSQL("DROP INDEX IF EXISTS `index_trusted_invites_vehicleId`");

            db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `trusted_invites_new` (" +
                            "`inviteId` TEXT NOT NULL, " +
                            "`vehicleId` TEXT NOT NULL, " +
                            "`macAddress` TEXT NOT NULL, " +
                            "`vehicleName` TEXT NOT NULL, " +
                            "`ownerUid` TEXT NOT NULL, " +
                            "`ownerEmail` TEXT NOT NULL, " +
                            "`friendEmail` TEXT NOT NULL, " +
                            "`slotId` INTEGER NOT NULL, " +
                            "`secretHex` TEXT NOT NULL, " +
                            "`status` TEXT NOT NULL, " +
                            "`role` TEXT NOT NULL, " +
                            "PRIMARY KEY(`inviteId`))"
            );

            db.execSQL(
                    "INSERT INTO `trusted_invites_new` (" +
                            "`inviteId`, `vehicleId`, `macAddress`, `vehicleName`, " +
                            "`ownerUid`, `ownerEmail`, `friendEmail`, `slotId`, " +
                            "`secretHex`, `status`, `role`) " +
                            "SELECT " +
                            "`inviteId`, `vehicleId`, `macAddress`, `vehicleName`, " +
                            "`ownerUid`, `ownerEmail`, `friendEmail`, `slotId`, " +
                            "`secretHex`, `status`, 'UNKNOWN' " +
                            "FROM `trusted_invites`"
            );

            db.execSQL("DROP TABLE `trusted_invites`");
            db.execSQL("ALTER TABLE `trusted_invites_new` RENAME TO `trusted_invites`");

            db.execSQL("CREATE INDEX IF NOT EXISTS `index_trusted_invites_vehicleId` ON `trusted_invites` (`vehicleId`)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_trusted_invites_role` ON `trusted_invites` (`role`)");
        }
    };

    public static final Migration MIGRATION_15_16 = new Migration(15, 16) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE vehicle_access ADD COLUMN ownerEmail TEXT");
        }
    };

    public static final Migration MIGRATION_16_17 = new Migration(16, 17) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE vehicle_access ADD COLUMN role TEXT");
        }
    };

    public static final Migration MIGRATION_17_18 = new Migration(17, 18) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE `trusted_invites` ADD COLUMN `init_cfg_macAddress` TEXT");
            db.execSQL("ALTER TABLE `trusted_invites` ADD COLUMN `init_cfg_vehicleName` TEXT");
            db.execSQL("ALTER TABLE `trusted_invites` ADD COLUMN `init_cfg_startEn` INTEGER");
            db.execSQL("ALTER TABLE `trusted_invites` ADD COLUMN `init_cfg_stopEn` INTEGER");
            db.execSQL("ALTER TABLE `trusted_invites` ADD COLUMN `init_cfg_battEn` INTEGER");
            db.execSQL("ALTER TABLE `trusted_invites` ADD COLUMN `init_cfg_powerSwitchEn` INTEGER");
            db.execSQL("ALTER TABLE `trusted_invites` ADD COLUMN `init_cfg_supportsAck` INTEGER");
        }
    };
}