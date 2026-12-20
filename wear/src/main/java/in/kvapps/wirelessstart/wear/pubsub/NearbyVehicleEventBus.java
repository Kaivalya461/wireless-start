package in.kvapps.wirelessstart.wear.pubsub;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import in.kvapps.wirelessstart.shared.model.ActionResultPayload;
import in.kvapps.wirelessstart.shared.model.VehicleNearbyPayload;

public class NearbyVehicleEventBus {

    public interface NearbyVehicleCallbackListener {
        void onStopPulseEffect(@NonNull ActionResultPayload payload);
        void onConnected(@NonNull VehicleNearbyPayload payload);
        void onEnteredNearby(@NonNull VehicleNearbyPayload payload);
        void onDisconnect(@NonNull VehicleNearbyPayload payload);
    }

    @Nullable
    private static NearbyVehicleCallbackListener listener;
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    public static void setListener(@Nullable NearbyVehicleCallbackListener l) {
        listener = l;
    }

    public static void notifyStopPulseEffect(@NonNull ActionResultPayload payload) {
        mainHandler.post(() -> {
            NearbyVehicleCallbackListener current = listener;
            if (current != null) {
                current.onStopPulseEffect(payload);
            }
        });
    }

    public static void notifyConnected(@NonNull VehicleNearbyPayload payload) {
        mainHandler.post(() -> {
            NearbyVehicleCallbackListener current = listener;
            if (current != null) {
                current.onConnected(payload);
            }
        });
    }

    public static void notifyEnteredNearby(@NonNull VehicleNearbyPayload payload) {
        mainHandler.post(() -> {
            NearbyVehicleCallbackListener current = listener;
            if (current != null) {
                current.onEnteredNearby(payload);
            }
        });
    }

    public static void notifyDisconnect(@NonNull VehicleNearbyPayload payload) {
        mainHandler.post(() -> {
            NearbyVehicleCallbackListener current = listener;
            if (current != null) {
                current.onDisconnect(payload);
            }
        });
    }
}