package in.kvapps.wirelessstart.wear;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import in.kvapps.wirelessstart.shared.constant.Constants;
import in.kvapps.wirelessstart.shared.model.ActionResultPayload;
import in.kvapps.wirelessstart.shared.model.VehicleNearbyPayload;
import in.kvapps.wirelessstart.wear.pubsub.NearbyVehicleEventBus;
import in.kvapps.wirelessstart.wear.util.ActionUtil;
import in.kvapps.wirelessstart.wear.util.PulsingGlowView;

public class NearbyVehicleActivity extends Activity {

    private static final long AUTO_FINISH_TIMEOUT_MS = 10000L;
    private static final long DISCONNECT_TIMEOUT_MS = 5000L;
    private static final long PRE_ANIMATION_START_DELAY_MS = 220L;
    private static final long POST_FADE_FINISH_DELAY_MS = 110L;

    @Nullable
    private PulsingGlowView pulsingGlowView;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    @Nullable
    private Runnable finishRunnable;
    @Nullable
    private Runnable startPulseRunnable;
    @Nullable
    private Runnable finishAfterFadeRunnable;

    private boolean isFinished = false;
    private boolean isEnteredNearby = false;
    @NonNull
    private String vehicleName = "";
    @NonNull
    private String commandLabel = "";
    @Nullable
    private String currentVehicleMac = null;

    private final NearbyVehicleEventBus.NearbyVehicleCallbackListener nearbyListener =
            new NearbyVehicleEventBus.NearbyVehicleCallbackListener() {
                @Override
                public void onStopPulseEffect(@NonNull ActionResultPayload payload) {
                    handleActionResponse(payload);
                }

                @Override
                public void onEnteredNearby(@NonNull VehicleNearbyPayload payload) {
                    handleEnteredNearby(payload);
                }

                @Override
                public void onDisconnect(@NonNull VehicleNearbyPayload payload) {
                    handleDisconnected(payload);
                }
            };

    // --- Lifecycle ---

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_proximity_start);

        pulsingGlowView = findViewById(R.id.pulsingGlowView);
        finishRunnable = () -> finishWithFadeOut(false);

        Intent intent = getIntent();
        applyIntent(intent);
        scheduleAutoFinish(resolveTimeoutMs(intent));
    }

    @Override
    protected void onNewIntent(@Nullable Intent intent) {
        super.onNewIntent(intent);
        if (intent == null) {
            return;
        }
        cancelPendingCallbacks();
        setKeepScreenOn(false);
        setIntent(intent);
        isFinished = false;
        isEnteredNearby = false;

        if (pulsingGlowView != null && pulsingGlowView.getGlowState() == PulsingGlowView.GlowState.IDLE) {
            pulsingGlowView.resetForNewIntent();
        }

        applyIntent(intent);
        scheduleAutoFinish(resolveTimeoutMs(intent));
    }

    @Override
    protected void onResume() {
        super.onResume();
        NearbyVehicleEventBus.setListener(nearbyListener);
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Keep listener active across overlapping animation transitions.
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            finishWithFadeOut(false);
            return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        NearbyVehicleEventBus.setListener(null);
        cancelPendingCallbacks();
        setKeepScreenOn(false);
        finishRunnable = null;
        mainHandler.removeCallbacksAndMessages(null);
    }

    // --- Intent & State Setup ---

    private void applyIntent(@Nullable Intent intent) {
        vehicleName = extractTrimmedOrEmpty(intent, PhoneMessageListenerService.EXTRA_VEHICLE_NAME);
        currentVehicleMac = extractTrimmedOrNull(intent, PhoneMessageListenerService.EXTRA_VEHICLE_MAC);
        commandLabel = "";
        boolean disconnectOnly = isDisconnectOnly(intent);

        if (pulsingGlowView != null) {
            pulsingGlowView.setPerimeterText(vehicleName);
            pulsingGlowView.setCommandPerimeterText(commandLabel);
        }

        if (disconnectOnly) {
            isEnteredNearby = false;
            setKeepScreenOn(false);
            if (pulsingGlowView != null) {
                pulsingGlowView.setDisconnectColors();
            }
            return;
        }

        setKeepScreenOn(true);

        if (isManualTrigger(intent)) {
            ActionUtil.transmitActionToPhone(this, Constants.FLIP_FLOP_PATH, "", currentVehicleMac);
        }

        if (pulsingGlowView != null && pulsingGlowView.getGlowState() == PulsingGlowView.GlowState.SUCCESS_HOLD) {
            pulsingGlowView.startPulsing();
        } else {
            scheduleStartPulse();
        }
    }

    private boolean isDisconnectOnly(@Nullable Intent intent) {
        return intent != null
                && intent.getBooleanExtra(PhoneMessageListenerService.EXTRA_DISCONNECT_ONLY, false);
    }

    private boolean isManualTrigger(@Nullable Intent intent) {
        if (intent == null) {
            return false;
        }
        // Hardware double-tap launches omit service extras, so default to true.
        if (!intent.hasExtra(PhoneMessageListenerService.EXTRA_MANUAL_TRIGGER)) {
            return true;
        }
        return intent.getBooleanExtra(PhoneMessageListenerService.EXTRA_MANUAL_TRIGGER, false);
    }

    // --- Vehicle Event Handlers ---

    private void handleActionResponse(@NonNull ActionResultPayload payload) {
        if (isFinished) {
            return;
        }

        if (pulsingGlowView != null) {
            String displayName = resolveDisplayName(payload.vehicleName());
            String parsedCommand = extractCommandLabel(payload.command());
            pulsingGlowView.setPerimeterText(displayName);
            pulsingGlowView.setCommandPerimeterText(parsedCommand);
        }

        finishWithFadeOut(resolveActionSuccess(payload.status()));
    }

    private void handleEnteredNearby(@NonNull VehicleNearbyPayload payload) {
        if (isFinished) {
            return;
        }
        isEnteredNearby = true;
        setKeepScreenOn(true);
        if (pulsingGlowView != null) {
            pulsingGlowView.setNearbyColors();
        }
        scheduleAutoFinish(AUTO_FINISH_TIMEOUT_MS);
    }

    private void handleDisconnected(@NonNull VehicleNearbyPayload payload) {
        if (isFinished) {
            return;
        }
        isEnteredNearby = false;
        if (pulsingGlowView != null) {
            pulsingGlowView.setDisconnectColors();
        }
        scheduleAutoFinish(DISCONNECT_TIMEOUT_MS);
    }

    // --- Finish & Timer Helpers ---

    private long resolveTimeoutMs(@Nullable Intent intent) {
        return isDisconnectOnly(intent) ? DISCONNECT_TIMEOUT_MS : AUTO_FINISH_TIMEOUT_MS;
    }

    private void scheduleStartPulse() {
        cancelStartPulse();
        if (pulsingGlowView == null) {
            return;
        }
        startPulseRunnable = () -> {
            if (!isFinishing() && !isDestroyed() && !isFinished && pulsingGlowView != null) {
                pulsingGlowView.startPulsing();
            }
        };
        mainHandler.postDelayed(startPulseRunnable, PRE_ANIMATION_START_DELAY_MS);
    }

    private void cancelStartPulse() {
        if (startPulseRunnable != null) {
            mainHandler.removeCallbacks(startPulseRunnable);
            startPulseRunnable = null;
        }
    }

    private void scheduleAutoFinish(long timeoutMs) {
        cancelAutoFinish();
        if (finishRunnable != null) {
            mainHandler.postDelayed(finishRunnable, timeoutMs);
        }
    }

    private void cancelAutoFinish() {
        if (finishRunnable != null) {
            mainHandler.removeCallbacks(finishRunnable);
        }
    }

    private void cancelFinishAfterFade() {
        if (finishAfterFadeRunnable != null) {
            mainHandler.removeCallbacks(finishAfterFadeRunnable);
            finishAfterFadeRunnable = null;
        }
    }

    private void cancelPendingCallbacks() {
        cancelAutoFinish();
        cancelStartPulse();
        cancelFinishAfterFade();
    }

    private void finishWithFadeOut(boolean isSuccess) {
        if (isFinished) {
            return;
        }
        isFinished = true;
        cancelStartPulse();
        cancelAutoFinish();
        cancelFinishAfterFade();
        setKeepScreenOn(false);

        if (pulsingGlowView != null) {
            pulsingGlowView.startFadeOut(
                    isSuccess,
                    () -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        finishAfterFadeRunnable = () -> {
                            finishAfterFadeRunnable = null;
                            if (!isFinishing() && !isDestroyed() && isFinished) {
                                finish();
                            }
                        };
                        mainHandler.postDelayed(finishAfterFadeRunnable, POST_FADE_FINISH_DELAY_MS);
                    }
            );
        } else {
            finish();
        }
    }

    // --- Formatting Helpers ---

    private boolean resolveActionSuccess(@NonNull String status) {
        return Constants.COMMAND_SUCCESS.equals(status);
    }

    @NonNull
    private String resolveDisplayName(@Nullable String candidateName) {
        if (!TextUtils.isEmpty(candidateName) && !candidateName.trim().isEmpty()) {
            return candidateName.trim();
        }
        return vehicleName;
    }

    @NonNull
    private String extractCommandLabel(@Nullable String command) {
        if (command == null) {
            return "";
        }
        String trimmed = command.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        int colonIndex = trimmed.indexOf(':');
        String prefix = colonIndex >= 0 ? trimmed.substring(0, colonIndex) : trimmed;
        return prefix.trim();
    }

    @Nullable
    private String extractTrimmedOrNull(@Nullable Intent intent, @NonNull String key) {
        if (intent == null) {
            return null;
        }
        String value = intent.getStringExtra(key);
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        return value.trim();
    }

    @NonNull
    private String extractTrimmedOrEmpty(@Nullable Intent intent, @NonNull String key) {
        String value = extractTrimmedOrNull(intent, key);
        return value != null ? value : "";
    }

    // This ensures that the watch doesn't go into AmbientMode while the PulsingGlow Animation is running.
    // Else the FadeOut animation never happens; and showing the OS level activity switch animation (slide-right)
    private void setKeepScreenOn(boolean keepOn) {
        if (keepOn) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }
}