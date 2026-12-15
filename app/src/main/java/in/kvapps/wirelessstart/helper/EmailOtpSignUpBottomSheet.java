package in.kvapps.wirelessstart.helper;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Patterns;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.textfield.TextInputLayout;

import in.kvapps.wirelessstart.R;

public class EmailOtpSignUpBottomSheet {

    public interface Callback {
        void onSendVerificationCode(@NonNull String email, @NonNull CodeSendListener listener);
        void onVerifyOtp(@NonNull String email, @NonNull String otpCode);
    }

    public interface CodeSendListener {
        void onSuccess();
        void onError(@NonNull String message);
    }

    private final BottomSheetDialog dialog;
    private final Button btnSendCode;
    private final Button btnVerifyOtp;
    private final ProgressBar progressVerifyOtp;
    private final TextView txtOtpStatus;
    private final EditText edtEmail;
    private final EditText[] otpBoxes;
    private final int colorAccentBlue;
    private final int colorVerifyDisabled;
    private final int colorStatusNeutral;
    private final int colorStatusSuccess;
    private final int colorStatusError;

    private EmailOtpSignUpBottomSheet(@NonNull Context context,
                                      @NonNull BottomSheetDialog dialog,
                                      @NonNull EditText edtEmail,
                                      @NonNull Button btnSendCode,
                                      @NonNull Button btnVerifyOtp,
                                      @NonNull ProgressBar progressVerifyOtp,
                                      @NonNull TextView txtOtpStatus,
                                      @NonNull EditText[] otpBoxes) {
        this.dialog = dialog;
        this.edtEmail = edtEmail;
        this.btnSendCode = btnSendCode;
        this.btnVerifyOtp = btnVerifyOtp;
        this.progressVerifyOtp = progressVerifyOtp;
        this.txtOtpStatus = txtOtpStatus;
        this.otpBoxes = otpBoxes;

        this.colorAccentBlue = ContextCompat.getColor(context, R.color.accent_blue);
        this.colorVerifyDisabled = ColorUtils.setAlphaComponent(this.colorAccentBlue, 0x66);
        this.colorStatusNeutral = ContextCompat.getColor(context, R.color.text_secondary);
        this.colorStatusSuccess = ContextCompat.getColor(context, R.color.success);
        this.colorStatusError = ContextCompat.getColor(context, R.color.soft_red);
    }

    public static EmailOtpSignUpBottomSheet show(@NonNull Context context, @NonNull Callback callback) {
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        View view = LayoutInflater.from(context).inflate(R.layout.sheet_email_otp_signup, null, false);
        dialog.setContentView(view);

        dialog.setOnShowListener(d -> {
            View bottomSheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (bottomSheet != null) {
                bottomSheet.setBackgroundColor(Color.TRANSPARENT);
                BottomSheetBehavior<View> behavior = BottomSheetBehavior.from(bottomSheet);
                behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                behavior.setSkipCollapsed(true);
            }
        });

        TextInputLayout tilEmail = view.findViewById(R.id.til_email);
        EditText edtEmail = view.findViewById(R.id.edt_email);
        Button btnSendCode = view.findViewById(R.id.btn_send_code);
        Button btnVerifyOtp = view.findViewById(R.id.btn_verify_otp);
        ProgressBar progressVerifyOtp = view.findViewById(R.id.progress_verify_otp);
        TextView txtOtpStatus = view.findViewById(R.id.txt_otp_status);

        EditText[] otpBoxes = new EditText[]{
                view.findViewById(R.id.edt_otp_1),
                view.findViewById(R.id.edt_otp_2),
                view.findViewById(R.id.edt_otp_3),
                view.findViewById(R.id.edt_otp_4),
                view.findViewById(R.id.edt_otp_5),
                view.findViewById(R.id.edt_otp_6)
        };

        EmailOtpSignUpBottomSheet sheet = new EmailOtpSignUpBottomSheet(
                context, dialog, edtEmail, btnSendCode, btnVerifyOtp, progressVerifyOtp, txtOtpStatus, otpBoxes
        );

        Runnable syncVerifyButtonState = () -> {
            boolean complete = collectOtp(otpBoxes).length() == 6;
            btnVerifyOtp.setEnabled(complete);
            btnVerifyOtp.setBackgroundTintList(
                    ColorStateList.valueOf(complete ? sheet.colorAccentBlue : sheet.colorVerifyDisabled)
            );
            if (txtOtpStatus.getCurrentTextColor() == sheet.colorStatusError) {
                txtOtpStatus.setText("");
                txtOtpStatus.setVisibility(View.GONE);
            }
        };

        setupOtpBoxes(otpBoxes, syncVerifyButtonState);

        btnSendCode.setOnClickListener(v -> {
            String email = edtEmail.getText() != null ? edtEmail.getText().toString().trim() : "";
            if (email.isEmpty() || !Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                tilEmail.setError("Enter a valid email address");
                return;
            }
            tilEmail.setError(null);
            btnSendCode.setEnabled(false);
            btnSendCode.setText("Sending...");
            txtOtpStatus.setVisibility(View.VISIBLE);
            txtOtpStatus.setTextColor(sheet.colorStatusNeutral);
            txtOtpStatus.setText("Sending 6-digit code to " + email + "...");

            callback.onSendVerificationCode(email, new CodeSendListener() {
                @Override
                public void onSuccess() {
                    btnSendCode.setEnabled(true);
                    btnSendCode.setText("Resend Code");
                    txtOtpStatus.setTextColor(sheet.colorStatusSuccess);
                    txtOtpStatus.setText("Verification code sent. Check your inbox.");
                    otpBoxes[0].requestFocus();
                }

                @Override
                public void onError(@NonNull String message) {
                    btnSendCode.setEnabled(true);
                    btnSendCode.setText("Send Verification Code");
                    txtOtpStatus.setTextColor(sheet.colorStatusError);
                    txtOtpStatus.setText(message);
                }
            });
        });

        btnVerifyOtp.setOnClickListener(v -> {
            String email = edtEmail.getText() != null ? edtEmail.getText().toString().trim() : "";
            String otpCode = collectOtp(otpBoxes);
            if (otpCode.length() == 6) {
                callback.onVerifyOtp(email, otpCode);
            }
        });

        dialog.show();
        return sheet;
    }

    public void setVerifying(boolean verifying) {
        progressVerifyOtp.setVisibility(verifying ? View.VISIBLE : View.GONE);
        btnVerifyOtp.setText(verifying ? "" : "Verify Code");
        btnVerifyOtp.setEnabled(!verifying && collectOtp(otpBoxes).length() == 6);
        btnSendCode.setEnabled(!verifying);
        edtEmail.setEnabled(!verifying);
        for (EditText box : otpBoxes) {
            box.setEnabled(!verifying);
        }
        dialog.setCancelable(!verifying);
        dialog.setCanceledOnTouchOutside(!verifying);

        if (verifying) {
            txtOtpStatus.setVisibility(View.VISIBLE);
            txtOtpStatus.setTextColor(colorStatusNeutral);
            txtOtpStatus.setText("Verifying code...");
        }
    }

    public void showVerificationError(@NonNull String message) {
        txtOtpStatus.setVisibility(View.VISIBLE);
        txtOtpStatus.setTextColor(colorStatusError);
        txtOtpStatus.setText(message);
    }

    public void dismissSafely() {
        setVerifying(false);
        if (dialog.isShowing()) {
            dialog.dismiss();
        }
    }

    private static void setupOtpBoxes(EditText[] boxes, Runnable onOtpChanged) {
        for (int i = 0; i < boxes.length; i++) {
            final int index = i;
            EditText current = boxes[index];

            current.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) { }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                    if (s.length() == 1 && index < boxes.length - 1) {
                        boxes[index + 1].requestFocus();
                    }
                    onOtpChanged.run();
                }

                @Override
                public void afterTextChanged(Editable s) { }
            });

            current.setOnKeyListener((v, keyCode, event) -> {
                if (keyCode == KeyEvent.KEYCODE_DEL
                        && event.getAction() == KeyEvent.ACTION_DOWN
                        && current.getText().length() == 0
                        && index > 0) {
                    boxes[index - 1].requestFocus();
                    boxes[index - 1].setText("");
                    onOtpChanged.run();
                    return true;
                }
                return false;
            });
        }
    }

    private static String collectOtp(EditText[] boxes) {
        StringBuilder sb = new StringBuilder(6);
        for (EditText box : boxes) {
            sb.append(box.getText().toString().trim());
        }
        return sb.toString();
    }
}