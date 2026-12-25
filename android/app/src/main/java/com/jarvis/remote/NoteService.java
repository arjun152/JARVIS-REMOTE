package com.jarvis.remote;

import android.app.Notification;
import android.content.SharedPreferences;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONObject;

/** Copies new notifications, including incoming calls, to the paired laptop. Needs "Notification access". */
public class NoteService extends NotificationListenerService {
    private String last = "";

    @Override public void onNotificationPosted(StatusBarNotification s) {
        Notification n = s.getNotification();
        if (s.getPackageName().equals(getPackageName()) || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        boolean call = Notification.CATEGORY_CALL.equals(n.category);
        if (!call && s.isOngoing()) return;
        CharSequence title = n.extras.getCharSequence(Notification.EXTRA_TITLE), text = n.extras.getCharSequence(Notification.EXTRA_TEXT);
        if (title == null) return;
        String head = (call ? "Call: " : "") + title, body = text == null ? "" : text.toString();
        if ((head + body).equals(last)) return;
        last = head + body;
        SharedPreferences p = getSharedPreferences("jarvis", 0);
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL("http://" + p.getString("host", "") + "/phone/note").openConnection();
                c.setConnectTimeout(5000);
                c.setReadTimeout(20000);
                c.setDoOutput(true);
                c.setRequestProperty("X-Code", p.getString("code", ""));
                c.getOutputStream().write(new JSONObject().put("title", head).put("text", body).toString().getBytes("UTF-8"));
                c.getResponseCode();
                c.disconnect();
            } catch (Exception away) { /* laptop not reachable: this one is skipped */ }
        }).start();
    }
}
