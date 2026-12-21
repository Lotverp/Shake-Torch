package io.github.lotverp.shaketorch;

import android.app.Activity;

/**
 * No-op update checker for F-Droid builds; updates are delivered by the F-Droid client.
 */
public final class UpdateChecker {

    private UpdateChecker() {}

    public static void checkForUpdates(Activity activity) {
        // Intentionally disabled in F-Droid builds (no INTERNET permission).
    }
}
