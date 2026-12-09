package in.kvapps.wirelessstart.ui;

import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MediatorLiveData;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import in.kvapps.wirelessstart.enums.AuthRole;
import in.kvapps.wirelessstart.mapper.VehicleAccessProjectionMapper;
import in.kvapps.wirelessstart.model.TrustedInviteEntity;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleAccessEntity;
import in.kvapps.wirelessstart.model.VehicleAccessListItemProjection;

public class VehicleAccessProjectionLiveData extends MediatorLiveData<List<VehicleAccessListItemProjection>> {

    private List<VehicleAccessEntity> latestAccessList = Collections.emptyList();
    private List<Vehicle> latestVehicles = Collections.emptyList();
    private List<TrustedInviteEntity> latestInvites = Collections.emptyList();

    public VehicleAccessProjectionLiveData(
            @NonNull LiveData<List<VehicleAccessEntity>> accessSource,
            @NonNull LiveData<List<Vehicle>> vehicleSource,
            @NonNull LiveData<List<TrustedInviteEntity>> inviteSource
    ) {
        addSource(accessSource, accessList -> {
            latestAccessList = accessList != null ? accessList : Collections.emptyList();
            recompute();
        });

        addSource(vehicleSource, vehicles -> {
            latestVehicles = vehicles != null ? vehicles : Collections.emptyList();
            recompute();
        });

        addSource(inviteSource, invites -> {
            latestInvites = invites != null ? invites : Collections.emptyList();
            recompute();
        });
    }

    private void recompute() {
        Map<String, Vehicle> vehicleById = new HashMap<>(latestVehicles.size());
        for (Vehicle vehicle : latestVehicles) {
            vehicleById.put(vehicle.getId(), vehicle);
        }

        setValue(VehicleAccessProjectionMapper.merge(
                latestAccessList,
                latestInvites,
                vehicleById
        ));
    }
}