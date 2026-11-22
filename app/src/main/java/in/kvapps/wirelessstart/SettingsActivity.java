package in.kvapps.wirelessstart;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;

import java.util.List;

import in.kvapps.wirelessstart.ble.BleDeviceSession;
import in.kvapps.wirelessstart.ble.BleForegroundService;
import in.kvapps.wirelessstart.ble.BleManager;
import in.kvapps.wirelessstart.data.PreferenceManager;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.repository.VehicleRepository;

public class SettingsActivity extends AppCompatActivity {

    private PreferenceManager preferenceManager;
    private BleManager bleManager;
    private VehicleRepository vehicleRepository;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private SwitchCompat switchAutoConnect;
    private SwitchCompat switchFailSafe;
    private SwitchCompat switchForegroundService;
    private SwitchCompat switchEngineSchedule;
    private SwitchCompat switchVoltage;
    private SwitchCompat switchAutoDefaultVehicle;
    private SwitchCompat switchSyncWatch;

    private boolean initialAutoConnect;
    private boolean initialFailSafe;
    private boolean initialForegroundService;
    private boolean initialEngineSchedule;
    private boolean initialVoltage;
    private boolean initialAutoDefaultVehicle;
    private boolean initialSyncWatch;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        initDependencies();
        initUiViews();
        loadStoredPreferences();
        setupListeners();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
    }

    private void initDependencies() {
        MyApplication app = (MyApplication) getApplication();
        preferenceManager = app.getPreferenceManager();
        bleManager = app.getBleManager();
        vehicleRepository = app.getVehicleRepository();
    }

    private void initUiViews() {
        switchAutoConnect = findViewById(R.id.switch_auto_connect);
        switchFailSafe = findViewById(R.id.switch_fail_safe);
        switchForegroundService = findViewById(R.id.switch_foreground_service);
        switchEngineSchedule = findViewById(R.id.switch_engine_schedule);
        switchVoltage = findViewById(R.id.switch_voltage);
        switchAutoDefaultVehicle = findViewById(R.id.switch_auto_default_vehicle);
        switchSyncWatch = findViewById(R.id.switch_sync_watch);
    }

    private void loadStoredPreferences() {
        if (preferenceManager != null) {
            initialAutoConnect = preferenceManager.isAutoConnectEnabled();
            initialFailSafe = preferenceManager.isFailSafeEnabled();
            initialForegroundService = preferenceManager.isForegroundServiceEnabled();
            initialEngineSchedule = preferenceManager.isEngineScheduleEnabled();
            initialVoltage = preferenceManager.isTelemetryEnabled();
            initialAutoDefaultVehicle = preferenceManager.isAutoDefaultVehicleEnabled();
            initialSyncWatch = preferenceManager.isWatchSyncEnabled();

            switchAutoConnect.setChecked(initialAutoConnect);
            switchFailSafe.setChecked(initialFailSafe);
            switchForegroundService.setChecked(initialForegroundService);
            switchEngineSchedule.setChecked(initialEngineSchedule);
            switchVoltage.setChecked(initialVoltage);
            switchAutoDefaultVehicle.setChecked(initialAutoDefaultVehicle);
            switchSyncWatch.setChecked(initialSyncWatch);
        }
    }

    private void setupListeners() {
        switchAutoConnect.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (preferenceManager != null) preferenceManager.setAutoConnectEnabled(isChecked);
        });

        switchFailSafe.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (preferenceManager != null) {
                preferenceManager.setFailSafeEnabled(isChecked);
            }
            syncFailSafeForAllVehicles(isChecked);
        });

        switchForegroundService.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (preferenceManager != null) {
                preferenceManager.setForegroundServiceEnabled(isChecked);
                if (isChecked) {
                    startForegroundService(new Intent(SettingsActivity.this, BleForegroundService.class));
                } else {
                    stopService(new Intent(SettingsActivity.this, BleForegroundService.class));
                }
            }
        });

        switchVoltage.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (preferenceManager != null) preferenceManager.setTelemetryEnabled(isChecked);
        });

        switchAutoDefaultVehicle.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (preferenceManager != null) {
                preferenceManager.setAutoDefaultVehicleEnabled(isChecked);
            }
        });

        switchSyncWatch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (preferenceManager != null) {
                preferenceManager.setWatchSyncEnabled(isChecked);
            }
        });

        setupScheduledEngineRunListener();
    }

    private void syncFailSafeForAllVehicles(boolean enabled) {
        if (vehicleRepository == null || bleManager == null) {
            return;
        }
        vehicleRepository.getAllVehiclesAsync(vehicles -> applyToConnectedVehicles(vehicles, session ->
                session.syncFailSafeState(enabled)));
    }

    private void setupScheduledEngineRunListener() {
        switchEngineSchedule.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (preferenceManager != null) {
                preferenceManager.setEngineScheduleEnabled(isChecked);
            }
            if (isChecked || vehicleRepository == null || bleManager == null) {
                return;
            }

            vehicleRepository.getAllVehiclesAsync(vehicles -> applyToConnectedVehicles(vehicles, session -> {
                session.sendScheduledEpoch(0);
                mainHandler.postDelayed(() -> {
                    if (session.isConnected()) {
                        session.requestScheduleFromEsp32();
                    }
                }, 500);
            }));
        });
    }

    private void applyToConnectedVehicles(List<Vehicle> vehicles, @NonNull SessionAction action) {
        if (vehicles == null || vehicles.isEmpty() || bleManager == null) {
            return;
        }
        for (Vehicle vehicle : vehicles) {
            if (vehicle == null || vehicle.getMacAddress() == null) {
                continue;
            }
            BleDeviceSession session = bleManager.getSession(vehicle.getMacAddress());
            if (session != null && session.isConnected()) {
                action.run(session);
            }
        }
    }

    @FunctionalInterface
    private interface SessionAction {
        void run(@NonNull BleDeviceSession session);
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    @Override
    public void finish() {
        boolean hasChanges = (switchAutoConnect.isChecked() != initialAutoConnect) ||
                (switchFailSafe.isChecked() != initialFailSafe) ||
                (switchForegroundService.isChecked() != initialForegroundService) ||
                (switchEngineSchedule.isChecked() != initialEngineSchedule) ||
                (switchVoltage.isChecked() != initialVoltage) ||
                (switchAutoDefaultVehicle.isChecked() != initialAutoDefaultVehicle) ||
                (switchSyncWatch.isChecked() != initialSyncWatch);

        if (hasChanges) {
            setResult(RESULT_OK);
        } else {
            setResult(RESULT_CANCELED);
        }

        super.finish();
    }
}