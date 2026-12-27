package in.kvapps.wirelessstart.wear.adapter;

import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

import in.kvapps.wirelessstart.shared.enums.CommandActionType;
import in.kvapps.wirelessstart.shared.enums.VehicleControlType;
import in.kvapps.wirelessstart.wear.R;
import in.kvapps.wirelessstart.wear.VehicleActionHistoryTracker;
import in.kvapps.wirelessstart.wear.WearVehicleConnectionManager;

public class VehiclesPagerAdapter extends RecyclerView.Adapter<VehiclesPagerAdapter.VehiclePageHolder> {

    public interface Listener {
        void onFlipFlopAction(@NonNull String vehicleMac);
        void onStartAction(@NonNull String vehicleMac);
        void onStopAction(@NonNull String vehicleMac);
        void onOpenScheduler(@NonNull String vehicleMac);
    }

    private final List<WearVehicleConnectionManager.WearVehicleItem> vehicles = new ArrayList<>();
    private final LifecycleOwner lifecycleOwner;
    private final LiveData<Set<String>> startCoolingDownKeys;
    private final LiveData<Set<String>> stopCoolingDownKeys;
    private final Listener listener;

    public VehiclesPagerAdapter(@NonNull LifecycleOwner lifecycleOwner,
                                @NonNull LiveData<Set<String>> startCoolingDownKeys,
                                @NonNull LiveData<Set<String>> stopCoolingDownKeys,
                                @NonNull Listener listener) {
        this.lifecycleOwner = lifecycleOwner;
        this.startCoolingDownKeys = startCoolingDownKeys;
        this.stopCoolingDownKeys = stopCoolingDownKeys;
        this.listener = listener;
    }

    public void setVehicles(@NonNull List<WearVehicleConnectionManager.WearVehicleItem> updated) {
        List<WearVehicleConnectionManager.WearVehicleItem> oldList = new ArrayList<>(this.vehicles);
        List<WearVehicleConnectionManager.WearVehicleItem> newList = new ArrayList<>(updated);

        DiffUtil.DiffResult diffResult = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override
            public int getOldListSize() {
                return oldList.size();
            }

            @Override
            public int getNewListSize() {
                return newList.size();
            }

            @Override
            public boolean areItemsTheSame(int oldItemPosition, int newItemPosition) {
                WearVehicleConnectionManager.WearVehicleItem oldItem = oldList.get(oldItemPosition);
                WearVehicleConnectionManager.WearVehicleItem newItem = newList.get(newItemPosition);
                return Objects.equals(resolveKey(oldItem), resolveKey(newItem));
            }

            @Override
            public boolean areContentsTheSame(int oldItemPosition, int newItemPosition) {
                WearVehicleConnectionManager.WearVehicleItem oldItem = oldList.get(oldItemPosition);
                WearVehicleConnectionManager.WearVehicleItem newItem = newList.get(newItemPosition);
                return Objects.equals(oldItem, newItem);
            }
        });

        this.vehicles.clear();
        this.vehicles.addAll(newList);
        diffResult.dispatchUpdatesTo(this);
    }

    @NonNull
    @Override
    public VehiclePageHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ViewPager2 verticalPager = (ViewPager2) LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_vehicle_vertical_panes, parent, false);
        verticalPager.setOrientation(ViewPager2.ORIENTATION_VERTICAL);
        return new VehiclePageHolder(verticalPager);
    }

    @Override
    public void onBindViewHolder(@NonNull VehiclePageHolder holder, int position) {
        WearVehicleConnectionManager.WearVehicleItem item = vehicles.get(position);
        holder.bindVehicle(item, resolveKey(item));
    }

    @Override
    public int getItemCount() {
        return vehicles.size();
    }

    @NonNull
    private static String resolveKey(@NonNull WearVehicleConnectionManager.WearVehicleItem item) {
        String mac = item.vehicleMac();
        return (mac != null && !mac.trim().isEmpty()) ? mac.trim() : "default";
    }

    @NonNull
    private static VehicleControlType parseControlType(@Nullable String rawControlType) {
        if (rawControlType == null || rawControlType.trim().isEmpty()) {
            return VehicleControlType.UNKNOWN;
        }
        try {
            return VehicleControlType.valueOf(rawControlType.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return VehicleControlType.UNKNOWN;
        }
    }

    final class VehiclePageHolder extends RecyclerView.ViewHolder {
        final ViewPager2 verticalPager;
        private final VerticalPanesAdapter panesAdapter;

        VehiclePageHolder(@NonNull ViewPager2 itemView) {
            super(itemView);
            this.verticalPager = itemView;
            this.panesAdapter = new VerticalPanesAdapter();
            this.verticalPager.setAdapter(this.panesAdapter);
        }

        void bindVehicle(@NonNull WearVehicleConnectionManager.WearVehicleItem item,
                         @NonNull String resolvedKey) {
            panesAdapter.setVehicle(item, resolvedKey);
        }
    }

    private final class VerticalPanesAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private static final int PANE_VEHICLE = 0;
        private static final int PANE_CONTROLS = 1;

        @Nullable
        private WearVehicleConnectionManager.WearVehicleItem currentItem;
        @NonNull
        private String currentResolvedKey = "default";
        @Nullable
        private ControlsPaneHolder controlsHolder;

        void setVehicle(@NonNull WearVehicleConnectionManager.WearVehicleItem item,
                        @NonNull String resolvedKey) {
            this.currentItem = item;
            this.currentResolvedKey = resolvedKey;

            notifyItemChanged(PANE_VEHICLE);

            if (controlsHolder != null) {
                controlsHolder.applyCooldownState(
                        startCoolingDownKeys.getValue(),
                        stopCoolingDownKeys.getValue(),
                        currentResolvedKey
                );
            }
        }

        @Override
        public int getItemViewType(int panePosition) {
            return panePosition == 0 ? PANE_VEHICLE : PANE_CONTROLS;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            if (viewType == PANE_VEHICLE) {
                View view = inflater.inflate(R.layout.pane_vehicle_dashboard, parent, false);
                return new VehiclePaneHolder(view);
            } else {
                View view = inflater.inflate(R.layout.pane_engine_controls, parent, false);
                ControlsPaneHolder holder = new ControlsPaneHolder(view);
                this.controlsHolder = holder;
                return holder;
            }
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder paneHolder, int panePosition) {
            if (currentItem == null) {
                return;
            }
            if (paneHolder instanceof VehiclePaneHolder) {
                ((VehiclePaneHolder) paneHolder).bind(currentItem);
            } else if (paneHolder instanceof ControlsPaneHolder) {
                ControlsPaneHolder holder = (ControlsPaneHolder) paneHolder;
                this.controlsHolder = holder;
                holder.bind(currentItem, currentResolvedKey);
            }
        }

        @Override
        public int getItemCount() {
            return 2;
        }
    }

    private final class VehiclePaneHolder extends RecyclerView.ViewHolder {
        private static final long SILHOUETTE_FADE_MS = 220L;

        private final TextView tvVehicleName;
        private final ImageView ivVehicleSilhouette;
        private final View statusIndicator;
        private final TextView txtStatus;
        private final TextView tvVehicleState;
        private final Observer<CommandActionType> actionObserver;

        @Nullable
        private WearVehicleConnectionManager.WearVehicleItem boundItem;
        @Nullable
        private LiveData<CommandActionType> observedActionLiveData;
        @Nullable
        private Integer lastRenderedDrawableRes;

        VehiclePaneHolder(@NonNull View itemView) {
            super(itemView);
            tvVehicleName = itemView.findViewById(R.id.tv_vehicle_name);
            ivVehicleSilhouette = itemView.findViewById(R.id.iv_vehicle_silhouette);
            statusIndicator = itemView.findViewById(R.id.status_indicator);
            txtStatus = itemView.findViewById(R.id.txt_status);
            tvVehicleState = itemView.findViewById(R.id.tv_vehicle_state);

            actionObserver = action -> {
                if (boundItem != null) {
                    VehicleControlType controlType = parseControlType(boundItem.controlType());
                    String vehicleStateText = VehicleActionHistoryTracker.resolveVehicleStateText(
                            controlType,
                            action
                    );
                    if (tvVehicleState != null) {
                        tvVehicleState.setText(vehicleStateText);
                    }
                    updateSilhouetteDrawable(controlType, vehicleStateText, true);
                }
            };

            if (ivVehicleSilhouette != null) {
                ivVehicleSilhouette.setOnClickListener(v -> {
                    if (boundItem != null) {
                        listener.onFlipFlopAction(boundItem.vehicleMac());
                    }
                });
            }
        }

        void bind(@NonNull WearVehicleConnectionManager.WearVehicleItem item) {
            this.boundItem = item;
            tvVehicleName.setText(item.vehicleName());
            txtStatus.setText(item.statusText());
            txtStatus.setTextColor(item.isConnected() ? Color.parseColor("#4CAF50") : Color.parseColor("#AAAAAA"));
            statusIndicator.setBackgroundResource(
                    item.isConnected() ? R.drawable.indicator_online : R.drawable.indicator_offline
            );

            VehicleControlType controlType = parseControlType(item.controlType());
            CommandActionType currentAction = VehicleActionHistoryTracker.getInstance()
                    .getEligibleLastActionLiveData(item.vehicleMac()).getValue();
            String initialStateText = VehicleActionHistoryTracker.resolveVehicleStateText(
                    controlType,
                    currentAction
            );
            if (tvVehicleState != null) {
                tvVehicleState.setText(initialStateText);
            }
            // Set immediately without animation when binding/recycling a page
            updateSilhouetteDrawable(controlType, initialStateText, false);

            LiveData<CommandActionType> nextLiveData = VehicleActionHistoryTracker.getInstance()
                    .getEligibleLastActionLiveData(item.vehicleMac());
            if (observedActionLiveData != nextLiveData) {
                if (observedActionLiveData != null) {
                    observedActionLiveData.removeObserver(actionObserver);
                }
                observedActionLiveData = nextLiveData;
                observedActionLiveData.observe(lifecycleOwner, actionObserver);
            }
        }

        private void updateSilhouetteDrawable(@NonNull VehicleControlType controlType,
                                              @Nullable String vehicleStateText,
                                              boolean animate) {
            if (ivVehicleSilhouette == null) {
                return;
            }

            int targetRes;
            if (VehicleControlType.LOCK_UNLOCK.equals(controlType)) {
                boolean isUnlocked = vehicleStateText != null
                        && "UNLOCKED".equalsIgnoreCase(vehicleStateText.trim());
                targetRes = isUnlocked ? R.drawable.i20_unlocked : R.drawable.i20_locked;
            } else {
                targetRes = R.drawable.ic_vehicle_generic;
            }

            if (lastRenderedDrawableRes != null && lastRenderedDrawableRes == targetRes) {
                return;
            }
            lastRenderedDrawableRes = targetRes;

            ivVehicleSilhouette.animate().cancel();
            if (!animate) {
                ivVehicleSilhouette.setAlpha(1f);
                ivVehicleSilhouette.setImageResource(targetRes);
                return;
            }

            long halfDuration = SILHOUETTE_FADE_MS / 2;
            ivVehicleSilhouette.animate()
                    .alpha(0.15f)
                    .setDuration(halfDuration)
                    .withEndAction(() -> {
                        ivVehicleSilhouette.setImageResource(targetRes);
                        ivVehicleSilhouette.animate()
                                .alpha(1f)
                                .setDuration(halfDuration)
                                .start();
                    })
                    .start();
        }
    }

    private final class ControlsPaneHolder extends RecyclerView.ViewHolder {
        private final Button btnStart;
        private final Button btnStop;
        private final Button btnOpenScheduler;
        @Nullable
        private WearVehicleConnectionManager.WearVehicleItem boundItem;
        @NonNull
        private String boundResolvedKey = "default";

        ControlsPaneHolder(@NonNull View itemView) {
            super(itemView);
            btnStart = itemView.findViewById(R.id.btn_wear_start);
            btnStop = itemView.findViewById(R.id.btn_wear_stop);
            btnOpenScheduler = itemView.findViewById(R.id.btn_open_scheduler);

            btnStart.setOnClickListener(v -> {
                if (boundItem != null) {
                    listener.onStartAction(boundItem.vehicleMac());
                }
            });

            btnStop.setOnClickListener(v -> {
                if (boundItem != null) {
                    listener.onStopAction(boundItem.vehicleMac());
                }
            });

            btnOpenScheduler.setOnClickListener(v -> {
                if (boundItem != null) {
                    listener.onOpenScheduler(boundItem.vehicleMac());
                }
            });

            startCoolingDownKeys.observe(lifecycleOwner, coolingKeys ->
                    setButtonEnabled(btnStart, coolingKeys, boundResolvedKey)
            );

            stopCoolingDownKeys.observe(lifecycleOwner, coolingKeys ->
                    setButtonEnabled(btnStop, coolingKeys, boundResolvedKey)
            );
        }

        void bind(@NonNull WearVehicleConnectionManager.WearVehicleItem item,
                  @NonNull String resolvedKey) {
            this.boundItem = item;
            this.boundResolvedKey = resolvedKey;
            applyCooldownState(
                    startCoolingDownKeys.getValue(),
                    stopCoolingDownKeys.getValue(),
                    resolvedKey
            );
        }

        void applyCooldownState(@Nullable Set<String> startKeys,
                                @Nullable Set<String> stopKeys,
                                @NonNull String resolvedKey) {
            setButtonEnabled(btnStart, startKeys, resolvedKey);
            setButtonEnabled(btnStop, stopKeys, resolvedKey);
        }

        private void setButtonEnabled(@NonNull Button button,
                                      @Nullable Set<String> coolingKeys,
                                      @NonNull String resolvedKey) {
            boolean isEnabled = coolingKeys == null || !coolingKeys.contains(resolvedKey);
            button.setEnabled(isEnabled);
            button.setAlpha(isEnabled ? 1.0f : 0.5f);
        }
    }
}