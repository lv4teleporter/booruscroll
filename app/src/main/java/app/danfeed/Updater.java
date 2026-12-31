package app.danfeed;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Toast;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Finds, downloads and installs new versions. */
final class Updater {
    private static final long CHECK_EVERY = 12 * 3600_000L;

    private final Activity activity;
    private final SharedPreferences prefs;
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private Releases.Release waiting; // chosen, but Android's "install unknown apps" setting is still off
    private boolean busy;

    Updater(Activity activity) {
        this.activity = activity;
        prefs = activity.getSharedPreferences("updates", Context.MODE_PRIVATE);
        new File(activity.getCacheDir(), "update.apk").delete();
        if (prefs.contains("key")) prefs.edit().remove("key").apply(); // earlier versions needed a GitHub key
    }

    private PackageInfo installed() {
        try { return activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0); }
        catch (PackageManager.NameNotFoundException e) { throw new IllegalStateException(e); }
    }
    String version() { return installed().versionName; }

    /** On opening the app: look quietly, a couple of times a day at most. */
    void checkQuietly() {
        if (System.currentTimeMillis() - prefs.getLong("checked", 0) > CHECK_EVERY) check(false);
    }

    /** From the settings button. */
    void checkNow() { check(true); }

    private void check(boolean asked) {
        if (busy) return;
        busy = true;
        if (asked) say("Checking for updates…");
        work.execute(() -> {
            try {
                if (BuildConfig.UPDATES.isEmpty()) throw new Releases.Problem("This build doesn’t update itself.");
                Releases.Release latest = Releases.latest(BuildConfig.UPDATES);
                prefs.edit().putLong("checked", System.currentTimeMillis()).apply();
                onScreen(() -> {
                    if (latest.code > installed().getLongVersionCode()) offer(latest);
                    else if (asked) dialog(BuildConfig.NAME + " is up to date", "You have version " + version() + ".")
                        .setPositiveButton("OK", null).show();
                });
            } catch (IOException e) {
                onScreen(() -> { if (asked) say(explain(e)); });
            }
        });
    }

    private void offer(Releases.Release r) {
        dialog("Update to " + r.version + "?", r.notes.isEmpty() ? "A new version of " + BuildConfig.NAME + " is ready." : r.notes)
            .setPositiveButton("Update", (d, w) -> start(r)).setNegativeButton("Later", null).show();
    }

    private void start(Releases.Release r) {
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            waiting = r;
            say("Turn on “Allow from this source”, then come back");
            activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.getPackageName())));
            return;
        }
        if (busy) return;
        busy = true;
        ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        AlertDialog d = dialog("Downloading " + r.version, BuildConfig.NAME + " closes to finish the update. Open it again afterwards.")
            .setView(padded(bar)).setCancelable(false).show();
        work.execute(() -> {
            File apk = new File(activity.getCacheDir(), "update.apk");
            try {
                Releases.download(r, apk, bar::setProgress);
                PackageInfo info = activity.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
                if (info == null || !activity.getPackageName().equals(info.packageName) || info.getLongVersionCode() != r.code) throw new Releases.Problem("The downloaded file isn’t the expected update.");
                install(apk);
                onScreen(d::dismiss);
            } catch (IOException | RuntimeException e) {
                onScreen(() -> { d.dismiss(); say(explain(e)); });
            } finally { apk.delete(); }
        });
    }

    /** Hands the file to Android, which refuses it unless it's signed with the same key as this app. */
    private void install(File apk) throws IOException {
        PackageInstaller installer = activity.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(activity.getPackageName());
        params.setSize(apk.length());
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        int id = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(id)) {
            try (InputStream in = new FileInputStream(apk); OutputStream out = session.openWrite("danfeed", 0, apk.length())) {
                byte[] buffer = new byte[65536];
                for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
                session.fsync(out);
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0); // Android adds the result
            session.commit(PendingIntent.getBroadcast(activity, id, new Intent(activity, InstallResult.class), flags).getIntentSender());
        } catch (IOException | RuntimeException e) {
            try { installer.abandonSession(id); } catch (RuntimeException ignored) { /* already gone */ }
            throw e;
        }
    }

    /** Back from the system setting: carry on if it was turned on. */
    void resumed() {
        Releases.Release r = waiting;
        waiting = null;
        if (r != null && activity.getPackageManager().canRequestPackageInstalls()) start(r);
    }

    void close() { work.shutdownNow(); }

    private static String explain(Exception e) {
        return e instanceof Releases.Problem ? e.getMessage() : "Couldn’t check for updates. Check your connection.";
    }
    private AlertDialog.Builder dialog(String title, String text) { return new AlertDialog.Builder(activity).setTitle(title).setMessage(text); }
    private View padded(View view) {
        FrameLayout box = new FrameLayout(activity);
        int side = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        box.setPadding(side, side / 3, side, 0);
        box.addView(view);
        return box;
    }
    private void say(String text) { Toast.makeText(activity, text, Toast.LENGTH_LONG).show(); }
    private void onScreen(Runnable action) {
        activity.runOnUiThread(() -> {
            busy = false;
            if (!activity.isFinishing() && !activity.isDestroyed()) action.run();
        });
    }
}
