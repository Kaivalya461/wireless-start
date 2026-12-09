package in.kvapps.wirelessstart.mapper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import in.kvapps.wirelessstart.model.TrustedInviteEntity;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleAccessEntity;
import in.kvapps.wirelessstart.model.VehicleAccessListItemProjection;

public final class VehicleAccessProjectionMapper {

    private VehicleAccessProjectionMapper() {}

    @NonNull
    public static List<VehicleAccessListItemProjection> merge(
            @NonNull List<VehicleAccessEntity> accessList,
            @NonNull List<TrustedInviteEntity> inviteList,
            @NonNull Map<String, Vehicle> vehicleById
    ) {
        Map<String, VehicleAccessListItemProjection> mergedByName = new LinkedHashMap<>();

        for (VehicleAccessEntity access : accessList) {
            String vId = access.getVehicleId();
            Vehicle vehicle = vehicleById.get(access.getVehicleId());
            String vehicleName = vehicle != null && vehicle.getName() != null
                    ? vehicle.getName()
                    : "";
            boolean isActive = vehicle != null && vehicle.isActive();

            VehicleAccessListItemProjection item = VehicleAccessListItemProjection.fromVehicleAccess(
                    access,
                    vehicleName,
                    access.getUserEmail(),
                    isActive
            );
            mergedByName.put(item.getPrimaryKey(), item);
        }

        for (TrustedInviteEntity invite : inviteList) {
            VehicleAccessListItemProjection item =
                    VehicleAccessListItemProjection.fromTrustedInvite(invite);
            mergedByName.putIfAbsent(item.getPrimaryKey(), item);
        }

        List<VehicleAccessListItemProjection> result = new ArrayList<>(mergedByName.values());
        result.sort(Comparator.comparing(
                VehicleAccessListItemProjection::vehicleName,
                String.CASE_INSENSITIVE_ORDER
        ));
        return result;
    }
}