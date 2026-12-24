package in.kvapps.wirelessstart;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.slider.Slider;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.inject.Inject;

import dagger.hilt.android.AndroidEntryPoint;
import in.kvapps.wirelessstart.adapter.VehicleConfigAdapter;
import in.kvapps.wirelessstart.ble.BleDeviceSession;
import in.kvapps.wirelessstart.ble.BleManager;
import in.kvapps.wirelessstart.ble.ConnectionStateRepository;
import in.kvapps.wirelessstart.ble.VehicleDistanceManager;
import in.kvapps.wirelessstart.ble.VehicleEventRepository;
import in.kvapps.wirelessstart.ble.security.TrustedUserStore;
import in.kvapps.wirelessstart.data.PreferenceManager;
import in.kvapps.wirelessstart.enums.AuthRole;
import in.kvapps.wirelessstart.shared.enums.VehicleControlType;
import in.kvapps.wirelessstart.enums.VehicleEventType;
import in.kvapps.wirelessstart.helper.WirelessStartFirestoreHelper;
import in.kvapps.wirelessstart.model.AccountAccessEntity;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleSettings;
import in.kvapps.wirelessstart.repository.AccountAccessRepository;
import in.kvapps.wirelessstart.repository.VehicleAccessRepository;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.util.UiUtils;
import in.kvapps.wirelessstart.util.VehicleCloudSync;

@AndroidEntryPoint
public class EditConfigActivity extends AppCompatActivity {
    private static final String TAG = "EditConfigActivity";

    // UI Views
    private MaterialButton btnAddVehicle, btnSaveSettings;
    private TextView tvSelectedVehicleName;
    private TextView txtStartVal, txtStopVal, txtConnectRssiVal, txtDisconnectRssiVal;
    private Slider sliderStart, sliderStop, sliderConnectRssi, sliderDisconnectRssi;
    private LinearLayout layoutStartPulseContainer, layoutStopPulseContainer;
    private View dividerStart, dividerStop;
    private NestedScrollView nestedScrollView;
    private MaterialCardView cardVehicleSettings;
    private RecyclerView recyclerViewVehicles;

    // Managers & Repositories
    @Inject PreferenceManager prefs;
    @Inject VehicleRepository vehicleRepository;
    @Inject BleManager bleManager;
    @Inject VehicleDistanceManager vehicleDistanceManager;
    @Inject AccountAccessRepository accountAccessRepository;
    @Inject VehicleAccessRepository vehicleAccessRepository;
    @Inject TrustedUserStore trustedUserStore;
    @Inject VehicleCloudSync vehicleCloudSync;
    private VehicleConfigAdapter vehicleConfigAdapter;

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private String selectedVehicleId = null;

    // Slider defaults & constraints
    private float initialStartValue, initialStopValue;
    private float initialConnectRssiValue, initialDisconnectRssiValue;
    private float startSliderMin, stopSliderMin;
    private float startSliderDefault, stopSliderDefault;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_edit_config);

        initViews();
        setupResourcesData();
        setupVehicleRecyclerView();
        loadInitialVehiclesAndSelection();
        setupListeners();
    }

    private void initViews() {
        btnAddVehicle = findViewById(R.id.btn_add_vehicle);
        cardVehicleSettings = findViewById(R.id.card_vehicle_settings);
        recyclerViewVehicles = findViewById(R.id.recycler_vehicles);
        nestedScrollView = findViewById(R.id.nested_scroll_view);

        layoutStartPulseContainer = findViewById(R.id.layout_start_pulse_container);
        layoutStopPulseContainer = findViewById(R.id.layout_stop_pulse_container);
        dividerStart = findViewById(R.id.divider_start);
        dividerStop = findViewById(R.id.divider_stop);

        tvSelectedVehicleName = findViewById(R.id.tv_selected_vehicle_name);
        sliderStart = findViewById(R.id.slider_start);
        sliderStop = findViewById(R.id.slider_stop);
        sliderConnectRssi = findViewById(R.id.slider_connect_rssi);
        sliderDisconnectRssi = findViewById(R.id.slider_disconnect_rssi);

        txtStartVal = findViewById(R.id.txt_start_duration_value);
        txtStopVal = findViewById(R.id.txt_stop_duration_value);
        txtConnectRssiVal = findViewById(R.id.txt_connect_rssi_value);
        txtDisconnectRssiVal = findViewById(R.id.txt_disconnect_rssi_value);
        btnSaveSettings = findViewById(R.id.btn_save_settings);
    }

    private void setupListeners() {
        btnAddVehicle.setOnClickListener(v -> {
            Intent intent = new Intent(this, AccountAccessActivity.class);
            startActivity(intent);
        });
        btnSaveSettings.setOnClickListener(v -> saveVehicleSettings());

        // Sliders change listeners
        sliderStart.addOnChangeListener((slider, value, fromUser) -> {
            updateDurationLabel(txtStartVal, value);
            if (fromUser) updateSaveSettingsButtonState();
        });
        sliderStop.addOnChangeListener((slider, value, fromUser) -> {
            updateDurationLabel(txtStopVal, value);
            if (fromUser) updateSaveSettingsButtonState();
        });
        sliderConnectRssi.addOnChangeListener((slider, value, fromUser) -> {
            updateRssiLabel(txtConnectRssiVal, value);
            if (fromUser) updateSaveSettingsButtonState();
        });
        sliderDisconnectRssi.addOnChangeListener((slider, value, fromUser) -> {
            updateRssiLabel(txtDisconnectRssiVal, value);
            if (fromUser) updateSaveSettingsButtonState();
        });
    }

    private void setupResourcesData() {
        android.util.TypedValue outValue = new android.util.TypedValue();
        getResources().getValue(R.dimen.start_slider_min_value, outValue, true);
        startSliderMin = outValue.getFloat();
        getResources().getValue(R.dimen.stop_slider_min_value, outValue, true);
        stopSliderMin = outValue.getFloat();
        getResources().getValue(R.dimen.start_slider_default_value, outValue, true);
        startSliderDefault = outValue.getFloat();
        getResources().getValue(R.dimen.stop_slider_default_value, outValue, true);
        stopSliderDefault = outValue.getFloat();
    }

    private void setupVehicleRecyclerView() {
        recyclerViewVehicles.setLayoutManager(new LinearLayoutManager(this));

        vehicleConfigAdapter = new VehicleConfigAdapter(Collections.emptyList(), selectedVehicleId, new VehicleConfigAdapter.OnVehicleActionListener() {
            @Override
            public void onSelect(Vehicle vehicle) {
                ioExecutor.execute(() -> {
                    vehicleRepository.setDefaultVehicle(vehicle.getId());
                    List<Vehicle> updatedList = vehicleRepository.getAllVehiclesWithLiveState(TAG);
                    VehicleSettings settings = vehicleRepository.getSettingsForVehicle(vehicle.getId());

                    mainHandler.post(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        applyVehicleSelectionUi(vehicle, updatedList, settings);
                        btnSaveSettings.setVisibility(View.VISIBLE);
                        setResult(RESULT_OK);
                    });
                });
            }

            @Override
            public void onDelete(Vehicle vehicle) {
                confirmDeleteVehicle(vehicle);
            }
        });

        recyclerViewVehicles.setAdapter(vehicleConfigAdapter);
    }

    private void loadInitialVehiclesAndSelection() {
        ioExecutor.execute(() -> {
            List<Vehicle> vehicles = vehicleRepository.getAllVehiclesWithLiveState(TAG);
            Vehicle initialVehicle = vehicleRepository.getDefaultVehicle();
            if (initialVehicle == null && vehicles != null && !vehicles.isEmpty()) {
                initialVehicle = vehicles.get(0);
            }

            VehicleSettings settings = (initialVehicle != null)
                    ? vehicleRepository.getSettingsForVehicle(initialVehicle.getId())
                    : null;

            final Vehicle targetVehicle = initialVehicle;
            final List<Vehicle> finalVehicles = vehicles != null ? vehicles : Collections.emptyList();

            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                vehicleConfigAdapter.updateData(finalVehicles, targetVehicle != null ? targetVehicle.getId() : null);
                if (targetVehicle != null) {
                    applyVehicleSelectionUi(targetVehicle, finalVehicles, settings);
                }
            });
        });
    }

    private void confirmDeleteVehicle(@NonNull Vehicle vehicle) {
        if (isFinishing() || isDestroyed()) return;

        String name = (vehicle.getName() != null && !vehicle.getName().isEmpty())
                ? vehicle.getName()
                : "this vehicle";
        String mac = vehicle.getMacAddress();
        boolean isConnected = mac != null && bleManager != null && bleManager.isConnected(mac);

        String baseMessage = isConnected
                ? ""
                : "Note: Connect vehicle to clear ownership and cloud copy.";

        UiUtils.showDeleteVehicleConfirmWithResetOption(
                this,
                "Delete " + name + "?",
                baseMessage,
                isConnected,
                resetOwnership -> deleteVehicle(vehicle, resetOwnership)
        );
    }

    private void deleteVehicle(@NonNull Vehicle vehicle, boolean resetOwnershipOnFirmware) {
        ioExecutor.execute(() -> {
            String mac = vehicle.getMacAddress();
            Log.i(TAG, "deleteVehicle -> id: " + vehicle.getId() + ", resetOwner: " + resetOwnershipOnFirmware);

            BleDeviceSession session = (bleManager != null) ? bleManager.getSession(mac) : null;
            if (resetOwnershipOnFirmware && session != null && bleManager.isConnected(mac)) {
                session.resetAllSlots();
            }

            if (resetOwnershipOnFirmware
                    && vehicleCloudSync != null
                    && vehicleAccessRepository != null
                    && accountAccessRepository != null) {
                AccountAccessEntity activeAccount = accountAccessRepository.getOwnerAccount();
                if (activeAccount != null) {
                    String normalizedEmail = WirelessStartFirestoreHelper.normalizeEmail(activeAccount.getEmail());
                    vehicleAccessRepository.findByVehicleIdAndUserEmail(vehicle.getId(), normalizedEmail, vehicleAccess -> {
                        AuthRole role = (vehicleAccess != null)
                                ? AuthRole.fromString(vehicleAccess.getRole())
                                : AuthRole.UNKNOWN;

                        vehicleCloudSync.processDeleteVehicle(mac, role, new VehicleCloudSync.ActionCallback() {
                            @Override
                            public void onSuccess() {
                                Log.d(TAG, "Cloud vehicle deleted: " + mac);
                            }

                            @Override
                            public void onError(@NonNull String message) {
                                Log.e(TAG, "Cloud vehicle delete error: " + message);
                            }
                        });
                    });
                }
            }

            // 3. Delete local Room records & trusted store entries on ioExecutor
            if (vehicleAccessRepository != null && accountAccessRepository != null) {
                AccountAccessEntity activeAccount = accountAccessRepository.getOwnerAccount();
                if (activeAccount != null) {
                    vehicleAccessRepository.deleteAccessForVehicle(activeAccount.getEmail(), vehicle.getId());
                }
            }
            vehicleRepository.deleteVehicle(vehicle);
            if (trustedUserStore != null) {
                trustedUserStore.removeByMac(mac);
            }
            VehicleEventRepository.getInstance().emitEvent(vehicle.getMacAddress(), VehicleEventType.VEHICLE_DELETED);

            // 4. Refresh UI on main thread
            refreshUiAfterVehicleDeleted(vehicle);
        });
    }

    private void applyVehicleSelectionUi(Vehicle vehicle, List<Vehicle> vehicles, VehicleSettings settings) {
        selectedVehicleId = vehicle.getId();
        tvSelectedVehicleName.setText(vehicle.getName());
        vehicleConfigAdapter.updateData(vehicles, selectedVehicleId);

        if (settings == null) {
            updateSaveSettingsButtonState();
            return;
        }

        VehicleControlType controlType = VehicleControlType.valueOf(settings.getControlType());
        boolean isStartEnabled = settings.isStartEngineEnabled() && VehicleControlType.START_STOP.equals(controlType);
        boolean isStopEnabled = settings.isStopEngineEnabled() && VehicleControlType.START_STOP.equals(controlType);

        // Start Pulse Visibility & Value
        layoutStartPulseContainer.setVisibility(isStartEnabled ? View.VISIBLE : View.GONE);
        if (dividerStart != null) dividerStart.setVisibility(isStartEnabled ? View.VISIBLE : View.GONE);
        if (isStartEnabled) {
            initialStartValue = Math.max(settings.getStartPulseDuration(), startSliderMin);
            sliderStart.setValue(initialStartValue);
            updateDurationLabel(txtStartVal, initialStartValue);
        }

        // Stop Pulse Visibility & Value
        layoutStopPulseContainer.setVisibility(isStopEnabled ? View.VISIBLE : View.GONE);
        if (dividerStop != null) dividerStop.setVisibility(isStopEnabled ? View.VISIBLE : View.GONE);
        if (isStopEnabled) {
            initialStopValue = Math.max(settings.getStopPulseDuration(), stopSliderMin);
            sliderStop.setValue(initialStopValue);
            updateDurationLabel(txtStopVal, initialStopValue);
        }

        // RSSI Thresholds
        initialConnectRssiValue = settings.getConnectRssiThreshold();
        sliderConnectRssi.setValue(initialConnectRssiValue);
        updateRssiLabel(txtConnectRssiVal, initialConnectRssiValue);

        initialDisconnectRssiValue = settings.getDisconnectRssiThreshold();
        sliderDisconnectRssi.setValue(initialDisconnectRssiValue);
        updateRssiLabel(txtDisconnectRssiVal, initialDisconnectRssiValue);

        updateSaveSettingsButtonState();
    }

    private void saveVehicleSettings() {
        if (selectedVehicleId == null) {
            Toast.makeText(this, "No vehicle selected", Toast.LENGTH_SHORT).show();
            return;
        }

        final String targetVehicleId = selectedVehicleId;
        final boolean startVisible = layoutStartPulseContainer.getVisibility() == View.VISIBLE;
        final boolean stopVisible = layoutStopPulseContainer.getVisibility() == View.VISIBLE;
        final int startSliderVal = (int) sliderStart.getValue();
        final int stopSliderVal = (int) sliderStop.getValue();
        final int connectRssi = (int) sliderConnectRssi.getValue();
        final int disconnectRssi = (int) sliderDisconnectRssi.getValue();

        ioExecutor.execute(() -> {
            VehicleSettings currentSettings = vehicleRepository.getSettingsForVehicle(targetVehicleId);
            int startMs = startVisible
                    ? startSliderVal
                    : (currentSettings != null ? currentSettings.getStartPulseDuration() : (int) startSliderDefault);
            int stopMs = stopVisible
                    ? stopSliderVal
                    : (currentSettings != null ? currentSettings.getStopPulseDuration() : (int) stopSliderDefault);

            vehicleRepository.saveVehicleSettings(targetVehicleId, startMs, stopMs, connectRssi, disconnectRssi);

            var vehicle = vehicleRepository.getVehicleById(targetVehicleId);
            // Update the cache threshold value
            if (vehicle != null) {
                vehicleDistanceManager.preloadVehicleThresholds(
                        vehicle.getMacAddress(), connectRssi, disconnectRssi
                );
            }

            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;

                if (bleManager != null) {
                    bleManager.refreshVehiclesScan();
                }

                initialStartValue = sliderStart.getValue();
                initialStopValue = sliderStop.getValue();
                initialConnectRssiValue = sliderConnectRssi.getValue();
                initialDisconnectRssiValue = sliderDisconnectRssi.getValue();

                updateSaveSettingsButtonState();
                Toast.makeText(this, "Vehicle settings saved!", Toast.LENGTH_SHORT).show();
                setResult(RESULT_OK);
            });
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        ioExecutor.shutdown();
    }

    // --- Helpers ---

    private void updateDurationLabel(TextView label, float valueMs) {
        label.setText(String.format(Locale.getDefault(), "%.1fs", valueMs / 1000f));
    }

    private void updateRssiLabel(TextView label, float valueDbm) {
        label.setText(String.format(Locale.getDefault(), "%d dBm", (int) valueDbm));
    }

    private void updateSaveSettingsButtonState() {
        boolean startChanged = (layoutStartPulseContainer.getVisibility() == View.VISIBLE) && (sliderStart.getValue() != initialStartValue);
        boolean stopChanged = (layoutStopPulseContainer.getVisibility() == View.VISIBLE) && (sliderStop.getValue() != initialStopValue);
        boolean connectChanged = sliderConnectRssi.getValue() != initialConnectRssiValue;
        boolean disconnectChanged = sliderDisconnectRssi.getValue() != initialDisconnectRssiValue;

        btnSaveSettings.setEnabled(startChanged || stopChanged || connectChanged || disconnectChanged);
    }

    private void refreshUiAfterVehicleDeleted(Vehicle deletedVehicle) {
        List<Vehicle> updatedList = vehicleRepository.getAllVehiclesWithLiveState(TAG);
        Vehicle nextSelection = (updatedList != null && !updatedList.isEmpty()) ? updatedList.get(0) : null;
        VehicleSettings nextSettings = (nextSelection != null)
                ? vehicleRepository.getSettingsForVehicle(nextSelection.getId())
                : null;

        final List<Vehicle> finalList = updatedList != null ? updatedList : Collections.emptyList();

        mainHandler.post(() -> {
            if (isFinishing() || isDestroyed()) return;

            if (bleManager != null && bleManager.isConnected(deletedVehicle.getMacAddress())) {
                bleManager.disconnect(deletedVehicle.getMacAddress());
            }
            if (bleManager != null) {
                bleManager.refreshVehiclesScan();
            }
            ConnectionStateRepository.getInstance().removeState(deletedVehicle.getMacAddress());

            if (nextSelection != null) {
                applyVehicleSelectionUi(nextSelection, finalList, nextSettings);
            } else {
                selectedVehicleId = null;
                vehicleConfigAdapter.updateData(finalList, null);
                tvSelectedVehicleName.setText("No Vehicle Selected");
            }

            btnSaveSettings.setVisibility(View.VISIBLE);
            Toast.makeText(this, "Vehicle deleted", Toast.LENGTH_SHORT).show();
            setResult(RESULT_OK);
        });
    }
}