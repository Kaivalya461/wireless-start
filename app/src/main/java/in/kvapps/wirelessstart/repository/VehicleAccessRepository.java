package in.kvapps.wirelessstart.repository;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.inject.Inject;
import javax.inject.Singleton;

import dagger.hilt.android.qualifiers.ApplicationContext;
import in.kvapps.wirelessstart.dao.VehicleAccessDao;
import in.kvapps.wirelessstart.db.AppDatabase;
import in.kvapps.wirelessstart.enums.AuthRole;
import in.kvapps.wirelessstart.model.VehicleAccessEntity;
import in.kvapps.wirelessstart.model.VehicleAccessWithUser;

@Singleton
public class VehicleAccessRepository {
    private static final String TAG = "VehicleAccessRepository";

    private final VehicleAccessDao vehicleAccessDao;
    private final ExecutorService executorService;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Inject
    public VehicleAccessRepository(@ApplicationContext @NonNull Context context) {
        Context appContext = context.getApplicationContext();
        AppDatabase db = AppDatabase.getInstance(appContext);
        this.vehicleAccessDao = db.vehicleAccessDao();
        this.executorService = Executors.newSingleThreadExecutor();
    }

    // --- UI Mapping Helpers for AccountAccessActivity ---

    @NonNull
    public LiveData<List<VehicleAccessEntity>> observeAccessEntitiesForUser(@NonNull String ownerEmail) {
        String normalizedEmail = normalizeEmail(ownerEmail);
        return vehicleAccessDao.observeAccessEntitiesForUser(normalizedEmail);
    }

    // --- Direct DAO Helpers ---

    public void upsertAll(@NonNull List<VehicleAccessEntity> items) {
        executorService.execute(() -> vehicleAccessDao.upsertAll(items));
    }

    public void clearForUser(@NonNull String userEmail) {
        executorService.execute(() ->
                vehicleAccessDao.clearForUser(normalizeEmail(userEmail)));
    }

    public void deleteAccessForVehicle(@NonNull String userEmail, @NonNull String vehicleId) {
        executorService.execute(() ->
                vehicleAccessDao.deleteAccessForVehicle(normalizeEmail(userEmail), vehicleId.trim()));
    }

    private String normalizeEmail(@NonNull String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private AuthRole parseStatus(String rawStatus) {
        if (rawStatus == null || rawStatus.trim().isEmpty()) {
            return AuthRole.UNKNOWN;
        }
        try {
            return AuthRole.valueOf(rawStatus.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return AuthRole.UNKNOWN;
        }
    }

    public LiveData<List<VehicleAccessWithUser>> observeAccessListForVehicle(@NonNull String vehicleId) {
        return vehicleAccessDao.observeAccessListForVehicle(vehicleId.trim());
    }

    public void markSlotRevoked(@NonNull String vehicleId, int slotId, @Nullable Runnable onComplete) {
        markSlotRevoked(vehicleId, slotId, System.currentTimeMillis(), onComplete);
    }

    public void markSlotRevoked(
            @NonNull String vehicleId,
            int slotId,
            long updatedAt,
            @Nullable Runnable onComplete
    ) {
        String cleanVehicleId = vehicleId.trim();
        executorService.execute(() -> {
            vehicleAccessDao.markSlotRevoked(cleanVehicleId, slotId, updatedAt);
            if (onComplete != null) {
                mainHandler.post(onComplete);
            }
        });
    }

    public void updateStatusBySlotId(@NonNull String vehicleId,
                                     int slotId,
                                     @NonNull AuthRole status,
                                     @Nullable Runnable onComplete) {
        String cleanVehicleId = vehicleId.trim();
        String statusName = status.name();
        executorService.execute(() -> {
            vehicleAccessDao.updateStatusBySlotId(cleanVehicleId, slotId, statusName, System.currentTimeMillis());
            if (onComplete != null) {
                mainHandler.post(onComplete);
            }
        });
    }
}