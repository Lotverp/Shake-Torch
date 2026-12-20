package io.github.lotverp.shaketorch;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import com.google.android.material.slider.Slider;
import com.google.android.material.switchmaterial.SwitchMaterial;

/**
 * Single-screen control panel for Shake Torch.
 * Allows toggling background shake detection, calibrating sensitivity,
 * and previewing live impulse magnitude against the active threshold.
 */
public class MainActivity extends AppCompatActivity implements ShakeService.StateListener {

    private static final String GITHUB_URL = "https://github.com/Lotverp/Shake-Torch";
    private static final String DONATE_URL = "https://buymeacoffee.com/lotverp";

    private View powerButtonContainer;
    private TorchDialView torchDialView;
    private View powerButtonCore;
    private ImageView powerIcon;
    private TextView statusTitleText;
    private TextView statusSubtitleText;

    private TextView sensitivityDescriptorText;
    private TextView sensitivityValueText;
    private TextView thresholdLabelText;
    private Slider sensitivitySlider;
    private ImpulseMeterView impulseMeterView;
    private SwitchMaterial hapticSwitch;

    private SpringAnimation scaleXSpring;
    private SpringAnimation scaleYSpring;

    private SharedPreferences sharedPreferences;
    private boolean isServiceActive = false;
    private boolean pendingStart = false;
    private int currentSensitivity = ShakeService.DEFAULT_SENSITIVITY;
    private boolean hapticEnabled = ShakeService.DEFAULT_HAPTIC;

    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (!granted) {
                    Toast.makeText(this, R.string.toast_notifications_denied, Toast.LENGTH_SHORT).show();
                }
                startShakeService();
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        sharedPreferences = getSharedPreferences(ShakeService.PREFS_NAME, MODE_PRIVATE);

        setupViews();
        setupSprings();
        setupListeners();
        UpdateChecker.checkForUpdates(this);
    }

    @Override
    protected void onStart() {
        super.onStart();
        ShakeService.setStateListener(this);
        syncServiceState();
    }

    @Override
    protected void onStop() {
        ShakeService.setStateListener(null);
        // Cancel any pending press animation when tearing down the view hierarchy
        if (scaleXSpring != null) {
            scaleXSpring.cancel();
        }
        if (scaleYSpring != null) {
            scaleYSpring.cancel();
        }
        super.onStop();
    }

    @Override
    public void onServiceStateChanged(boolean isRunning) {
        if (isRunning) {
            pendingStart = false;
        }
        updateUI(isRunning);
        updateSensitivityUI(currentSensitivity, false);
    }

    @Override
    public void onMotionSample(float magnitudeMs2) {
        if (impulseMeterView != null && isServiceActive) {
            impulseMeterView.pushSample(magnitudeMs2);
        }
    }

    private void setupViews() {
        powerButtonContainer = findViewById(R.id.powerButtonContainer);
        torchDialView = findViewById(R.id.torchDialView);
        powerButtonCore = findViewById(R.id.powerButtonCore);
        powerIcon = findViewById(R.id.powerIcon);
        statusTitleText = findViewById(R.id.statusTitleText);
        statusSubtitleText = findViewById(R.id.statusSubtitleText);

        sensitivityDescriptorText = findViewById(R.id.sensitivityDescriptorText);
        sensitivityValueText = findViewById(R.id.sensitivityValueText);
        thresholdLabelText = findViewById(R.id.thresholdLabelText);
        sensitivitySlider = findViewById(R.id.sensitivitySlider);
        impulseMeterView = findViewById(R.id.impulseMeterView);
        hapticSwitch = findViewById(R.id.hapticSwitch);

        int savedSensitivity = sharedPreferences.getInt(
                ShakeService.SENSITIVITY_KEY,
                ShakeService.DEFAULT_SENSITIVITY
        );
        currentSensitivity = Math.max(0, Math.min(ShakeService.MAX_SENSITIVITY, savedSensitivity));
        sensitivitySlider.setValue(currentSensitivity + 1f);
        updateSensitivityUI(currentSensitivity, false);

        hapticEnabled = sharedPreferences.getBoolean(
                ShakeService.HAPTIC_KEY,
                ShakeService.DEFAULT_HAPTIC
        );
        hapticSwitch.setChecked(hapticEnabled);
    }

    private void setupSprings() {
        scaleXSpring = new SpringAnimation(powerButtonCore, DynamicAnimation.SCALE_X, 1f);
        scaleYSpring = new SpringAnimation(powerButtonCore, DynamicAnimation.SCALE_Y, 1f);

        SpringForce springForceX = new SpringForce(1f)
                .setStiffness(SpringForce.STIFFNESS_MEDIUM)
                .setDampingRatio(SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY);
        SpringForce springForceY = new SpringForce(1f)
                .setStiffness(SpringForce.STIFFNESS_MEDIUM)
                .setDampingRatio(SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY);

        scaleXSpring.setSpring(springForceX);
        scaleYSpring.setSpring(springForceY);
    }

    private void setupListeners() {
        powerButtonContainer.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            triggerSpringPulse();

            if (isServiceActive || pendingStart) {
                stopShakeService();
            } else {
                requestNotificationPermissionAndStartService();
            }
        });

        sensitivitySlider.addOnChangeListener((slider, value, fromUser) -> {
            int sensitivity = Math.round(value) - 1;
            if (sensitivity != currentSensitivity) {
                currentSensitivity = sensitivity;
                if (fromUser) {
                    slider.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                }
                updateSensitivityUI(sensitivity, true);
            }
        });

        sensitivitySlider.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override
            public void onStartTrackingTouch(@NonNull Slider slider) {}

            @Override
            public void onStopTrackingTouch(@NonNull Slider slider) {
                int sensitivity = Math.round(slider.getValue()) - 1;
                currentSensitivity = sensitivity;
                sharedPreferences.edit()
                        .putInt(ShakeService.SENSITIVITY_KEY, sensitivity)
                        .apply();
                if (ShakeService.isRunning()) {
                    startShakeService();
                }
            }
        });

        hapticSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            hapticEnabled = isChecked;
            sharedPreferences.edit()
                    .putBoolean(ShakeService.HAPTIC_KEY, isChecked)
                    .apply();
            if (isChecked) {
                buttonView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            }
            if (ShakeService.isRunning()) {
                startShakeService();
            }
        });

        findViewById(R.id.githubButton).setOnClickListener(v -> openUrl(GITHUB_URL));
        findViewById(R.id.donateButton).setOnClickListener(v -> openUrl(DONATE_URL));
    }

    private void triggerSpringPulse() {
        scaleXSpring.cancel();
        scaleYSpring.cancel();
        powerButtonCore.setScaleX(0.90f);
        powerButtonCore.setScaleY(0.90f);
        scaleXSpring.animateToFinalPosition(1f);
        scaleYSpring.animateToFinalPosition(1f);
    }

    private void syncServiceState() {
        boolean running = ShakeService.isRunning();
        if (running) {
            pendingStart = false;
            updateUI(true);
        } else if (!pendingStart) {
            updateUI(false);
        }
    }

    private void updateSensitivityUI(int sensitivity, boolean animate) {
        int displayValue = sensitivity + 1;
        int displayMax = ShakeService.MAX_SENSITIVITY + 1;
        sensitivityValueText.setText(getString(R.string.sensitivity_value_format, displayValue, displayMax));

        int descriptorRes;
        if (sensitivity <= 2) {
            descriptorRes = R.string.sensitivity_low;
        } else if (sensitivity <= 6) {
            descriptorRes = R.string.sensitivity_medium;
        } else {
            descriptorRes = R.string.sensitivity_high;
        }
        sensitivityDescriptorText.setText(descriptorRes);

        float threshold = ShakeService.getThresholdForSensitivity(sensitivity);
        thresholdLabelText.setText(getString(R.string.meter_threshold_format, threshold));
        impulseMeterView.setThreshold(threshold);
        torchDialView.setSensitivityFraction(displayValue / (float) displayMax, animate);
    }

    private void openUrl(String url) {
        Intent browserIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        try {
            startActivity(browserIntent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.toast_no_browser, Toast.LENGTH_SHORT).show();
        }
    }

    private void requestNotificationPermissionAndStartService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
        } else {
            startShakeService();
        }
    }

    private void startShakeService() {
        pendingStart = true;
        Intent serviceIntent = new Intent(this, ShakeService.class);
        serviceIntent.putExtra(ShakeService.SENSITIVITY_KEY, currentSensitivity);
        serviceIntent.putExtra(ShakeService.HAPTIC_KEY, hapticEnabled);
        ContextCompat.startForegroundService(this, serviceIntent);
        updateUI(true);
    }

    private void stopShakeService() {
        pendingStart = false;
        Intent serviceIntent = new Intent(this, ShakeService.class);
        stopService(serviceIntent);
        updateUI(false);
    }

    private void updateUI(boolean active) {
        isServiceActive = active;

        torchDialView.setActive(active);
        impulseMeterView.setActive(active);

        if (active) {
            powerButtonCore.setBackgroundResource(R.drawable.bg_power_core_active);
            powerIcon.setImageResource(R.drawable.ic_power_torch_active);
            powerIcon.setColorFilter(ContextCompat.getColor(this, R.color.bg_primary));

            statusTitleText.setText(R.string.status_active);
            statusSubtitleText.setText(R.string.status_subtitle_active);
            sensitivityValueText.setTextColor(ContextCompat.getColor(this, R.color.accent_amber));
        } else {
            powerButtonCore.setBackgroundResource(R.drawable.bg_power_core_inactive);
            powerIcon.setImageResource(R.drawable.ic_power_torch);
            powerIcon.setColorFilter(ContextCompat.getColor(this, R.color.text_secondary));

            statusTitleText.setText(R.string.status_disabled);
            statusSubtitleText.setText(R.string.status_subtitle_disabled);
            sensitivityValueText.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        }
    }
}
