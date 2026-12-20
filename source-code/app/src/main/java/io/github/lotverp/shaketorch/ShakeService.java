package io.github.lotverp.shaketorch;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;

/**
 * Foreground service that listens for two-peak shake gestures and toggles
 * the device flashlight via {@link CameraManager#setTorchMode(String, boolean)}.
 */
public class ShakeService extends Service implements SensorEventListener {

    private static final String TAG = "ShakeService";

    public static final String PREFS_NAME = "ShakeTorchPrefs";
    public static final String SENSITIVITY_KEY = "sensitivity";
    public static final String HAPTIC_KEY = "haptic_feedback";
    public static final int DEFAULT_SENSITIVITY = 4;
    public static final int MAX_SENSITIVITY = 9;
    public static final boolean DEFAULT_HAPTIC = true;
    public static final String ACTION_STOP = "io.github.lotverp.shaketorch.ACTION_STOP";

    private static final int NOTIFICATION_ID = 1;
    private static final long COOLDOWN_MS = 900L;
    private static final long MIN_TIME_BETWEEN_PEAKS_MS = 110L;
    private static final long SHAKE_WINDOW_MS = 550L;
    private static final int REQUIRED_SHAKE_PEAKS = 2;
    private static final float GRAVITY_FILTER_ALPHA = 0.8f;
    private static final String NOTIFICATION_CHANNEL_ID = "SHAKE_CHANNEL";

    // Calibrated linear-acceleration thresholds (m/s², gravity removed).
    // Index 0 = UI "1 / 10" (very hard shake), Index 9 = UI "10 / 10" (lightest shake).
    private static final float[] SHAKE_THRESHOLDS = {
            44.0f, // 1 / 10 - very hard shake
            38.0f, // 2 / 10 - hard shake
            33.0f, // 3 / 10 - firm-hard shake
            28.0f, // 4 / 10 - firm shake
            24.0f, // 5 / 10 - balanced (default)
            20.0f, // 6 / 10 - moderate
            16.5f, // 7 / 10 - moderate-light
            13.5f, // 8 / 10 - light
            10.5f, // 9 / 10 - very light
            7.5f   // 10 / 10 - lightest
    };

    public interface StateListener {
        void onServiceStateChanged(boolean isRunning);

        default void onMotionSample(float magnitudeMs2) {}
    }

    private static volatile boolean running = false;
    private static volatile float cachedSensorMaxRange = 0f;
    private static volatile StateListener stateListener = null;
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private long lastUiSampleTime = 0L;

    public static float getThresholdForSensitivity(int sensitivity) {
        return getEffectiveThreshold(sensitivity, cachedSensorMaxRange);
    }

    /**
     * Maps the 0..MAX_SENSITIVITY slider index to a linear-acceleration threshold (m/s²).
     * On sensors with a narrower range (e.g. ±2g / ±4g on entry-level devices), the curve is
     * proportionally rescaled so every slider notch remains distinct instead of clamping flat.
     */
    public static float getEffectiveThreshold(int sensitivity, float sensorMaxRange) {
        int clamped = Math.max(0, Math.min(MAX_SENSITIVITY, sensitivity));
        float raw = SHAKE_THRESHOLDS[clamped];
        if (sensorMaxRange <= 0f) {
            return raw;
        }
        float maxUsable = sensorMaxRange * 0.90f;
        float topRaw = SHAKE_THRESHOLDS[0];
        if (maxUsable >= topRaw) {
            return raw;
        }
        float bottomRaw = SHAKE_THRESHOLDS[MAX_SENSITIVITY];
        float ratio = (raw - bottomRaw) / (topRaw - bottomRaw);
        float minUsable = Math.min(bottomRaw, maxUsable * 0.45f);
        return minUsable + ratio * (maxUsable - minUsable);
    }

    public static void setStateListener(StateListener listener) {
        stateListener = listener;
    }

    private static void notifyStateChanged(boolean isRunning) {
        StateListener listener = stateListener;
        if (listener != null) {
            mainHandler.post(() -> {
                StateListener current = stateListener;
                if (current != null) {
                    current.onServiceStateChanged(isRunning);
                }
            });
        }
    }

    private SensorManager sensorManager;
    private Sensor motionSensor;
    private boolean usingLinearAcceleration = false;
    private boolean usingWakeUpSensor = false;
    private PowerManager.WakeLock wakeLock;

    private CameraManager cameraManager;
    private String cameraId;
    private boolean isFlashOn = false;

    private Vibrator vibrator;
    private boolean hapticEnabled = DEFAULT_HAPTIC;

    private final float[] gravity = new float[3];
    private boolean gravityInitialized = false;
    private long lastTriggerTime = 0L;
    private long lastPeakTime = 0L;
    private long firstPeakTime = 0L;
    private int shakePeakCount = 0;
    private float shakeThreshold = 24.0f;

    private final CameraManager.TorchCallback torchCallback = new CameraManager.TorchCallback() {
        @Override
        public void onTorchModeChanged(@NonNull String id, boolean enabled) {
            if (id.equals(cameraId)) {
                isFlashOn = enabled;
            }
        }

        @Override
        public void onTorchModeUnavailable(@NonNull String id) {
            if (id.equals(cameraId)) {
                isFlashOn = false;
            }
        }
    };

    public static boolean isRunning() {
        return running;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        notifyStateChanged(true);
        setupCamera();
        setupVibrator();
        setupSensor();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }

        int sensitivity;
        if (intent != null && intent.hasExtra(SENSITIVITY_KEY)) {
            sensitivity = intent.getIntExtra(SENSITIVITY_KEY, DEFAULT_SENSITIVITY);
        } else {
            sensitivity = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .getInt(SENSITIVITY_KEY, DEFAULT_SENSITIVITY);
        }

        if (intent != null && intent.hasExtra(HAPTIC_KEY)) {
            hapticEnabled = intent.getBooleanExtra(HAPTIC_KEY, DEFAULT_HAPTIC);
        } else {
            hapticEnabled = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .getBoolean(HAPTIC_KEY, DEFAULT_HAPTIC);
        }

        sensitivity = Math.max(0, Math.min(MAX_SENSITIVITY, sensitivity));
        float rawThreshold = SHAKE_THRESHOLDS[sensitivity];
        float sensorMaxRange = motionSensor != null ? motionSensor.getMaximumRange() : 0f;
        cachedSensorMaxRange = sensorMaxRange;
        shakeThreshold = getEffectiveThreshold(sensitivity, sensorMaxRange);
        shakePeakCount = 0;
        firstPeakTime = 0L;
        lastPeakTime = 0L;
        lastTriggerTime = 0L;
        Log.d(TAG, "Sensitivity=" + (sensitivity + 1) + "/10 threshold=" + shakeThreshold
                + " (raw=" + rawThreshold + ", sensorMax=" + sensorMaxRange
                + ", linear=" + usingLinearAcceleration
                + ", wakeUp=" + usingWakeUpSensor
                + ", wakeLock=" + (wakeLock != null && wakeLock.isHeld())
                + ", haptic=" + hapticEnabled + ")");

        startForegroundNotification();

        if (cameraId == null || motionSensor == null) {
            Log.w(TAG, "Required hardware unavailable (cameraId=" + cameraId + ", sensor=" + motionSensor + ")");
            stopSelf();
            return START_NOT_STICKY;
        }

        return START_STICKY;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event == null || event.sensor == null) {
            return;
        }

        float x = event.values[0];
        float y = event.values[1];
        float z = event.values[2];

        float filtered;
        if (usingLinearAcceleration) {
            // TYPE_LINEAR_ACCELERATION already removes gravity
            filtered = (float) Math.sqrt(x * x + y * y + z * z);
        } else {
            // Per-axis high-pass filter to isolate linear acceleration from gravity
            if (!gravityInitialized) {
                gravity[0] = x;
                gravity[1] = y;
                gravity[2] = z;
                gravityInitialized = true;
                return;
            }
            gravity[0] = GRAVITY_FILTER_ALPHA * gravity[0] + (1f - GRAVITY_FILTER_ALPHA) * x;
            gravity[1] = GRAVITY_FILTER_ALPHA * gravity[1] + (1f - GRAVITY_FILTER_ALPHA) * y;
            gravity[2] = GRAVITY_FILTER_ALPHA * gravity[2] + (1f - GRAVITY_FILTER_ALPHA) * z;
            float linX = x - gravity[0];
            float linY = y - gravity[1];
            float linZ = z - gravity[2];
            filtered = (float) Math.sqrt(linX * linX + linY * linY + linZ * linZ);
        }

        // Use monotonic sensor event timestamp so batched events retain accurate spacing
        long currentTime = event.timestamp / 1_000_000L;
        StateListener listener = stateListener;
        if (listener != null && (currentTime - lastUiSampleTime) >= 40L) {
            lastUiSampleTime = currentTime;
            final float sample = filtered;
            mainHandler.post(() -> {
                StateListener current = stateListener;
                if (current != null) {
                    current.onMotionSample(sample);
                }
            });
        }

        if ((currentTime - lastTriggerTime) < COOLDOWN_MS) {
            return;
        }

        // Reset partial shake window if too much time has elapsed
        if (shakePeakCount > 0 && (currentTime - firstPeakTime) > SHAKE_WINDOW_MS) {
            shakePeakCount = 0;
            firstPeakTime = 0L;
        }

        if (filtered >= shakeThreshold && (currentTime - lastPeakTime) >= MIN_TIME_BETWEEN_PEAKS_MS) {
            lastPeakTime = currentTime;
            if (shakePeakCount == 0) {
                firstPeakTime = currentTime;
            }
            shakePeakCount++;
            Log.d(TAG, "Shake peak " + shakePeakCount + "/" + REQUIRED_SHAKE_PEAKS
                    + " mag=" + filtered + " threshold=" + shakeThreshold);

            if (shakePeakCount >= REQUIRED_SHAKE_PEAKS) {
                lastTriggerTime = currentTime;
                shakePeakCount = 0;
                firstPeakTime = 0L;
                toggleFlashlight();
            }
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        notifyStateChanged(false);
        turnOffFlashlight();

        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
        releaseWakeLock();
        if (cameraManager != null) {
            cameraManager.unregisterTorchCallback(torchCallback);
        }

        super.onDestroy();
    }

    private void setupSensor() {
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager == null) {
            return;
        }

        // Prefer wake-up sensors so screen-off shake detection does not require a wake lock.
        motionSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION, true);
        if (motionSensor != null) {
            usingLinearAcceleration = true;
            usingWakeUpSensor = true;
        } else {
            motionSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER, true);
            if (motionSensor != null) {
                usingLinearAcceleration = false;
                usingWakeUpSensor = true;
            }
        }

        // Fall back to non-wakeup sensors with a partial wake lock for reliable screen-off triggers.
        if (motionSensor == null) {
            usingWakeUpSensor = false;
            motionSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION);
            if (motionSensor != null) {
                usingLinearAcceleration = true;
            } else {
                motionSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
                usingLinearAcceleration = false;
            }
        }

        if (motionSensor != null) {
            cachedSensorMaxRange = motionSensor.getMaximumRange();
            sensorManager.registerListener(this, motionSensor, SensorManager.SENSOR_DELAY_GAME);
            if (!usingWakeUpSensor) {
                acquireWakeLock();
            }
        }

        gravityInitialized = false;
        gravity[0] = 0f;
        gravity[1] = 0f;
        gravity[2] = 0f;
    }

    private void setupVibrator() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager manager = (VibratorManager) getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            if (manager != null) {
                vibrator = manager.getDefaultVibrator();
            }
        } else {
            vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        }
    }

    private void acquireWakeLock() {
        PowerManager powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (powerManager == null) {
            return;
        }
        if (wakeLock == null) {
            wakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "ShakeTorch:MotionWakeLock"
            );
            wakeLock.setReferenceCounted(false);
        }
        if (!wakeLock.isHeld()) {
            wakeLock.acquire();
        }
    }

    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
    }

    private void setupCamera() {
        cameraManager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        if (cameraManager == null) {
            return;
        }

        cameraId = findFlashCameraId();
        if (cameraId != null) {
            cameraManager.registerTorchCallback(torchCallback, new Handler(Looper.getMainLooper()));
        }
    }

    private String findFlashCameraId() {
        try {
            String fallbackId = null;
            for (String id : cameraManager.getCameraIdList()) {
                CameraCharacteristics characteristics = cameraManager.getCameraCharacteristics(id);
                Boolean hasFlash = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (!Boolean.TRUE.equals(hasFlash)) {
                    continue;
                }

                Integer lensFacing = characteristics.get(CameraCharacteristics.LENS_FACING);
                if (lensFacing != null && lensFacing == CameraCharacteristics.LENS_FACING_BACK) {
                    return id;
                }
                if (fallbackId == null) {
                    fallbackId = id;
                }
            }
            return fallbackId;
        } catch (CameraAccessException | IllegalArgumentException e) {
            Log.e(TAG, "Failed to find camera with flash", e);
            return null;
        }
    }

    private void startForegroundNotification() {
        createNotificationChannel();

        Intent notificationIntent = new Intent(this, MainActivity.class);
        notificationIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this,
                0,
                notificationIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent stopIntent = new Intent(this, ShakeService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPendingIntent = PendingIntent.getService(
                this,
                1,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Notification notification = new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                .setContentTitle(getString(R.string.notification_title))
                .setContentText(getString(R.string.notification_text))
                .setSmallIcon(R.drawable.ic_flashlight_notification)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .setSilent(true)
                .addAction(0, getString(R.string.notification_action_stop), stopPendingIntent)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void toggleFlashlight() {
        if (cameraManager == null || cameraId == null) {
            return;
        }
        try {
            boolean targetState = !isFlashOn;
            cameraManager.setTorchMode(cameraId, targetState);
            isFlashOn = targetState;
            triggerHapticFeedback(targetState);
        } catch (CameraAccessException | IllegalArgumentException e) {
            Log.e(TAG, "Failed to toggle flashlight", e);
        }
    }

    private void triggerHapticFeedback(boolean turnedOn) {
        if (!hapticEnabled || vibrator == null || !vibrator.hasVibrator()) {
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                VibrationEffect effect;
                if (turnedOn) {
                    effect = VibrationEffect.createOneShot(65L, VibrationEffect.DEFAULT_AMPLITUDE);
                } else {
                    long[] timings = {0L, 40L, 60L, 40L};
                    effect = VibrationEffect.createWaveform(timings, -1);
                }
                vibrator.vibrate(effect);
            } else {
                if (turnedOn) {
                    vibrator.vibrate(65L);
                } else {
                    long[] timings = {0L, 40L, 60L, 40L};
                    vibrator.vibrate(timings, -1);
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Failed to trigger haptic feedback", e);
        }
    }

    private void turnOffFlashlight() {
        if (!isFlashOn || cameraManager == null || cameraId == null) {
            return;
        }
        try {
            cameraManager.setTorchMode(cameraId, false);
            isFlashOn = false;
        } catch (CameraAccessException | IllegalArgumentException e) {
            Log.e(TAG, "Failed to turn off flashlight", e);
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel serviceChannel = new NotificationChannel(
                    NOTIFICATION_CHANNEL_ID,
                    getString(R.string.notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(serviceChannel);
            }
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}
}
