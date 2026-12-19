package in.kvapps.wirelessstart;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;

import javax.inject.Inject;

import dagger.hilt.android.AndroidEntryPoint;
import in.kvapps.wirelessstart.ble.BleCommandManager;
import in.kvapps.wirelessstart.ble.BleManager;
import in.kvapps.wirelessstart.ble.security.TrustedUserStore;
import in.kvapps.wirelessstart.enums.AckStatus;
import in.kvapps.wirelessstart.enums.AuthRole;
import in.kvapps.wirelessstart.enums.BleCommand;
import in.kvapps.wirelessstart.model.TrustedInviteEntity;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleAccessWithUser;
import in.kvapps.wirelessstart.repository.TrustedInviteRepository;
import in.kvapps.wirelessstart.repository.VehicleAccessRepository;
import in.kvapps.wirelessstart.repository.VehicleRepository;
import in.kvapps.wirelessstart.util.AccountUtils;
import in.kvapps.wirelessstart.util.UiUtils;
import in.kvapps.wirelessstart.util.VehicleCloudSync;

@AndroidEntryPoint
public class VehicleSlotAccessActivity extends AppCompatActivity {

    public static final String EXTRA_VEHICLE_ID = "extra_vehicle_id";
    public static final String EXTRA_VEHICLE_SUBTITLE = "extra_vehicle_subtitle";

    @Inject VehicleAccessRepository vehicleAccessRepository;
    @Inject VehicleRepository vehicleRepository;
    @Inject BleCommandManager bleCommandManager;
    @Inject BleManager bleManager;
    @Inject VehicleCloudSync vehicleCloudSync;
    @Inject TrustedInviteRepository trustedInviteRepository;
    @Inject TrustedUserStore trustedUserStore;

    private String vehicleId;
    private String vehicleMac;
    private SlotAdapter adapter;
    private MaterialCardView disconnectedBanner;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_vehicle_slot_access);

        vehicleId = getIntent().getStringExtra(EXTRA_VEHICLE_ID);
        String subtitle = getIntent().getStringExtra(EXTRA_VEHICLE_SUBTITLE);

        if (vehicleId == null || vehicleId.isEmpty()) {
            finish();
            return;
        }

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        disconnectedBanner = findViewById(R.id.bar_vehicle_disconnected);

        TextView subtitleView = findViewById(R.id.txt_vehicle_subtitle);
        if (subtitle != null && !subtitle.isEmpty()) {
            subtitleView.setText(subtitle);
        }

        RecyclerView recyclerView = findViewById(R.id.recycler_vehicle_slots);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        adapter = new SlotAdapter(this::onRevokeClicked);
        recyclerView.setAdapter(adapter);

        loadVehicleMac();

        vehicleAccessRepository.observeAccessListForVehicle(vehicleId).observe(this, accessList -> {
            adapter.submitList(accessList != null ? accessList : new ArrayList<>());
        });

        findViewById(R.id.btn_refresh_slots).setOnClickListener(v -> {
            if (vehicleMac == null || vehicleMac.isEmpty()) {
                Toast.makeText(this, "Vehicle BLE MAC not found", Toast.LENGTH_SHORT).show();
                return;
            }
            bleCommandManager.sendSecurityCommand(vehicleMac, BleCommand.GET_ALL_SLOTS, null,
                    result -> {
                var ackStatus = result.getAckStatus();
                String msg = AckStatus.SUCCESS == ackStatus
                        ? "Synced slots from the firmware"
                        : "Could not sync slots\n" + ackStatus.getReason();
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            });
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateConnectionBanner();
    }

    private void updateConnectionBanner() {
        if (disconnectedBanner == null) return;
        boolean isConnected = isTargetVehicleConnected();
        disconnectedBanner.setVisibility(isConnected ? View.GONE : View.VISIBLE);
    }

    private boolean isTargetVehicleConnected() {
        if (vehicleMac == null || vehicleMac.isEmpty()) {
            return false;
        }

        return bleManager != null && bleManager.isConnected(vehicleMac);
    }

    private void loadVehicleMac() {
        Executors.newSingleThreadExecutor().execute(() -> {
            Vehicle vehicle = vehicleRepository.getVehicleById(vehicleId);
            String mac = vehicle != null ? vehicle.getMacAddress() : null;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                vehicleMac = mac;
                updateConnectionBanner();
            });
        });
    }

    private void onRevokeClicked(VehicleAccessWithUser item) {
        if (vehicleMac == null || vehicleMac.isEmpty()) {
            Toast.makeText(this, "Vehicle BLE MAC not found", Toast.LENGTH_SHORT).show();
            return;
        }

        if (!isTargetVehicleConnected()) {
            Toast.makeText(this, "Vehicle is not connected over BLE", Toast.LENGTH_SHORT).show();
            return;
        }

        String targetLabel = (item.displayName != null && !item.displayName.trim().isEmpty())
                ? item.displayName.trim()
                : "Slot #" + item.slotId;

        new MaterialAlertDialogBuilder(this)
                .setTitle("Revoke Slot Access?")
                .setMessage("Remove trusted access for " + targetLabel + "?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Revoke", (dialog, which) -> executeRevokeSlot(item))
                .show();
    }

    private void executeRevokeSlot(@NonNull VehicleAccessWithUser item) {
        bleCommandManager.sendSecurityCommand(
                vehicleMac,
                BleCommand.REVOKE_SLOT,
                new byte[]{ (byte) item.slotId },
                result -> {
                    var ackStatus = result.getAckStatus();
                    if (AckStatus.SUCCESS != ackStatus) {
                        showToast("Failed to revoke Slot#" + item.slotId + "\n" + ackStatus.getReason());
                        return;
                    }
                    handleRevokeSuccess(vehicleMac, item);
                }
        );
    }

    private void handleRevokeSuccess(@NonNull String targetMac, @NonNull VehicleAccessWithUser item) {
        String userEmail = item.userEmail.trim();

        trustedUserStore.removeByMacAndEmail(targetMac, userEmail);

        vehicleAccessRepository.markSlotRevoked(
                vehicleId,
                item.slotId,
                null
        );

        if (!userEmail.isEmpty()) {
            cleanupCloudAndLocalInvite(targetMac, userEmail, item.slotId);
        }
    }

    private void cleanupCloudAndLocalInvite(@NonNull String targetMac, @NonNull String userEmail, @NonNull int slotId) {
        String inviteId = AccountUtils.buildInviteId(targetMac, userEmail);
        trustedInviteRepository.getByInviteId(inviteId, inviteEntity -> {
            if (inviteEntity == null || isActivityDestroyed()) {
                return;
            }

            vehicleCloudSync.deleteTrustedInvite(
                    inviteEntity.toDto(),
                    new VehicleCloudSync.ActionCallback() {
                        @Override
                        public void onSuccess() {
                            trustedInviteRepository.deleteInviteById(inviteId, null);
//                                    () -> showToast("Revoked Slot #" + slotId));
                        }

                        @Override
                        public void onError(@NonNull String message) {
                            showToast(message);
                        }
                    }
            );
        });
    }

    private boolean isActivityDestroyed() {
        return isFinishing() || isDestroyed();
    }

    private void showToast(@NonNull String message) {
        if (isActivityDestroyed()) {
            return;
        }
        runOnUiThread(() -> {
            if (!isActivityDestroyed()) {
                Toast.makeText(this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private static class SlotAdapter extends RecyclerView.Adapter<SlotAdapter.SlotViewHolder> {

        interface OnRevokeClick {
            void onRevoke(VehicleAccessWithUser item);
        }

        private final OnRevokeClick onRevokeClick;
        private List<VehicleAccessWithUser> items = new ArrayList<>();

        SlotAdapter(OnRevokeClick onRevokeClick) {
            this.onRevokeClick = onRevokeClick;
        }

        void submitList(List<VehicleAccessWithUser> newItems) {
            this.items = newItems;
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public SlotViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_vehicle_slot_access, parent, false);
            return new SlotViewHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull SlotViewHolder holder, int position) {
            VehicleAccessWithUser item = items.get(position);
            boolean hasName = item.displayName != null && !item.displayName.trim().isEmpty();
            boolean hasEmail = item.userEmail != null && !item.userEmail.trim().isEmpty();

            String title = hasName
                    ? item.displayName.trim()
                    : (hasEmail ? item.userEmail.trim() : "Slot #" + item.slotId);
            holder.userLabel.setText(title);
            holder.detail.setText("Slot #" + item.slotId);

            if (hasEmail) {
                holder.emailText.setVisibility(View.VISIBLE);
                holder.emailText.setText(item.userEmail.trim());
            } else {
                holder.emailText.setVisibility(View.GONE);
                holder.emailText.setText("");
            }

            AuthRole role = parseAuthRole(item.role);
            holder.roleBadge.setText(role != null ? role.getLabel() : "");
            UiUtils.applyRoleBadgeStyle(holder.roleBadge, role);

            boolean canRevoke = (role == AuthRole.TRUSTED || role == AuthRole.INVITED);
            holder.revokeBtn.setVisibility(canRevoke ? View.VISIBLE : View.GONE);
            holder.revokeBtn.setOnClickListener(v -> onRevokeClick.onRevoke(item));
        }

        private AuthRole parseAuthRole(String rawStatus) {
            if (rawStatus == null || rawStatus.trim().isEmpty()) {
                return AuthRole.UNKNOWN;
            }
            try {
                return AuthRole.valueOf(rawStatus.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return AuthRole.UNKNOWN;
            }
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class SlotViewHolder extends RecyclerView.ViewHolder {
            final TextView userLabel;
            final TextView detail;
            final TextView emailText;
            final TextView roleBadge;
            final MaterialButton revokeBtn;

            SlotViewHolder(@NonNull View itemView) {
                super(itemView);
                userLabel = itemView.findViewById(R.id.txt_slot_user_label);
                detail = itemView.findViewById(R.id.txt_slot_detail);
                emailText = itemView.findViewById(R.id.txt_slot_email);
                roleBadge = itemView.findViewById(R.id.badge_slot_role);
                revokeBtn = itemView.findViewById(R.id.btn_revoke_slot);
            }
        }
    }
}