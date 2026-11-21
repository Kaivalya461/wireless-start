package in.kvapps.wirelessstart.helper;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;

import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import in.kvapps.wirelessstart.enums.AccessStatus;
import in.kvapps.wirelessstart.model.OwnerProfile;
import in.kvapps.wirelessstart.model.VehicleAccessItem;

public class WirelessStartFirestoreHelper {

    public static final String COLLECTION_USERS = "wirelessStartUsers";
    public static final String SEND_OTP_URL = "https://sendotp-k5dqedb3pq-uc.a.run.app";
    public static final String VERIFY_OTP_URL = "https://verifyotp-k5dqedb3pq-uc.a.run.app";

    private static final int CONNECT_TIMEOUT_MS = 10000;
    private static final int READ_TIMEOUT_MS = 10000;

    private final FirebaseFirestore firestore;
    private final ExecutorService networkExecutor = Executors.newCachedThreadPool();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public interface SendOtpCallback {
        void onSuccess();
        void onError(@NonNull String message);
    }

    public interface VerifyOtpCallback {
        void onVerified(@NonNull OwnerProfile ownerProfile, @NonNull List<VehicleAccessItem> vehicles);
        void onError(@NonNull String message);
    }

    public interface LoadUserCallback {
        void onLoaded(@NonNull OwnerProfile ownerProfile, @NonNull List<VehicleAccessItem> vehicles);
        void onError(@NonNull String message);
    }

    public WirelessStartFirestoreHelper() {
        this.firestore = FirebaseFirestore.getInstance();
    }

    public WirelessStartFirestoreHelper(@NonNull FirebaseFirestore firestore) {
        this.firestore = firestore;
    }

    public static String normalizeEmail(@NonNull String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    public void sendSixDigitOtp(@NonNull String rawEmail, @NonNull SendOtpCallback callback) {
        String email = normalizeEmail(rawEmail);

        networkExecutor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("email", email);
                payload.put("app", "wireless-start");

                HttpResponse response = postJson(SEND_OTP_URL, payload);
                JSONObject json = parseJsonSafely(response.body);

                boolean ok = isSuccessResponse(response.code, json);
                String message = json != null ? json.optString("message", "") : "";

                mainHandler.post(() -> {
                    if (ok) {
                        callback.onSuccess();
                    } else {
                        callback.onError(!message.isEmpty()
                                ? message
                                : "Failed to send OTP (HTTP " + response.code + ")");
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() ->
                        callback.onError("Network error sending code: " + safeErrorMessage(e)));
            }
        });
    }

    public void verifyOtpAndLoadUser(@NonNull String rawEmail,
                                     @NonNull String rawOtpCode,
                                     @NonNull VerifyOtpCallback callback) {
        String email = normalizeEmail(rawEmail);
        String otpCode = rawOtpCode.trim();

        networkExecutor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("email", email);
                payload.put("otp", otpCode);
                payload.put("code", otpCode); // sent alongside "otp" in case your function checks either key

                HttpResponse response = postJson(VERIFY_OTP_URL, payload);
                JSONObject json = parseJsonSafely(response.body);

                boolean verified = isSuccessResponse(response.code, json);
                String message = json != null ? json.optString("message", "") : "";

                if (!verified) {
                    String errMsg = !message.isEmpty()
                            ? message
                            : "Invalid or expired verification code.";
                    mainHandler.post(() -> callback.onError(errMsg));
                    return;
                }

                // OTP verified by Cloud Function -> load or create Wireless Start profile in Firestore
                mainHandler.post(() -> loadOrCreateUserProfile(email, new LoadUserCallback() {
                    @Override
                    public void onLoaded(@NonNull OwnerProfile ownerProfile,
                                         @NonNull List<VehicleAccessItem> vehicles) {
                        callback.onVerified(ownerProfile, vehicles);
                    }

                    @Override
                    public void onError(@NonNull String errorMessage) {
                        callback.onError(errorMessage);
                    }
                }));
            } catch (Exception e) {
                mainHandler.post(() ->
                        callback.onError("Network error verifying code: " + safeErrorMessage(e)));
            }
        });
    }

    public void loadOrCreateUserProfile(@NonNull String rawEmail, @NonNull LoadUserCallback callback) {
        String email = normalizeEmail(rawEmail);
        String fallbackName = deriveNameFromEmail(email);
        Log.i("WirelessStartFirestoreHelper", "normalizeEmail -> " + email);

        firestore.collection(COLLECTION_USERS)
                .document(email)
                .get()
                .addOnSuccessListener(doc -> {
                    if (doc.exists()) {
                        String displayName = doc.getString("displayName");
                        if (displayName == null || displayName.trim().isEmpty()) {
                            displayName = fallbackName;
                        }
                        OwnerProfile profile = new OwnerProfile(displayName, email);
                        List<VehicleAccessItem> vehicles = parseVehicles(doc); // TODO: Vehicles are not stored in wirelessStartUsers collection
                        callback.onLoaded(profile, vehicles);
                    } else {
                        Map<String, Object> newUser = new HashMap<>();
                        newUser.put("email", email);
                        newUser.put("displayName", fallbackName);
                        newUser.put("role", AccessStatus.OWNER.name());
                        newUser.put("status", "ACTIVE");
                        newUser.put("createdAt", System.currentTimeMillis());

                        firestore.collection(COLLECTION_USERS)
                                .document(email)
                                .set(newUser)
                                .addOnSuccessListener(unused ->
                                        callback.onLoaded(new OwnerProfile(fallbackName, email), new ArrayList<>()))
                                .addOnFailureListener(e ->
                                        callback.onError("Failed to create profile: " + safeErrorMessage(e)));
                    }
                })
                .addOnFailureListener(e ->
                        callback.onError("Failed to load account: " + safeErrorMessage(e)));
    }

    public void shutdown() {
        networkExecutor.shutdownNow();
    }

    private HttpResponse postJson(@NonNull String urlStr, @NonNull JSONObject payload) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setRequestProperty("Accept", "application/json");

        byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(bytes);
            os.flush();
        }

        int statusCode = conn.getResponseCode();
        InputStream stream = statusCode >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String responseBody = readStream(stream);
        conn.disconnect();
        return new HttpResponse(statusCode, responseBody);
    }

    private String readStream(InputStream stream) throws Exception {
        if (stream == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }

    private JSONObject parseJsonSafely(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            return new JSONObject(raw);
        } catch (Exception ignored) {
            return null;
        }
    }

    private boolean isSuccessResponse(int httpCode, JSONObject json) {
        if (httpCode < 200 || httpCode >= 300) return false;
        if (json == null) return true;
        if (json.has("success")) return json.optBoolean("success", false);
        if (json.has("valid")) return json.optBoolean("valid", false);
        if (json.has("verified")) return json.optBoolean("verified", false);
        return true;
    }

    private String deriveNameFromEmail(@NonNull String email) {
        int atIndex = email.indexOf('@');
        String prefix = atIndex > 0 ? email.substring(0, atIndex) : email;
        if (prefix.isEmpty()) return "Owner";
        return Character.toUpperCase(prefix.charAt(0)) + prefix.substring(1);
    }

    @SuppressWarnings("unchecked")
    private List<VehicleAccessItem> parseVehicles(@NonNull DocumentSnapshot doc) {
        List<VehicleAccessItem> items = new ArrayList<>();
        Object rawVehicles = doc.get("vehicles");
        if (!(rawVehicles instanceof List<?>)) return items;

        for (Object entry : (List<?>) rawVehicles) {
            if (!(entry instanceof Map<?, ?>)) continue;
            Map<String, Object> map = (Map<String, Object>) entry;
            String vehicleId = asString(map.get("vehicleId"));
            String vehicleName = asString(map.get("vehicleName"));
            String subtitle = asString(map.get("subtitle"));
            String rawStatus = asString(map.get("status"));

            if (vehicleId.isEmpty() && vehicleName.isEmpty()) continue;

            items.add(new VehicleAccessItem(
                    vehicleId,
                    vehicleName.isEmpty() ? vehicleId : vehicleName,
                    subtitle,
                    parseStatus(rawStatus)
            ));
        }
        return items;
    }

    private AccessStatus parseStatus(@NonNull String rawStatus) {
        if (rawStatus.isEmpty()) return AccessStatus.OWNER;
        try {
            return AccessStatus.valueOf(rawStatus.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return AccessStatus.REVOKED;
        }
    }

    private String asString(Object value) {
        return value != null ? String.valueOf(value).trim() : "";
    }

    private String safeErrorMessage(@NonNull Exception e) {
        return e.getMessage() != null ? e.getMessage() : "Unknown error";
    }

    private static class HttpResponse {
        final int code;
        final String body;

        HttpResponse(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }
}