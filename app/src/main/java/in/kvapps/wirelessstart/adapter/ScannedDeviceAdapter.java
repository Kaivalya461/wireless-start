package in.kvapps.wirelessstart.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RadioButton;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;

import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

import in.kvapps.wirelessstart.R;
import in.kvapps.wirelessstart.model.BleDeviceItem;

public class ScannedDeviceAdapter extends ListAdapter<BleDeviceItem, ScannedDeviceAdapter.ViewHolder> {

    public interface OnDeviceClickListener {
        void onDeviceSelected(@NonNull BleDeviceItem device);
    }

    private final OnDeviceClickListener clickListener;
    @ColorInt
    private final int selectedStrokeColor;
    @ColorInt
    private final int unselectedStrokeColor;

    @Nullable
    private String selectedMac;
    private Set<String> claimedMacs = Collections.emptySet();
    private boolean selectionEnabled = true;

    public ScannedDeviceAdapter(@NonNull OnDeviceClickListener clickListener,
                                @ColorInt int selectedStrokeColor,
                                @ColorInt int unselectedStrokeColor) {
        super(DIFF_CALLBACK);
        this.clickListener = clickListener;
        this.selectedStrokeColor = selectedStrokeColor;
        this.unselectedStrokeColor = unselectedStrokeColor;
        setHasStableIds(true);
    }

    private static final DiffUtil.ItemCallback<BleDeviceItem> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<BleDeviceItem>() {
                @Override
                public boolean areItemsTheSame(@NonNull BleDeviceItem oldItem,
                                               @NonNull BleDeviceItem newItem) {
                    return normalizeMac(oldItem.getMacAddress())
                            .equals(normalizeMac(newItem.getMacAddress()));
                }

                @Override
                public boolean areContentsTheSame(@NonNull BleDeviceItem oldItem,
                                                  @NonNull BleDeviceItem newItem) {
                    return Objects.equals(oldItem.getName(), newItem.getName())
                            && oldItem.getRssi() == newItem.getRssi();
                }
            };

    @Override
    public long getItemId(int position) {
        BleDeviceItem item = getItem(position);
        return normalizeMac(item.getMacAddress()).hashCode();
    }

    public void setSelectedMac(@Nullable String newSelectedMac) {
        String normNew = normalizeMac(newSelectedMac);
        String normOld = normalizeMac(this.selectedMac);
        if (normNew.equals(normOld)) return;

        this.selectedMac = newSelectedMac;
        int oldIndex = findIndexByMac(normOld);
        int newIndex = findIndexByMac(normNew);

        if (oldIndex != RecyclerView.NO_POSITION) {
            notifyItemChanged(oldIndex);
        }
        if (newIndex != RecyclerView.NO_POSITION && newIndex != oldIndex) {
            notifyItemChanged(newIndex);
        }
    }

    @Nullable
    public String getSelectedMac() {
        return selectedMac;
    }

    public void setClaimedMacs(@NonNull Set<String> claimedMacs) {
        Set<String> normalized = new HashSet<>();
        for (String mac : claimedMacs) {
            String norm = normalizeMac(mac);
            if (!norm.isEmpty()) {
                normalized.add(norm);
            }
        }
        if (normalized.equals(this.claimedMacs)) return;

        this.claimedMacs = normalized;
        for (int i = 0; i < getItemCount(); i++) {
            String itemMac = normalizeMac(getItem(i).getMacAddress());
            if (!itemMac.isEmpty() && this.claimedMacs.contains(itemMac)) {
                notifyItemChanged(i);
            }
        }
    }

    public void setSelectionEnabled(boolean enabled) {
        this.selectionEnabled = enabled;
    }

    public int findIndexByMac(@Nullable String mac) {
        String targetNorm = normalizeMac(mac);
        if (targetNorm.isEmpty()) return RecyclerView.NO_POSITION;
        for (int i = 0; i < getItemCount(); i++) {
            if (targetNorm.equals(normalizeMac(getItem(i).getMacAddress()))) {
                return i;
            }
        }
        return RecyclerView.NO_POSITION;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_scanned_vehicle, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        BleDeviceItem item = getItem(position);
        String normMac = normalizeMac(item.getMacAddress());
        boolean isSelected = !normMac.isEmpty() && normMac.equals(normalizeMac(selectedMac));
        boolean isClaimed = !normMac.isEmpty() && claimedMacs.contains(normMac);

        String baseName = item.getName() != null ? item.getName() : "";
        String displayName;
        if (isClaimed) {
            displayName = !baseName.isEmpty() ? baseName + " (Claimed)" : "Already Claimed";
        } else {
            displayName = baseName;
        }

        holder.txtName.setText(displayName);
        holder.txtMac.setText(item.getMacAddress());
        holder.txtRssi.setText(item.getRssi() + " dBm");
        holder.radioSelected.setChecked(isSelected);
        holder.card.setStrokeColor(isSelected ? selectedStrokeColor : unselectedStrokeColor);
        holder.card.setAlpha(isClaimed ? 0.65f : 1.0f);

        holder.card.setOnClickListener(v -> {
            if (!selectionEnabled) return;
            int pos = holder.getBindingAdapterPosition();
            if (pos == RecyclerView.NO_POSITION) return;
            BleDeviceItem clicked = getItem(pos);
            if (normalizeMac(clicked.getMacAddress()).equals(normalizeMac(selectedMac))) return;
            clickListener.onDeviceSelected(clicked);
        });
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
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
            radioSelected.setClickable(false);
        }
    }

    @NonNull
    private static String normalizeMac(@Nullable String mac) {
        return mac == null ? "" : mac.trim().toUpperCase(Locale.ROOT);
    }
}