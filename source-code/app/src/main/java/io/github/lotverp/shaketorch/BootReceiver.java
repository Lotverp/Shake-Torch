package io.github.lotverp.shaketorch;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.core.content.ContextCompat;

/**
 * Restarts ShakeService after device boot when the user enabled "Start on boot"
 * and left shake detection active before rebooting.
 */
public class BootReceiver extends BroadcastReceiver {

    private static final String TAG = "BootReceiver";

    static boolean shouldStartOnBoot(String action, boolean startOnBoot, boolean detectorEnabled) {
        return Intent.ACTION_BOOT_COMPLETED.equals(action) && startOnBoot && detectorEnabled;
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        SharedPreferences prefs = context.getSharedPreferences(ShakeService.PREFS_NAME, Context.MODE_PRIVATE);
        boolean startOnBoot = prefs.getBoolean(ShakeService.START_ON_BOOT_KEY, ShakeService.DEFAULT_START_ON_BOOT);
        boolean detectorEnabled = prefs.getBoolean(ShakeService.DETECTOR_ENABLED_KEY, false);

        if (!shouldStartOnBoot(intent.getAction(), startOnBoot, detectorEnabled)) {
            return;
        }

        try {
            ContextCompat.startForegroundService(context, new Intent(context, ShakeService.class));
        } catch (IllegalStateException | SecurityException e) {
            Log.e(TAG, "Failed to restart ShakeService on boot", e);
        }
    }
}
