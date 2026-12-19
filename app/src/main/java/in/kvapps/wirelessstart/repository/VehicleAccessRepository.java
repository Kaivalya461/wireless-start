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

    public interface EntityCallback {
        void onResult(@Nullable VehicleAccessEntity entity);
    }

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

    public void upsertAll(@NonNull List<VehicleAccessEntity> items, @Nullable Runnable onComplete) {
        executorService.execute(() -> {
            try {
                vehicleAccessDao.upsertAll(items);
                android.util.Log.i(TAG, "upsertAll succeeded for items=" + items);
            } catch (Exception e) {
                android.util.Log.e(TAG, "upsertAll FAILED for items=" + items, e);
            } finally {
                if (onComplete != null) {
                    mainHandler.post(onComplete);
                }
            }
        });
    }

    public void clearForUser(@NonNull String userEmail) {
        executorService.execute(() ->
                vehicleAccessDao.clearForUser(normalizeEmail(userEmail)));
    }

    public void deleteAccessForVehicle(@NonNull String userEmail, @NonNull String vehicleId) {
        executorService.execute(() ->
                vehicleAccessDao.deleteAccessForVehicle(normalizeEmail(userEmail), vehicleId.trim()));
    }

    public void findByVehicleIdAndUserEmail(@NonNull String vehicleId,
                                            @NonNull String userEmail,
                                            @NonNull EntityCallback callback) {
        String cleanVehicleId = vehicleId.trim();
        String normalizedEmail = normalizeEmail(userEmail);
        executorService.execute(() -> {
            VehicleAccessEntity result = null;
            try {
                result = vehicleAccessDao.findByVehicleIdAndUserEmail(cleanVehicleId, normalizedEmail);
            } catch (Exception e) {
                android.util.Log.e(TAG, "findByVehicleIdAndUserEmail FAILED for email="
                        + normalizedEmail + ", vehicleId=" + cleanVehicleId, e);
            }
            VehicleAccessEntity finalResult = result;
            mainHandler.post(() -> callback.onResult(finalResult));
        });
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
                                     @NonNull AuthRole role,
                                     @Nullable Runnable onComplete) {
        String cleanVehicleId = vehicleId.trim();
        String roleName = role.name();
        executorService.execute(() -> {
            vehicleAccessDao.updateRoleBySlotId(cleanVehicleId, slotId, roleName, System.currentTimeMillis());
            if (onComplete != null) {
                mainHandler.post(onComplete);
            }
        });
    }
}