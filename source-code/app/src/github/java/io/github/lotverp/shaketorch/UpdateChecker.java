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
import android.view.WindowManager;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Checks GitHub Releases for a newer version of Shake Torch (github flavor only).
 * Throttled to at most once every 24 hours.
 */
public final class UpdateChecker {

    private static final String TAG = "UpdateChecker";
    private static final String RELEASES_API_URL =
            "https://api.github.com/repos/Lotverp/Shake-Torch/releases/latest";
    private static final String ALLOWED_HOST = "github.com";
    private static final String ALLOWED_PATH_PREFIX = "/Lotverp/Shake-Torch/releases/";
    private static final String PREF_LAST_NOTIFIED_VERSION = "last_notified_version";
    private static final String PREF_LAST_CHECK_MS = "last_update_check_ms";
    private static final String UPDATE_CHANNEL_ID = "UPDATE_CHANNEL";
    private static final int UPDATE_NOTIFICATION_ID = 2;
    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int READ_TIMEOUT_MS = 5000;
    private static final int MAX_RESPONSE_BYTES = 128 * 1024;
    private static final long CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L;

    private static final ExecutorService executor = Executors.newSingleThreadExecutor();

    private UpdateChecker() {}

    public static void checkForUpdates(Activity activity) {
        final Context appContext = activity.getApplicationContext();
        final SharedPreferences prefs = appContext.getSharedPreferences(ShakeService.PREFS_NAME, Context.MODE_PRIVATE);
        final long nowMs = System.currentTimeMillis();
        final long lastCheckMs = prefs.getLong(PREF_LAST_CHECK_MS, 0L);
        if (lastCheckMs > 0L && nowMs >= lastCheckMs && (nowMs - lastCheckMs) < CHECK_INTERVAL_MS) {
            return;
        }
        prefs.edit().putLong(PREF_LAST_CHECK_MS, nowMs).apply();

        final String currentVersion = getCurrentVersionName(appContext);
        final WeakReference<Activity> activityRef = new WeakReference<>(activity);

        executor.execute(() -> {
            ReleaseInfo latest = fetchLatestRelease();
            if (latest == null) {
                return;
            }
            if (!isNewerVersion(latest.version, currentVersion)) {
                return;
            }

            new Handler(Looper.getMainLooper()).post(() -> {
                Activity target = activityRef.get();
                boolean dialogShown = false;
                if (target != null && !target.isFinishing() && !target.isDestroyed()) {
                    dialogShown = showUpdateDialog(target, currentVersion, latest);
                }
                if (!dialogShown) {
                    showUpdateNotificationOnce(appContext, latest);
                }
            });
        });
    }

    private static ReleaseInfo fetchLatestRelease() {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(RELEASES_API_URL);
            connection = (HttpURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "ShakeTorch-Android");

            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return null;
            }

            String body = readStreamBounded(connection.getInputStream(), MAX_RESPONSE_BYTES);
            if (body == null) {
                return null;
            }

            JSONObject json = new JSONObject(body);
            String tagName = json.optString("tag_name", "").trim();
            String htmlUrl = json.optString("html_url", "").trim();
            if (tagName.isEmpty() || !isValidReleaseUrl(htmlUrl)) {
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

    private static String readStreamBounded(InputStream input, int maxBytes) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int total = 0;
        int read;
        try (InputStream in = input) {
            while ((read = in.read(chunk)) != -1) {
                total += read;
                if (total > maxBytes) {
                    return null;
                }
                buffer.write(chunk, 0, read);
            }
        }
        return buffer.toString(StandardCharsets.UTF_8.name());
    }

    private static boolean showUpdateDialog(Activity activity, String currentVersion, ReleaseInfo latest) {
        try {
            new MaterialAlertDialogBuilder(activity, R.style.ThemeOverlay_ShakeTorch_Dialog)
                    .setTitle(R.string.update_dialog_title)
                    .setMessage(activity.getString(R.string.update_dialog_message, latest.version, currentVersion))
                    .setPositiveButton(R.string.update_dialog_download,
                            (dialog, which) -> openReleaseUrl(activity, latest.url))
                    .setNegativeButton(R.string.update_dialog_later, null)
                    .show();
            return true;
        } catch (WindowManager.BadTokenException e) {
            Log.d(TAG, "Update dialog skipped: window token unavailable");
            return false;
        }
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
                    context.getString(R.string.update_channel_name),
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
                .setContentTitle(context.getString(R.string.update_notification_title))
                .setContentText(context.getString(R.string.update_notification_text, latest.version))
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build();

        manager.notify(UPDATE_NOTIFICATION_ID, notification);
        prefs.edit().putString(PREF_LAST_NOTIFIED_VERSION, latest.version).apply();
    }

    private static void openReleaseUrl(Activity activity, String url) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, R.string.toast_no_browser, Toast.LENGTH_SHORT).show();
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

    /**
     * Restricts update URLs to HTTPS links on this repository's GitHub Releases path.
     */
    static boolean isValidReleaseUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) {
            return false;
        }
        try {
            URI uri = new URI(rawUrl.trim());
            String path = uri.getPath();
            return "https".equalsIgnoreCase(uri.getScheme())
                    && ALLOWED_HOST.equalsIgnoreCase(uri.getHost())
                    && uri.getUserInfo() == null
                    && path != null
                    && path.startsWith(ALLOWED_PATH_PREFIX);
        } catch (URISyntaxException e) {
            return false;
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
        String cleanRemote = stripPrereleaseSuffix(remote);
        String cleanCurrent = stripPrereleaseSuffix(current);
        String[] remoteParts = cleanRemote.split("\\.");
        String[] currentParts = cleanCurrent.split("\\.");
        int length = Math.max(remoteParts.length, currentParts.length);

        for (int i = 0; i < length; i++) {
            int r = i < remoteParts.length ? parseNumericPart(remoteParts[i]) : 0;
            int c = i < currentParts.length ? parseNumericPart(currentParts[i]) : 0;
            if (r < 0 || c < 0) {
                return false;
            }
            if (r != c) {
                return r > c;
            }
        }
        return false;
    }

    private static String stripPrereleaseSuffix(String version) {
        String trimmed = version == null ? "" : version.trim();
        int dash = trimmed.indexOf('-');
        int plus = trimmed.indexOf('+');
        int cut = trimmed.length();
        if (dash >= 0) {
            cut = Math.min(cut, dash);
        }
        if (plus >= 0) {
            cut = Math.min(cut, plus);
        }
        return trimmed.substring(0, cut);
    }

    private static int parseNumericPart(String part) {
        if (part.isEmpty()) {
            return -1;
        }
        for (int i = 0; i < part.length(); i++) {
            if (!Character.isDigit(part.charAt(i))) {
                return -1;
            }
        }
        try {
            return Integer.parseInt(part);
        } catch (NumberFormatException e) {
            return -1;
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
