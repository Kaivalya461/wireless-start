package in.kvapps.wirelessstart.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import in.kvapps.wirelessstart.R;
import in.kvapps.wirelessstart.model.VehicleAccessItem;

public class AccountAccessAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    private static final int VIEW_TYPE_VEHICLE = 0;
    private static final int VIEW_TYPE_ADD_BUTTON = 1;

    public interface OnAddNewVehicleClickListener {
        void onAddNewVehicleClick();
    }

    public interface OnVehicleClickListener {
        void onVehicleClick(VehicleAccessItem item);
    }

    private final List<VehicleAccessItem> vehicles = new ArrayList<>();
    private final OnAddNewVehicleClickListener addListener;
    private final OnVehicleClickListener vehicleClickListener;

    public AccountAccessAdapter(OnAddNewVehicleClickListener addListener) {
        this(addListener, null);
    }

    public AccountAccessAdapter(OnAddNewVehicleClickListener addListener, OnVehicleClickListener vehicleClickListener) {
        this.addListener = addListener;
        this.vehicleClickListener = vehicleClickListener;
    }

    public void submitList(List<VehicleAccessItem> items) {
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
        private final TextView txtVehicleMeta;
        private final TextView txtAccessStatus;

        VehicleViewHolder(@NonNull View itemView) {
            super(itemView);
            txtVehicleName = itemView.findViewById(R.id.txt_vehicle_name);
            txtVehicleMeta = itemView.findViewById(R.id.txt_vehicle_meta);
            txtAccessStatus = itemView.findViewById(R.id.txt_access_status);
        }

        void bind(final VehicleAccessItem item) {
            txtVehicleName.setText(item.vehicleName());
            String meta = item.subtitle();
            txtVehicleMeta.setText((meta != null && !meta.isEmpty()) ? meta : item.vehicleId());
            txtAccessStatus.setText(item.status().getLabel());

            int textColorRes;
            int alpha = switch (item.status()) {
                case OWNER -> {
                    textColorRes = R.color.soft_gold;
                    yield 0x26;
                }
                case TRUSTED -> {
                    textColorRes = R.color.success;
                    yield 0x22;
                }
                case REVOKED -> {
                    textColorRes = R.color.soft_red;
                    yield 0x22;
                }
                default -> {
                    textColorRes = R.color.text_secondary;
                    yield 0x22;
                }
            };

            int color = ContextCompat.getColor(itemView.getContext(), textColorRes);
            txtAccessStatus.setTextColor(color);
            if (txtAccessStatus.getBackground() != null) {
                txtAccessStatus.getBackground().mutate().setTint(ColorUtils.setAlphaComponent(color, alpha));
            }

            itemView.setOnClickListener(v -> {
                if (vehicleClickListener != null) {
                    vehicleClickListener.onVehicleClick(item);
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
