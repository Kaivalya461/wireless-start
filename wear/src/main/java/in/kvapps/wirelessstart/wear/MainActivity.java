package in.kvapps.wirelessstart.wear;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.annotation.NonNull;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import in.kvapps.wirelessstart.wear.viewmodel.MainViewModel;

public class MainActivity extends ComponentActivity {

    private static volatile boolean mainActivityInForeground = false;

    private ViewPager2 vehiclePager;
    private ImageView tvVehicleNavLeft, tvVehicleNavRight;
    private MainViewModel viewModel;
    private VehiclesPagerAdapter vehiclesAdapter;
    private int vehicleCount = 0;
    private static final int NOTIFICATION_PERMISSION_CODE = 101;

    public static boolean isMainActivityInForeground() {
        return mainActivityInForeground;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        viewModel = new ViewModelProvider(this).get(MainViewModel.class);
        vehiclePager = findViewById(R.id.pager_vehicles);
        vehiclePager.setOrientation(ViewPager2.ORIENTATION_HORIZONTAL);
        tvVehicleNavLeft = findViewById(R.id.tv_vehicle_nav_left);
        tvVehicleNavRight = findViewById(R.id.tv_vehicle_nav_right);

        vehiclesAdapter = new VehiclesPagerAdapter();
        vehiclePager.setAdapter(vehiclesAdapter);

        if (tvVehicleNavLeft != null) {
            tvVehicleNavLeft.setOnClickListener(v -> {
                int current = vehiclePager.getCurrentItem();
                if (current > 0) {
                    vehiclePager.setCurrentItem(current - 1, true);
                }
            });
        }

        if (tvVehicleNavRight != null) {
            tvVehicleNavRight.setOnClickListener(v -> {
                int current = vehiclePager.getCurrentItem();
                if (current < vehicleCount - 1) {
                    vehiclePager.setCurrentItem(current + 1, true);
                }
            });
        }

        vehiclePager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                super.onPageSelected(position);
                updateVehicleNavIndicators(position, vehicleCount);
            }
        });

        viewModel.getActiveVehicles().observe(this, vehicles -> {
            if (vehicles != null) {
                vehicleCount = vehicles.size();
                vehiclesAdapter.setVehicles(vehicles);
                int clampedIndex = vehicleCount > 0
                        ? Math.min(vehiclePager.getCurrentItem(), vehicleCount - 1)
                        : 0;
                updateVehicleNavIndicators(clampedIndex, vehicleCount);
            }
        });

        // Check and request notification permission for Android 13+
        checkNotificationPermission();
    }

    private void updateVehicleNavIndicators(int currentPosition, int totalCount) {
        if (tvVehicleNavLeft == null || tvVehicleNavRight == null) {
            return;
        }
        if (totalCount <= 1) {
            tvVehicleNavLeft.setVisibility(View.GONE);
            tvVehicleNavRight.setVisibility(View.GONE);
            return;
        }
        tvVehicleNavLeft.setVisibility(currentPosition > 0 ? View.VISIBLE : View.GONE);
        tvVehicleNavRight.setVisibility(currentPosition < totalCount - 1 ? View.VISIBLE : View.GONE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        mainActivityInForeground = true;
    }

    @Override
    protected void onPause() {
        super.onPause();
        mainActivityInForeground = false;
    }

    private void checkNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {

                // Request the permission
                ActivityCompat.requestPermissions(
                        this,
                        new String[]{android.Manifest.permission.POST_NOTIFICATIONS},
                        NOTIFICATION_PERMISSION_CODE
                );
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == NOTIFICATION_PERMISSION_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Notification permission granted", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Notifications are disabled. You won't see status updates.", Toast.LENGTH_LONG).show();
            }
        }
    }

    private class VehiclesPagerAdapter extends RecyclerView.Adapter<VehiclesPagerAdapter.VehiclePageHolder> {
        private final List<WearVehicleConnectionManager.WearVehicleItem> vehicles = new ArrayList<>();

        void setVehicles(@NonNull List<WearVehicleConnectionManager.WearVehicleItem> updated) {
            vehicles.clear();
            vehicles.addAll(updated);
            notifyDataSetChanged();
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
            String resolvedKey = !item.vehicleMac.trim().isEmpty()
                    ? item.vehicleMac.trim()
                    : "default";

            holder.verticalPager.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                private static final int PANE_VEHICLE = 0;
                private static final int PANE_CONTROLS = 1;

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
                        return new RecyclerView.ViewHolder(view) {};
                    } else {
                        View view = inflater.inflate(R.layout.pane_engine_controls, parent, false);
                        return new RecyclerView.ViewHolder(view) {};
                    }
                }

                @Override
                public void onBindViewHolder(@NonNull RecyclerView.ViewHolder paneHolder, int panePosition) {
                    if (panePosition == PANE_VEHICLE) {
                        TextView tvVehicleName = paneHolder.itemView.findViewById(R.id.tv_vehicle_name);
                        ImageView ivVehicleSilhouette = paneHolder.itemView.findViewById(R.id.iv_vehicle_silhouette);
                        View statusIndicator = paneHolder.itemView.findViewById(R.id.status_indicator);
                        TextView txtStatus = paneHolder.itemView.findViewById(R.id.txt_status);

                        tvVehicleName.setText(item.vehicleName);
                        txtStatus.setText(item.statusText);
                        txtStatus.setTextColor(item.isConnected ? Color.parseColor("#4CAF50") : Color.parseColor("#AAAAAA"));
                        // Replace R.drawable.indicator_offline with your connected indicator drawable when true
                        statusIndicator.setBackgroundResource(
                                item.isConnected ? R.drawable.indicator_online : R.drawable.indicator_offline
                        );

                        if (ivVehicleSilhouette != null) {
                            ivVehicleSilhouette.setOnClickListener(v -> viewModel.handleFlipFlopAction(item.vehicleMac));
                        }
                    } else {
                        Button btnStart = paneHolder.itemView.findViewById(R.id.btn_wear_start);
                        Button btnStop = paneHolder.itemView.findViewById(R.id.btn_wear_stop);
                        Button btnOpenScheduler = paneHolder.itemView.findViewById(R.id.btn_open_scheduler);

                        btnStart.setOnClickListener(v -> viewModel.handleStartAction(item.vehicleMac));
                        btnStop.setOnClickListener(v -> viewModel.handleStopAction(item.vehicleMac));
                        btnOpenScheduler.setOnClickListener(v -> {
                            Intent schedulerIntent = new Intent(MainActivity.this, WearScheduleActivity.class);
                            schedulerIntent.putExtra(PhoneMessageListenerService.EXTRA_VEHICLE_MAC, item.vehicleMac);
                            startActivity(schedulerIntent);
                        });

                        viewModel.getStartCoolingDownKeys().observe(MainActivity.this, coolingKeys -> {
                            Set<String> keys = coolingKeys;
                            boolean isEnabled = keys == null || !keys.contains(resolvedKey);
                            btnStart.setEnabled(isEnabled);
                            btnStart.setAlpha(isEnabled ? 1.0f : 0.5f);
                        });

                        viewModel.getStopCoolingDownKeys().observe(MainActivity.this, coolingKeys -> {
                            Set<String> keys = coolingKeys;
                            boolean isEnabled = keys == null || !keys.contains(resolvedKey);
                            btnStop.setEnabled(isEnabled);
                            btnStop.setAlpha(isEnabled ? 1.0f : 0.5f);
                        });
                    }
                }

                @Override
                public int getItemCount() {
                    return 2;
                }
            });
        }

        @Override
        public int getItemCount() {
            return vehicles.size();
        }

        static class VehiclePageHolder extends RecyclerView.ViewHolder {
            final ViewPager2 verticalPager;

            VehiclePageHolder(@NonNull ViewPager2 itemView) {
                super(itemView);
                this.verticalPager = itemView;
            }
        }
    }
}