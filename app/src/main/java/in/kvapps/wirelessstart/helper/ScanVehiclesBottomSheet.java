package in.kvapps.wirelessstart.helper;

import android.animation.ArgbEvaluator;
import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.SimpleItemAnimator;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.Locale;

import in.kvapps.wirelessstart.R;
import in.kvapps.wirelessstart.adapter.ScannedDeviceAdapter;
import in.kvapps.wirelessstart.model.BleDeviceItem;
import in.kvapps.wirelessstart.ui.ScanVehiclesUiState;
import in.kvapps.wirelessstart.viewmodel.ScanVehiclesViewModel;

public class ScanVehiclesBottomSheet extends BottomSheetDialogFragment {

    public static final String TAG = "ScanVehiclesBottomSheet";

    private static final long WARN_THRESHOLD_MS = 5_000L;
    private static final long URGENT_THRESHOLD_MS = 2_000L;

    public interface Listener {
        void onRequestScan(@NonNull ScanVehiclesBottomSheet sheet);
        void onConnectDevice(@NonNull BleDeviceItem device, @NonNull ScanVehiclesBottomSheet sheet);
        void onConfirmClaim(@NonNull BleDeviceItem item, @NonNull ScanVehiclesBottomSheet sheet);
    }

    private Listener listener;
    private ScanVehiclesViewModel viewModel;
    private ScannedDeviceAdapter adapter;

    private LinearProgressIndicator progressScanning;
    private TextView txtEmptyScan;
    private TextView txtConnectStatus;
    private RecyclerView recyclerScannedDevices;
    private MaterialButton btnConnectSelected;
    private MaterialButton btnRescan;
    private MaterialButton btnConfirmClaim;
    private View layoutClaimCountdown;
    private CircularProgressIndicator progressClaimTimer;
    private TextView txtClaimVehicleName;
    private TextView txtClaimCountdownSecs;
    private View layoutClaimResult;
    private ImageView imgClaimResult;
    private TextView txtClaimResult;

    private int colorTimerNormal;
    private int colorTimerWarn;
    private int colorTimerUrgent;
    private int colorStatusInfo;
    private int colorStatusError;
    private int colorSelectedStroke;
    private int colorUnselectedStroke;

    private final ArgbEvaluator colorEvaluator = new ArgbEvaluator();
    private boolean initialScanDispatched = false;

    public static ScanVehiclesBottomSheet show(@NonNull FragmentManager fm, @NonNull Listener listener) {
        ScanVehiclesBottomSheet sheet = new ScanVehiclesBottomSheet();
        sheet.listener = listener;
        sheet.show(fm, TAG);
        return sheet;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.bottom_sheet_scan_vehicles, container, false);
    }

    @Override
    public void onStart() {
        super.onStart();
        View dialogView = getDialog() != null
                ? getDialog().findViewById(com.google.android.material.R.id.design_bottom_sheet)
                : null;
        if (dialogView != null) {
            BottomSheetBehavior.from(dialogView).setState(BottomSheetBehavior.STATE_EXPANDED);
        }
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        bindColors(requireContext());
        bindViews(view);
        setupRecyclerView();
        bindListeners();

        viewModel = new ViewModelProvider(this).get(ScanVehiclesViewModel.class);
        viewModel.getUiState().observe(getViewLifecycleOwner(), this::renderState);

        if (!initialScanDispatched) {
            initialScanDispatched = true;
            viewModel.startFreshScan();
            if (listener != null) {
                listener.onRequestScan(this);
            }
        }
    }

    private void bindColors(@NonNull Context context) {
        colorTimerNormal = ContextCompat.getColor(context, R.color.accent_blue);
        colorTimerWarn = ContextCompat.getColor(context, R.color.soft_gold);
        colorTimerUrgent = ContextCompat.getColor(context, R.color.soft_red);
        colorStatusInfo = ContextCompat.getColor(context, R.color.text_secondary);
        colorStatusError = ContextCompat.getColor(context, R.color.soft_red);
        colorSelectedStroke = ContextCompat.getColor(context, R.color.accent_blue);
        colorUnselectedStroke = ContextCompat.getColor(context, R.color.dark_stroke);
    }

    private void bindViews(@NonNull View view) {
        progressScanning = view.findViewById(R.id.progress_scanning);
        txtEmptyScan = view.findViewById(R.id.txt_empty_scan);
        recyclerScannedDevices = view.findViewById(R.id.recycler_scanned_devices);
        btnConnectSelected = view.findViewById(R.id.btn_connect_selected);
        btnRescan = view.findViewById(R.id.btn_rescan);
        btnConfirmClaim = view.findViewById(R.id.btn_confirm_claim);
        txtConnectStatus = view.findViewById(R.id.txt_connect_status);
        layoutClaimCountdown = view.findViewById(R.id.layout_claim_countdown);
        progressClaimTimer = view.findViewById(R.id.progress_claim_timer);
        txtClaimVehicleName = view.findViewById(R.id.txt_claim_vehicle_name);
        txtClaimCountdownSecs = view.findViewById(R.id.txt_claim_countdown_secs);
        layoutClaimResult = view.findViewById(R.id.layout_claim_result);
        imgClaimResult = view.findViewById(R.id.img_claim_result);
        txtClaimResult = view.findViewById(R.id.txt_claim_result);

        if (progressClaimTimer != null) {
            progressClaimTimer.setMax(ScanVehiclesViewModel.TIMER_PROGRESS_MAX);
        }
    }

    private void setupRecyclerView() {
        adapter = new ScannedDeviceAdapter(
                device -> viewModel.selectDevice(device),
                colorSelectedStroke,
                colorUnselectedStroke
        );
        recyclerScannedDevices.setLayoutManager(new LinearLayoutManager(requireContext()));
        recyclerScannedDevices.setAdapter(adapter);

        RecyclerView.ItemAnimator animator = recyclerScannedDevices.getItemAnimator();
        if (animator instanceof SimpleItemAnimator) {
            ((SimpleItemAnimator) animator).setSupportsChangeAnimations(false);
        }
    }

    private void bindListeners() {
        btnRescan.setOnClickListener(v -> {
            ScanVehiclesUiState current = viewModel.getUiState().getValue();
            if (current == null || isTerminal(current.getMode())) return;
            viewModel.startFreshScan();
            if (listener != null) {
                listener.onRequestScan(this);
            }
        });

        btnConnectSelected.setOnClickListener(v -> {
            ScanVehiclesUiState current = viewModel.getUiState().getValue();
            if (current == null || current.getMode() != ScanVehiclesUiState.Mode.SCAN_LIST) return;
            BleDeviceItem chosen = viewModel.getSelectedDevice();
            if (chosen != null && listener != null) {
                viewModel.markConnecting();
                listener.onConnectDevice(chosen, this);
            }
        });

        btnConfirmClaim.setOnClickListener(v -> {
            ScanVehiclesUiState current = viewModel.getUiState().getValue();
            if (current == null || current.getMode() != ScanVehiclesUiState.Mode.CONFIRMING_CLAIM) return;
            BleDeviceItem chosen = viewModel.getDeviceForConfirmClaim();
            if (chosen != null && listener != null) {
                viewModel.markConfirmingClaim();
                listener.onConfirmClaim(chosen, this);
            }
        });
    }

    private void renderState(@NonNull ScanVehiclesUiState state) {
        if (!isAdded()) return;

        ScanVehiclesUiState.Mode mode = state.getMode();
        boolean terminal = isTerminal(mode);
        boolean confirming = mode == ScanVehiclesUiState.Mode.CONFIRMING_CLAIM;
        boolean scanListMode = mode == ScanVehiclesUiState.Mode.SCAN_LIST;

        progressScanning.setVisibility((state.isScanning() && !terminal && !confirming)
                ? View.VISIBLE
                : View.GONE);

        renderStatus(state);

        if (terminal) {
            renderTerminalMode(state, mode);
            return;
        }

        layoutClaimResult.setVisibility(View.GONE);

        if (confirming) {
            renderConfirmClaimMode(state);
            return;
        }

        renderScanListMode(state, scanListMode);
    }

    private void renderScanListMode(@NonNull ScanVehiclesUiState state, boolean scanListMode) {
        layoutClaimCountdown.setVisibility(View.GONE);
        btnConfirmClaim.setVisibility(View.GONE);
        btnConnectSelected.setVisibility(View.VISIBLE);
        btnRescan.setVisibility(View.VISIBLE);

        boolean hasDevices = !state.getDevices().isEmpty();
        recyclerScannedDevices.setVisibility(hasDevices ? View.VISIBLE : View.GONE);

        adapter.setSelectionEnabled(scanListMode && !state.isConnecting());
        adapter.setSelectedMac(state.getSelectedMac());
        adapter.setClaimedMacs(state.getClaimedMacs());
        adapter.submitList(state.getDevices());

        if (!hasDevices) {
            txtEmptyScan.setVisibility(View.VISIBLE);
            if (state.isScanning()) {
                txtEmptyScan.setText("Scanning for nearby WirelessStart modules...");
            } else {
                txtEmptyScan.setText("No nearby devices found. Tap Rescan to try again.");
            }
        } else {
            txtEmptyScan.setVisibility(View.GONE);
        }

        BleDeviceItem selectedDevice = findSelectedDevice(state);
        if (state.isConnecting()) {
            btnConnectSelected.setEnabled(false);
            btnConnectSelected.setText("Connecting...");
        } else if (selectedDevice != null) {
            String label = (selectedDevice.getName() != null && !selectedDevice.getName().isEmpty())
                    ? selectedDevice.getName()
                    : selectedDevice.getMacAddress();
            btnConnectSelected.setEnabled(true);
            btnConnectSelected.setText("Connect to " + label);
        } else {
            btnConnectSelected.setEnabled(false);
            btnConnectSelected.setText("Connect");
        }
    }

    private void renderConfirmClaimMode(@NonNull ScanVehiclesUiState state) {
        adapter.setSelectionEnabled(false);
        recyclerScannedDevices.setVisibility(View.GONE);
        txtEmptyScan.setVisibility(View.GONE);
        btnConnectSelected.setVisibility(View.GONE);
        btnRescan.setVisibility(View.GONE);

        layoutClaimCountdown.setVisibility(View.VISIBLE);
        BleDeviceItem device = state.getPendingClaimDevice();
        String label = (device != null && device.getName() != null && !device.getName().isEmpty())
                ? device.getName()
                : (device != null ? device.getMacAddress() : "");
        txtClaimVehicleName.setText(label);

        int secs = Math.max(0, state.getCountdownSeconds());
        txtClaimCountdownSecs.setText(String.format(Locale.ROOT, "%ds", secs));
        progressClaimTimer.setProgressCompat(state.getTimerProgress(), false);

        long remainingMs = secs * 1000L;
        int color = computeTimerColor(remainingMs);
        progressClaimTimer.setIndicatorColor(color);
        txtClaimCountdownSecs.setTextColor(color);

        btnConfirmClaim.setVisibility(View.VISIBLE);
        if (state.isConfirmingClaimRequest()) {
            btnConfirmClaim.setEnabled(false);
            btnConfirmClaim.setText("Confirming...");
        } else {
            btnConfirmClaim.setEnabled(secs > 0);
            btnConfirmClaim.setText("Confirm Claim");
        }
    }

    private void renderTerminalMode(@NonNull ScanVehiclesUiState state,
                                    @NonNull ScanVehiclesUiState.Mode mode) {
        adapter.setSelectionEnabled(false);
        recyclerScannedDevices.setVisibility(View.GONE);
        txtEmptyScan.setVisibility(View.GONE);
        layoutClaimCountdown.setVisibility(View.GONE);
        btnConnectSelected.setVisibility(View.GONE);
        btnRescan.setVisibility(View.GONE);
        btnConfirmClaim.setVisibility(View.GONE);

        layoutClaimResult.setVisibility(View.VISIBLE);
        boolean success = mode == ScanVehiclesUiState.Mode.TERMINAL_SUCCESS;
        int iconRes = success ? R.drawable.ic_success_circle : R.drawable.ic_failure_circle;

        imgClaimResult.setImageResource(iconRes);
        txtClaimResult.setText(state.getTerminalMessage() != null ? state.getTerminalMessage() : "");
    }

    private void renderStatus(@NonNull ScanVehiclesUiState state) {
        String msg = state.getStatusMessage();
        if (msg == null || msg.isEmpty() || state.getStatusTone() == ScanVehiclesUiState.StatusTone.NONE) {
            txtConnectStatus.setText("");
            txtConnectStatus.setVisibility(View.GONE);
            return;
        }
        int color = state.getStatusTone() == ScanVehiclesUiState.StatusTone.ERROR
                ? colorStatusError
                : colorStatusInfo;
        txtConnectStatus.setTextColor(color);
        txtConnectStatus.setText(msg);
        txtConnectStatus.setVisibility(View.VISIBLE);
    }

    @Nullable
    private static BleDeviceItem findSelectedDevice(@NonNull ScanVehiclesUiState state) {
        String selectedMac = state.getSelectedMac();
        if (selectedMac == null || selectedMac.isEmpty()) return null;
        String target = selectedMac.trim().toUpperCase(Locale.ROOT);
        for (BleDeviceItem item : state.getDevices()) {
            if (item.getMacAddress() != null
                    && item.getMacAddress().trim().toUpperCase(Locale.ROOT).equals(target)) {
                return item;
            }
        }
        return null;
    }

    private int computeTimerColor(long millisUntilFinished) {
        if (millisUntilFinished > WARN_THRESHOLD_MS) {
            return colorTimerNormal;
        } else if (millisUntilFinished > URGENT_THRESHOLD_MS) {
            float fraction = 1f - ((float) (millisUntilFinished - URGENT_THRESHOLD_MS)
                    / (float) (WARN_THRESHOLD_MS - URGENT_THRESHOLD_MS));
            fraction = Math.max(0f, Math.min(1f, fraction));
            return (Integer) colorEvaluator.evaluate(fraction, colorTimerNormal, colorTimerWarn);
        } else {
            float fraction = 1f - ((float) Math.max(0L, millisUntilFinished)
                    / (float) URGENT_THRESHOLD_MS);
            fraction = Math.max(0f, Math.min(1f, fraction));
            return (Integer) colorEvaluator.evaluate(fraction, colorTimerWarn, colorTimerUrgent);
        }
    }

    private static boolean isTerminal(@NonNull ScanVehiclesUiState.Mode mode) {
        return mode == ScanVehiclesUiState.Mode.TERMINAL_SUCCESS
                || mode == ScanVehiclesUiState.Mode.TERMINAL_TIMEOUT;
    }

    // --- Public API preserved for callers ---

    public void addOrUpdateDevice(@NonNull BleDeviceItem item) {
        if (viewModel != null) {
            viewModel.addOrUpdateDevice(item);
        }
    }

    public void markDeviceClaimed(@NonNull String macAddress) {
        if (viewModel != null) {
            viewModel.markDeviceClaimed(macAddress);
        }
    }

    public boolean isDeviceClaimed(@Nullable String macAddress) {
        return viewModel != null && viewModel.isDeviceClaimed(macAddress);
    }

    public void showConfirmClaim(@NonNull String vehicleName, @NonNull String vehicleMac) {
        enterIntermediateState(new BleDeviceItem(vehicleName, vehicleMac, 0));
    }

    public void enterIntermediateState(@NonNull BleDeviceItem device) {
        if (viewModel != null) {
            viewModel.enterClaimCountdown(device);
        }
    }

    public void showClaimSuccessState(@NonNull String vehicleName) {
        if (viewModel != null) {
            viewModel.showClaimSuccess(vehicleName);
        }
    }

    public void clearDevices() {
        if (viewModel != null) {
            viewModel.startFreshScan();
        }
    }

    public void setScanning(boolean scanning) {
        if (viewModel != null) {
            viewModel.setScanning(scanning);
        }
    }

    public void resetConnectButton() {
        if (viewModel != null) {
            viewModel.resetConnecting();
        }
    }

    public void showConnectError(@NonNull String message, boolean clearSelection) {
        if (viewModel != null) {
            viewModel.showConnectError(message, clearSelection);
        }
    }

    public void clearConnectError() {
        if (viewModel != null) {
            viewModel.clearStatus();
        }
    }
}