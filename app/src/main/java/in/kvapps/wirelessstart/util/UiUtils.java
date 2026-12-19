package in.kvapps.wirelessstart.util;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.ColorRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.google.android.material.checkbox.MaterialCheckBox;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import in.kvapps.wirelessstart.R;
import in.kvapps.wirelessstart.enums.AuthRole;

public class UiUtils {
    public interface OnDeleteVehicleConfirmListener {
        void onConfirm(boolean resetOwnershipOnFirmware);
    }
    public static void setButtonState(View button, boolean isEnabled, float alpha) {
        button.setEnabled(isEnabled);
        button.setAlpha(alpha);
    }

    @ColorRes
    public static int getRoleTextColorRes(@Nullable AuthRole role) {
        if (role == AuthRole.OWNER) {
            return R.color.soft_gold;
        } else if (role == AuthRole.TRUSTED) {
            return R.color.success;
        } else if (role == AuthRole.REVOKED) {
            return R.color.soft_red;
        } else {
            return R.color.text_secondary;
        }
    }

    public static int getRoleBadgeAlpha(@Nullable AuthRole role) {
        return role == AuthRole.OWNER ? 0x26 : 0x22;
    }

    public static void applyRoleBadgeStyle(@NonNull TextView badgeView, @Nullable AuthRole role) {
        Context context = badgeView.getContext();
        int color = ContextCompat.getColor(context, getRoleTextColorRes(role));
        badgeView.setTextColor(color);

        Drawable background = badgeView.getBackground();
        if (background != null) {
            background.mutate().setTint(ColorUtils.setAlphaComponent(color, getRoleBadgeAlpha(role)));
        }
    }

    public static String formatRelativeTimeLastSeen(long timestamp) {
        if (timestamp == 0) return "Last seen: Never";
        long diffMillis = System.currentTimeMillis() - timestamp;
        long minutes = diffMillis / (1000 * 60);
        long hours = minutes / 60;

        if (minutes < 1) return "Last seen: Just now";
        if (minutes < 60) return "Last seen: " + minutes + "m ago";
        if (hours < 24) return "Last seen: " + new SimpleDateFormat("hh:mm a", Locale.getDefault()).format(new Date(timestamp));
        return "Last seen: " + new SimpleDateFormat("dd MMM", Locale.getDefault()).format(new Date(timestamp));
    }

    public static String formatRelativeTime(long timestamp) {
        if (timestamp == 0) return "Never";
        long diffMillis = System.currentTimeMillis() - timestamp;
        long minutes = diffMillis / (1000 * 60);
        long hours = minutes / 60;

        if (minutes < 1) return "Just now";
        if (minutes < 60) return minutes + "m ago";
        if (hours < 24) return new SimpleDateFormat("hh:mm a", Locale.getDefault()).format(new Date(timestamp));
        return new SimpleDateFormat("dd MMM", Locale.getDefault()).format(new Date(timestamp));
    }

    public static void showDeleteVehicleConfirmWithResetOption(
            @NonNull AppCompatActivity activity,
            @NonNull String title,
            @NonNull String baseMessage,
            boolean isConnected,
            @NonNull OnDeleteVehicleConfirmListener listener) {
        if (activity.isFinishing() || activity.isDestroyed()) return;

        int padH = (int) (24 * activity.getResources().getDisplayMetrics().density);
        int padTop = (int) (12 * activity.getResources().getDisplayMetrics().density);
        int gap = (int) (10 * activity.getResources().getDisplayMetrics().density);

        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(padH, padTop, padH, 0);

        if (!baseMessage.isEmpty()) {
            TextView tvMessage = new TextView(activity);
            tvMessage.setText(baseMessage);
            tvMessage.setTextColor(activity.getColor(R.color.text_secondary));
            tvMessage.setTextSize(14f);
            container.addView(tvMessage);
        }

        MaterialCheckBox cbResetOwner =
                new MaterialCheckBox(activity);
        cbResetOwner.setText("Clear ownership & cloud copy?");
        cbResetOwner.setTextColor(activity.getColor(R.color.text_primary));
        cbResetOwner.setEnabled(isConnected);

        TextView tvResetInfo = new TextView(activity);
        tvResetInfo.setVisibility(android.view.View.GONE);
        tvResetInfo.setTextColor(activity.getColor(R.color.text_secondary));
        tvResetInfo.setTextSize(13f);
        tvResetInfo.setText(
                "• Resets ownership on vehicle\n" +
                "• Deletes cloud copy of your vehicle and settings"
        );

        cbResetOwner.setOnCheckedChangeListener((buttonView, isChecked) ->
                tvResetInfo.setVisibility(isChecked ? android.view.View.VISIBLE : android.view.View.GONE)
        );

        LinearLayout.LayoutParams cbParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        cbParams.topMargin = gap;

        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        infoParams.topMargin = gap / 2;

        container.addView(cbResetOwner, cbParams);
        container.addView(tvResetInfo, infoParams);

        androidx.appcompat.app.AlertDialog dialog = new com.google.android.material.dialog.MaterialAlertDialogBuilder(activity)
                .setTitle(title)
                .setView(container)
                .setNegativeButton("Cancel", (d, which) -> d.dismiss())
                .setPositiveButton("Delete", (d, which) -> listener.onConfirm(cbResetOwner.isChecked()))
                .create();

        dialog.setOnShowListener(d -> {
            Button positiveBtn = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
            if (positiveBtn != null) {
                positiveBtn.setTextColor(activity.getColor(R.color.danger_red));
            }
        });

        dialog.show();
    }
}