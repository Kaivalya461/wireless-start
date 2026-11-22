package in.kvapps.wirelessstart.ble;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import in.kvapps.wirelessstart.MainActivity;
import in.kvapps.wirelessstart.MyApplication;
import in.kvapps.wirelessstart.R;
import in.kvapps.wirelessstart.data.PreferenceManager;
import in.kvapps.wirelessstart.enums.ConnectionState;
import in.kvapps.wirelessstart.enums.ScanHealth;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.shared.Constants;
import in.kvapps.wirelessstart.util.AppLogger;
import in.kvapps.wirelessstart.util.UiUtils;

public class BleForegroundService extends Service implements ConnectionStateRepository.OnConnectionStateChangedListener {

    private static final String TAG = "BleForegroundService";
    private static final String CHANNEL_ID = "ble_foreground_channel";
    private static final String ACTION_FORCE_STOP = "in.kvapps.wirelessstart.ACTION_FORCE_STOP";
    private static final String ACTION_WATCHDOG_TICK = "in.kvapps.wirelessstart.ACTION_WATCHDOG_TICK";
    private static final String ACTION_RECOVER_SCAN = "in.kvapps.wirelessstart.ACTION_RECOVER_SCAN";

    // Watchdog interval: Check connection status every 15 minutes
    private static final long WATCHDOG_INTERVAL_MS = 15L * 60L * 1000L;
    private static final long STALE_SCAN_THRESHOLD_MS = 10L * 60L * 1000L;

    private final Map<String, ConnectionState> lastKnownStates = new HashMap<>();
    private final ExecutorService serviceExecutor = Executors.newSingleThreadExecutor();
    private volatile ScanHealth currentHealth = ScanHealth.HEALTHY;

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        ConnectionStateRepository.getInstance().addListener(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            String action = intent.getAction();
            if (ACTION_FORCE_STOP.equals(action)) {
                forceStopApp();
                return START_NOT_STICKY;
            } else if (ACTION_RECOVER_SCAN.equals(action)) {
                triggerManualScanRecovery();
                return START_STICKY;
            } else if (ACTION_WATCHDOG_TICK.equals(action)) {
                performWatchdogCheck();
                scheduleNextWatchdogAlarm();
                return START_STICKY;
            }
        }

        // 1. MANDATORY: Call startForeground immediately without blocking on Room
        BleManager manager = getBleManager();
        ScanHealth initialHealth = (manager != null && !manager.isBluetoothEnabled())
                ? ScanHealth.FAILURE
                : ScanHealth.HEALTHY;
        currentHealth = initialHealth;

        Notification initialNotification = buildNotification(
                initialHealth,
                Collections.emptyList(),
                0,
                0
        );
        startForeground(Constants.FOREGROUND_SERVICE_NOTIFICATION_ID, initialNotification);

        // 2. Trigger initial multi-vehicle connection/scanning off the main thread
        triggerInitialConnection();

        // 3. Schedule the Doze-safe background watchdog alarm
        scheduleNextWatchdogAlarm();

        return START_STICKY;
    }

    @Override
    public void onStateChanged(String macAddress, ConnectionStateRepository.DeviceConnectionState newState) {
        ConnectionState currentState = newState.getState();
        ConnectionState previousState = lastKnownStates.get(macAddress);

        switch (currentState) {
            case CONNECTED:
                if (previousState != ConnectionState.CONNECTED) {
                    updateForegroundNotification(ScanHealth.HEALTHY);
                }
                break;
            case DISCOVERING:
                if (previousState != ConnectionState.DISCOVERING) {
                    updateForegroundNotification(ScanHealth.HEALTHY);
                }
                break;
            case DISCONNECTED:
                if (previousState != ConnectionState.DISCONNECTED) {
                    updateForegroundNotification(ScanHealth.HEALTHY);
                }
                break;
            case NEARBY_FAR_AWAY:
            default:
                break;
        }

        lastKnownStates.put(macAddress, currentState);
    }

    private void scheduleNextWatchdogAlarm() {
        AlarmManager alarmManager = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        Intent intent = new Intent(this, BleForegroundService.class);
        intent.setAction(ACTION_WATCHDOG_TICK);

        int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            pendingFlags |= PendingIntent.FLAG_MUTABLE;
        }
        PendingIntent pendingIntent = PendingIntent.getService(this, 2002, intent, pendingFlags);

        if (alarmManager != null) {
            long triggerAtMillis = System.currentTimeMillis() + WATCHDOG_INTERVAL_MS;
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (alarmManager.canScheduleExactAlarms()) {
                        alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent);
                    } else {
                        updateForegroundNotification(ScanHealth.FAILURE);
                        Log.w(TAG, "Exact Alarm permission (SCHEDULE_EXACT_ALARM) is not granted.");
                    }
                } else {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent);
                }
            } catch (SecurityException e) {
                Log.e(TAG, "SecurityException while scheduling exact alarm: " + e.getMessage());
                updateForegroundNotification(ScanHealth.FAILURE);
                try {
                    alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent);
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void cancelWatchdogAlarm() {
        AlarmManager alarmManager = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        Intent intent = new Intent(this, BleForegroundService.class);
        intent.setAction(ACTION_WATCHDOG_TICK);

        int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            pendingFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pendingIntent = PendingIntent.getService(this, 2002, intent, pendingFlags);

        if (alarmManager != null && pendingIntent != null) {
            alarmManager.cancel(pendingIntent);
        }
    }

    /**
     * Updates the foreground notification dynamically using background DB state.
     */
    public void updateForegroundNotification(ScanHealth health) {
        currentHealth = health;
        serviceExecutor.execute(() -> {
            List<Vehicle> vehicles = fetchVehiclesSafely();
            BleManager manager = getBleManager();
            int connectedCount = countConnectedVehicles(vehicles, manager);
            int totalVehicles = vehicles.size();

            Notification notification = buildNotification(health, vehicles, connectedCount, totalVehicles);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.notify(Constants.FOREGROUND_SERVICE_NOTIFICATION_ID, notification);
            }
        });
    }

    private void triggerInitialConnection() {
        BleManager manager = getBleManager();
        if (manager == null) return;

        if (!manager.isBluetoothEnabled()) {
            AppLogger.logToDatabaseAndLogcat(this, TAG, "[BLE BACKGROUND] System Alert: Please turn on phone Bluetooth.");
            updateForegroundNotification(ScanHealth.FAILURE);
            return;
        }

        serviceExecutor.execute(() -> {
            PreferenceManager preferenceManager = new PreferenceManager(getApplicationContext());
            List<Vehicle> vehicles = fetchVehiclesSafely();
            boolean hasDisconnectedVehicle = hasAnyDisconnectedVehicle(vehicles, manager);

            if (preferenceManager.isAutoConnectEnabled() && !vehicles.isEmpty() && hasDisconnectedVehicle) {
                manager.startMultiVehicleScan();
            }

            int connectedCount = countConnectedVehicles(vehicles, manager);
            Notification notification = buildNotification(currentHealth, vehicles, connectedCount, vehicles.size());
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.notify(Constants.FOREGROUND_SERVICE_NOTIFICATION_ID, notification);
            }
        });
    }

    // Method executed when user clicks "Recover Scan" on the notification
    private void triggerManualScanRecovery() {
        Log.i(TAG, "Manual Scan Recovery triggered by user from notification.");
        BleManager manager = getBleManager();
        if (manager == null) return;

        serviceExecutor.execute(() -> {
            List<Vehicle> vehicles = fetchVehiclesSafely();
            if (vehicles.isEmpty()) return;

            manager.release();
            manager.startMultiVehicleScan();
            updateForegroundNotification(ScanHealth.HEALTHY);
        });
    }

    private void performWatchdogCheck() {
        Log.i(TAG, "Watchdog Check: Evaluating background BLE health across all vehicles...");
        BleManager manager = getBleManager();
        if (manager == null) return;

        serviceExecutor.execute(() -> {
            List<Vehicle> vehicles = fetchVehiclesSafely();
            if (vehicles.isEmpty()) {
                updateForegroundNotification(ScanHealth.HEALTHY);
                return;
            }

            ScanHealth health = evaluateScanHealth(manager, vehicles);
            currentHealth = health;

            if (health == ScanHealth.FAILURE || health == ScanHealth.WARNING) {
                if (health == ScanHealth.WARNING) {
                    Log.w(TAG, "Scan health is WARNING. Showing manual recovery button.");
                }
                updateForegroundNotification(health);
                return;
            }

            if (hasAnyDisconnectedVehicle(vehicles, manager)) {
                manager.startMultiVehicleScan();
            }
            updateForegroundNotification(health);
        });
    }

    private ScanHealth evaluateScanHealth(BleManager manager, List<Vehicle> vehicles) {
        if (!manager.isBluetoothEnabled()) {
            return ScanHealth.FAILURE;
        }

        // If all configured vehicles are already connected, scan health is healthy
        if (!hasAnyDisconnectedVehicle(vehicles, manager)) {
            return ScanHealth.HEALTHY;
        }

        long lastScanStartTime = BleScanManager.getLastScanStartTimestamp();
        long timeSinceLastScanStart = System.currentTimeMillis() - lastScanStartTime;

        if (lastScanStartTime == 0 || timeSinceLastScanStart > STALE_SCAN_THRESHOLD_MS) {
            return ScanHealth.WARNING;
        }

        return ScanHealth.HEALTHY;
    }

    private boolean hasAnyDisconnectedVehicle(List<Vehicle> vehicles, @Nullable BleManager manager) {
        if (vehicles == null || vehicles.isEmpty() || manager == null) {
            return false;
        }
        for (Vehicle v : vehicles) {
            String mac = v.getMacAddress();
            if (mac != null && !mac.trim().isEmpty() && !manager.isConnected(mac)) {
                return true;
            }
        }
        return false;
    }

    private int countConnectedVehicles(List<Vehicle> vehicles, @Nullable BleManager manager) {
        if (vehicles == null || vehicles.isEmpty() || manager == null) {
            return 0;
        }
        int connectedCount = 0;
        for (Vehicle v : vehicles) {
            String mac = v.getMacAddress();
            if (mac != null && !mac.trim().isEmpty() && manager.isConnected(mac)) {
                connectedCount++;
            }
        }
        return connectedCount;
    }

    private List<Vehicle> fetchVehiclesSafely() {
        VehicleRepository vehicleRepository = getVehicleRepository();
        if (vehicleRepository == null) {
            return Collections.emptyList();
        }
        List<Vehicle> vehicles = vehicleRepository.getAllVehicles();
        return vehicles != null ? vehicles : Collections.emptyList();
    }

    private void forceStopApp() {
        cancelWatchdogAlarm();

        BleManager manager = getBleManager();
        if (manager != null) {
            manager.setListener(null);
            manager.release();
        }

        stopForeground(true);
        stopSelf();

        android.os.Process.killProcess(android.os.Process.myPid());
        System.exit(0);
    }

    @Nullable
    private BleManager getBleManager() {
        MyApplication app = (MyApplication) getApplication();
        return app != null ? app.getBleManager() : null;
    }

    @Nullable
    private VehicleRepository getVehicleRepository() {
        MyApplication app = (MyApplication) getApplication();
        return app != null ? app.getVehicleRepository() : null;
    }

    private Notification buildNotification(ScanHealth health, List<Vehicle> vehicles, int connectedCount, int totalVehicles) {
        Intent notificationIntent = new Intent(this, MainActivity.class);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this, 0, notificationIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );

        // Force Stop Action Intent
        Intent forceStopIntent = new Intent(this, BleForegroundService.class);
        forceStopIntent.setAction(ACTION_FORCE_STOP);
        PendingIntent forceStopPendingIntent = PendingIntent.getService(
                this, 1, forceStopIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );

        PreferenceManager preferenceManager = new PreferenceManager(getApplicationContext());
        BleManager bleManager = getBleManager();

        String healthStr = "Healthy";
        if (health == ScanHealth.WARNING) {
            healthStr = "Warning";
        } else if (health == ScanHealth.FAILURE) {
            healthStr = "Failed (BT Off)";
        }

        String devicesLine = String.format(Locale.getDefault(), "Vehicles: %d/%d Connected", connectedCount, totalVehicles);
        long lastScanStartTimestamp = BleScanManager.getLastScanStartTimestamp();
        String lastScanStartDesc = UiUtils.formatRelativeTime(lastScanStartTimestamp);
        String lastScanStartLine = String.format(Locale.getDefault(), "Scan Start: %s (%s)", lastScanStartDesc, healthStr);

        NotificationCompat.InboxStyle inboxStyle = new NotificationCompat.InboxStyle()
                .setBigContentTitle(devicesLine)
                .addLine(lastScanStartLine);

        for (Vehicle v : vehicles) {
            boolean isConnected = (bleManager != null && v.getMacAddress() != null && bleManager.isConnected(v.getMacAddress()));

            String line;
            if (isConnected) {
                line = String.format(Locale.getDefault(), "• %s: Connected", v.getName());
            } else {
                long lastSeen = preferenceManager.getLastSeenTimestamp(v.getMacAddress());
                String timeDesc = UiUtils.formatRelativeTimeLastSeen(lastSeen);
                line = String.format(Locale.getDefault(), "• %s: Offline (%s)", v.getName(), timeDesc);
            }

            inboxStyle.addLine(line);
        }

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Wireless Start Service")
                .setContentText(devicesLine)
                .setStyle(inboxStyle)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentIntent(pendingIntent)
                .setOngoing(true);

        if (health == ScanHealth.WARNING) {
            Intent recoverScanIntent = new Intent(this, BleForegroundService.class);
            recoverScanIntent.setAction(ACTION_RECOVER_SCAN);
            PendingIntent recoverScanPendingIntent = PendingIntent.getService(
                    this, 2, recoverScanIntent,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
            );
            builder.addAction(android.R.drawable.ic_menu_rotate, "Recover Scan", recoverScanPendingIntent);
        }

        builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Force Stop", forceStopPendingIntent);

        if (totalVehicles > 0 && connectedCount < totalVehicles) {
            builder.setUsesChronometer(true).setWhen(System.currentTimeMillis());
        } else {
            builder.setUsesChronometer(false);
        }

        return builder.build();
    }

    private void createNotificationChannel() {
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "BLE Foreground Service Channel",
                NotificationManager.IMPORTANCE_LOW
        );
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) {
            manager.createNotificationChannel(channel);
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        cancelWatchdogAlarm();
        ConnectionStateRepository.getInstance().removeListener(this);
        serviceExecutor.shutdown();

        BleManager manager = getBleManager();
        if (manager != null) {
            manager.setListener(null);
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}