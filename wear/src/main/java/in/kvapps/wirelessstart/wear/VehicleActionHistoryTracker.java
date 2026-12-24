package in.kvapps.wirelessstart.wear;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import in.kvapps.wirelessstart.shared.enums.CommandActionType;
import in.kvapps.wirelessstart.shared.enums.VehicleControlType;

public final class VehicleActionHistoryTracker {
    private static final String TAG = "VehicleActionHistoryTracker";
    private static final long MAX_AGE_MILLIS = TimeUnit.MINUTES.toMillis(15);
    private static volatile VehicleActionHistoryTracker instance;

    public record ActionRecord(@NonNull CommandActionType actionType, long timestampMillis) {}

    private final Map<String, ActionRecord> historyByVehicle = new ConcurrentHashMap<>();
    private final Map<String, MutableLiveData<CommandActionType>> liveDataByVehicle = new ConcurrentHashMap<>();

    private VehicleActionHistoryTracker() {
    }

    @NonNull
    public static VehicleActionHistoryTracker getInstance() {
        VehicleActionHistoryTracker current = instance;
        if (current == null) {
            synchronized (VehicleActionHistoryTracker.class) {
                current = instance;
                if (current == null) {
                    current = new VehicleActionHistoryTracker();
                    instance = current;
                }
            }
        }
        return current;
    }

    @NonNull
    public static String normalizeKey(@Nullable String vehicleMac) {
        if (vehicleMac == null) return "default";
        String trimmed = vehicleMac.trim();
        return trimmed.isEmpty() ? "default" : trimmed;
    }

    /** Record a confirmed successful action from PhoneMessageListenerService. */
    public void recordAction(@Nullable String vehicleMac, @NonNull CommandActionType actionType) {
        if (CommandActionType.UNKNOWN.equals(actionType)) {
            Log.e(TAG, "recordAction -> UNKNOWN actionType received, failure for vehicleMac: " + vehicleMac);
        }
        recordActionAt(vehicleMac, actionType, System.currentTimeMillis());
    }

    public void recordActionAt(@Nullable String vehicleMac,
                               @NonNull CommandActionType actionType,
                               long timestampMillis) {
        String key = normalizeKey(vehicleMac);
        historyByVehicle.put(key, new ActionRecord(actionType, timestampMillis));
        notifyLiveDataForKey(key, System.currentTimeMillis());
    }

    /**
     * Returns a LiveData emitting the last CommandActionType if recorded within the past 15 minutes;
     * otherwise null.
     */
    @NonNull
    public LiveData<CommandActionType> getEligibleLastActionLiveData(@Nullable String vehicleMac) {
        String key = normalizeKey(vehicleMac);
        MutableLiveData<CommandActionType> liveData = liveDataByVehicle.computeIfAbsent(
                key,
                ignored -> new MutableLiveData<>(computeEligibleActionForKey(key, System.currentTimeMillis()))
        );
        CommandActionType currentEligible = computeEligibleActionForKey(key, System.currentTimeMillis());
        if (liveData.getValue() != currentEligible) {
            liveData.postValue(currentEligible);
        }
        return liveData;
    }

    /**
     * Returns the last CommandActionType if recorded within the past 15 minutes; otherwise null.
     */
    @Nullable
    public CommandActionType getEligibleLastAction(@Nullable String vehicleMac) {
        return getEligibleLastActionAt(vehicleMac, System.currentTimeMillis());
    }

    @Nullable
    public CommandActionType getEligibleLastActionAt(@Nullable String vehicleMac, long nowMillis) {
        return computeEligibleActionForKey(normalizeKey(vehicleMac), nowMillis);
    }

    @Nullable
    private CommandActionType computeEligibleActionForKey(@NonNull String key, long nowMillis) {
        ActionRecord record = historyByVehicle.get(key);
        if (record == null) {
            return null;
        }
        long ageMillis = nowMillis - record.timestampMillis();
        if (ageMillis < 0 || ageMillis > MAX_AGE_MILLIS) {
            return null;
        }
        return record.actionType();
    }

    private void notifyLiveDataForKey(@NonNull String key, long nowMillis) {
        MutableLiveData<CommandActionType> liveData = liveDataByVehicle.get(key);
        if (liveData != null) {
            liveData.postValue(computeEligibleActionForKey(key, nowMillis));
        }
    }

    /**
     * Derives the display status from controlType and the eligible CommandActionType.
     * - PRIMARY -> RUNNING (START_STOP) or UNLOCKED (LOCK_UNLOCK)
     * - Otherwise (SECONDARY, TERTIARY, or null) -> STOPPED or LOCKED
     */
    @NonNull
    public static String resolveVehicleStateText(
            @Nullable VehicleControlType controlType,
            @Nullable CommandActionType eligibleLastAction
    ) {
        VehicleControlType resolvedType = controlType != null ? controlType : VehicleControlType.LOCK_UNLOCK;
        boolean isPrimary = eligibleLastAction == CommandActionType.PRIMARY;
        if (resolvedType == VehicleControlType.START_STOP) {
            return isPrimary ? "RUNNING" : "STOPPED";
        }
        return isPrimary ? "UNLOCKED" : "LOCKED";
    }
}