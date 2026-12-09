package in.kvapps.wirelessstart.helper;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentManager;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;

import in.kvapps.wirelessstart.R;

public class AddVehicleModeBottomSheet extends BottomSheetDialogFragment {

    public static final String TAG = "AddVehicleModeBottomSheet";

    public interface Listener {
        void onOwnerClaimSelected();
        void onAddTrustedUserSelected();
    }

    @Nullable
    private Listener listener;

    public static AddVehicleModeBottomSheet show(@NonNull FragmentManager fm, @NonNull Listener listener) {
        AddVehicleModeBottomSheet sheet = new AddVehicleModeBottomSheet();
        sheet.listener = listener;
        sheet.show(fm, TAG);
        return sheet;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.bottom_sheet_add_vehicle_mode, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        View cardOwnerClaim = view.findViewById(R.id.card_owner_claim);
        View cardAddTrustedUser = view.findViewById(R.id.card_add_trusted_user);

        cardOwnerClaim.setOnClickListener(v -> {
            dismiss();
            if (listener != null) {
                listener.onOwnerClaimSelected();
            }
        });

        cardAddTrustedUser.setOnClickListener(v -> {
            dismiss();
            if (listener != null) {
                listener.onAddTrustedUserSelected();
            }
        });
    }
}