package io.github.lotverp.shaketorch;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.util.Log;

import androidx.core.content.ContextCompat;

/**
 * Quick Settings tile for toggling background shake detection without opening the app.
 */
public class ShakeTileService extends TileService {

    private static final String TAG = "ShakeTileService";

    public static void requestTileUpdate(Context context) {
        try {
            requestListeningState(context, new ComponentName(context, ShakeTileService.class));
        } catch (RuntimeException e) {
            Log.d(TAG, "Tile update request skipped: " + e.getMessage());
        }
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        updateTile(ShakeService.isRunning());
    }

    @Override
    public void onClick() {
        super.onClick();
        SharedPreferences prefs = getSharedPreferences(ShakeService.PREFS_NAME, MODE_PRIVATE);
        Intent serviceIntent = new Intent(this, ShakeService.class);

        if (ShakeService.isRunning()) {
            prefs.edit().putBoolean(ShakeService.DETECTOR_ENABLED_KEY, false).apply();
            stopService(serviceIntent);
            updateTile(false);
            return;
        }

        prefs.edit().putBoolean(ShakeService.DETECTOR_ENABLED_KEY, true).apply();
        try {
            ContextCompat.startForegroundService(this, serviceIntent);
            updateTile(true);
        } catch (IllegalStateException | SecurityException e) {
            Log.e(TAG, "Failed to start ShakeService from Quick Settings tile", e);
            prefs.edit().putBoolean(ShakeService.DETECTOR_ENABLED_KEY, false).apply();
            updateTile(false);
        }
    }

    private void updateTile(boolean active) {
        Tile tile = getQsTile();
        if (tile == null) {
            return;
        }
        tile.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(getString(R.string.tile_label));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.setSubtitle(getString(active ? R.string.tile_state_on : R.string.tile_state_off));
        }
        tile.updateTile();
    }
}
