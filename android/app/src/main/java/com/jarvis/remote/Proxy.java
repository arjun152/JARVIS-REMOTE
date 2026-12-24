package com.jarvis.remote;

import android.content.Context;
import java.io.*;
import java.net.*;
import java.security.SecureRandom;
import java.util.concurrent.*;
import javax.crypto.Cipher;
import javax.crypto.spec.*;
import org.json.JSONObject;

/** Local server inside the app: encrypts each request and sends it through the relay. */
final class Proxy {
    static final String HOST = "127.0.0.1:8766";
    private static ServerSocket server;

    static synchronized void start(Context c) {
        String link = c.getSharedPreferences("jarvis", 0).getString("link", "");
        if (server != null || !link.startsWith("https://")) return;
        try {
            server = new ServerSocket(8766, 50, InetAddress.getByName("127.0.0.1"));
        } catch (IOException e) { return; }
        Context app = c.getApplicationContext();
        ExecutorService pool = Executors.newFixedThreadPool(6);
        new Thread(() -> {
            while (true) {
                try {
                    Socket s = server.accept();
                    pool.execute(() -> serve(app, s));
                } catch (IOException e) { return; }
            }
        }).start();
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        for (int ch = in.read(); ch != '\n'; ch = in.read()) {
            if (ch < 0 || b.length() > 8000) throw new IOException("bad request");
            if (ch != '\r') b.append((char) ch);
        }
        return b.toString();
    }

    private static byte[] all(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        for (int n = in.read(buf); n > 0; n = in.read(buf)) o.write(buf, 0, n);
        return o.toByteArray();
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x & 255));
        return s.toString();
    }

    private static byte[] crypt(int mode, byte[] key, byte[] nonce, String aad, byte[] data, int from) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        c.updateAAD(aad.getBytes("UTF-8"));
        return c.doFinal(data, from, data.length - from);
    }

    private static void serve(Context app, Socket s) {
        try (Socket sock = s) {
            sock.setSoTimeout(30000);
            InputStream in = new BufferedInputStream(sock.getInputStream());
            String[] first = line(in).split(" ");
            JSONObject headers = new JSONObject();
            int length = 0;
            for (String h = line(in); !h.isEmpty(); h = line(in)) {
                String[] kv = h.split(": ", 2);
                if (kv[0].equalsIgnoreCase("Content-Length")) length = Integer.parseInt(kv[1]);
                else if (kv[0].equalsIgnoreCase("Content-Type") || kv[0].regionMatches(true, 0, "X-", 0, 2))
                    headers.put(kv[0], kv[1]);
            }
            if (length > 10 * 1024 * 1024) { reply(sock, 413, "", new byte[0]); return; }
            byte[] body = new byte[length];
            new DataInputStream(in).readFully(body);
            try {
                String link = app.getSharedPreferences("jarvis", 0).getString("link", "");
                int hash = link.indexOf('#');
                String k = link.substring(hash + 1);
                byte[] key = new byte[32];
                for (int i = 0; i < 32; i++) key[i] = (byte) Integer.parseInt(k.substring(2 * i, 2 * i + 2), 16);
                String channel = hex(java.security.MessageDigest.getInstance("SHA-256").digest(key)).substring(0, 32);
                SecureRandom random = new SecureRandom();
                byte[] id = new byte[16], nonce = new byte[12];
                random.nextBytes(id);
                random.nextBytes(nonce);
                String rid = hex(id);
                ByteArrayOutputStream plain = new ByteArrayOutputStream();
                plain.write((new JSONObject().put("m", first[0]).put("p", first[1]).put("h", headers)
                        .put("t", System.currentTimeMillis() / 1000) + "\n").getBytes("UTF-8"));
                plain.write(body);
                HttpURLConnection c = (HttpURLConnection)
                        new URL(link.substring(0, hash) + "/c/" + channel + "/call/" + rid).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(30000);
                c.setDoOutput(true);
                c.getOutputStream().write(nonce);
                c.getOutputStream().write(crypt(Cipher.ENCRYPT_MODE, key, nonce, "q" + rid, plain.toByteArray(), 0));
                if (c.getResponseCode() != 200) throw new IOException("relay");
                byte[] sealed = all(c.getInputStream());
                byte[] out = crypt(Cipher.DECRYPT_MODE, key, java.util.Arrays.copyOf(sealed, 12), "r" + rid, sealed, 12);
                int cut = 0;
                while (out[cut] != '\n') cut++;
                JSONObject head = new JSONObject(new String(out, 0, cut, "UTF-8"));
                reply(sock, head.getInt("s"), head.getString("c"), java.util.Arrays.copyOfRange(out, cut + 1, out.length));
            } catch (Exception e) {
                reply(sock, 502, "text/plain", "Laptop not reachable".getBytes("UTF-8"));
            }
        } catch (Exception ignored) { /* the app closed the connection */ }
    }

    private static void reply(Socket s, int code, String type, byte[] body) throws IOException {
        OutputStream o = s.getOutputStream();
        o.write(("HTTP/1.1 " + code + " X\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length
                + "\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
        o.write(body);
        o.flush();
    }
}
