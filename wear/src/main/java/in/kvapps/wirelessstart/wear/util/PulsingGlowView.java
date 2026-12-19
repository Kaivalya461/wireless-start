package in.kvapps.wirelessstart.wear.util;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import in.kvapps.wirelessstart.wear.R;

public class PulsingGlowView extends View {

    private static final String TAG = "PulsingGlowView";
    private static final long SUCCESS_HOLD_MS = 4000L;
    private static final long SUCCESS_HANDOFF_MS = 300L;
    private static final long PRIMARY_REVEAL_DURATION_MS = 1100L;
    private static final long COMMAND_REVEAL_DURATION_MS = 1100L;
    public enum GlowState {IDLE,FADING_IN,PULSING,SUCCESS_HOLD,FADING_OUT}
    private final Paint outerGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textOutlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF ringRect = new RectF();
    private final RectF textArcRect = new RectF();
    private final Path textPath = new Path();
    private final Path commandTextPath = new Path();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @NonNull
    private GlowState state = GlowState.IDLE;
    @Nullable
    private String perimeterText = "";
    @Nullable
    private String commandPerimeterText = "";
    @Nullable
    private ValueAnimator activeAnimator, primaryRevealAnimator, commandRevealAnimator;
    @Nullable
    private Runnable pendingFadeOutRunnable;

    // 0f = hidden, 1f = fully revealed
    private float primaryRevealProgress = 0f;
    private float commandRevealProgress = 0f;
    private int transitionGeneration = 0;
    private int initialCoreColor, initialGlowColor, currentCoreColor, currentGlowColor, coreColorSuccess, glowColorSuccess;
    private int enteredNearbyCoreColor, enteredNearbyGlowColor, disconnectCoreColor, disconnectGlowColor;
    private float currentShadowRadiusPx, minPulseShadowPx, maxShadowRadiusPx, pulseShadowRangePx, textInsetPx, textGapPaddingPx;
    private float currentAlphaFactor = 0f;
    private float currentTextAlphaFactor = 0f;

    public PulsingGlowView(@NonNull Context context) {
        super(context);
        init(context);
    }

    public PulsingGlowView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public PulsingGlowView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        // Required for Paint.setShadowLayer() on Android Views
        setLayerType(LAYER_TYPE_SOFTWARE, null);

        initialCoreColor = ContextCompat.getColor(context, R.color.pulse_core_color);
        initialGlowColor = ContextCompat.getColor(context, R.color.pulse_glow_color);
        currentCoreColor = initialCoreColor;
        currentGlowColor = initialGlowColor;
        coreColorSuccess = ContextCompat.getColor(context, R.color.success_core_color);
        glowColorSuccess = ContextCompat.getColor(context, R.color.success_glow_color);
        enteredNearbyCoreColor = ContextCompat.getColor(context, R.color.entered_nearby_core_color);
        enteredNearbyGlowColor = ContextCompat.getColor(context, R.color.entered_nearby_glow_color);
        disconnectCoreColor = ContextCompat.getColor(context, R.color.disconnect_core_color);
        disconnectGlowColor = ContextCompat.getColor(context, R.color.disconnect_glow_color);

        float outerStrokePx = dp(7f);
        float coreStrokePx = dp(2.5f);
        float textSizeSp = sp(21f);

        textInsetPx = dp(4f);
        textGapPaddingPx = dp(12f);
        minPulseShadowPx = dp(3f);
        pulseShadowRangePx = dp(4f);
        maxShadowRadiusPx = dp(7f);
        currentShadowRadiusPx = dp(5f);

        outerGlowPaint.setStyle(Paint.Style.STROKE);
        outerGlowPaint.setStrokeWidth(outerStrokePx);
        outerGlowPaint.setStrokeCap(Paint.Cap.ROUND);
        outerGlowPaint.setColor(Color.TRANSPARENT);

        corePaint.setStyle(Paint.Style.STROKE);
        corePaint.setStrokeWidth(coreStrokePx);
        corePaint.setStrokeCap(Paint.Cap.ROUND);

        textPaint.setTypeface(android.graphics.Typeface.create(
                android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD
        ));
        textPaint.setTextSize(textSizeSp);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setLetterSpacing(0.12f);

        // Pill
        textOutlinePaint.setStyle(Paint.Style.STROKE);
        textOutlinePaint.setStrokeWidth(dp(4f));
        textOutlinePaint.setStrokeJoin(Paint.Join.ROUND);
        textOutlinePaint.setStrokeCap(Paint.Cap.ROUND);
        textOutlinePaint.setTypeface(android.graphics.Typeface.create(
                android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD
        ));
        textOutlinePaint.setTextSize(textSizeSp);
        textOutlinePaint.setTextAlign(Paint.Align.CENTER);
        textOutlinePaint.setLetterSpacing(0.12f);

        updatePaints(0f);
    }

    @NonNull
    public GlowState getGlowState() {
        return state;
    }

    private boolean isActiveGlowState() {
        return state == GlowState.FADING_IN
                || state == GlowState.PULSING
                || state == GlowState.SUCCESS_HOLD;
    }

    private float dp(float value) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()
        );
    }

    private float sp(float value) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, value, getResources().getDisplayMetrics()
        );
    }

    private float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private int beginTransition(@NonNull GlowState nextState) {
        state = nextState;
        return ++transitionGeneration;
    }

    private boolean isCurrentTransition(int generation) {
        return generation == transitionGeneration;
    }

    private void updatePaints(float alphaFactor) {
        currentAlphaFactor = clamp01(alphaFactor);

        int coreAlpha = Math.round(Color.alpha(currentCoreColor) * currentAlphaFactor);
        int glowAlpha = Math.round(Color.alpha(currentGlowColor) * currentAlphaFactor * 0.75f);

        int activeCore = ColorUtils.setAlphaComponent(currentCoreColor, coreAlpha);
        int activeGlow = ColorUtils.setAlphaComponent(currentGlowColor, glowAlpha);

        float clampedShadow = Math.min(currentShadowRadiusPx, maxShadowRadiusPx);

        outerGlowPaint.setShadowLayer(clampedShadow * 1.15f, 0f, 0f, activeGlow);

        corePaint.setColor(activeCore);
        corePaint.setShadowLayer(clampedShadow * 0.45f, 0f, 0f, activeGlow);

        float steadyTextAlpha = clamp01(isActiveGlowState()
                ? Math.max(currentTextAlphaFactor, currentAlphaFactor)
                : currentTextAlphaFactor);
        int textAlpha = Math.round(255f * steadyTextAlpha);
        textPaint.setColor(ColorUtils.setAlphaComponent(initialCoreColor, textAlpha));
        textPaint.setShadowLayer(
                dp(2f),
                0f,
                0f,
                ColorUtils.setAlphaComponent(currentGlowColor, Math.round(140f * steadyTextAlpha))
        );

        int outlineAlpha = Math.round(220f * steadyTextAlpha);
        textOutlinePaint.setColor(ColorUtils.setAlphaComponent(Color.BLACK, outlineAlpha));
        textOutlinePaint.setTextSize(textPaint.getTextSize());
        textOutlinePaint.setLetterSpacing(textPaint.getLetterSpacing());
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);

        float cx = w / 2f;
        float cy = h / 2f;
        float edgeMargin = Math.max(dp(1.5f), corePaint.getStrokeWidth() / 2f);
        float radius = Math.max(0f, (Math.min(w, h) / 2f) - edgeMargin);

        ringRect.set(cx - radius, cy - radius, cx + radius, cy + radius);
        updateTextPath();
    }

    private void updateTextPath() {
        textPath.reset();
        commandTextPath.reset();
        if (ringRect.isEmpty()) {
            return;
        }

        textArcRect.set(
                ringRect.left + textInsetPx,
                ringRect.top + textInsetPx,
                ringRect.right - textInsetPx,
                ringRect.bottom - textInsetPx
        );

        if (!TextUtils.isEmpty(perimeterText)) {
            // Upper perimeter text (around 2 o'clock / 330°)
            textPath.addArc(textArcRect, 390f, -120f);
        }

        if (!TextUtils.isEmpty(commandPerimeterText)) {
            // Lower-left perimeter text centered around 8 o'clock (150°)
            commandTextPath.addArc(textArcRect, 210f, -120f);
        }

        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        if ((state == GlowState.IDLE && currentAlphaFactor <= 0f && currentTextAlphaFactor <= 0f)
                || ringRect.isEmpty()) {
            return;
        }

        boolean hasPrimaryText = !TextUtils.isEmpty(perimeterText) && !textArcRect.isEmpty();
        boolean hasCommandText = !TextUtils.isEmpty(commandPerimeterText) && !textArcRect.isEmpty();

        if (!hasPrimaryText && !hasCommandText) {
            canvas.drawArc(ringRect, 0f, 360f, false, outerGlowPaint);
            canvas.drawArc(ringRect, 0f, 360f, false, corePaint);
            return;
        }

        float gapStart1 = 0f, gapEnd1 = 0f;
        boolean hasGap1 = false;
        String displayPrimary = null;

        if (hasPrimaryText) {
            displayPrimary = ellipsizeForPath(perimeterText, textPath);
            if (!TextUtils.isEmpty(displayPrimary)) {
                float halfDeg1 = computeGapHalfAngleDeg(displayPrimary);
                float center1 = 330f; // 2 o'clock
                gapStart1 = normalizeDeg(center1 - halfDeg1);
                gapEnd1 = normalizeDeg(center1 + halfDeg1);
                hasGap1 = true;
            }
        }

        float gapStart2 = 0f, gapEnd2 = 0f;
        boolean hasGap2 = false;
        String displayCommand = null;

        if (hasCommandText) {
            displayCommand = ellipsizeForPath(commandPerimeterText, commandTextPath);
            if (!TextUtils.isEmpty(displayCommand)) {
                float halfDeg2 = computeGapHalfAngleDeg(displayCommand);
                float center2 = 150f; // 8 o'clock
                gapStart2 = normalizeDeg(center2 - halfDeg2);
                gapEnd2 = normalizeDeg(center2 + halfDeg2);
                hasGap2 = true;
            }
        }

        drawRingExcludingGaps(canvas, hasGap1, gapStart1, gapEnd1, hasGap2, gapStart2, gapEnd2);

        if (!TextUtils.isEmpty(displayPrimary) && primaryRevealProgress > 0f) {
            drawScrollRevealedTextOnPath(
                    canvas,
                    displayPrimary,
                    textPath,
                    clamp01(primaryRevealProgress)
            );
        }
        if (!TextUtils.isEmpty(displayCommand) && commandRevealProgress > 0f) {
            drawScrollRevealedTextOnPath(
                    canvas,
                    displayCommand,
                    commandTextPath,
                    clamp01(commandRevealProgress)
            );
        }
    }

    /**
     * Reveals text along the path using a scroll offset into view
     * as revealProgress animates from 0f to 1f.
     */
    private void drawScrollRevealedTextOnPath(@NonNull Canvas canvas,
                                              @NonNull String text,
                                              @NonNull Path path,
                                              float revealProgress) {
        if (path.isEmpty()) return;

        // Scroll offset slides the text smoothly from off-arc (dp(18f)) into position (0f)
        // while also expanding a clip around the active arc region.
        float scrollOffsetPx = (1f - revealProgress) * dp(18f);

        PathMeasure measure = new PathMeasure(path, false);
        float length = measure.getLength();
        if (length <= 0f) return;

        // Compute bounding box of the revealed portion of the arc
        Path activeSegment = new Path();
        measure.getSegment(0f, length * Math.max(0.15f, revealProgress), activeSegment, true);
        RectF bounds = new RectF();
        activeSegment.computeBounds(bounds, true);
        float pad = dp(24f);
        bounds.inset(-pad, -pad);

        canvas.save();
        if (revealProgress < 0.999f) {
            canvas.clipRect(bounds);
        }
        canvas.drawTextOnPath(text, path, 0f, scrollOffsetPx, textOutlinePaint);
        canvas.drawTextOnPath(text, path, 0f, scrollOffsetPx, textPaint);
        canvas.restore();
    }

    @NonNull
    private String ellipsizeForPath(@NonNull String text, @NonNull Path path) {
        PathMeasure measure = new PathMeasure(path, false);
        float maxTextWidth = Math.max(dp(24f), measure.getLength() - (textGapPaddingPx * 2f));
        return TextUtils.ellipsize(text, textPaint, maxTextWidth, TextUtils.TruncateAt.END).toString();
    }

    private float computeGapHalfAngleDeg(@NonNull String displayText) {
        float measuredTextWidth = textPaint.measureText(displayText);
        float textRadius = Math.max(1f, textArcRect.width() / 2f);
        float halfArcSpanRad = ((measuredTextWidth / 2f) + textGapPaddingPx) / textRadius;
        return (float) Math.toDegrees(Math.min((float) (Math.PI * 0.25), halfArcSpanRad));
    }

    private float normalizeDeg(float deg) {
        float r = deg % 360f;
        return r < 0f ? r + 360f : r;
    }

    private void drawRingExcludingGaps(@NonNull Canvas canvas,
                                       boolean hasGap1, float start1, float end1,
                                       boolean hasGap2, float start2, float end2) {
        if (!hasGap1 && !hasGap2) {
            canvas.drawArc(ringRect, 0f, 360f, false, outerGlowPaint);
            canvas.drawArc(ringRect, 0f, 360f, false, corePaint);
            return;
        }

        float[][] gaps = new float[2][2];
        int count = 0;
        if (hasGap1) {
            gaps[count][0] = start1;
            gaps[count][1] = end1;
            count++;
        }
        if (hasGap2) {
            gaps[count][0] = start2;
            gaps[count][1] = end2;
            count++;
        }

        if (count == 1) {
            // Normalize gap span so wrap-around across 360° / 0° (e.g., 295° -> 5°) is handled accurately
            float gapSpan = normalizeDeg(end1 - start1);
            float sweep = Math.max(0f, 360f - gapSpan);
            if (sweep > 0f) {
                canvas.drawArc(ringRect, end1, sweep, false, outerGlowPaint);
                canvas.drawArc(ringRect, end1, sweep, false, corePaint);
            }
            return;
        }

        if (gaps[0][0] > gaps[1][0]) {
            float[] tmp = gaps[0];
            gaps[0] = gaps[1];
            gaps[1] = tmp;
        }

        float seg1Start = gaps[0][1];
        float seg1Sweep = normalizeDeg(gaps[1][0] - seg1Start);

        float seg2Start = gaps[1][1];
        float seg2Sweep = normalizeDeg(gaps[0][0] - seg2Start);

        if (seg1Sweep > 0f) {
            canvas.drawArc(ringRect, seg1Start, seg1Sweep, false, outerGlowPaint);
            canvas.drawArc(ringRect, seg1Start, seg1Sweep, false, corePaint);
        }
        if (seg2Sweep > 0f) {
            canvas.drawArc(ringRect, seg2Start, seg2Sweep, false, outerGlowPaint);
            canvas.drawArc(ringRect, seg2Start, seg2Sweep, false, corePaint);
        }
    }

    public void resetForNewIntent() {
        beginTransition(GlowState.IDLE);
        stopAllAnimations();
        currentCoreColor = initialCoreColor;
        currentGlowColor = initialGlowColor;
        currentShadowRadiusPx = minPulseShadowPx;
        currentAlphaFactor = 0f;
        currentTextAlphaFactor = 0f;
        primaryRevealProgress = 0f;
        commandRevealProgress = 0f;
        updatePaints(0f);
        invalidate();
    }

    public void startPulsing() {
        boolean hasVisibleGlow = isActiveGlowState() || currentAlphaFactor > 0.02f;
        GlowState previousState = state;
        int gen = beginTransition(hasVisibleGlow ? GlowState.PULSING : GlowState.FADING_IN);
        stopGlowAnimationOnly();

        if (!hasVisibleGlow) {
            currentCoreColor = initialCoreColor;
            currentGlowColor = initialGlowColor;
            startFadeInAnimation(gen);
        } else if (previousState == GlowState.SUCCESS_HOLD
                || currentCoreColor != initialCoreColor
                || currentGlowColor != initialGlowColor) {
            animateColorAndPulseHandoff(gen, initialCoreColor, initialGlowColor, SUCCESS_HANDOFF_MS);
        } else {
            startInfinitePulseAnimation(gen);
        }
        ensureTextRevealedIfPresent();
    }

    private void ensureTextRevealedIfPresent() {
        if (!TextUtils.isEmpty(perimeterText) && primaryRevealProgress < 1f) {
            float remaining = 1f - primaryRevealProgress;
            long duration = Math.max(120L, Math.round(PRIMARY_REVEAL_DURATION_MS * remaining));
            animatePrimaryReveal(primaryRevealProgress, 1f, duration, 0L);
        }
        if (!TextUtils.isEmpty(commandPerimeterText) && commandRevealProgress < 1f) {
            float remaining = 1f - commandRevealProgress;
            long duration = Math.max(120L, Math.round(COMMAND_REVEAL_DURATION_MS * remaining));
            animateCommandReveal(commandRevealProgress, 1f, duration, 140L);
        }
    }

    public void startFadeOut(boolean isSuccess, @Nullable Runnable onFinished) {
        if (state == GlowState.IDLE && currentAlphaFactor <= 0f && currentTextAlphaFactor <= 0f) {
            if (onFinished != null) onFinished.run();
            return;
        }

        int gen = beginTransition(isSuccess ? GlowState.SUCCESS_HOLD : GlowState.FADING_OUT);
        stopGlowAnimationOnly();

        if (isSuccess) {
            animateToSuccessColors(gen, () -> {
                if (!isCurrentTransition(gen) || state != GlowState.SUCCESS_HOLD || !isAttachedToWindow()) {
                    return;
                }
                pendingFadeOutRunnable = () -> {
                    pendingFadeOutRunnable = null;
                    if (!isCurrentTransition(gen) || state != GlowState.SUCCESS_HOLD) {
                        return;
                    }
                    int fadeGen = beginTransition(GlowState.FADING_OUT);
                    startFadeOutAnimation(fadeGen, onFinished);
                };
                mainHandler.postDelayed(pendingFadeOutRunnable, SUCCESS_HOLD_MS);
            });
        } else {
            startFadeOutAnimation(gen, onFinished);
        }
    }

    private void animateColorAndPulseHandoff(int generation,
                                             int targetCoreColor,
                                             int targetGlowColor,
                                             long durationMs) {
        final int startCore = currentCoreColor;
        final int startGlow = currentGlowColor;
        final float startAlpha = Math.max(currentAlphaFactor, 0.35f);
        final float startTextAlpha = Math.max(currentTextAlphaFactor, startAlpha);
        final float startShadow = currentShadowRadiusPx;
        final float targetShadow = minPulseShadowPx + pulseShadowRangePx;
        final ArgbEvaluator evaluator = new ArgbEvaluator();

        ValueAnimator handoffAnimator = ValueAnimator.ofFloat(0f, 1f);
        handoffAnimator.setDuration(durationMs);
        handoffAnimator.setInterpolator(new AccelerateDecelerateInterpolator());

        handoffAnimator.addUpdateListener(animation -> {
            if (!isCurrentTransition(generation) || state != GlowState.PULSING) return;
            float f = animation.getAnimatedFraction();
            currentCoreColor = (Integer) evaluator.evaluate(f, startCore, targetCoreColor);
            currentGlowColor = (Integer) evaluator.evaluate(f, startGlow, targetGlowColor);
            currentShadowRadiusPx = startShadow + ((targetShadow - startShadow) * f);
            float alpha = startAlpha + ((1f - startAlpha) * f);
            currentTextAlphaFactor = startTextAlpha + ((1f - startTextAlpha) * f);
            updatePaints(alpha);
            invalidate();
        });

        handoffAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (!isCurrentTransition(generation)) return;
                if (activeAnimator == handoffAnimator) {
                    activeAnimator = null;
                }
                if (state == GlowState.PULSING) {
                    startInfinitePulseAnimation(generation);
                }
            }
        });

        activeAnimator = handoffAnimator;
        handoffAnimator.start();
    }

    private void animateToSuccessColors(int generation, @NonNull Runnable onComplete) {
        final int startCore = currentCoreColor;
        final int startGlow = currentGlowColor;
        final float startAlpha = Math.max(currentAlphaFactor, 0.3f);
        final float startTextAlpha = Math.max(currentTextAlphaFactor, startAlpha);
        final ArgbEvaluator evaluator = new ArgbEvaluator();

        ValueAnimator colorAnimator = ValueAnimator.ofFloat(0f, 1f);
        colorAnimator.setDuration(300L);
        colorAnimator.setInterpolator(new AccelerateDecelerateInterpolator());

        colorAnimator.addUpdateListener(animation -> {
            if (!isCurrentTransition(generation)) return;
            float fraction = animation.getAnimatedFraction();
            currentCoreColor = (Integer) evaluator.evaluate(fraction, startCore, coreColorSuccess);
            currentGlowColor = (Integer) evaluator.evaluate(fraction, startGlow, glowColorSuccess);
            float alpha = startAlpha + ((1f - startAlpha) * fraction);
            currentTextAlphaFactor = startTextAlpha + ((1f - startTextAlpha) * fraction);
            updatePaints(alpha);
            invalidate();
        });

        colorAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (!isCurrentTransition(generation)) return;
                if (activeAnimator == colorAnimator) {
                    activeAnimator = null;
                }
                onComplete.run();
            }
        });

        activeAnimator = colorAnimator;
        colorAnimator.start();
    }

    private void startFadeInAnimation(int generation) {
        float startAlpha = currentAlphaFactor > 0f ? currentAlphaFactor : 0.05f;
        ValueAnimator fadeInAnimator = ValueAnimator.ofFloat(startAlpha, 1f);
        fadeInAnimator.setDuration(900L);
        fadeInAnimator.setInterpolator(new AccelerateDecelerateInterpolator());

        fadeInAnimator.addUpdateListener(animation -> {
            if (!isCurrentTransition(generation)) return;
            float v = (float) animation.getAnimatedValue();
            currentTextAlphaFactor = v;
            updatePaints(v);
            invalidate();
        });

        fadeInAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (!isCurrentTransition(generation)) return;
                if (activeAnimator == fadeInAnimator) {
                    activeAnimator = null;
                }
                int pulseGen = beginTransition(GlowState.PULSING);
                startInfinitePulseAnimation(pulseGen);
            }
        });

        activeAnimator = fadeInAnimator;
        fadeInAnimator.start();
    }

    private void startInfinitePulseAnimation(int generation) {
        if (!isCurrentTransition(generation) || state != GlowState.PULSING) return;

        final float minAlpha = 0.3f;
        float startAlpha = currentAlphaFactor > minAlpha ? currentAlphaFactor : 1f;
        ValueAnimator pulseAnimator = ValueAnimator.ofFloat(startAlpha, minAlpha);
        pulseAnimator.setDuration(1100L);
        pulseAnimator.setRepeatMode(ValueAnimator.REVERSE);
        pulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
        pulseAnimator.setInterpolator(new AccelerateDecelerateInterpolator());

        pulseAnimator.addUpdateListener(animation -> {
            if (!isCurrentTransition(generation) || state != GlowState.PULSING) return;
            float alphaFactor = (float) animation.getAnimatedValue();
            float normalized = clamp01((alphaFactor - minAlpha) / (1f - minAlpha));
            currentShadowRadiusPx = minPulseShadowPx + (normalized * pulseShadowRangePx);

            currentTextAlphaFactor = 1f;
            updatePaints(alphaFactor);
            invalidate();
        });

        activeAnimator = pulseAnimator;
        pulseAnimator.start();
    }

    private void startFadeOutAnimation(int generation, @Nullable Runnable onFinished) {
        Log.i(TAG, "Starting fade out animation");

        if (primaryRevealProgress > 0f) {
            long revealDuration = Math.max(80L, Math.round(250L * primaryRevealProgress));
            animatePrimaryReveal(primaryRevealProgress, 0f, revealDuration, 0L);
        }
        if (commandRevealProgress > 0f) {
            long revealDuration = Math.max(80L, Math.round(250L * commandRevealProgress));
            animateCommandReveal(commandRevealProgress, 0f, revealDuration, 0L);
        }

        float startAlpha = Math.max(currentAlphaFactor, currentTextAlphaFactor);
        if (startAlpha <= 0f) {
            finishFadeOut(generation, onFinished);
            return;
        }

        long fadeDuration = Math.max(100L, Math.round(350L * startAlpha));
        ValueAnimator fadeOutAnimator = ValueAnimator.ofFloat(startAlpha, 0f);
        fadeOutAnimator.setDuration(fadeDuration);
        fadeOutAnimator.setInterpolator(new AccelerateDecelerateInterpolator());

        fadeOutAnimator.addUpdateListener(animation -> {
            if (!isCurrentTransition(generation) || state != GlowState.FADING_OUT) return;
            float v = (float) animation.getAnimatedValue();
            currentTextAlphaFactor = v;
            updatePaints(v);
            invalidate();
        });

        fadeOutAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (!isCurrentTransition(generation)) return;
                if (activeAnimator == fadeOutAnimator) {
                    activeAnimator = null;
                }
                finishFadeOut(generation, onFinished);
            }
        });

        activeAnimator = fadeOutAnimator;
        fadeOutAnimator.start();
    }

    private void finishFadeOut(int generation, @Nullable Runnable onFinished) {
        if (!isCurrentTransition(generation)) return;
        beginTransition(GlowState.IDLE);
        currentShadowRadiusPx = minPulseShadowPx;
        currentTextAlphaFactor = 0f;
        primaryRevealProgress = 0f;
        commandRevealProgress = 0f;
        updatePaints(0f);
        invalidate();
        if (onFinished != null) {
            onFinished.run();
        }
    }

    private void animatePrimaryReveal(float from, float to, long durationMs, long startDelayMs) {
        if (primaryRevealAnimator != null) {
            primaryRevealAnimator.removeAllListeners();
            primaryRevealAnimator.cancel();
            primaryRevealAnimator = null;
        }
        primaryRevealProgress = from;
        ValueAnimator animator = ValueAnimator.ofFloat(from, to);
        animator.setDuration(durationMs);
        animator.setStartDelay(startDelayMs);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(anim -> {
            primaryRevealProgress = (float) anim.getAnimatedValue();
            invalidate();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (primaryRevealAnimator == animator) {
                    primaryRevealAnimator = null;
                }
            }
        });
        primaryRevealAnimator = animator;
        animator.start();
    }

    private void animateCommandReveal(float from, float to, long durationMs, long startDelayMs) {
        if (commandRevealAnimator != null) {
            commandRevealAnimator.removeAllListeners();
            commandRevealAnimator.cancel();
            commandRevealAnimator = null;
        }
        commandRevealProgress = from;
        ValueAnimator animator = ValueAnimator.ofFloat(from, to);
        animator.setDuration(durationMs);
        animator.setStartDelay(startDelayMs);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(anim -> {
            commandRevealProgress = (float) anim.getAnimatedValue();
            invalidate();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (commandRevealAnimator == animator) {
                    commandRevealAnimator = null;
                }
            }
        });
        commandRevealAnimator = animator;
        animator.start();
    }

    private void stopGlowAnimationOnly() {
        if (activeAnimator != null) {
            activeAnimator.removeAllListeners();
            activeAnimator.cancel();
            activeAnimator = null;
        }
        if (pendingFadeOutRunnable != null) {
            mainHandler.removeCallbacks(pendingFadeOutRunnable);
            pendingFadeOutRunnable = null;
        }
        mainHandler.removeCallbacksAndMessages(null);
    }

    private void stopAllAnimations() {
        stopGlowAnimationOnly();
        if (primaryRevealAnimator != null) {
            primaryRevealAnimator.removeAllListeners();
            primaryRevealAnimator.cancel();
            primaryRevealAnimator = null;
        }
        if (commandRevealAnimator != null) {
            commandRevealAnimator.removeAllListeners();
            commandRevealAnimator.cancel();
            commandRevealAnimator = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        beginTransition(GlowState.IDLE);
        stopAllAnimations();
    }

    public void setPerimeterText(@Nullable String text) {
        boolean changed = !TextUtils.equals(this.perimeterText, text);
        this.perimeterText = text;
        updateTextPath();

        if (TextUtils.isEmpty(text)) {
            if (primaryRevealAnimator != null) {
                primaryRevealAnimator.removeAllListeners();
                primaryRevealAnimator.cancel();
                primaryRevealAnimator = null;
            }
            primaryRevealProgress = 0f;
            invalidate();
            return;
        }

        if (changed || primaryRevealProgress <= 0f) {
            animatePrimaryReveal(0f, 1f, PRIMARY_REVEAL_DURATION_MS, 0L);
        } else if (isActiveGlowState() && primaryRevealProgress < 1f) {
            ensureTextRevealedIfPresent();
        }
        invalidate();
    }

    public void setCommandPerimeterText(@Nullable String text) {
        boolean changed = !TextUtils.equals(this.commandPerimeterText, text);
        this.commandPerimeterText = text;
        updateTextPath();

        if (TextUtils.isEmpty(text)) {
            if (commandRevealAnimator != null) {
                commandRevealAnimator.removeAllListeners();
                commandRevealAnimator.cancel();
                commandRevealAnimator = null;
            }
            commandRevealProgress = 0f;
            invalidate();
            return;
        }

        if (changed || commandRevealProgress <= 0f) {
            animateCommandReveal(0f, 1f, COMMAND_REVEAL_DURATION_MS, 0L);
        } else if (isActiveGlowState() && commandRevealProgress < 1f) {
            ensureTextRevealedIfPresent();
        }
        invalidate();
    }

    public void startPulsingWithColors(int coreColor, int glowColor) {
        boolean hasVisibleGlow = isActiveGlowState() || currentAlphaFactor > 0.02f;
        GlowState previousState = state;
        int gen = beginTransition(hasVisibleGlow ? GlowState.PULSING : GlowState.FADING_IN);
        stopGlowAnimationOnly();

        if (!hasVisibleGlow) {
            currentCoreColor = coreColor;
            currentGlowColor = glowColor;
            startFadeInAnimation(gen);
            ensureTextRevealedIfPresent();
            return;
        }

        ensureTextRevealedIfPresent();
        long handoffDuration = previousState == GlowState.SUCCESS_HOLD ? SUCCESS_HANDOFF_MS : 250L;
        animateColorAndPulseHandoff(gen, coreColor, glowColor, handoffDuration);
    }

    public void setNearbyColors() {
        startPulsingWithColors(enteredNearbyCoreColor, enteredNearbyGlowColor);
    }

    public void setDisconnectColors() {
        startPulsingWithColors(disconnectCoreColor, disconnectGlowColor);
    }
}