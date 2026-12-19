package in.kvapps.wirelessstart.adapter;

import android.animation.ValueAnimator;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.ToggleButton;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import in.kvapps.wirelessstart.MyApplication;
import in.kvapps.wirelessstart.R;
import in.kvapps.wirelessstart.ble.ConnectionStateRepository;
import in.kvapps.wirelessstart.ble.VehicleDistanceManager;
import in.kvapps.wirelessstart.data.PreferenceManager;
import in.kvapps.wirelessstart.enums.ConnectionState;
import in.kvapps.wirelessstart.enums.VehicleControlType;
import in.kvapps.wirelessstart.model.Vehicle;
import in.kvapps.wirelessstart.model.VehicleSettings;
import in.kvapps.wirelessstart.model.VehicleWithSettings;
import in.kvapps.wirelessstart.util.UiUtils;
import in.kvapps.wirelessstart.view.GlowCardView;

public class VehicleAdapter extends ListAdapter<VehicleWithSettings, VehicleAdapter.VehicleViewHolder> {

    private final VehicleActionListener listener;
    private final PreferenceManager preferenceManager;
    private final VehicleDistanceManager vehicleDistanceManager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    protected static List<ConnectionState> lastSeenEligibleStatusList = List.of(ConnectionState.DISCONNECTED, ConnectionState.SCANNING);
    public static final String PAYLOAD_VOLTAGE = "PAYLOAD_VOLTAGE";
    public static final String PAYLOAD_GLOW = "PAYLOAD_GLOW";

    public interface VehicleActionListener {
        void onStartClick(Vehicle vehicle, int position);
        void onStopClick(Vehicle vehicle, int position);
        void onReconnectClick(Vehicle vehicle, int position);
        void onVoltageClick(Vehicle vehicle, int position);
        void onPowerClick(Vehicle vehicle, boolean isChecked, int position);
        void onCommandLogsClick(Vehicle vehicle, int position);
    }

    public VehicleAdapter(VehicleActionListener listener,
                          PreferenceManager preferenceManager,
                          VehicleDistanceManager vehicleDistanceManager) {
        super(DIFF_CALLBACK);
        this.listener = listener;
        this.preferenceManager = preferenceManager;
        this.vehicleDistanceManager = vehicleDistanceManager;
    }

    private static final DiffUtil.ItemCallback<VehicleWithSettings> DIFF_CALLBACK = new DiffUtil.ItemCallback<>() {
        @Override
        public boolean areItemsTheSame(@NonNull VehicleWithSettings oldItem, @NonNull VehicleWithSettings newItem) {
            Vehicle v1 = oldItem.getVehicle();
            Vehicle v2 = newItem.getVehicle();
            if (v1 == null || v2 == null) return false;
            return v1.getId().equals(v2.getId());
        }

        @Override
        public boolean areContentsTheSame(@NonNull VehicleWithSettings oldItem, @NonNull VehicleWithSettings newItem) {
            Vehicle v1 = oldItem.getVehicle();
            Vehicle v2 = newItem.getVehicle();
            VehicleSettings s1 = oldItem.getVehicleSettings();
            VehicleSettings s2 = newItem.getVehicleSettings();

            if (v1 == null || v2 == null) return false;

            boolean areSettingsSame = (s1 == null && s2 == null) || (s1 != null && s2 != null &&
                    s1.isStartEngineEnabled() == s2.isStartEngineEnabled() &&
                    s1.isStopEngineEnabled() == s2.isStopEngineEnabled() &&
                    s1.isPowerSwitchEnabled() == s2.isPowerSwitchEnabled());

            return v1.isDefault() == v2.isDefault() &&
                    v1.isConnected() == v2.isConnected() &&
                    v1.isBusy() == v2.isBusy() &&
                    v1.isPoweredOn() == v2.isPoweredOn() &&
                    Objects.equals(v1.getName(), v2.getName()) &&
                    Objects.equals(v1.getVoltage(), v2.getVoltage()) &&
                    Objects.equals(v1.getStatusText(), v2.getStatusText()) &&
                    areSettingsSame;
        }

        @Override
        public Object getChangePayload(@NonNull VehicleWithSettings oldItem, @NonNull VehicleWithSettings newItem) {
            Vehicle v1 = oldItem.getVehicle();
            Vehicle v2 = newItem.getVehicle();
            if (v1 == null || v2 == null) return null;

            if (v1.isDefault() != v2.isDefault() || v1.isConnected() != v2.isConnected()) {
                return PAYLOAD_GLOW;
            }
            if (!Objects.equals(v1.getVoltage(), v2.getVoltage())) {
                return PAYLOAD_VOLTAGE;
            }
            return null;
        }
    };

    @NonNull
    @Override
    public VehicleViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_vehicle_control, parent, false);
        return new VehicleViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull VehicleViewHolder holder, int position, @NonNull List<Object> payloads) {
        if (payloads.isEmpty()) {
            super.onBindViewHolder(holder, position, payloads);
        } else {
            VehicleWithSettings item = getItem(position);
            if (item.getVehicle() != null) {
                for (Object payload : payloads) {
                    if (PAYLOAD_VOLTAGE.equals(payload)) {
                        holder.updateVoltage(item.getVehicle().getVoltage());
                    } else if (PAYLOAD_GLOW.equals(payload)) {
                        // Instant partial update without re-binding click listeners or views
                        holder.updateGlowState(item.getVehicle().isDefault(), item.getVehicle().isConnected());
                    }
                }
            }
        }
    }

    @Override
    public void onBindViewHolder(@NonNull VehicleViewHolder holder, int position) {
        VehicleWithSettings item = getItem(position);
        holder.bind(item.getVehicle(), item.getVehicleSettings(), listener, position,
                preferenceManager, vehicleDistanceManager);
    }

    public void triggerCooldown(Vehicle vehicle, long cooldownMillis) {
        if (vehicle == null) return;

        List<VehicleWithSettings> currentList = getCurrentList();
        int position = -1;
        for (int i = 0; i < currentList.size(); i++) {
            if (currentList.get(i).getVehicle() != null &&
                    currentList.get(i).getVehicle().getId().equals(vehicle.getId())) {
                position = i;
                break;
            }
        }
        if (position == -1) return;

        vehicle.setBusy(true);
        notifyItemChanged(position);

        final String targetVehicleId = vehicle.getId();
        handler.postDelayed(() -> {
            List<VehicleWithSettings> latestList = getCurrentList();
            int currentPosition = -1;
            for (int i = 0; i < latestList.size(); i++) {
                if (latestList.get(i).getVehicle() != null &&
                        latestList.get(i).getVehicle().getId().equals(targetVehicleId)) {
                    currentPosition = i;
                    break;
                }
            }
            if (currentPosition != -1) {
                latestList.get(currentPosition).getVehicle().setBusy(false);
                notifyItemChanged(currentPosition);
            }
        }, cooldownMillis);
    }

    public void updateVehicleConnection(String vehicleId, boolean isConnected, String statusText) {
        List<VehicleWithSettings> currentList = getCurrentList();
        for (int i = 0; i < currentList.size(); i++) {
            Vehicle vehicle = currentList.get(i).getVehicle();
            if (vehicle != null && vehicle.getId().equals(vehicleId)) {
                vehicle.setConnected(isConnected);
                vehicle.setStatusText(statusText);
                notifyItemChanged(i);
                break;
            }
        }
    }

    static class VehicleViewHolder extends RecyclerView.ViewHolder {
        private final GlowCardView cardVehicleItem;
        private final TextView txtVehicleName, txtStatus, txtVoltageValue, txtActiveBadge;
        private final View statusIndicator, viewStatusBar;
        private final ViewGroup statusBarParent;
        private final ImageButton btnReconnect, btnCommandLogs;
        private final Button btnStart, btnStop;
        private final View panelVoltage, panelPower;
        public SwitchCompat btnPower;
        private ValueAnimator activeAnimator;
        private final List<Integer> rssiHistory = new ArrayList<>();
        private float currentAnimatedWidth = 0f;

        public VehicleViewHolder(@NonNull View itemView) {
            super(itemView);
            cardVehicleItem = (GlowCardView) itemView;
            txtVehicleName = itemView.findViewById(R.id.txt_vehicle_name);
            statusIndicator = itemView.findViewById(R.id.status_indicator);
            txtStatus = itemView.findViewById(R.id.txt_status);
            btnReconnect = itemView.findViewById(R.id.btn_reconnect);
            btnStart = itemView.findViewById(R.id.btn_start);
            btnStop = itemView.findViewById(R.id.btn_stop);
            btnPower = itemView.findViewById(R.id.btn_power);
            btnCommandLogs = itemView.findViewById(R.id.btn_command_logs);
            panelPower = itemView.findViewById(R.id.panel_power);
            panelVoltage = itemView.findViewById(R.id.panel_voltage);
            txtVoltageValue = itemView.findViewById(R.id.txt_voltage_value);
            txtActiveBadge = itemView.findViewById(R.id.txt_active_badge);
            viewStatusBar = itemView.findViewById(R.id.view_status_bar);
            statusBarParent = (ViewGroup) viewStatusBar.getParent();
        }

        public void bind(Vehicle vehicle, VehicleSettings settings, VehicleActionListener listener, int position,
                         PreferenceManager preferenceManager, VehicleDistanceManager vehicleDistanceManager) {
            txtVehicleName.setText(vehicle.getName() != null ? vehicle.getName() : "Unit #" + vehicle.getId());

            VehicleControlType controlType = VehicleControlType.START_STOP; // default fallback
            if (settings != null && settings.getControlType() != null) {
                try {
                    controlType = VehicleControlType.valueOf(settings.getControlType());
                } catch (IllegalArgumentException e) {
                    // Fallback if an invalid string is found in the database
                }
            }

            // Set button texts dynamically from the enum
            btnStart.setText(controlType.getPrimaryActionText());
            btnStop.setText(controlType.getSecondaryActionText());

            ConnectionStateRepository.DeviceConnectionState connectionState =
                    ConnectionStateRepository.getInstance().getState(vehicle.getMacAddress());
            boolean isConnected = vehicle.isConnected();
            boolean isBusy = vehicle.isBusy();

            long lastSeenTime = preferenceManager.getLastSeenTimestamp(vehicle.getMacAddress());
            txtStatus.setText(getStatusText(vehicle.getStatusText(), connectionState, lastSeenTime));
            statusIndicator.setBackgroundResource(isConnected ? R.drawable.indicator_online : R.drawable.indicator_offline);
            btnReconnect.setVisibility(isConnected ? View.GONE : View.VISIBLE);

            ConnectionState state = (connectionState != null && connectionState.getState() != null)
                    ? connectionState.getState()
                    : ConnectionState.DISCONNECTED;

            int liveRssi = (connectionState != null) ? connectionState.getRssi() : -999;

            if (state == ConnectionState.DISCONNECTED || state == ConnectionState.SCANNING) {
                rssiHistory.clear();
                currentAnimatedWidth = 0f;
            }

            updateConnectionState(vehicle, state, liveRssi, settings, vehicleDistanceManager);

            boolean isActive = vehicle.isDefault();
            txtActiveBadge.setVisibility(isActive ? View.VISIBLE : View.GONE);
            cardVehicleItem.setGlowActive(isActive && isConnected);

            boolean isStartEnabledSetting = settings != null && settings.isStartEngineEnabled();
            boolean isStopEnabledSetting = settings != null && settings.isStopEngineEnabled();
            boolean isPowerEnabledSetting = settings != null && settings.isPowerSwitchEnabled();
            boolean canClick = isConnected && !isBusy;

            // Start Button
            btnStart.setVisibility(isStartEnabledSetting ? View.VISIBLE : View.GONE);
            if (isStartEnabledSetting) {
                UiUtils.setButtonState(btnStart, canClick, canClick ? 1.0f : 0.5f);
            }

            // Stop Button
            btnStop.setVisibility(isStopEnabledSetting ? View.VISIBLE : View.GONE);
            if (isStopEnabledSetting) {
                UiUtils.setButtonState(btnStop, canClick, canClick ? 1.0f : 0.5f);
            }

            // Power Toggle Button Visibility & State
            panelPower.setVisibility(isPowerEnabledSetting ? View.VISIBLE : View.GONE);
            if (isPowerEnabledSetting) {
                // Temporarily remove listener to prevent triggering loops while binding checked state
                btnPower.setOnCheckedChangeListener(null);

                // Set based on vehicle power state (e.g., vehicle.isPoweredOn())
                btnPower.setChecked(vehicle.isPoweredOn());

                btnPower.setEnabled(canClick);
                btnPower.setAlpha(canClick ? 1.0f : 0.5f);

                // Re-attach checked change listener
                btnPower.setOnCheckedChangeListener((buttonView, isChecked) -> {
                    if (listener != null) {
                        listener.onPowerClick(vehicle, isChecked, position);
                    }
                });
            }

            txtVoltageValue.setText(vehicle.getVoltage());

            // Click Listeners
            btnStart.setOnClickListener(v -> { if (listener != null) listener.onStartClick(vehicle, position); });
            btnStop.setOnClickListener(v -> { if (listener != null) listener.onStopClick(vehicle, position); });
            btnReconnect.setOnClickListener(v -> { if (listener != null) listener.onReconnectClick(vehicle, position); });
            panelVoltage.setOnClickListener(v -> { if (listener != null) listener.onVoltageClick(vehicle, position); });
            btnCommandLogs.setOnClickListener(v -> { if (listener != null) listener.onCommandLogsClick(vehicle, position); });
        }

        private CharSequence getStatusText(String statusText, ConnectionStateRepository.DeviceConnectionState state,
                                           long lastSeenTime) {
            if (lastSeenTime > 0 && state != null && lastSeenEligibleStatusList.contains(state.getState())) {
                return statusText + " • last seen " + UiUtils.formatRelativeTime(lastSeenTime);
            }
            return statusText;
        }

        public void updateConnectionState(Vehicle vehicle, ConnectionState state, int rssiValue, VehicleSettings settings, VehicleDistanceManager vehicleDistanceManager) {
            viewStatusBar.animate().cancel();
            if (activeAnimator != null) {
                activeAnimator.cancel();
                activeAnimator = null;
            }

            int parentWidth = statusBarParent.getWidth();
            if (parentWidth == 0) {
                statusBarParent.post(() -> updateConnectionState(vehicle, state, rssiValue, settings, vehicleDistanceManager));
                return;
            }

            if (state != ConnectionState.SCANNING) {
                ViewGroup.MarginLayoutParams marginParams = (ViewGroup.MarginLayoutParams) viewStatusBar.getLayoutParams();
                marginParams.leftMargin = 0;
                viewStatusBar.setLayoutParams(marginParams);
            }

            int startWidth = viewStatusBar.getWidth();
            int colorRes;

            switch (state) {
                case CONNECTED:
                    colorRes = R.color.status_connected;
                    animateBarWidth(startWidth, parentWidth, 300, colorRes);
                    break;

                case DISCONNECTED:
                    colorRes = R.color.status_disconnected;
                    animateBarWidth(startWidth, 0, 800, colorRes);
                    break;

                case NEARBY_FAR_AWAY:
                    colorRes = R.color.status_nearby;
                    viewStatusBar.setBackgroundColor(ContextCompat.getColor(itemView.getContext(), colorRes));

                    int smoothWidth = vehicleDistanceManager
                            .getSmoothedWidth(vehicle.getMacAddress(), rssiValue, parentWidth, settings.getConnectRssiThreshold());

                    if (currentAnimatedWidth == 0f && startWidth > 0) {
                        currentAnimatedWidth = startWidth;
                    }

                    ViewGroup.LayoutParams params = viewStatusBar.getLayoutParams();
                    params.width = smoothWidth;
                    viewStatusBar.setLayoutParams(params);
                    break;

                case SCANNING:
                    colorRes = R.color.status_scanning;
                    viewStatusBar.setBackgroundColor(ContextCompat.getColor(itemView.getContext(), colorRes));
                    startScanningBounceAnimation(parentWidth);
                    break;
            }
        }

        private void animateBarWidth(int startWidth, int endWidth, long duration, int colorRes) {
            viewStatusBar.setBackgroundColor(ContextCompat.getColor(itemView.getContext(), colorRes));

            ValueAnimator anim = ValueAnimator.ofInt(startWidth, endWidth);
            anim.setDuration(duration);
            anim.setInterpolator(new AccelerateDecelerateInterpolator());
            anim.addUpdateListener(animator -> {
                ViewGroup.LayoutParams params = viewStatusBar.getLayoutParams();
                params.width = (int) animator.getAnimatedValue();
                viewStatusBar.setLayoutParams(params);
            });
            anim.start();
            activeAnimator = anim;
        }

        private void startScanningBounceAnimation(int parentWidth) {
            int sweepWidth = (int) (parentWidth * 0.22f);

            ValueAnimator anim = ValueAnimator.ofInt(0, parentWidth - sweepWidth);
            anim.setDuration(1500);
            anim.setRepeatMode(ValueAnimator.REVERSE);
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.setInterpolator(new AccelerateDecelerateInterpolator());

            anim.addUpdateListener(animator -> {
                int leftMargin = (int) animator.getAnimatedValue();
                ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) viewStatusBar.getLayoutParams();
                params.width = sweepWidth;
                params.leftMargin = leftMargin;
                viewStatusBar.setLayoutParams(params);
            });
            anim.start();
            activeAnimator = anim;
        }

        public void updateVoltage(String voltage) {
            txtVoltageValue.setText(voltage);
        }

        public void updateGlowState(boolean isActive, boolean isConnected) {
            txtActiveBadge.setVisibility(isActive ? View.VISIBLE : View.GONE);
            cardVehicleItem.setGlowActive(isActive && isConnected);
        }
    }
}