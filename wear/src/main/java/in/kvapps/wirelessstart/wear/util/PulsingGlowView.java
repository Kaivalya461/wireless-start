package in.kvapps.wirelessstart.wear.util;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ArgbEvaluator;
import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.Log;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

import in.kvapps.wirelessstart.wear.R;

public class PulsingGlowView extends View {

    private static final String TAG = "PulsingGlowView";
    private static final long RESULT_HOLD_MS = 4000L;
    private static final long COLOR_TRANSITION_MS = 300L;
    private static final long SUCCESS_HANDOFF_MS = 300L;
    private static final long SMOOTH_HANDOFF_MS = 250L;
    private static final long REVEAL_MS = 1100L;
    private static final float PRIMARY_DEG = 330f;
    private static final float CMD_DEG = 150f;

    public enum GlowState { IDLE, FADING_IN, PULSING, SUCCESS_HOLD, FADING_OUT }

    private static final class ArcGap {
        final float start, end;
        ArcGap(float s, float e) { start = s; end = e; }
    }

    private static final class LabelSpec {
        final String text;
        final Path path;
        final ArcGap gap;
        final float reveal;
        LabelSpec(String t, Path p, ArcGap g, float r) { text = t; path = p; gap = g; reveal = r; }
    }

    private final Paint outerGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textOutlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF ringRect = new RectF(), textArcRect = new RectF();
    private final Path textPath = new Path(), commandTextPath = new Path();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ArgbEvaluator argbEvaluator = new ArgbEvaluator();
    private final TimeInterpolator accelDecel = new AccelerateDecelerateInterpolator();
    private final TimeInterpolator decelerate = new DecelerateInterpolator();

    @NonNull private GlowState state = GlowState.IDLE;
    @Nullable private String perimeterText, commandPerimeterText;
    @Nullable private ValueAnimator activeAnimator, primaryRevealAnimator, cmdRevealAnimator;
    @Nullable private Runnable pendingFadeOutRunnable;

    private float primaryRevealProgress, commandRevealProgress;
    private float currShadowRadiusPx, minPulseShadowPx, maxShadowRadiusPx, pulseShadowRangePx;
    private float textInsetPx, textGapPaddingPx, currAlphaFactor, currTextAlphaFactor;
    private int transitionGeneration;
    private int initialCoreColor, initialGlowColor, currCoreColor, currGlowColor, timeoutCoreColor, timeoutGlowColor;
    private int coreColorSuccess, glowColorSuccess, enteredNearbyCoreColor, enteredNearbyGlowColor;
    private int disconnectCoreColor, disconnectGlowColor;

    public PulsingGlowView(@NonNull Context context) { super(context); init(context); }
    public PulsingGlowView(@NonNull Context context, @Nullable AttributeSet attrs) { super(context, attrs); init(context); }
    public PulsingGlowView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) { super(context, attrs, defStyleAttr); init(context); }

    private void init(Context context) {
        setLayerType(LAYER_TYPE_SOFTWARE, null);

        initialCoreColor = ContextCompat.getColor(context, R.color.pulse_core_color);
        initialGlowColor = ContextCompat.getColor(context, R.color.pulse_glow_color);
        currCoreColor = initialCoreColor;
        currGlowColor = initialGlowColor;
        coreColorSuccess = ContextCompat.getColor(context, R.color.success_core_color);
        glowColorSuccess = ContextCompat.getColor(context, R.color.success_glow_color);
        enteredNearbyCoreColor = ContextCompat.getColor(context, R.color.entered_nearby_core_color);
        enteredNearbyGlowColor = ContextCompat.getColor(context, R.color.entered_nearby_glow_color);
        disconnectCoreColor = ContextCompat.getColor(context, R.color.disconnect_core_color);
        disconnectGlowColor = ContextCompat.getColor(context, R.color.disconnect_glow_color);
        timeoutCoreColor = ContextCompat.getColor(context, R.color.timeout_core_color);
        timeoutGlowColor = ContextCompat.getColor(context, R.color.timeout_glow_color);

        float textSizeSp = sp(21f);
        Typeface boldSans = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);

        textInsetPx = dp(4f);
        textGapPaddingPx = dp(12f);
        minPulseShadowPx = dp(3f);
        pulseShadowRangePx = dp(4f);
        maxShadowRadiusPx = dp(7f);
        currShadowRadiusPx = dp(5f);

        outerGlowPaint.setStyle(Paint.Style.STROKE);
        outerGlowPaint.setStrokeWidth(dp(7f));
        outerGlowPaint.setStrokeCap(Paint.Cap.ROUND);
        outerGlowPaint.setColor(Color.TRANSPARENT);

        corePaint.setStyle(Paint.Style.STROKE);
        corePaint.setStrokeWidth(dp(2.5f));
        corePaint.setStrokeCap(Paint.Cap.ROUND);

        setupTextPaint(textPaint, boldSans, textSizeSp);
        setupTextPaint(textOutlinePaint, boldSans, textSizeSp);
        textOutlinePaint.setStyle(Paint.Style.STROKE);
        textOutlinePaint.setStrokeWidth(dp(4f));
        textOutlinePaint.setStrokeJoin(Paint.Join.ROUND);

        updatePaints(0f);
    }

    private void setupTextPaint(Paint p, Typeface tf, float size) {
        p.setTypeface(tf);
        p.setTextSize(size);
        p.setTextAlign(Paint.Align.CENTER);
        p.setLetterSpacing(0.12f);
    }

    @NonNull public GlowState getGlowState() { return state; }

    private boolean isActiveGlowState() {
        return state == GlowState.FADING_IN || state == GlowState.PULSING || state == GlowState.SUCCESS_HOLD;
    }

    private float dp(float v) { return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }
    private float sp(float v) { return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, getResources().getDisplayMetrics()); }
    private float clamp01(float v) { return Math.max(0f, Math.min(1f, v)); }
    private float normDeg(float d) { float r = d % 360f; return r < 0f ? r + 360f : r; }
    private int beginTransition(@NonNull GlowState next) { state = next; return ++transitionGeneration; }
    private boolean isCurrentTransition(int gen) { return gen == transitionGeneration; }

    private void updatePaints(float alphaFactor) {
        currAlphaFactor = clamp01(alphaFactor);
        int activeGlow = ColorUtils.setAlphaComponent(
                currGlowColor, Math.round(Color.alpha(currGlowColor) * currAlphaFactor * 0.75f));
        float shadow = Math.min(currShadowRadiusPx, maxShadowRadiusPx);

        outerGlowPaint.setShadowLayer(shadow * 1.15f, 0f, 0f, activeGlow);
        corePaint.setColor(ColorUtils.setAlphaComponent(
                currCoreColor, Math.round(Color.alpha(currCoreColor) * currAlphaFactor)));
        corePaint.setShadowLayer(shadow * 0.45f, 0f, 0f, activeGlow);

        float textAlpha = clamp01(isActiveGlowState()
                ? Math.max(currTextAlphaFactor, currAlphaFactor) : currTextAlphaFactor);
        textPaint.setColor(ColorUtils.setAlphaComponent(initialCoreColor, Math.round(255f * textAlpha)));
        textPaint.setShadowLayer(dp(2f), 0f, 0f,
                ColorUtils.setAlphaComponent(currGlowColor, Math.round(140f * textAlpha)));
        textOutlinePaint.setColor(ColorUtils.setAlphaComponent(Color.BLACK, Math.round(220f * textAlpha)));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float cx = w / 2f, cy = h / 2f;
        float margin = Math.max(dp(1.5f), corePaint.getStrokeWidth() / 2f);
        float r = Math.max(0f, (Math.min(w, h) / 2f) - margin);
        ringRect.set(cx - r, cy - r, cx + r, cy + r);
        updateTextPath();
    }

    private void updateTextPath() {
        textPath.reset();
        commandTextPath.reset();
        if (ringRect.isEmpty()) return;

        textArcRect.set(
                ringRect.left + textInsetPx, ringRect.top + textInsetPx,
                ringRect.right - textInsetPx, ringRect.bottom - textInsetPx);
        if (!TextUtils.isEmpty(perimeterText)) textPath.addArc(textArcRect, 390f, -120f);
        if (!TextUtils.isEmpty(commandPerimeterText)) commandTextPath.addArc(textArcRect, 210f, -120f);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if ((state == GlowState.IDLE && currAlphaFactor <= 0f && currTextAlphaFactor <= 0f) || ringRect.isEmpty()) {
            return;
        }

        boolean hasArc = !textArcRect.isEmpty();
        LabelSpec primary = hasArc ? buildLabel(perimeterText, textPath, PRIMARY_DEG, primaryRevealProgress) : null;
        LabelSpec cmd = hasArc ? buildLabel(commandPerimeterText, commandTextPath, CMD_DEG, commandRevealProgress) : null;

        List<ArcGap> gaps = new ArrayList<>(2);
        if (primary != null) gaps.add(primary.gap);
        if (cmd != null) gaps.add(cmd.gap);

        drawRingExcludingGaps(canvas, gaps);
        drawLabel(canvas, primary);
        drawLabel(canvas, cmd);
    }

    @Nullable
    private LabelSpec buildLabel(@Nullable String raw, @NonNull Path path, float centerDeg, float progress) {
        if (TextUtils.isEmpty(raw)) return null;
        String shown = ellipsizeForPath(raw, path);
        if (TextUtils.isEmpty(shown)) return null;
        float half = computeGapHalfAngleDeg(shown);
        return new LabelSpec(shown, path, new ArcGap(normDeg(centerDeg - half), normDeg(centerDeg + half)), clamp01(progress));
    }

    private void drawLabel(@NonNull Canvas canvas, @Nullable LabelSpec spec) {
        if (spec != null && spec.reveal > 0f) {
            drawScrollRevealedTextOnPath(canvas, spec.text, spec.path, spec.reveal);
        }
    }

    private void drawScrollRevealedTextOnPath(@NonNull Canvas canvas, @NonNull String text,
                                              @NonNull Path path, float revealProgress) {
        if (path.isEmpty()) return;
        PathMeasure measure = new PathMeasure(path, false);
        float len = measure.getLength();
        if (len <= 0f) return;

        float scrollOffsetPx = (1f - revealProgress) * dp(18f);
        Path activeSeg = new Path();
        measure.getSegment(0f, len * Math.max(0.15f, revealProgress), activeSeg, true);
        RectF bounds = new RectF();
        activeSeg.computeBounds(bounds, true);
        bounds.inset(-dp(24f), -dp(24f));

        canvas.save();
        if (revealProgress < 0.999f) canvas.clipRect(bounds);
        canvas.drawTextOnPath(text, path, 0f, scrollOffsetPx, textOutlinePaint);
        canvas.drawTextOnPath(text, path, 0f, scrollOffsetPx, textPaint);
        canvas.restore();
    }

    @NonNull
    private String ellipsizeForPath(@NonNull String text, @NonNull Path path) {
        PathMeasure measure = new PathMeasure(path, false);
        float maxWidth = Math.max(dp(24f), measure.getLength() - (textGapPaddingPx * 2f));
        return TextUtils.ellipsize(text, textPaint, maxWidth, TextUtils.TruncateAt.END).toString();
    }

    private float computeGapHalfAngleDeg(@NonNull String displayText) {
        float radius = Math.max(1f, textArcRect.width() / 2f);
        float rad = ((textPaint.measureText(displayText) / 2f) + textGapPaddingPx) / radius;
        return (float) Math.toDegrees(Math.min(Math.PI * 0.25, rad));
    }

    private void drawRingExcludingGaps(@NonNull Canvas canvas, @NonNull List<ArcGap> gaps) {
        if (gaps.isEmpty()) {
            drawArcPair(canvas, 0f, 360f);
            return;
        }
        if (gaps.size() == 1) {
            ArcGap g = gaps.get(0);
            float sweep = Math.max(0f, 360f - normDeg(g.end - g.start));
            if (sweep > 0f) drawArcPair(canvas, g.end, sweep);
            return;
        }
        gaps.sort(Comparator.comparingDouble(g -> g.start));
        ArcGap a = gaps.get(0), b = gaps.get(1);
        float s1 = normDeg(b.start - a.end), s2 = normDeg(a.start - b.end);
        if (s1 > 0f) drawArcPair(canvas, a.end, s1);
        if (s2 > 0f) drawArcPair(canvas, b.end, s2);
    }

    private void drawArcPair(@NonNull Canvas canvas, float start, float sweep) {
        canvas.drawArc(ringRect, start, sweep, false, outerGlowPaint);
        canvas.drawArc(ringRect, start, sweep, false, corePaint);
    }

    public void resetForNewIntent() {
        boolean alreadyVisible = isActiveGlowState() || currAlphaFactor > 0.02f;
        stopAllAnimations();
        if (!alreadyVisible) {
            beginTransition(GlowState.IDLE);
            currCoreColor = initialCoreColor;
            currGlowColor = initialGlowColor;
            currShadowRadiusPx = minPulseShadowPx;
            currAlphaFactor = 0f;
            currTextAlphaFactor = 0f;
            primaryRevealProgress = 0f;
            commandRevealProgress = 0f;
            updatePaints(0f);
        } else {
            // Keep current visuals and transition smoothly into the incoming event/pulse.
            beginTransition(GlowState.PULSING);
            updatePaints(currAlphaFactor);
        }
        invalidate();
    }

    public void startPulsing() {
        startPulsingWithColors(initialCoreColor, initialGlowColor, true);
    }

    public void startPulsingWithColors(int coreColor, int glowColor) {
        startPulsingWithColors(coreColor, glowColor, false);
    }

    private void startPulsingWithColors(int coreColor, int glowColor, boolean allowDirectPulse) {
        boolean visible = isActiveGlowState() || currAlphaFactor > 0.02f;
        GlowState prev = state;
        int gen = beginTransition(visible ? GlowState.PULSING : GlowState.FADING_IN);
        stopGlowAnimationOnly();

        if (!visible) {
            currCoreColor = coreColor;
            currGlowColor = glowColor;
            startFadeInAnimation(gen);
        } else if (allowDirectPulse && prev != GlowState.SUCCESS_HOLD
                && currCoreColor == coreColor && currGlowColor == glowColor) {
            startInfinitePulseAnimation(gen);
        } else {
            long handoffMs = prev == GlowState.SUCCESS_HOLD ? SUCCESS_HANDOFF_MS : SMOOTH_HANDOFF_MS;
            animateColorAndPulseHandoff(gen, coreColor, glowColor, handoffMs);
        }
        ensureTextRevealedIfPresent();
    }

    public void setNearbyColors() { startPulsingWithColors(enteredNearbyCoreColor, enteredNearbyGlowColor); }
    public void setDisconnectColors() { startPulsingWithColors(disconnectCoreColor, disconnectGlowColor); }

    private void ensureTextRevealedIfPresent() {
        if (!TextUtils.isEmpty(perimeterText) && primaryRevealProgress < 1f) {
            long dur = Math.max(120L, Math.round(REVEAL_MS * (1f - primaryRevealProgress)));
            animateReveal(true, primaryRevealProgress, 1f, dur, 0L);
        }
        if (!TextUtils.isEmpty(commandPerimeterText) && commandRevealProgress < 1f) {
            long dur = Math.max(120L, Math.round(REVEAL_MS * (1f - commandRevealProgress)));
            animateReveal(false, commandRevealProgress, 1f, dur, 140L);
        }
    }

    public void startFadeOut(@Nullable Boolean isSuccess, @Nullable Runnable onFinished) {
        if (state == GlowState.IDLE && currAlphaFactor <= 0f && currTextAlphaFactor <= 0f) {
            if (onFinished != null) onFinished.run();
            return;
        }

        boolean hasHold = isSuccess != null;
        int gen = beginTransition(Boolean.TRUE.equals(isSuccess) ? GlowState.SUCCESS_HOLD : GlowState.FADING_OUT);
        stopGlowAnimationOnly();

        if (!hasHold) {
            startFadeOutAnimation(gen, onFinished);
            return;
        }

        int targetCore = isSuccess ? coreColorSuccess : timeoutCoreColor;
        int targetGlow = isSuccess ? glowColorSuccess : timeoutGlowColor;
        if (!isSuccess) {
            triggerRejectHaptic();
        }

        animateToTargetColors(gen, targetCore, targetGlow, () -> {
            if (!isCurrentTransition(gen) || !isAttachedToWindow()) return;
            if (isSuccess && state == GlowState.SUCCESS_HOLD) {
                startSuccessHoldPulseAnimation(gen);
            }
            pendingFadeOutRunnable = () -> {
                pendingFadeOutRunnable = null;
                if (isCurrentTransition(gen)) {
                    startFadeOutAnimation(beginTransition(GlowState.FADING_OUT), onFinished);
                }
            };
            mainHandler.postDelayed(pendingFadeOutRunnable, RESULT_HOLD_MS);
        });
    }

    private void animateColorAndPulseHandoff(int gen, int targetCore, int targetGlow, long durationMs) {
        int startCore = currCoreColor, startGlow = currGlowColor;
        float startAlpha = Math.max(currAlphaFactor, 0.35f);
        float startText = Math.max(currTextAlphaFactor, startAlpha);
        float startShadow = currShadowRadiusPx, targetShadow = minPulseShadowPx + pulseShadowRangePx;

        launchActiveAnimator(0f, 1f, durationMs, accelDecel, f -> {
            if (!isCurrentTransition(gen) || state != GlowState.PULSING) return;
            currCoreColor = (Integer) argbEvaluator.evaluate(f, startCore, targetCore);
            currGlowColor = (Integer) argbEvaluator.evaluate(f, startGlow, targetGlow);
            currShadowRadiusPx = startShadow + ((targetShadow - startShadow) * f);
            currTextAlphaFactor = startText + ((1f - startText) * f);
            updatePaints(startAlpha + ((1f - startAlpha) * f));
            invalidate();
        }, () -> {
            if (isCurrentTransition(gen) && state == GlowState.PULSING) startInfinitePulseAnimation(gen);
        });
    }

    private void animateToTargetColors(int gen, int targetCore, int targetGlow, @NonNull Runnable onComplete) {
        int startCore = currCoreColor, startGlow = currGlowColor;
        float startAlpha = Math.max(currAlphaFactor, 0.3f);
        float startText = Math.max(currTextAlphaFactor, startAlpha);

        launchActiveAnimator(0f, 1f, COLOR_TRANSITION_MS, accelDecel, f -> {
            if (!isCurrentTransition(gen)) return;
            currCoreColor = (Integer) argbEvaluator.evaluate(f, startCore, targetCore);
            currGlowColor = (Integer) argbEvaluator.evaluate(f, startGlow, targetGlow);
            currTextAlphaFactor = startText + ((1f - startText) * f);
            updatePaints(startAlpha + ((1f - startAlpha) * f));
            invalidate();
        }, () -> {
            if (isCurrentTransition(gen)) onComplete.run();
        });
    }

    private void startFadeInAnimation(int gen) {
        float startAlpha = currAlphaFactor > 0f ? currAlphaFactor : 0.05f;
        launchActiveAnimator(startAlpha, 1f, 900L, accelDecel, v -> {
            if (!isCurrentTransition(gen)) return;
            currTextAlphaFactor = v;
            updatePaints(v);
            invalidate();
        }, () -> {
            if (isCurrentTransition(gen)) startInfinitePulseAnimation(beginTransition(GlowState.PULSING));
        });
    }

    private void startInfinitePulseAnimation(int gen) {
        if (!isCurrentTransition(gen) || state != GlowState.PULSING) return;
        float minAlpha = 0.3f;
        float startAlpha = currAlphaFactor > minAlpha ? currAlphaFactor : 1f;

        cancelAnimator(activeAnimator);
        ValueAnimator anim = ValueAnimator.ofFloat(startAlpha, minAlpha);
        anim.setDuration(1100L);
        anim.setRepeatMode(ValueAnimator.REVERSE);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setInterpolator(accelDecel);
        anim.addUpdateListener(a -> {
            if (!isCurrentTransition(gen) || state != GlowState.PULSING) return;
            float alpha = (float) a.getAnimatedValue();
            currShadowRadiusPx = minPulseShadowPx + (clamp01((alpha - minAlpha) / (1f - minAlpha)) * pulseShadowRangePx);
            currTextAlphaFactor = 1f;
            updatePaints(alpha);
            invalidate();
        });
        activeAnimator = anim;
        anim.start();
    }

    private void startFadeOutAnimation(int gen, @Nullable Runnable onFinished) {
        Log.i(TAG, "Starting fade out animation");
        if (primaryRevealProgress > 0f) {
            animateReveal(true, primaryRevealProgress, 0f, Math.max(80L, Math.round(250L * primaryRevealProgress)), 0L);
        }
        if (commandRevealProgress > 0f) {
            animateReveal(false, commandRevealProgress, 0f, Math.max(80L, Math.round(250L * commandRevealProgress)), 0L);
        }

        float startAlpha = Math.max(currAlphaFactor, currTextAlphaFactor);
        if (startAlpha <= 0f) {
            finishFadeOut(gen, onFinished);
            return;
        }
        launchActiveAnimator(startAlpha, 0f, Math.max(100L, Math.round(350L * startAlpha)), accelDecel, v -> {
            if (!isCurrentTransition(gen) || state != GlowState.FADING_OUT) return;
            currTextAlphaFactor = v;
            updatePaints(v);
            invalidate();
        }, () -> finishFadeOut(gen, onFinished));
    }

    private void finishFadeOut(int gen, @Nullable Runnable onFinished) {
        if (!isCurrentTransition(gen)) return;
        beginTransition(GlowState.IDLE);
        currShadowRadiusPx = minPulseShadowPx;
        currTextAlphaFactor = 0f;
        primaryRevealProgress = 0f;
        commandRevealProgress = 0f;
        updatePaints(0f);
        invalidate();
        if (onFinished != null) onFinished.run();
    }

    private void launchActiveAnimator(float from, float to, long durationMs, TimeInterpolator interp,
                                      Consumer<Float> onFractionOrValue, @Nullable Runnable onEnd) {
        cancelAnimator(activeAnimator);
        ValueAnimator anim = ValueAnimator.ofFloat(from, to);
        anim.setDuration(durationMs);
        anim.setInterpolator(interp);
        anim.addUpdateListener(a -> onFractionOrValue.accept((float) a.getAnimatedValue()));
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (activeAnimator == anim) activeAnimator = null;
                if (onEnd != null) onEnd.run();
            }
        });
        activeAnimator = anim;
        anim.start();
    }

    private void animateReveal(boolean isPrimary, float from, float to, long durationMs, long delayMs) {
        cancelAnimator(isPrimary ? primaryRevealAnimator : cmdRevealAnimator);
        setRevealProgress(isPrimary, from);

        ValueAnimator anim = ValueAnimator.ofFloat(from, to);
        anim.setDuration(durationMs);
        anim.setStartDelay(delayMs);
        anim.setInterpolator(decelerate);
        anim.addUpdateListener(a -> {
            setRevealProgress(isPrimary, (float) a.getAnimatedValue());
            invalidate();
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (isPrimary && primaryRevealAnimator == anim) primaryRevealAnimator = null;
                else if (!isPrimary && cmdRevealAnimator == anim) cmdRevealAnimator = null;
            }
        });
        if (isPrimary) primaryRevealAnimator = anim;
        else cmdRevealAnimator = anim;
        anim.start();
    }

    private void setRevealProgress(boolean isPrimary, float val) {
        if (isPrimary) primaryRevealProgress = val;
        else commandRevealProgress = val;
    }

    private void cancelAnimator(@Nullable ValueAnimator anim) {
        if (anim != null) {
            anim.removeAllListeners();
            anim.cancel();
        }
    }

    private void stopGlowAnimationOnly() {
        cancelAnimator(activeAnimator);
        activeAnimator = null;
        if (pendingFadeOutRunnable != null) {
            mainHandler.removeCallbacks(pendingFadeOutRunnable);
            pendingFadeOutRunnable = null;
        }
        mainHandler.removeCallbacksAndMessages(null);
    }

    private void stopAllAnimations() {
        stopGlowAnimationOnly();
        cancelAnimator(primaryRevealAnimator);
        primaryRevealAnimator = null;
        cancelAnimator(cmdRevealAnimator);
        cmdRevealAnimator = null;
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
        onPerimeterTextUpdated(true, text, changed, primaryRevealProgress);
    }

    public void setCommandPerimeterText(@Nullable String text) {
        boolean changed = !TextUtils.equals(this.commandPerimeterText, text);
        this.commandPerimeterText = text;
        updateTextPath();
        onPerimeterTextUpdated(false, text, changed, commandRevealProgress);
    }

    private void onPerimeterTextUpdated(boolean isPrimary, @Nullable String text, boolean changed, float currentProgress) {
        if (TextUtils.isEmpty(text)) {
            cancelAnimator(isPrimary ? primaryRevealAnimator : cmdRevealAnimator);
            if (isPrimary) primaryRevealAnimator = null;
            else cmdRevealAnimator = null;
            setRevealProgress(isPrimary, 0f);
            invalidate();
            return;
        }
        if (changed || currentProgress <= 0f) {
            float startProgress = isActiveGlowState() ? Math.min(currentProgress, 0.35f) : 0f;
            animateReveal(isPrimary, startProgress, 1f, REVEAL_MS, 0L);
        } else if (isActiveGlowState() && currentProgress < 1f) {
            ensureTextRevealedIfPresent();
        }
        invalidate();
    }

    public void applyTimeoutColors() {
        if (state == GlowState.IDLE || state == GlowState.FADING_OUT) {
            return;
        }
        int startCore = currCoreColor;
        int startGlow = currGlowColor;
        ValueAnimator colorAnim = ValueAnimator.ofFloat(0f, 1f);
        colorAnim.setDuration(COLOR_TRANSITION_MS);
        colorAnim.setInterpolator(accelDecel);
        colorAnim.addUpdateListener(a -> {
            if (state == GlowState.IDLE || state == GlowState.FADING_OUT) {
                colorAnim.cancel();
                return;
            }
            float f = (float) a.getAnimatedValue();
            currCoreColor = (Integer) argbEvaluator.evaluate(f, startCore, timeoutCoreColor);
            currGlowColor = (Integer) argbEvaluator.evaluate(f, startGlow, timeoutGlowColor);
            updatePaints(currAlphaFactor);
            invalidate();
        });
        colorAnim.start();
    }

    private void startSuccessHoldPulseAnimation(int gen) {
        if (!isCurrentTransition(gen) || state != GlowState.SUCCESS_HOLD) return;
        float minAlpha = 0.55f;
        float maxAlpha = 1f;

        cancelAnimator(activeAnimator);
        ValueAnimator anim = ValueAnimator.ofFloat(maxAlpha, minAlpha);
        anim.setDuration(900L);
        anim.setRepeatMode(ValueAnimator.REVERSE);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setInterpolator(accelDecel);
        anim.addUpdateListener(a -> {
            if (!isCurrentTransition(gen) || state != GlowState.SUCCESS_HOLD) return;
            float alpha = (float) a.getAnimatedValue();
            currShadowRadiusPx = minPulseShadowPx + (clamp01((alpha - minAlpha) / (maxAlpha - minAlpha)) * pulseShadowRangePx);
            currTextAlphaFactor = 1f;
            updatePaints(alpha);
            invalidate();
        });
        activeAnimator = anim;
        anim.start();
    }

    private void triggerRejectHaptic() {
        if (isAttachedToWindow()) {
            performHapticFeedback(HapticFeedbackConstants.REJECT);
        }
    }
}