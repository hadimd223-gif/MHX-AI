package com.mhx.panel;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import org.json.JSONObject;

/** All talking to the MHX server (server.py) lives here: login, session, config tree. */
public final class LegendNet {
    private LegendNet() {}

    public static final String PREF = "FIXAMODS_LOGIN";
    private static Context app;
    /** FloatingActivity sets this; called on the main thread when the key/session is no longer valid. */
    public static volatile Runnable expiredHook;

    public static void init(Context c) { if (c != null && app == null) app = c.getApplicationContext(); }

    public static String base() {
        String u = app.getString(R.string.server_url).trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }

    private static SharedPreferences prefs() { return app.getSharedPreferences(PREF, Context.MODE_PRIVATE); }
    public static String token() { return prefs().getString("token", ""); }

    public static String deviceId() {
        String id = null;
        try { id = Settings.Secure.getString(app.getContentResolver(), Settings.Secure.ANDROID_ID); } catch (Throwable ignored) {}
        if (id == null || id.length() < 8) id = "legend-" + (id == null ? "x" : id) + "-0000";
        return id;
    }

    public static JSONObject devInfo() {
        JSONObject o = new JSONObject();
        try {
            o.put("model", Build.MANUFACTURER + " " + Build.MODEL);
            o.put("android", Build.VERSION.RELEASE);
            o.put("app", "legend");
        } catch (Throwable ignored) {}
        return o;
    }

    /** Returns {code, body}. code 0 = no network. */
    public static Object[] post(String path, JSONObject body, boolean withToken) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(base() + path).openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(12000);
            c.setReadTimeout(20000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            if (withToken && token().length() > 0) c.setRequestProperty("X-Panel-Token", token());
            byte[] b = (body == null ? "{}" : body.toString()).getBytes("UTF-8");
            OutputStream os = c.getOutputStream();
            os.write(b);
            os.close();
            int code = c.getResponseCode();
            java.io.InputStream in = code >= 200 && code < 400 ? c.getInputStream() : c.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (in != null) {
                java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, "UTF-8"));
                char[] buf = new char[4096]; int n;
                while ((n = r.read(buf)) > 0) sb.append(buf, 0, n);
                r.close();
            }
            return new Object[]{code, sb.toString()};
        } catch (Throwable t) {
            return new Object[]{0, "{\"error\":\"No internet\"}"};
        } finally {
            if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
        }
    }

    public static String errorOf(String body, String def) {
        try { String e = new JSONObject(body).optString("error", ""); return e.length() > 0 ? e : def; }
        catch (Throwable t) { return def; }
    }

    public static String fmt(double untilSecs) {
        return new SimpleDateFormat("dd-MM-yyyy HH:mm:ss", Locale.getDefault()).format(new Date((long) (untilSecs * 1000)));
    }

    /** Save a successful /api/panel/activate answer. */
    public static void saveLogin(String key, JSONObject j) {
        double until = j.optDouble("until", 0);
        String tier = j.optString("tier", "basic");
        prefs().edit()
                .putBoolean("isLoggedIn", true)
                .putString("key", key)
                .putString("token", j.optString("token", ""))
                .putString("username", tier.toUpperCase(Locale.US))
                .putString("tier", tier)
                .putString("validity", fmt(until))
                .putString("validityMode", "absolute")
                .putLong("untilMs", (long) (until * 1000))
                .putString("deviceId", deviceId())
                .apply();
        cacheSync(j.optJSONObject("sync"));          // required_downloads / dynamic_buttons / restore_map sent with the login answer
    }

    public static void cacheSync(JSONObject sync) {
        if (sync != null) prefs().edit().putString("syncJson", sync.toString()).apply();
    }

    /** Last sync payload (login or /api/panel/sync) — offline fallback. */
    public static JSONObject cachedSync() {
        try { String s = prefs().getString("syncJson", ""); return s.isEmpty() ? null : new JSONObject(s); } catch (Throwable t) { return null; }
    }

    public static void clearLogin() {
        try { prefs().edit().clear().apply(); } catch (Throwable ignored) {}
    }

    /** Called when the server says 401 (expired / banned / key deleted). */
    public static void sessionExpired() {
        clearLogin();
        final Runnable h = expiredHook;
        if (h != null) new Handler(Looper.getMainLooper()).post(h);
    }

    /** Ask the server whether the session is still alive; refreshes the expiry text. */
    public static void checkMe() {
        try {
            JSONObject b = new JSONObject();
            b.put("cid", deviceId());
            b.put("dev", devInfo());
            Object[] r = post("/api/panel/me", b, true);
            int code = (Integer) r[0];
            if (code == 401 || code == 403) { sessionExpired(); return; }
            if (code == 200) {
                JSONObject j = new JSONObject((String) r[1]);
                double until = j.optDouble("until", 0);
                if (until > 0) prefs().edit().putString("validity", fmt(until)).putLong("untilMs", (long) (until * 1000)).apply();
            }
        } catch (Throwable ignored) {}
    }

    /** Fetch one virtual-database node. Returns the JSON text of "v" ("null" if missing), or null on network error. */
    public static String fetchNode(String path) {
        try {
            JSONObject b = new JSONObject();
            b.put("path", path);
            Object[] r = post("/api/legend/tree", b, true);
            int code = (Integer) r[0];
            if (code == 401) { sessionExpired(); return null; }
            if (code != 200) return null;
            JSONObject j = new JSONObject((String) r[1]);
            return j.isNull("v") ? "null" : String.valueOf(j.get("v"));
        } catch (Throwable t) { return null; }
    }
}
