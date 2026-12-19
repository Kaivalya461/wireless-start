package in.kvapps.wirelessstart.model;

import android.net.Uri;

import org.jetbrains.annotations.Nullable;

public record OwnerProfile(String name, String email, @Nullable Uri ownerPhotoUri) {
}
