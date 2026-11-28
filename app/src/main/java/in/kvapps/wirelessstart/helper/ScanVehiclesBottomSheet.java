package in.kvapps.wirelessstart.helper;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RadioButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentManager;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.SimpleItemAnimator;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import in.kvapps.wirelessstart.R;
import in.kvapps.wirelessstart.model.BleDeviceItem;

public class ScanVehiclesBottomSheet extends BottomSheetDialogFragment {

    public static final String TAG = "ScanVehiclesBottomSheet";
    private static final long UPDATE_DEBOUNCE_MS = 180L;

    public interface Listener {
        void onRequestScan(@NonNull ScanVehiclesBottomSheet sheet);
        void onConnectDevice(@NonNull BleDeviceItem device, @NonNull ScanVehiclesBottomSheet sheet);
        void onEnterManually(@NonNull ScanVehiclesBottomSheet sheet);
    }

    private Listener listener;
    private LinearProgressIndicator progressScanning;
    private TextView txtEmptyScan, txtConnectStatus;
    private RecyclerView recyclerScannedDevices;
    private MaterialButton btnConnectSelected;
    private MaterialButton btnRescan, btnEnterManually;
    private boolean isScanning = false;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private boolean updateScheduled = false;
    private final Runnable flushListRunnable = () -> {
        updateScheduled = false;
        if (!isAdded() || recyclerScannedDevices == null) return;
        applyDiffList();
    };

    private final Map<String, BleDeviceItem> devicesByMac = new LinkedHashMap<>();
    private final List<BleDeviceItem> displayList = new ArrayList<>();
    private final Set<String> alreadyClaimedMacs = new HashSet<>();
    private ScannedDeviceAdapter adapter;
    @Nullable
    private String selectedMac;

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

        progressScanning = view.findViewById(R.id.progress_scanning);
        txtEmptyScan = view.findViewById(R.id.txt_empty_scan);
        recyclerScannedDevices = view.findViewById(R.id.recycler_scanned_devices);
        btnConnectSelected = view.findViewById(R.id.btn_connect_selected);
        btnRescan = view.findViewById(R.id.btn_rescan);
        btnEnterManually = view.findViewById(R.id.btn_enter_manually);
        txtConnectStatus = view.findViewById(R.id.txt_connect_status);

        adapter = new ScannedDeviceAdapter();
        recyclerScannedDevices.setLayoutManager(new LinearLayoutManager(requireContext()));
        recyclerScannedDevices.setAdapter(adapter);

        RecyclerView.ItemAnimator animator = recyclerScannedDevices.getItemAnimator();
        if (animator instanceof SimpleItemAnimator) {
            ((SimpleItemAnimator) animator).setSupportsChangeAnimations(false);
        }

        btnRescan.setOnClickListener(v -> {
            clearDevices();
            setScanning(true);
            if (listener != null) {
                listener.onRequestScan(this);
            }
        });

        btnConnectSelected.setOnClickListener(v -> {
            if (selectedMac == null || listener == null) return;
            BleDeviceItem chosen = devicesByMac.get(selectedMac);
            if (chosen != null) {
                clearConnectError();
                btnConnectSelected.setEnabled(false);
                btnConnectSelected.setText("Connecting...");
                listener.onConnectDevice(chosen, this);
            }
        });

        btnEnterManually.setOnClickListener(v -> {
            if (listener != null) {
                listener.onEnterManually(this);
            }
        });

        setScanning(true);
        if (listener != null) {
            listener.onRequestScan(this);
        }
    }

    @Override
    public void onDestroyView() {
        uiHandler.removeCallbacks(flushListRunnable);
        updateScheduled = false;
        super.onDestroyView();
    }

    public void addOrUpdateDevice(@NonNull BleDeviceItem item) {
        if (!isAdded()) return;
        devicesByMac.put(item.getMacAddress(), item);
        scheduleListUpdate();
    }

    public void markDeviceClaimed(@NonNull String macAddress) {
        if (!isAdded()) return;
        String normMac = normalizeMac(macAddress);
        if (normMac.isEmpty()) return;

        alreadyClaimedMacs.add(normMac);
        if (adapter != null) {
            int index = adapter.findIndexByMac(normMac);
            if (index != RecyclerView.NO_POSITION) {
                adapter.notifyItemChanged(index);
            }
        }
    }

    public boolean isDeviceClaimed(@Nullable String macAddress) {
        String normMac = normalizeMac(macAddress);
        return !normMac.isEmpty() && alreadyClaimedMacs.contains(normMac);
    }

    private void scheduleListUpdate() {
        if (updateScheduled) return;
        updateScheduled = true;
        uiHandler.postDelayed(flushListRunnable, UPDATE_DEBOUNCE_MS);
    }

    private void applyDiffList() {
        List<BleDeviceItem> oldList = new ArrayList<>(displayList);
        List<BleDeviceItem> newList = new ArrayList<>(devicesByMac.values());
        String currentSelectedMac = selectedMac;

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
                return normalizeMac(oldList.get(oldItemPosition).getMacAddress())
                        .equals(normalizeMac(newList.get(newItemPosition).getMacAddress()));
            }

            @Override
            public boolean areContentsTheSame(int oldItemPosition, int newItemPosition) {
                BleDeviceItem oldItem = oldList.get(oldItemPosition);
                BleDeviceItem newItem = newList.get(newItemPosition);
                String normMac = normalizeMac(oldItem.getMacAddress());
                boolean wasSelected = normMac.equals(normalizeMac(currentSelectedMac));
                boolean isNowSelected = normMac.equals(normalizeMac(selectedMac));
                boolean isClaimed = alreadyClaimedMacs.contains(normMac);

                // Ignore RSSI-only changes during diffing so rows do not rebind/flicker;
                // visible RSSI labels still refresh in onBindViewHolder when rebound or updated.
                return wasSelected == isNowSelected
                        && !isClaimed
                        && safeEquals(oldItem.getName(), newItem.getName());
            }
        });

        displayList.clear();
        displayList.addAll(newList);
        diffResult.dispatchUpdatesTo(adapter);
        refreshEmptyState();
    }

    @NonNull
    private static String normalizeMac(@Nullable String mac) {
        return mac == null ? "" : mac.trim().toUpperCase(Locale.ROOT);
    }

    private static boolean safeEquals(@Nullable String a, @Nullable String b) {
        return a == null ? b == null : a.equals(b);
    }

    public void clearDevices() {
        uiHandler.removeCallbacks(flushListRunnable);
        updateScheduled = false;
        clearConnectError();
        alreadyClaimedMacs.clear();
        devicesByMac.clear();
        displayList.clear();
        selectedMac = null;
        btnConnectSelected.setEnabled(false);
        btnConnectSelected.setText("Connect");
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        refreshEmptyState();
    }

    public void setScanning(boolean scanning) {
        this.isScanning = scanning;
        if (!isAdded()) return;
        progressScanning.setVisibility(scanning ? View.VISIBLE : View.GONE);
        refreshEmptyState();
    }

    public void resetConnectButton() {
        if (!isAdded()) return;
        btnConnectSelected.setEnabled(selectedMac != null);
        btnConnectSelected.setText("Connect");
    }

    private void refreshEmptyState() {
        if (txtEmptyScan == null || recyclerScannedDevices == null || btnEnterManually == null) return;
        if (displayList.isEmpty()) {
            txtEmptyScan.setVisibility(View.VISIBLE);
            if (isScanning) {
                txtEmptyScan.setText("Scanning for nearby WirelessStart modules...");
                btnEnterManually.setVisibility(View.GONE);
            } else {
                txtEmptyScan.setText("No nearby devices found. Tap Rescan or enter vehicle details manually.");
                btnEnterManually.setVisibility(View.VISIBLE);
            }
        } else {
            txtEmptyScan.setVisibility(View.GONE);
            btnEnterManually.setVisibility(View.GONE);
        }
    }

    private class ScannedDeviceAdapter extends RecyclerView.Adapter<ScannedDeviceAdapter.ViewHolder> {

        private final int selectedStrokeColor = ContextCompat.getColor(requireContext(), R.color.accent_blue);
        private final int unselectedStrokeColor = ContextCompat.getColor(requireContext(), R.color.dark_stroke);

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_scanned_vehicle, parent, false);
            return new ViewHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            BleDeviceItem item = displayList.get(position);
            String normMac = normalizeMac(item.getMacAddress());
            boolean isSelected = !normMac.isEmpty() && normMac.equals(normalizeMac(selectedMac));
            boolean isClaimed = !normMac.isEmpty() && alreadyClaimedMacs.contains(normMac);

            String baseName = item.getName() != null ? item.getName() : "";
            holder.txtName.setText(isClaimed && !baseName.isEmpty()
                    ? baseName + " (Claimed)"
                    : (isClaimed ? "Already Claimed" : baseName));
            holder.txtMac.setText(item.getMacAddress());
            holder.txtRssi.setText(item.getRssi() + " dBm");
            holder.radioSelected.setChecked(isSelected);
            holder.card.setStrokeColor(isSelected ? selectedStrokeColor : unselectedStrokeColor);
            holder.card.setAlpha(isClaimed ? 0.65f : 1.0f);

            View.OnClickListener selectAction = v -> {
                String newMac = item.getMacAddress();
                if (normalizeMac(newMac).equals(normalizeMac(selectedMac))) return;

                clearConnectError();

                String oldMac = selectedMac;
                selectedMac = newMac;

                int oldIndex = findIndexByMac(oldMac);
                int newIndex = holder.getBindingAdapterPosition();

                if (oldIndex != RecyclerView.NO_POSITION) {
                    notifyItemChanged(oldIndex);
                }
                if (newIndex != RecyclerView.NO_POSITION) {
                    notifyItemChanged(newIndex);
                }

                String deviceLabel = item.getName() != null && !item.getName().isEmpty()
                        ? item.getName()
                        : newMac;
                btnConnectSelected.setEnabled(true);
                btnConnectSelected.setText("Connect to " + deviceLabel);
            };

            holder.card.setOnClickListener(selectAction);
            holder.radioSelected.setClickable(false);
        }

        @Override
        public int getItemCount() {
            return displayList.size();
        }

        class ViewHolder extends RecyclerView.ViewHolder {
            final MaterialCardView card;
            final TextView txtName;
            final TextView txtMac;
            final TextView txtRssi;
            final RadioButton radioSelected;

            ViewHolder(@NonNull View itemView) {
                super(itemView);
                card = itemView.findViewById(R.id.card_scanned_device);
                txtName = itemView.findViewById(R.id.txt_device_name);
                txtMac = itemView.findViewById(R.id.txt_device_mac);
                txtRssi = itemView.findViewById(R.id.txt_device_rssi);
                radioSelected = itemView.findViewById(R.id.radio_selected);
            }
        }

        private int findIndexByMac(@Nullable String mac) {
            String targetNorm = normalizeMac(mac);
            if (targetNorm.isEmpty()) return RecyclerView.NO_POSITION;
            for (int i = 0; i < displayList.size(); i++) {
                if (targetNorm.equals(normalizeMac(displayList.get(i).getMacAddress()))) {
                    return i;
                }
            }
            return RecyclerView.NO_POSITION;
        }
    }

    public void showConnectError(@NonNull String message, boolean clearSelection) {
        if (!isAdded()) return;
        if (clearSelection && selectedMac != null) {
            String prevMac = selectedMac;
            selectedMac = null;
            int prevIndex = adapter != null ? adapter.findIndexByMac(prevMac) : RecyclerView.NO_POSITION;
            if (prevIndex != RecyclerView.NO_POSITION && adapter != null) {
                adapter.notifyItemChanged(prevIndex);
            }
        }
        resetConnectButton();
        if (txtConnectStatus != null) {
            txtConnectStatus.setText(message);
            txtConnectStatus.setVisibility(View.VISIBLE);
        }
    }

    public void clearConnectError() {
        if (txtConnectStatus != null) {
            txtConnectStatus.setText("");
            txtConnectStatus.setVisibility(View.GONE);
        }
    }
}