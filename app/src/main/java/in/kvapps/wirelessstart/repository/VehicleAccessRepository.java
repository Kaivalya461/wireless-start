package in.kvapps.wirelessstart.repository;

import android.content.Context;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import in.kvapps.wirelessstart.dao.VehicleAccessDao;
import in.kvapps.wirelessstart.dao.VehicleDao;
import in.kvapps.wirelessstart.db.AppDatabase;
import in.kvapps.wirelessstart.enums.AccessStatus;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleAccessEntity;
import in.kvapps.wirelessstart.model.VehicleAccessItem;

public class VehicleAccessRepository {
    private static final String TAG = "VehicleAccessRepository";

    private static volatile VehicleAccessRepository instance;

    private final VehicleAccessDao vehicleAccessDao;
    private final VehicleDao vehicleDao;
    private final ExecutorService executorService;

    public VehicleAccessRepository(@NonNull Context context) {
        Context appContext = context.getApplicationContext();
        AppDatabase db = AppDatabase.getInstance(appContext);
        this.vehicleAccessDao = db.vehicleAccessDao();
        this.vehicleDao = db.vehicleDao();
        this.executorService = Executors.newSingleThreadExecutor();
    }

    public static VehicleAccessRepository getInstance(@NonNull Context context) {
        if (instance == null) {
            synchronized (VehicleAccessRepository.class) {
                if (instance == null) {
                    instance = new VehicleAccessRepository(context);
                }
            }
        }
        return instance;
    }

    // --- UI Mapping Helpers for AccountAccessActivity ---

    public List<VehicleAccessItem> getAccessItems(@NonNull String ownerEmail) {
        String normalizedEmail = normalizeEmail(ownerEmail);
        List<VehicleAccessEntity> entities = vehicleAccessDao.getVehiclesForOwner(normalizedEmail);
        List<VehicleAccessItem> items = new ArrayList<>();

        if (entities == null) {
            return items;
        }

        for (VehicleAccessEntity entity : entities) {
            Vehicle vehicle = vehicleDao.getVehicleById(entity.getVehicleId());
            String title = (vehicle != null && vehicle.getName() != null && !vehicle.getName().isEmpty())
                    ? vehicle.getName()
                    : entity.getVehicleId();
            String subtitle = entity.getSubtitle() != null ? entity.getSubtitle() : "";
            AccessStatus status = parseStatus(entity.getStatus());

            items.add(new VehicleAccessItem(
                    entity.getVehicleId(),
                    title,
                    subtitle,
                    status
            ));
        }
        return items;
    }

    public void saveAccessItems(@NonNull String ownerEmail, @NonNull List<VehicleAccessItem> items) {
        String normalizedEmail = normalizeEmail(ownerEmail);
        long now = System.currentTimeMillis();
        List<VehicleAccessEntity> entities = new ArrayList<>();

        for (int i = 0; i < items.size(); i++) {
            VehicleAccessItem item = items.get(i);
            String vehicleId = item.vehicleId();
            if (vehicleId == null || vehicleId.trim().isEmpty()) {
                continue;
            }

            String cleanId = vehicleId.trim();
            VehicleAccessEntity existing = findExisting(cleanId, normalizedEmail);
            int slotId = existing != null ? existing.getSlotId() : i + 1;
            String hmacSecret = existing != null ? existing.getHmacSecret() : null;

            entities.add(new VehicleAccessEntity(
                    cleanId,
                    normalizedEmail,
                    item.subtitle(),
                    slotId,
                    item.status() != null ? item.status().name() : AccessStatus.OWNER.name(),
                    hmacSecret,
                    now
            ));
        }

        vehicleAccessDao.upsertAll(entities);
    }

    // --- Direct DAO Helpers ---

    public List<VehicleAccessEntity> getVehiclesForOwner(@NonNull String ownerEmail) {
        return vehicleAccessDao.getVehiclesForOwner(normalizeEmail(ownerEmail));
    }

    public void upsertAll(@NonNull List<VehicleAccessEntity> items) {
        executorService.execute(() -> vehicleAccessDao.upsertAll(items));
    }

    public void clearForOwner(@NonNull String ownerEmail) {
        executorService.execute(() ->
                vehicleAccessDao.clearForOwner(normalizeEmail(ownerEmail)));
    }

    public void deleteAccessForVehicle(@NonNull String ownerEmail, @NonNull String vehicleId) {
        executorService.execute(() ->
                vehicleAccessDao.deleteAccessForVehicle(normalizeEmail(ownerEmail), vehicleId));
    }

    private VehicleAccessEntity findExisting(@NonNull String vehicleId, @NonNull String normalizedEmail) {
        return vehicleAccessDao.getAccessForVehicle(vehicleId, normalizedEmail);
    }

    private String normalizeEmail(@NonNull String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private AccessStatus parseStatus(String rawStatus) {
        if (rawStatus == null || rawStatus.trim().isEmpty()) {
            return AccessStatus.OWNER;
        }
        try {
            return AccessStatus.valueOf(rawStatus.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return AccessStatus.REVOKED;
        }
    }
}