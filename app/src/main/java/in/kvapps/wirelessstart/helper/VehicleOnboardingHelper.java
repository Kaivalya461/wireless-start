package in.kvapps.wirelessstart.helper;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

import in.kvapps.wirelessstart.ble.VehicleEventRepository;
import in.kvapps.wirelessstart.ble.security.OwnerClaimCallback;
import in.kvapps.wirelessstart.ble.security.OwnerClaimManager;
import in.kvapps.wirelessstart.ble.security.ProvisionedSlotResult;
import in.kvapps.wirelessstart.ble.security.TrustedUserProvisionCallback;
import in.kvapps.wirelessstart.ble.security.TrustedUserProvisionManager;
import in.kvapps.wirelessstart.ble.security.TrustedUserStore;
import in.kvapps.wirelessstart.dto.AccessSlot;
import in.kvapps.wirelessstart.dto.VehicleWithAccessSlots;
import in.kvapps.wirelessstart.dto.TrustedInviteFirestoreDto;
import in.kvapps.wirelessstart.dto.VehicleInitialConfigDto;
import in.kvapps.wirelessstart.dto.VehicleSettingsFirestoreDto;
import in.kvapps.wirelessstart.dto.VehicleWithSettingsFirestoreDto;
import in.kvapps.wirelessstart.enums.AuthRole;
import in.kvapps.wirelessstart.enums.VehicleEventType;
import in.kvapps.wirelessstart.model.AccountAccessEntity;
import in.kvapps.wirelessstart.model.TrustedInviteEntity;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleAccessEntity;
import in.kvapps.wirelessstart.model.VehicleAccessListItemProjection;
import in.kvapps.wirelessstart.model.VehicleSettings;
import in.kvapps.wirelessstart.repository.AccountAccessRepository;
import in.kvapps.wirelessstart.repository.TrustedInviteRepository;
import in.kvapps.wirelessstart.repository.VehicleAccessRepository;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.util.AccountUtils;
import in.kvapps.wirelessstart.util.VehicleCloudSync;
import in.kvapps.wirelessstart.util.VehicleUtils;

public class VehicleOnboardingHelper {
    private static final String TAG = "VehicleOnboardingHelper";

    public interface Callback {
        void onStatusMessage(@NonNull String message);

        void onVehicleAdded(@NonNull String newVehicleId,
                            @Nullable ScanVehiclesBottomSheet sheet);
    }

    public interface RestoreCallback {
        void onRestored(int restoredVehiclesSize);

        void onError(@NonNull String message);
    }

    private final AppCompatActivity activity;
    private final Callback callback;
    @Nullable private final VehicleRepository vehicleRepository;
    @Nullable private final AccountAccessRepository accountAccessRepository;
    @Nullable private final VehicleAccessRepository vehicleAccessRepository;
    @Nullable private final TrustedUserStore trustedUserStore;
    @Nullable private final VehicleCloudSync vehicleCloudSync;
    @Nullable private final OwnerClaimManager ownerClaimManager;
    @Nullable private final TrustedUserProvisionManager trustedUserProvisionManager;
    @Nullable private final TrustedInviteRepository trustedInviteRepository;
    @NonNull private final Supplier<String> loggedInUserEmailSupplier;

    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public VehicleOnboardingHelper(@NonNull AppCompatActivity activity,
                                   @NonNull Callback callback,
                                   @Nullable VehicleRepository vehicleRepository,
                                   @Nullable AccountAccessRepository accountAccessRepository,
                                   @Nullable VehicleAccessRepository vehicleAccessRepository,
                                   @Nullable TrustedUserStore trustedUserStore,
                                   @Nullable VehicleCloudSync vehicleCloudSync,
                                   @Nullable OwnerClaimManager ownerClaimManager,
                                   @Nullable TrustedUserProvisionManager trustedUserProvisionManager,
                                   @Nullable TrustedInviteRepository trustedInviteRepository,
                                   @NonNull Supplier<String> loggedInUserEmailSupplier) {
        this.activity = activity;
        this.callback = callback;
        this.vehicleRepository = vehicleRepository;
        this.accountAccessRepository = accountAccessRepository;
        this.vehicleAccessRepository = vehicleAccessRepository;
        this.trustedUserStore = trustedUserStore;
        this.vehicleCloudSync = vehicleCloudSync;
        this.ownerClaimManager = ownerClaimManager;
        this.trustedUserProvisionManager = trustedUserProvisionManager;
        this.trustedInviteRepository = trustedInviteRepository;
        this.loggedInUserEmailSupplier = loggedInUserEmailSupplier;
    }

    // =========================================================================
    // Public Onboarding & Restore API
    // =========================================================================

    public void connectAndClaimOwner(@NonNull String rawName,
                                     @NonNull String rawMac,
                                     @NonNull String currentUserEmail,
                                     @Nullable ScanVehiclesBottomSheet sheet) {
        if (ownerClaimManager == null) {
            notifyMessage("Auth failed: ownerClaimManager unavailable");
            return;
        }

        String name = VehicleUtils.resolveVehicleName(rawName);
        String mac = VehicleCloudSync.normalizeMac(rawMac);

        ownerClaimManager.claimOwnerOverBle(mac, new OwnerClaimCallback() {
            @Override
            public void onOwnerSlotProvisioned(@NonNull ProvisionedSlotResult slotResult) {
                if (!isActivityAlive()) return;
                if (sheet != null && sheet.isAdded()) {
                    sheet.showConfirmClaim(name, mac);
                }
            }

            @Override
            public void onInitialConfigReceived(@NonNull VehicleInitialConfigDto vehicleInitialConfigDto,
                                                @NonNull ProvisionedSlotResult slotResult) {
                if (!isActivityAlive()) return;

                saveVehicleAfterClaim(name, mac, slotResult, currentUserEmail, currentUserEmail, AuthRole.OWNER, vehicleInitialConfigDto);

                if (sheet != null && sheet.isAdded()) {
                    sheet.showClaimSuccessState(name);
                }
            }

            @Override
            public void onAlreadyClaimed() {
                if (!isActivityAlive()) return;
                String errorMsg = "Owner slot already claimed on this module. Select another vehicle.";
                if (sheet != null && sheet.isAdded()) {
                    sheet.markDeviceClaimed(mac);
                    sheet.showConnectError(errorMsg, true);
                }
            }

            @Override
            public void onError(@NonNull String reason) {
                if (!isActivityAlive()) return;
                String errorMsg = "Auth failed: " + reason;
                if (sheet != null && sheet.isAdded()) {
                    sheet.showConnectError(errorMsg, false);
                }
            }
        });
    }

    public void addTrustedUser(@NonNull String vehicleId,
                               @NonNull String rawCurrentUserEmail,
                               @NonNull String rawFriendEmail,
                               @Nullable AddTrustedUserBottomSheet sheet) {
        if (!isActivityAlive()) return;

        String friendEmail = WirelessStartFirestoreHelper.normalizeEmail(rawFriendEmail);
        if (friendEmail.isEmpty()) {
            reportAddTrustedError(sheet, "Friend email is required");
            return;
        }

        if (vehicleRepository == null) {
            reportAddTrustedError(sheet, "Vehicle repository unavailable");
            return;
        }

        if (trustedUserProvisionManager == null) {
            reportAddTrustedError(sheet, "Trusted user BLE provisioner unavailable");
            return;
        }

        if (vehicleCloudSync == null) {
            reportAddTrustedError(sheet, "Cloud sync unavailable");
            return;
        }

        bgExecutor.execute(() -> {
            Vehicle vehicle = vehicleRepository.getVehicleById(vehicleId);
            VehicleSettings vehicleSettings = vehicleRepository.getSettingsForVehicle(vehicleId);

            if (vehicle == null || vehicle.getMacAddress() == null || vehicleSettings == null || vehicle.getMacAddress().trim().isEmpty()) {
                mainHandler.post(() -> reportAddTrustedError(sheet, "Selected vehicle not found"));
                return;
            }

            VehicleInitialConfigDto initialConfigDto = VehicleUtils.toInitialConfigDto(vehicle, vehicleSettings);
            String mac = VehicleCloudSync.normalizeMac(vehicle.getMacAddress());
            String vehicleName = VehicleUtils.resolveVehicleName(vehicle.getName());
            String currentUserEmail = WirelessStartFirestoreHelper.normalizeEmail(rawCurrentUserEmail);

            if (!currentUserEmail.isEmpty() && friendEmail.equals(currentUserEmail)) {
                mainHandler.post(() -> reportAddTrustedError(sheet, "You cannot invite yourself"));
                return;
            }

            mainHandler.post(() -> {
                if (!isActivityAlive()) return;

                trustedUserProvisionManager.provisionTrustedSlotOverBle(
                        mac,
                        new TrustedUserProvisionCallback() {
                            @Override
                            public void onProvisioned(@NonNull ProvisionedSlotResult slotResult) {
                                if (!isActivityAlive()) return;
                                processTrustedInvite(vehicle, mac, vehicleName, currentUserEmail, friendEmail, slotResult, initialConfigDto, sheet);
                            }

                            @Override
                            public void onError(@NonNull String reason) {
                                if (!isActivityAlive()) return;
                                reportAddTrustedError(sheet, reason);
                            }
                        }
                );
            });
        });
    }

    public void initiateConfirmClaim(@NonNull String vehicleMac) {
        ownerClaimManager.confirmClaimAndFetchConfig(vehicleMac);
    }

    public void restoreVehicles(@Nullable RestoreCallback restoreCallback) {
        if (vehicleCloudSync == null) {
            dispatchRestoreError(restoreCallback, "Cloud sync unavailable");
            return;
        }

        notifyMessage("Restoring vehicles from cloud...");

        vehicleCloudSync.restoreVehiclesForCurrentUser(
                new VehicleCloudSync.SyncCallback() {
                    @Override
                    public void onSynced(@NonNull List<VehicleWithSettingsFirestoreDto> restoredVehicles,
                                         @NonNull List<TrustedInviteFirestoreDto> restoredTrustedInvites) {
                        processRestoredVehicles(restoredVehicles, restoredTrustedInvites, restoreCallback);
                    }

                    @Override
                    public void onError(@NonNull String message) {
                        dispatchRestoreError(restoreCallback, message);
                    }
                }
        );
    }

    public void shutdown() {
        mainHandler.removeCallbacksAndMessages(null);
        bgExecutor.shutdown();
    }

    // =========================================================================
    // Cloud Restore Pipeline
    // =========================================================================

    private void processRestoredVehicles(@NonNull List<VehicleWithSettingsFirestoreDto> restoredVehicles,
                                         @NonNull List<TrustedInviteFirestoreDto> restoredTrustedInvites,
                                         @Nullable RestoreCallback restoreCallback) {
        if (restoredVehicles.isEmpty() && restoredTrustedInvites.isEmpty()) {
            dispatchRestoreSuccess(restoreCallback, Collections.emptyList());
            return;
        }

        insertRestoredVehicleInvites(restoredTrustedInvites);

        if (restoredVehicles.isEmpty() || vehicleRepository == null) {
            dispatchRestoreSuccess(restoreCallback, Collections.emptyList());
            return;
        }

        vehicleRepository.getAllTargetMacAddressesAsync(
                existingMacs -> reconcileRestoredVehicles(restoredVehicles, existingMacs, restoreCallback)
        );
    }

    private void reconcileRestoredVehicles(@NonNull List<VehicleWithSettingsFirestoreDto> restoredVehicles,
                                           @Nullable List<String> existingMacs,
                                           @Nullable RestoreCallback restoreCallback) {
        Set<String> existingMacSet = existingMacs != null
                ? new HashSet<>(existingMacs)
                : Collections.emptySet();

        Map<String, VehicleWithSettingsFirestoreDto> uniqueByMac = new LinkedHashMap<>();
        for (VehicleWithSettingsFirestoreDto item : restoredVehicles) {
            if (item == null || item.getMacAddress() == null) continue;
            String mac = VehicleCloudSync.normalizeMac(item.getMacAddress());
            if (mac.isEmpty()) continue;
            uniqueByMac.putIfAbsent(mac, item);
        }

        List<VehicleWithSettingsFirestoreDto> mergedList = new ArrayList<>(uniqueByMac.values());
        Map<String, VehicleWithSettingsFirestoreDto> newVehiclesByMac = new LinkedHashMap<>();
        List<VehicleWithSettingsFirestoreDto> existingItems = new ArrayList<>();

        for (Map.Entry<String, VehicleWithSettingsFirestoreDto> entry : uniqueByMac.entrySet()) {
            String mac = entry.getKey();
            VehicleWithSettingsFirestoreDto item = entry.getValue();
            if (existingMacSet.contains(mac)) {
                existingItems.add(item);
            } else {
                newVehiclesByMac.put(mac, item);
            }
        }

        if (newVehiclesByMac.isEmpty()) {
            syncExistingRestoredAccess(existingItems, mergedList, restoreCallback);
        } else {
            insertNewRestoredVehicles(newVehiclesByMac, existingItems, mergedList, restoreCallback);
        }
    }

    private void syncExistingRestoredAccess(@NonNull List<VehicleWithSettingsFirestoreDto> existingSlotItems,
                                            @NonNull List<VehicleWithSettingsFirestoreDto> mergedList,
                                            @Nullable RestoreCallback restoreCallback) {
        Log.i(TAG, "syncExistingRestoredAccess -> existingSlotItems List: " + existingSlotItems);
        bgExecutor.execute(() -> {
            upsertAccessItemsForMac(existingSlotItems);
            dispatchRestoreSuccess(restoreCallback, mergedList);
        });
    }

    private void upsertAccessItemsForMac(@NonNull List<VehicleWithSettingsFirestoreDto> items) {
        for (VehicleWithSettingsFirestoreDto item : items) {
            if (item == null || item.getMacAddress() == null) continue;
            String mac = VehicleCloudSync.normalizeMac(item.getMacAddress());
            String resolvedName = VehicleUtils.resolveVehicleName(item.getName());

            vehicleRepository.getVehicleByMacAsync(mac, vehicle -> {
                String vehicleId = vehicle != null ? vehicle.getId() : "";
                persistAccessDetails(
                        vehicleId,
                        mac,
                        item.getOwnerEmail(),
                        item.getSlots(),
                        () -> Log.i(TAG, "Persisted Vehicle -> " + resolvedName)
                );
            });
        }
    }

    private void insertNewRestoredVehicles(@NonNull Map<String, VehicleWithSettingsFirestoreDto> newVehiclesByMac,
                                           @NonNull List<VehicleWithSettingsFirestoreDto> existingSlotItems,
                                           @NonNull List<VehicleWithSettingsFirestoreDto> mergedList,
                                           @Nullable RestoreCallback restoreCallback) {
        if (newVehiclesByMac.isEmpty()) {
            bgExecutor.execute(() -> {
                if (!existingSlotItems.isEmpty()) {
                    upsertAccessItemsForMac(existingSlotItems);
                }
                dispatchRestoreSuccess(restoreCallback, mergedList);
            });
            return;
        }

        final AtomicInteger remaining = new AtomicInteger(newVehiclesByMac.size());
        final AtomicBoolean errorDispatched = new AtomicBoolean(false);

        if (!existingSlotItems.isEmpty()) {
            upsertAccessItemsForMac(existingSlotItems);
            Log.i(TAG, "insertNewRestoredVehicles -> existingSlotItems size=" + existingSlotItems.size());
        }

        Log.i(TAG, "insertNewRestoredVehicles -> newVehiclesByMac=" + newVehiclesByMac);
        for (Map.Entry<String, VehicleWithSettingsFirestoreDto> entry : newVehiclesByMac.entrySet()) {
            String mac = entry.getKey();
            VehicleWithSettingsFirestoreDto restoredVehicle = entry.getValue();
            String name = VehicleUtils.resolveVehicleName(restoredVehicle.getName());
            VehicleSettingsFirestoreDto settingsDto = restoredVehicle.getSettings();

            vehicleRepository.addVehicleWithSettingsAsync(
                    name,
                    mac,
                    settingsDto,
                    savedVehicleId -> {
                        try {
                            if (savedVehicleId == null) {
                                Log.e(TAG, "insertNewRestoredVehicles: failed to save vehicle mac=" + mac);
                                if (errorDispatched.compareAndSet(false, true)) {
                                    dispatchRestoreError(restoreCallback, "Failure while restoring new vehicles from cloud");
                                }
                                return;
                            }

                            VehicleEventRepository.getInstance()
                                    .emitEvent(mac, VehicleEventType.VEHICLE_ADDED);

                            Log.i(TAG, "insertNewRestoredVehicles -> savedVehicleId: " + savedVehicleId);
                            persistAccessDetails(
                                    savedVehicleId,
                                    mac,
                                    restoredVehicle.getOwnerEmail(),
                                    restoredVehicle.getSlots(),
                                    null
                            );
                        } finally {
                            if (remaining.decrementAndGet() == 0 && !errorDispatched.get()) {
                                dispatchRestoreSuccess(restoreCallback, mergedList);
                            }
                        }
                    }
            );
        }
    }

    private void insertRestoredVehicleInvites(@NonNull List<TrustedInviteFirestoreDto> trustedInvites) {
        if (trustedInvites.isEmpty() || trustedInviteRepository == null) {
            return;
        }

        List<TrustedInviteEntity> toUpsert = new ArrayList<>();
        Set<String> seenInviteIds = new HashSet<>();

        for (TrustedInviteFirestoreDto invite : trustedInvites) {
            if (invite == null) continue;

            String inviteId = invite.inviteId();
            if (inviteId.isEmpty()) {
                Log.w(TAG, "insertRestoredVehicleInvites: skipping invite with blank inviteId");
                continue;
            }
            if (!seenInviteIds.add(inviteId)) {
                Log.d(TAG, "insertRestoredVehicleInvites: skipping duplicate inviteId " + inviteId);
                continue;
            }

            String normalizedMac = VehicleCloudSync.normalizeMac(invite.macAddress());
            if (normalizedMac.isEmpty()) {
                Log.w(TAG, "insertRestoredVehicleInvites: skipping invite with blank MAC, id=" + inviteId);
                continue;
            }

            toUpsert.add(TrustedInviteEntity.fromDto(invite));
        }

        if (toUpsert.isEmpty()) {
            return;
        }

        for (TrustedInviteEntity entity : toUpsert) {
            Runnable onDone = null;
            trustedInviteRepository.upsertInvite(entity, onDone);
            Log.d(TAG, "insertRestoredVehicleInvites: upserting invite id=" + entity.inviteId
                    + ", mac=" + entity.macAddress + ", slot=" + entity.slotId + ", role=" + entity.role);
        }
    }

    private void dispatchRestoreSuccess(@Nullable RestoreCallback restoreCallback,
                                        @NonNull List<VehicleWithSettingsFirestoreDto> vehicles) {
        mainHandler.post(() -> {
            if (isActivityAlive() && restoreCallback != null) {
                restoreCallback.onRestored(vehicles.size());
            }
        });
    }

    private void dispatchRestoreError(@Nullable RestoreCallback restoreCallback,
                                      @NonNull String message) {
        mainHandler.post(() -> {
            if (isActivityAlive() && restoreCallback != null) {
                restoreCallback.onError(message);
            }
        });
    }

    // =========================================================================
    // Persistence & Cloud Sync
    // =========================================================================

    private void saveVehicleAfterClaim(@NonNull String name,
                                       @NonNull String mac,
                                       @NonNull ProvisionedSlotResult slotResult,
                                       @NonNull String currentUserEmail,
                                       @NonNull String ownerEmail,
                                       @NonNull AuthRole authRole,
                                       @Nullable VehicleInitialConfigDto initialConfigDto) {
        if (vehicleRepository == null) {
            notifyMessage("Auth successful, but repository unavailable");
            return;
        }

        vehicleRepository.addVehicleWithSettingsAsync(
                name,
                mac,
                initialConfigDto,
                newVehicleId -> {
                    if (newVehicleId == null) {
                        if (isActivityAlive()) {
                            notifyMessage("Auth successful, but failed to save vehicle");
                        }
                        return;
                    }

                    VehicleEventRepository.getInstance()
                            .emitEvent(mac, VehicleEventType.VEHICLE_ADDED);

                    bgExecutor.execute(() -> {
                        persistClaimedVehicleAccess(newVehicleId, slotResult, currentUserEmail, ownerEmail, authRole);
                    });
                }
        );
    }

    private void persistClaimedVehicleAccess(@NonNull String vehicleId,
                                             @NonNull ProvisionedSlotResult slotResult,
                                             @NonNull String currentUserEmail,
                                             @NonNull String ownerEmail,
                                             @NonNull AuthRole authRole) {
        if (vehicleRepository == null) {
            Log.w(TAG, "persistClaimedVehicle: aborting - vehicleRepository is null");
            return;
        }

        Vehicle vehicle = vehicleRepository.getVehicleById(vehicleId);
        VehicleSettings vehicleSettings = vehicleRepository.getSettingsForVehicle(vehicleId);
        if (vehicle == null || vehicleSettings == null) {
            Log.w(TAG, "persistClaimedVehicle: vehicle not found for id=" + vehicleId);
            return;
        }

        if (currentUserEmail.isEmpty()) {
            Log.w(TAG, "persistClaimedVehicle: no active account email found");
            return;
        }

        if (trustedUserStore != null) {
            boolean saved = trustedUserStore.saveTrustedSecret(
                    vehicle.getId(),
                    vehicle.getMacAddress(),
                    currentUserEmail,
                    slotResult.getSlotId(),
                    slotResult.getRole(),
                    slotResult.getSecretHex()
            );
            Log.d(TAG, "persistClaimedVehicle: saveTrustedSecret -> saved=" + saved);
        }

        if (vehicleCloudSync != null) {
            vehicleCloudSync.pushVehicle(
                    vehicle,
                    vehicleSettings,
                    currentUserEmail,
                    slotResult,
                    authRole,
                    new VehicleCloudSync.ActionCallback() {
                        @Override
                        public void onSuccess() {
                            Log.d(TAG, "persistClaimedVehicle: pushVehicle succeeded for mac="
                                    + vehicle.getMacAddress());
                        }

                        @Override
                        public void onError(@NonNull String message) {
                            Log.e(TAG, "persistClaimedVehicle: pushVehicle failed for mac="
                                    + vehicle.getMacAddress() + " -> " + message);
                        }
                    }
            );
        }

        AccessSlot accessSlot = new AccessSlot(currentUserEmail, authRole, slotResult.getSecretHex(), slotResult.getSlotId(), System.currentTimeMillis());
        VehicleWithAccessSlots dto = new VehicleWithAccessSlots(vehicle.getName(), vehicle.getMacAddress(), ownerEmail, Collections.singletonList(accessSlot));
        persistAccountAndVehicleAccessDetails(vehicleId, dto, () -> Log.i(TAG, "persistClaimedVehicle -> Completed Account and Vehicle Access persistence"));
    }

    private void processTrustedInvite(@NonNull Vehicle vehicle, @NonNull String mac, @NonNull String vehicleName,
                                      @NonNull String ownerEmail, @NonNull String friendEmail, @NonNull ProvisionedSlotResult slotResult,
                                      @Nullable VehicleInitialConfigDto initialConfigDto, @Nullable AddTrustedUserBottomSheet sheet) {
        if (vehicleCloudSync == null) {
            reportAddTrustedError(sheet, "Cloud sync unavailable");
            return;
        }

        vehicleCloudSync.createTrustedInvite(
                vehicle.getId(),
                mac,
                vehicleName,
                ownerEmail,
                friendEmail,
                slotResult,
                initialConfigDto,
                new VehicleCloudSync.InviteActionCallback() {
                    @Override
                    public void onSuccess(@NonNull TrustedInviteFirestoreDto trustedInvite) {
                        Runnable onPersisted = () -> mainHandler.post(() -> {
                            if (!isActivityAlive()) return;
                            if (sheet != null && sheet.isAdded()) {
                                sheet.dismiss();
                            }
                            notifyMessage("Trusted invite created for " + friendEmail);
                            callback.onVehicleAdded(vehicle.getId(), null);
                        });

                        // This is not a restore vehicle workflow, just used the class
                        AccessSlot accessSlot = new AccessSlot(
                                friendEmail, AuthRole.TRUSTED, slotResult.getSecretHex(),
                                slotResult.getSlotId(), System.currentTimeMillis()
                        );
                        VehicleWithAccessSlots dto = new VehicleWithAccessSlots(
                                vehicle.getName(), vehicle.getMacAddress(),
                                ownerEmail, Collections.singletonList(accessSlot)
                        );

                        trustedInviteRepository.upsertInvite(TrustedInviteEntity.fromDto(trustedInvite), null);
                        persistAccountAndVehicleAccessDetails(vehicle.getId(), dto, onPersisted);
                    }

                    @Override
                    public void onError(@NonNull String message) {
                        if (!isActivityAlive()) return;
                        reportAddTrustedError(sheet, "Firestore error: " + message);
                    }
                }
        );
    }

    private void persistAccountAndVehicleAccessDetails(@NonNull String vehicleId,
                                                       @NonNull VehicleWithAccessSlots vehicle,
                                                       @Nullable Runnable onPersisted) {
        persistAccessDetails(vehicleId, vehicle.mac(), vehicle.ownerEmail(), vehicle.slots(), onPersisted);
    }

    private void persistAccessDetails(@NonNull String vehicleId,
                                      @Nullable String mac,
                                      @Nullable String ownerEmail,
                                      @Nullable List<AccessSlot> slots,
                                      @Nullable Runnable onPersisted) {
        String currentLoggedInUserEmail = loggedInUserEmailSupplier.get();
        String normalizedMac = mac != null ? VehicleCloudSync.normalizeMac(mac) : "";
        if (accountAccessRepository == null || vehicleAccessRepository == null
                || currentLoggedInUserEmail == null || normalizedMac.isEmpty()) {
            if (onPersisted != null) {
                Log.w(TAG, "persistAccessDetails: missing details for mac=" + normalizedMac);
                onPersisted.run();
            }
            return;
        }

        if (vehicleId.trim().isEmpty()) {
            Log.w(TAG, "persistAccessDetails: empty vehicleId for mac=" + normalizedMac);
            if (onPersisted != null) {
                onPersisted.run();
            }
            return;
        }

        if (slots == null || slots.isEmpty()) {
            if (onPersisted != null) {
                onPersisted.run();
            }
            return;
        }

        AtomicInteger pendingSlots = new AtomicInteger(slots.size());
        Runnable onSlotFinished = () -> {
            if (pendingSlots.decrementAndGet() == 0 && onPersisted != null) {
                onPersisted.run();
            }
        };

        for (AccessSlot accessSlot : slots) {
            if (accessSlot == null) {
                onSlotFinished.run();
                continue;
            }
            upsertAccountAndVehicleAccess(
                    vehicleId.trim(),
                    accessSlot,
                    normalizedMac,
                    ownerEmail,
                    currentLoggedInUserEmail,
                    onSlotFinished
            );
        }
    }

    private void upsertAccountAndVehicleAccess(@NonNull String vehicleId,
                                               @NonNull AccessSlot accessSlot,
                                               @NonNull String mac,
                                               @Nullable String ownerEmail,
                                               @NonNull String currentLoggedInUserEmail,
                                               @Nullable Runnable onDone) {
        long now = System.currentTimeMillis();
        String userEmail = WirelessStartFirestoreHelper.normalizeEmail(accessSlot.userEmail());
        if (userEmail.isEmpty()) {
            Log.w(TAG, "upsertAccountAndVehicleAccess: blank userEmail for mac=" + mac);
            if (onDone != null) {
                mainHandler.post(onDone);
            }
            return;
        }

        AuthRole authRole = accessSlot.role();
        int slotId = accessSlot.slotId();
        String hmacSecret = accessSlot.secretHex();

        Runnable upsertVehicleAccessOnly = () -> {
            VehicleAccessEntity accessEntity = new VehicleAccessEntity(
                    vehicleId,
                    userEmail,
                    AccountUtils.getSubtitle(authRole, slotId),
                    slotId,
                    null,
                    null,
                    now,
                    ownerEmail,
                    authRole.getLabel()
            );
            Log.i(TAG, "upsertAccountAndVehicleAccess -> accessEntity for [" + mac + "], details=" + accessEntity);
            vehicleAccessRepository.upsertAll(
                    Collections.singletonList(accessEntity),
                    () -> {
                        if (trustedUserStore != null) {
                            trustedUserStore.saveTrustedSecret(
                                    vehicleId, mac, userEmail, slotId, authRole.getCode(), hmacSecret
                            );
                        }
                        if (onDone != null) {
                            onDone.run();
                        }
                    }
            );
        };

        accountAccessRepository.getByEmailAsync(userEmail, existingAccount -> {
            if (existingAccount == null) {
                AuthRole roleForAccount = userEmail.equals(currentLoggedInUserEmail) ? AuthRole.OWNER : null;
                AccountAccessEntity accountAccessEntity = new AccountAccessEntity(
                        userEmail,
                        AccountAccessEntity.deriveNameFromEmail(userEmail),
                        roleForAccount,
                        now
                );
                accountAccessRepository.upsert(accountAccessEntity, upsertVehicleAccessOnly);
            } else {
                upsertVehicleAccessOnly.run();
            }
        });
    }

    private void reportAddTrustedError(@Nullable AddTrustedUserBottomSheet sheet, @NonNull String message) {
        if (!isActivityAlive()) return;
        mainHandler.post(() -> {
            if (!isActivityAlive()) return;
            if (sheet != null && sheet.isAdded()) {
                sheet.showError(message);
            } else {
                notifyMessage(message);
            }
        });
    }

    private void notifyMessage(@NonNull String message) {
        if (isActivityAlive()) {
            callback.onStatusMessage(message);
        }
    }

    private boolean isActivityAlive() {
        return !activity.isFinishing() && !activity.isDestroyed();
    }

    public void processAcceptInvite(@NonNull VehicleAccessListItemProjection vehicleItem) {
        processInvite(
                vehicleItem,
                "Accepted invite for ",
                inviteEntity -> {
                    ProvisionedSlotResult slot = new ProvisionedSlotResult(
                            inviteEntity.slotId,
                            AuthRole.fromString(inviteEntity.role).getCode(),
                            ProvisionedSlotResult.decodeHexOrUtf8(inviteEntity.secretHex)
                    );
                    saveVehicleAfterClaim(inviteEntity.vehicleName, inviteEntity.macAddress, slot,
                            inviteEntity.friendEmail, inviteEntity.ownerEmail, AuthRole.TRUSTED,
                            inviteEntity.initialConfig
                    );
                }
        );
    }

    public void processDeclineInvite(@NonNull VehicleAccessListItemProjection vehicleItem) {
        processInvite(vehicleItem, "Declined invite for ", null);
    }

    private void processInvite(
            @NonNull VehicleAccessListItemProjection vehicleItem,
            @NonNull String successMessagePrefix,
            @Nullable Consumer<TrustedInviteEntity> beforeDeleteAction
    ) {
        if (vehicleItem.inviteId() == null) {
            return;
        }

        trustedInviteRepository.getByInviteId(vehicleItem.inviteId(), inviteEntity -> {
            if (inviteEntity == null) {
                notifyMessage("Invite not found");
                return;
            }

            if (beforeDeleteAction != null) beforeDeleteAction.accept(inviteEntity);

            vehicleCloudSync.deleteTrustedInvite(inviteEntity.toDto(), new VehicleCloudSync.ActionCallback() {
                @Override
                public void onSuccess() {
                    if (!isActivityAlive()) return;
                    trustedInviteRepository.deleteInviteById(vehicleItem.inviteId(), () ->
                            mainHandler.post(() -> notifyMessage(successMessagePrefix + inviteEntity.vehicleName)));
                }

                @Override
                public void onError(@NonNull String message) {
                    if (!isActivityAlive()) return;
                    notifyMessage(message);
                }
            });
        });
    }
}