package in.kvapps.wirelessstart.ble.security;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.function.Function;

import javax.inject.Inject;
import javax.inject.Singleton;

import in.kvapps.wirelessstart.ble.BleDeviceSession;
import in.kvapps.wirelessstart.enums.BleAuthPacket;
import in.kvapps.wirelessstart.repository.AccountAccessRepository;

@Singleton
public class BleAuthCoordinator {

    public interface AuthStateListener {
        void onAuthSucceeded(@NonNull String macAddress);
        void onLog(@NonNull String message);
    }

    private static final long AUTH_REQ_DELAY_MS = 50L;

    private final TrustedUserStore trustedUserStore;
    private final AccountAccessRepository accountAccessRepository;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    @Nullable
    private volatile String cachedUserEmail;

    @Nullable
    private Function<String, BleDeviceSession> sessionProvider;
    @Nullable
    private AuthStateListener listener;

    @Inject
    public BleAuthCoordinator(TrustedUserStore trustedUserStore, AccountAccessRepository accountAccessRepository) {
        this.trustedUserStore = trustedUserStore;
        this.accountAccessRepository = accountAccessRepository;
    }

    public void configure(@NonNull Function<String, BleDeviceSession> sessionProvider,
                          @NonNull AuthStateListener listener) {
        this.sessionProvider = sessionProvider;
        this.listener = listener;
    }

    /**
     * Called after CCCD notifications are enabled for a connected device.
     * Sends AUTH_REQ to initiate challenge-response authentication.
     */
    public void onNotificationsReady(@NonNull String macAddress) {
        accountAccessRepository.getOwnerAccountAsync(account -> {
            if (account != null && !account.getEmail().isEmpty()) {
                cachedUserEmail = account.getEmail();
            }
        });

        mainHandler.postDelayed(() -> {
            Function<String, BleDeviceSession> provider = this.sessionProvider;
            BleDeviceSession session = provider != null ? provider.apply(macAddress) : null;
            if (session == null) {
                return;
            }
            session.requestAuthChallenge();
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

    private boolean dispatchChallengeResponseIfPresent(@NonNull String macAddress, @NonNull byte[] payload) {
        byte[] authResp = trustedUserStore.handleAuthChallengeIfPresent(macAddress, cachedUserEmail, payload);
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
        AuthStateListener currentListener = this.listener;
        if (currentListener != null) {
            currentListener.onLog("Auth verified for [" + macAddress + "]");
            mainHandler.post(() -> currentListener.onAuthSucceeded(macAddress));
        }
        return true;
    }

    public void setLoggedInUserEmail(@NonNull String userEmail) {
        this.cachedUserEmail = userEmail;
    }
}