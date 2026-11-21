package in.kvapps.wirelessstart.util;

import android.content.Context;

import androidx.annotation.NonNull;

import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import in.kvapps.wirelessstart.dao.VehicleDao;
import in.kvapps.wirelessstart.db.AppDatabase;
import in.kvapps.wirelessstart.helper.WirelessStartFirestoreHelper;
import in.kvapps.wirelessstart.model.Vehicle;

public class VehicleCloudSync {

    public static final String COLLECTION_VEHICLES = "wirelessStartVehicles";

    private static volatile VehicleCloudSync instance;

    private final FirebaseFirestore firestore;
    private final VehicleDao vehicleDao;

    public interface SyncCallback {
        void onSynced(@NonNull List<Vehicle> restoredVehicles);
        void onError(@NonNull String message);
    }

    private VehicleCloudSync(@NonNull Context context) {
        Context appContext = context.getApplicationContext();
        this.firestore = FirebaseFirestore.getInstance();
        this.vehicleDao = AppDatabase.getInstance(appContext).vehicleDao();
    }

    public static VehicleCloudSync getInstance(@NonNull Context context) {
        if (instance == null) {
            synchronized (VehicleCloudSync.class) {
                if (instance == null) {
                    instance = new VehicleCloudSync(context);
                }
            }
        }
        return instance;
    }

    public static String normalizeMac(@NonNull String mac) {
        return mac.trim().toUpperCase(Locale.ROOT);
    }

    public void pushVehicle(@NonNull Vehicle vehicle, @NonNull String ownerEmail) {
        if (vehicle.getMacAddress() == null || vehicle.getMacAddress().trim().isEmpty()) {
            return;
        }

        String normalizedEmail = WirelessStartFirestoreHelper.normalizeEmail(ownerEmail);
        String mac = normalizeMac(vehicle.getMacAddress());

        Map<String, Object> doc = new HashMap<>();
        doc.put("macAddress", mac);
        doc.put("name", vehicle.getName());
        doc.put("ownerEmail", normalizedEmail);
        doc.put("updatedAt", System.currentTimeMillis());

        firestore.collection(COLLECTION_VEHICLES)
                .document(mac)
                .set(doc);
    }

    public void restoreVehiclesForOwner(@NonNull String ownerEmail, @NonNull SyncCallback callback) {
        String normalizedEmail = WirelessStartFirestoreHelper.normalizeEmail(ownerEmail);

        firestore.collection(COLLECTION_VEHICLES)
                .whereEqualTo("ownerEmail", normalizedEmail)
                .get()
                .addOnSuccessListener(querySnapshot -> {
                    Map<String, DocumentSnapshot> uniqueByMac = new HashMap<>();

                    for (DocumentSnapshot snap : querySnapshot.getDocuments()) {
                        String rawMac = snap.getString("macAddress");
                        String mac = (rawMac != null && !rawMac.trim().isEmpty())
                                ? normalizeMac(rawMac)
                                : normalizeMac(snap.getId());
                        if (mac.isEmpty()) {
                            continue;
                        }

                        Long updatedAt = snap.getLong("updatedAt");
                        long docUpdated = updatedAt != null ? updatedAt : 0L;

                        DocumentSnapshot prev = uniqueByMac.get(mac);
                        Long prevUpdatedObj = prev != null ? prev.getLong("updatedAt") : null;
                        long prevUpdated = prevUpdatedObj != null ? prevUpdatedObj : 0L;

                        if (prev == null || docUpdated >= prevUpdated) {
                            uniqueByMac.put(mac, snap);
                        }
                    }

                    List<Vehicle> restored = new ArrayList<>();
                    for (Map.Entry<String, DocumentSnapshot> entry : uniqueByMac.entrySet()) {
                        String mac = entry.getKey();
                        DocumentSnapshot snap = entry.getValue();

                        String name = snap.getString("name");

                        Vehicle vehicle = new Vehicle(
                                mac,
                                name != null && !name.trim().isEmpty() ? name.trim() : mac,
                                mac
                        );

                        vehicleDao.insertVehicle(vehicle);
                        restored.add(vehicle);
                    }

                    callback.onSynced(restored);
                })
                .addOnFailureListener(e ->
                        callback.onError(e.getMessage() != null ? e.getMessage() : "Failed to restore vehicles"));
    }
}