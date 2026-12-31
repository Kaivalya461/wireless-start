package in.kvapps.wirelessstart.wear.viewmodel;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import in.kvapps.wirelessstart.shared.constant.Constants;
import in.kvapps.wirelessstart.wear.WearVehicleConnectionManager;
import in.kvapps.wirelessstart.wear.util.ActionUtil;

public class MainViewModel extends AndroidViewModel {

    private final Handler cooldownHandler = new Handler(Looper.getMainLooper());
    private static final long STARTER_COOLDOWN_MS = 1000; // 1 second safety cooldown

    private final WearVehicleConnectionManager connectionManager;
    private final MutableLiveData<Set<String>> startCoolingDownKeys = new MutableLiveData<>(new HashSet<>());
    private final MutableLiveData<Set<String>> stopCoolingDownKeys = new MutableLiveData<>(new HashSet<>());

    public MainViewModel(@NonNull Application application) {
        super(application);
        this.connectionManager = WearVehicleConnectionManager.getInstance(application);
    }

    public LiveData<List<WearVehicleConnectionManager.WearVehicleItem>> getActiveVehicles() {
        return connectionManager.getActiveVehicles();
    }

    public LiveData<Set<String>> getStartCoolingDownKeys() {
        return startCoolingDownKeys;
    }

    public LiveData<Set<String>> getStopCoolingDownKeys() {
        return stopCoolingDownKeys;
    }

    public void handleStartAction(@NonNull String vehicleMac) {
        // Transmit start action scoped to the target vehicle MAC address
        ActionUtil.transmitActionToPhone(getApplication(), Constants.START_PATH, "Cranking Engine...", vehicleMac);

        String safeKey = normalizeKey(vehicleMac);
        setCoolingDown(startCoolingDownKeys, safeKey, true);

        cooldownHandler.postDelayed(() -> setCoolingDown(startCoolingDownKeys, safeKey, false), STARTER_COOLDOWN_MS);
    }

    public void handleStopAction(@NonNull String vehicleMac) {
        // Transmit stop action scoped to the target vehicle MAC address
        ActionUtil.transmitActionToPhone(getApplication(), ActionUtil.STOP_PATH, "Killing Engine...", vehicleMac);

        String safeKey = normalizeKey(vehicleMac);
        setCoolingDown(stopCoolingDownKeys, safeKey, true);

        cooldownHandler.postDelayed(() -> setCoolingDown(stopCoolingDownKeys, safeKey, false), 1000);
    }

    public void handleFlipFlopAction(@NonNull String vehicleMac) {
        ActionUtil.transmitActionToPhone(getApplication(), Constants.FLIP_FLOP_PATH, "", vehicleMac);
    }

    @NonNull
    private String normalizeKey(@Nullable String vehicleMac) {
        return (vehicleMac != null && !vehicleMac.trim().isEmpty()) ? vehicleMac.trim() : "default";
    }

    private void setCoolingDown(@NonNull MutableLiveData<Set<String>> targetLiveData,
                                @NonNull String key,
                                boolean coolingDown) {
        Set<String> current = targetLiveData.getValue();
        Set<String> updated = current != null ? new HashSet<>(current) : new HashSet<>();
        if (coolingDown) {
            updated.add(key);
        } else {
            updated.remove(key);
        }
        targetLiveData.setValue(updated);
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        cooldownHandler.removeCallbacksAndMessages(null);
    }
}