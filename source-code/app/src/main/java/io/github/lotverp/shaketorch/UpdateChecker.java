package io.github.lotverp.shaketorch;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Checks GitHub Releases for a newer version of Shake Torch.
 * Both the popup dialog and notification are intentionally always in English.
 */
public final class UpdateChecker {

    private static final String TAG = "UpdateChecker";
    private static final String RELEASES_API_URL =
            "https://api.github.com/repos/Lotverp/Shake-Torch/releases/latest";
    private static final String PREF_LAST_NOTIFIED_VERSION = "last_notified_version";
    private static final String UPDATE_CHANNEL_ID = "UPDATE_CHANNEL";
    private static final int UPDATE_NOTIFICATION_ID = 2;
    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int READ_TIMEOUT_MS = 5000;

    private static final ExecutorService executor = Executors.newSingleThreadExecutor();
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    private UpdateChecker() {}

    public static void checkForUpdates(Activity activity) {
        final Context appContext = activity.getApplicationContext();
        final String currentVersion = getCurrentVersionName(appContext);

        executor.execute(() -> {
            ReleaseInfo latest = fetchLatestRelease();
            if (latest == null) {
                return;
            }
            if (!isNewerVersion(latest.version, currentVersion)) {
                return;
            }

            mainHandler.post(() -> {
                showUpdateNotificationOnce(appContext, latest);
                if (!activity.isFinishing() && !activity.isDestroyed()) {
                    showUpdateDialog(activity, currentVersion, latest);
                }
            });
        });
    }

    private static ReleaseInfo fetchLatestRelease() {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(RELEASES_API_URL);
            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "ShakeTorch-Android");

            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return null;
            }

            StringBuilder body = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(connection.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    body.append(line);
                }
            }

            JSONObject json = new JSONObject(body.toString());
            String tagName = json.optString("tag_name", "").trim();
            String htmlUrl = json.optString("html_url", "").trim();
            if (tagName.isEmpty() || htmlUrl.isEmpty()) {
                return null;
            }

            return new ReleaseInfo(normalizeVersion(tagName), htmlUrl);
        } catch (Exception e) {
            Log.d(TAG, "Update check skipped: " + e.getMessage());
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static void showUpdateDialog(Activity activity, String currentVersion, ReleaseInfo latest) {
        new MaterialAlertDialogBuilder(activity, R.style.ThemeOverlay_ShakeTorch_Dialog)
                .setTitle("Update Available")
                .setMessage("Shake Torch v" + latest.version + " is now available (you are on v"
                        + currentVersion + ").\n\nWould you like to download it?")
                .setPositiveButton("Download", (dialog, which) -> openReleaseUrl(activity, latest.url))
                .setNegativeButton("Later", null)
                .show();
    }

    private static void showUpdateNotificationOnce(Context context, ReleaseInfo latest) {
        SharedPreferences prefs = context.getSharedPreferences(ShakeService.PREFS_NAME, Context.MODE_PRIVATE);
        String lastNotified = prefs.getString(PREF_LAST_NOTIFIED_VERSION, "");
        if (latest.version.equals(lastNotified)) {
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }

        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) {
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    UPDATE_CHANNEL_ID,
                    "App Updates",
                    NotificationManager.IMPORTANCE_DEFAULT
            );
            manager.createNotificationChannel(channel);
        }

        Intent openIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(latest.url));
        PendingIntent pendingIntent = PendingIntent.getActivity(
                context,
                2,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Notification notification = new NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_flashlight_notification)
                .setContentTitle("Shake Torch Update Available")
                .setContentText("Version v" + latest.version + " is out. Tap to download.")
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build();

        manager.notify(UPDATE_NOTIFICATION_ID, notification);
        prefs.edit().putString(PREF_LAST_NOTIFIED_VERSION, latest.version).apply();
    }

    private static void openReleaseUrl(Activity activity, String url) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException ignored) {
            // No browser available on device
        }
    }

    private static String getCurrentVersionName(Context context) {
        try {
            String name = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0)
                    .versionName;
            return name != null ? normalizeVersion(name) : "0";
        } catch (PackageManager.NameNotFoundException e) {
            return "0";
        }
    }

    private static String normalizeVersion(String raw) {
        String trimmed = raw.trim();
        if (trimmed.startsWith("v") || trimmed.startsWith("V")) {
            trimmed = trimmed.substring(1);
        }
        return trimmed;
    }

    static boolean isNewerVersion(String remote, String current) {
        String[] remoteParts = remote.split("\\.");
        String[] currentParts = current.split("\\.");
        int length = Math.max(remoteParts.length, currentParts.length);

        for (int i = 0; i < length; i++) {
            int r = i < remoteParts.length ? parsePart(remoteParts[i]) : 0;
            int c = i < currentParts.length ? parsePart(currentParts[i]) : 0;
            if (r != c) {
                return r > c;
            }
        }
        return false;
    }

    private static int parsePart(String part) {
        try {
            return Integer.parseInt(part.replaceAll("[^0-9]", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static final class ReleaseInfo {
        final String version;
        final String url;

        ReleaseInfo(String version, String url) {
            this.version = version;
            this.url = url;
        }
    }
}
