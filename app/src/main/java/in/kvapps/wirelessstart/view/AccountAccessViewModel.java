package in.kvapps.wirelessstart.view;

import android.app.Application;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

import javax.inject.Inject;

import dagger.hilt.android.lifecycle.HiltViewModel;
import in.kvapps.wirelessstart.AccountAccessUiState;
import in.kvapps.wirelessstart.dto.RestoredVehicle;
import in.kvapps.wirelessstart.enums.AccessStatus;
import in.kvapps.wirelessstart.helper.VehicleOnboardingHelper;
import in.kvapps.wirelessstart.helper.WirelessStartFirestoreHelper;
import in.kvapps.wirelessstart.model.AccountAccessEntity;
import in.kvapps.wirelessstart.model.OwnerProfile;
import in.kvapps.wirelessstart.repository.AccountAccessRepository;
import in.kvapps.wirelessstart.repository.VehicleAccessRepository;
import in.kvapps.wirelessstart.repository.VehicleRepository;

@HiltViewModel
public class AccountAccessViewModel extends AndroidViewModel {

    private static final String TAG = "AccountAccessViewModel";
    private static final int MAX_VEHICLES = 2;

    private final AccountAccessRepository accountAccessRepository;
    private final VehicleAccessRepository vehicleAccessRepository;
    private final VehicleRepository vehicleRepository;
    private final WirelessStartFirestoreHelper firestoreHelper;
    private final ConnectivityManager connectivityManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final MutableLiveData<AccountAccessUiState> uiState;

    @Nullable
    private ConnectivityManager.NetworkCallback networkCallback;

    @Inject
    public AccountAccessViewModel(
            @NonNull Application application,
            @NonNull AccountAccessRepository accountAccessRepository,
            @NonNull VehicleAccessRepository vehicleAccessRepository,
            @NonNull VehicleRepository vehicleRepository,
            @NonNull WirelessStartFirestoreHelper firestoreHelper) {
        super(application);
        this.accountAccessRepository = accountAccessRepository;
        this.vehicleAccessRepository = vehicleAccessRepository;
        this.vehicleRepository = vehicleRepository;
        this.firestoreHelper = firestoreHelper;
        this.connectivityManager = application.getSystemService(ConnectivityManager.class);
        this.uiState = new MutableLiveData<>(AccountAccessUiState.initial(checkInternetAvailable()));
        registerNetworkCallback();
        reloadAccessState();
    }

    @NonNull
    public LiveData<AccountAccessUiState> getUiState() {
        return uiState;
    }

    public void refreshConnectivity() {
        updateState(current -> current.withOnline(checkInternetAvailable()));
    }

    public void reloadAccessState() {
        accountAccessRepository.getActiveAccountAsync(cached -> {
            if (cached == null) {
                updateState(current -> current.withData(null, Collections.emptyList()));
                return;
            }

            String ownerEmail = normalizeEmail(cached.getEmail());
            OwnerProfile cachedOwner = new OwnerProfile(cached.getDisplayName(), ownerEmail);

            if (!ownerEmail.isEmpty()) {
                vehicleAccessRepository.getAccessItemsAsync(ownerEmail, cachedVehicles -> {
                    Log.d(TAG, "reloadAccessState: email=" + ownerEmail
                            + ", cachedVehiclesCount=" + cachedVehicles.size());
                    updateState(current -> current.withData(cachedOwner, cachedVehicles));
                });
            } else {
                updateState(current -> current.withData(cachedOwner, Collections.emptyList()));
            }
        });
    }

    public void sendOtp(@NonNull String email,
                        @NonNull WirelessStartFirestoreHelper.SendOtpCallback callback) {
        firestoreHelper.sendSixDigitOtp(email, callback);
    }

    public void verifyOtp(@NonNull String email,
                          @NonNull String otpCode,
                          @NonNull WirelessStartFirestoreHelper.VerifyOtpCallback callback) {
        firestoreHelper.verifyOtpAndLoadUser(email, otpCode, callback);
    }

    public void checkCanAddVehicle(@NonNull CanAddVehicleCallback callback) {
        vehicleRepository.getAllTargetMacAddressesAsync(existingMacs -> {
            List<String> macs = existingMacs != null ? existingMacs : Collections.emptyList();
            mainHandler.post(() -> {
                if (macs.size() >= MAX_VEHICLES) {
                    callback.onLimitReached(MAX_VEHICLES);
                } else {
                    callback.onCanAdd(macs);
                }
            });
        });
    }

    public void persistVerifiedAccount(@NonNull OwnerProfile ownerProfile,
                                       @Nullable Runnable onComplete) {
        String normalizedEmail = normalizeEmail(ownerProfile.email());
        OwnerProfile normalizedOwner = new OwnerProfile(ownerProfile.name(), normalizedEmail);

        if (normalizedEmail.isEmpty()) {
            updateState(current -> current.withData(normalizedOwner, Collections.emptyList()));
            runOnMain(onComplete);
            return;
        }

        AccountAccessEntity entity = new AccountAccessEntity(
                normalizedEmail,
                normalizedOwner.name(),
                AccessStatus.OWNER.name(),
                System.currentTimeMillis()
        );
        accountAccessRepository.upsert(entity, () -> {
            updateState(current -> current.withData(normalizedOwner, Collections.emptyList()));
            runOnMain(onComplete);
        });
    }

    public void signOut() {
        accountAccessRepository.getActiveAccountAsync(active -> {
            firestoreHelper.signOut();
            if (active != null) {
                vehicleAccessRepository.clearForOwner(normalizeEmail(active.getEmail()));
            }
            accountAccessRepository.clearAll(() ->
                    updateState(current -> current.withSignOutCompleted("Signed out"))
            );
        });
    }

    public void restoreVehicles(@Nullable VehicleOnboardingHelper onboardingHelper) {
        if (onboardingHelper == null) return;

        if (!checkInternetAvailable()) {
            updateState(current -> current
                    .withOnline(false)
                    .withToast("No internet connection. Cannot restore vehicles right now."));
            return;
        }

        updateState(current -> current.withOnline(true).withRestoring(true));

        onboardingHelper.restoreVehicles(new VehicleOnboardingHelper.RestoreCallback() {
            @Override
            public void onRestored(@NonNull List<RestoredVehicle> restoredVehicles) {
                updateState(current -> current
                        .withRestoring(false)
                        .withToast("Restored " + restoredVehicles.size() + " vehicle(s)"));
                reloadAccessState();
            }

            @Override
            public void onError(@NonNull String message) {
                updateState(current -> current
                        .withRestoring(false)
                        .withToast("Restore failed: " + message));
            }
        });
    }

    public void consumeEvents() {
        updateState(AccountAccessUiState::clearTransientEvents);
    }

    @Override
    protected void onCleared() {
        unregisterNetworkCallback();
        firestoreHelper.shutdown();
        super.onCleared();
    }

    private void runOnMain(@Nullable Runnable runnable) {
        if (runnable == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runnable.run();
        } else {
            mainHandler.post(runnable);
        }
    }

    private void registerNetworkCallback() {
        if (connectivityManager == null) return;

        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                updateState(current -> current.withOnline(checkInternetAvailable()));
            }

            @Override
            public void onLost(@NonNull Network network) {
                updateState(current -> current.withOnline(checkInternetAvailable()));
            }

            @Override
            public void onCapabilitiesChanged(@NonNull Network network,
                                              @NonNull NetworkCapabilities caps) {
                boolean hasValidatedInternet =
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
                updateState(current -> current.withOnline(hasValidatedInternet));
            }
        };

        NetworkRequest request = new NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build();
        try {
            connectivityManager.registerNetworkCallback(request, networkCallback);
        } catch (SecurityException e) {
            Log.w(TAG, "Unable to register network callback", e);
        }
    }

    private void unregisterNetworkCallback() {
        if (connectivityManager != null && networkCallback != null) {
            try {
                connectivityManager.unregisterNetworkCallback(networkCallback);
            } catch (IllegalArgumentException ignored) {
            }
            networkCallback = null;
        }
    }

    private boolean checkInternetAvailable() {
        if (connectivityManager == null) return false;
        Network activeNetwork = connectivityManager.getActiveNetwork();
        if (activeNetwork == null) return false;
        NetworkCapabilities caps = connectivityManager.getNetworkCapabilities(activeNetwork);
        return caps != null
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    private void updateState(@NonNull StateReducer reducer) {
        AccountAccessUiState current = uiState.getValue();
        if (current == null) {
            current = AccountAccessUiState.initial(checkInternetAvailable());
        }
        uiState.postValue(reducer.reduce(current));
    }

    @NonNull
    private String normalizeEmail(@Nullable String email) {
        return email != null ? email.trim().toLowerCase(Locale.ROOT) : "";
    }

    @FunctionalInterface
    private interface StateReducer {
        @NonNull
        AccountAccessUiState reduce(@NonNull AccountAccessUiState current);
    }

    public interface CanAddVehicleCallback {
        void onCanAdd(@NonNull List<String> existingMacs);
        void onLimitReached(int maxVehicles);
    }
}