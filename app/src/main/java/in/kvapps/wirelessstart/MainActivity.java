package in.kvapps.wirelessstart;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.PopupMenu;
import androidx.appcompat.widget.TooltipCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.inject.Inject;

import dagger.hilt.android.AndroidEntryPoint;
import in.kvapps.wirelessstart.adapter.VehicleAdapter;
import in.kvapps.wirelessstart.ble.BleCommandManager;
import in.kvapps.wirelessstart.ble.BleDeviceSession;
import in.kvapps.wirelessstart.ble.BleManager;
import in.kvapps.wirelessstart.ble.ConnectionStateRepository;
import in.kvapps.wirelessstart.ble.VehicleDistanceManager;
import in.kvapps.wirelessstart.ble.VehicleUiConnectionManager;
import in.kvapps.wirelessstart.data.PreferenceManager;
import in.kvapps.wirelessstart.db.VoltageDbHelper;
import in.kvapps.wirelessstart.domain.DeviceProtocolHandler;
import in.kvapps.wirelessstart.dto.CmdExecResultData;
import in.kvapps.wirelessstart.dto.CmdRequestDto;
import in.kvapps.wirelessstart.enums.AuthRole;
import in.kvapps.wirelessstart.shared.enums.CommandActionType;
import in.kvapps.wirelessstart.enums.ConnectionState;
import in.kvapps.wirelessstart.helper.OwnerAvatarHelper;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleWithSettings;
import in.kvapps.wirelessstart.repository.AccountAccessRepository;
import in.kvapps.wirelessstart.repository.CommandLogsRepository;
import in.kvapps.wirelessstart.repository.VehicleAccessRepository;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.shared.constant.Constants;
import in.kvapps.wirelessstart.shared.enums.CommandSource;
import in.kvapps.wirelessstart.util.AppLogger;
import in.kvapps.wirelessstart.util.FeedbackUtils;
import in.kvapps.wirelessstart.util.PermissionUtils;

@AndroidEntryPoint
public class MainActivity extends AppCompatActivity implements BleManager.BleListener, VehicleUiConnectionManager.ConnectionLifecycleListener {
    private static final String TAG = Constants.PHONE_MAIN_ACTIVITY_TAG;

    // UI Controls
    private View cardLogSection, btnProfile;
    private ImageView imgProfileIcon;
    private TextView txtLog;
    private ScrollView scrollLog;
    private ImageButton btnMenu;
    private RecyclerView recyclerVehicles;
    private VehicleAdapter vehicleAdapter;

    // Managers
    @Inject BleManager bleManager;
    @Inject VehicleRepository vehicleRepository;
    @Inject PreferenceManager preferenceManager;
    @Inject BleCommandManager bleCommandManager;
    @Inject VehicleDistanceManager vehicleDistanceManager;
    @Inject CommandLogsRepository commandLogRepository;
    @Inject DeviceProtocolHandler deviceProtocolHandler;
    @Inject VehicleAccessRepository vehicleAccessRepository;
    @Inject AccountAccessRepository accountAccessRepository;
    @Inject FirebaseAuth firebaseAuth;

    // Architecture & Helpers
    private VoltageDbHelper dbHelper;
    private VehicleUiConnectionManager connectionManager;
    private boolean isTelemetryEnabled = false;
    private static boolean isAppInForeground = false;
    private final ExecutorService backgroundExecutor = Executors.newSingleThreadExecutor();

    private final ActivityResultLauncher<String[]> requestPermissionsLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                if (PermissionUtils.evaluatePermissionsResult(result)) {
                    onLog("Permissions approved by user.");
                } else {
                    onLog("CRITICAL ERROR: Required BLUETOOTH permissions denied.");
                }
            });

    private final ActivityResultLauncher<Intent> settingsLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK) {
                    if (!preferenceManager.isAutoConnectEnabled()) {
                        bleManager.stopMultiVehicleScan();
                    } else {
                        bleManager.startMultiVehicleScan();
                    }
                    onLog("Settings updated successfully.");
                }
            });

    private final ActivityResultLauncher<Intent> editConfigLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK) {
                    onLog("Vehicle Configuration updated.");
                }
            });

    private final ActivityResultLauncher<Intent> accountAccessLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                refreshProfileAvatar();
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    String newVehicleId = result.getData().getStringExtra("EXTRA_NEW_VEHICLE_ID");
                    if (newVehicleId != null) {
                        bleManager.refreshVehiclesScan();
                    }
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        initDependencies();
        initUiViews();
        refreshProfileAvatar();
        loadStoredLogsForToday();
        setupClickListeners();

        pruneOldDatabaseRecords();
        checkPermissionsAndConnect();
        checkFirstRunOrNoVehicles();
    }

    private void initDependencies() {
        dbHelper = new VoltageDbHelper(this);
        isTelemetryEnabled = preferenceManager.isTelemetryEnabled();

        if (bleManager != null) {
            bleManager.setListener(this);
        }

        deviceProtocolHandler.setListener(getDPHListener());

        if (preferenceManager.isForegroundServiceEnabled()) {
            startForegroundService(new Intent(this, in.kvapps.wirelessstart.ble.BleForegroundService.class));
        }
    }

    private void initUiViews() {
        txtLog = findViewById(R.id.txt_log);
        scrollLog = findViewById(R.id.scroll_log);
        btnMenu = findViewById(R.id.btn_menu);
        cardLogSection = findViewById(R.id.card_log_section);
        recyclerVehicles = findViewById(R.id.recycler_vehicles);
        btnProfile = findViewById(R.id.btn_profile);
        imgProfileIcon = findViewById(R.id.img_profile_icon);
        TooltipCompat.setTooltipText(btnProfile, "Account & Vehicle Access");

        vehicleAdapter = new VehicleAdapter(new VehicleAdapter.VehicleActionListener() {
            @Override
            public void onStartClick(Vehicle vehicle, int position) {
                handleStartAction(vehicle);
            }

            @Override
            public void onStopClick(Vehicle vehicle, int position) {
                handleStopAction(vehicle);
            }

            @Override
            public void onReconnectClick(Vehicle vehicle, int position) {
                handleReconnect(vehicle);
            }

            @Override
            public void onVoltageClick(Vehicle vehicle, int position) {
                startActivity(new Intent(MainActivity.this, VoltageHistoryActivity.class));
            }

            @Override
            public void onPowerClick(Vehicle vehicle, boolean isChecked, int position) {
                handlePowerSwitchAction(vehicle, isChecked);
            }

            @Override
            public void onCommandLogsClick(Vehicle vehicle, int position) {
                Intent intent = new Intent(MainActivity.this, VehicleCommandLogActivity.class);
                intent.putExtra(VehicleCommandLogActivity.EXTRA_MAC_ADDRESS, vehicle.getMacAddress());
                startActivity(intent);
            }
        },
                preferenceManager,
                vehicleDistanceManager);

        recyclerVehicles.setLayoutManager(new LinearLayoutManager(this));
        recyclerVehicles.setAdapter(vehicleAdapter);

        if (recyclerVehicles.getItemAnimator() instanceof androidx.recyclerview.widget.SimpleItemAnimator) {
            ((androidx.recyclerview.widget.SimpleItemAnimator) recyclerVehicles.getItemAnimator()).setSupportsChangeAnimations(false);
        }

        // Observe LiveData from Room and submit list directly to ListAdapter
        vehicleRepository.getAllActiveVehiclesWithSettingsAndLiveState(TAG).observe(this, savedList -> {
            vehicleAdapter.submitList(savedList);
        });

        // Initialize connection manager observer
        connectionManager = new VehicleUiConnectionManager(this, vehicleRepository, vehicleAdapter, this);
    }

    private void setupClickListeners() {
        btnMenu.setOnClickListener(this::showPopupMenu);
        cardLogSection.setOnClickListener(v -> startActivity(new Intent(MainActivity.this, LogHistoryActivity.class)));
        btnProfile.setOnClickListener(v ->
                accountAccessLauncher.launch(new Intent(this, AccountAccessActivity.class)));
    }

    @Override
    public void onServicesReady(Vehicle vehicle) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;

            FeedbackUtils.triggerDoubleVibrate(this);
            FeedbackUtils.showConnectionNotification(this, true, 0L, isAppInForeground);
            onLog("[" + vehicle.getName() + "] Ready for control.");
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        isAppInForeground = true;
        refreshProfileAvatar();
        connectionManager.register();
        deviceProtocolHandler.setListener(getDPHListener());

        if (bleManager != null) {
            bleManager.setListener(this);
        }
        loadStoredLogsForToday();

        if (preferenceManager != null && bleManager != null) {
            boolean newTelemetryState = preferenceManager.isTelemetryEnabled();
            if (newTelemetryState != isTelemetryEnabled) {
                handleTelemetryToggle(newTelemetryState);
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        isAppInForeground = false;
        connectionManager.unregister();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        backgroundExecutor.shutdown();
        if (dbHelper != null) dbHelper.close();

        if (bleManager != null) {
            bleManager.setListener(null);
        }
    }

    @Override
    public void onLog(String message) {
        AppLogger.logToDatabaseAndLogcat(this, TAG, message);
        if (!isAppInForeground) return;
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            String timeStamp = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
            SpannableString styledLog = AppLogger.formatLogLine("[" + timeStamp + "] " + message + "\n");
            txtLog.append(styledLog);
            if (scrollLog != null) scrollLog.post(() -> scrollLog.fullScroll(View.FOCUS_DOWN));
        });
    }

    @Override
    public void onDataReceived(String macAddress, byte[] rawData) {
        if (deviceProtocolHandler != null) deviceProtocolHandler.parseIncomingData(macAddress, rawData);
    }

    // --- Actions & Helpers ---
    private void handleStartAction(Vehicle vehicle) {
        long actionStartedAt = System.currentTimeMillis();
        vehicleAdapter.triggerCooldown(vehicle, 1000);

        var request = new CmdRequestDto(
                vehicle.getMacAddress(),
                CommandActionType.PRIMARY,
                false,
                resultPayload -> handleCommandResult(resultPayload, false),
                actionStartedAt,
                CommandSource.PHONE
        );
        bleCommandManager.sendCommand(request, vehicle);
    }

    private void handleStopAction(Vehicle vehicle) {
        long actionStartedAt = System.currentTimeMillis();
        vehicleAdapter.triggerCooldown(vehicle, 1000);

        var request = new CmdRequestDto(
                vehicle.getMacAddress(),
                CommandActionType.SECONDARY,
                false,
                resultPayload -> handleCommandResult(resultPayload, false),
                actionStartedAt,
                CommandSource.PHONE
        );
        bleCommandManager.sendCommand(request, vehicle);
    }

    private void handlePowerSwitchAction(Vehicle vehicle, boolean switchState) {
        long actionStartedAt = System.currentTimeMillis();

        var request = new CmdRequestDto(
                vehicle.getMacAddress(),
                CommandActionType.TERTIARY,
                switchState,
                resultPayload -> handlePowerSwitchResult(vehicle, switchState, resultPayload),
                actionStartedAt,
                CommandSource.PHONE
        );
        bleCommandManager.sendCommand(request, vehicle);
    }

    private void handleCommandResult(CmdExecResultData resultPayload, boolean isWatch) {
        onLog((isWatch ? "[WATCH RX] " : "") + "Command: " + resultPayload.getExecutedCommand() + " | " + resultPayload.getResult() + " | TimeTaken: " + resultPayload.getTimeTaken() + "ms");

        if (isWatch) {
            // isWatch is always false
//            FeedbackUtils.sendCmdResultAckToWatch(this, resultPayload.getResult());
        } else if (Constants.COMMAND_SUCCESS.equals(resultPayload.getResult())) {
            FeedbackUtils.triggerDoubleVibrate(this);
        }
    }

    private void handleReconnect(Vehicle vehicle) {
        onLog("Manual reconnect requested...");
        ConnectionStateRepository.getInstance().updateState(vehicle.getMacAddress(), ConnectionState.RECONNECTING, "Reconnecting");
        bleManager.disconnect(vehicle.getMacAddress());
        bleManager.connect(vehicle.getMacAddress(), preferenceManager.isAutoConnectEnabled());
        bleManager.refreshVehiclesScan();
    }

    private void handlePowerSwitchResult(Vehicle vehicle, boolean attemptedState, CmdExecResultData resultPayload) {
        handleCommandResult(resultPayload, false);

        boolean isSuccess = Constants.COMMAND_SUCCESS.equals(resultPayload.getResult());

        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (!isSuccess) {
                vehicle.setPoweredOn(!attemptedState);
                onLog("[" + vehicle.getName() + "] Power switch command failed/timed out. Reverting toggle.");
            } else {
                vehicle.setPoweredOn(attemptedState);
            }

            List<VehicleWithSettings> currentList = vehicleAdapter.getCurrentList();
            for (int i = 0; i < currentList.size(); i++) {
                VehicleWithSettings item = currentList.get(i);
                if (item.getVehicle() != null && item.getVehicle().getId().equals(vehicle.getId())) {
                    vehicleAdapter.notifyItemChanged(i);
                    break;
                }
            }
        });
    }

    private void handleTelemetryToggle(boolean isChecked) {
        isTelemetryEnabled = isChecked;

        List<VehicleWithSettings> currentList = vehicleAdapter.getCurrentList();
        if (currentList != null && bleManager != null) {
            for (int i = 0; i < currentList.size(); i++) {
                VehicleWithSettings item = currentList.get(i);
                if (item != null && item.getVehicle() != null) {
                    Vehicle vehicle = item.getVehicle();
                    BleDeviceSession session = bleManager.getSession(vehicle.getMacAddress());

                    if (session != null && session.isConnected()) {
                        session.syncTelemetryState(isChecked);
                        if (!isChecked) {
                            vehicle.setVoltage("--.--V");
                            vehicleAdapter.notifyItemChanged(i);
                        }
                    }
                }
            }
        }

        preferenceManager.setTelemetryEnabled(isChecked);
    }

    private void checkPermissionsAndConnect() {
        if (!PermissionUtils.hasBluetoothPermissions(this) || !PermissionUtils.hasNotificationPermissions(this)) {
            requestPermissionsLauncher.launch(PermissionUtils.getRequiredPermissions());
            return;
        }
        if (!preferenceManager.isForegroundServiceEnabled()) {
            bleManager.startMultiVehicleScan();
        }
    }

    private void loadStoredLogsForToday() {
        if (dbHelper == null) return;

        txtLog.setText("");

        backgroundExecutor.execute(() -> {
            List<String> todayLogs = dbHelper.getTodayLogs();

            if (todayLogs != null && !todayLogs.isEmpty()) {
                int totalLogs = todayLogs.size();
                int startIndex = Math.max(0, totalLogs - 100);
                List<String> recentLogs = todayLogs.subList(startIndex, totalLogs);

                SpannableStringBuilder builder = new SpannableStringBuilder();
                for (String log : recentLogs) {
                    builder.append(AppLogger.formatLogLine(log + "\n"));
                }

                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    txtLog.setText(builder);
                    if (scrollLog != null) {
                        scrollLog.post(() -> scrollLog.fullScroll(View.FOCUS_DOWN));
                    }
                });
            }
        });
    }

    private void pruneOldDatabaseRecords() {
        long thirtyDaysAgoMillis = System.currentTimeMillis() - (30L * 24L * 60L * 60L * 1000L);
        if (dbHelper != null) {
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                if (isFinishing() || isDestroyed()) return;
                backgroundExecutor.execute(() -> {
                    if (dbHelper != null) {
                        dbHelper.deleteOldRecords(thirtyDaysAgoMillis);
                    }
                });
            }, 20000);
        }

        backgroundExecutor.execute(() -> commandLogRepository.pruneOldLogs());
    }

    private void showPopupMenu(View v) {
        PopupMenu popup = new PopupMenu(MainActivity.this, v);
        popup.getMenu().add(0, 1, 0, "Manage Vehicles");
        popup.getMenu().add(0, 2, 1, "Settings");
        popup.getMenu().add(0, 3, 2, "About & Credits");
        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == 1) { editConfigLauncher.launch(new Intent(this, EditConfigActivity.class)); return true; }
            else if (id == 2) { settingsLauncher.launch(new Intent(this, SettingsActivity.class)); return true; }
            else if (id == 3) { showAboutDialog(); return true; }
            return false;
        });
        popup.show();
    }

    private void showAboutDialog() {
        String credits = "App Version: " + BuildConfig.VERSION_NAME
                + "\n\nLauncher Icon by Satawat Anukul"
                + "\n\n3D Model Image:"
                + "\n\"2022 Hyundai i20 Asta\" by Ddiaz Design"
                + "\nLicense: CC BY-NC-SA 4.0"
                + "\nhttps://creativecommons.org/licenses/by-nc-sa/4.0/"
                + "\nModified: Cropped/resized for app UI.";

        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("About & Credits")
                .setMessage(credits)
                .setPositiveButton("OK", (d, w) -> d.dismiss())
                .show();
    }

    private void checkFirstRunOrNoVehicles() {
        vehicleRepository.getAllVehiclesAsync(vehicles -> {
            if (isFinishing() || isDestroyed()) return;
            if (vehicles == null || vehicles.isEmpty()) {
                onLog("No vehicles found. Launching initial configuration...");
                accountAccessLauncher.launch(new Intent(this, AccountAccessActivity.class));
            }
        });
    }

    private final DeviceProtocolHandler.ProtocolListener protocolListener =
            new DeviceProtocolHandler.ProtocolListener() {
                @Override
                public void onVoltageReady(String mac, float voltage) {
                    if (!isTelemetryEnabled || mac == null) return;
                    long now = System.currentTimeMillis();

                    backgroundExecutor.execute(() -> {
                        if (dbHelper != null) {
                            dbHelper.insertReading(mac, now, voltage);
                        }
                    });

                    if (!isAppInForeground) return;
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        List<VehicleWithSettings> currentList = vehicleAdapter.getCurrentList();
                        if (currentList == null) return;
                        for (int i = 0; i < currentList.size(); i++) {
                            VehicleWithSettings item = currentList.get(i);
                            if (item != null && item.getVehicle() != null
                                    && mac.equalsIgnoreCase(item.getVehicle().getMacAddress())) {
                                item.getVehicle().setVoltage(String.format(Locale.getDefault(), "%.2fV", voltage));
                                vehicleAdapter.notifyItemChanged(i, VehicleAdapter.PAYLOAD_VOLTAGE);
                                break;
                            }
                        }
                    });
                }

                @Override
                public void onProtocolLog(String message) {
                    onLog(message);
                }

                @Override
                public void onPowerStateReceived(String macAddress, boolean isPoweredOn) {
                    if (!isAppInForeground || macAddress == null) return;
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        List<VehicleWithSettings> currentList = vehicleAdapter.getCurrentList();
                        if (currentList == null) return;
                        for (int i = 0; i < currentList.size(); i++) {
                            VehicleWithSettings item = currentList.get(i);
                            if (item != null && item.getVehicle() != null
                                    && macAddress.equalsIgnoreCase(item.getVehicle().getMacAddress())) {
                                item.getVehicle().setPoweredOn(isPoweredOn);
                                vehicleAdapter.notifyItemChanged(i);
                                break;
                            }
                        }
                    });
                }

                @Override
                public void onSlotReceived(String macAddress, int slotId, int role) {
                    if (macAddress == null || isFinishing() || isDestroyed()) return;

                    vehicleRepository.getVehicleByMacAsync(macAddress, vehicle -> {
                        if (vehicle == null || isFinishing() || isDestroyed()) return;

                        AuthRole authRole = AuthRole.fromCode(role);
                        vehicleAccessRepository.updateStatusBySlotId(
                                vehicle.getId(),
                                slotId,
                                authRole,
                                null
                        );
                    });
                }
            };

    public DeviceProtocolHandler.ProtocolListener getDPHListener() {
        return protocolListener;
    }

    private void refreshProfileAvatar() {
        if (imgProfileIcon == null) return;

        FirebaseUser currentUser = firebaseAuth != null ? firebaseAuth.getCurrentUser() : null;
        Uri authPhotoUri = currentUser != null ? currentUser.getPhotoUrl() : null;

        if (accountAccessRepository != null) {
            accountAccessRepository.getOwnerAccountAsync(ownerAccount -> {
                if (isFinishing() || isDestroyed() || imgProfileIcon == null) return;
                if (ownerAccount == null) {
                    renderProfileAvatar(null);
                    return;
                }
                renderProfileAvatar(authPhotoUri);
            });
        } else {
            renderProfileAvatar(authPhotoUri);
        }
    }

    private void renderProfileAvatar(@Nullable Uri photoUri) {
        if (imgProfileIcon == null) return;
        OwnerAvatarHelper.loadAvatar(
                this,
                imgProfileIcon,
                photoUri,
                R.drawable.ic_person,
                R.color.accent_blue,
                2
        );
    }
}