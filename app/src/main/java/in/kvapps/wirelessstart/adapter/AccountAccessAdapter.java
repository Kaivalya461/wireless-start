package in.kvapps.wirelessstart.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.ArrayList;
import java.util.List;

import in.kvapps.wirelessstart.R;
import in.kvapps.wirelessstart.enums.AuthRole;
import in.kvapps.wirelessstart.enums.ItemKind;
import in.kvapps.wirelessstart.model.VehicleAccessListItemProjection;
import in.kvapps.wirelessstart.util.AccountUtils;
import in.kvapps.wirelessstart.util.UiUtils;

public class AccountAccessAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    private static final int VIEW_TYPE_VEHICLE = 0;
    private static final int VIEW_TYPE_ADD_BUTTON = 1;

    public interface OnAddNewVehicleClickListener {
        void onAddNewVehicleClick();
    }

    public interface OnVehicleClickListener {
        void onVehicleClick(@NonNull VehicleAccessListItemProjection item);
    }

    public interface OnVehicleLongClickListener {
        void onVehicleLongClick(@NonNull VehicleAccessListItemProjection item);
    }

    public interface OnInviteActionListener {
        void onAcceptClick(@NonNull VehicleAccessListItemProjection item);
        void onDeclineClick(@NonNull VehicleAccessListItemProjection item);
    }

    public interface OnVehicleActiveToggleListener {
        void onVehicleActiveChanged(@NonNull VehicleAccessListItemProjection item, boolean isActive);
    }

    private final List<VehicleAccessListItemProjection> vehicles = new ArrayList<>();
    @Nullable private final OnAddNewVehicleClickListener addListener;
    @Nullable private final OnVehicleClickListener vehicleClickListener;
    @Nullable private final OnVehicleLongClickListener vehicleLongClickListener;
    @Nullable private final OnInviteActionListener inviteActionListener;
    @Nullable private final OnVehicleActiveToggleListener activeToggleListener;

    public AccountAccessAdapter(@Nullable OnAddNewVehicleClickListener addListener,
                                @Nullable OnVehicleClickListener vehicleClickListener,
                                @Nullable OnVehicleLongClickListener vehicleLongClickListener,
                                @Nullable OnInviteActionListener inviteActionListener,
                                @Nullable OnVehicleActiveToggleListener activeToggleListener) {
        this.addListener = addListener;
        this.vehicleClickListener = vehicleClickListener;
        this.vehicleLongClickListener = vehicleLongClickListener;
        this.inviteActionListener = inviteActionListener;
        this.activeToggleListener = activeToggleListener;
    }

    public void submitList(@Nullable List<VehicleAccessListItemProjection> items) {
        vehicles.clear();
        if (items != null) {
            vehicles.addAll(items);
        }
        notifyDataSetChanged();
    }

    @Override
    public int getItemCount() {
        return vehicles.size() + 1; // +1 for final "+ Add New Vehicle" footer row
    }

    @Override
    public int getItemViewType(int position) {
        return position < vehicles.size() ? VIEW_TYPE_VEHICLE : VIEW_TYPE_ADD_BUTTON;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == VIEW_TYPE_VEHICLE) {
            View view = inflater.inflate(R.layout.item_vehicle_access, parent, false);
            return new VehicleViewHolder(view);
        } else {
            View view = inflater.inflate(R.layout.item_add_vehicle_footer, parent, false);
            return new AddButtonViewHolder(view);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (holder instanceof VehicleViewHolder) {
            ((VehicleViewHolder) holder).bind(vehicles.get(position));
        } else if (holder instanceof AddButtonViewHolder) {
            ((AddButtonViewHolder) holder).bind();
        }
    }

    class VehicleViewHolder extends RecyclerView.ViewHolder {
        private final TextView txtVehicleName;
        private final TextView txtOwnerInfo;
        private final TextView txtTapForDetails;
        private final TextView txtAccessError;
        private final TextView txtAuthRole;
        private final MaterialSwitch switchVehicleActive;
        private final LinearLayout layoutInviteActions;
        private final MaterialButton btnAcceptInvite;
        private final MaterialButton btnDeclineInvite;

        VehicleViewHolder(@NonNull View itemView) {
            super(itemView);
            txtVehicleName = itemView.findViewById(R.id.txt_vehicle_name);
            txtOwnerInfo = itemView.findViewById(R.id.txt_owner_info);
            txtTapForDetails = itemView.findViewById(R.id.txt_tap_for_details);
            txtAccessError = itemView.findViewById(R.id.txt_access_error);
            txtAuthRole = itemView.findViewById(R.id.txt_access_status);
            switchVehicleActive = itemView.findViewById(R.id.switch_vehicle_active);
            layoutInviteActions = itemView.findViewById(R.id.layout_invite_actions);
            btnAcceptInvite = itemView.findViewById(R.id.btn_accept_invite);
            btnDeclineInvite = itemView.findViewById(R.id.btn_decline_invite);
        }

        void bind(@NonNull final VehicleAccessListItemProjection item) {
            txtVehicleName.setText(item.vehicleName());

            AuthRole role = item.role();
            txtAuthRole.setText(role != null ? role.getLabel() : "");

            boolean isAccessItem = item.kind() == ItemKind.ACCESS;
            boolean isConfigComplete = !isAccessItem || item.initialConfigComplete();
            boolean isActive = item.isActive();
            boolean isRevoked = role == AuthRole.REVOKED;
            boolean canToggleActive = isConfigComplete && !isRevoked && isAccessItem;

            txtAccessError.setVisibility(isConfigComplete ? View.GONE : View.VISIBLE);

            txtTapForDetails.setVisibility(
                    (isConfigComplete && isActive && isAccessItem && role == AuthRole.OWNER)
                            ? View.VISIBLE
                            : View.GONE
            );

            String ownerEmail = item.ownerEmail().trim();
            boolean showOwnerInfo = !ownerEmail.isEmpty() && AccountUtils.showOwnerDetails(item.kind(), item.role());
            txtOwnerInfo.setVisibility(showOwnerInfo ? View.VISIBLE : View.GONE);
            txtOwnerInfo.setText(showOwnerInfo ? "Owner: " + ownerEmail : "");

            boolean showInviteActions = isActive && (item.kind() == ItemKind.INVITE || role == AuthRole.INVITED);
            layoutInviteActions.setVisibility(showInviteActions ? View.VISIBLE : View.GONE);
            btnAcceptInvite.setEnabled(showInviteActions);
            btnDeclineInvite.setEnabled(showInviteActions);

            UiUtils.applyRoleBadgeStyle(txtAuthRole, role);

            // Disable entire card when initial setup is incomplete (ACCESS items only); otherwise dim only when inactive
            float contentAlpha = !isConfigComplete ? 0.38f : (isActive ? 1.0f : 0.45f);
            txtVehicleName.setAlpha(contentAlpha);
            txtOwnerInfo.setAlpha(contentAlpha);
            txtAuthRole.setAlpha(contentAlpha);
            txtTapForDetails.setAlpha(contentAlpha);
            layoutInviteActions.setAlpha(contentAlpha);
            switchVehicleActive.setAlpha(isConfigComplete ? 1.0f : 0.38f);
            txtAccessError.setAlpha(1.0f);

            switchVehicleActive.setVisibility((!isRevoked && isAccessItem) ? View.VISIBLE : View.GONE);
            switchVehicleActive.setOnCheckedChangeListener(null);
            switchVehicleActive.setChecked(isActive);
            switchVehicleActive.setEnabled(canToggleActive);

            switchVehicleActive.setOnCheckedChangeListener((buttonView, checked) -> {
                if (isConfigComplete && activeToggleListener != null) {
                    activeToggleListener.onVehicleActiveChanged(item, checked);
                }
            });

            boolean canClickCard = isConfigComplete && isActive && !showInviteActions;
            itemView.setEnabled(isConfigComplete);
            itemView.setClickable(canClickCard);
            itemView.setOnClickListener(v -> {
                if (canClickCard && vehicleClickListener != null) {
                    vehicleClickListener.onVehicleClick(item);
                }
            });

            boolean canLongClickCard = isConfigComplete && !showInviteActions && vehicleLongClickListener != null;
            itemView.setLongClickable(canLongClickCard);
            itemView.setOnLongClickListener(v -> {
                if (canLongClickCard) {
                    vehicleLongClickListener.onVehicleLongClick(item);
                    return true;
                }
                return false;
            });

            btnAcceptInvite.setOnClickListener(v -> {
                if (isActive && inviteActionListener != null) {
                    inviteActionListener.onAcceptClick(item);
                }
            });

            btnDeclineInvite.setOnClickListener(v -> {
                if (isActive && inviteActionListener != null) {
                    inviteActionListener.onDeclineClick(item);
                }
            });
        }
    }

    class AddButtonViewHolder extends RecyclerView.ViewHolder {
        AddButtonViewHolder(@NonNull View itemView) {
            super(itemView);
        }

        void bind() {
            itemView.setOnClickListener(v -> {
                if (addListener != null) {
                    addListener.onAddNewVehicleClick();
                }
            });
        }
    }
}