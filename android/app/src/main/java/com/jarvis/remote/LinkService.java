package com.jarvis.remote;

import android.app.*;
import android.content.*;
import android.media.*;
import android.net.Uri;
import android.os.*;
import org.json.*;
import java.io.*;
import java.net.*;

/** Keeps the phone reachable from the laptop by asking for commands every 3 seconds. */
public class LinkService extends Service {
    private volatile boolean running;
    private Ringtone ring;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("link", "Connection", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel("msg", "Messages from laptop", NotificationManager.IMPORTANCE_HIGH));
        Notification on = new Notification.Builder(this, "link").setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("JARVIS link is on").build();
        boolean where = checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, on, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                | (where ? android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION : 0));
        else startForeground(1, on);
        if (where && !watching) watch();
        Proxy.start(this);
        if (!running) {
            running = true;
            new Thread(() -> {
                while (running) {
                    try { poll(); } catch (IOException away) { useRelay(); } catch (Exception ignored) { /* try again */ }
                    SystemClock.sleep(3000);
                }
            }).start();
        }
        return START_STICKY;
    }

    /* left the laptop's Wi-Fi: carry on through the relay */
    private void useRelay() {
        SharedPreferences p = getSharedPreferences("jarvis", 0);
        if (p.getString("link", "").startsWith("https://") && !p.getString("host", "").equals(Proxy.HOST)) {
            p.edit().putString("host", Proxy.HOST).apply();
            Proxy.start(this);
        }
    }

    private void poll() throws Exception {
        SharedPreferences p = getSharedPreferences("jarvis", 0);
        HttpURLConnection c = (HttpURLConnection) new URL("http://" + p.getString("host", "") + "/phone/poll").openConnection();
        try {
            c.setConnectTimeout(4000);
            c.setReadTimeout(35000);
            c.setDoOutput(true);
            c.setRequestProperty("X-Code", p.getString("code", ""));
            int battery = getSystemService(BatteryManager.class).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            JSONObject me = new JSONObject().put("battery", battery).put("name", Build.MODEL);
            android.location.Location l = here;
            if (l != null) me.put("location", new JSONObject().put("lat", l.getLatitude()).put("lon", l.getLongitude())
                    .put("accuracy", l.getAccuracy()).put("time", l.getTime() / 1000));
            c.getOutputStream().write(me.toString().getBytes("UTF-8"));
            if (c.getResponseCode() != 200) { SystemClock.sleep(30000); return; }
            String body = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8")).readLine();
            JSONArray list = new JSONObject(body).getJSONArray("commands");
            for (int n = 0; n < list.length(); n++)
                act(list.getJSONObject(n).getString("a"), list.getJSONObject(n).getString("text"));
        } finally {
            c.disconnect();
        }
    }

    private boolean watching;
    private volatile android.location.Location here;
    private final android.location.LocationListener seen = new android.location.LocationListener() {
        @Override public void onLocationChanged(android.location.Location l) { here = l; }
        @Override public void onProviderEnabled(String p) { }
        @Override public void onProviderDisabled(String p) { }
        @Override public void onStatusChanged(String p, int s, Bundle b) { }
    };

    private void watch() {
        android.location.LocationManager m = getSystemService(android.location.LocationManager.class);
        try {
            here = m.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER);
            m.requestLocationUpdates(android.location.LocationManager.NETWORK_PROVIDER, 60000, 0, seen, Looper.getMainLooper());
            watching = true;
        } catch (SecurityException | IllegalArgumentException none) { /* no permission or no network location */ }
    }

    private void act(String a, String text) {
        new Handler(Looper.getMainLooper()).post(() -> {
            if (ring != null) ring.stop();
            if (a.equals("ring")) {
                ring = RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM));
                if (ring != null) ring.play();
                new Handler(Looper.getMainLooper()).postDelayed(() -> { if (ring != null) ring.stop(); }, 30000);
            } else if (a.equals("screen")) {
                getSystemService(NotificationManager.class).notify(4, new Notification.Builder(this, "msg")
                        .setSmallIcon(android.R.drawable.ic_menu_view).setContentTitle("Laptop wants to see your screen")
                        .setContentText("Tap to choose").setAutoCancel(true)
                        .setContentIntent(PendingIntent.getActivity(this, 1, new Intent(this, ShareActivity.class),
                                PendingIntent.FLAG_IMMUTABLE)).build());
            } else if (a.equals("clipboard")) {
                getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("JARVIS", text));
            } else if (a.equals("notify") || a.equals("link")) {
                Notification.Builder n = new Notification.Builder(this, "msg")
                        .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("From laptop")
                        .setContentText(text).setAutoCancel(true);
                if (a.equals("link") && text.startsWith("http"))
                    n.setContentIntent(PendingIntent.getActivity(this, 0,
                            new Intent(Intent.ACTION_VIEW, Uri.parse(text)), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
                getSystemService(NotificationManager.class).notify(2, n.build());
            }
        });
    }

    @Override public void onDestroy() {
        running = false;
        if (watching) getSystemService(android.location.LocationManager.class).removeUpdates(seen);
    }
}
