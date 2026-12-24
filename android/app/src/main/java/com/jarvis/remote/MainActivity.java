package com.jarvis.remote;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.speech.RecognizerIntent;
import android.webkit.*;
import android.widget.*;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private WebView web;
    private SharedPreferences p;
    private ValueCallback<Uri[]> files;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        p = getSharedPreferences("jarvis", 0);
        web = new WebView(this);
        web.setFitsSystemWindows(true);
        FrameLayout root = new FrameLayout(this);
        root.addView(web);
        Button switcher = new Button(this);
        switcher.setText("Devices");
        switcher.setOnClickListener(v -> setup());
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(-2, -2, android.view.Gravity.END);
        at.topMargin = 180;
        root.addView(switcher, at);
        setContentView(root);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.addJavascriptInterface(this, "Android");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !String.valueOf(r.getUrl().getAuthority()).equals(p.getString("host", ""));
            }
            @Override public void onPageFinished(WebView v, String url) {
                v.evaluateJavascript("var c=document.getElementById('code');if(c)c.value="
                        + JSONObject.quote(p.getString("code", "")), null);
            }
            @Override public void onReceivedHttpError(WebView v, WebResourceRequest r, WebResourceResponse e) {
                if (r.isForMainFrame()) setup();
            }
            @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (r.isForMainFrame()) setup();
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams f) {
                if (files != null) files.onReceiveValue(null);
                files = cb;
                startActivityForResult(f.createIntent(), 2);
                return true;
            }
        });
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 3);
        if (p.getString("host", "").isEmpty()) setup(); else connect();
    }

    private void connect() {
        Proxy.start(this);
        web.loadUrl("http://" + p.getString("host", "") + "/");
        startForegroundService(new Intent(this, LinkService.class));
    }

    private boolean showing;

    private org.json.JSONArray devices() {
        try { return new org.json.JSONArray(p.getString("devices", "[]")); }
        catch (org.json.JSONException e) { return new org.json.JSONArray(); }
    }

    private void setup() {
        if (showing) return;
        org.json.JSONArray list = devices();
        String[] names = new String[list.length()];
        for (int i = 0; i < names.length; i++) names[i] = list.optJSONObject(i).optString("name");
        showing = true;
        AlertDialog.Builder d = new AlertDialog.Builder(this).setTitle("My devices")
                .setPositiveButton("Scan QR", (x, w) -> scan())
                .setNegativeButton("Close", null)
                .setOnDismissListener(x -> showing = false);
        if (names.length == 0) d.setMessage("No devices yet. Scan the QR code shown on your laptop.");
        else d.setItems(names, (x, i) -> select(list.optJSONObject(i)));
        d.show();
    }

    private void select(JSONObject device) {
        p.edit().putString("link", device.optString("link")).putString("host", Proxy.HOST)
                .putString("code", device.optString("code")).apply();
        connect();
    }

    private void scan() {
        com.google.mlkit.vision.codescanner.GmsBarcodeScanning.getClient(this).startScan()
                .addOnSuccessListener(result -> pair(result.getRawValue()))
                .addOnFailureListener(e -> Toast.makeText(this, "Scan failed: " + e.getMessage(), Toast.LENGTH_LONG).show());
    }

    private void pair(String text) {
        try {
            JSONObject device = new JSONObject(text);
            if (!device.getString("link").matches("https://.+#[0-9a-f]{64}")) throw new org.json.JSONException("link");
            org.json.JSONArray old = devices(), list = new org.json.JSONArray();
            for (int i = 0; i < old.length(); i++)
                if (!old.getJSONObject(i).getString("link").equals(device.getString("link"))) list.put(old.get(i));
            p.edit().putString("devices", list.put(device).toString()).apply();
            select(device);
        } catch (org.json.JSONException e) {
            Toast.makeText(this, "That is not a JARVIS pairing code", Toast.LENGTH_LONG).show();
        }
    }

    @JavascriptInterface public void listen() {
        runOnUiThread(() -> {
            try {
                startActivityForResult(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM), 1);
            } catch (ActivityNotFoundException e) {
                Toast.makeText(this, "No speech service on this phone", Toast.LENGTH_SHORT).show();
            }
        });
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == 1 && res == RESULT_OK && data != null)
            web.evaluateJavascript("window.heard(" + JSONObject.quote(
                    data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS).get(0)) + ")", null);
        if (req == 2 && files != null) {
            files.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
            files = null;
        }
    }
}
