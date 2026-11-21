package in.kvapps.wirelessstart.helper;

import android.graphics.Color;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RadioButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import in.kvapps.wirelessstart.R;
import in.kvapps.wirelessstart.model.BleDeviceItem;

public class ScanVehiclesBottomSheet extends BottomSheetDialogFragment {

    public static final String TAG = "ScanVehiclesBottomSheet";

    public interface Listener {
        void onRequestScan(@NonNull ScanVehiclesBottomSheet sheet);
        void onConnectDevice(@NonNull BleDeviceItem device, @NonNull ScanVehiclesBottomSheet sheet);
        void onEnterManually(@NonNull ScanVehiclesBottomSheet sheet);
    }

    private Listener listener;
    private LinearProgressIndicator progressScanning;
    private TextView txtEmptyScan;
    private RecyclerView recyclerScannedDevices;
    private MaterialButton btnConnectSelected;
    private MaterialButton btnRescan, btnEnterManually;
    private boolean isScanning = false;

    private final Map<String, BleDeviceItem> devicesByMac = new LinkedHashMap<>();
    private final List<BleDeviceItem> displayList = new ArrayList<>();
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
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        progressScanning = view.findViewById(R.id.progress_scanning);
        txtEmptyScan = view.findViewById(R.id.txt_empty_scan);
        recyclerScannedDevices = view.findViewById(R.id.recycler_scanned_devices);
        btnConnectSelected = view.findViewById(R.id.btn_connect_selected);
        btnRescan = view.findViewById(R.id.btn_rescan);

        adapter = new ScannedDeviceAdapter();
        recyclerScannedDevices.setLayoutManager(new LinearLayoutManager(requireContext()));
        recyclerScannedDevices.setAdapter(adapter);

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
                btnConnectSelected.setEnabled(false);
                btnConnectSelected.setText("Connecting...");
                listener.onConnectDevice(chosen, this);
            }
        });

        setScanning(true);
        if (listener != null) {
            listener.onRequestScan(this);
        }

        btnEnterManually = view.findViewById(R.id.btn_enter_manually);
        btnEnterManually.setOnClickListener(v -> {
            if (listener != null) {
                listener.onEnterManually(this);
            }
        });
    }

    public void addOrUpdateDevice(@NonNull BleDeviceItem item) {
        if (!isAdded()) return;
        devicesByMac.put(item.getMacAddress(), item);
        displayList.clear();
        displayList.addAll(devicesByMac.values());
        adapter.notifyDataSetChanged();
        refreshEmptyState();
    }

    public void clearDevices() {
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
            recyclerScannedDevices.setVisibility(View.GONE);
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
            recyclerScannedDevices.setVisibility(View.VISIBLE);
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
            boolean isSelected = item.getMacAddress().equals(selectedMac);

            holder.txtName.setText(item.getName());
            holder.txtMac.setText(item.getMacAddress());
            holder.txtRssi.setText(item.getRssi() + " dBm");
            holder.radioSelected.setChecked(isSelected);
            holder.card.setStrokeColor(isSelected ? selectedStrokeColor : unselectedStrokeColor);

            View.OnClickListener selectAction = v -> {
                selectedMac = item.getMacAddress();
                btnConnectSelected.setEnabled(true);
                btnConnectSelected.setText("Connect to " + item.getName());
                notifyDataSetChanged();
            };

            holder.card.setOnClickListener(selectAction);
            holder.radioSelected.setOnClickListener(selectAction);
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
    }
}