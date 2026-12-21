package io.github.lotverp.shaketorch;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

/**
 * Foreground service that listens for two-peak shake gestures and toggles
 * the device flashlight via {@link CameraManager#setTorchMode(String, boolean)}.
 * Reads configuration exclusively from {@link #PREFS_NAME} SharedPreferences.
 */
public class ShakeService extends Service implements SensorEventListener {

    private static final String TAG = "ShakeService";

    public static final String PREFS_NAME = "ShakeTorchPrefs";
    public static final String SENSITIVITY_KEY = "sensitivity";
    public static final String HAPTIC_KEY = "haptic_feedback";
    public static final String POCKET_DETECTION_KEY = "pocket_detection";
    public static final String START_ON_BOOT_KEY = "start_on_boot";
    public static final String DETECTOR_ENABLED_KEY = "detector_enabled";
    public static final int DEFAULT_SENSITIVITY = 4;
    public static final int MAX_SENSITIVITY = 9;
    public static final boolean DEFAULT_HAPTIC = true;
    public static final boolean DEFAULT_POCKET_DETECTION = true;
    public static final boolean DEFAULT_START_ON_BOOT = false;
    public static final String ACTION_STOP = "io.github.lotverp.shaketorch.ACTION_STOP";

    private static final int NOTIFICATION_ID = 1;
    private static final long COOLDOWN_MS = 900L;
    private static final long MIN_TIME_BETWEEN_PEAKS_MS = 110L;
    private static final long SHAKE_WINDOW_MS = 550L;
    private static final int REQUIRED_SHAKE_PEAKS = 2;
    private static final float PEAK_RESET_RATIO = 0.5f;
    private static final float GRAVITY_FILTER_ALPHA = 0.8f;
    private static final long HAPTIC_ON_MS = 65L;
    private static final long[] HAPTIC_OFF_PATTERN = {0L, 40L, 60L, 40L};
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

    private SharedPreferences sharedPreferences;
    private SensorManager sensorManager;
    private Sensor motionSensor;
    private Sensor proximitySensor;
    private boolean motionRegistered = false;
    private boolean proximityRegistered = false;
    private boolean usingLinearAcceleration = false;
    private boolean usingWakeUpSensor = false;
    private PowerManager.WakeLock wakeLock;

    private CameraManager cameraManager;
    private String cameraId;
    private boolean isFlashOn = false;
    private boolean turnedOnByService = false;

    private Vibrator vibrator;
    private boolean hapticEnabled = DEFAULT_HAPTIC;
    private boolean pocketDetectionEnabled = DEFAULT_POCKET_DETECTION;
    private volatile boolean isProximityNear = false;

    private final float[] gravity = new float[3];
    private boolean gravityInitialized = false;
    private boolean peakArmed = true;
    private long lastUiSampleTime = 0L;
    private long lastTriggerTime = 0L;
    private long lastPeakTime = 0L;
    private long firstPeakTime = 0L;
    private int shakePeakCount = 0;
    private float shakeThreshold = SHAKE_THRESHOLDS[DEFAULT_SENSITIVITY];

    private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener =
            (prefs, key) -> {
                if (SENSITIVITY_KEY.equals(key) || HAPTIC_KEY.equals(key) || POCKET_DETECTION_KEY.equals(key)) {
                    applyPreferences(prefs, true);
                }
            };

    private final SensorEventListener proximityListener = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent event) {
            if (event == null || event.sensor == null || event.values == null || event.values.length == 0) {
                return;
            }
            float maxRange = event.sensor.getMaximumRange();
            boolean near = isProximityCovered(event.values[0], maxRange);
            if (near != isProximityNear) {
                isProximityNear = near;
                Log.d(TAG, "Proximity changed: near=" + near
                        + " (distance=" + event.values[0] + ", maxRange=" + maxRange + ")");
            }
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {}
    };

    private final CameraManager.TorchCallback torchCallback = new CameraManager.TorchCallback() {
        @Override
        public void onTorchModeChanged(@NonNull String id, boolean enabled) {
            if (id.equals(cameraId)) {
                isFlashOn = enabled;
                if (!enabled) {
                    turnedOnByService = false;
                }
            }
        }

        @Override
        public void onTorchModeUnavailable(@NonNull String id) {
            if (id.equals(cameraId)) {
                isFlashOn = false;
                turnedOnByService = false;
            }
        }
    };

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
        if (sensorMaxRange <= 0f || Float.isNaN(sensorMaxRange)) {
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

    /**
     * Returns true when a proximity sensor reading indicates an object covering the sensor.
     */
    public static boolean isProximityCovered(float distanceCm, float maxRangeCm) {
        if (Float.isNaN(distanceCm) || distanceCm < 0f) {
            return false;
        }
        if (maxRangeCm > 0f) {
            return distanceCm < Math.min(maxRangeCm, 5.0f);
        }
        return distanceCm < 1.0f;
    }

    @Nullable
    public static Sensor findProximitySensor(@Nullable SensorManager manager) {
        if (manager == null) {
            return null;
        }
        Sensor sensor = manager.getDefaultSensor(Sensor.TYPE_PROXIMITY, true);
        if (sensor == null) {
            sensor = manager.getDefaultSensor(Sensor.TYPE_PROXIMITY);
        }
        return sensor;
    }

    public static float getMotionSensorMaxRange(@Nullable SensorManager manager) {
        if (manager == null) {
            return 0f;
        }
        Sensor sensor = selectMotionSensor(manager).sensor;
        float maxRange = sensor != null ? sensor.getMaximumRange() : 0f;
        if (maxRange > 0f) {
            cachedSensorMaxRange = maxRange;
        }
        return maxRange;
    }

    private static MotionSensorChoice selectMotionSensor(@NonNull SensorManager manager) {
        // Prefer wake-up sensors so screen-off shake detection does not require a wake lock.
        Sensor sensor = manager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION, true);
        if (sensor != null) {
            return new MotionSensorChoice(sensor, true, true);
        }
        sensor = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER, true);
        if (sensor != null) {
            return new MotionSensorChoice(sensor, false, true);
        }
        // Fall back to non-wakeup sensors with a partial wake lock for reliable screen-off triggers.
        sensor = manager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION);
        if (sensor != null) {
            return new MotionSensorChoice(sensor, true, false);
        }
        sensor = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        return new MotionSensorChoice(sensor, false, false);
    }

    public static void setStateListener(@Nullable StateListener listener) {
        stateListener = listener;
    }

    private static void notifyStateChanged(boolean isRunning) {
        StateListener listener = stateListener;
        if (listener != null) {
            listener.onServiceStateChanged(isRunning);
        }
    }

    public static boolean isRunning() {
        return running;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        sharedPreferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        setupCamera();
        setupVibrator();
        prepareSensors();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            sharedPreferences.edit().putBoolean(DETECTOR_ENABLED_KEY, false).apply();
            stopSelf();
            return START_NOT_STICKY;
        }

        if (!startForegroundNotification()) {
            stopSelf();
            return START_NOT_STICKY;
        }

        if (cameraId == null || motionSensor == null) {
            Log.w(TAG, "Required hardware unavailable (cameraId=" + cameraId + ", sensor=" + motionSensor + ")");
            stopSelf();
            return START_NOT_STICKY;
        }

        applyPreferences(sharedPreferences, false);

        if (!motionRegistered && !registerMotionSensor()) {
            Log.w(TAG, "Failed to register motion sensor");
            stopSelf();
            return START_NOT_STICKY;
        }

        if (!running) {
            sharedPreferences.registerOnSharedPreferenceChangeListener(prefsListener);
            running = true;
            notifyStateChanged(true);
            ShakeTileService.requestTileUpdate(this);
            Log.d(TAG, "Detector started (wakeUp=" + usingWakeUpSensor
                    + ", wakeLock=" + (wakeLock != null && wakeLock.isHeld()) + ")");
        }

        return START_STICKY;
    }

    private void applyPreferences(SharedPreferences prefs, boolean isLiveUpdate) {
        int sensitivity = prefs.getInt(SENSITIVITY_KEY, DEFAULT_SENSITIVITY);
        sensitivity = Math.max(0, Math.min(MAX_SENSITIVITY, sensitivity));
        hapticEnabled = prefs.getBoolean(HAPTIC_KEY, DEFAULT_HAPTIC);
        pocketDetectionEnabled = prefs.getBoolean(POCKET_DETECTION_KEY, DEFAULT_POCKET_DETECTION);

        float rawThreshold = SHAKE_THRESHOLDS[sensitivity];
        float sensorMaxRange = motionSensor != null ? motionSensor.getMaximumRange() : 0f;
        if (sensorMaxRange > 0f) {
            cachedSensorMaxRange = sensorMaxRange;
        }
        shakeThreshold = getEffectiveThreshold(sensitivity, sensorMaxRange);
        if (!isLiveUpdate) {
            resetPeakState();
        }
        updateProximitySensorRegistration();

        Log.d(TAG, "Sensitivity=" + (sensitivity + 1) + "/10 threshold=" + shakeThreshold
                + " (raw=" + rawThreshold + ", sensorMax=" + sensorMaxRange
                + ", linear=" + usingLinearAcceleration
                + ", wakeUp=" + usingWakeUpSensor
                + ", haptic=" + hapticEnabled
                + ", pocket=" + pocketDetectionEnabled
                + ", hasProximity=" + (proximitySensor != null) + ")");
    }

    private void resetPeakState() {
        shakePeakCount = 0;
        firstPeakTime = 0L;
        lastPeakTime = 0L;
        peakArmed = true;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event == null || event.sensor == null || event.values == null || event.values.length < 3) {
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
        if (currentTime < lastPeakTime || currentTime < lastTriggerTime || currentTime < lastUiSampleTime) {
            resetPeakState();
            lastTriggerTime = 0L;
            lastUiSampleTime = 0L;
        }

        StateListener listener = stateListener;
        if (listener != null && (currentTime - lastUiSampleTime) >= 40L) {
            lastUiSampleTime = currentTime;
            listener.onMotionSample(filtered);
        }

        // Suppress accidental OFF->ON triggers in pockets, while still allowing shaking the torch OFF.
        if (pocketDetectionEnabled && isProximityNear && !isFlashOn) {
            resetPeakState();
            return;
        }

        if ((currentTime - lastTriggerTime) < COOLDOWN_MS) {
            return;
        }

        // Reset partial shake window if too much time has elapsed
        if (shakePeakCount > 0 && (currentTime - firstPeakTime) > SHAKE_WINDOW_MS) {
            resetPeakState();
        }

        if (filtered < shakeThreshold * PEAK_RESET_RATIO) {
            peakArmed = true;
        }

        if (peakArmed && filtered >= shakeThreshold && (currentTime - lastPeakTime) >= MIN_TIME_BETWEEN_PEAKS_MS) {
            peakArmed = false;
            lastPeakTime = currentTime;
            if (shakePeakCount == 0) {
                firstPeakTime = currentTime;
            }
            shakePeakCount++;
            Log.d(TAG, "Shake peak " + shakePeakCount + "/" + REQUIRED_SHAKE_PEAKS
                    + " mag=" + filtered + " threshold=" + shakeThreshold);

            if (shakePeakCount >= REQUIRED_SHAKE_PEAKS) {
                lastTriggerTime = currentTime;
                resetPeakState();
                toggleFlashlight();
            }
        }
    }

    @Override
    public void onDestroy() {
        boolean wasRunning = running;
        running = false;
        if (sharedPreferences != null) {
            sharedPreferences.unregisterOnSharedPreferenceChangeListener(prefsListener);
        }
        if (wasRunning) {
            notifyStateChanged(false);
            ShakeTileService.requestTileUpdate(this);
        }
        if (turnedOnByService) {
            turnOffFlashlight();
        }

        if (sensorManager != null) {
            if (motionRegistered) {
                sensorManager.unregisterListener(this);
                motionRegistered = false;
            }
            if (proximityRegistered) {
                sensorManager.unregisterListener(proximityListener);
                proximityRegistered = false;
            }
        }
        isProximityNear = false;
        releaseWakeLock();
        if (cameraManager != null) {
            cameraManager.unregisterTorchCallback(torchCallback);
        }

        super.onDestroy();
    }

    private void prepareSensors() {
        if (sensorManager == null) {
            return;
        }
        MotionSensorChoice choice = selectMotionSensor(sensorManager);
        motionSensor = choice.sensor;
        usingLinearAcceleration = choice.isLinearAcceleration;
        usingWakeUpSensor = choice.isWakeUp;
        if (motionSensor != null) {
            cachedSensorMaxRange = motionSensor.getMaximumRange();
        }
        proximitySensor = findProximitySensor(sensorManager);
    }

    private boolean registerMotionSensor() {
        if (sensorManager == null || motionSensor == null) {
            return false;
        }
        gravityInitialized = false;
        gravity[0] = 0f;
        gravity[1] = 0f;
        gravity[2] = 0f;

        boolean registered = sensorManager.registerListener(this, motionSensor, SensorManager.SENSOR_DELAY_GAME);
        motionRegistered = registered;
        if (registered && !usingWakeUpSensor) {
            acquireWakeLock();
        }
        return registered;
    }

    private void updateProximitySensorRegistration() {
        if (sensorManager == null || proximitySensor == null) {
            proximityRegistered = false;
            isProximityNear = false;
            return;
        }
        if (pocketDetectionEnabled && !proximityRegistered) {
            isProximityNear = false;
            proximityRegistered = sensorManager.registerListener(
                    proximityListener,
                    proximitySensor,
                    SensorManager.SENSOR_DELAY_NORMAL
            );
        } else if (!pocketDetectionEnabled && proximityRegistered) {
            sensorManager.unregisterListener(proximityListener);
            proximityRegistered = false;
            isProximityNear = false;
        }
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

    // Only acquired as a fallback when no hardware wake-up motion sensor exists; released in onDestroy().
    @SuppressLint("WakelockTimeout")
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
            cameraManager.registerTorchCallback(torchCallback, null);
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
        } catch (CameraAccessException | IllegalArgumentException | SecurityException e) {
            Log.e(TAG, "Failed to find camera with flash", e);
            return null;
        }
    }

    private boolean startForegroundNotification() {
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

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
            return true;
        } catch (IllegalStateException | SecurityException e) {
            Log.e(TAG, "Failed to start foreground service", e);
            return false;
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
            turnedOnByService = targetState;
            triggerHapticFeedback(targetState);
        } catch (CameraAccessException | IllegalArgumentException | SecurityException e) {
            Log.e(TAG, "Failed to toggle flashlight", e);
        }
    }

    private void triggerHapticFeedback(boolean turnedOn) {
        if (!hapticEnabled || vibrator == null || !vibrator.hasVibrator()) {
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                VibrationEffect effect = turnedOn
                        ? VibrationEffect.createOneShot(HAPTIC_ON_MS, VibrationEffect.DEFAULT_AMPLITUDE)
                        : VibrationEffect.createWaveform(HAPTIC_OFF_PATTERN, -1);
                VibrationAttributes attrs = VibrationAttributes.createForUsage(
                        VibrationAttributes.USAGE_HARDWARE_FEEDBACK
                );
                vibrator.vibrate(effect, attrs);
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                VibrationEffect effect = turnedOn
                        ? VibrationEffect.createOneShot(HAPTIC_ON_MS, VibrationEffect.DEFAULT_AMPLITUDE)
                        : VibrationEffect.createWaveform(HAPTIC_OFF_PATTERN, -1);
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build();
                vibrator.vibrate(effect, attrs);
            } else if (turnedOn) {
                vibrator.vibrate(HAPTIC_ON_MS);
            } else {
                vibrator.vibrate(HAPTIC_OFF_PATTERN, -1);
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
            turnedOnByService = false;
        } catch (CameraAccessException | IllegalArgumentException | SecurityException e) {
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

    private static final class MotionSensorChoice {
        final Sensor sensor;
        final boolean isLinearAcceleration;
        final boolean isWakeUp;

        MotionSensorChoice(Sensor sensor, boolean isLinearAcceleration, boolean isWakeUp) {
            this.sensor = sensor;
            this.isLinearAcceleration = isLinearAcceleration;
            this.isWakeUp = isWakeUp;
        }
    }
}
