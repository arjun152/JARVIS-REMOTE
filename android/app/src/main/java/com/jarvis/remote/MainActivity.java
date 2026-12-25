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
import java.io.*;
import java.net.*;

public class MainActivity extends Activity {
    private static final String CONNECT = "file:///android_asset/connect.html";
    private WebView web;
    private SharedPreferences p;
    private ValueCallback<Uri[]> files;
    private static final String OFFLINE = "file:///android_asset/app.html";
    private static String live = "";   // pairing code of the laptop whose screen actually loaded
    private boolean failed;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        p = getSharedPreferences("jarvis", 0);
        web = new WebView(this);
        web.setFitsSystemWindows(true);
        web.setOverScrollMode(android.view.View.OVER_SCROLL_NEVER);
        web.setHorizontalScrollBarEnabled(false);
        FrameLayout root = new FrameLayout(this);
        root.addView(web);
        setContentView(root);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.addJavascriptInterface(this, "Android");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (String.valueOf(u.getAuthority()).equals(p.getString("host", ""))) return false;
                if (String.valueOf(u.getScheme()).startsWith("http"))          // other sites never get the app's bridge
                    try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (ActivityNotFoundException ignored) { }
                return true;
            }
            @Override public void onPageFinished(WebView v, String url) {
                if (url.startsWith("file:") || failed) return;
                live = p.getString("code", "");
                // give the page this phone's pairing key and account, so it asks for neither a passcode nor a sign-up
                v.evaluateJavascript("(function(c,m){var s=localStorage,r=false;"
                        + "if(c&&s.getItem('code')!==c){s.setItem('code',c);r=true}"
                        + "if(m&&(!s.getItem('name')||s.getItem('waiting'))){s.removeItem('waiting');s.removeItem('shared');"
                        + "s.setItem('profile',m);s.setItem('name',JSON.parse(m).name);r=true}"
                        + "else if(!m&&c&&!s.getItem('name')){s.setItem('waiting','1');s.setItem('shared','1');s.setItem('name','there');r=true}"
                        + "if(r){s.setItem('welcomed','1');s.setItem('opened','1');location.reload()}})("
                        + JSONObject.quote(p.getString("code", "")) + "," + JSONObject.quote(p.getString("profile", "")) + ")", null);
            }
            @Override public void onPageStarted(WebView v, String url, android.graphics.Bitmap icon) { failed = false; }
            @Override public void onReceivedHttpError(WebView v, WebResourceRequest r, WebResourceResponse e) {
                if (r.isForMainFrame()) unreachable();
            }
            @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (r.isForMainFrame()) unreachable();
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams f) {
                if (files != null) files.onReceiveValue(null);
                files = cb;
                Intent pick = f.createIntent();
                if (f.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                startActivityForResult(pick, 2);
                return true;
            }
        });
        if (launched) home();   // screen rebuilt: straight back to Home
        else setup();           // fresh start: intro animation, then Home
        Updater.check(this);
    }

    private void connect() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 3);
        if (p.getString("profile", "").isEmpty() && !p.getString("code", "").isEmpty()) copyAccount();
        Proxy.start(this);
        web.loadUrl("http://" + p.getString("host", "") + "/");
        startForegroundService(new Intent(this, LinkService.class));
        if (!p.getString("code", "").isEmpty()
                && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            new Handler(Looper.getMainLooper()).postDelayed(() -> requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION}, 6), 6000);
    }

    private org.json.JSONArray devicesSaved() {
        try { return new org.json.JSONArray(p.getString("devices", "[]")); }
        catch (org.json.JSONException e) { return new org.json.JSONArray(); }
    }

    private void setup() { web.loadUrl(launched ? CONNECT + "#again" : CONNECT); launched = true; }
    private static boolean launched;   // survives the screen being rebuilt, so the intro plays once

    private void unreachable() {
        failed = true;
        live = "";
        toast("Laptop not reachable");
        setup();
    }

    /* the main interface: the connected laptop's, or the built-in copy when there is none */
    @JavascriptInterface public void home() {
        runOnUiThread(() -> {
            if (!live.isEmpty() && live.equals(p.getString("code", ""))) { web.loadUrl("http://" + p.getString("host", "") + "/"); return; }
            web.loadUrl(OFFLINE);
            reconnect();
        });
    }

    /* quietly rejoin the last laptop if it is on this Wi-Fi; otherwise Home simply stays offline */
    private void reconnect() {
        String lan = p.getString("lan", ""), code = p.getString("code", "");
        if (lan.isEmpty() || code.isEmpty()) return;
        new Thread(() -> {
            if (hello(lan, 2000) == null || rejected(lan, code)) return;
            runOnUiThread(() -> {
                if (!OFFLINE.equals(web.getUrl()) || !code.equals(p.getString("code", ""))) return;   // user moved on
                p.edit().putString("host", lan).apply();
                connect();
            });
        }).start();
    }

    /* coming back to JARVIS starts at Home, except after its own picker, scanner or link */
    private boolean stepped;
    @Override public void startActivityForResult(Intent i, int req, Bundle options) {
        stepped = true;
        super.startActivityForResult(i, req, options);
    }
    @Override protected void onRestart() {
        super.onRestart();
        if (!stepped && !p.getString("profile", "").isEmpty()) home();
        stepped = false;
    }

    private boolean copying;

    /* the laptop only shares its account after it has accepted this phone, so keep asking for a while */
    private void copyAccount() {
        if (copying) return;
        copying = true;
        new Thread(() -> {
            for (int i = 0; i < 90 && p.getString("profile", "").isEmpty(); i++) {
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL("http://" + p.getString("host", "") + "/me").openConnection();
                    c.setConnectTimeout(5000);
                    c.setReadTimeout(30000);
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/json");
                    c.setRequestProperty("X-Code", p.getString("code", ""));
                    c.getOutputStream().write("{}".getBytes("UTF-8"));
                    JSONObject who = new JSONObject(read(c.getInputStream()));
                    if (!who.optString("name").isEmpty()) {
                        p.edit().putString("profile", who.toString()).apply();
                        runOnUiThread(() -> web.reload());
                    }
                } catch (Exception notYet) { /* waiting for Accept on the laptop */ }
                SystemClock.sleep(2000);
            }
            copying = false;
        }).start();
    }

    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }

    /* use the laptop directly on the same Wi-Fi, and the relay when it is out of reach */
    private void select(JSONObject device) {
        if (device == null) return;
        toast("Connecting…");
        String lan = device.optString("lan"), link = device.optString("link");
        new Thread(() -> {
            boolean near = !lan.isEmpty() && hello(lan, 3000) != null;
            if (near && rejected(lan, device.optString("code"))) {
                runOnUiThread(() -> { drop(device.optString("code")); toast("Removed on the laptop. Press F8 and scan to pair again."); scan(); });
                return;
            }
            runOnUiThread(() -> {
                if (link.isEmpty() && !near) { toast("Laptop not reachable"); return; }
                p.edit().putString("link", link).putString("lan", lan).putString("code", device.optString("code"))
                        .putString("host", near || link.isEmpty() ? lan : Proxy.HOST).apply();
                connect();
            });
        }).start();
    }

    private static boolean rejected(String host, String code) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL("http://" + host + "/status").openConnection();
            c.setConnectTimeout(3000);
            c.setReadTimeout(3000);
            c.setDoOutput(true);
            c.setRequestProperty("X-Code", code);
            c.getOutputStream().write("{}".getBytes("UTF-8"));
            return c.getResponseCode() == 401;
        } catch (IOException e) { return false; }
    }

    private void drop(String code) {
        org.json.JSONArray old = devicesSaved(), list = new org.json.JSONArray();
        for (int i = 0; i < old.length(); i++)
            if (!old.optJSONObject(i).optString("code").equals(code)) list.put(old.optJSONObject(i));
        p.edit().putString("devices", list.toString()).apply();
        if (live.equals(code)) live = "";
        if (p.getString("code", "").equals(code)) {
            stopService(new Intent(this, LinkService.class));
            p.edit().remove("code").remove("host").remove("lan").remove("link").apply();
        }
    }

    @JavascriptInterface public void forget(int index) {
        runOnUiThread(() -> {
            JSONObject d = devicesSaved().optJSONObject(index);
            if (d != null) drop(d.optString("code"));
            web.evaluateJavascript("connect()", null);   // reloading the same address would not redraw the page
            toast("Removed");
        });
    }

    private void scan() { startActivityForResult(new Intent(this, ScanActivity.class), 4); }

    /* the laptop's QR holds its address and a one-time key, which is traded for this phone's own key */
    private void pair(String text) {
        final String lan, once, far;
        try {
            JSONObject q = new JSONObject(text);
            lan = q.getString("host") + ":" + q.getInt("port");
            once = q.getString("token");
            far = q.optString("link");
            if (!lan.matches("[0-9.]+:\\d{2,5}")) throw new org.json.JSONException("host");
        } catch (org.json.JSONException e) {
            toast("That is not a JARVIS pairing code");
            return;
        }
        toast("Pairing…");
        String saved = p.getString("id", "");
        final String id = saved.isEmpty() ? "app-" + java.util.UUID.randomUUID().toString().substring(0, 12) : saved;
        p.edit().putString("id", id).apply();
        new Thread(() -> {
            String before = p.getString("link", "");
            try {
                JSONObject r;
                if (hello(lan, 2500) != null) r = askToPair("http://" + lan, once, id);
                else {                                   // different network: go through the relay
                    if (!far.matches("https://.+#[0-9a-f]{64}")) throw new IOException("no relay");
                    p.edit().putString("link", far).commit();
                    Proxy.start(this);
                    r = askToPair("http://" + Proxy.HOST, once, id);
                }
                JSONObject device = new JSONObject().put("name", r.getString("name")).put("link", r.getString("link"))
                        .put("code", r.getString("token")).put("lan", lan).put("mac", r.optString("mac"));
                runOnUiThread(() -> remember(device));
            } catch (Exception e) {
                p.edit().putString("link", before).apply();
                runOnUiThread(() -> toast("Could not pair. Check that the laptop is online with JARVIS open, then scan a new code."));
            }
        }).start();
    }

    private JSONObject askToPair(String base, String once, String id) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(base + "/pair").openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(40000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("X-Code", once);
        c.getOutputStream().write(new JSONObject().put("id", id).put("name", Build.MODEL).put("os", "Android")
                .toString().getBytes("UTF-8"));
        return new JSONObject(read(c.getInputStream()));
    }

    private void remember(JSONObject device) {
        org.json.JSONArray old = devicesSaved(), list = new org.json.JSONArray();
        for (int i = 0; i < old.length(); i++) {
            JSONObject o = old.optJSONObject(i);
            if (o != null && !o.optString("link").equals(device.optString("link"))
                    && !o.optString("lan").equals(device.optString("lan"))) list.put(o);   // one entry per laptop
        }
        p.edit().putString("devices", list.put(device).toString()).apply();
        select(device);
        toast("Now tap Accept here and on your laptop");
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        for (int n; (n = in.read(chunk)) > 0 && out.size() < 100000; ) out.write(chunk, 0, n);
        in.close();
        return out.toString("UTF-8");
    }

    /* the laptop's name and picture, or null when JARVIS is not at this address */
    private static JSONObject hello(String host, int wait) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL("http://" + host + "/hello").openConnection();
            c.setConnectTimeout(wait);
            c.setReadTimeout(wait);
            JSONObject who = new JSONObject(read(c.getInputStream()));
            return "jarvis".equals(who.optString("app")) ? who : null;
        } catch (Exception e) {
            return null;
        }
    }

    private void js(String script) { runOnUiThread(() -> web.evaluateJavascript(script, null)); }

    @JavascriptInterface public void devices() { runOnUiThread(this::setup); }

    @JavascriptInterface public String profile() { return p.getString("profile", ""); }

    @JavascriptInterface public void saveProfile(String json) { p.edit().putString("profile", json).apply(); }

    @JavascriptInterface public void useLaptop() {
        p.edit().remove("profile").apply();
        runOnUiThread(this::scan);
    }

    @JavascriptInterface public void qr() { runOnUiThread(this::scan); }

    @JavascriptInterface public void notifyAccess() {
        runOnUiThread(() -> toast("Phone notifications are not available in this version"));
    }

    @JavascriptInterface public void clipSync() {
        boolean on = !p.getBoolean("clip", false);
        p.edit().putBoolean("clip", on).apply();
        runOnUiThread(() -> toast(on ? "Clipboard sync is on. It syncs when you open JARVIS." : "Clipboard sync is off"));
    }

    /* Android only lets the app on screen read the clipboard, so sync when JARVIS comes to the front */
    @Override public void onWindowFocusChanged(boolean front) {
        super.onWindowFocusChanged(front);
        if (!front || !p.getBoolean("clip", false) || p.getString("code", "").isEmpty()) return;
        ClipboardManager board = getSystemService(ClipboardManager.class);
        ClipData clip = board.getPrimaryClip();
        CharSequence now = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).getText();
        boolean secret = clip != null && clip.getDescription().getExtras() != null
                && clip.getDescription().getExtras().getBoolean("android.content.extra.IS_SENSITIVE");
        String mine = now == null || secret ? "" : now.toString(), before = p.getString("clipLast", "");
        boolean send = !mine.isEmpty() && mine.length() <= 1000 && !mine.equals(before);
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL("http://" + p.getString("host", "") + "/clipboard").openConnection();
                c.setConnectTimeout(5000);
                c.setReadTimeout(20000);
                c.setDoOutput(true);
                c.setRequestProperty("X-Code", p.getString("code", ""));
                JSONObject body = send ? new JSONObject().put("text", mine) : new JSONObject();
                c.getOutputStream().write(body.toString().getBytes("UTF-8"));
                JSONObject r = new JSONObject(read(c.getInputStream()));
                String theirs = send ? mine : r.optString("text");
                if (theirs.isEmpty() || theirs.equals(before)) return;
                p.edit().putString("clipLast", theirs).apply();
                if (!send) runOnUiThread(() -> board.setPrimaryClip(ClipData.newPlainText("JARVIS", theirs)));
            } catch (Exception away) { /* try again next time */ }
        }).start();
    }

    @JavascriptInterface public void wake(int index) {
        JSONObject d = devicesSaved().optJSONObject(index);
        String mac = d == null ? "" : d.optString("mac");
        if (!mac.matches("[0-9a-f]{12}")) { runOnUiThread(() -> toast("Scan the QR code once more to enable Wake")); return; }
        new Thread(() -> {
            byte[] magic = new byte[102];
            for (int i = 0; i < 6; i++) magic[i] = (byte) 255;
            for (int i = 6; i < 102; i++) magic[i] = (byte) Integer.parseInt(mac.substring((i % 6) * 2, (i % 6) * 2 + 2), 16);
            String lan = d.optString("lan"), ip = lan.substring(0, Math.max(0, lan.indexOf(':')));
            try (DatagramSocket s = new DatagramSocket()) {
                s.setBroadcast(true);
                for (String to : new String[]{"255.255.255.255", ip.substring(0, ip.lastIndexOf('.') + 1) + "255"})
                    s.send(new DatagramPacket(magic, magic.length, InetAddress.getByName(to), 9));
                runOnUiThread(() -> toast("Wake signal sent"));
            } catch (Exception e) { runOnUiThread(() -> toast("Could not send. Join the laptop's Wi-Fi.")); }
        }).start();
    }

    @JavascriptInterface public String saved() {
        org.json.JSONArray list = devicesSaved(), names = new org.json.JSONArray();   // only name and address go to the page
        for (int i = 0; i < list.length(); i++) try { names.put(new JSONObject().put("name", list.optJSONObject(i).optString("name")).put("lan", list.optJSONObject(i).optString("lan"))
                .put("on", !live.isEmpty() && live.equals(list.optJSONObject(i).optString("code")))); }
            catch (org.json.JSONException ignored) { }
        return names.toString();
    }

    @JavascriptInterface public void use(int index) { runOnUiThread(() -> select(devicesSaved().optJSONObject(index))); }

    /* an address picked on the radar or typed by hand; the page then asks for the passcode */
    @JavascriptInterface public void open(String typed) {
        String h = typed.trim().replace("http://", "").replace("/", "").replace(';', ':');
        final String host = h.contains(":") ? h : h + ":8765";
        if (!host.matches("[0-9.]+:\\d{2,5}")) return;
        runOnUiThread(() -> {
            p.edit().putString("host", host).putString("lan", host).putString("link", "").putString("code", "").apply();
            connect();
        });
    }

    @JavascriptInterface public void scanNearby() {
        new Thread(() -> {
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(48);
            try {
                for (NetworkInterface n : java.util.Collections.list(NetworkInterface.getNetworkInterfaces()))
                    for (InetAddress a : java.util.Collections.list(n.getInetAddresses())) {
                        if (!(a instanceof Inet4Address) || !a.isSiteLocalAddress()) continue;
                        String ip = a.getHostAddress(), base = ip.substring(0, ip.lastIndexOf('.') + 1);
                        for (int i = 1; i < 255; i++) {
                            String host = base + i + ":8765";
                            pool.execute(() -> {
                                JSONObject who = hello(host, 1200);
                                if (who != null) js("window.found&&found(" + JSONObject.quote(host) + "," + who + ")");
                            });
                        }
                    }
                pool.shutdown();
                pool.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Exception ignored) { /* no network: the screen says nothing was found */ }
            js("window.done&&done()");
        }).start();
    }

    @Override public void onBackPressed() {
        if (String.valueOf(web.getUrl()).startsWith(CONNECT)) {
            web.evaluateJavascript("!document.getElementById('connect').hidden",
                    devices -> { if ("true".equals(devices)) home(); else finish(); });
            return;
        }
        web.evaluateJavascript("(function(){var h=document.getElementById('home');if(h&&!h.classList.contains('show')){document.querySelector('nav [data-tab=home]').click();return 1}return 0})()",
                moved -> { if (!"1".equals(moved)) finish(); });
    }

    private android.speech.SpeechRecognizer ear;

    @JavascriptInterface public void listen() { runOnUiThread(this::hear); }

    private void hear() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 5);
            return;
        }
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(this)) { toast("No speech service on this phone"); return; }
        if (ear != null) ear.destroy();
        ear = android.speech.SpeechRecognizer.createSpeechRecognizer(this);
        ear.setRecognitionListener(new android.speech.RecognitionListener() {
            public void onResults(Bundle b) {
                java.util.ArrayList<String> r = b.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                if (r != null && !r.isEmpty()) js("window.heard(" + JSONObject.quote(r.get(0)) + ")");
            }
            public void onError(int code) { toast("Did not catch that. Tap Speak again."); }
            public void onReadyForSpeech(Bundle b) { toast("Listening…"); }
            public void onBeginningOfSpeech() { }
            public void onRmsChanged(float v) { }
            public void onBufferReceived(byte[] b) { }
            public void onEndOfSpeech() { }
            public void onPartialResults(Bundle b) { }
            public void onEvent(int t, Bundle b) { }
        });
        ear.startListening(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM));
    }

    @Override public void onRequestPermissionsResult(int req, String[] names, int[] results) {
        if (req == 6 && results.length > 0 && results[0] == 0) startForegroundService(new Intent(this, LinkService.class));
        if (req == 5 && results.length > 0 && results[0] == 0) hear();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == 4 && res == RESULT_OK && data != null) pair(data.getStringExtra("qr"));
        if (req == 2 && files != null) {
            Uri[] chosen = WebChromeClient.FileChooserParams.parseResult(res, data);
            if (res == RESULT_OK && data != null && data.getClipData() != null) {   // several files picked
                ClipData many = data.getClipData();
                chosen = new Uri[many.getItemCount()];
                for (int i = 0; i < chosen.length; i++) chosen[i] = many.getItemAt(i).getUri();
            }
            files.onReceiveValue(chosen);
            files = null;
        }
    }
}
