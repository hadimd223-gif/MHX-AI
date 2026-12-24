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
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/** All talking to the MHX server (server.py) lives here: login, session, config tree. */
public final class LegendNet {
    private LegendNet() {}

    public static final String PREF = "FIXAMODS_LOGIN";
    private static Context app;
    /** FloatingActivity sets this; called on the main thread when the key/session is no longer valid. */
    public static volatile Runnable expiredHook;

    /** A server action such as {"action":"close_app","package":"..."}. */
    public static final class Action {
        public final String action, targetPackage;
        public final JSONObject raw;
        Action(String action, String targetPackage, JSONObject raw) {
            this.action = action;
            this.targetPackage = targetPackage;
            this.raw = raw;
        }
    }

    public interface ActionHook { void onAction(Action a); }
    /** The UI sets this and performs the action; always called on the main thread. */
    public static volatile ActionHook actionHook;

    /** One row of "buttons". "json" keeps every field the server sent. */
    public static final class PanelButton {
        public final int id, catId;
        public final String name, targetPackage;
        public final boolean locked;
        /** Null unless tapping this button should close an app. Pass it to dispatch() on tap. */
        public final Action closeApp;
        public final JSONObject json;
        PanelButton(JSONObject o) {
            json = o;
            id = o.optInt("id");
            catId = o.optInt("cat_id");
            name = str(o, "name");
            locked = o.optBoolean("locked");
            targetPackage = pkg(str(o, "target_package"));
            closeApp = locked ? null : parseAction(o.optJSONObject("close_app"));
        }
    }

    /** One row of "dynamic_buttons". */
    public static final class DynamicButton {
        public final String id, label, action, url, targetPackage;
        public final int buttonId;
        public final boolean enabled;
        public final Action closeApp;
        public final JSONObject json;
        DynamicButton(JSONObject o) {
            json = o;
            id = str(o, "id");
            label = str(o, "label");
            action = str(o, "action");
            url = str(o, "url");
            targetPackage = pkg(str(o, "target_package"));
            buttonId = o.optInt("button_id");
            enabled = o.optBoolean("enabled", true);
            closeApp = parseAction(o.optJSONObject("close_app"));
        }
    }

    /** Answer of /api/panel/config. When "same" is true nothing changed: keep the previous lists. */
    public static final class Config {
        public final int rev;
        public final boolean same;
        public final String tier;
        public final List<PanelButton> buttons;
        public final List<DynamicButton> dynamicButtons;
        public final JSONObject json;
        Config(JSONObject o) {
            json = o;
            rev = o.optInt("rev");
            same = o.optBoolean("same");
            tier = str(o, "tier");
            List<PanelButton> b = new ArrayList<>();
            JSONArray a = o.optJSONArray("buttons");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject row = a.optJSONObject(i);
                if (row != null) b.add(new PanelButton(row));
            }
            buttons = Collections.unmodifiableList(b);
            dynamicButtons = parseDynamicButtons(o);
        }
    }

    private static String str(JSONObject o, String k) { return o.isNull(k) ? "" : o.optString(k, ""); }

    /** Returns "" for anything that is not a plain package name, so it is safe to hand to a shell. */
    private static String pkg(String p) {
        return p.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+") ? p : "";
    }

    public static List<DynamicButton> parseDynamicButtons(JSONObject response) {
        List<DynamicButton> out = new ArrayList<>();
        JSONArray a = response == null ? null : response.optJSONArray("dynamic_buttons");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject row = a.optJSONObject(i);
            if (row != null) out.add(new DynamicButton(row));
        }
        return Collections.unmodifiableList(out);
    }

    /** Accepts {"action":...,"package"|"target_package":...}; null if missing or invalid. */
    public static Action parseAction(JSONObject o) {
        if (o == null) return null;
        String name = str(o, "action");
        String p = pkg(str(o, o.isNull("package") ? "target_package" : "package"));
        if (name.length() == 0 || ("close_app".equals(name) && p.length() == 0)) return null;
        return new Action(name, p, o);
    }

    /** Hand an action to actionHook. Safe to call with null. */
    public static void dispatch(final Action a) {
        final ActionHook h = actionHook;
        if (a != null && h != null) new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() { h.onAction(a); }
        });
    }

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

    /**
     * Fetch buttons and dynamic_buttons (these are not part of the /api/legend/tree data).
     * Pass rev 0 and tier "" the first time. Returns null on error. Blocking: call off the main thread.
     * Only a top-level "close_app" is dispatched here; per-button actions wait for a tap.
     */
    public static Config fetchConfig(int rev, String tier) {
        try {
            JSONObject b = new JSONObject();
            b.put("rev", rev);
            b.put("tier", tier);
            b.put("dev", devInfo());
            Object[] r = post("/api/panel/config", b, true);
            int code = (Integer) r[0];
            if (code == 401) { sessionExpired(); return null; }
            if (code != 200) return null;
            JSONObject j = new JSONObject((String) r[1]);
            dispatch(parseAction(j.optJSONObject("close_app")));
            return new Config(j);
        } catch (Throwable t) { return null; }
    }
}
