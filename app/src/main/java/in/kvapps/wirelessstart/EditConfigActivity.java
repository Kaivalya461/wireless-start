package in.kvapps.wirelessstart;

import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.slider.Slider;
import com.google.android.material.textfield.TextInputEditText;

import java.util.List;
import java.util.Locale;

import in.kvapps.wirelessstart.adapter.VehicleConfigAdapter;
import in.kvapps.wirelessstart.ble.BleManager;
import in.kvapps.wirelessstart.ble.ConfigScanHelper;
import in.kvapps.wirelessstart.ble.ConnectionStateRepository;
import in.kvapps.wirelessstart.ble.VehicleDistanceManager;
import in.kvapps.wirelessstart.data.PreferenceManager;
import in.kvapps.wirelessstart.enums.VehicleControlType;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleSettings;
import in.kvapps.wirelessstart.repository.VehicleRepository;

public class EditConfigActivity extends AppCompatActivity {
    private static final String TAG = "EditConfigActivity";

    // UI Views
    private TextInputEditText inputName, inputMac;
    private MaterialButton btnScan, btnSave, btnAddVehicle, btnSaveSettings;
    private TextView tvCancelAction, tvSelectedVehicleName;
    private TextView txtStartVal, txtStopVal, txtConnectRssiVal, txtDisconnectRssiVal;
    private Slider sliderStart, sliderStop, sliderConnectRssi, sliderDisconnectRssi;
    private LinearLayout layoutStartPulseContainer, layoutStopPulseContainer;
    private View dividerStart, dividerStop;
    private NestedScrollView nestedScrollView;
    private MaterialCardView cardActiveConfig, cardVehicleSettings;
    private RecyclerView recyclerViewVehicles;

    // Managers & Repositories
    private PreferenceManager prefs;
    private VehicleRepository vehicleRepository;
    private BleManager bleManager;
    private ConfigScanHelper configScanHelper;
    private VehicleConfigAdapter vehicleConfigAdapter;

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

        initDependencies();
        initViews();
        setupResourcesData();
        setupVehicleRecyclerView();
        loadInitialSelection();
        setupListeners();
        initConfigScanHelper();
    }

    private void initDependencies() {
        MyApplication app = (MyApplication) getApplication();
        prefs = app.getPreferenceManager();
        bleManager = app.getBleManager();
        vehicleRepository = app.getVehicleRepository();
    }

    private void initViews() {
        inputName = findViewById(R.id.input_edit_name);
        inputMac = findViewById(R.id.input_edit_mac);
        btnScan = findViewById(R.id.btn_scan_ble);
        btnSave = findViewById(R.id.btn_save_config);
        btnAddVehicle = findViewById(R.id.btn_add_vehicle);
        tvCancelAction = findViewById(R.id.tv_cancel_action);
        cardActiveConfig = findViewById(R.id.card_active_config);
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

        cardActiveConfig.setVisibility(View.GONE);
    }

    private void initConfigScanHelper() {
        configScanHelper = new ConfigScanHelper(this, selectedDevice -> {
            try {
                inputMac.setText(selectedDevice.getAddress());
                if (selectedDevice.getName() != null) {
                    inputName.setText(selectedDevice.getName());
                }
            } catch (SecurityException e) {
                Log.e(TAG, "Security exception getting device info", e);
            }
        });
    }

    private void setupListeners() {
        btnScan.setOnClickListener(v -> configScanHelper.checkPermissionsAndScan());
        btnSave.setOnClickListener(v -> saveNewVehicleConfiguration());
        btnAddVehicle.setOnClickListener(v -> enterCreateMode());
        btnSaveSettings.setOnClickListener(v -> saveVehicleSettings());

        tvCancelAction.setOnClickListener(v -> {
            cardActiveConfig.setVisibility(View.GONE);
            cardVehicleSettings.setVisibility(View.VISIBLE);
            btnSaveSettings.setVisibility(View.VISIBLE); // Restore bottom save button
        });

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

        // Focus listener to scroll down when typing
        View.OnFocusChangeListener scrollListener = (v, hasFocus) -> {
            if (hasFocus && nestedScrollView != null) {
                nestedScrollView.postDelayed(() ->
                        nestedScrollView.smoothScrollTo(0, cardActiveConfig.getBottom()), 200);
            }
        };
        inputName.setOnFocusChangeListener(scrollListener);
        inputMac.setOnFocusChangeListener(scrollListener);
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
        List<Vehicle> vehicles = vehicleRepository.getAllVehiclesWithLiveState(TAG);

        vehicleConfigAdapter = new VehicleConfigAdapter(vehicles, selectedVehicleId, new VehicleConfigAdapter.OnVehicleActionListener() {
            @Override
            public void onSelect(Vehicle vehicle) {
                vehicleRepository.setDefaultVehicle(vehicle.getId());
                onVehicleSelected(vehicle);
                cardActiveConfig.setVisibility(View.GONE);
                btnSaveSettings.setVisibility(View.VISIBLE); // Restore bottom save button
                setResult(RESULT_OK);
            }

            @Override
            public void onDelete(Vehicle vehicle) {
                deleteVehicle(vehicle);
            }
        });

        recyclerViewVehicles.setAdapter(vehicleConfigAdapter);
    }

    private void loadInitialSelection() {
        Vehicle selectedVehicle = vehicleRepository.getDefaultVehicle();
        if (selectedVehicle != null) {
            onVehicleSelected(selectedVehicle);
        }
    }

    private void enterCreateMode() {
        if (vehicleRepository.getAllVehicles().size() >= 2) {
            Toast.makeText(this, "Maximum limit of 2 vehicles reached", Toast.LENGTH_SHORT).show();
            cardActiveConfig.setVisibility(View.GONE);
            cardVehicleSettings.setVisibility(View.VISIBLE);
            btnSaveSettings.setVisibility(View.VISIBLE);
            return;
        }

        cardActiveConfig.setVisibility(View.VISIBLE);
        cardVehicleSettings.setVisibility(View.GONE);
        btnSaveSettings.setVisibility(View.GONE); // Hide the bottom save button

        inputName.setText("");
        inputMac.setText("");

        if (nestedScrollView != null) {
            nestedScrollView.post(() -> nestedScrollView.smoothScrollTo(0, cardActiveConfig.getBottom()));
        }
    }

    private void deleteVehicle(Vehicle vehicle) {
        List<Vehicle> currentList = vehicleRepository.getAllVehicles();
        if (currentList.size() <= 1) {
            Toast.makeText(this, "Cannot delete the last remaining vehicle", Toast.LENGTH_SHORT).show();
            return;
        }

        Vehicle defaultVehicle = vehicleRepository.getDefaultVehicle();
        if (defaultVehicle != null && defaultVehicle.getId().equals(vehicle.getId())) {
            Toast.makeText(this, "Cannot delete the Active vehicle", Toast.LENGTH_SHORT).show();
            return;
        }

        if (bleManager.isConnected(vehicle.getMacAddress())) {
            bleManager.disconnect(vehicle.getMacAddress());
        }
        vehicleRepository.deleteVehicle(vehicle);
        bleManager.refreshVehiclesScan();
        ConnectionStateRepository.getInstance().removeState(vehicle.getMacAddress());

        List<Vehicle> updatedList = vehicleRepository.getAllVehiclesWithLiveState(TAG);
        vehicleConfigAdapter.updateData(updatedList, selectedVehicleId);
        cardActiveConfig.setVisibility(View.GONE);
        btnSaveSettings.setVisibility(View.VISIBLE); // Ensure button is restored
        Toast.makeText(this, "Vehicle deleted", Toast.LENGTH_SHORT).show();

        if (!updatedList.isEmpty()) {
            onVehicleSelected(updatedList.get(0));
        }
        setResult(RESULT_OK);
    }

    private void onVehicleSelected(Vehicle vehicle) {
        selectedVehicleId = vehicle.getId();
        tvSelectedVehicleName.setText(vehicle.getName());
        vehicleConfigAdapter.updateData(vehicleRepository.getAllVehiclesWithLiveState(TAG), selectedVehicleId);

        VehicleSettings settings = vehicleRepository.getSettingsForVehicle(selectedVehicleId);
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

    private void saveNewVehicleConfiguration() {
        String name = inputName.getText() != null ? inputName.getText().toString().trim() : "";
        String mac = inputMac.getText() != null ? inputMac.getText().toString().trim() : "";

        if (name.isEmpty() || mac.isEmpty()) {
            Toast.makeText(this, "Please fill in all fields", Toast.LENGTH_SHORT).show();
            return;
        }

        if (vehicleRepository.getAllVehicles().size() >= 2) {
            Toast.makeText(this, "Maximum limit of 2 vehicles reached.", Toast.LENGTH_LONG).show();
            return;
        }

        String newVehicleId = vehicleRepository.addVehicleWithSettings(name, mac, (int) startSliderDefault, (int) stopSliderDefault);
        Toast.makeText(this, "New Vehicle Added!", Toast.LENGTH_SHORT).show();

        List<Vehicle> updatedList = vehicleRepository.getAllVehiclesWithLiveState(TAG);
        vehicleConfigAdapter.updateData(updatedList, newVehicleId);

        Vehicle addedObj = vehicleRepository.getVehicleById(newVehicleId);
        if (addedObj != null) {
            onVehicleSelected(addedObj);
        }

        hideKeyboard();
        cardActiveConfig.setVisibility(View.GONE);
        cardVehicleSettings.setVisibility(View.VISIBLE);
        btnSaveSettings.setVisibility(View.VISIBLE); // Restore bottom save button

        Intent resultIntent = new Intent();
        resultIntent.putExtra("EXTRA_NEW_VEHICLE_ID", newVehicleId);
        setResult(RESULT_OK, resultIntent);
    }

    private void saveVehicleSettings() {
        if (selectedVehicleId == null) {
            Toast.makeText(this, "No vehicle selected", Toast.LENGTH_SHORT).show();
            return;
        }

        VehicleSettings currentSettings = vehicleRepository.getSettingsForVehicle(selectedVehicleId);
        int startMs = (layoutStartPulseContainer.getVisibility() == View.VISIBLE) ?
                (int) sliderStart.getValue() : (currentSettings != null ? currentSettings.getStartPulseDuration() : (int) startSliderDefault);
        int stopMs = (layoutStopPulseContainer.getVisibility() == View.VISIBLE) ?
                (int) sliderStop.getValue() : (currentSettings != null ? currentSettings.getStopPulseDuration() : (int) stopSliderDefault);

        int connectRssi = (int) sliderConnectRssi.getValue();
        int disconnectRssi = (int) sliderDisconnectRssi.getValue();

        vehicleRepository.saveVehicleSettings(selectedVehicleId, startMs, stopMs, connectRssi, disconnectRssi);

        VehicleDistanceManager.getInstance().clearAllVehicleCacheData();
        bleManager.refreshVehiclesScan();

        initialStartValue = sliderStart.getValue();
        initialStopValue = sliderStop.getValue();
        initialConnectRssiValue = sliderConnectRssi.getValue();
        initialDisconnectRssiValue = sliderDisconnectRssi.getValue();

        updateSaveSettingsButtonState();
        Toast.makeText(this, "Vehicle settings saved!", Toast.LENGTH_SHORT).show();
        setResult(RESULT_OK);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (configScanHelper != null) {
            configScanHelper.stopBleScan();
        }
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

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && getCurrentFocus() != null) {
            imm.hideSoftInputFromWindow(getCurrentFocus().getWindowToken(), 0);
        }
    }
}