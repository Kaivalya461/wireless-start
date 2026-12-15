package in.kvapps.wirelessstart.helper;

import android.os.Bundle;
import android.text.TextUtils;
import android.util.Patterns;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentManager;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.ArrayList;
import java.util.List;

import in.kvapps.wirelessstart.R;

public class AddTrustedUserBottomSheet extends BottomSheetDialogFragment {

    public static final String TAG = "AddTrustedUserBottomSheet";
    @Nullable
    private TextView txtError;
    @Nullable
    private MaterialButton btnSubmit;

    public static class VehicleOption {
        public final String id;
        public final String label;

        public VehicleOption(String id, String label) {
            this.id = id;
            this.label = label;
        }

        @NonNull
        @Override
        public String toString() {
            return label;
        }
    }

    public interface Listener {
        void onSubmitTrustedUser(@NonNull AddTrustedUserBottomSheet sheet,
                                 @NonNull VehicleOption selectedVehicle,
                                 @NonNull String friendEmail);
    }

    private final List<VehicleOption> vehicles = new ArrayList<>();
    @Nullable
    private Listener listener;
    @Nullable
    private VehicleOption selectedVehicle;
    @NonNull
    private String currentUserEmail;

    public static AddTrustedUserBottomSheet show(@NonNull FragmentManager fm,
                                                 @NonNull List<VehicleOption> ownerVehicles,
                                                 @NonNull String currentUserEmail,
                                                 @NonNull Listener listener) {
        AddTrustedUserBottomSheet sheet = new AddTrustedUserBottomSheet();
        sheet.vehicles.addAll(ownerVehicles);
        sheet.currentUserEmail = currentUserEmail;
        sheet.listener = listener;
        sheet.show(fm, TAG);
        return sheet;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.bottom_sheet_add_trusted_user, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        TextInputLayout tilVehicle = view.findViewById(R.id.til_vehicle_select);
        AutoCompleteTextView actvVehicle = view.findViewById(R.id.actv_vehicle_select);
        TextInputLayout tilEmail = view.findViewById(R.id.til_friend_email);
        TextInputEditText edtEmail = view.findViewById(R.id.edt_friend_email);
        btnSubmit = view.findViewById(R.id.btn_send_trusted_invite);
        txtError = view.findViewById(R.id.txt_trusted_error);

        ArrayAdapter<VehicleOption> adapter = new ArrayAdapter<>(
                requireContext(),
                android.R.layout.simple_list_item_1,
                vehicles
        );
        actvVehicle.setAdapter(adapter);

        if (!vehicles.isEmpty()) {
            selectedVehicle = vehicles.get(0);
            actvVehicle.setText(selectedVehicle.label, false);
        }

        actvVehicle.setOnItemClickListener((parent, itemView, position, id) -> {
            selectedVehicle = adapter.getItem(position);
            tilVehicle.setError(null);
        });

        btnSubmit.setOnClickListener(v -> {
            String email = edtEmail.getText() != null ? edtEmail.getText().toString().trim() : "";

            clearError();
            if (selectedVehicle == null) {
                tilVehicle.setError("Select a vehicle");
                return;
            }
            if (TextUtils.isEmpty(email) || !Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                tilEmail.setError("Enter a valid email address");
                return;
            }
            tilEmail.setError(null);

            btnSubmit.setEnabled(false);
            btnSubmit.setText("Provisioning...");
            if (listener != null) {
                listener.onSubmitTrustedUser(this, selectedVehicle, email);
            }
        });
    }

    public void showError(@NonNull String message) {
        if (!isAdded()) return;
        if (btnSubmit != null) {
            btnSubmit.setEnabled(true);
            btnSubmit.setText("Send Invite & Provision Slot");
        }
        if (txtError != null) {
            txtError.setText(message);
            txtError.setVisibility(View.VISIBLE);
        }
    }

    public void clearError() {
        if (txtError != null) {
            txtError.setText("");
            txtError.setVisibility(View.GONE);
        }
    }
}