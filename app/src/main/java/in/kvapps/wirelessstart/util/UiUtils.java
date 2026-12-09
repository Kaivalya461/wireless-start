package in.kvapps.wirelessstart.util;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.ColorRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import in.kvapps.wirelessstart.R;
import in.kvapps.wirelessstart.enums.AuthRole;

public class UiUtils {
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
}