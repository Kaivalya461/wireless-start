package in.kvapps.wirelessstart.helper;

import android.app.Activity;
import android.net.Uri;
import android.os.CancellationSignal;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.credentials.Credential;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.CredentialManager;
import androidx.credentials.CustomCredential;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.GetCredentialCancellationException;
import androidx.credentials.exceptions.GetCredentialException;

import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;
import com.google.firebase.auth.AuthCredential;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.GoogleAuthProvider;

import java.util.function.BooleanSupplier;

import in.kvapps.wirelessstart.R;

public class GoogleSignInHelper {
    private static final String TAG = "GoogleSignInHelper";

    public interface Callback {
        void onStarted();
        void onFinished();
        void onGoogleAuthenticated(@NonNull FirebaseUser user,
                                   @NonNull String email,
                                   @NonNull String displayName,
                                   @Nullable Uri photoUrl);
        void onError(@NonNull String message);
    }

    private final Activity activity;
    private final FirebaseAuth firebaseAuth;
    private final Callback callback;
    private final BooleanSupplier activityAliveSupplier;
    private final CredentialManager credentialManager;

    public GoogleSignInHelper(@NonNull Activity activity,
                              @NonNull FirebaseAuth firebaseAuth,
                              @NonNull BooleanSupplier activityAliveSupplier,
                              @NonNull Callback callback) {
        this.activity = activity;
        this.firebaseAuth = firebaseAuth;
        this.activityAliveSupplier = activityAliveSupplier;
        this.callback = callback;
        this.credentialManager = CredentialManager.create(activity);
    }

    public void startGoogleSignIn(boolean isOnline) {
        if (!isOnline) {
            callback.onError("No internet connection. Please connect and try again.");
            return;
        }

        String webClientId = activity.getString(R.string.default_web_client_id);
        if (webClientId.trim().isEmpty()) {
            callback.onError("Google sign-in configuration is missing. Check google-services.json.");
            return;
        }

        callback.onStarted();

        GetSignInWithGoogleOption googleOption =
                new GetSignInWithGoogleOption.Builder(webClientId)
                        .build();

        GetCredentialRequest request = new GetCredentialRequest.Builder()
                .addCredentialOption(googleOption)
                .build();

        CancellationSignal cancellationSignal = new CancellationSignal();

        credentialManager.getCredentialAsync(
                activity,
                request,
                cancellationSignal,
                ContextCompat.getMainExecutor(activity),
                new CredentialManagerCallback<>() {
                    @Override
                    public void onResult(GetCredentialResponse response) {
                        handleCredentialResult(response.getCredential());
                    }

                    @Override
                    public void onError(@NonNull GetCredentialException e) {
                        if (!isAlive()) return;
                        callback.onFinished();

                        if (e instanceof GetCredentialCancellationException) {
                            return;
                        }
                        String msg = e.getMessage();
                        callback.onError((msg != null && !msg.trim().isEmpty()) ? msg : "Google sign-in failed");
                    }
                }
        );
    }

    private void handleCredentialResult(@NonNull Credential credential) {
        if (!isAlive()) return;

        if (!(credential instanceof CustomCredential customCredential)
                || !GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(customCredential.getType())) {
            callback.onFinished();
            callback.onError("Unexpected credential type returned.");
            return;
        }

        GoogleIdTokenCredential idTokenCredential =
                GoogleIdTokenCredential.createFrom(customCredential.getData());

        String idToken = idTokenCredential.getIdToken();
        if (idToken.trim().isEmpty()) {
            callback.onFinished();
            callback.onError("Missing Google ID token.");
            return;
        }

        AuthCredential firebaseCredential = GoogleAuthProvider.getCredential(idToken, null);

        firebaseAuth.signInWithCredential(firebaseCredential)
                .addOnSuccessListener(activity, authResult -> {
                    if (!isAlive()) return;
                    callback.onFinished();

                    FirebaseUser user = authResult.getUser();
                    String email = resolveEmail(user, idTokenCredential);
                    if (email == null) {
                        callback.onError("Google account did not provide an email address.");
                        return;
                    }

                    if (user == null) {
                        callback.onError("Firebase user session is missing.");
                        return;
                    }

                    String displayName = resolveDisplayName(user, idTokenCredential, email);
                    Uri photoUrl = resolvePhotoUrl(user, idTokenCredential);
                    callback.onGoogleAuthenticated(user, email, displayName, photoUrl);
                })
                .addOnFailureListener(activity, e -> {
                    if (!isAlive()) return;
                    callback.onFinished();
                    Log.e(TAG, "Firebase signInWithCredential failed", e);
                    String msg = e.getMessage();
                    callback.onError((msg != null && !msg.trim().isEmpty()) ? msg : "Firebase authentication failed");
                });
    }

    @Nullable
    private String resolveEmail(@Nullable FirebaseUser user,
                                @NonNull GoogleIdTokenCredential idTokenCredential) {
        if (user != null && user.getEmail() != null && !user.getEmail().trim().isEmpty()) {
            return user.getEmail().trim();
        }
        String tokenId = idTokenCredential.getId();
        if (!tokenId.trim().isEmpty() && tokenId.contains("@")) {
            return tokenId.trim();
        }
        return null;
    }

    @NonNull
    private String resolveDisplayName(@NonNull FirebaseUser user,
                                      @NonNull GoogleIdTokenCredential idTokenCredential,
                                      @NonNull String fallbackEmail) {
        if (user.getDisplayName() != null && !user.getDisplayName().trim().isEmpty()) {
            return user.getDisplayName().trim();
        }
        String tokenName = idTokenCredential.getDisplayName();
        return (tokenName != null && !tokenName.trim().isEmpty()) ? tokenName.trim() : fallbackEmail;
    }

    private boolean isAlive() {
        return activityAliveSupplier.getAsBoolean();
    }

    @Nullable
    private Uri resolvePhotoUrl(@Nullable FirebaseUser user,
                                @NonNull GoogleIdTokenCredential idTokenCredential) {
        if (user != null && user.getPhotoUrl() != null) {
            return user.getPhotoUrl();
        }
        return idTokenCredential.getProfilePictureUri();
    }
}