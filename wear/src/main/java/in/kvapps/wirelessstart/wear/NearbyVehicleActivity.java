package in.kvapps.wirelessstart.wear;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.MotionEvent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import in.kvapps.wirelessstart.shared.constant.Constants;
import in.kvapps.wirelessstart.shared.constant.VehicleSettingConstants;
import in.kvapps.wirelessstart.shared.enums.VehicleNearbyEvent;
import in.kvapps.wirelessstart.shared.model.ActionResultPayload;
import in.kvapps.wirelessstart.shared.model.VehicleNearbyPayload;
import in.kvapps.wirelessstart.wear.pubsub.NearbyVehicleEventBus;
import in.kvapps.wirelessstart.wear.util.ActionUtil;
import in.kvapps.wirelessstart.wear.util.PulsingGlowView;

public class NearbyVehicleActivity extends Activity {

    private static final long EVENT_DISPLAY_DURATION_MS = 4000L;
    private static final long MANUAL_ACTION_TIMEOUT_MS = 5200L;
    private static final long PRE_ANIMATION_START_DELAY_MS = 220L;
    private static final long POST_FADE_FINISH_DELAY_MS = 110L;
    private static final long TIMEOUT_COLOR_DELAY_MS = 4200L;

    private enum PendingPulseMode {
        INITIAL,
        NEARBY,
        DISCONNECT
    }

    @Nullable
    private PulsingGlowView pulsingGlowView;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    @Nullable
    private Runnable finishRunnable;
    @Nullable
    private Runnable startPulseRunnable;
    @Nullable
    private Runnable finishAfterFadeRunnable;
    @Nullable
    private Runnable timeoutColorRunnable;

    private boolean isFinished = false;
    private boolean isEnteredNearby = false;
    @NonNull
    private PendingPulseMode pendingPulseMode = PendingPulseMode.INITIAL;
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
                public void onConnected(@NonNull VehicleNearbyPayload payload) {
                    handleConnected(payload);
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
    }

    @Override
    protected void onNewIntent(@Nullable Intent intent) {
        super.onNewIntent(intent);
        if (intent == null) {
            return;
        }
        cancelPendingCallbacks();
        setIntent(intent);
        isFinished = false;
        isEnteredNearby = false;

        if (pulsingGlowView != null) {
            pulsingGlowView.resetForNewIntent();
        }

        applyIntent(intent);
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
        NearbyVehicleEventBus.setListener(null);
        cancelPendingCallbacks();
        finishRunnable = null;
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // --- Intent & State Setup ---

    private void applyIntent(@Nullable Intent intent) {
        cancelPendingCallbacks();
        isFinished = false;

        currentVehicleMac = extractTrimmedOrNull(intent, PhoneMessageListenerService.EXTRA_VEHICLE_MAC);
        vehicleName = getVehicleNameForAnimation(currentVehicleMac);
        vehicleName = getVehicleNameForAnimation(currentVehicleMac);
        commandLabel = "";

        if (pulsingGlowView != null) {
            pulsingGlowView.setPerimeterText(vehicleName);
            pulsingGlowView.setCommandPerimeterText(commandLabel);
        }

        String nearbyEventName = extractTrimmedOrEmpty(intent, PhoneMessageListenerService.EXTRA_NEARBY_EVENT);
        boolean manualTrigger = isManualTrigger(intent);

        if (VehicleNearbyEvent.DISCONNECT.name().equals(nearbyEventName)) {
            isEnteredNearby = false;
            pendingPulseMode = PendingPulseMode.DISCONNECT;
            scheduleStartPulse();
            scheduleAutoFinish(EVENT_DISPLAY_DURATION_MS, /* applyTimeoutColor= */ false);
            return;
        }

        if (VehicleNearbyEvent.ENTERED_NEARBY.name().equals(nearbyEventName)) {
            isEnteredNearby = true;
            pendingPulseMode = PendingPulseMode.NEARBY;
            scheduleStartPulse();
            scheduleAutoFinish(EVENT_DISPLAY_DURATION_MS, /* applyTimeoutColor= */ false);
            return;
        }

        if (VehicleNearbyEvent.READY.name().equals(nearbyEventName)) {
            isEnteredNearby = false;
            pendingPulseMode = PendingPulseMode.INITIAL;
            scheduleStartPulse();
            scheduleAutoFinish(EVENT_DISPLAY_DURATION_MS, /* applyTimeoutColor= */ false);
            return;
        }

        // Trigger 1: Double tap on Watch 7 home button (manual trigger -> transmits action to phone)
        if (manualTrigger) {
            ActionUtil.transmitActionToPhone(this, Constants.FLIP_FLOP_PATH, "", currentVehicleMac);
        }

        pendingPulseMode = PendingPulseMode.INITIAL;
        scheduleStartPulse();
        scheduleAutoFinish(MANUAL_ACTION_TIMEOUT_MS, /* applyTimeoutColor= */ true);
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

    private void handleConnected(@NonNull VehicleNearbyPayload payload) {
        if (isFinished) {
            return;
        }
        isEnteredNearby = false;
        pendingPulseMode = PendingPulseMode.INITIAL;
        updateVehicleNameIfPresent(payload.getVehicleMac());
        scheduleStartPulse();
        scheduleAutoFinish(EVENT_DISPLAY_DURATION_MS, /* applyTimeoutColor= */ false);
    }

    private void handleEnteredNearby(@NonNull VehicleNearbyPayload payload) {
        if (isFinished) {
            return;
        }
        isEnteredNearby = true;
        pendingPulseMode = PendingPulseMode.NEARBY;
        updateVehicleNameIfPresent(payload.getVehicleMac());
        scheduleStartPulse();
        scheduleAutoFinish(EVENT_DISPLAY_DURATION_MS, /* applyTimeoutColor= */ false);
    }

    private void handleDisconnected(@NonNull VehicleNearbyPayload payload) {
        if (isFinished) {
            return;
        }
        isEnteredNearby = false;
        pendingPulseMode = PendingPulseMode.DISCONNECT;
        updateVehicleNameIfPresent(payload.getVehicleMac());
        scheduleStartPulse();
        scheduleAutoFinish(EVENT_DISPLAY_DURATION_MS, /* applyTimeoutColor= */ false);
    }

    private void updateVehicleNameIfPresent(@Nullable String candidateMac) {
        if (!TextUtils.isEmpty(candidateMac) && !candidateMac.trim().isEmpty()) {
            var candidateName = getVehicleNameForAnimation(candidateMac);
            vehicleName = candidateName.trim();
            if (pulsingGlowView != null) {
                pulsingGlowView.setPerimeterText(vehicleName);
            }
        }
    }

    // --- Finish & Timer Helpers ---

    private void scheduleStartPulse() {
        cancelStartPulse();
        if (pulsingGlowView == null) {
            return;
        }
        final PendingPulseMode modeToStart = pendingPulseMode;
        startPulseRunnable = () -> {
            if (!isFinishing() && !isDestroyed() && !isFinished && pulsingGlowView != null) {
                switch (modeToStart) {
                    case DISCONNECT:
                        pulsingGlowView.setDisconnectColors();
                        break;
                    case NEARBY:
                        pulsingGlowView.setNearbyColors();
                        break;
                    case INITIAL:
                    default:
                        pulsingGlowView.startPulsing();
                        break;
                }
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

    private void scheduleAutoFinish(long timeoutMs, boolean applyTimeoutColor) {
        cancelAutoFinish();
        if (applyTimeoutColor && pulsingGlowView != null && timeoutMs > TIMEOUT_COLOR_DELAY_MS) {
            timeoutColorRunnable = () -> {
                timeoutColorRunnable = null;
                if (!isFinishing() && !isDestroyed() && !isFinished && pulsingGlowView != null) {
                    pulsingGlowView.applyTimeoutColors();
                }
            };
            mainHandler.postDelayed(timeoutColorRunnable, TIMEOUT_COLOR_DELAY_MS);
        }
        if (finishRunnable != null) {
            mainHandler.postDelayed(finishRunnable, timeoutMs);
        }
    }

    private void cancelAutoFinish() {
        if (timeoutColorRunnable != null) {
            mainHandler.removeCallbacks(timeoutColorRunnable);
            timeoutColorRunnable = null;
        }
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

        if (pulsingGlowView != null) {
            pulsingGlowView.startFadeOut(
                    isSuccess,
                    () -> {
                        if (isFinishing() || isDestroyed() || !isFinished) {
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

    // For animation, keeping empty string instead of Vehicle001 (Default Name)
    private String getVehicleNameForAnimation(@Nullable String vehicleMac) {
        if (vehicleMac == null) {
            return "";
        }

        var vehicleNameFromPrefs = WearVehicleConnectionManager.getInstance(this)
                .getStoredVehicleName(vehicleMac);
        return vehicleNameFromPrefs.equals(VehicleSettingConstants.DEFAULT_VEHICLE_NAME) ? "" : vehicleNameFromPrefs;
    }
}