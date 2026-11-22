package in.kvapps.wirelessstart;

import android.bluetooth.BluetoothAdapter;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import in.kvapps.wirelessstart.adapter.AccountAccessAdapter;
import in.kvapps.wirelessstart.ble.ConfigScanHelper;
import in.kvapps.wirelessstart.enums.AccessStatus;
import in.kvapps.wirelessstart.helper.EmailOtpSignUpBottomSheet;
import in.kvapps.wirelessstart.helper.ScanVehiclesBottomSheet;
import in.kvapps.wirelessstart.helper.WirelessStartFirestoreHelper;
import in.kvapps.wirelessstart.model.AccountAccessEntity;
import in.kvapps.wirelessstart.model.BleDeviceItem;
import in.kvapps.wirelessstart.model.OwnerProfile;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleAccessEntity;
import in.kvapps.wirelessstart.model.VehicleAccessItem;
import in.kvapps.wirelessstart.repository.AccountAccessRepository;
import in.kvapps.wirelessstart.repository.VehicleAccessRepository;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.util.VehicleCloudSync;

public class AccountAccessActivity extends AppCompatActivity {

    private static final String TAG = "AccountAccessActivity";
    public static final String EXTRA_NEW_VEHICLE_ID = "EXTRA_NEW_VEHICLE_ID";
    public static final int START_SLIDER_DEFAULT_VALUE = 1000;
    public static final int STOP_SLIDER_DEFAULT_VALUE = 4000;
    private static final int MAX_VEHICLES = 2;

    private View layoutSignUpState;
    private View layoutAuthenticatedState;
    private Button btnSignUp;
    private MaterialButton btnSignOut;
    private TextView txtOwnerName;
    private TextView txtOwnerEmail;
    private RecyclerView recyclerVehicleAccess;

    private AccountAccessAdapter adapter;
    private WirelessStartFirestoreHelper firestoreHelper;
    private AccountAccessRepository accountAccessRepository;
    private VehicleAccessRepository vehicleAccessRepository;
    private VehicleCloudSync vehicleCloudSync;
    private VehicleRepository vehicleRepository;
    private ConfigScanHelper configScanHelper;

    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Intent resultIntent = new Intent();
    private boolean skipNextResumeReload = false;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_account_access);
        setResult(RESULT_CANCELED, resultIntent);

        initRepositories();
        initViews();
        initScanHelper();

        firestoreHelper = new WirelessStartFirestoreHelper();
        btnSignUp.setOnClickListener(v -> showSignUpBottomSheet());
        btnSignOut.setOnClickListener(v -> confirmSignOut());

        reloadAccessState();
        skipNextResumeReload = true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (skipNextResumeReload) {
            skipNextResumeReload = false;
            return;
        }
        reloadAccessState();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        bgExecutor.shutdown();
        if (firestoreHelper != null) {
            firestoreHelper.shutdown();
        }
        if (configScanHelper != null) {
            configScanHelper.stopBleScan();
        }
    }

    // --- Initialization ---

    private void initRepositories() {
        MyApplication app = (MyApplication) getApplication();
        accountAccessRepository = app.getAccountAccessRepository();
        vehicleAccessRepository = app.getVehicleAccessRepository();
        vehicleRepository = app.getVehicleRepository();
        vehicleCloudSync = app.getVehicleCloudSync();
    }

    private void initViews() {
        ImageButton btnBack = findViewById(R.id.btn_back);
        btnBack.setOnClickListener(v -> finish());

        layoutSignUpState = findViewById(R.id.layout_sign_up_state);
        layoutAuthenticatedState = findViewById(R.id.layout_authenticated_state);
        btnSignUp = findViewById(R.id.btn_sign_up);
        btnSignOut = findViewById(R.id.btn_sign_out);
        txtOwnerName = findViewById(R.id.txt_owner_name);
        txtOwnerEmail = findViewById(R.id.txt_owner_email);
        recyclerVehicleAccess = findViewById(R.id.recycler_vehicle_access);

        adapter = new AccountAccessAdapter(this::handleAddNewVehicleScan);
        recyclerVehicleAccess.setLayoutManager(new LinearLayoutManager(this));
        recyclerVehicleAccess.setAdapter(adapter);
    }

    private void initScanHelper() {
        configScanHelper = new ConfigScanHelper(this, new ConfigScanHelper.OnDeviceConnectListener() {
            @Override
            public void onDeviceConnectRequested(@NonNull android.bluetooth.BluetoothDevice device,
                                                 @NonNull BleDeviceItem item,
                                                 @NonNull ScanVehiclesBottomSheet sheet) {
                addVehicleAndFinishSheet(item.getName(), item.getMacAddress(), sheet, false);
            }

            @Override
            public void onEnterManuallyRequested(@NonNull ScanVehiclesBottomSheet sheet) {
                showManualVehicleDialog(sheet);
            }
        });
    }

    // --- Sign-Up & Sign-Out ---

    private void showSignUpBottomSheet() {
        final EmailOtpSignUpBottomSheet[] sheetRef = new EmailOtpSignUpBottomSheet[1];
        sheetRef[0] = EmailOtpSignUpBottomSheet.show(
                this,
                new EmailOtpSignUpBottomSheet.Callback() {
                    @Override
                    public void onSendVerificationCode(@NonNull String email,
                                                       @NonNull EmailOtpSignUpBottomSheet.CodeSendListener listener) {
                        firestoreHelper.sendSixDigitOtp(email, new WirelessStartFirestoreHelper.SendOtpCallback() {
                            @Override
                            public void onSuccess() {
                                runOnUiThread(listener::onSuccess);
                            }

                            @Override
                            public void onError(@NonNull String message) {
                                runOnUiThread(() -> listener.onError(message));
                            }
                        });
                    }

                    @Override
                    public void onVerifyOtp(@NonNull String email, @NonNull String otpCode) {
                        EmailOtpSignUpBottomSheet sheet = sheetRef[0];
                        if (sheet != null) {
                            sheet.setVerifying(true);
                        }
                        firestoreHelper.verifyOtpAndLoadUser(email, otpCode, createVerifyOtpCallback(sheet));
                    }
                }
        );
    }

    private WirelessStartFirestoreHelper.VerifyOtpCallback createVerifyOtpCallback(
            @Nullable EmailOtpSignUpBottomSheet sheet) {
        return new WirelessStartFirestoreHelper.VerifyOtpCallback() {
            @Override
            public void onVerified(@NonNull OwnerProfile ownerProfile,
                                   @NonNull List<VehicleAccessItem> vehicles) {
                String normalizedEmail = normalizeEmail(ownerProfile.email());
                persistAccountAndVehicles(normalizedEmail, ownerProfile, vehicles, () -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    if (vehicleAccessRepository != null && !normalizedEmail.isEmpty()) {
                        vehicleAccessRepository.getAccessItemsAsync(normalizedEmail, items -> {
                            if (isFinishing() || isDestroyed()) return;
                            renderState(new OwnerProfile(ownerProfile.name(), normalizedEmail), items);
                            showToast("Signed in as " + normalizedEmail);
                            if (sheet != null) {
                                sheet.dismissSafely();
                            }
                        });
                    } else {
                        renderState(new OwnerProfile(ownerProfile.name(), normalizedEmail), Collections.emptyList());
                        showToast("Signed in as " + normalizedEmail);
                        if (sheet != null) {
                            sheet.dismissSafely();
                        }
                    }
                });
            }

            @Override
            public void onError(@NonNull String message) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    if (sheet != null) {
                        sheet.setVerifying(false);
                    }
                    showToast(message);
                });
            }
        };
    }

    private void confirmSignOut() {
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle("Sign Out?")
                .setMessage("This will remove the local owner account and vehicle access cache on this device.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Sign Out", (d, which) -> signOut())
                .show();

        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setTextColor(ContextCompat.getColor(this, R.color.danger_red));
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
                .setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
    }

    private void signOut() {
        if (accountAccessRepository == null) return;
        accountAccessRepository.getActiveAccountAsync(active -> {
            if (isFinishing() || isDestroyed()) return;
            if (active != null && vehicleAccessRepository != null) {
                vehicleAccessRepository.clearForOwner(normalizeEmail(active.getEmail()));
            }
            accountAccessRepository.clearAll(() -> {
                if (isFinishing() || isDestroyed()) return;
                renderState(null, Collections.emptyList());
                showToast("Signed out");
            });
        });
    }

    // --- Vehicle Scanning & Persistence ---

    private void handleAddNewVehicleScan() {
        if (vehicleRepository == null) return;
        vehicleRepository.getAllTargetMacAddressesAsync(existingMacs -> {
            if (isFinishing() || isDestroyed()) return;
            List<String> macs = existingMacs != null ? existingMacs : Collections.emptyList();
            if (macs.size() >= MAX_VEHICLES) {
                showToast("Maximum limit of " + MAX_VEHICLES + " vehicles reached");
                return;
            }
            configScanHelper.setExistingMacAddresses(macs);
            configScanHelper.checkPermissionsAndOpenSheet();
        });
    }

    private void addVehicleAndFinishSheet(@NonNull String rawName,
                                          @NonNull String rawMac,
                                          @NonNull ScanVehiclesBottomSheet sheet,
                                          boolean isManual) {
        String name = rawName.trim().isEmpty() ? "CarKeyless" : rawName.trim();
        String mac = VehicleCloudSync.normalizeMac(rawMac);

        vehicleRepository.addVehicleWithSettingsAsync(
                name,
                mac,
                START_SLIDER_DEFAULT_VALUE,
                STOP_SLIDER_DEFAULT_VALUE,
                newVehicleId -> {
                    if (newVehicleId != null) {
                        syncAddedVehicleToCloudAndAccess(newVehicleId);
                        Log.i(TAG, isManual ? "New vehicle added manually: " + newVehicleId : "New vehicle added: " + newVehicleId);
                        resultIntent.putExtra(EXTRA_NEW_VEHICLE_ID, newVehicleId);
                        setResult(RESULT_OK, resultIntent);
                    }
                    if (!isFinishing() && !isDestroyed()) {
                        sheet.dismiss();
                        reloadAccessState();
                    }
                }
        );
    }

    private void syncAddedVehicleToCloudAndAccess(@NonNull String vehicleId) {
        bgExecutor.execute(() -> {
            Vehicle addedVehicle = vehicleRepository.getVehicleById(vehicleId);
            if (addedVehicle == null || accountAccessRepository == null) {
                return;
            }

            AccountAccessEntity activeAccount = accountAccessRepository.getActiveAccount();
            if (activeAccount == null) {
                return;
            }

            String ownerEmail = normalizeEmail(activeAccount.getEmail());
            if (ownerEmail.isEmpty()) {
                return;
            }

            if (vehicleCloudSync != null) {
                vehicleCloudSync.pushVehicle(addedVehicle, ownerEmail);
            }

            if (vehicleAccessRepository != null) {
                int nextSlotId = vehicleAccessRepository.getVehiclesForOwner(ownerEmail).size() + 1;
                VehicleAccessEntity accessEntity = new VehicleAccessEntity(
                        addedVehicle.getId(),
                        ownerEmail,
                        "Owner Access • Slot " + nextSlotId,
                        nextSlotId,
                        AccessStatus.OWNER.name(),
                        null,
                        System.currentTimeMillis()
                );
                Log.i(TAG, "Created access entry for vehicle " + vehicleId);
                vehicleAccessRepository.upsertAll(Collections.singletonList(accessEntity));
            }
        });
    }

    private void showManualVehicleDialog(@NonNull ScanVehiclesBottomSheet sheet) {
        if (configScanHelper != null) {
            configScanHelper.stopBleScan();
        }

        EditText edtName = new EditText(this);
        edtName.setHint("Vehicle Name");
        edtName.setInputType(InputType.TYPE_CLASS_TEXT);

        EditText edtMac = new EditText(this);
        edtMac.setHint("MAC (e.g. AA:BB:CC:DD:EE:FF)");
        edtMac.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle("Enter Vehicle Manually")
                .setView(buildManualVehicleInputs(edtName, edtMac))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Add", null)
                .show();

        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setTextColor(ContextCompat.getColor(this, R.color.accent_blue));
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
                .setTextColor(ContextCompat.getColor(this, R.color.text_secondary));

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = edtName.getText() != null ? edtName.getText().toString().trim() : "";
            String rawMac = edtMac.getText() != null ? edtMac.getText().toString().trim() : "";

            if (!BluetoothAdapter.checkBluetoothAddress(rawMac.toUpperCase(Locale.ROOT))) {
                edtMac.setError("Invalid MAC address format");
                return;
            }

            edtMac.setError(null);
            dialog.dismiss();
            addVehicleAndFinishSheet(name, rawMac, sheet, true);
        });
    }

    private LinearLayout buildManualVehicleInputs(@NonNull EditText edtName, @NonNull EditText edtMac) {
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);

        LinearLayout container = new LinearLayout(this);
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

    @Override
    public void onRequestPermissionsResult(int requestCode,
                                           @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != ConfigScanHelper.REQUEST_CODE_PERMISSIONS) {
            return;
        }

        boolean allGranted = grantResults.length > 0;
        for (int res : grantResults) {
            if (res != PackageManager.PERMISSION_GRANTED) {
                allGranted = false;
                break;
            }
        }

        if (allGranted) {
            configScanHelper.openScanSheet();
        } else {
            showToast("Bluetooth permission is required to scan for vehicles");
        }
    }

    // --- Cache & UI Rendering ---

    private void reloadAccessState() {
        if (accountAccessRepository == null) return;
        accountAccessRepository.getActiveAccountAsync(cached -> {
            if (isFinishing() || isDestroyed()) return;
            if (cached == null) {
                renderState(null, Collections.emptyList());
                return;
            }

            String ownerEmail = normalizeEmail(cached.getEmail());
            OwnerProfile cachedOwner = new OwnerProfile(cached.getDisplayName(), ownerEmail);

            if (vehicleAccessRepository != null && !ownerEmail.isEmpty()) {
                vehicleAccessRepository.getAccessItemsAsync(ownerEmail, cachedVehicles -> {
                    if (isFinishing() || isDestroyed()) return;
                    Log.d(TAG, "reloadAccessState: email=" + ownerEmail + ", cachedVehiclesCount=" + cachedVehicles.size());
                    renderState(cachedOwner, cachedVehicles);
                });
            } else {
                renderState(cachedOwner, Collections.emptyList());
            }
        });
    }

    private void persistAccountAndVehicles(@NonNull String normalizedEmail,
                                           @NonNull OwnerProfile ownerProfile,
                                           @NonNull List<VehicleAccessItem> vehicles,
                                           @Nullable Runnable onComplete) {
        if (normalizedEmail.isEmpty()) {
            if (onComplete != null) mainHandler.post(onComplete);
            return;
        }

        AccountAccessEntity entity = new AccountAccessEntity(
                normalizedEmail,
                ownerProfile.name(),
                AccessStatus.OWNER.name(),
                System.currentTimeMillis()
        );
        accountAccessRepository.upsert(entity, () -> {
            if (vehicleAccessRepository != null && !vehicles.isEmpty()) {
                vehicleAccessRepository.saveAccessItemsAsync(normalizedEmail, vehicles, onComplete);
            } else if (onComplete != null) {
                onComplete.run();
            }
        });
    }

    @NonNull
    private String normalizeEmail(@Nullable String email) {
        return email != null ? email.trim().toLowerCase(Locale.ROOT) : "";
    }

    private void renderState(@Nullable OwnerProfile owner, @NonNull List<VehicleAccessItem> vehicles) {
        boolean isAuthenticated = owner != null;
        btnSignOut.setVisibility(isAuthenticated ? View.VISIBLE : View.GONE);
        layoutSignUpState.setVisibility(isAuthenticated ? View.GONE : View.VISIBLE);
        layoutAuthenticatedState.setVisibility(isAuthenticated ? View.VISIBLE : View.GONE);

        if (isAuthenticated) {
            txtOwnerName.setText(owner.name());
            txtOwnerEmail.setText(owner.email());
            adapter.submitList(vehicles);
        }
    }

    private void showToast(@NonNull String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}