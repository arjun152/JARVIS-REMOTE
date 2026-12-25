package com.jarvis.remote;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.Camera;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

/** Reads the pairing QR code shown by JARVIS on the laptop. */
@SuppressWarnings("deprecation")
public class ScanActivity extends Activity implements SurfaceHolder.Callback, Camera.PreviewCallback {
    private Camera camera;
    private SurfaceView view;
    private boolean ready, found;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        view = new SurfaceView(this);
        root.addView(view, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        TextView hint = new TextView(this);
        hint.setText("Point at the QR code on your laptop (press F8 there)");
        hint.setTextColor(Color.WHITE);
        hint.setTextSize(17);
        hint.setGravity(Gravity.CENTER);
        hint.setBackgroundColor(0xaa000000);
        hint.setPadding(32, 48, 32, 48);
        root.addView(hint, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.addView(new View(this) {          // dotted frame with a moving line
            private final android.graphics.Paint dot = new android.graphics.Paint(1);
            @Override protected void onDraw(android.graphics.Canvas c) {
                float side = getWidth() * 0.7f, left = (getWidth() - side) / 2, top = (getHeight() - side) / 2,
                        step = side / 24, r = step / 6, line = (System.currentTimeMillis() % 2000) / 2000f * side;
                dot.setColor(Color.WHITE);
                for (int i = 0; i <= 24; i++) {
                    float at = i * step, big = i < 5 || i > 19 ? r * 1.9f : r;
                    c.drawCircle(left + at, top, big, dot);
                    c.drawCircle(left + at, top + side, big, dot);
                    c.drawCircle(left, top + at, big, dot);
                    c.drawCircle(left + side, top + at, big, dot);
                    c.drawCircle(left + at, top + line, r, dot);
                }
                postInvalidateDelayed(33);
            }
        }, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        view.getHolder().addCallback(this);
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
    }

    @Override public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) start();
        else fail("Allow the camera to scan the code");
    }

    public void surfaceCreated(SurfaceHolder holder) { ready = true; start(); }
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) { }
    public void surfaceDestroyed(SurfaceHolder holder) { ready = false; stop(); }
    @Override protected void onResume() { super.onResume(); start(); }
    @Override protected void onPause() { super.onPause(); stop(); }

    private void start() {
        if (!ready || camera != null || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        try {
            camera = Camera.open();
            Camera.Parameters p = camera.getParameters();
            Camera.Size best = p.getPreviewSize();
            for (Camera.Size s : p.getSupportedPreviewSizes())
                if (s.width <= 1280 && (best.width > 1280 || s.width > best.width)) best = s;
            p.setPreviewSize(best.width, best.height);
            if (p.getSupportedFocusModes().contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))
                p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            camera.setParameters(p);
            camera.setDisplayOrientation(90);
            /* keep the picture's shape: the preview is turned upright, so width and height swap */
            View parent = (View) view.getParent();
            int w = parent.getWidth(), h = w * best.width / best.height;
            view.setLayoutParams(new FrameLayout.LayoutParams(w, h, Gravity.CENTER));
            camera.setPreviewDisplay(view.getHolder());
            camera.setPreviewCallback(this);
            camera.startPreview();
        } catch (Exception e) {
            stop();
            fail("The camera could not start");
        }
    }

    public void onPreviewFrame(byte[] data, Camera source) {
        if (found || camera == null) return;
        Camera.Size s = source.getParameters().getPreviewSize();
        try {
            String text = new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(
                new PlanarYUVLuminanceSource(data, s.width, s.height, 0, 0, s.width, s.height, false)))).getText();
            found = true;
            setResult(RESULT_OK, new Intent().putExtra("qr", text));
            finish();
        } catch (ReaderException ignored) { }
    }

    private void stop() {
        if (camera == null) return;
        camera.setPreviewCallback(null);
        camera.stopPreview();
        camera.release();
        camera = null;
    }

    private void fail(String why) { Toast.makeText(this, why, Toast.LENGTH_LONG).show(); finish(); }
}
