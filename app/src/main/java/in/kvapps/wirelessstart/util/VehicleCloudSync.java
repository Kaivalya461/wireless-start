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
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.QuerySnapshot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.inject.Inject;

import in.kvapps.wirelessstart.ble.security.ProvisionedSlotResult;
import in.kvapps.wirelessstart.dto.AccessSlot;
import in.kvapps.wirelessstart.dto.TrustedInviteFirestoreDto;
import in.kvapps.wirelessstart.dto.VehicleInitialConfigDto;
import in.kvapps.wirelessstart.dto.VehicleSettingsFirestoreDto;
import in.kvapps.wirelessstart.dto.VehicleWithSettingsFirestoreDto;
import in.kvapps.wirelessstart.enums.AuthRole;
import in.kvapps.wirelessstart.helper.WirelessStartFirestoreHelper;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleSettings;
import in.kvapps.wirelessstart.shared.constant.VehicleSettingConstants;

public class VehicleCloudSync {

    private static final String COLLECTION_VEHICLES = "wirelessStartVehicles";
    private static final String COLLECTION_TRUSTED_INVITES = "wirelessStartTrustedInvites";
    private static final String SUBCOLLECTION_SLOTS = "slots";
    private static final String TAG = "VehicleCloudSync";

    private final FirebaseFirestore firestore;
    private final FirebaseAuth firebaseAuth;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public interface SyncCallback {
        void onSynced(@NonNull List<VehicleWithSettingsFirestoreDto> restoredVehicles,
                      @NonNull List<TrustedInviteFirestoreDto> restoredTrustedInvites);
        void onError(@NonNull String message);
    }

    public interface ActionCallback {
        void onSuccess();
        void onError(@NonNull String message);
    }

    public interface InviteActionCallback {
        void onSuccess(@NonNull TrustedInviteFirestoreDto trustedInvite);
        void onError(@NonNull String message);
    }

    @Inject
    public VehicleCloudSync(FirebaseFirestore firestore,
                            FirebaseAuth firebaseAuth) {
        this.firestore = firestore;
        this.firebaseAuth = firebaseAuth;
    }

    public static String normalizeMac(@NonNull String mac) {
        return FirestoreUtils.normalizeMac(mac);
    }

    @Nullable
    public String getCurrentUid() {
        FirebaseUser user = firebaseAuth.getCurrentUser();
        return user != null ? user.getUid() : null;
    }

    public void pushVehicle(@NonNull Vehicle vehicle,
                            @Nullable VehicleSettings settings,
                            @NonNull String ownerEmail,
                            @NonNull ProvisionedSlotResult slotResult,
                            @NonNull AuthRole authRole,
                            @Nullable ActionCallback callback) {
        String uid = requireAuthenticatedUid(callback);
        if (uid == null) return;

        String rawMac = vehicle.getMacAddress();
        if (rawMac == null || rawMac.trim().isEmpty()) {
            if (callback != null) callback.onError("Vehicle MAC address is missing.");
            return;
        }

        String mac = normalizeMac(rawMac);
        String normalizedEmail = WirelessStartFirestoreHelper.normalizeEmail(ownerEmail);
        DocumentReference vehicleRef = firestore.collection(COLLECTION_VEHICLES).document(mac);

        if (authRole == AuthRole.OWNER) {
            pushOwnerVehicleClaim(vehicleRef, vehicle, settings, mac, uid, normalizedEmail, slotResult, authRole, callback);
        } else if (authRole == AuthRole.TRUSTED) {
            pushInvitedUserSlot(vehicleRef, uid, normalizedEmail, slotResult.getSlotId(), authRole, slotResult.getSecretHex(), callback);
        }
    }

    public void restoreVehiclesForCurrentUser(@NonNull SyncCallback callback) {
        String uid = getCurrentUid();
        if (uid == null) {
            postError(callback, "User is not authenticated.");
            return;
        }

        String normalizedCurrentUserEmail = resolveCurrentUserEmail();

        Task<QuerySnapshot> ownedTask = firestore.collection(COLLECTION_VEHICLES)
                .whereEqualTo("ownerUid", uid)
                .get();
        Task<QuerySnapshot> memberTask = firestore.collection(COLLECTION_VEHICLES)
                .whereArrayContains("memberUids", uid)
                .get();
        Task<QuerySnapshot> friendInvitesTask = !normalizedCurrentUserEmail.isEmpty()
                ? firestore.collection(COLLECTION_TRUSTED_INVITES)
                .whereEqualTo("friendEmail", normalizedCurrentUserEmail)
                .get()
                : null;
        Task<QuerySnapshot> ownerInvitesTask = firestore.collection(COLLECTION_TRUSTED_INVITES)
                .whereEqualTo("ownerUid", uid)
                .get();

        List<Task<QuerySnapshot>> tasks = new ArrayList<>(4);
        tasks.add(ownedTask);
        tasks.add(memberTask);
        if (friendInvitesTask != null) {
            tasks.add(friendInvitesTask);
        }
        tasks.add(ownerInvitesTask);

        Tasks.whenAllComplete(tasks).addOnCompleteListener(allTasks -> {
            Map<String, DocumentSnapshot> uniqueByMac = new LinkedHashMap<>();
            Exception[] firstErrorHolder = new Exception[1];

            collectVehiclesByMac(ownedTask, uniqueByMac, firstErrorHolder);
            collectVehiclesByMac(memberTask, uniqueByMac, firstErrorHolder);

            Map<String, TrustedInviteFirestoreDto> incomingById = new LinkedHashMap<>();
            Map<String, TrustedInviteFirestoreDto> outgoingById = new LinkedHashMap<>();

            if (friendInvitesTask != null) {
                collectInvites(friendInvitesTask, normalizedCurrentUserEmail,
                        uniqueByMac.keySet(), true, incomingById, firstErrorHolder);
            }
            Log.i(TAG, "restoreVehiclesForCurrentUser, incomingInvitesById Map -> " + incomingById);

            collectInvites(ownerInvitesTask, normalizedCurrentUserEmail,
                    uniqueByMac.keySet(), false, outgoingById, firstErrorHolder);
            Log.i(TAG, "restoreVehiclesForCurrentUser, outgoingInvitesById Map -> " + outgoingById);

            outgoingById.keySet().removeAll(incomingById.keySet());

            List<TrustedInviteFirestoreDto> combinedInvites = new ArrayList<>(incomingById.size() + outgoingById.size());
            combinedInvites.addAll(incomingById.values());
            combinedInvites.addAll(outgoingById.values());

            if (uniqueByMac.isEmpty() && combinedInvites.isEmpty()) {
                if (firstErrorHolder[0] != null) {
                    String msg = firstErrorHolder[0].getMessage();
                    postError(callback, (msg != null && !msg.trim().isEmpty())
                            ? msg
                            : "Failed to restore vehicles");
                } else {
                    mainHandler.post(() -> callback.onSynced(Collections.emptyList(), Collections.emptyList()));
                }
                return;
            }

            restoreSlotsAndDispatch(uid, uniqueByMac, combinedInvites, callback);
        });
    }

    public void createTrustedInvite(@NonNull String vehicleId,
                                    @NonNull String rawMac,
                                    @NonNull String vehicleName,
                                    @Nullable String ownerEmail,
                                    @NonNull String rawFriendEmail,
                                    @NonNull ProvisionedSlotResult slotResult,
                                    @Nullable VehicleInitialConfigDto initialConfigDto,
                                    @Nullable InviteActionCallback callback) {
        String ownerUid = getCurrentUid();
        if (ownerUid == null) {
            if (callback != null) callback.onError("Owner is not authenticated.");
            return;
        }

        String mac = normalizeMac(rawMac);
        String friendEmail = WirelessStartFirestoreHelper.normalizeEmail(rawFriendEmail);
        int slotId = slotResult.getSlotId();
        String secretHex = slotResult.getSecretHex();
        String cleanOwnerEmail = ownerEmail != null
                ? WirelessStartFirestoreHelper.normalizeEmail(ownerEmail)
                : resolveCurrentUserEmail();

        if (mac.isEmpty() || friendEmail.isEmpty() || slotId <= 0
                || secretHex.trim().isEmpty() || initialConfigDto == null) {
            if (callback != null) callback.onError("Invalid invite parameters.");
            return;
        }

        String inviteId = AccountUtils.buildInviteId(mac, friendEmail);
        TrustedInviteFirestoreDto trustedInvite = new TrustedInviteFirestoreDto(
                inviteId,
                vehicleId,
                mac,
                vehicleName,
                ownerUid,
                cleanOwnerEmail,
                friendEmail,
                slotId,
                secretHex.trim(),
                "PENDING",
                AuthRole.INVITED,
                initialConfigDto
        );

        firestore.collection(COLLECTION_TRUSTED_INVITES)
                .document(inviteId)
                .set(trustedInvite)
                .addOnSuccessListener(unused -> {
                    if (callback != null) callback.onSuccess(trustedInvite);
                })
                .addOnFailureListener(e -> {
                    if (callback != null) {
                        callback.onError(resolveErrorMessage(e, "Failed to create invite"));
                    }
                });
    }

    public void deleteTrustedInvite(@NonNull TrustedInviteFirestoreDto invite,
                                    @Nullable ActionCallback callback) {
        String friendUid = requireAuthenticatedUid(callback);
        if (friendUid == null) return;

        firestore.collection(COLLECTION_TRUSTED_INVITES)
                .document(invite.inviteId())
                .delete()
                .addOnSuccessListener(unused -> {
                    if (callback != null) callback.onSuccess();
                })
                .addOnFailureListener(e -> notifyError(callback, e, "Failed to decline and delete invite"));
    }

    // Owner can delete the vehicle entirely
    private void deleteVehicle(@NonNull String rawVehicleMac,
                               @Nullable ActionCallback callback) {
        String uid = requireAuthenticatedUid(callback);
        if (uid == null) return;

        String mac = normalizeMac(rawVehicleMac);
        firestore.collection(COLLECTION_VEHICLES)
                .document(mac)
                .delete()
                .addOnSuccessListener(unused -> {
                    Log.i(TAG, "Deleted Firestore vehicle doc: " + mac);
                    if (callback != null) callback.onSuccess();
                })
                .addOnFailureListener(e -> {
                    Log.e(TAG, "Failed to delete Firestore vehicle doc: " + mac, e);
                    notifyError(callback, e, "Failed to delete vehicle document in firestore");
                });
    }

    // Trusted user deletes the vehicle from their app:
        // 1. Delete wirelessStartVehicles/{mac}/slots/{uid}
        // 2. Remove uid from wirelessStartVehicles/{mac}/memberUids
    private void deleteVehicleSlot(@NonNull String rawVehicleMac,
                                   @Nullable ActionCallback callback) {
        String uid = requireAuthenticatedUid(callback);
        if (uid == null) return;

        String mac = normalizeMac(rawVehicleMac);
        if (mac.isEmpty()) {
            if (callback != null) callback.onError("Vehicle MAC address is missing.");
            return;
        }

        DocumentReference vehicleRef = firestore.collection(COLLECTION_VEHICLES).document(mac);
        DocumentReference slotRef = vehicleRef.collection(SUBCOLLECTION_SLOTS).document(uid);

        slotRef.delete()
                .addOnSuccessListener(unused -> {
                    Log.i(TAG, "Deleted slot for uid=" + uid + " on vehicle=" + mac);
                    vehicleRef.update("memberUids", FieldValue.arrayRemove(uid))
                            .addOnSuccessListener(updated -> {
                                Log.i(TAG, "Removed uid=" + uid + " from memberUids on vehicle=" + mac);
                                if (callback != null) callback.onSuccess();
                            })
                            .addOnFailureListener(e -> {
                                Log.e(TAG, "Failed to remove uid=" + uid + " from memberUids on vehicle=" + mac, e);
                                notifyError(callback, e, "Failed to update vehicle members in firestore");
                            });
                })
                .addOnFailureListener(e -> {
                    Log.e(TAG, "Failed to delete slot for uid=" + uid + " on vehicle=" + mac, e);
                    notifyError(callback, e, "Failed to delete vehicle slot in firestore");
                });
    }

    public void processDeleteVehicle(@NonNull String vehicleMac,
                                     @NonNull AuthRole authRole,
                                     @Nullable ActionCallback callback) {
        String uid = requireAuthenticatedUid(callback);
        if (uid == null) return;

        switch (authRole) {
            case OWNER -> deleteVehicle(vehicleMac, callback);
            case TRUSTED -> deleteVehicleSlot(vehicleMac, callback);
            case UNKNOWN -> {
                Log.e(TAG, "processDeleteVehicle -> Unknown Auth Role received for vehicleMac: " + vehicleMac);
                if (callback != null) callback.onError("Unknown Auth Role for vehicle: " + vehicleMac);
            }
        }
    }

    private void pushOwnerVehicleClaim(@NonNull DocumentReference vehicleRef,
                                       @NonNull Vehicle vehicle,
                                       @Nullable VehicleSettings settings,
                                       @NonNull String mac,
                                       @NonNull String uid,
                                       @NonNull String normalizedEmail,
                                       @NonNull ProvisionedSlotResult slotResult,
                                       @NonNull AuthRole authRole,
                                       @Nullable ActionCallback callback) {
        long now = System.currentTimeMillis();
        vehicleRef.get()
                .addOnSuccessListener(existing -> {
                    Set<String> memberUids = extractMemberUids(existing);
                    String existingOwnerUid = FirestoreUtils.getNonEmptyString(existing, "ownerUid");
                    String effectiveOwnerUid = existingOwnerUid != null ? existingOwnerUid : uid;

                    memberUids.add(effectiveOwnerUid);
                    memberUids.add(uid);

                    VehicleSettingsFirestoreDto settingsDto = settings != null
                            ? VehicleSettingsFirestoreDto.fromEntity(settings)
                            : null;

                    VehicleWithSettingsFirestoreDto payload = new VehicleWithSettingsFirestoreDto(
                            mac,
                            vehicle.getName(),
                            effectiveOwnerUid,
                            normalizedEmail.isEmpty() ? null : normalizedEmail,
                            new ArrayList<>(memberUids),
                            now,
                            settingsDto,
                            Collections.emptyList() // Slots are processed as sub-collections at vehicle_mac/slots/{uid}
                    );

                    vehicleRef.set(payload)
                            .addOnSuccessListener(unused -> writeUserSlotIfPresent(
                                    vehicleRef, uid, effectiveOwnerUid, normalizedEmail,
                                    slotResult.getSlotId(), authRole, slotResult.getSecretHex(), now, callback))
                            .addOnFailureListener(e -> notifyError(callback, e, "Failed to save vehicle"));
                })
                .addOnFailureListener(e -> notifyError(callback, e, "Failed to inspect existing vehicle"));
    }

    private void pushInvitedUserSlot(@NonNull DocumentReference vehicleRef,
                                     @NonNull String uid,
                                     @NonNull String normalizedEmail,
                                     int slotId,
                                     @NonNull AuthRole authRole,
                                     @Nullable String secretHex,
                                     @Nullable ActionCallback callback) {
        AuthRole effectiveSlotRole = (authRole == AuthRole.INVITED) ? AuthRole.TRUSTED : authRole;
        long now = System.currentTimeMillis();

        vehicleRef.update("memberUids", FieldValue.arrayUnion(uid))
                .addOnSuccessListener(unused -> writeUserSlotIfPresent(
                        vehicleRef, uid, null, normalizedEmail,
                        slotId, effectiveSlotRole, secretHex, now, callback))
                .addOnFailureListener(e -> {
                    if (callback != null) {
                        callback.onError("Vehicle Document itself or membersUids array is missing");
                    }
                });
    }

    private void writeUserSlotIfPresent(@NonNull DocumentReference vehicleRef,
                                        @NonNull String uid,
                                        @Nullable String effectiveOwnerUid,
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
                    String existingRole = FirestoreUtils.getNonEmptyString(existingSlot, "role");
                    AuthRole effectiveSlotRole = authRole != null
                            ? authRole
                            : (existingRole != null ? AuthRole.fromString(existingRole) : defaultRole);

                    Map<String, Object> slotDoc = new java.util.HashMap<>();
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
                            .addOnFailureListener(e -> notifyError(callback, e, "Failed to save slot secret"));
                })
                .addOnFailureListener(e -> notifyError(callback, e, "Failed to inspect existing slot"));
    }

    private void restoreSlotsAndDispatch(@NonNull String uid,
                                         @NonNull Map<String, DocumentSnapshot> uniqueByMac,
                                         @NonNull List<TrustedInviteFirestoreDto> combinedInvites,
                                         @NonNull SyncCallback callback) {
        List<String> orderedMacs = new ArrayList<>(uniqueByMac.keySet());
        List<Task<?>> slotTasks = new ArrayList<>(orderedMacs.size());

        for (String mac : orderedMacs) {
            slotTasks.add(fetchAccessSlotsTask(mac, uid, uniqueByMac.get(mac)));
        }

        Tasks.whenAllComplete(slotTasks).addOnCompleteListener(slotsDone -> {
            List<VehicleWithSettingsFirestoreDto> restoredVehicles = new ArrayList<>(orderedMacs.size());

            for (int i = 0; i < orderedMacs.size(); i++) {
                String mac = orderedMacs.get(i);
                DocumentSnapshot vehicleSnap = uniqueByMac.get(mac);
                Task<?> task = slotTasks.get(i);

                VehicleWithSettingsFirestoreDto dto = vehicleSnap != null
                        ? vehicleSnap.toObject(VehicleWithSettingsFirestoreDto.class)
                        : null;
                if (dto == null) {
                    dto = new VehicleWithSettingsFirestoreDto();
                }

                String resolvedMac = FirestoreUtils.getNonEmptyString(vehicleSnap, "macAddress");
                dto.setMacAddress(resolvedMac != null ? normalizeMac(resolvedMac) : mac);

                String resolvedName = FirestoreUtils.getStringOrDefault(
                        vehicleSnap, "name", VehicleSettingConstants.DEFAULT_VEHICLE_NAME);
                dto.setName(resolvedName);

                String ownerEmail = FirestoreUtils.getNonEmptyString(vehicleSnap, "ownerEmail");
                if (ownerEmail != null) {
                    dto.setOwnerEmail(ownerEmail);
                }

                List<AccessSlot> vehicleSlots = extractSlotsFromTask(task);
                dto.setSlots(vehicleSlots);

                restoredVehicles.add(dto);
                Log.i(TAG, resolvedName + " -> Restored vehicle mac=" + mac
                        + ", slots=" + vehicleSlots.size()
                        + ", hasSettings=" + (dto.getSettings() != null));
            }

            mainHandler.post(() -> callback.onSynced(restoredVehicles, combinedInvites));
        });
    }

    @NonNull
    private List<AccessSlot> extractSlotsFromTask(@NonNull Task<?> task) {
        List<AccessSlot> vehicleSlots = new ArrayList<>();
        if (!task.isSuccessful() || task.getResult() == null) {
            return vehicleSlots;
        }

        Object result = task.getResult();
        if (result instanceof QuerySnapshot qs) {
            for (DocumentSnapshot doc : qs.getDocuments()) {
                if (doc.exists()) {
                    vehicleSlots.add(getAccessSlot(doc));
                }
            }
        } else if (result instanceof DocumentSnapshot doc && doc.exists()) {
            vehicleSlots.add(getAccessSlot(doc));
        }
        return vehicleSlots;
    }

    private Task<?> fetchAccessSlotsTask(@NonNull String mac,
                                         @NonNull String uid,
                                         @Nullable DocumentSnapshot vehicleSnap) {
        String ownerUid = FirestoreUtils.getNonEmptyString(vehicleSnap, "ownerUid");
        boolean isOwner = uid.equals(ownerUid);

        DocumentReference vehicleRef = firestore.collection(COLLECTION_VEHICLES).document(mac);
        return isOwner
                ? vehicleRef.collection(SUBCOLLECTION_SLOTS).get()
                : vehicleRef.collection(SUBCOLLECTION_SLOTS).document(uid).get();
    }

    private AccessSlot getAccessSlot(@Nullable DocumentSnapshot slotSnap) {
        String userEmail = null;
        AuthRole authRole = AuthRole.NONE;
        String hmacSecret = null;
        int slotId = 0;
        long updatedAt = 0;

        if (slotSnap != null && slotSnap.exists()) {
            userEmail = FirestoreUtils.getNonEmptyString(slotSnap, "email");
            String rawRole = FirestoreUtils.getNonEmptyString(slotSnap, "role");
            if (rawRole != null) {
                authRole = AuthRole.fromString(rawRole);
            }
            hmacSecret = FirestoreUtils.getNonEmptyString(slotSnap, "secretHex");
            Long slotIdObj = slotSnap.getLong("slotId");
            if (slotIdObj != null) {
                slotId = slotIdObj.intValue();
            }
            Long rawUpdateAt = slotSnap.getLong("updatedAt");
            if (rawUpdateAt != null) {
                updatedAt = rawUpdateAt;
            }
        }

        return new AccessSlot(userEmail, authRole, hmacSecret, slotId, updatedAt);
    }

    private void collectVehiclesByMac(@NonNull Task<QuerySnapshot> task,
                                      @NonNull Map<String, DocumentSnapshot> uniqueByMac,
                                      @NonNull Exception[] firstErrorHolder) {
        if (!task.isSuccessful()) {
            recordFirstError(task, firstErrorHolder);
            return;
        }
        QuerySnapshot snapList = task.getResult();
        if (snapList == null) return;

        for (DocumentSnapshot snap : snapList.getDocuments()) {
            String rawMac = FirestoreUtils.getNonEmptyString(snap, "macAddress");
            String mac = normalizeMac(rawMac != null ? rawMac : snap.getId());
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

    private void collectInvites(@NonNull Task<QuerySnapshot> task,
                                @NonNull String fallbackFriendEmail,
                                @NonNull Set<String> restoredMacs,
                                boolean skipExistingMacs,
                                @NonNull Map<String, TrustedInviteFirestoreDto> outById,
                                @NonNull Exception[] firstErrorHolder) {
        if (!task.isSuccessful()) {
            recordFirstError(task, firstErrorHolder);
            return;
        }
        QuerySnapshot snapList = task.getResult();
        if (snapList == null) {
            Log.i(TAG, "Empty outgoing invites found for email:" + fallbackFriendEmail);
            return;
        }

        for (DocumentSnapshot doc : snapList.getDocuments()) {
            Long slotObj = doc.getLong("slotId");
            String secret = FirestoreUtils.getNonEmptyString(doc, "secretHex");
            String rawMac = FirestoreUtils.getNonEmptyString(doc, "macAddress");
            if (slotObj == null || secret == null || rawMac == null) {
                continue;
            }

            String mac = normalizeMac(rawMac);
            if (mac.isEmpty() || (skipExistingMacs && restoredMacs.contains(mac))) {
                continue;
            }

            String rawFriendEmail = FirestoreUtils.getNonEmptyString(doc, "friendEmail");
            String resolvedFriendEmail = rawFriendEmail != null
                    ? WirelessStartFirestoreHelper.normalizeEmail(rawFriendEmail)
                    : fallbackFriendEmail;

            String resolvedVehicleId = FirestoreUtils.getStringOrDefault(doc, "vehicleId", mac);
            String resolvedVehicleName = FirestoreUtils.getStringOrDefault(doc, "vehicleName", mac);
            String ownerUid = FirestoreUtils.getStringOrDefault(doc, "ownerUid", "");
            String ownerEmail = FirestoreUtils.getStringOrDefault(doc, "ownerEmail", "");
            String status = FirestoreUtils.getStringOrDefault(doc, "status", "PENDING");
            String role = doc.getString("role");
            VehicleInitialConfigDto initialConfig = FirestoreUtils.parseInitialConfig(doc, mac, resolvedVehicleName);

            outById.put(doc.getId(), new TrustedInviteFirestoreDto(
                    doc.getId(),
                    resolvedVehicleId,
                    mac,
                    resolvedVehicleName,
                    ownerUid,
                    ownerEmail,
                    resolvedFriendEmail,
                    slotObj.intValue(),
                    secret,
                    status,
                    AuthRole.fromString(role),
                    initialConfig
            ));
        }
    }

    @NonNull
    private Set<String> extractMemberUids(@Nullable DocumentSnapshot existing) {
        Set<String> memberUids = new LinkedHashSet<>();
        if (existing != null && existing.exists()) {
            Object rawMembers = existing.get("memberUids");
            if (rawMembers instanceof List<?> list) {
                for (Object item : list) {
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

    @NonNull
    private String resolveCurrentUserEmail() {
        FirebaseUser user = firebaseAuth.getCurrentUser();
        String rawEmail = user != null ? user.getEmail() : null;
        return (rawEmail != null && !rawEmail.trim().isEmpty())
                ? WirelessStartFirestoreHelper.normalizeEmail(rawEmail)
                : "";
    }

    @Nullable
    private String requireAuthenticatedUid(@Nullable ActionCallback callback) {
        String uid = getCurrentUid();
        if (uid == null && callback != null) {
            callback.onError("User is not authenticated.");
        }
        return uid;
    }

    private void recordFirstError(@NonNull Task<?> task, @NonNull Exception[] firstErrorHolder) {
        if (firstErrorHolder[0] == null && task.getException() != null) {
            firstErrorHolder[0] = task.getException();
        }
    }

    private void notifyError(@Nullable ActionCallback callback,
                             @Nullable Exception e,
                             @NonNull String fallbackMessage) {
        if (callback != null) {
            callback.onError(resolveErrorMessage(e, fallbackMessage));
        }
    }

    @NonNull
    private String resolveErrorMessage(@Nullable Exception e, @NonNull String fallbackMessage) {
        return (e != null && e.getMessage() != null && !e.getMessage().trim().isEmpty())
                ? e.getMessage()
                : fallbackMessage;
    }

    private void postError(@NonNull SyncCallback callback, @NonNull String message) {
        mainHandler.post(() -> callback.onError(message));
    }
}