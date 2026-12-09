package in.kvapps.wirelessstart.helper;

import android.bluetooth.BluetoothAdapter;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Log;
import android.widget.EditText;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import in.kvapps.wirelessstart.R;
import in.kvapps.wirelessstart.ble.ConfigScanHelper;
import in.kvapps.wirelessstart.ble.security.OwnerClaimCallback;
import in.kvapps.wirelessstart.ble.security.OwnerClaimManager;
import in.kvapps.wirelessstart.ble.security.ProvisionedSlotResult;
import in.kvapps.wirelessstart.ble.security.TrustedUserProvisionCallback;
import in.kvapps.wirelessstart.ble.security.TrustedUserProvisionManager;
import in.kvapps.wirelessstart.ble.security.TrustedUserStore;
import in.kvapps.wirelessstart.dto.RestoredVehicle;
import in.kvapps.wirelessstart.dto.TrustedInvite;
import in.kvapps.wirelessstart.enums.AuthRole;
import in.kvapps.wirelessstart.model.AccountAccessEntity;
import in.kvapps.wirelessstart.model.TrustedInviteEntity;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleAccessEntity;
import in.kvapps.wirelessstart.model.VehicleAccessListItemProjection;
import in.kvapps.wirelessstart.repository.AccountAccessRepository;
import in.kvapps.wirelessstart.repository.TrustedInviteRepository;
import in.kvapps.wirelessstart.repository.VehicleAccessRepository;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.util.VehicleCloudSync;

public class VehicleOnboardingHelper {

    private static final String TAG = "VehicleOnboardingHelper";
    public static final int START_SLIDER_DEFAULT_VALUE = 1000;
    public static final int STOP_SLIDER_DEFAULT_VALUE = 3000;
    private static final String DEFAULT_VEHICLE_NAME = "CarKeyless";

    public interface Callback {
        void onStatusMessage(@NonNull String message);

        void onVehicleAdded(@NonNull String newVehicleId,
                            @Nullable ScanVehiclesBottomSheet sheet);
    }

    public interface RestoreCallback {
        void onRestored(@NonNull List<RestoredVehicle> restoredVehicles);

        void onError(@NonNull String message);
    }

    private final AppCompatActivity activity;
    private final Callback callback;
    @Nullable private final VehicleRepository vehicleRepository;
    @Nullable private final AccountAccessRepository accountAccessRepository;
    @Nullable private final VehicleAccessRepository vehicleAccessRepository;
    @Nullable private final TrustedUserStore trustedUserStore;
    @Nullable private final VehicleCloudSync vehicleCloudSync;
    @Nullable private final ConfigScanHelper configScanHelper;
    @Nullable private final FirebaseAuth firebaseAuth;
    @Nullable private final OwnerClaimManager ownerClaimManager;
    @Nullable private final TrustedUserProvisionManager trustedUserProvisionManager;
    @Nullable private final TrustedInviteRepository trustedInviteRepository;

    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());


    public VehicleOnboardingHelper(@NonNull AppCompatActivity activity,
                                   @NonNull Callback callback,
                                   @Nullable VehicleRepository vehicleRepository,
                                   @Nullable AccountAccessRepository accountAccessRepository,
                                   @Nullable VehicleAccessRepository vehicleAccessRepository,
                                   @Nullable TrustedUserStore trustedUserStore,
                                   @Nullable VehicleCloudSync vehicleCloudSync,
                                   @Nullable ConfigScanHelper configScanHelper,
                                   @Nullable FirebaseAuth firebaseAuth,
                                   @Nullable OwnerClaimManager ownerClaimManager,
                                   @Nullable TrustedUserProvisionManager trustedUserProvisionManager,
                                   @Nullable TrustedInviteRepository trustedInviteRepository) {
        this.activity = activity;
        this.callback = callback;
        this.vehicleRepository = vehicleRepository;
        this.accountAccessRepository = accountAccessRepository;
        this.vehicleAccessRepository = vehicleAccessRepository;
        this.trustedUserStore = trustedUserStore;
        this.vehicleCloudSync = vehicleCloudSync;
        this.configScanHelper = configScanHelper;
        this.firebaseAuth = firebaseAuth;
        this.ownerClaimManager = ownerClaimManager;
        this.trustedUserProvisionManager = trustedUserProvisionManager;
        this.trustedInviteRepository = trustedInviteRepository;
    }

    // =========================================================================
    // Public Onboarding & Restore API
    // =========================================================================

    public void connectAndClaimOwner(@NonNull String rawName,
                                     @NonNull String rawMac,
                                     @Nullable ScanVehiclesBottomSheet sheet) {
        if (ownerClaimManager == null) {
            notifyMessage("Auth failed: ownerClaimManager unavailable");
            return;
        }

        String name = resolveVehicleName(rawName);
        String mac = VehicleCloudSync.normalizeMac(rawMac);

        ownerClaimManager.claimOwnerOverBle(mac, new OwnerClaimCallback() {
            @Override
            public void onClaimed(@NonNull ProvisionedSlotResult slotResult) {
                if (!isActivityAlive()) return;
                notifyMessage("Auth successful (Slot " + slotResult.getSlotId() + ")");
                saveVehicleAfterClaim(name, mac, slotResult, AuthRole.OWNER);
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
            if (vehicle == null || vehicle.getMacAddress() == null || vehicle.getMacAddress().trim().isEmpty()) {
                mainHandler.post(() -> reportAddTrustedError(sheet, "Selected vehicle not found"));
                return;
            }

            String mac = VehicleCloudSync.normalizeMac(vehicle.getMacAddress());
            String vehicleName = resolveVehicleName(vehicle.getName());
            String ownerEmail = resolveActiveOwnerEmail();

            mainHandler.post(() -> {
                if (!isActivityAlive()) return;

                trustedUserProvisionManager.provisionTrustedSlotOverBle(
                        mac,
                        new TrustedUserProvisionCallback() {
                            @Override
                            public void onProvisioned(@NonNull ProvisionedSlotResult slotResult) {
                                if (!isActivityAlive()) return;
//                                notifyMessage("Trusted slot " + slotResult.getSlotId()
//                                        + " allocated. Sending invite to " + friendEmail + "...");
                                persistTrustedInvite(vehicle, mac, vehicleName, ownerEmail, friendEmail, slotResult, sheet);
                            }

                            @Override
                            public void onError(@NonNull String reason) {
                                if (!isActivityAlive()) return;
                                reportAddTrustedError(sheet, "Error: " + reason);
                            }
                        }
                );
            });
        });
    }

    public void showManualVehicleDialog(@Nullable ScanVehiclesBottomSheet sheet) {
        if (!isActivityAlive()) return;

        if (configScanHelper != null) {
            configScanHelper.stopBleScan();
        }

        EditText edtName = new EditText(activity);
        edtName.setHint("Vehicle Name");
        edtName.setInputType(InputType.TYPE_CLASS_TEXT);

        EditText edtMac = new EditText(activity);
        edtMac.setHint("MAC (e.g. AA:BB:CC:DD:EE:FF)");
        edtMac.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);

        AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle("Enter Vehicle Manually")
                .setView(buildManualVehicleInputs(edtName, edtMac))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Connect & Claim", null)
                .show();

        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setTextColor(ContextCompat.getColor(activity, R.color.accent_blue));
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
                .setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = edtName.getText() != null ? edtName.getText().toString().trim() : "";
            String rawMac = edtMac.getText() != null ? edtMac.getText().toString().trim() : "";

            if (!BluetoothAdapter.checkBluetoothAddress(rawMac.toUpperCase(Locale.ROOT))) {
                edtMac.setError("Invalid MAC address format");
                return;
            }

            edtMac.setError(null);
            dialog.dismiss();
            connectAndClaimOwner(name, rawMac, sheet);
        });
    }

    public void restoreVehicles(@Nullable RestoreCallback restoreCallback) {
        if (vehicleCloudSync == null) {
            dispatchRestoreError(restoreCallback, "Cloud sync unavailable");
            return;
        }

        notifyMessage("Restoring vehicles from cloud...");

        vehicleCloudSync.restoreVehiclesForCurrentUser(
                trustedUserStore,
                new VehicleCloudSync.SyncCallback() {
                    @Override
                    public void onSynced(@NonNull List<RestoredVehicle> restoredVehicles, @NonNull List<TrustedInvite> restoredTrustedInvites) {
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

    private void processRestoredVehicles(@NonNull List<RestoredVehicle> restoredVehicles,
                                         @NonNull List<TrustedInvite> restoredTrustedInvites,
                                         @Nullable RestoreCallback restoreCallback) {
        if (restoredVehicles.isEmpty() && restoredTrustedInvites.isEmpty()) {
            dispatchRestoreSuccess(restoreCallback, restoredVehicles);
            return;
        }

        insertRestoredVehicleInvites(restoredTrustedInvites);

        if (restoredVehicles.isEmpty() || vehicleRepository == null) {
            dispatchRestoreSuccess(restoreCallback, restoredVehicles);
            return;
        }

        vehicleRepository.getAllActiveTargetMacAddressesAsync(existingMacs -> {
            Set<String> seenMacs = new HashSet<>();
            if (existingMacs != null) {
                for (String existingMac : existingMacs) {
                    String normalized = VehicleCloudSync.normalizeMac(existingMac);
                    if (!normalized.isEmpty()) {
                        seenMacs.add(normalized);
                    }
                }
            }

            List<RestoredVehicle> mergedList = new ArrayList<>();
            List<RestoredVehicle> newVehiclesToInsert = new ArrayList<>();

            for (RestoredVehicle item : restoredVehicles) {
                if (item == null) continue;
                String mac = VehicleCloudSync.normalizeMac(item.mac());
                if (mac.isEmpty()) continue;

                if (seenMacs.contains(mac)) {
                    Log.d(TAG, "processRestoredVehicles: skipping duplicate MAC " + mac);
                    mergedList.add(item);
                } else {
                    seenMacs.add(mac);
                    newVehiclesToInsert.add(item);
                }
            }

            if (newVehiclesToInsert.isEmpty()) {
                syncExistingRestoredAccess(mergedList, restoreCallback);
            } else {
                insertNewRestoredVehicles(newVehiclesToInsert, mergedList, restoreCallback);
            }
        });
    }

    private void syncExistingRestoredAccess(@NonNull List<RestoredVehicle> existingVehicles,
                                            @Nullable RestoreCallback restoreCallback) {
        bgExecutor.execute(() -> {
            String ownerEmail = resolveActiveOwnerEmail();
            if (!ownerEmail.isEmpty()) {
                for (RestoredVehicle item : existingVehicles) {
                    String mac = VehicleCloudSync.normalizeMac(item.mac());
                    Vehicle dbVehicle = vehicleRepository.getVehicleByMac(mac);
                    if (dbVehicle != null) {
                        upsertAccessEntry(dbVehicle, ownerEmail, item.slotId(), item.authRole());
                    }
                }
            }
            dispatchRestoreSuccess(restoreCallback, existingVehicles);
        });
    }

    private void insertNewRestoredVehicles(@NonNull List<RestoredVehicle> toInsert,
                                           @NonNull List<RestoredVehicle> mergedList,
                                           @Nullable RestoreCallback restoreCallback) {
        final AtomicInteger remaining = new AtomicInteger(toInsert.size());

        for (RestoredVehicle item : toInsert) {
            String name = resolveVehicleName(item.name());
            String mac = VehicleCloudSync.normalizeMac(item.mac());

            vehicleRepository.addVehicleWithSettingsAsync(
                    name,
                    mac,
                    START_SLIDER_DEFAULT_VALUE,
                    STOP_SLIDER_DEFAULT_VALUE,
                    savedVehicleId -> bgExecutor.execute(() -> {
                        if (savedVehicleId != null) {
                            Vehicle savedVehicle = vehicleRepository.getVehicleById(savedVehicleId);
                            if (savedVehicle != null) {
                                synchronized (mergedList) {
                                    mergedList.add(item);
                                }
                                String ownerEmail = resolveActiveOwnerEmail();
                                if (!ownerEmail.isEmpty()) {
                                    upsertAccessEntry(savedVehicle, ownerEmail, item.slotId(), item.authRole());
                                }
                            }
                        }

                        if (remaining.decrementAndGet() == 0) {
                            dispatchRestoreSuccess(restoreCallback, mergedList);
                        }
                    })
            );
        }
    }

    private void insertRestoredVehicleInvites(@NonNull List<TrustedInvite> trustedInvites) {
        if (trustedInvites.isEmpty() || trustedInviteRepository == null) {
            return;
        }

        List<TrustedInviteEntity> toUpsert = new ArrayList<>();
        Set<String> seenInviteIds = new HashSet<>();

        for (TrustedInvite invite : trustedInvites) {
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

        final AtomicInteger remaining = new AtomicInteger(toUpsert.size());
        for (TrustedInviteEntity entity : toUpsert) {
            trustedInviteRepository.upsertInvite(entity, () -> {
                if (remaining.decrementAndGet() == 0) {
//                    notifyMessage("trustedInvites add into local db completed");
                }
            });
            Log.d(TAG, "insertRestoredVehicleInvites: upserting invite id=" + entity.inviteId
                    + ", mac=" + entity.macAddress + ", slot=" + entity.slotId + ", role=" + entity.role);
        }
    }

    private void dispatchRestoreSuccess(@Nullable RestoreCallback restoreCallback,
                                        @NonNull List<RestoredVehicle> vehicles) {
        mainHandler.post(() -> {
            if (isActivityAlive() && restoreCallback != null) {
                restoreCallback.onRestored(vehicles);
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
                                       @NonNull AuthRole authRole) {
        if (vehicleRepository == null) {
            notifyMessage("Auth successful, but repository unavailable");
            return;
        }

        vehicleRepository.addVehicleWithSettingsAsync(
                name,
                mac,
                START_SLIDER_DEFAULT_VALUE,
                STOP_SLIDER_DEFAULT_VALUE,
                newVehicleId -> {
                    if (newVehicleId == null) {
                        if (isActivityAlive()) {
                            notifyMessage("Auth successful, but failed to save vehicle");
                        }
                        return;
                    }

                    bgExecutor.execute(() -> {
                        persistClaimedVehicle(newVehicleId, slotResult, authRole);
                    });
                }
        );
    }

    private void persistClaimedVehicle(@NonNull String vehicleId,
                                       @NonNull ProvisionedSlotResult slotResult,
                                       @NonNull AuthRole authRole) {
        if (vehicleRepository == null) {
            Log.w(TAG, "persistClaimedVehicle: aborting - vehicleRepository is null");
            return;
        }

        Vehicle vehicle = vehicleRepository.getVehicleById(vehicleId);
        if (vehicle == null) {
            Log.w(TAG, "persistClaimedVehicle: vehicle not found for id=" + vehicleId);
            return;
        }

        String ownerEmail = resolveActiveOwnerEmail();
        if (ownerEmail.isEmpty()) {
            Log.w(TAG, "persistClaimedVehicle: no active account email found");
            return;
        }

        String authUid = getCurrentAuthUid();
        Log.d(TAG, "persistClaimedVehicle: vehicleId=" + vehicle.getId()
                + ", mac=" + vehicle.getMacAddress()
                + ", slotId=" + slotResult.getSlotId()
                + ", authUid=" + authUid);

        if (trustedUserStore != null) {
            boolean saved = trustedUserStore.saveTrustedSecret(
                    vehicle.getId(),
                    vehicle.getMacAddress(),
                    ownerEmail,
                    slotResult.getSlotId(),
                    slotResult.getRole(),
                    slotResult.getSecretHex()
            );
            Log.d(TAG, "persistClaimedVehicle: saveTrustedSecret -> saved=" + saved);
        }

        if (vehicleCloudSync != null) {
            vehicleCloudSync.pushVehicle(
                    vehicle,
                    ownerEmail,
                    slotResult.getSlotId(),
                    authRole,
                    slotResult.getSecretHex(),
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

        if (vehicleAccessRepository != null) {
            String subtitlePrefix = AuthRole.OWNER == authRole ? "Owner Access • Slot " : "Trusted Access • Slot ";
            VehicleAccessEntity entity = new VehicleAccessEntity(
                    vehicle.getId(),
                    ownerEmail,
                    subtitlePrefix + slotResult.getSlotId(),
                    slotResult.getSlotId(),
                    authRole.name(),
                    null,
                    System.currentTimeMillis()
            );
            vehicleAccessRepository.upsertAll(Collections.singletonList(entity));
        }
    }

    private void persistTrustedInvite(@NonNull Vehicle vehicle,
                                      @NonNull String mac,
                                      @NonNull String vehicleName,
                                      @NonNull String ownerEmail,
                                      @NonNull String friendEmail,
                                      @NonNull ProvisionedSlotResult slotResult,
                                      @Nullable AddTrustedUserBottomSheet sheet) {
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
                slotResult.getSlotId(),
                slotResult.getSecretHex(),
                new VehicleCloudSync.ActionCallback() {
                    @Override
                    public void onSuccess() {
                        bgExecutor.execute(() -> {
                            if (vehicleAccessRepository != null && accountAccessRepository != null) {
                                long now = System.currentTimeMillis();

                                String displayName = WirelessStartFirestoreHelper.deriveNameFromEmail(friendEmail);
                                AccountAccessEntity friendAccount = new AccountAccessEntity(
                                        friendEmail,
                                        displayName,
                                        now
                                );
                                accountAccessRepository.upsert(friendAccount, () -> {
                                    VehicleAccessEntity inviteEntity = new VehicleAccessEntity(
                                            vehicle.getId(),
                                            friendEmail,
                                            "Invited Trusted User • Slot " + slotResult.getSlotId(),
                                            slotResult.getSlotId(),
                                            "INVITED",
                                            null,
                                            now
                                    );
                                    vehicleAccessRepository.upsertAll(Collections.singletonList(inviteEntity));
                                });
                            }

                            mainHandler.post(() -> {
                                if (!isActivityAlive()) return;
                                if (sheet != null && sheet.isAdded()) {
                                    sheet.dismiss();
                                }
                                notifyMessage("Trusted invite created for " + friendEmail);
                                callback.onVehicleAdded(vehicle.getId(), null);
                            });
                        });
                    }

                    @Override
                    public void onError(@NonNull String message) {
                        if (!isActivityAlive()) return;
                        reportAddTrustedError(sheet, "Firestore error: " + message);
                    }
                }
        );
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

    private void upsertAccessEntry(@NonNull Vehicle vehicle,
                                   @NonNull String ownerEmail,
                                   int slotId,
                                   @NonNull AuthRole authRole) {
        if (vehicleAccessRepository == null) return;

        String roleLabel = authRole.getRoleLabel();
        String description = slotId > 0
                ? roleLabel + " • Slot " + slotId
                : "Restored " + roleLabel;

        VehicleAccessEntity entity = new VehicleAccessEntity(
                vehicle.getId(),
                ownerEmail,
                description,
                slotId,
                authRole.name(),
                null,
                System.currentTimeMillis()
        );
        vehicleAccessRepository.upsertAll(Collections.singletonList(entity));
    }

    // =========================================================================
    // Dialogs & Small Helpers
    // =========================================================================

    private LinearLayout buildManualVehicleInputs(@NonNull EditText edtName, @NonNull EditText edtMac) {
        int pad = Math.round(16 * activity.getResources().getDisplayMetrics().density);

        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, pad / 2, pad, 0);
        container.addView(edtName);

        LinearLayout.LayoutParams macParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        macParams.topMargin = pad / 2;
        container.addView(edtMac, macParams);

        return container;
    }

    @NonNull
    private String resolveVehicleName(@Nullable String rawName) {
        if (rawName == null) return DEFAULT_VEHICLE_NAME;
        String trimmed = rawName.trim();
        return trimmed.isEmpty() ? DEFAULT_VEHICLE_NAME : trimmed;
    }

    @NonNull
    private String resolveActiveOwnerEmail() {
        if (accountAccessRepository == null) return "";
        AccountAccessEntity activeAccount = accountAccessRepository.getOwnerAccount();
        if (activeAccount == null || activeAccount.getEmail() == null) return "";
        return activeAccount.getEmail().trim().toLowerCase(Locale.ROOT);
    }

    @Nullable
    private String getCurrentAuthUid() {
        FirebaseAuth auth = firebaseAuth != null ? firebaseAuth : FirebaseAuth.getInstance();
        FirebaseUser currentUser = auth.getCurrentUser();
        return currentUser != null ? currentUser.getUid() : null;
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
        String inviteId = vehicleItem.inviteId();
        if (inviteId == null || inviteId.trim().isEmpty()) {
            notifyMessage("Missing invite ID");
            return;
        }

        trustedInviteRepository.getByInviteId(inviteId.trim(), inviteEntity -> {
            if (inviteEntity == null) {
                notifyMessage("Invite not found");
                return;
            }

            // 1. Update status in Room DB
            inviteEntity.status = "ACCEPTED"; // or inviteEntity.setStatus("ACCEPTED")
            trustedInviteRepository.upsertInvite(inviteEntity, () -> {
                // 2. Create the Vehicle, VehicleAccess, save TrustStore entry.
                ProvisionedSlotResult slot = new ProvisionedSlotResult(
                        inviteEntity.slotId,
                        AuthRole.fromString(inviteEntity.role).getCode(),
                        inviteEntity.secretHex.getBytes()
                );
                saveVehicleAfterClaim(
                        inviteEntity.vehicleName,
                        inviteEntity.macAddress,
                        slot,
                        AuthRole.TRUSTED
                );

                // 3. Delete Firestore entry via VehicleCloudSync
                vehicleCloudSync.deleteTrustedInvite(inviteEntity.toDto(), new VehicleCloudSync.ActionCallback() {
                    @Override
                    public void onSuccess() {
                        if (!isActivityAlive()) return;
                        notifyMessage("Declined invite for " + inviteEntity.vehicleName);
                    }

                    @Override
                    public void onError(@NonNull String message) {
                        if (!isActivityAlive()) return;
                        notifyMessage(message);
                    }
                });
            });
        });
    }

    public void processDeclineInvite(@NonNull VehicleAccessListItemProjection vehicleItem) {
        String inviteId = vehicleItem.inviteId();
        if (inviteId == null || inviteId.trim().isEmpty()) {
            notifyMessage("Missing invite ID");
            return;
        }

        trustedInviteRepository.getByInviteId(inviteId.trim(), inviteEntity -> {
            if (inviteEntity == null) {
                notifyMessage("Invite not found");
                return;
            }

            // 1. Delete Firestore entry via VehicleCloudSync
            vehicleCloudSync.deleteTrustedInvite(inviteEntity.toDto(), new VehicleCloudSync.ActionCallback() {
                @Override
                public void onSuccess() {
                    if (!isActivityAlive()) return;
                    // 2. Delete local RoomDB entry
                    trustedInviteRepository.deleteInviteById(inviteId, () -> notifyMessage("Declined invite for " + inviteEntity.vehicleName));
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