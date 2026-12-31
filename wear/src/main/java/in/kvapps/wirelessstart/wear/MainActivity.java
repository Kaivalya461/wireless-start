package in.kvapps.wirelessstart.wear;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.annotation.NonNull;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.viewpager2.widget.ViewPager2;

import in.kvapps.wirelessstart.wear.adapter.VehiclesPagerAdapter;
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

        vehiclesAdapter = new VehiclesPagerAdapter(
                this,
                viewModel.getStartCoolingDownKeys(),
                viewModel.getStopCoolingDownKeys(),
                new VehiclesPagerAdapter.Listener() {
                    @Override
                    public void onFlipFlopAction(@NonNull String vehicleMac) {
                        viewModel.handleFlipFlopAction(vehicleMac);
                    }

                    @Override
                    public void onStartAction(@NonNull String vehicleMac) {
                        viewModel.handleStartAction(vehicleMac);
                    }

                    @Override
                    public void onStopAction(@NonNull String vehicleMac) {
                        viewModel.handleStopAction(vehicleMac);
                    }

                    @Override
                    public void onOpenScheduler(@NonNull String vehicleMac) {
                        Intent schedulerIntent = new Intent(MainActivity.this, WearScheduleActivity.class);
                        schedulerIntent.putExtra(PhoneMessageListenerService.EXTRA_VEHICLE_MAC, vehicleMac);
                        startActivity(schedulerIntent);
                    }
                }
        );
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
        if (vehiclesAdapter != null) {
            vehiclesAdapter.notifyDataSetChanged();
        }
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
}