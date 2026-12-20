package io.github.lotverp.shaketorch;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

/**
 * Precision radial graduation ring drawn behind the central power button.
 */
public class TorchDialView extends View {

    private static final int TICK_COUNT = 48;

    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activeArcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackArcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcBounds = new RectF();

    private boolean active = false;
    private float currentFraction = 0.5f;
    private float activeBlend = 0f;

    private int colorInactiveTick;
    private int colorActiveTick;
    private int colorInactiveArc;
    private int colorTrack;
    private int colorAccent;

    private ValueAnimator fractionAnimator;
    private ValueAnimator activeAnimator;

    public TorchDialView(Context context) {
        this(context, null);
    }

    public TorchDialView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public TorchDialView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        float density = context.getResources().getDisplayMetrics().density;

        colorInactiveTick = ContextCompat.getColor(context, R.color.dial_tick_inactive);
        colorActiveTick = ContextCompat.getColor(context, R.color.dial_tick_active);
        colorInactiveArc = ContextCompat.getColor(context, R.color.text_secondary);
        colorTrack = ContextCompat.getColor(context, R.color.border_subtle);
        colorAccent = ContextCompat.getColor(context, R.color.accent_amber);

        tickPaint.setStyle(Paint.Style.STROKE);
        tickPaint.setStrokeCap(Paint.Cap.ROUND);
        tickPaint.setStrokeWidth(1.25f * density);

        trackArcPaint.setStyle(Paint.Style.STROKE);
        trackArcPaint.setStrokeWidth(1.5f * density);
        trackArcPaint.setColor(colorTrack);

        activeArcPaint.setStyle(Paint.Style.STROKE);
        activeArcPaint.setStrokeCap(Paint.Cap.ROUND);
        activeArcPaint.setStrokeWidth(2.25f * density);
        activeArcPaint.setColor(colorAccent);
    }

    public void setActive(boolean isActive) {
        if (this.active == isActive) {
            return;
        }
        this.active = isActive;

        if (activeAnimator != null) {
            activeAnimator.cancel();
        }
        activeAnimator = ValueAnimator.ofFloat(activeBlend, isActive ? 1f : 0f);
        activeAnimator.setDuration(260);
        activeAnimator.setInterpolator(new DecelerateInterpolator());
        activeAnimator.addUpdateListener(anim -> {
            activeBlend = (float) anim.getAnimatedValue();
            invalidate();
        });
        activeAnimator.start();
    }

    public void setSensitivityFraction(float fraction, boolean animate) {
        float clamped = Math.max(0.1f, Math.min(1f, fraction));

        if (fractionAnimator != null) {
            fractionAnimator.cancel();
        }
        if (!animate) {
            currentFraction = clamped;
            invalidate();
            return;
        }
        fractionAnimator = ValueAnimator.ofFloat(currentFraction, clamped);
        fractionAnimator.setDuration(180);
        fractionAnimator.setInterpolator(new DecelerateInterpolator());
        fractionAnimator.addUpdateListener(anim -> {
            currentFraction = (float) anim.getAnimatedValue();
            invalidate();
        });
        fractionAnimator.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (fractionAnimator != null) {
            fractionAnimator.cancel();
        }
        if (activeAnimator != null) {
            activeAnimator.cancel();
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);

        float density = getResources().getDisplayMetrics().density;
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float maxRadius = Math.min(cx, cy) - (4f * density);

        // Radial tick marks
        float tickOuter = maxRadius;
        int activeTickCount = Math.round(currentFraction * TICK_COUNT);

        for (int i = 0; i < TICK_COUNT; i++) {
            boolean major = (i % 4 == 0);
            float tickLen = (major ? 9f : 4.5f) * density;
            float tickInner = tickOuter - tickLen;

            double angleRad = Math.toRadians((i * (360f / TICK_COUNT)) - 90f);
            float cos = (float) Math.cos(angleRad);
            float sin = (float) Math.sin(angleRad);

            boolean inArc = i <= activeTickCount;
            if (inArc) {
                tickPaint.setColor(blendColors(colorInactiveArc, colorActiveTick, activeBlend));
                tickPaint.setAlpha(Math.round(145 + (100 * activeBlend)));
            } else {
                tickPaint.setColor(major ? colorActiveTick : colorInactiveTick);
                tickPaint.setAlpha(major ? 105 : 65);
            }

            canvas.drawLine(
                    cx + cos * tickInner,
                    cy + sin * tickInner,
                    cx + cos * tickOuter,
                    cy + sin * tickOuter,
                    tickPaint
            );
        }

        // Inner hairline ring + stationary sensitivity arc (always visible in OFF and ACTIVE)
        float arcRadius = maxRadius - (16f * density);
        arcBounds.set(cx - arcRadius, cy - arcRadius, cx + arcRadius, cy + arcRadius);
        canvas.drawOval(arcBounds, trackArcPaint);

        activeArcPaint.setColor(blendColors(colorInactiveArc, colorAccent, activeBlend));
        activeArcPaint.setAlpha(Math.round(150 + (105 * activeBlend)));
        canvas.drawArc(arcBounds, -90f, 360f * currentFraction, false, activeArcPaint);
    }

    private int blendColors(int from, int to, float ratio) {
        float inverse = 1f - ratio;
        int a = Math.round(((from >> 24) & 0xFF) * inverse + ((to >> 24) & 0xFF) * ratio);
        int r = Math.round(((from >> 16) & 0xFF) * inverse + ((to >> 16) & 0xFF) * ratio);
        int g = Math.round(((from >> 8) & 0xFF) * inverse + ((to >> 8) & 0xFF) * ratio);
        int b = Math.round((from & 0xFF) * inverse + (to & 0xFF) * ratio);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
