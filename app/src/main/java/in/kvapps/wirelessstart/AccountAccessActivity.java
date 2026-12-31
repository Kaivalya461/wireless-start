package in.kvapps.wirelessstart;

import static in.kvapps.wirelessstart.enums.VehicleEventType.POWER_RELAY_STATE_EVENT;
import static in.kvapps.wirelessstart.enums.VehicleEventType.VEHICLE_DISABLED;
import static in.kvapps.wirelessstart.enums.VehicleEventType.VEHICLE_ENABLED;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.inject.Inject;

import dagger.hilt.android.AndroidEntryPoint;
import in.kvapps.wirelessstart.adapter.AccountAccessAdapter;
import in.kvapps.wirelessstart.ble.BackgroundVehicleEventManager;
import in.kvapps.wirelessstart.ble.BleDeviceSession;
import in.kvapps.wirelessstart.ble.BleManager;
import in.kvapps.wirelessstart.ble.ConfigScanHelper;
import in.kvapps.wirelessstart.ble.ConnectionStateRepository;
import in.kvapps.wirelessstart.ble.VehicleEventRepository;
import in.kvapps.wirelessstart.ble.security.BleAuthCoordinator;
import in.kvapps.wirelessstart.ble.security.OwnerClaimManager;
import in.kvapps.wirelessstart.ble.security.TrustedUserProvisionManager;
import in.kvapps.wirelessstart.ble.security.TrustedUserStore;
import in.kvapps.wirelessstart.dto.VehicleEventData;
import in.kvapps.wirelessstart.enums.AuthRole;
import in.kvapps.wirelessstart.helper.AddTrustedUserBottomSheet;
import in.kvapps.wirelessstart.helper.AddVehicleModeBottomSheet;
import in.kvapps.wirelessstart.helper.EmailOtpSignUpBottomSheet;
import in.kvapps.wirelessstart.helper.GoogleSignInHelper;
import in.kvapps.wirelessstart.helper.OwnerAvatarHelper;
import in.kvapps.wirelessstart.helper.ScanVehiclesBottomSheet;
import in.kvapps.wirelessstart.helper.VehicleOnboardingHelper;
import in.kvapps.wirelessstart.helper.WirelessStartFirestoreHelper;
import in.kvapps.wirelessstart.model.BleDeviceItem;
import in.kvapps.wirelessstart.model.OwnerProfile;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleAccessListItemProjection;
import in.kvapps.wirelessstart.repository.AccountAccessRepository;
import in.kvapps.wirelessstart.repository.TrustedInviteRepository;
import in.kvapps.wirelessstart.repository.VehicleAccessRepository;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.ui.AccountAccessUiState;
import in.kvapps.wirelessstart.util.VehicleCloudSync;
import in.kvapps.wirelessstart.view.AccountAccessViewModel;

@AndroidEntryPoint
public class AccountAccessActivity extends AppCompatActivity {

    public static final String EXTRA_NEW_VEHICLE_ID = "EXTRA_NEW_VEHICLE_ID";
    public static final String EXTRA_VEHICLE_ID = "EXTRA_VEHICLE_ID";
    public static final String EXTRA_VEHICLE_NAME = "EXTRA_VEHICLE_NAME";
    public static final String EXTRA_DEVICE_ADDRESS = "EXTRA_DEVICE_ADDRESS";

    @Inject BleManager bleManager;
    @Inject AccountAccessRepository accountAccessRepository;
    @Inject VehicleAccessRepository vehicleAccessRepository;
    @Inject VehicleRepository vehicleRepository;
    @Inject TrustedUserStore trustedUserStore;
    @Inject FirebaseAuth firebaseAuth;
    @Inject OwnerClaimManager ownerClaimManager;
    @Inject TrustedUserProvisionManager trustedUserProvisionManager;
    @Inject TrustedInviteRepository trustedInviteRepository;
    @Inject BleAuthCoordinator bleAuthCoordinator;
    @Inject BackgroundVehicleEventManager backgroundVehicleEventManager;

    private View layoutSignUpState, layoutAuthenticatedState, barNoInternet;
    private ImageView imgOwnerAvatarIcon;
    private MaterialCardView btnGoogleSignUp, btnSignUp;
    private MaterialButton btnSignOut, btnRestoreVehicles;
    private TextView txtOwnerName;
    private TextView txtOwnerEmail;
    private RecyclerView recyclerVehicleAccess;
    private AccountAccessAdapter adapter;
    private AccountAccessViewModel viewModel;
    private ConfigScanHelper configScanHelper;
    private VehicleOnboardingHelper onboardingHelper;
    private GoogleSignInHelper googleSignInHelper;

    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Nullable
    private EmailOtpSignUpBottomSheet activeSignUpSheet;

    private boolean isOnline = false;

    private final ActivityResultLauncher<String[]> blePermissionsLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.RequestMultiplePermissions(),
                    this::handleBlePermissionsResult
            );

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_account_access);
        setResult(RESULT_CANCELED);

        initDependencies();
        initViews();
        initScanAndOnboardingHelpers();
        observeState();

        btnSignUp.setOnClickListener(v -> showSignUpBottomSheet());
        btnGoogleSignUp.setOnClickListener(v -> {
            if (googleSignInHelper != null) {
                googleSignInHelper.startGoogleSignIn(isOnline);
            }
        });
        btnSignOut.setOnClickListener(v -> confirmSignOut());
        btnRestoreVehicles.setOnClickListener(v -> viewModel.restoreVehicles(onboardingHelper));
    }

    @Override
    protected void onResume() {
        super.onResume();
        viewModel.refreshConnectivity();
    }

    @Override
    protected void onDestroy() {
        activeSignUpSheet = null;
        mainHandler.removeCallbacksAndMessages(null);
        bgExecutor.shutdown();
        if (onboardingHelper != null) {
            onboardingHelper.shutdown();
        }
        if (configScanHelper != null) {
            configScanHelper.stopBleScan();
        }
        super.onDestroy();
    }

    // --- Initialization ---

    private void initDependencies() {
        viewModel = new ViewModelProvider(this).get(AccountAccessViewModel.class);
        initGoogleSignIn();
    }

    private void initViews() {
        ImageButton btnBack = findViewById(R.id.btn_back);
        btnBack.setOnClickListener(v -> finish());

        layoutSignUpState = findViewById(R.id.layout_sign_up_state);
        layoutAuthenticatedState = findViewById(R.id.layout_authenticated_state);
        btnSignUp = findViewById(R.id.btn_sign_up);
        btnSignOut = findViewById(R.id.btn_sign_out);
        btnGoogleSignUp = findViewById(R.id.btn_google_sign_up);
        btnRestoreVehicles = findViewById(R.id.btn_restore_vehicles);
        txtOwnerName = findViewById(R.id.txt_owner_name);
        txtOwnerEmail = findViewById(R.id.txt_owner_email);
        recyclerVehicleAccess = findViewById(R.id.recycler_vehicle_access);
        barNoInternet = findViewById(R.id.bar_no_internet);
        imgOwnerAvatarIcon = findViewById(R.id.img_owner_avatar_icon);

        adapter = new AccountAccessAdapter(
                this::handleAddNewVehicleScan,
                this::openVehicleSlotAccess,
                this::openCommandTesting,
                handleInviteAction(),
                this::handleVehicleActiveToggle
        );
        recyclerVehicleAccess.setLayoutManager(new LinearLayoutManager(this));
        recyclerVehicleAccess.setAdapter(adapter);
    }

    private void initScanAndOnboardingHelpers() {
        MyApplication app = (MyApplication) getApplication();

        configScanHelper = new ConfigScanHelper(this, new ConfigScanHelper.OnDeviceConnectListener() {
            @Override
            public void onDeviceConnectRequested(@NonNull android.bluetooth.BluetoothDevice device,
                                                 @NonNull BleDeviceItem item,
                                                 @NonNull ScanVehiclesBottomSheet sheet) {
                String currentUserEmail = getCurrentLoggedInUserEmail();
                if (onboardingHelper != null && currentUserEmail != null) {
                    onboardingHelper.connectAndClaimOwner(item.getName(), item.getMacAddress(), currentUserEmail, sheet);
                }
            }

            @Override
            public void onConfirmClaimRequested(@NonNull BleDeviceItem item,
                                                @NonNull ScanVehiclesBottomSheet sheet) {
                String currentUserEmail = getCurrentLoggedInUserEmail();
                if (onboardingHelper != null && currentUserEmail != null) {
                    onboardingHelper.initiateConfirmClaim(item.getMacAddress());
                }
            }
        });

        onboardingHelper = new VehicleOnboardingHelper(
                this,
                new VehicleOnboardingHelper.Callback() {
                    @Override
                    public void onStatusMessage(@NonNull String message) {
                        showToast(message);
                    }

                    @Override
                    public void onVehicleAdded(@NonNull String newVehicleId,
                                               @Nullable ScanVehiclesBottomSheet sheet) {
                        Intent data = new Intent().putExtra(EXTRA_NEW_VEHICLE_ID, newVehicleId);
                        setResult(RESULT_OK, data);
                        if (sheet != null) {
                            sheet.dismiss();
                        }
                    }
                },
                vehicleRepository,
                accountAccessRepository,
                vehicleAccessRepository,
                trustedUserStore,
                app.getVehicleCloudSync(),
                ownerClaimManager,
                trustedUserProvisionManager,
                trustedInviteRepository,
                this::getCurrentLoggedInUserEmail
        );
    }

    private void observeState() {
        viewModel.getUiState().observe(this, state -> {
            if (state == null) return;

            this.isOnline = state.isOnline();
            updateInternetBanner(state.isOnline(), state.isRestoring());
            renderState(state.getOwner(), state.getVehicles());

            if (state.getToastMessage() != null) {
                showToast(state.getToastMessage());
            }
            if (state.getToastMessage() != null || state.isSignOutCompleted()) {
                viewModel.consumeEvents();
            }
        });
    }

    private void updateInternetBanner(boolean online, boolean isRestoring) {
        if (barNoInternet != null) {
            barNoInternet.setVisibility(online ? View.GONE : View.VISIBLE);
        }
        if (btnGoogleSignUp != null) {
            btnGoogleSignUp.setEnabled(online);
            btnGoogleSignUp.setAlpha(online ? 1.0f : 0.45f);
        }
        if (btnSignUp != null) {
            btnSignUp.setEnabled(online);
            btnSignUp.setAlpha(online ? 1.0f : 0.45f);
        }
        if (btnRestoreVehicles != null) {
            btnRestoreVehicles.setEnabled(online && !isRestoring);
            btnRestoreVehicles.setText(isRestoring ? "Restoring..." : "Cloud Restore");
        }
    }

    // --- Sign-Up & Sign-Out ---

    private void showSignUpBottomSheet() {
        if (!isOnline) {
            showToast("No internet connection. Please connect and try again.");
            return;
        }

        activeSignUpSheet = EmailOtpSignUpBottomSheet.show(
                this,
                new EmailOtpSignUpBottomSheet.Callback() {
                    @Override
                    public void onSendVerificationCode(@NonNull String email,
                                                       @NonNull EmailOtpSignUpBottomSheet.CodeSendListener listener) {
                        viewModel.sendOtp(email, createSendOtpCallback(listener));
                    }

                    @Override
                    public void onVerifyOtp(@NonNull String email, @NonNull String otpCode) {
                        if (activeSignUpSheet != null) {
                            activeSignUpSheet.setVerifying(true);
                        }
                        viewModel.verifyOtp(email, otpCode, createVerifyOtpCallback());
                    }
                }
        );
    }

    private WirelessStartFirestoreHelper.SendOtpCallback createSendOtpCallback(
            @NonNull EmailOtpSignUpBottomSheet.CodeSendListener listener) {
        return new WirelessStartFirestoreHelper.SendOtpCallback() {
            @Override
            public void onSuccess() {
                if (!isActivityAlive()) return;
                runOnUiThread(listener::onSuccess);
            }

            @Override
            public void onError(@NonNull String message) {
                if (!isActivityAlive()) return;
                runOnUiThread(() -> listener.onError(message));
            }
        };
    }

    private WirelessStartFirestoreHelper.VerifyOtpCallback createVerifyOtpCallback() {
        return new WirelessStartFirestoreHelper.VerifyOtpCallback() {
            @Override
            public void onVerified(@NonNull OwnerProfile ownerProfile) {
                viewModel.persistVerifiedAccount(ownerProfile, () -> {
                    if (!isActivityAlive()) return;
                    showToast("Signed in as " + ownerProfile.email());
                    if (activeSignUpSheet != null) {
                        activeSignUpSheet.dismissSafely();
                        activeSignUpSheet = null;
                    }
                    if (bleAuthCoordinator != null) {
                        bleAuthCoordinator.setLoggedInUserEmail(ownerProfile.email());
                    }
                });
            }

            @Override
            public void onError(@NonNull String message) {
                if (!isActivityAlive()) return;
                if (activeSignUpSheet != null) {
                    activeSignUpSheet.setVerifying(false);
                    activeSignUpSheet.showVerificationError(message);
                }
            }
        };
    }

    private void confirmSignOut() {
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle("Sign Out?")
                .setMessage("This will remove the local owner account and vehicle access cache on this device.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Sign Out", (d, which) -> performSignOut())
                .show();

        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setTextColor(ContextCompat.getColor(this, R.color.danger_red));
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
                .setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
    }

    private void performSignOut() {
        viewModel.signOut();

        // Disconnect the connections
        bleManager.disconnectAll();
        ConnectionStateRepository.getInstance().clearAll();
        trustedInviteRepository.clearAll(null);
        trustedUserStore.clearAll();
    }

    // --- Vehicle Scanning ---

    private void handleAddNewVehicleScan() {
        if (configScanHelper == null) return;
        viewModel.checkCanAddVehicle(new AccountAccessViewModel.CanAddVehicleCallback() {
            @Override
            public void onCanAdd(@NonNull List<String> existingMacs) {
                if (!isActivityAlive()) return;
                configScanHelper.setExistingMacAddresses(existingMacs);
                showAddVehicleModeSheet();
            }

            @Override
            public void onLimitReached(int maxVehicles) {
                if (!isActivityAlive()) return;
                showToast("Maximum limit of " + maxVehicles + " vehicles reached");
            }
        });
    }

    private void showAddVehicleModeSheet() {
        if (!isActivityAlive()) return;
        AddVehicleModeBottomSheet.show(
                getSupportFragmentManager(),
                new AddVehicleModeBottomSheet.Listener() {
                    @Override
                    public void onOwnerClaimSelected() {
                        requestBleScanPermissions();
                    }

                    @Override
                    public void onAddTrustedUserSelected() {
                        openAddTrustedUserSheet();
                    }
                }
        );
    }

    private void openAddTrustedUserSheet() {
        if (!isActivityAlive()) return;

        AccountAccessUiState state = viewModel.getUiState().getValue();
        List<VehicleAccessListItemProjection> allVehicles = state != null ? state.getVehicles() : null;

        if (allVehicles == null || allVehicles.isEmpty() || vehicleRepository == null) {
            showToast("No connected owner vehicles available");
            return;
        }

        bgExecutor.execute(() -> {
            List<AddTrustedUserBottomSheet.VehicleOption> connectedOwnerOptions = new ArrayList<>();
            for (VehicleAccessListItemProjection item : allVehicles) {
                if (item == null || item.role() != AuthRole.OWNER) continue;

                Vehicle dbVehicle = vehicleRepository.getVehicleById(item.vehicleId());
                if (dbVehicle == null || dbVehicle.getMacAddress() == null) continue;

                String normMac = VehicleCloudSync.normalizeMac(dbVehicle.getMacAddress());
                BleDeviceSession session = bleManager != null ? bleManager.getSession(normMac) : null;
                boolean isConnected = session != null && session.getGatt() != null && session.getCommandCharacteristic() != null;

                if (isConnected) {
                    String label = (item.vehicleName() != null && !item.vehicleName().isEmpty())
                            ? item.vehicleName()
                            : normMac;
                    connectedOwnerOptions.add(new AddTrustedUserBottomSheet.VehicleOption(item.vehicleId(), label));
                }
            }

            mainHandler.post(() -> {
                if (!isActivityAlive()) return;
                if (connectedOwnerOptions.isEmpty()) {
                    showToast("Connect to an owned vehicle first to add a trusted user");
                    return;
                }

                String currentUserEmail = getCurrentLoggedInUserEmail();
                if (currentUserEmail == null || currentUserEmail.trim().isEmpty()) {
                    showToast("Please sign in to add a trusted user");
                    return;
                }

                AddTrustedUserBottomSheet.show(
                        getSupportFragmentManager(),
                        connectedOwnerOptions,
                        currentUserEmail,
                        (sheet, selectedVehicle, friendEmail) -> {
                            if (onboardingHelper != null) {
                                onboardingHelper.addTrustedUser(selectedVehicle.id, currentUserEmail, friendEmail, sheet);
                            }
                        }
                );
            });
        });
    }

    private void requestBleScanPermissions() {
        if (configScanHelper == null) return;
        String[] requiredPermissions = configScanHelper.getRequiredPermissions();
        boolean allGranted = true;
        for (String permission : requiredPermissions) {
            if (ContextCompat.checkSelfPermission(this, permission)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                allGranted = false;
                break;
            }
        }

        if (allGranted) {
            configScanHelper.onPermissionsGranted();
        } else {
            blePermissionsLauncher.launch(requiredPermissions);
        }
    }

    private void handleBlePermissionsResult(@NonNull Map<String, Boolean> grantResults) {
        if (!isActivityAlive()) return;

        boolean allGranted = !grantResults.isEmpty();
        for (Boolean granted : grantResults.values()) {
            if (!Boolean.TRUE.equals(granted)) {
                allGranted = false;
                break;
            }
        }

        if (allGranted) {
            if (configScanHelper != null) {
                configScanHelper.onPermissionsGranted();
            }
        } else {
            showToast("Bluetooth permission is required to scan for vehicles");
        }
    }

    // --- UI Rendering ---

    private boolean isActivityAlive() {
        return !isFinishing() && !isDestroyed();
    }

    private void renderState(@Nullable OwnerProfile owner, @NonNull List<VehicleAccessListItemProjection> vehicles) {
        boolean isAuthenticated = owner != null;
        btnSignOut.setVisibility(isAuthenticated ? View.VISIBLE : View.GONE);
        layoutSignUpState.setVisibility(isAuthenticated ? View.GONE : View.VISIBLE);
        layoutAuthenticatedState.setVisibility(isAuthenticated ? View.VISIBLE : View.GONE);

        if (isAuthenticated) {
            txtOwnerName.setText(owner.name());
            txtOwnerEmail.setText(owner.email());
            Uri resolvedUri = owner.ownerPhotoUri() != null
                    ? owner.ownerPhotoUri()
                    : (firebaseAuth != null && firebaseAuth.getCurrentUser() != null
                       ? firebaseAuth.getCurrentUser().getPhotoUrl()
                       : null);
            renderOwnerAvatar(resolvedUri);
            adapter.submitList(vehicles);
        } else {
            renderOwnerAvatar(null);
        }
    }

    private void showToast(@NonNull String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private void openVehicleSlotAccess(@NonNull VehicleAccessListItemProjection item) {
        if (!isActivityAlive()) return;

        // Controls if vehicleCard can be clicked to enter SlotAccess.
        // Currently only OWNER can enter inside for their vehicles.
        if (item.role() != AuthRole.OWNER) {
            return;
        }

        Intent intent = new Intent(this, VehicleSlotAccessActivity.class);
        intent.putExtra(VehicleSlotAccessActivity.EXTRA_VEHICLE_ID, item.vehicleId());

        String subtitle = (item.vehicleName() != null && !item.vehicleName().isEmpty())
                ? item.vehicleName()
                : item.vehicleId();
        intent.putExtra(VehicleSlotAccessActivity.EXTRA_VEHICLE_SUBTITLE, subtitle);

        startActivity(intent);
    }

    private void openCommandTesting(@NonNull VehicleAccessListItemProjection item) {
        if (!isActivityAlive()) return;

        String vehicleId = item.vehicleId();
        String vehicleName = item.vehicleName();

        if (vehicleId == null || vehicleRepository == null) {
            launchCommandTestingActivity(vehicleId, vehicleName, null);
            return;
        }

        bgExecutor.execute(() -> {
            Vehicle dbVehicle = vehicleRepository.getVehicleById(vehicleId);
            String macAddress = dbVehicle != null ? dbVehicle.getMacAddress() : null;
            mainHandler.post(() -> {
                if (!isActivityAlive()) return;
                launchCommandTestingActivity(vehicleId, vehicleName, macAddress);
            });
        });
    }

    private void launchCommandTestingActivity(@Nullable String vehicleId,
                                              @Nullable String vehicleName,
                                              @Nullable String deviceAddress) {
        Intent intent = new Intent(this, CommandTestingActivity.class);
        intent.putExtra(EXTRA_VEHICLE_ID, vehicleId);
        intent.putExtra(EXTRA_VEHICLE_NAME, vehicleName);
        intent.putExtra(EXTRA_DEVICE_ADDRESS, deviceAddress);
        startActivity(intent);
    }

    private AccountAccessAdapter.OnInviteActionListener handleInviteAction() {
        return new AccountAccessAdapter.OnInviteActionListener() {
            @Override
            public void onAcceptClick(@NonNull VehicleAccessListItemProjection item) {
                // Step 4: Create Vehicle + VehicleAccess using existing helpers, then delete TrustedInvite DB & Firestore
                onboardingHelper.processAcceptInvite(item);
            }

            @Override
            public void onDeclineClick(@NonNull VehicleAccessListItemProjection item) {
                // Step 5: Remove TrustedInvite DB & Firestore entry
                onboardingHelper.processDeclineInvite(item);
            }
        };
    }

    private void handleVehicleActiveToggle(@NonNull VehicleAccessListItemProjection item, boolean isActive) {
        if (item.vehicleId() == null) return;

        bgExecutor.execute(() -> {
            Vehicle dbVehicle = vehicleRepository.getVehicleById(item.vehicleId());
            if (dbVehicle == null) return;

            dbVehicle.setActive(isActive);
            vehicleRepository.setVehicleActive(dbVehicle.getId(), isActive);

            var vehicleConnected = bleManager.isConnected(dbVehicle.getMacAddress());
            if (!isActive) {
                if (dbVehicle.getMacAddress() != null && bleManager != null && vehicleConnected) {
                    bleManager.disconnect(dbVehicle.getMacAddress());
                }
            }

            var eventType = isActive ? VEHICLE_ENABLED : VEHICLE_DISABLED;
            VehicleEventRepository.getInstance().emitEvent(dbVehicle.getMacAddress(), eventType);
            mainHandler.post(() -> {
                if (!isActivityAlive()) return;
                showToast(isActive
                        ? item.vehicleName() + " enabled"
                        : item.vehicleName() + " disabled");
            });
        });
    }

    @Nullable
    private String getCurrentLoggedInUserEmail() {
        AccountAccessUiState state = viewModel != null ? viewModel.getUiState().getValue() : null;
        if (state != null && state.getOwner() != null) {
            return state.getOwner().email();
        }
        return null;
    }

    private void initGoogleSignIn() {
        this.googleSignInHelper = new GoogleSignInHelper(
                this,
                firebaseAuth,
                this::isActivityAlive,
                new GoogleSignInHelper.Callback() {
                    @Override
                    public void onStarted() {
                        setGoogleSignInLoading(true);
                    }

                    @Override
                    public void onFinished() {
                        setGoogleSignInLoading(false);
                    }

                    @Override
                    public void onGoogleAuthenticated(@NonNull FirebaseUser user,
                                                      @NonNull String email,
                                                      @NonNull String displayName,
                                                      @Nullable Uri photoUrl) {
                        OwnerProfile ownerProfile = new OwnerProfile(displayName, email, photoUrl);
                        viewModel.persistVerifiedAccount(ownerProfile, () -> {
                            if (!isActivityAlive()) return;
                            showToast("Signed in as " + ownerProfile.email());
                            if (bleAuthCoordinator != null) {
                                bleAuthCoordinator.setLoggedInUserEmail(ownerProfile.email());
                            }
                        });
                    }

                    @Override
                    public void onError(@NonNull String message) {
                        showToast(message);
                    }
                }
        );
    }

    private void setGoogleSignInLoading(boolean loading) {
        if (btnGoogleSignUp != null) {
            btnGoogleSignUp.setEnabled(!loading && isOnline);
            btnGoogleSignUp.setAlpha(loading ? 0.5f : (isOnline ? 1.0f : 0.45f));
        }
        if (btnSignUp != null) {
            btnSignUp.setEnabled(!loading && isOnline);
            btnSignUp.setAlpha(loading ? 0.5f : (isOnline ? 1.0f : 0.45f));
        }
    }

    private void renderOwnerAvatar(@Nullable Uri photoUri) {
        if (imgOwnerAvatarIcon == null) return;
        OwnerAvatarHelper.loadAvatar(
                this,
                imgOwnerAvatarIcon,
                photoUri,
                R.drawable.ic_person,
                R.color.accent_blue,
                2
        );
    }
}