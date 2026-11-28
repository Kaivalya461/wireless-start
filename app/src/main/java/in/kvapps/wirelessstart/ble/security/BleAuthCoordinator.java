package in.kvapps.wirelessstart.ble.security;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import javax.inject.Inject;
import javax.inject.Singleton;

import in.kvapps.wirelessstart.ble.BleDeviceSession;
import in.kvapps.wirelessstart.enums.BleAuthPacket;

@Singleton
public class BleAuthCoordinator {

    public interface AuthStateListener {
        void onAuthSucceeded(@NonNull String macAddress);
        void onLog(@NonNull String message);
    }

    private static final long AUTH_REQ_DELAY_MS = 50L;
    private static final long LEGACY_AUTH_FALLBACK_MS = 2100L;

    private final TrustedUserStore trustedUserStore;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Map<String, Runnable> pendingLegacyFallbacks = new ConcurrentHashMap<>();

    @Nullable
    private Function<String, BleDeviceSession> sessionProvider;
    @Nullable
    private AuthStateListener listener;

    @Inject
    public BleAuthCoordinator(TrustedUserStore trustedUserStore) {
        this.trustedUserStore = trustedUserStore;
    }

    public void configure(@NonNull Function<String, BleDeviceSession> sessionProvider,
                          @NonNull AuthStateListener listener) {
        this.sessionProvider = sessionProvider;
        this.listener = listener;
    }

    /**
     * Called after CCCD notifications are enabled for a connected device.
     * Sends AUTH_REQ (v5.x) and arms a fallback timer for legacy v4.x firmware.
     */
    public void onNotificationsReady(@NonNull String macAddress) {
        mainHandler.postDelayed(() -> {
            Function<String, BleDeviceSession> provider = this.sessionProvider;
            BleDeviceSession session = provider != null ? provider.apply(macAddress) : null;
            if (session == null) {
                return;
            }
            if (session.requestAuthChallenge()) {
                scheduleLegacyFallback(macAddress, LEGACY_AUTH_FALLBACK_MS);
            }
        }, AUTH_REQ_DELAY_MS);
    }

    /**
     * Processes incoming characteristic notifications related to authentication.
     * Returns true if the payload was an auth challenge or AUTH_OK packet and was consumed.
     */
    public boolean handleIncomingNotification(@NonNull String macAddress, @NonNull byte[] payload) {
        return dispatchChallengeResponseIfPresent(macAddress, payload)
                || handleAuthOkIfPresent(macAddress, payload);
    }

    public void cancelFallback(@NonNull String macAddress) {
        Runnable existing = pendingLegacyFallbacks.remove(macAddress);
        if (existing != null) {
            mainHandler.removeCallbacks(existing);
        }
    }

    public void clearAll() {
        for (Runnable callback : pendingLegacyFallbacks.values()) {
            mainHandler.removeCallbacks(callback);
        }
        pendingLegacyFallbacks.clear();
    }

    private boolean dispatchChallengeResponseIfPresent(@NonNull String macAddress, @NonNull byte[] payload) {
        byte[] authResp = trustedUserStore.handleAuthChallengeIfPresent(macAddress, payload);
        if (authResp == null) {
            return false;
        }
        Function<String, BleDeviceSession> provider = this.sessionProvider;
        BleDeviceSession session = provider != null ? provider.apply(macAddress) : null;
        if (session == null) {
            return false;
        }
        session.sendAuthChallengeResponse(authResp);
        return true;
    }

    private boolean handleAuthOkIfPresent(@NonNull String macAddress, @NonNull byte[] payload) {
        BleAuthPacket matched = BleAuthPacket.matchAuthSuccess(payload);
        if (matched == null) {
            return false;
        }
        cancelFallback(macAddress);
        AuthStateListener currentListener = this.listener;
        if (currentListener != null) {
            currentListener.onLog("Auth verified (" + matched.getWireValue()
                    + ") for [" + macAddress + "] -> marking CONNECTED");
            mainHandler.post(() -> currentListener.onAuthSucceeded(macAddress));
        }
        return true;
    }

    // TODO: Remove once legacy v4.x firmware support is retired.
    private void scheduleLegacyFallback(@NonNull String macAddress, long delayMs) {
        cancelFallback(macAddress);
        Runnable fallback = () -> {
            pendingLegacyFallbacks.remove(macAddress);
            Function<String, BleDeviceSession> provider = this.sessionProvider;
            if (provider == null || provider.apply(macAddress) == null) {
                return;
            }
            AuthStateListener currentListener = this.listener;
            if (currentListener != null) {
                currentListener.onLog("No AUTH_CHALLENGE/AUTH_OK from [" + macAddress
                        + "] within " + delayMs + "ms -> assuming legacy firmware, marking CONNECTED");
                currentListener.onAuthSucceeded(macAddress);
            }
        };
        pendingLegacyFallbacks.put(macAddress, fallback);
        mainHandler.postDelayed(fallback, delayMs);
    }
}