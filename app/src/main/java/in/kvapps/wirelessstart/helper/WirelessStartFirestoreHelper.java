package in.kvapps.wirelessstart.helper;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.AuthResult;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import javax.inject.Inject;
import javax.inject.Singleton;

import in.kvapps.wirelessstart.MyApplication;
import in.kvapps.wirelessstart.enums.AccessStatus;
import in.kvapps.wirelessstart.model.OwnerProfile;
import in.kvapps.wirelessstart.network.OtpAuthClient;

@Singleton
public class WirelessStartFirestoreHelper {

    public static final String COLLECTION_USERS = "wirelessStartUsers";
    private static final String TAG = "WirelessStartFirestoreHelper";
    private static volatile WirelessStartFirestoreHelper instance;

    private final FirebaseFirestore firestore;
    private final FirebaseAuth firebaseAuth;
    private final OtpAuthClient otpAuthClient;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public interface SendOtpCallback {
        void onSuccess();
        void onError(@NonNull String message);
    }

    public interface VerifyOtpCallback {
        void onVerified(@NonNull OwnerProfile ownerProfile);
        void onError(@NonNull String message);
    }

    @Inject
    public WirelessStartFirestoreHelper(@NonNull FirebaseFirestore firestore,
                                         @NonNull FirebaseAuth firebaseAuth,
                                         @NonNull OtpAuthClient otpAuthClient) {
        this.firestore = firestore;
        this.firebaseAuth = firebaseAuth;
        this.otpAuthClient = otpAuthClient;
    }

    public static String normalizeEmail(@NonNull String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    public void sendSixDigitOtp(@NonNull String rawEmail, @NonNull SendOtpCallback callback) {
        String email = normalizeEmail(rawEmail);
        otpAuthClient.sendOtpTask(email)
                .addOnSuccessListener(unused -> mainHandler.post(callback::onSuccess))
                .addOnFailureListener(e -> mainHandler.post(() -> callback.onError(safeErrorMessage(e))));
    }

    public void verifyOtpAndLoadUser(@NonNull String rawEmail,
                                     @NonNull String rawOtpCode,
                                     @NonNull VerifyOtpCallback callback) {
        String email = normalizeEmail(rawEmail);
        String otpCode = rawOtpCode.trim();

        otpAuthClient.verifyOtpTask(email, otpCode)
                .onSuccessTask(result -> signInTask(result))
                .onSuccessTask(authResult -> loadOrCreateProfileTask(authResult, email))
                .addOnSuccessListener(profile -> mainHandler.post(() -> callback.onVerified(profile)))
                .addOnFailureListener(e -> {
                    Log.w(TAG, "verifyOtpAndLoadUser failed", e);
                    mainHandler.post(() -> callback.onError(safeErrorMessage(e)));
                });
    }

    private Task<AuthResult> signInTask(@NonNull OtpAuthClient.VerifyOtpResult result) {
        if (!result.verified() || result.customToken().isEmpty()) {
            String errMsg = !result.message().isEmpty()
                    ? result.message()
                    : (result.verified()
                       ? "Authentication token missing from server response."
                       : "Invalid or expired verification code.");
            return Tasks.forException(new IllegalStateException(errMsg));
        }
        return firebaseAuth.signInWithCustomToken(result.customToken());
    }

    private Task<OwnerProfile> loadOrCreateProfileTask(@NonNull AuthResult authResult,
                                                       @NonNull String email) {
        FirebaseUser user = authResult.getUser() != null
                ? authResult.getUser()
                : firebaseAuth.getCurrentUser();
        if (user == null) {
            return Tasks.forException(new IllegalStateException("Signed in, but Firebase user session is null."));
        }

        String uid = user.getUid();
        String fallbackName = deriveNameFromEmail(email);
        Log.i(TAG, "loadOrCreateProfileTask -> uid=" + uid + ", email=" + email);

        return firestore.collection(COLLECTION_USERS)
                .document(uid)
                .get()
                .onSuccessTask(doc -> resolveProfileFromSnapshot(doc, uid, email, fallbackName));
    }

    private Task<OwnerProfile> resolveProfileFromSnapshot(@NonNull DocumentSnapshot doc,
                                                          @NonNull String uid,
                                                          @NonNull String email,
                                                          @NonNull String fallbackName) {
        if (doc.exists()) {
            String displayName = doc.getString("displayName");
            if (displayName == null || displayName.trim().isEmpty()) {
                displayName = fallbackName;
            }
            return Tasks.forResult(new OwnerProfile(displayName, email));
        }

        Map<String, Object> newUser = new HashMap<>();
        newUser.put("uid", uid);
        newUser.put("email", email);
        newUser.put("displayName", fallbackName);
        newUser.put("role", AccessStatus.OWNER.name());
        newUser.put("status", "ACTIVE");
        newUser.put("createdAt", System.currentTimeMillis());

        return firestore.collection(COLLECTION_USERS)
                .document(uid)
                .set(newUser)
                .onSuccessTask(unused -> Tasks.forResult(new OwnerProfile(fallbackName, email)));
    }

    public void signOut() {
        firebaseAuth.signOut();
    }

    public void shutdown() {
        otpAuthClient.shutdown();
    }

    private String deriveNameFromEmail(@NonNull String email) {
        int atIndex = email.indexOf('@');
        String prefix = atIndex > 0 ? email.substring(0, atIndex) : email;
        if (prefix.isEmpty()) return "Owner";
        return Character.toUpperCase(prefix.charAt(0)) + prefix.substring(1);
    }

    private String safeErrorMessage(@NonNull Throwable e) {
        return e.getMessage() != null ? e.getMessage() : "Unknown error";
    }
}