package io.github.lotverp.shaketorch;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

/**
 * Compact horizontal impulse meter showing real-time shake magnitude
 * against the currently configured trigger threshold.
 */
public class ImpulseMeterView extends View {

    private static final float MAX_SCALE_MS2 = 60f;
    private static final float DECAY_FACTOR = 0.86f;
    private static final long PEAK_HOLD_MS = 900L;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thresholdPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint peakPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();
    private final RectF fillRect = new RectF();

    private float currentLevel = 0f;
    private float peakLevel = 0f;
    private long peakTimestamp = 0L;
    private float thresholdMs2 = 28f;
    private boolean active = false;

    private int colorFillNormal;
    private int colorFillHit;
    private int colorThreshold;

    public ImpulseMeterView(Context context) {
        this(context, null);
    }

    public ImpulseMeterView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ImpulseMeterView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        float density = context.getResources().getDisplayMetrics().density;

        int colorTrack = ContextCompat.getColor(context, R.color.meter_track);
        colorFillNormal = ContextCompat.getColor(context, R.color.text_secondary);
        colorFillHit = ContextCompat.getColor(context, R.color.accent_amber);
        colorThreshold = ContextCompat.getColor(context, R.color.accent_amber);

        trackPaint.setColor(colorTrack);
        trackPaint.setStyle(Paint.Style.FILL);

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(colorFillNormal);

        thresholdPaint.setColor(colorThreshold);
        thresholdPaint.setStyle(Paint.Style.STROKE);
        thresholdPaint.setStrokeWidth(1.75f * density);
        thresholdPaint.setStrokeCap(Paint.Cap.ROUND);

        peakPaint.setStyle(Paint.Style.STROKE);
        peakPaint.setStrokeWidth(2f * density);
        peakPaint.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setThreshold(float thresholdMs2) {
        this.thresholdMs2 = Math.max(1f, thresholdMs2);
        invalidate();
    }

    public void setActive(boolean active) {
        this.active = active;
        if (!active) {
            currentLevel = 0f;
            peakLevel = 0f;
        }
        invalidate();
    }

    public void pushSample(float magnitudeMs2) {
        long now = System.currentTimeMillis();
        if (magnitudeMs2 > currentLevel) {
            currentLevel = magnitudeMs2;
        }
        if (magnitudeMs2 >= peakLevel || (now - peakTimestamp) > PEAK_HOLD_MS) {
            peakLevel = magnitudeMs2;
            peakTimestamp = now;
        }
        postInvalidateOnAnimation();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);

        float density = getResources().getDisplayMetrics().density;
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        float barHeight = 4f * density;
        float top = (h - barHeight) / 2f;
        float bottom = top + barHeight;
        float radius = barHeight / 2f;

        trackRect.set(0f, top, w, bottom);
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint);

        if (active && currentLevel > 0.25f) {
            float fraction = Math.min(1f, currentLevel / MAX_SCALE_MS2);
            float fillWidth = Math.max(barHeight, w * fraction);
            boolean hit = currentLevel >= thresholdMs2;
            fillPaint.setColor(hit ? colorFillHit : colorFillNormal);
            fillPaint.setAlpha(hit ? 255 : 165);
            fillRect.set(0f, top, fillWidth, bottom);
            canvas.drawRoundRect(fillRect, radius, radius, fillPaint);

            // Smooth decay toward zero
            currentLevel *= DECAY_FACTOR;
            if (currentLevel > 0.4f) {
                postInvalidateOnAnimation();
            } else {
                currentLevel = 0f;
            }
        }

        // Peak-hold marker
        long now = System.currentTimeMillis();
        if (active && peakLevel > 1f && (now - peakTimestamp) < PEAK_HOLD_MS) {
            float peakX = Math.min(w - density, Math.max(density, w * (peakLevel / MAX_SCALE_MS2)));
            boolean peakHit = peakLevel >= thresholdMs2;
            peakPaint.setColor(peakHit ? colorFillHit : colorFillNormal);
            peakPaint.setAlpha(200);
            canvas.drawLine(peakX, top - (2f * density), peakX, bottom + (2f * density), peakPaint);
        }

        // Current trigger threshold marker
        float thresholdX = Math.min(w - (2f * density), Math.max(2f * density, w * (thresholdMs2 / MAX_SCALE_MS2)));
        thresholdPaint.setAlpha(active ? 235 : 110);
        canvas.drawLine(thresholdX, 0f, thresholdX, h, thresholdPaint);
    }
}
