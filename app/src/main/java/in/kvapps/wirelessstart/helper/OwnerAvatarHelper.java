package in.kvapps.wirelessstart.helper;

import android.content.Context;
import android.net.Uri;
import android.widget.ImageView;

import androidx.annotation.ColorRes;
import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.bumptech.glide.Glide;

public final class OwnerAvatarHelper {

    private OwnerAvatarHelper() {
    }

    public static void loadAvatar(@NonNull Context context,
                                  @NonNull ImageView targetView,
                                  @Nullable Uri photoUri,
                                  @DrawableRes int placeholderRes,
                                  @ColorRes int defaultTintRes,
                                  int defaultPaddingDp) {
        if (photoUri == null) {
            resetToDefault(context, targetView, placeholderRes, defaultTintRes, defaultPaddingDp);
            return;
        }

        targetView.setImageTintList(null);
        targetView.setPadding(0, 0, 0, 0);
        targetView.setScaleType(ImageView.ScaleType.CENTER_CROP);

        Glide.with(context)
                .load(photoUri)
                .placeholder(placeholderRes)
                .error(placeholderRes)
                .into(targetView);
    }

    public static void resetToDefault(@NonNull Context context,
                                      @NonNull ImageView targetView,
                                      @DrawableRes int defaultIconRes,
                                      @ColorRes int defaultTintRes,
                                      int defaultPaddingDp) {
        Glide.with(context).clear(targetView);
        int pad = dpToPx(context, defaultPaddingDp);
        targetView.setPadding(pad, pad, pad, pad);
        targetView.setImageResource(defaultIconRes);
        targetView.setImageTintList(ContextCompat.getColorStateList(context, defaultTintRes));
    }

    private static int dpToPx(@NonNull Context context, int dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }
}