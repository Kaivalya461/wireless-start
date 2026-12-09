package in.kvapps.wirelessstart.util;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.QuerySnapshot;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.inject.Inject;

import in.kvapps.wirelessstart.ble.security.TrustedUserStore;
import in.kvapps.wirelessstart.dto.RestoredVehicle;
import in.kvapps.wirelessstart.dto.TrustedInvite;
import in.kvapps.wirelessstart.enums.AuthRole;
import in.kvapps.wirelessstart.enums.ItemKind;
import in.kvapps.wirelessstart.helper.WirelessStartFirestoreHelper;
import in.kvapps.wirelessstart.model.Vehicle;


public class VehicleCloudSync {

    public static final String COLLECTION_VEHICLES = "wirelessStartVehicles";
    public static final String COLLECTION_TRUSTED_INVITES = "wirelessStartTrustedInvites";
    public static final String SUBCOLLECTION_SLOTS = "slots";

    private static final String TAG = "VehicleCloudSync";

    private final FirebaseFirestore firestore;
    private final FirebaseAuth firebaseAuth;
    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public interface SyncCallback {
        void onSynced(@NonNull List<RestoredVehicle> restoredVehicles, @NonNull List<TrustedInvite> restoredTrustedInvites);
        void onError(@NonNull String message);
    }

    public interface ActionCallback {
        void onSuccess();
        void onError(@NonNull String message);
    }

    @Inject
    public VehicleCloudSync(FirebaseFirestore firestore,
                            FirebaseAuth firebaseAuth) {
        this.firestore = firestore;
        this.firebaseAuth = firebaseAuth;
    }

    public static String normalizeMac(@NonNull String mac) {
        return mac.trim().toUpperCase(Locale.ROOT);
    }

    @Nullable
    public String getCurrentUid() {
        FirebaseUser user = firebaseAuth.getCurrentUser();
        return user != null ? user.getUid() : null;
    }

    /**
     * Option 2 (Prototype): Stores vehicle metadata and memberUids in wirelessStartVehicles/{mac},
     * and stores slotId, role (as text enum name), and secretHex under
     * wirelessStartVehicles/{mac}/slots/{uid} so owner and trusted users do not overwrite each other.
     * -------------------
     * - For OWNER claim: creates/updates vehicle metadata & memberUids on wirelessStartVehicles/{mac},
     *   then writes the owner's slot under wirelessStartVehicles/{mac}/slots/{uid}.
     * - For INVITED / TRUSTED acceptance: adds the user to memberUids (via arrayUnion) and writes
     *   the new slot under wirelessStartVehicles/{mac}/slots/{uid} without overwriting vehicle metadata.
     */
    public void pushVehicle(@NonNull Vehicle vehicle,
                            @Nullable String ownerEmail,
                            int slotId,
                            @NonNull AuthRole authRole,
                            @Nullable String secretHex,
                            @Nullable ActionCallback callback) {
        String uid = getCurrentUid();
        if (uid == null) {
            if (callback != null) callback.onError("User is not authenticated.");
            return;
        }

        if (vehicle.getMacAddress() == null || vehicle.getMacAddress().trim().isEmpty()) {
            if (callback != null) callback.onError("Vehicle MAC address is missing.");
            return;
        }

        String mac = normalizeMac(vehicle.getMacAddress());
        String normalizedEmail = resolveNormalizedEmail(ownerEmail);
        DocumentReference vehicleRef = firestore.collection(COLLECTION_VEHICLES).document(mac);
        long now = System.currentTimeMillis();

        if (authRole == AuthRole.OWNER) {
            pushOwnerVehicleClaim(vehicleRef, vehicle, mac, uid, normalizedEmail, slotId, authRole, secretHex, now, callback);
        } else if (authRole == AuthRole.TRUSTED) {
            pushInvitedUserSlot(vehicleRef, mac, uid, normalizedEmail, slotId, authRole, secretHex, now, callback);
        }
    }

    private void pushOwnerVehicleClaim(@NonNull DocumentReference vehicleRef,
                                       @NonNull Vehicle vehicle,
                                       @NonNull String mac,
                                       @NonNull String uid,
                                       @NonNull String normalizedEmail,
                                       int slotId,
                                       @NonNull AuthRole authRole,
                                       @Nullable String secretHex,
                                       long now,
                                       @Nullable ActionCallback callback) {
        vehicleRef.get()
                .addOnSuccessListener(existing -> {
                    Set<String> memberUids = extractMemberUids(existing);
                    String existingOwnerUid = existing.exists() ? existing.getString("ownerUid") : null;
                    String effectiveOwnerUid = (existingOwnerUid != null && !existingOwnerUid.trim().isEmpty())
                            ? existingOwnerUid.trim()
                            : uid;

                    memberUids.add(effectiveOwnerUid);
                    memberUids.add(uid);

                    Map<String, Object> doc = new HashMap<>();
                    doc.put("macAddress", mac);
                    doc.put("name", vehicle.getName());
                    doc.put("ownerUid", effectiveOwnerUid);
                    if (!normalizedEmail.isEmpty()) {
                        doc.put("ownerEmail", normalizedEmail);
                    }
                    doc.put("memberUids", new ArrayList<>(memberUids));
                    doc.put("updatedAt", now);

                    vehicleRef.set(doc)
                            .addOnSuccessListener(unused -> writeUserSlotIfPresent(
                                    vehicleRef, uid, effectiveOwnerUid, normalizedEmail,
                                    slotId, authRole, secretHex, now, callback))
                            .addOnFailureListener(e -> notifyError(callback, e, "Failed to save vehicle"));
                })
                .addOnFailureListener(e -> notifyError(callback, e, "Failed to inspect existing vehicle"));
    }

    private void pushInvitedUserSlot(@NonNull DocumentReference vehicleRef,
                                     @NonNull String mac,
                                     @NonNull String uid,
                                     @NonNull String normalizedEmail,
                                     int slotId,
                                     @NonNull AuthRole authRole,
                                     @Nullable String secretHex,
                                     long now,
                                     @Nullable ActionCallback callback) {
        AuthRole effectiveSlotRole = (authRole == AuthRole.INVITED) ? AuthRole.TRUSTED : authRole;

        // Ensure friend UID is in memberUids if Firestore rules allow arrayUnion, then write slots/{uid}
        vehicleRef.update("memberUids", com.google.firebase.firestore.FieldValue.arrayUnion(uid))
                .addOnSuccessListener(unused -> writeUserSlotIfPresent(
                        vehicleRef, uid, null, normalizedEmail,
                        slotId, effectiveSlotRole, secretHex, now, callback))
                .addOnFailureListener(e -> {
                    // If vehicle doc hasn't been created yet or arrayUnion isn't permitted before slot write,
                    // attempt writing the slot directly so invite acceptance isn't blocked.
                    writeUserSlotIfPresent(
                            vehicleRef, uid, null, normalizedEmail,
                            slotId, effectiveSlotRole, secretHex, now, callback);
                });
    }

    @NonNull
    private String resolveNormalizedEmail(@Nullable String ownerEmail) {
        if (ownerEmail != null && !ownerEmail.trim().isEmpty()) {
            return WirelessStartFirestoreHelper.normalizeEmail(ownerEmail);
        }
        if (firebaseAuth != null
                && firebaseAuth.getCurrentUser() != null
                && firebaseAuth.getCurrentUser().getEmail() != null) {
            return WirelessStartFirestoreHelper.normalizeEmail(firebaseAuth.getCurrentUser().getEmail());
        }
        return "";
    }

    @NonNull
    private Set<String> extractMemberUids(@Nullable com.google.firebase.firestore.DocumentSnapshot existing) {
        Set<String> memberUids = new LinkedHashSet<>();
        if (existing != null && existing.exists()) {
            Object rawMembers = existing.get("memberUids");
            if (rawMembers instanceof List<?>) {
                for (Object item : (List<?>) rawMembers) {
                    if (item != null) {
                        String cleanUid = String.valueOf(item).trim();
                        if (!cleanUid.isEmpty()) {
                            memberUids.add(cleanUid);
                        }
                    }
                }
            }
        }
        return memberUids;
    }

    private void notifyError(@Nullable ActionCallback callback,
                             @Nullable Exception e,
                             @NonNull String fallbackMessage) {
        if (callback != null) {
            callback.onError(e != null && e.getMessage() != null ? e.getMessage() : fallbackMessage);
        }
    }

    private void writeUserSlotIfPresent(@NonNull DocumentReference vehicleRef,
                                        @NonNull String uid,
                                        @NonNull String effectiveOwnerUid,
                                        @NonNull String normalizedEmail,
                                        int slotId,
                                        @Nullable AuthRole authRole,
                                        @Nullable String secretHex,
                                        long updatedAt,
                                        @Nullable ActionCallback callback) {
        String cleanSecret = secretHex != null ? secretHex.trim() : "";
        if (slotId < 0 || cleanSecret.isEmpty()) {
            if (callback != null) callback.onSuccess();
            return;
        }

        DocumentReference slotRef = vehicleRef.collection(SUBCOLLECTION_SLOTS).document(uid);
        slotRef.get()
                .addOnSuccessListener(existingSlot -> {
                    AuthRole defaultRole = uid.equals(effectiveOwnerUid) ? AuthRole.OWNER : AuthRole.TRUSTED;
                    AuthRole effectiveSlotRole = authRole != null
                            ? authRole
                            : (existingSlot.exists()
                               ? AuthRole.fromString(existingSlot.getString("role"))
                               : defaultRole);

                    Map<String, Object> slotDoc = new HashMap<>();
                    slotDoc.put("slotId", slotId);
                    slotDoc.put("role", effectiveSlotRole.name());
                    slotDoc.put("secretHex", cleanSecret);
                    if (!normalizedEmail.isEmpty()) {
                        slotDoc.put("email", normalizedEmail);
                    }
                    slotDoc.put("updatedAt", updatedAt);

                    slotRef.set(slotDoc)
                            .addOnSuccessListener(unused -> {
                                if (callback != null) callback.onSuccess();
                            })
                            .addOnFailureListener(e -> {
                                if (callback != null) {
                                    callback.onError(e.getMessage() != null
                                            ? e.getMessage()
                                            : "Failed to save slot secret");
                                }
                            });
                })
                .addOnFailureListener(e -> {
                    if (callback != null) {
                        callback.onError(e.getMessage() != null
                                ? e.getMessage()
                                : "Failed to inspect existing slot");
                    }
                });
    }

    public void addMemberUid(@NonNull String rawMac,
                             @NonNull String targetMemberUid,
                             @Nullable ActionCallback callback) {
        String currentUid = getCurrentUid();
        if (currentUid == null) {
            if (callback != null) callback.onError("User is not authenticated.");
            return;
        }
        String mac = normalizeMac(rawMac);
        String cleanTargetUid = targetMemberUid.trim();
        if (cleanTargetUid.isEmpty() || cleanTargetUid.equals(currentUid)) {
            if (callback != null) callback.onError("Invalid target member UID.");
            return;
        }

        DocumentReference vehicleRef = firestore.collection(COLLECTION_VEHICLES).document(mac);
        vehicleRef.get()
                .addOnSuccessListener(snap -> {
                    Set<String> memberUids = new LinkedHashSet<>();
                    Object rawMembers = snap.exists() ? snap.get("memberUids") : null;
                    if (rawMembers instanceof List<?>) {
                        for (Object item : (List<?>) rawMembers) {
                            if (item != null) {
                                String existingUid = String.valueOf(item).trim();
                                if (!existingUid.isEmpty()) {
                                    memberUids.add(existingUid);
                                }
                            }
                        }
                    }
                    memberUids.add(cleanTargetUid);

                    Map<String, Object> updates = new HashMap<>();
                    updates.put("memberUids", new ArrayList<>(memberUids));
                    updates.put("updatedAt", System.currentTimeMillis());

                    vehicleRef.update(updates)
                            .addOnSuccessListener(unused -> {
                                if (callback != null) callback.onSuccess();
                            })
                            .addOnFailureListener(e -> {
                                if (callback != null) {
                                    callback.onError(e.getMessage() != null
                                            ? e.getMessage()
                                            : "Failed to add member access");
                                }
                            });
                })
                .addOnFailureListener(e -> {
                    if (callback != null) {
                        callback.onError(e.getMessage() != null
                                ? e.getMessage()
                                : "Failed to load vehicle");
                    }
                });
    }

    /**
     * Fetches all vehicles where the current FirebaseAuth user is ownerUid or in memberUids,
     * restores the current user's slot/secret from slots/{uid} into TrustedUserStore if provided,
     * and returns the cloud Vehicle models for local persistence by the caller.
     */
    public void restoreVehiclesForCurrentUser(@Nullable TrustedUserStore trustedUserStore,
                                              @NonNull SyncCallback callback) {
        String uid = getCurrentUid();
        if (uid == null) {
            callback.onError("User is not authenticated.");
            return;
        }

        FirebaseUser currentUser = firebaseAuth.getCurrentUser();
        String rawEmail = (currentUser != null) ? currentUser.getEmail() : null;
        String normalizedEmail = (rawEmail != null && !rawEmail.trim().isEmpty())
                ? WirelessStartFirestoreHelper.normalizeEmail(rawEmail)
                : "";

        List<Task<QuerySnapshot>> tasks = new ArrayList<>();

        Task<QuerySnapshot> ownedTask = firestore.collection(COLLECTION_VEHICLES)
                .whereEqualTo("ownerUid", uid)
                .get();
        tasks.add(ownedTask);

        Task<QuerySnapshot> memberTask = firestore.collection(COLLECTION_VEHICLES)
                .whereArrayContains("memberUids", uid)
                .get();
        tasks.add(memberTask);

        Task<QuerySnapshot> pendingInvitesTask = null;
        if (!normalizedEmail.isEmpty()) {
            pendingInvitesTask = firestore.collection(COLLECTION_TRUSTED_INVITES)
                    .whereEqualTo("friendEmail", normalizedEmail)
                    .get();
            tasks.add(pendingInvitesTask);
        }

        final Task<QuerySnapshot> finalPendingTask = pendingInvitesTask;

        Tasks.whenAllComplete(tasks)
                .addOnCompleteListener(allTasks -> {
                    Map<String, DocumentSnapshot> uniqueByMac = new LinkedHashMap<>();
                    Exception firstError = null;

                    for (Task<QuerySnapshot> task : Arrays.asList(ownedTask, memberTask)) {
                        if (!task.isSuccessful()) {
                            if (firstError == null && task.getException() != null) {
                                firstError = task.getException();
                            }
                            continue;
                        }
                        QuerySnapshot snapList = task.getResult();
                        if (snapList == null) continue;

                        for (DocumentSnapshot snap : snapList.getDocuments()) {
                            String rawMac = snap.getString("macAddress");
                            String mac = (rawMac != null && !rawMac.trim().isEmpty())
                                    ? normalizeMac(rawMac)
                                    : normalizeMac(snap.getId());
                            if (mac.isEmpty()) continue;

                            long docUpdated = snap.getLong("updatedAt") != null ? snap.getLong("updatedAt") : 0L;
                            DocumentSnapshot prev = uniqueByMac.get(mac);
                            long prevUpdated = (prev != null && prev.getLong("updatedAt") != null)
                                    ? prev.getLong("updatedAt")
                                    : 0L;

                            if (prev == null || docUpdated >= prevUpdated) {
                                uniqueByMac.put(mac, snap);
                            }
                        }
                    }

                    // Collect pending invites for MACs not already in owned/member vehicles
                    Map<String, TrustedInvite> pendingInvitesByMac = new LinkedHashMap<>();
                    if (finalPendingTask != null) {
                        if (!finalPendingTask.isSuccessful()) {
                            if (firstError == null && finalPendingTask.getException() != null) {
                                firstError = finalPendingTask.getException();
                            }
                        } else if (finalPendingTask.getResult() != null) {
                            for (DocumentSnapshot doc : finalPendingTask.getResult().getDocuments()) {
                                Long slotObj = doc.getLong("slotId");
                                String secret = doc.getString("secretHex");
                                String rawMac = doc.getString("macAddress");
                                if (slotObj == null || secret == null || secret.trim().isEmpty()
                                        || rawMac == null || rawMac.trim().isEmpty()) {
                                    continue;
                                }
                                String mac = normalizeMac(rawMac);
                                if (uniqueByMac.containsKey(mac)) {
                                    continue;
                                }
                                String vehicleId = doc.getString("vehicleId");
                                String vehicleName = doc.getString("vehicleName");
                                String ownerUid = doc.getString("ownerUid");
                                String ownerEmail = doc.getString("ownerEmail");
                                String status = doc.getString("role");
                                String role = doc.getString("role");

                                pendingInvitesByMac.put(mac, new TrustedInvite(
                                        doc.getId(),
                                        (vehicleId != null && !vehicleId.trim().isEmpty()) ? vehicleId.trim() : mac,
                                        mac,
                                        (vehicleName != null && !vehicleName.trim().isEmpty()) ? vehicleName.trim() : mac,
                                        ownerUid != null ? ownerUid : "",
                                        ownerEmail != null ? ownerEmail : "",
                                        normalizedEmail,
                                        slotObj.intValue(),
                                        secret.trim(),
                                        (status != null && !status.trim().isEmpty()) ? status.trim() : "PENDING",
                                        AuthRole.fromString(role)
                                ));
                            }
                        }
                    }

                    if (uniqueByMac.isEmpty() && pendingInvitesByMac.isEmpty() && firstError != null) {
                        callback.onError(firstError.getMessage() != null
                                ? firstError.getMessage()
                                : "Failed to restore vehicles");
                        return;
                    }

                    if (uniqueByMac.isEmpty() && pendingInvitesByMac.isEmpty()) {
                        mainHandler.post(() -> callback.onSynced(Collections.emptyList(), Collections.emptyList()));
                        return;
                    }

                    List<String> orderedMacs = new ArrayList<>(uniqueByMac.keySet());
                    List<Task<DocumentSnapshot>> slotTasks = new ArrayList<>(orderedMacs.size());
                    for (String mac : orderedMacs) {
                        Task<DocumentSnapshot> slotTask = firestore.collection(COLLECTION_VEHICLES)
                                .document(mac)
                                .collection(SUBCOLLECTION_SLOTS)
                                .document(uid)
                                .get();
                        slotTasks.add(slotTask);
                    }

                    Tasks.whenAllComplete(slotTasks).addOnCompleteListener(slotsDone -> {
                        List<RestoredVehicle> restoredVehicles = new ArrayList<>(orderedMacs.size());

                        for (int i = 0; i < orderedMacs.size(); i++) {
                            String mac = orderedMacs.get(i);
                            DocumentSnapshot vehicleSnap = uniqueByMac.get(mac);
                            DocumentSnapshot slotSnap = slotTasks.get(i).isSuccessful()
                                    ? slotTasks.get(i).getResult()
                                    : null;

                            String rawName = vehicleSnap != null ? vehicleSnap.getString("name") : null;
                            String name = (rawName != null && !rawName.trim().isEmpty())
                                    ? rawName.trim()
                                    : mac;

                            String ownerUid = vehicleSnap != null ? vehicleSnap.getString("ownerUid") : null;
                            AuthRole defaultRole = (ownerUid != null && uid.equals(ownerUid.trim()))
                                    ? AuthRole.OWNER
                                    : AuthRole.NONE;

                            int slotId = 0;
                            AuthRole authRole = defaultRole;

                            if (slotSnap != null && slotSnap.exists()) {
                                Long slotIdObj = slotSnap.getLong("slotId");
                                if (slotIdObj != null) {
                                    slotId = slotIdObj.intValue();
                                }
                                String rawRole = slotSnap.getString("role");
                                if (rawRole != null && !rawRole.trim().isEmpty()) {
                                    authRole = AuthRole.fromString(rawRole);
                                }

                                String secretHex = slotSnap.getString("secretHex");
                                if (trustedUserStore != null && secretHex != null && !secretHex.trim().isEmpty()) {
                                    saveSlotSecret(trustedUserStore, mac, uid, vehicleSnap, slotSnap, slotId, authRole, secretHex.trim());
                                }
                            }

                            restoredVehicles.add(new RestoredVehicle(name, mac, slotId, authRole, ItemKind.ACCESS));
                        }

                        // Prepared TrustedInvites from Cloud
                        List<TrustedInvite> restoredTrustedInvites = new ArrayList<>(pendingInvitesByMac.values());

                        mainHandler.post(() -> callback.onSynced(restoredVehicles, restoredTrustedInvites));
                    });
                });
    }

    private void saveSlotSecret(@NonNull TrustedUserStore trustedUserStore,
                                @NonNull String mac,
                                @NonNull String uid,
                                @Nullable DocumentSnapshot vehicleSnap,
                                @NonNull DocumentSnapshot slotSnap,
                                int slotId,
                                @NonNull AuthRole authRole,
                                @NonNull String secretHex) {
        String slotEmail = slotSnap.getString("email");
        String fallbackEmail = vehicleSnap != null ? vehicleSnap.getString("ownerEmail") : null;
        String chosenEmail = (slotEmail != null && !slotEmail.trim().isEmpty())
                ? slotEmail
                : (fallbackEmail != null && !fallbackEmail.trim().isEmpty()
                   ? fallbackEmail
                   : (firebaseAuth.getCurrentUser() != null
                      ? firebaseAuth.getCurrentUser().getEmail()
                      : ""));
        String cleanEmail = chosenEmail != null
                ? WirelessStartFirestoreHelper.normalizeEmail(chosenEmail)
                : "";

        bgExecutor.execute(() -> {
            boolean saved = trustedUserStore.saveTrustedSecret(
                    mac,
                    mac,
                    cleanEmail,
                    slotId,
                    authRole.getCode(),
                    secretHex
            );
            Log.d(TAG, "saveSlotSecret: mac=" + mac
                    + ", uid=" + uid
                    + ", slotId=" + slotId
                    + ", role=" + authRole.name()
                    + ", saved=" + saved);
        });
    }

    public void createTrustedInvite(@NonNull String vehicleId,
                                    @NonNull String rawMac,
                                    @NonNull String vehicleName,
                                    @Nullable String ownerEmail,
                                    @NonNull String rawFriendEmail,
                                    int slotId,
                                    @NonNull String secretHex,
                                    @Nullable ActionCallback callback) {
        String ownerUid = getCurrentUid();
        if (ownerUid == null) {
            if (callback != null) callback.onError("Owner is not authenticated.");
            return;
        }

        String mac = normalizeMac(rawMac);
        String friendEmail = WirelessStartFirestoreHelper.normalizeEmail(rawFriendEmail);
        String cleanOwnerEmail = ownerEmail != null
                ? WirelessStartFirestoreHelper.normalizeEmail(ownerEmail)
                : (firebaseAuth.getCurrentUser() != null && firebaseAuth.getCurrentUser().getEmail() != null
                   ? WirelessStartFirestoreHelper.normalizeEmail(firebaseAuth.getCurrentUser().getEmail())
                   : "");

        if (mac.isEmpty() || friendEmail.isEmpty() || slotId <= 0 || secretHex.trim().isEmpty()) {
            if (callback != null) callback.onError("Invalid invite parameters.");
            return;
        }

        String inviteId = buildInviteId(mac, friendEmail);
        long now = System.currentTimeMillis();

        Map<String, Object> inviteDoc = new HashMap<>();
        inviteDoc.put("vehicleId", vehicleId);
        inviteDoc.put("macAddress", mac);
        inviteDoc.put("vehicleName", vehicleName);
        inviteDoc.put("ownerUid", ownerUid);
        inviteDoc.put("ownerEmail", cleanOwnerEmail);
        inviteDoc.put("friendEmail", friendEmail);
        inviteDoc.put("slotId", slotId);
        inviteDoc.put("role", AuthRole.INVITED.name());
        inviteDoc.put("secretHex", secretHex.trim()); // Replace with AES-GCM encrypted payload for production
        inviteDoc.put("status", "PENDING");
        inviteDoc.put("createdAt", now);
        inviteDoc.put("updatedAt", now);

        firestore.collection(COLLECTION_TRUSTED_INVITES)
                .document(inviteId)
                .set(inviteDoc)
                .addOnSuccessListener(unused -> {
                    if (callback != null) callback.onSuccess();
                })
                .addOnFailureListener(e -> {
                    if (callback != null) {
                        callback.onError(e.getMessage() != null ? e.getMessage() : "Failed to create invite");
                    }
                });
    }

    @NonNull
    private String buildInviteId(@NonNull String normalizedMac, @NonNull String normalizedEmail) {
        String safeEmail = normalizedEmail.replaceAll("[^a-z0-9._-]", "_");
        return normalizedMac + "_" + safeEmail;
    }

    public void deleteTrustedInvite(@NonNull TrustedInvite invite,
                                    @Nullable ActionCallback callback) {
        String friendUid = getCurrentUid();
        if (friendUid == null) {
            if (callback != null) callback.onError("User is not authenticated.");
            return;
        }

        firestore.collection(COLLECTION_TRUSTED_INVITES)
                .document(invite.inviteId())
                .delete()
                .addOnSuccessListener(unused -> {
                    if (callback != null) callback.onSuccess();
                })
                .addOnFailureListener(e -> {
                    if (callback != null) {
                        callback.onError(e.getMessage() != null
                                ? e.getMessage()
                                : "Failed to decline and delete invite");
                    }
                });
    }
}