package in.kvapps.wirelessstart.domain;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.inject.Inject;
import javax.inject.Singleton;

import dagger.hilt.android.qualifiers.ApplicationContext;
import in.kvapps.wirelessstart.data.PreferenceManager;
import in.kvapps.wirelessstart.model.VoltageEntry;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.repository.VoltageRepository;
import in.kvapps.wirelessstart.util.AppLogger;
import in.kvapps.wirelessstart.util.FeedbackUtils;

@Singleton
public class VehicleVoltageManager {
    private static final String TAG = "VehicleVoltageManager";
    private static final float LOW_VOLTAGE_THRESHOLD = 3.6f;
    private static final int LOW_VOLTAGE_STREAK_LIMIT = 10;

    private static final int BATCH_SIZE = 10;
    private static final long BATCH_MAX_DELAY_MS = 10_000L;

    private final Context context;
    private final PreferenceManager preferenceManager;
    private final VehicleRepository vehicleRepository;
    private final VoltageRepository voltageRepository;

    private final Map<String, Integer> lowVoltageStreakByMac = new ConcurrentHashMap<>();
    private final Map<String, Boolean> lowVoltageAlertedByMac = new ConcurrentHashMap<>();

    private final Object batchLock = new Object();
    private final List<VoltageEntry> pendingBatch = new ArrayList<>(BATCH_SIZE);
    private final Handler flushHandler = new Handler(Looper.getMainLooper());
    private boolean isFlushScheduled = false;

    private final Runnable scheduledFlushRunnable = this::flush;

    @Inject
    public VehicleVoltageManager(@ApplicationContext Context context,
                                 PreferenceManager preferenceManager,
                                 VehicleRepository vehicleRepository,
                                 VoltageRepository voltageRepository) {
        this.context = context.getApplicationContext();
        this.preferenceManager = preferenceManager;
        this.vehicleRepository = vehicleRepository;
        this.voltageRepository = voltageRepository;
    }

    public void handleVoltageReading(@NonNull String macAddress, float voltage) {
        if (!preferenceManager.isTelemetryEnabled()) {
            return;
        }

        long now = System.currentTimeMillis();
        enqueueReading(macAddress, now, voltage);
        evaluateLowVoltage(macAddress, voltage);
    }

    private void enqueueReading(@NonNull String macAddress, long timestampMillis, float voltage) {
        List<VoltageEntry> batchToWrite = null;

        synchronized (batchLock) {
            pendingBatch.add(new VoltageEntry(macAddress, timestampMillis, voltage));

            if (pendingBatch.size() >= BATCH_SIZE) {
                batchToWrite = new ArrayList<>(pendingBatch);
                pendingBatch.clear();
                cancelScheduledFlushLocked();
            } else if (!isFlushScheduled) {
                isFlushScheduled = true;
                flushHandler.postDelayed(scheduledFlushRunnable, BATCH_MAX_DELAY_MS);
            }
        }

        if (batchToWrite != null) {
            voltageRepository.insertReadingsAsync(batchToWrite);
        }
    }

    public void flush() {
        List<VoltageEntry> batchToWrite;
        synchronized (batchLock) {
            cancelScheduledFlushLocked();
            if (pendingBatch.isEmpty()) {
                return;
            }
            batchToWrite = new ArrayList<>(pendingBatch);
            pendingBatch.clear();
        }
        voltageRepository.insertReadingsAsync(batchToWrite);
    }

    public void flush(@Nullable String macAddress) {
        if (macAddress == null) {
            flush();
            return;
        }

        String targetMac = macAddress.toUpperCase(Locale.ROOT);
        List<VoltageEntry> matchingBatch = new ArrayList<>();

        synchronized (batchLock) {
            if (pendingBatch.isEmpty()) {
                return;
            }

            List<VoltageEntry> remainingBatch = new ArrayList<>(pendingBatch.size());
            for (VoltageEntry entry : pendingBatch) {
                if (entry != null && targetMac.equalsIgnoreCase(entry.getMacAddress())) {
                    matchingBatch.add(entry);
                } else {
                    remainingBatch.add(entry);
                }
            }

            pendingBatch.clear();
            pendingBatch.addAll(remainingBatch);

            if (pendingBatch.isEmpty()) {
                cancelScheduledFlushLocked();
            }
        }

        if (!matchingBatch.isEmpty()) {
            voltageRepository.insertReadingsAsync(matchingBatch);
        }
    }

    private void cancelScheduledFlushLocked() {
        isFlushScheduled = false;
        flushHandler.removeCallbacks(scheduledFlushRunnable);
    }

    public void clearStateForMac(@Nullable String macAddress) {
        if (macAddress == null) return;
        String normalizedMac = macAddress.toUpperCase(Locale.ROOT);
        lowVoltageStreakByMac.remove(normalizedMac);
        lowVoltageAlertedByMac.remove(normalizedMac);
    }

    public void clearAllState() {
        lowVoltageStreakByMac.clear();
        lowVoltageAlertedByMac.clear();
    }

    private void evaluateLowVoltage(@NonNull String macAddress, float voltage) {
        String normalizedMac = macAddress.toUpperCase(Locale.ROOT);
        if (voltage < LOW_VOLTAGE_THRESHOLD) {
            int streak = lowVoltageStreakByMac.merge(normalizedMac, 1, Integer::sum);
            boolean alreadyAlerted = Boolean.TRUE.equals(lowVoltageAlertedByMac.get(normalizedMac));

            if (streak >= LOW_VOLTAGE_STREAK_LIMIT && !alreadyAlerted) {
                lowVoltageAlertedByMac.put(normalizedMac, true);
                String errorMsg = String.format(
                        Locale.getDefault(),
                        "ERROR: Low voltage detected for [%s]: %.2fV (below %.1fV for %d consecutive samples)",
                        macAddress,
                        voltage,
                        LOW_VOLTAGE_THRESHOLD,
                        LOW_VOLTAGE_STREAK_LIMIT
                );
                emitLog(errorMsg);

                vehicleRepository.getVehicleByMacAsync(macAddress, vehicle -> {
                    if (vehicle == null) {
                        Log.e(TAG, "evaluateLowVoltage => Vehicle Not Found for macAddress: " + macAddress);
                        return;
                    }
                    FeedbackUtils.showLowBatteryNotification(context, vehicle.getName(), macAddress, voltage);
                });
            }
        } else {
            lowVoltageStreakByMac.put(normalizedMac, 0);
            if (Boolean.TRUE.equals(lowVoltageAlertedByMac.remove(normalizedMac))) {
                emitLog(String.format(
                        Locale.getDefault(),
                        "INFO: Voltage recovered for [%s]: %.2fV",
                        macAddress,
                        voltage
                ));
            }
        }
    }

    private void emitLog(@NonNull String message) {
        AppLogger.logToDatabaseAndLogcat(context, TAG, message);
    }
}