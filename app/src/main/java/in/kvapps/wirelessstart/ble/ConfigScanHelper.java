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
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import in.kvapps.wirelessstart.helper.ScanVehiclesBottomSheet;
import in.kvapps.wirelessstart.model.BleDeviceItem;

public class ConfigScanHelper {

    private static final String TAG = "ConfigScanHelper";
    public static final int REQUEST_CODE_PERMISSIONS = 101;
    private static final int SCAN_TIMEOUT_MS = 10000;

    private final AppCompatActivity activity;
    private final OnDeviceConnectListener listener;

    private BluetoothLeScanner bluetoothLeScanner;
    private final Map<String, BluetoothDevice> devicesByMac = new HashMap<>();
    private final Set<String> existingMacAddresses = new HashSet<>();

    @Nullable
    private ScanVehiclesBottomSheet activeSheet;
    private boolean isScanning = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable scanTimeoutRunnable = this::handleScanTimeout;

    public interface OnDeviceConnectListener {
        void onDeviceConnectRequested(@NonNull BluetoothDevice device,
                                      @NonNull BleDeviceItem item,
                                      @NonNull ScanVehiclesBottomSheet sheet);
        void onEnterManuallyRequested(@NonNull ScanVehiclesBottomSheet sheet);
    }

    public ConfigScanHelper(@NonNull AppCompatActivity activity,
                            @NonNull OnDeviceConnectListener listener) {
        this.activity = activity;
        this.listener = listener;

        BluetoothAdapter bluetoothAdapter = BluetoothAdapter.getDefaultAdapter();
        if (bluetoothAdapter != null) {
            bluetoothLeScanner = bluetoothAdapter.getBluetoothLeScanner();
        }
    }

    public void setExistingMacAddresses(@Nullable Collection<String> macs) {
        existingMacAddresses.clear();
        if (macs == null) return;
        for (String mac : macs) {
            if (mac != null && !mac.trim().isEmpty()) {
                existingMacAddresses.add(mac.trim().toUpperCase(Locale.ROOT));
            }
        }
    }

    public void checkPermissionsAndOpenSheet() {
        ArrayList<String> permissionsNeeded = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (activity.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                permissionsNeeded.add(Manifest.permission.BLUETOOTH_SCAN);
            }
            if (activity.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                permissionsNeeded.add(Manifest.permission.BLUETOOTH_CONNECT);
            }
        } else {
            if (activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                permissionsNeeded.add(Manifest.permission.ACCESS_FINE_LOCATION);
            }
        }

        if (!permissionsNeeded.isEmpty()) {
            activity.requestPermissions(permissionsNeeded.toArray(new String[0]), REQUEST_CODE_PERMISSIONS);
            return;
        }
        openScanSheet();
    }

    public void openScanSheet() {
        if (bluetoothLeScanner == null) {
            Toast.makeText(activity, "BLE Scanning not supported on this device", Toast.LENGTH_SHORT).show();
            return;
        }

        stopBleScan();
        devicesByMac.clear();

        activeSheet = ScanVehiclesBottomSheet.show(
                activity.getSupportFragmentManager(),
                new ScanVehiclesBottomSheet.Listener() {
                    @Override
                    public void onRequestScan(@NonNull ScanVehiclesBottomSheet sheet) {
                        executeBleScanCycle();
                    }

                    @Override
                    public void onConnectDevice(@NonNull BleDeviceItem deviceItem,
                                                @NonNull ScanVehiclesBottomSheet sheet) {
                        stopBleScan();
                        BluetoothDevice btDevice = devicesByMac.get(deviceItem.getMacAddress());
                        if (btDevice == null && BluetoothAdapter.getDefaultAdapter() != null) {
                            try {
                                btDevice = BluetoothAdapter.getDefaultAdapter()
                                        .getRemoteDevice(deviceItem.getMacAddress());
                            } catch (IllegalArgumentException ignored) {
                            }
                        }
                        if (btDevice != null && listener != null) {
                            listener.onDeviceConnectRequested(btDevice, deviceItem, sheet);
                        } else {
                            sheet.resetConnectButton();
                            Toast.makeText(activity, "Unable to resolve BLE device", Toast.LENGTH_SHORT).show();
                        }
                    }

                    @Override
                    public void onEnterManually(@NonNull ScanVehiclesBottomSheet sheet) {
                        stopBleScan();
                        if (listener != null) {
                            listener.onEnterManuallyRequested(sheet);
                        }
                    }
                }
        );
    }

    private void executeBleScanCycle() {
        handler.removeCallbacks(scanTimeoutRunnable);
        stopScanOnly();

        devicesByMac.clear();
        if (activeSheet != null) {
            activeSheet.clearDevices();
            activeSheet.setScanning(true);
        }

        isScanning = true;
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build();

        List<ScanFilter> filters = new ArrayList<>();
        filters.add(new ScanFilter.Builder()
                .setServiceUuid(new ParcelUuid(BleManager.SERVICE_UUID))
                .build());

        try {
            bluetoothLeScanner.startScan(filters, settings, scanCallback);
        } catch (SecurityException e) {
            isScanning = false;
            if (activeSheet != null) {
                activeSheet.setScanning(false);
            }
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
            if (device == null || device.getAddress() == null) return;

            String normalizedMac = device.getAddress().trim().toUpperCase(Locale.ROOT);
            if (existingMacAddresses.contains(normalizedMac)) {
                return;
            }

            devicesByMac.put(normalizedMac, device);

            String deviceName = null;
            try {
                deviceName = device.getName();
            } catch (SecurityException ignored) {
            }
            if ((deviceName == null || deviceName.trim().isEmpty()) && result.getScanRecord() != null) {
                try {
                    deviceName = result.getScanRecord().getDeviceName();
                } catch (SecurityException ignored) {
                }
            }

            BleDeviceItem item = new BleDeviceItem(deviceName, normalizedMac, result.getRssi());
            activity.runOnUiThread(() -> {
                if (activeSheet != null && activeSheet.isAdded()) {
                    activeSheet.addOrUpdateDevice(item);
                }
            });
        }
    };

    private void stopScanOnly() {
        if (isScanning && bluetoothLeScanner != null) {
            isScanning = false;
            try {
                bluetoothLeScanner.stopScan(scanCallback);
            } catch (SecurityException e) {
                Log.e(TAG, "Security exception stopping scan", e);
            }
        }
    }

    public void stopBleScan() {
        handler.removeCallbacks(scanTimeoutRunnable);
        stopScanOnly();
        if (activeSheet != null && activeSheet.isAdded()) {
            activeSheet.setScanning(false);
        }
    }

    private void handleScanTimeout() {
        stopScanOnly();
        if (activeSheet != null && activeSheet.isAdded()) {
            activeSheet.setScanning(false);
        }
    }
}