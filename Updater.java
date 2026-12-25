package com.jarvis.remote;

import android.app.*;
import android.content.*;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;
import org.json.*;
import java.io.*;
import java.net.*;

/* offers the newest GitHub release; Android itself refuses an APK signed with another key */
public class Updater extends BroadcastReceiver {
    private static final String LATEST = "https://api.github.com/repos/arjun152/JARVIS-REMOTE/releases/latest";
    private static boolean checked;

    static void check(Activity a) {
        if (checked) return;
        checked = true;
        new Thread(() -> {
            try {
                int mine = a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionCode;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                try (InputStream in = open(LATEST)) { copy(in, out); }
                JSONObject release = new JSONObject(out.toString("UTF-8"));
                if (Integer.parseInt(release.getString("tag_name").substring(1)) <= mine) return;
                JSONArray assets = release.getJSONArray("assets");
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject file = assets.getJSONObject(i);
                    if (!file.getString("name").equals("jarvis.apk")) continue;
                    String url = file.getString("browser_download_url");
                    String notes = release.optString("body").trim();
                    a.runOnUiThread(() -> offer(a, url, notes));
                }
            } catch (Exception offline) { checked = false; /* try again next launch */ }
        }).start();
    }

    private static void offer(Activity a, String url, String notes) {
        if (a.isFinishing() || a.isDestroyed()) return;
        new AlertDialog.Builder(a).setTitle("Update available").setMessage(notes.isEmpty() ? "A new version of JARVIS is ready." : "What’s new:\n\n" + notes)
                .setNegativeButton("Later", null)
                .setPositiveButton("Update", (d, w) -> {
                    if (!a.getPackageManager().canRequestPackageInstalls()) {
                        checked = false;
                        toast(a, "Allow JARVIS to install apps, then open JARVIS again");
                        a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + a.getPackageName())));
                        return;
                    }
                    toast(a, "Downloading update…");
                    new Thread(() -> install(a, url)).start();
                }).show();
    }

    private static void install(Activity a, String url) {
        PackageInstaller installer = a.getPackageManager().getPackageInstaller();
        int id = -1;
        try {
            id = installer.createSession(new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL));
            try (PackageInstaller.Session session = installer.openSession(id)) {
                try (InputStream in = open(url); OutputStream out = session.openWrite("jarvis", 0, -1)) {
                    copy(in, out);
                    session.fsync(out);
                }
                int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                session.commit(PendingIntent.getBroadcast(a, id, new Intent(a, Updater.class), flags).getIntentSender());
            }
        } catch (Exception e) {
            if (id != -1) try { installer.abandonSession(id); } catch (Exception ignored) { }
            checked = false;
            a.runOnUiThread(() -> toast(a, "Update download failed. Open JARVIS again to retry."));
        }
    }

    /* Android reports back here: show its Install screen, or say why it failed */
    @Override public void onReceive(Context c, Intent i) {
        int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else if (status != PackageInstaller.STATUS_SUCCESS && status != PackageInstaller.STATUS_FAILURE_ABORTED) {
            toast(c, "Update failed: " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
        }
    }

    private static InputStream open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(30000);
        return c.getInputStream();
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] chunk = new byte[65536];
        for (int n; (n = in.read(chunk)) > 0; ) out.write(chunk, 0, n);
    }

    private static void toast(Context c, String text) { Toast.makeText(c, text, Toast.LENGTH_LONG).show(); }
}
