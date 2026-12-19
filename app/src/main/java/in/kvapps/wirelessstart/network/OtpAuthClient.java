package in.kvapps.wirelessstart.network;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.TaskCompletionSource;

import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.inject.Inject;
import javax.inject.Singleton;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

@Singleton
public class OtpAuthClient {

    public static final String SEND_OTP_URL = "https://sendotp-k5dqedb3pq-uc.a.run.app";
    public static final String VERIFY_OTP_URL = "https://verifyotp-k5dqedb3pq-uc.a.run.app";

    private static final MediaType JSON_MEDIA_TYPE = MediaType.get("application/json; charset=utf-8");

    private final OkHttpClient httpClient;
    private final Object executorLock = new Object();
    private ExecutorService jsonExecutor;

    public record VerifyOtpResult(boolean verified, @NonNull String customToken, @NonNull String message) {
    }

    @Inject
    public OtpAuthClient(@NonNull OkHttpClient sharedHttpClient) {
        this.httpClient = sharedHttpClient;
        this.jsonExecutor = Executors.newCachedThreadPool();
    }

    public Task<Void> sendOtpTask(@NonNull String normalizedEmail) {
        TaskCompletionSource<Void> tcs = new TaskCompletionSource<>();
        executeOnJsonThread(() -> {
            try {
                JSONObject payload = new JSONObject()
                        .put("email", normalizedEmail)
                        .put("app", "wireless-start");

                Request request = new Request.Builder()
                        .url(SEND_OTP_URL)
                        .post(RequestBody.create(payload.toString(), JSON_MEDIA_TYPE))
                        .header("Accept", "application/json")
                        .build();

                httpClient.newCall(request).enqueue(new Callback() {
                    @Override
                    public void onFailure(@NonNull Call call, @NonNull IOException e) {
                        tcs.trySetException(new IOException("Network error sending code: " + safeErrorMessage(e), e));
                    }

                    @Override
                    public void onResponse(@NonNull Call call, @NonNull Response response) {
                        executeOnJsonThread(() -> handleSendOtpResponse(response, tcs));
                    }
                });
            } catch (Exception e) {
                tcs.trySetException(new IOException("Network error sending code: " + safeErrorMessage(e), e));
            }
        });
        return tcs.getTask();
    }

    public Task<VerifyOtpResult> verifyOtpTask(@NonNull String normalizedEmail, @NonNull String otpCode) {
        TaskCompletionSource<VerifyOtpResult> tcs = new TaskCompletionSource<>();
        executeOnJsonThread(() -> {
            try {
                JSONObject payload = new JSONObject()
                        .put("email", normalizedEmail)
                        .put("otp", otpCode)
                        .put("code", otpCode);

                Request request = new Request.Builder()
                        .url(VERIFY_OTP_URL)
                        .post(RequestBody.create(payload.toString(), JSON_MEDIA_TYPE))
                        .header("Accept", "application/json")
                        .build();

                httpClient.newCall(request).enqueue(new Callback() {
                    @Override
                    public void onFailure(@NonNull Call call, @NonNull IOException e) {
                        tcs.trySetException(new IOException("Network error verifying code: " + safeErrorMessage(e), e));
                    }

                    @Override
                    public void onResponse(@NonNull Call call, @NonNull Response response) {
                        executeOnJsonThread(() -> handleVerifyOtpResponse(response, tcs));
                    }
                });
            } catch (Exception e) {
                tcs.trySetException(new IOException("Network error verifying code: " + safeErrorMessage(e), e));
            }
        });
        return tcs.getTask();
    }

    public void shutdown() {
        synchronized (executorLock) {
            if (!jsonExecutor.isShutdown()) {
                jsonExecutor.shutdownNow();
            }
        }
    }

    private void executeOnJsonThread(@NonNull Runnable task) {
        synchronized (executorLock) {
            if (jsonExecutor.isShutdown() || jsonExecutor.isTerminated()) {
                jsonExecutor = Executors.newCachedThreadPool();
            }
            jsonExecutor.execute(task);
        }
    }

    private void handleSendOtpResponse(@NonNull Response response, @NonNull TaskCompletionSource<Void> tcs) {
        try (Response closable = response; ResponseBody body = closable.body()) {
            String rawBody = body != null ? body.string() : "";
            JSONObject json = parseJsonSafely(rawBody);
            boolean ok = isSuccessResponse(closable.code(), json);
            if (ok) {
                tcs.trySetResult(null);
            } else {
                String message = json != null ? json.optString("message", "") : "";
                tcs.trySetException(new IOException(!message.isEmpty()
                        ? message
                        : "Failed to send OTP (HTTP " + closable.code() + ")"));
            }
        } catch (Exception e) {
            tcs.trySetException(new IOException("Network error sending code: " + safeErrorMessage(e), e));
        }
    }

    private void handleVerifyOtpResponse(@NonNull Response response,
                                         @NonNull TaskCompletionSource<VerifyOtpResult> tcs) {
        try (Response closable = response; ResponseBody body = closable.body()) {
            String rawBody = body != null ? body.string() : "";
            JSONObject json = parseJsonSafely(rawBody);
            boolean verified = isSuccessResponse(closable.code(), json);
            String message = json != null ? json.optString("message", "") : "";
            String customToken = extractCustomToken(json);
            tcs.trySetResult(new VerifyOtpResult(verified, customToken, message));
        } catch (Exception e) {
            tcs.trySetException(new IOException("Network error verifying code: " + safeErrorMessage(e), e));
        }
    }

    private String extractCustomToken(@Nullable JSONObject json) {
        if (json == null) return "";
        String token = json.optString("token", "").trim();
        if (!token.isEmpty()) return token;
        return json.optString("customToken", "").trim();
    }

    @Nullable
    private JSONObject parseJsonSafely(@Nullable String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            return new JSONObject(raw);
        } catch (Exception ignored) {
            return null;
        }
    }

    private boolean isSuccessResponse(int httpCode, @Nullable JSONObject json) {
        if (httpCode < 200 || httpCode >= 300) return false;
        if (json == null) return true;
        if (json.has("success")) return json.optBoolean("success", false);
        if (json.has("valid")) return json.optBoolean("valid", false);
        if (json.has("verified")) return json.optBoolean("verified", false);
        return true;
    }

    private String safeErrorMessage(@NonNull Exception e) {
        return e.getMessage() != null ? e.getMessage() : "Unknown error";
    }
}