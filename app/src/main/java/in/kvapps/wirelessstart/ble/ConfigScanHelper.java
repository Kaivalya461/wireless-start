package in.kvapps.wirelessstart.ble;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

import in.kvapps.wirelessstart.R;
import in.kvapps.wirelessstart.adapter.ScannedDeviceAdapter;

public class ConfigScanHelper {
    private static final String TAG = "ConfigScanHelper";
    public static final int REQUEST_CODE_PERMISSIONS = 101;
    private static final int SCAN_TIMEOUT_MS = 10000;

    private final AppCompatActivity activity;
    private final OnDeviceSelectedListener listener;

    private BluetoothLeScanner bluetoothLeScanner;
    private ScannedDeviceAdapter scanAdapter;
    private final ArrayList<BluetoothDevice> scannedDevices = new ArrayList<>();

    private AlertDialog scanDialog;
    private View scanDialogView;
    private boolean isScanning = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable scanTimeoutRunnable = this::handleScanTimeout;

    public interface OnDeviceSelectedListener {
        void onDeviceSelected(BluetoothDevice device);
    }

    public ConfigScanHelper(AppCompatActivity activity, OnDeviceSelectedListener listener) {
        this.activity = activity;
        this.listener = listener;

        BluetoothAdapter bluetoothAdapter = BluetoothAdapter.getDefaultAdapter();
        if (bluetoothAdapter != null) {
            bluetoothLeScanner = bluetoothAdapter.getBluetoothLeScanner();
        }
    }

    public void checkPermissionsAndScan() {
        ArrayList<String> permissionsNeeded = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (activity.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED)
                permissionsNeeded.add(Manifest.permission.BLUETOOTH_SCAN);
            if (activity.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                permissionsNeeded.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else {
            if (activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
                permissionsNeeded.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }

        if (!permissionsNeeded.isEmpty()) {
            activity.requestPermissions(permissionsNeeded.toArray(new String[0]), REQUEST_CODE_PERMISSIONS);
            return;
        }
        startBleScan();
    }

    public void startBleScan() {
        if (bluetoothLeScanner == null) {
            Toast.makeText(activity, "BLE Scanning not supported on this device", Toast.LENGTH_SHORT).show();
            return;
        }

        scannedDevices.clear();
        scanAdapter = new ScannedDeviceAdapter(activity, scannedDevices);

        scanDialogView = LayoutInflater.from(activity).inflate(R.layout.dialog_scan_progress, null);
        ProgressBar progressBar = scanDialogView.findViewById(R.id.progress_bar_scan);
        if (progressBar != null) progressBar.setVisibility(View.VISIBLE);

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(activity);
        builder.setCustomTitle(scanDialogView);
        builder.setAdapter(scanAdapter, (dialog, which) -> {
            BluetoothDevice selectedDevice = scannedDevices.get(which);
            if (listener != null) {
                listener.onDeviceSelected(selectedDevice);
            }
            stopBleScan();
        });

        builder.setNeutralButton("Rescan", null);
        builder.setOnCancelListener(dialog -> stopBleScan());

        scanDialog = builder.create();
        scanDialog.show();

        scanDialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> executeBleScanCycle());
        executeBleScanCycle();
    }

    private void executeBleScanCycle() {
        handler.removeCallbacks(scanTimeoutRunnable);
        stopBleScan();

        scannedDevices.clear();
        if (scanAdapter != null) scanAdapter.notifyDataSetChanged();

        if (scanDialogView != null) {
            ProgressBar pb = scanDialogView.findViewById(R.id.progress_bar_scan);
            TextView title = scanDialogView.findViewById(R.id.text_scan_title);
            if (pb != null) pb.setVisibility(View.VISIBLE);
            if (title != null) title.setText("Scanning for new vehicles...");
        }

        isScanning = true;
        ScanSettings settings = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        List<ScanFilter> filters = new ArrayList<>();
        filters.add(new ScanFilter.Builder().setServiceUuid(new ParcelUuid(BleManager.SERVICE_UUID)).build());

        try {
            bluetoothLeScanner.startScan(filters, settings, scanCallback);
        } catch (SecurityException e) {
            Toast.makeText(activity, "Bluetooth scan permission denied", Toast.LENGTH_SHORT).show();
            return;
        }

        handler.postDelayed(scanTimeoutRunnable, SCAN_TIMEOUT_MS);
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            super.onScanResult(callbackType, result);
            BluetoothDevice device = result.getDevice();
            if (!scannedDevices.contains(device)) {
                scannedDevices.add(device);
                if (scanAdapter != null) {
                    activity.runOnUiThread(scanAdapter::notifyDataSetChanged);
                }
            }
        }
    };

    public void stopBleScan() {
        handler.removeCallbacks(scanTimeoutRunnable);
        if (isScanning && bluetoothLeScanner != null) {
            isScanning = false;
            try {
                bluetoothLeScanner.stopScan(scanCallback);
            } catch (SecurityException e) {
                Log.e(TAG, "Security exception stopping scan", e);
            }
        }

        if (scanDialogView != null) {
            ProgressBar progressBar = scanDialogView.findViewById(R.id.progress_bar_scan);
            TextView scanTitleText = scanDialogView.findViewById(R.id.text_scan_title);
            if (progressBar != null) progressBar.setVisibility(View.GONE);
            if (scanTitleText != null && !scanTitleText.getText().toString().contains("10s")) {
                scanTitleText.setText("Select Device");
            }
        }
    }

    private void handleScanTimeout() {
        stopBleScan();
        if (scanDialog != null && scanDialog.isShowing() && scanDialogView != null) {
            ProgressBar progressBar = scanDialogView.findViewById(R.id.progress_bar_scan);
            TextView scanTitleText = scanDialogView.findViewById(R.id.text_scan_title);
            if (progressBar != null) progressBar.setVisibility(View.GONE);
            if (scanTitleText != null) scanTitleText.setText("Scan Finished.");
        }
    }
}