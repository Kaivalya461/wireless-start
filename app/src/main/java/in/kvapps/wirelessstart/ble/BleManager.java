package in.kvapps.wirelessstart.ble;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.inject.Inject;
import javax.inject.Singleton;

import dagger.hilt.android.qualifiers.ApplicationContext;
import in.kvapps.wirelessstart.ble.security.BleAuthCoordinator;
import in.kvapps.wirelessstart.data.PreferenceManager;
import in.kvapps.wirelessstart.enums.ConnectionState;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.util.AppLogger;
import in.kvapps.wirelessstart.util.VehicleUtils;

@Singleton
public class BleManager {

    public interface BleListener {
        void onDataReceived(String macAddress, byte[] rawData);
    }

    private static final String TAG = "BleManager";

    public static final UUID SERVICE_UUID = UUID.fromString("4fafc201-1fb5-459e-8fcc-c5c9c331914b");
    private static final UUID CHARACTERISTIC_UUID = UUID.fromString("beb5483e-36e1-4688-b7f5-ea07361b26a8");

    // Standard BLE Client Characteristic Configuration Descriptor (CCCD) UUID
    private static final UUID CLIENT_CHARACTERISTIC_CONFIG_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private final Context context;
    private BleListener listener;
    private final BluetoothAdapter bluetoothAdapter;
    private final PreferenceManager preferenceManager;
    private final VehicleRepository vehicleRepository;
    private final VehicleDistanceManager vehicleDistanceManager;
    private final BleScanManager bleScanManager;
    private final BleAuthCoordinator authCoordinator;
    private final ExecutorService bleExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    // Track multiple active device sessions simultaneously keyed by MAC Address
    private final Map<String, BleDeviceSession> activeSessions = new ConcurrentHashMap<>();

    // Track MAC addresses currently undergoing connection to prevent duplicate connectGatt() calls
    private final Set<String> connectingMacs = ConcurrentHashMap.newKeySet();

    // Track known active target MAC addresses
    private final Set<String> activeMacs = ConcurrentHashMap.newKeySet();

    private boolean isReceiverRegistered = false;

    @Inject
    public BleManager(@ApplicationContext Context context,
                      PreferenceManager preferenceManager,
                      VehicleRepository vehicleRepository,
                      VehicleDistanceManager vehicleDistanceManager,
                      BleAuthCoordinator authCoordinator) {
        this.context = context.getApplicationContext();
        this.listener = null; // Setting null during initial construct.
        this.bluetoothAdapter = BluetoothAdapter.getDefaultAdapter();
        this.preferenceManager = preferenceManager;
        this.vehicleRepository = vehicleRepository;
        this.vehicleDistanceManager = vehicleDistanceManager;
        this.authCoordinator = authCoordinator;
        this.authCoordinator.configure(
                this::getSession,
                new BleAuthCoordinator.AuthStateListener() {
                    @Override
                    public void onAuthSucceeded(@NonNull String macAddress) {
                        updateConnStateAndEvent(
                                macAddress,
                                ConnectionState.CONNECTED,
                                ConnectionState.CONNECTED.getDisplayName()
                        );
                    }

                    @Override
                    public void onLog(@NonNull String message) {
                        logMessage(message);
                    }
                }
        );
        this.bleScanManager = createScanManager();

        registerBluetoothStateReceiver();
    }

    // =========================================================================
    // Public API & Lifecycle
    // =========================================================================

    public void setListener(BleListener listener) {
        this.listener = listener;
    }

    public boolean isBluetoothEnabled() {
        return bluetoothAdapter != null && bluetoothAdapter.isEnabled();
    }

    public boolean isConnected(String macAddress) {
        BleDeviceSession session = activeSessions.get(macAddress);
        return session != null && session.isConnected();
    }

    public BleDeviceSession getSession(String macAddress) {
        return activeSessions.get(macAddress);
    }

    public void disconnect(String macAddress) {
        vehicleDistanceManager.removeVehicle(macAddress);
        connectingMacs.remove(macAddress);

        BleDeviceSession session = activeSessions.remove(macAddress);
        if (session != null && session.getGatt() != null) {
            try {
                session.stopRssiPolling();
                session.getGatt().disconnect();
                session.getGatt().close();
            } catch (SecurityException e) {
                logMessage("Security Error disconnecting GATT.");
            }
        }

        updateConnStateAndEvent(macAddress, ConnectionState.DISCONNECTED, "Offline");
        evaluateScanState(preferenceManager.isAutoConnectEnabled());
    }

    public void disconnectAll() {
        for (String macAddress : new ArrayList<>(activeSessions.keySet())) {
            disconnect(macAddress);
        }
    }

    public void release() {
        mainHandler.removeCallbacksAndMessages(null);
        bleScanManager.stopScan();
        unregisterBluetoothStateReceiver();
        disconnectAll();
        activeMacs.clear();
        connectingMacs.clear();
        bleExecutor.shutdown();
    }

    // =========================================================================
    // Scanning
    // =========================================================================

    private BleScanManager createScanManager() {
        return new BleScanManager(
                this.context,
                SERVICE_UUID,
                new BleScanManager.ScanListener() {
                    @Override
                    public void onDeviceFound(String macAddress) {
                        connect(macAddress, false);
                    }

                    @Override
                    public void onScanLog(String message) {
                        logMessage(message);
                    }
                }
        );
    }

    public void refreshVehiclesScan() {
        if (bleScanManager == null) return;
        if (bleScanManager.isScanning()) {
            bleScanManager.stopScan();
        }
        mainHandler.postDelayed(this::startMultiVehicleScan, 70L);
    }

    public void startMultiVehicleScan() {
        if (!isBluetoothEnabled()) {
            logMessage("System Alert: Please turn on phone Bluetooth before scanning.");
            return;
        }
        if (bleScanManager == null || bleScanManager.isScanning()) return;

        bleExecutor.execute(() -> {
            Map<String, Integer> allThresholds = vehicleRepository.getConnectThresholdMap();
            syncActiveMacs(allThresholds.keySet());

            Map<String, Integer> unconnectedThresholds = new HashMap<>();

            for (Map.Entry<String, Integer> entry : allThresholds.entrySet()) {
                if (!isConnected(entry.getKey())) {
                    unconnectedThresholds.put(entry.getKey(), entry.getValue());
                }
            }

            mainHandler.post(() -> {
                if (!isBluetoothEnabled() || bleScanManager.isScanning()) return;
                if (!unconnectedThresholds.isEmpty()) {
                    bleScanManager.startScan(unconnectedThresholds);
                } else {
                    logMessage("All target vehicles are already connected. Skipping scan.");
                }
            });
        });
    }

    public void stopMultiVehicleScan() {
        if (bleScanManager == null || !bleScanManager.isScanning()) return;

        bleScanManager.stopScan();
        bleExecutor.execute(() -> {
            List<String> targetMacs = vehicleRepository.getAllActiveTargetMacAddresses();
            syncActiveMacs(targetMacs);

            mainHandler.post(() -> {
                for (String mac : targetMacs) {
                    if (!isConnected(mac)) {
                        updateConnStateAndEvent(mac, ConnectionState.DISCONNECTED, "Offline");
                    }
                }
                logMessage("Stopped multi-vehicle background scan.");
            });
        });
    }

    private void evaluateScanState(boolean autoConnectEn) {
        if (!autoConnectEn) {
            logMessage("Auto-connect is disabled. Standing by.");
        }

        bleExecutor.execute(() -> {
            List<String> allTargets = vehicleRepository.getAllActiveTargetMacAddresses();
            syncActiveMacs(allTargets);
            boolean allConnected = allTargets.stream().allMatch(this::isConnected);

            mainHandler.post(() -> {
                if (bleScanManager == null) return;
                if (allConnected && bleScanManager.isScanning()) {
                    bleScanManager.stopScan();
                    logMessage("All target vehicles connected. Stopping background scan.");
                } else {
                    refreshVehiclesScan();
                }
            });
        });
    }

    // =========================================================================
    // Connection & GATT Setup
    // =========================================================================

    public void connect(String macAddress, boolean autoConnect) {
        if (!isBluetoothEnabled()) {
            logMessage("System Alert: Please turn on phone Bluetooth.");
            return;
        }
        if (macAddress == null || macAddress.trim().isEmpty()) {
            logMessage("Configuration Error: Invalid MAC address.");
            return;
        }

        if (!activeMacs.contains(macAddress)) {
            logMessage("Configuration Error: MAC address [" + macAddress + "] is not in active target MACs.");
            return;
        }
        if (activeSessions.containsKey(macAddress) || connectingMacs.contains(macAddress)) {
            logMessage("Already Connected or Connecting to [" + macAddress + "]; Skipping.");
            return;
        }
        if (!hasConnectPermission()) {
            logMessage("Error: Missing runtime Bluetooth connection permission.");
            return;
        }

        try {
            connectingMacs.add(macAddress);
            BluetoothDevice device = bluetoothAdapter.getRemoteDevice(macAddress);
            logMessage("Connecting to target vehicle [" + macAddress + "]...");
            device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
        } catch (IllegalArgumentException e) {
            connectingMacs.remove(macAddress);
            logMessage("Configuration Error: Invalid MAC address format.");
        } catch (SecurityException e) {
            connectingMacs.remove(macAddress);
            logMessage("Security Error: Blocked from connecting.");
        }
    }

    private void enableNotifications(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic) {
        try {
            gatt.setCharacteristicNotification(characteristic, true);
            BluetoothGattDescriptor descriptor = characteristic.getDescriptor(CLIENT_CHARACTERISTIC_CONFIG_UUID);
            if (descriptor == null) return;

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            } else {
                descriptor.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                gatt.writeDescriptor(descriptor);
            }
        } catch (SecurityException e) {
            logMessage("Security Error: Blocked from enabling notifications.");
        }
    }

    private void configureGattAfterConnect(BluetoothGatt gatt) {
        if (!hasConnectPermission()) return;
        try {
            gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
            gatt.requestMtu(247);
        } catch (SecurityException e) {
            logMessage("Security Exception on post-connection setup.");
        }
    }

    private void discoverServicesSafely(BluetoothGatt gatt) {
        if (!hasConnectPermission()) return;
        try {
            gatt.discoverServices();
        } catch (SecurityException e) {
            logMessage("Security Exception discovering services after MTU change.");
        }
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
            String macAddress = gatt.getDevice().getAddress();
            connectingMacs.remove(macAddress);

            if (newState == BluetoothProfile.STATE_CONNECTED) {
                updateConnStateAndEvent(macAddress, ConnectionState.DISCOVERING, ConnectionState.DISCOVERING.getDisplayName());
                configureGattAfterConnect(gatt);
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                disconnect(macAddress);
                evaluateScanState(preferenceManager.isAutoConnectEnabled());
            }
        }

        @Override
        public void onMtuChanged(BluetoothGatt gatt, int mtu, int status) {
            discoverServicesSafely(gatt);
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt gatt, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) return;

            BluetoothGattService service = gatt.getService(SERVICE_UUID);
            if (service == null) return;

            BluetoothGattCharacteristic characteristic = service.getCharacteristic(CHARACTERISTIC_UUID);
            if (characteristic == null) return;

            String macAddress = gatt.getDevice().getAddress();
            enableNotifications(gatt, characteristic);

            bleExecutor.execute(() -> {
//                boolean supportsAck = vehicleRepository.doesVehicleSupportAck(macAddress);
                BleDeviceSession session = new BleDeviceSession(context, gatt, characteristic, true);
                activeSessions.put(macAddress, session);
                session.startRssiPolling();

                evaluateScanState(preferenceManager.isAutoConnectEnabled());

                mainHandler.postDelayed(
                        () -> updateConnStateAndEvent(
                                macAddress, ConnectionState.CONNECTED_NO_AUTH, ConnectionState.CONNECTED_NO_AUTH.getDisplayName()),
                        50L
                );
            });
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt gatt, BluetoothGattDescriptor descriptor, int status) {
            if (descriptor == null || !CLIENT_CHARACTERISTIC_CONFIG_UUID.equals(descriptor.getUuid())) return;

            String macAddress = gatt.getDevice().getAddress();
            if (status != BluetoothGatt.GATT_SUCCESS) {
                return;
            }

            authCoordinator.onNotificationsReady(macAddress);
        }

        @Override
        public void onCharacteristicChanged(@NonNull BluetoothGatt gatt,
                                            @NonNull BluetoothGattCharacteristic characteristic) {
            handleCharacteristicNotification(gatt, characteristic, characteristic.getValue());
        }

        @Override
        public void onCharacteristicChanged(@NonNull BluetoothGatt gatt,
                                            @NonNull BluetoothGattCharacteristic characteristic,
                                            @NonNull byte[] value) {
            handleCharacteristicNotification(gatt, characteristic, value);
        }

        @Override
        public void onReadRemoteRssi(BluetoothGatt gatt, int rssi, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) return;
            String macAddress = gatt.getDevice().getAddress();
            vehicleDistanceManager.updateVehicleRssi(macAddress, true, rssi);
            ConnectionStateRepository.getInstance().updateRssi(macAddress, rssi);
        }
    };

    private void handleCharacteristicNotification(@NonNull BluetoothGatt gatt,
                                                  @NonNull BluetoothGattCharacteristic characteristic,
                                                  @Nullable byte[] value) {
        if (!CHARACTERISTIC_UUID.equals(characteristic.getUuid()) || value == null) return;

        String macAddress = gatt.getDevice().getAddress();

        if (authCoordinator.handleIncomingNotification(macAddress, value)) return;

        BleDeviceSession session = activeSessions.get(macAddress);
        if (session != null) {
            session.handleIncomingAck(value);
        }

        if (listener != null) {
            listener.onDataReceived(macAddress, value);
        }
    }

    // =========================================================================
    // Bluetooth Receiver, State Emission & Helpers
    // =========================================================================

    private void registerBluetoothStateReceiver() {
        if (isReceiverRegistered) return;

        IntentFilter filter = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(bluetoothStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            context.registerReceiver(bluetoothStateReceiver, filter);
        }
        isReceiverRegistered = true;
    }

    private void unregisterBluetoothStateReceiver() {
        if (!isReceiverRegistered) return;
        try {
            context.unregisterReceiver(bluetoothStateReceiver);
        } catch (IllegalArgumentException ignored) {
        }
        isReceiverRegistered = false;
    }

    private final BroadcastReceiver bluetoothStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())) return;

            int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
            if (state == BluetoothAdapter.STATE_ON) {
                logMessage("System Update: Phone Bluetooth was turned on.");
                if (preferenceManager.isForegroundServiceEnabled()) {
                    startMultiVehicleScan();
                }
            } else if (state == BluetoothAdapter.STATE_OFF) {
                logMessage("System Alert: Phone Bluetooth was turned off.");
                disconnectAll();
                stopMultiVehicleScan();
            }
        }
    };

    private boolean hasConnectPermission() {
        return context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    private void updateConnStateAndEvent(String mac, ConnectionState connectionState, String statusText) {
        ConnectionStateRepository.getInstance().updateState(mac, connectionState, statusText);
        VehicleUtils.getVehicleEventType(connectionState)
                .ifPresent(eventType -> VehicleEventRepository.getInstance().emitEvent(mac, eventType));
    }

    private void logMessage(String message) {
        AppLogger.logToDatabaseAndLogcat(context, TAG, message);
    }

    private void syncActiveMacs(Collection<String> targetMacs) {
        activeMacs.clear();
        activeMacs.addAll(targetMacs);
    }
}