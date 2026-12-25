package com.jarvis.remote;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.*;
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
        root.addView(new View(this) {          // dimmed surround, rounded corner marks and a soft scan line
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas c) {
                float d = getResources().getDisplayMetrics().density, side = getWidth() * 0.68f,
                        left = (getWidth() - side) / 2, top = (getHeight() - side) / 2, r = 24 * d, arm = 34 * d;
                RectF box = new RectF(left, top, left + side, top + side);
                Path dim = new Path();
                dim.setFillType(Path.FillType.EVEN_ODD);
                dim.addRect(0, 0, getWidth(), getHeight(), Path.Direction.CW);
                dim.addRoundRect(box, r, r, Path.Direction.CW);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xb3000000);
                c.drawPath(dim, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(4 * d);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setColor(Color.WHITE);
                float[][] corners = {{box.left, box.top, 1, 1}, {box.right, box.top, -1, 1}, {box.left, box.bottom, 1, -1}, {box.right, box.bottom, -1, -1}};
                for (float[] k : corners) {
                    Path mark = new Path();
                    mark.moveTo(k[0], k[1] + k[3] * arm);
                    mark.lineTo(k[0], k[1] + k[3] * r);
                    mark.quadTo(k[0], k[1], k[0] + k[2] * r, k[1]);
                    mark.lineTo(k[0] + k[2] * arm, k[1]);
                    c.drawPath(mark, paint);
                }
                float wave = (float) (0.5 - 0.5 * Math.cos(System.currentTimeMillis() % 2400 / 2400.0 * 2 * Math.PI));
                paint.setStrokeWidth(2 * d);
                paint.setColor(0x99ffffff);
                c.drawLine(left + r, top + r + wave * (side - 2 * r), left + side - r, top + r + wave * (side - 2 * r), paint);
                paint.setStyle(Paint.Style.FILL);
                paint.setTextAlign(Paint.Align.CENTER);
                paint.setColor(Color.WHITE);
                paint.setTextSize(22 * d);
                c.drawText("Scan to connect", getWidth() / 2f, top - 56 * d, paint);
                paint.setColor(0xffaaaaaa);
                paint.setTextSize(14 * d);
                c.drawText("Press F8 on your laptop to show the code", getWidth() / 2f, top - 28 * d, paint);
                postInvalidateDelayed(16);
            }
        }, new FrameLayout.LayoutParams(-1, -1));
        TextView cancel = new TextView(this);
        cancel.setText("Cancel");
        cancel.setTextColor(Color.WHITE);
        cancel.setTextSize(16);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(64, 40, 64, 40);
        cancel.setOnClickListener(v -> finish());
        FrameLayout.LayoutParams low = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        low.bottomMargin = 96;
        root.addView(cancel, low);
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
