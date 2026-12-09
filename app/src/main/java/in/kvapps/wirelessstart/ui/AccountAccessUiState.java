package in.kvapps.wirelessstart.ui;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.List;

import in.kvapps.wirelessstart.model.OwnerProfile;
import in.kvapps.wirelessstart.model.VehicleAccessListItemProjection;

public class AccountAccessUiState {

    @Nullable
    private final OwnerProfile owner;
    @NonNull
    private final List<VehicleAccessListItemProjection> vehicles;
    private final boolean isOnline;
    private final boolean isRestoring;
    @Nullable
    private final String toastMessage;
    private final boolean signOutCompleted;

    public AccountAccessUiState(@Nullable OwnerProfile owner,
                                @NonNull List<VehicleAccessListItemProjection> vehicles,
                                boolean isOnline,
                                boolean isRestoring,
                                @Nullable String toastMessage,
                                boolean signOutCompleted) {
        this.owner = owner;
        this.vehicles = vehicles;
        this.isOnline = isOnline;
        this.isRestoring = isRestoring;
        this.toastMessage = toastMessage;
        this.signOutCompleted = signOutCompleted;
    }

    public static AccountAccessUiState initial(boolean isOnline) {
        return new AccountAccessUiState(
                null,
                Collections.emptyList(),
                isOnline,
                false,
                null,
                false
        );
    }

    public AccountAccessUiState withData(@Nullable OwnerProfile newOwner,
                                         @NonNull List<VehicleAccessListItemProjection> newVehicles) {
        return new AccountAccessUiState(
                newOwner,
                newVehicles,
                this.isOnline,
                this.isRestoring,
                null,
                false
        );
    }

    public AccountAccessUiState withOnline(boolean online) {
        return new AccountAccessUiState(
                this.owner,
                this.vehicles,
                online,
                this.isRestoring,
                null,
                false
        );
    }

    public AccountAccessUiState withRestoring(boolean restoring) {
        return new AccountAccessUiState(
                this.owner,
                this.vehicles,
                this.isOnline,
                restoring,
                null,
                false
        );
    }

    public AccountAccessUiState withToast(@Nullable String message) {
        return new AccountAccessUiState(
                this.owner,
                this.vehicles,
                this.isOnline,
                this.isRestoring,
                message,
                false
        );
    }

    public AccountAccessUiState withSignOutCompleted(@Nullable String message) {
        return new AccountAccessUiState(
                null,
                Collections.emptyList(),
                this.isOnline,
                false,
                message,
                true
        );
    }

    public AccountAccessUiState clearTransientEvents() {
        if (this.toastMessage == null && !this.signOutCompleted) {
            return this;
        }
        return new AccountAccessUiState(
                this.owner,
                this.vehicles,
                this.isOnline,
                this.isRestoring,
                null,
                false
        );
    }

    @Nullable
    public OwnerProfile getOwner() {
        return owner;
    }

    @NonNull
    public List<VehicleAccessListItemProjection> getVehicles() {
        return vehicles;
    }

    public boolean isOnline() {
        return isOnline;
    }

    public boolean isRestoring() {
        return isRestoring;
    }

    @Nullable
    public String getToastMessage() {
        return toastMessage;
    }

    public boolean isSignOutCompleted() {
        return signOutCompleted;
    }
}