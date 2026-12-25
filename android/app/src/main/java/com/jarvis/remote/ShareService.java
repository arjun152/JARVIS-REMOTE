package com.jarvis.remote;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.graphics.*;
import android.hardware.display.*;
import android.media.*;
import android.media.projection.*;
import android.os.*;
import android.util.DisplayMetrics;
import java.io.ByteArrayOutputStream;
import java.net.*;
import java.nio.ByteBuffer;

/** Sends pictures of the screen to the laptop until Stop is tapped. */
public class ShareService extends Service {
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private volatile boolean running;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i == null || "stop".equals(i.getAction()) || running) {
            if (!running || (i != null && "stop".equals(i.getAction()))) stopSelf();
            return START_NOT_STICKY;
        }
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("share", "Screen sharing", NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, ShareService.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "share").setSmallIcon(android.R.drawable.presence_video_online)
                .setContentTitle("Sharing your screen with the laptop").setContentText("Tap to stop").setContentIntent(stop).build();
        if (Build.VERSION.SDK_INT >= 29) startForeground(3, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        else startForeground(3, n);
        projection = getSystemService(MediaProjectionManager.class)
                .getMediaProjection(i.getIntExtra("res", 0), (Intent) i.getParcelableExtra("data"));
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { stopSelf(); }
        }, new Handler(Looper.getMainLooper()));
        DisplayMetrics m = getResources().getDisplayMetrics();
        int w = 480, h = w * m.heightPixels / m.widthPixels;
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
        display = projection.createVirtualDisplay("jarvis", w, h, m.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, null);
        running = true;
        new Thread(() -> send(w, h)).start();
        return START_NOT_STICKY;
    }

    private void send(int w, int h) {
        byte[] last = null;
        while (running) {
            try {
                Image image = reader.acquireLatestImage();
                if (image != null) {
                    Image.Plane plane = image.getPlanes()[0];
                    ByteBuffer pixels = plane.getBuffer();
                    Bitmap full = Bitmap.createBitmap(plane.getRowStride() / plane.getPixelStride(), h, Bitmap.Config.ARGB_8888);
                    full.copyPixelsFromBuffer(pixels);
                    image.close();
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    Bitmap.createBitmap(full, 0, 0, w, h).compress(Bitmap.CompressFormat.JPEG, 55, out);
                    last = out.toByteArray();
                }
                if (last != null) post(last);       // a still screen sends no new image, so repeat the last one
            } catch (Exception again) { SystemClock.sleep(1000); }
            SystemClock.sleep(250);
        }
    }

    private void post(byte[] picture) throws Exception {
        SharedPreferences p = getSharedPreferences("jarvis", 0);
        HttpURLConnection c = (HttpURLConnection) new URL("http://" + p.getString("host", "") + "/phone/frame").openConnection();
        c.setConnectTimeout(5000);
        c.setReadTimeout(15000);
        c.setDoOutput(true);
        c.setRequestProperty("X-Code", p.getString("code", ""));
        c.setRequestProperty("Content-Type", "application/octet-stream");
        c.getOutputStream().write(picture);
        int status = c.getResponseCode();
        c.disconnect();
        if (status == 401 || status == 403) stopSelf();      // removed or disconnected on the laptop
    }

    @Override public void onDestroy() {
        running = false;
        if (display != null) display.release();
        if (projection != null) projection.stop();
    }
}
