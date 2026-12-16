package in.kvapps.wirelessstart.view;

import android.app.Application;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MediatorLiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Observer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import javax.inject.Inject;

import dagger.hilt.android.lifecycle.HiltViewModel;
import in.kvapps.wirelessstart.enums.AuthRole;
import in.kvapps.wirelessstart.helper.VehicleOnboardingHelper;
import in.kvapps.wirelessstart.helper.WirelessStartFirestoreHelper;
import in.kvapps.wirelessstart.model.AccountAccessEntity;
import in.kvapps.wirelessstart.model.OwnerProfile;
import in.kvapps.wirelessstart.model.TrustedInviteEntity;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleAccessEntity;
import in.kvapps.wirelessstart.model.VehicleAccessListItemProjection;
import in.kvapps.wirelessstart.repository.AccountAccessRepository;
import in.kvapps.wirelessstart.repository.TrustedInviteRepository;
import in.kvapps.wirelessstart.repository.VehicleAccessRepository;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.ui.AccountAccessUiState;
import in.kvapps.wirelessstart.ui.VehicleAccessProjectionLiveData;

@HiltViewModel
public class AccountAccessViewModel extends AndroidViewModel {

    private static final String TAG = "AccountAccessViewModel";
    private static final int MAX_VEHICLES = 7;

    private final AccountAccessRepository accountAccessRepository;
    private final VehicleAccessRepository vehicleAccessRepository;
    private final TrustedInviteRepository trustedInviteRepository;
    private final VehicleRepository vehicleRepository;
    private final WirelessStartFirestoreHelper firestoreHelper;
    private final ConnectivityManager connectivityManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final MutableLiveData<AccountAccessUiState> uiState;

    private final MediatorLiveData<List<VehicleAccessListItemProjection>> projectionMediator =
            new MediatorLiveData<>();
    private final Observer<List<VehicleAccessListItemProjection>> projectionObserver =
            this::handleNewProjections;

    @Nullable
    private ConnectivityManager.NetworkCallback networkCallback;

    @Nullable
    private OwnerProfile currentOwner;
    @Nullable
    private String observedEmail;
    @Nullable
    private Uri cachedPhotoUri;

    @Nullable
    private LiveData<List<VehicleAccessEntity>> currentAccessSource;
    @Nullable
    private VehicleAccessProjectionLiveData activeProjectionLiveData;

    private final LiveData<List<Vehicle>> vehicleSource;
    private final LiveData<List<TrustedInviteEntity>> inviteSource;

    @Inject
    public AccountAccessViewModel(
            @NonNull Application application,
            @NonNull AccountAccessRepository accountAccessRepository,
            @NonNull VehicleAccessRepository vehicleAccessRepository,
            @NonNull TrustedInviteRepository trustedInviteRepository,
            @NonNull VehicleRepository vehicleRepository,
            @NonNull WirelessStartFirestoreHelper firestoreHelper) {
        super(application);
        this.accountAccessRepository = accountAccessRepository;
        this.vehicleAccessRepository = vehicleAccessRepository;
        this.trustedInviteRepository = trustedInviteRepository;
        this.vehicleRepository = vehicleRepository;
        this.firestoreHelper = firestoreHelper;
        this.connectivityManager = application.getSystemService(ConnectivityManager.class);
        this.uiState = new MutableLiveData<>(AccountAccessUiState.initial(checkInternetAvailable()));

        // Adjust method names to match VehicleRepository and TrustedInviteRepository if different
        this.vehicleSource = vehicleRepository.observeAllVehicles();
        this.inviteSource = trustedInviteRepository.observeAllInvites();

        registerNetworkCallback();
        initProjectionStream(null);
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
        accountAccessRepository.getOwnerAccountAsync(cached -> {
            if (cached == null) {
                mainHandler.post(() -> {
                    currentOwner = null;
                    observedEmail = null;
                    cachedPhotoUri = null;
                    initProjectionStream(null);
                    updateState(current -> current.withData(null, Collections.emptyList()));
                });
                return;
            }

            String ownerEmail = normalizeEmail(cached.getEmail());

            mainHandler.post(() -> {
                Uri resolvedUri = resolvePhotoUri(ownerEmail, null);
                OwnerProfile owner = new OwnerProfile(cached.getDisplayName(), ownerEmail, resolvedUri);
                currentOwner = owner;
                if (!ownerEmail.isEmpty()) {
                    attachAccessSourceForEmail(ownerEmail);
                } else {
                    observedEmail = null;
                    initProjectionStream(null);
                    updateState(current -> current.withData(currentOwner, Collections.emptyList()));
                }
            });
        });
    }

    public void persistVerifiedAccount(@NonNull OwnerProfile ownerProfile,
                                       @Nullable Runnable onComplete) {
        String normalizedEmail = normalizeEmail(ownerProfile.email());
        Uri resolvedUri = resolvePhotoUri(normalizedEmail, ownerProfile.ownerPhotoUri());
        cachedPhotoUri = resolvedUri;

        String resolvedName = resolveDisplayName(ownerProfile.name(), normalizedEmail);
        OwnerProfile normalizedOwner = new OwnerProfile(resolvedName, normalizedEmail, resolvedUri);

        if (normalizedEmail.isEmpty()) {
            mainHandler.post(() -> {
                currentOwner = normalizedOwner;
                observedEmail = null;
                initProjectionStream(null);
                updateState(current -> current.withData(currentOwner, Collections.emptyList()));
                if (onComplete != null) onComplete.run();
            });
            return;
        }

        AccountAccessEntity ownerAccount = new AccountAccessEntity(
                normalizedEmail,
                resolvedName,
                AuthRole.OWNER,
                System.currentTimeMillis()
        );
        ownerAccount.setRole(AuthRole.OWNER.name());

        accountAccessRepository.upsert(ownerAccount, () -> mainHandler.post(() -> {
            currentOwner = normalizedOwner;
            attachAccessSourceForEmail(normalizedEmail);
            if (onComplete != null) onComplete.run();
        }));
    }

    public void signOut() {
        accountAccessRepository.getOwnerAccountAsync(active -> {
            firestoreHelper.signOut();
            if (active != null) {
                vehicleAccessRepository.clearForUser(normalizeEmail(active.getEmail()));
            }
            vehicleRepository.clearAllVehiclesAsync(() ->
                    accountAccessRepository.clearAll(() -> mainHandler.post(() -> {
                        currentOwner = null;
                        observedEmail = null;
                        cachedPhotoUri = null;
                        initProjectionStream(null);
                        updateState(current -> current.withSignOutCompleted("Signed out"));
                    }))
            );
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
        vehicleRepository.getAllActiveTargetMacAddressesAsync(existingMacs -> {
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
            public void onRestored(int restoredVehiclesSize) {
                updateState(current -> current
                        .withRestoring(false)
                        .withToast("Restored " + restoredVehiclesSize + " vehicle(s)"));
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
        projectionMediator.removeObserver(projectionObserver);
        firestoreHelper.shutdown();
        super.onCleared();
    }

    // --- Projection Pipeline ---

    private void attachAccessSourceForEmail(@NonNull String ownerEmail) {
        if (ownerEmail.equals(observedEmail) && activeProjectionLiveData != null) {
            List<VehicleAccessListItemProjection> latest = activeProjectionLiveData.getValue();
            if (currentOwner != null) {
                List<VehicleAccessListItemProjection> items =
                        latest != null ? latest : Collections.emptyList();
                updateState(current -> current.withData(currentOwner, items));
            }
            return;
        }

        observedEmail = ownerEmail;
        LiveData<List<VehicleAccessEntity>> accessSource =
                vehicleAccessRepository.observeAccessEntitiesForUser(ownerEmail);
        initProjectionStream(accessSource);
    }

    private void initProjectionStream(@Nullable LiveData<List<VehicleAccessEntity>> accessSource) {
        if (activeProjectionLiveData != null) {
            projectionMediator.removeSource(activeProjectionLiveData);
        }
        currentAccessSource = accessSource;

        LiveData<List<VehicleAccessEntity>> effectiveAccess =
                accessSource != null ? accessSource : new MutableLiveData<>(Collections.emptyList());

        activeProjectionLiveData = new VehicleAccessProjectionLiveData(
                effectiveAccess,
                vehicleSource,
                inviteSource
        );

        projectionMediator.addSource(activeProjectionLiveData, projectionMediator::setValue);
        projectionMediator.removeObserver(projectionObserver);
        projectionMediator.observeForever(projectionObserver);
    }

    private void handleNewProjections(@Nullable List<VehicleAccessListItemProjection> projections) {
        if (currentOwner == null) {
            updateState(current -> current.withData(null, Collections.emptyList()));
            return;
        }

        if (projections == null || projections.isEmpty()) {
            updateState(current -> current.withData(currentOwner, Collections.emptyList()));
            return;
        }

        String currentEmail = normalizeEmail(currentOwner.email());
        List<VehicleAccessListItemProjection> visible = new ArrayList<>(projections.size());
        for (VehicleAccessListItemProjection item : projections) {
            if (item != null && !shouldHideSelfInvite(item, currentEmail)) {
                visible.add(item);
            }
        }

        updateState(current -> current.withData(currentOwner, visible));
    }

    private boolean shouldHideSelfInvite(
            @NonNull VehicleAccessListItemProjection item,
            @NonNull String normalizedCurrentEmail
    ) {
        return item.isInvite()
                && !normalizedCurrentEmail.isEmpty()
                && normalizedCurrentEmail.equals(normalizeEmail(item.ownerEmail()));
    }

    // --- Connectivity & State Helpers ---

    @Nullable
    private Uri resolvePhotoUri(@NonNull String normalizedEmail,
                                @Nullable Uri incomingPhotoUri) {
        if (incomingPhotoUri != null) {
            return incomingPhotoUri;
        }
        if (currentOwner != null
                && normalizedEmail.equals(normalizeEmail(currentOwner.email()))
                && currentOwner.ownerPhotoUri() != null) {
            return currentOwner.ownerPhotoUri();
        }
        if (cachedPhotoUri != null) {
            return cachedPhotoUri;
        }
        return null;
    }

    @NonNull
    private String resolveDisplayName(@Nullable String incomingName,
                                      @NonNull String normalizedEmail) {
        if (incomingName != null && !incomingName.trim().isEmpty()) {
            return incomingName.trim();
        }
        if (currentOwner != null
                && normalizedEmail.equals(normalizeEmail(currentOwner.email()))
                && currentOwner.name() != null
                && !currentOwner.name().trim().isEmpty()) {
            return currentOwner.name().trim();
        }
        return normalizedEmail;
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