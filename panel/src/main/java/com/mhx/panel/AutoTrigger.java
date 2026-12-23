package com.mhx.panel;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import org.json.JSONObject;

/**
 * Root based AUTO-TRIGGER.
 *   Admin Control  ->  auto_trigger_enabled / target_package / trigger_delay_sec / max_watch_sec / trigger_button
 *   LAUNCH (Home)  ->  config is synced (cache fallback) -> target app opens -> this foreground service starts
 *   service        ->  `pidof <target_package>` every 600 ms -> PID found -> wait trigger_delay_sec -> the SAME ON function of the
 *                      admin-chosen button is called (FloatingActivity.triggerOn) exactly once.
 * Status text: Syncing Config / Watching / Waiting (Xs) / Triggered / Cancelled / Error.
 */
public class AutoTrigger extends Service {
    static final String TAG = "MHXAuto";
    static final String PREF = "mhx_autotrigger";
    static final String ACT_START = "com.mhx.panel.AUTO_START";
    static final String ACT_CANCEL = "com.mhx.panel.AUTO_CANCEL";
    private static final String CHANNEL = "mhx_auto_trigger";
    private static final int NID = 1002;
    static final Pattern PKG_RE = Pattern.compile("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$");

    /** Shown on the Home screen and in the notification. */
    public static volatile String state = "Idle";
    public static volatile boolean running = false;
    public static volatile String lastError = "";

    private static final AtomicInteger RUN = new AtomicInteger(0);        // id of the run that is allowed to continue
    private static final AtomicInteger FIRED = new AtomicInteger(-1);     // run id that already fired = duplicate lock
    private static volatile long lastFireAt = 0L;

    /* ───────────── remote config (Admin Control) + local cache ───────────── */
    public static final class Cfg {
        public boolean enabled = false;
        public String pkg = "";
        public int delay = 12;
        public int maxWatch = 60;
        public String button = "";          // button id in the floating menu, e.g. "b3"

        static Cfg from(JSONObject a) {
            Cfg c = new Cfg();
            c.enabled = a.optBoolean("auto_trigger_enabled", false);
            c.pkg = a.optString("target_package", "").trim();
            c.delay = Math.max(0, Math.min(600, a.optInt("trigger_delay_sec", 12)));
            c.maxWatch = Math.max(5, Math.min(3600, a.optInt("max_watch_sec", 60)));
            c.button = a.optString("trigger_button", "").trim();
            if (c.pkg.isEmpty() || c.button.isEmpty()) c.enabled = false;
            return c;
        }
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREF, MODE_PRIVATE); }

    public static void save(Context c, Cfg f) {
        prefs(c).edit().putBoolean("en", f.enabled).putString("pkg", f.pkg).putInt("delay", f.delay)
                .putInt("max", f.maxWatch).putString("btn", f.button).apply();
    }

    public static Cfg cached(Context c) {
        SharedPreferences p = prefs(c);
        Cfg f = new Cfg();
        f.enabled = p.getBoolean("en", false);
        f.pkg = p.getString("pkg", "");
        f.delay = p.getInt("delay", 12);
        f.maxWatch = p.getInt("max", 60);
        f.button = p.getString("btn", "");
        return f;
    }

    /** Latest config from Admin Control; falls back to the cache when the net is off / slow. Call from a background thread. */
    public static Cfg sync(Context c) {
        set("Syncing Config");
        try {
            LegendNet.init(c);
            Object[] r = LegendNet.post("/api/legend/home", new JSONObject(), true);
            int code = (Integer) r[0];
            if (code == 200) {
                JSONObject a = new JSONObject((String) r[1]).optJSONObject("auto_trigger");
                if (a != null) { Cfg f = Cfg.from(a); save(c, f); return f; }
            } else if (code == 401) {
                lastError = "Key expired or blocked — login again";
                Cfg off = new Cfg();
                return off;
            }
        } catch (Throwable t) { Log.w(TAG, "config sync failed, using cache: " + t); }
        return cached(c);
    }

    /** Admin/test override (package only) — usable only by an admin-tier key, set by a long press on LAUNCH. */
    public static String effectivePackage(Context c, Cfg f) {
        String ov = prefs(c).getString("debug_pkg", "");
        String tier = c.getSharedPreferences(LegendNet.PREF, MODE_PRIVATE).getString("tier", "");
        String p = ("admin".equalsIgnoreCase(tier) && ov != null && ov.length() > 0) ? ov : f.pkg;
        return PKG_RE.matcher(p).matches() ? p : "";
    }

    public static void setDebugPackage(Context c, String p) { prefs(c).edit().putString("debug_pkg", p == null ? "" : p.trim()).apply(); }
    public static String debugPackage(Context c) { return prefs(c).getString("debug_pkg", ""); }

    /** Opens the target app with a normal Intent (package from Admin Control); root `monkey` is the fallback. */
    public static boolean launchTarget(Context c, String pkg) {
        if (!PKG_RE.matcher(pkg).matches()) return false;
        try {
            Intent i = c.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                c.startActivity(i);
                return true;
            }
        } catch (Throwable t) { Log.w(TAG, "intent launch failed: " + t); }
        try {
            RootUtil.Res r = RootUtil.su("monkey -p " + pkg + " -c android.intent.category.LAUNCHER 1", 8000L);
            return r.code == 0 && !r.out.contains("No activities found");
        } catch (Throwable t) { Log.w(TAG, "root launch failed: " + t); return false; }
    }

    static void set(String s) { state = s; }

    /** Cancel button (Home screen) — safe to call any time. */
    public static void cancel(Context c) {
        RUN.incrementAndGet();
        if (running) state = "Cancelled";
        running = false;
        try { c.stopService(new Intent(c, AutoTrigger.class)); } catch (Throwable ignored) {}
    }

    /* ───────────── service ───────────── */
    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent in, int flags, int startId) {
        String act = in == null ? "" : String.valueOf(in.getAction());
        if (ACT_CANCEL.equals(act)) {                       // "Cancel" action of the notification
            cancel(this);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!ACT_START.equals(act)) { stopSelf(); return START_NOT_STICKY; }
        final Cfg c = new Cfg();
        c.pkg = in.getStringExtra("pkg") == null ? "" : in.getStringExtra("pkg");
        c.delay = Math.max(0, in.getIntExtra("delay", 12));
        c.maxWatch = Math.max(5, in.getIntExtra("max", 60));
        c.button = in.getStringExtra("button") == null ? "" : in.getStringExtra("button");
        final int me = RUN.incrementAndGet();
        running = true;
        lastError = "";
        set("Watching");
        try { startForeground(NID, notif("Watching " + c.pkg)); } catch (Throwable t) { Log.e(TAG, "startForeground: " + t); }
        if (!PKG_RE.matcher(c.pkg).matches() || c.button.isEmpty()) { end(me, "Error: target package / button is not set"); return START_NOT_STICKY; }
        new Thread(new Runnable() { @Override public void run() {
            try { watch(me, c); }
            catch (Throwable t) { Log.e(TAG, "watch crashed", t); end(me, "Error: " + t); }
        } }, "mhx-auto").start();
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        if (running) { RUN.incrementAndGet(); running = false; if (!state.startsWith("Triggered") && !state.startsWith("Error")) state = "Cancelled"; }
        super.onDestroy();
    }

    private boolean alive(int me) { return RUN.get() == me; }

    private void watch(int me, Cfg c) {
        final long t0 = SystemClock.elapsedRealtime();
        final long deadline = t0 + c.maxWatch * 1000L;
        long pidAt = 0L;
        while (alive(me)) {
            long now = SystemClock.elapsedRealtime();
            if (now > deadline) { end(me, "Cancelled: max watch time (" + c.maxWatch + "s) over"); return; }
            Boolean up = pidUp(c.pkg);
            if (up == null) { end(me, "Error: " + lastError); return; }
            if (pidAt == 0L) {
                if (up.booleanValue()) pidAt = now;
            } else if (!up.booleanValue()) {
                end(me, "Cancelled: target app closed before trigger");
                return;
            }
            if (pidAt != 0L) {
                long left = c.delay * 1000L - (now - pidAt);
                if (left <= 0L) break;
                publish("Waiting (" + ((left + 999L) / 1000L) + "s)");
            } else {
                publish("Watching " + c.pkg);
            }
            SystemClock.sleep(600L);
        }
        if (!alive(me)) return;
        fire(me, c, deadline);
    }

    /** true = process running, false = not (yet) running, null = root problem (lastError explains). */
    private Boolean pidUp(String pkg) {
        RootUtil.Res r;
        try { r = RootUtil.su("pidof " + pkg, 5000L); }
        catch (Throwable t) { lastError = "root command crashed: " + t; return null; }
        String out = r.out == null ? "" : r.out.trim();
        if (out.matches("^[0-9]+( [0-9]+)*$")) return Boolean.TRUE;
        if (r.code == -1) { lastError = "su failed to run — is root (Magisk/KernelSU) granted to MHX PANEL?"; Log.e(TAG, lastError); return null; }
        String low = out.toLowerCase(java.util.Locale.US);
        if (low.contains("denied") || low.contains("not allowed") || low.contains("avc")) { lastError = "root/SELinux denied: " + out; Log.e(TAG, lastError); return null; }
        if (r.code == 127 || low.contains("not found")) {      // very old toolbox without pidof -> ps fallback
            try {
                RootUtil.Res p2 = RootUtil.su("ps -A 2>/dev/null | grep -F ' " + pkg + "' | grep -v grep | head -1", 5000L);
                return p2.out != null && p2.out.trim().length() > 0;
            } catch (Throwable t) { lastError = "pidof missing and ps failed: " + t; return null; }
        }
        return Boolean.FALSE;                                  // pidof exit 1 = no such process
    }

    private void fire(int me, Cfg c, long deadline) {
        if (FIRED.getAndSet(me) == me) return;                 // duplicate lock (same run)
        long since = SystemClock.elapsedRealtime() - lastFireAt;
        if (lastFireAt != 0L && since < 4000L) { end(me, "Cancelled: duplicate trigger blocked"); return; }
        String last = "floating window is not running";
        while (alive(me) && SystemClock.elapsedRealtime() < deadline + 8000L) {
            final CountDownLatch done = new CountDownLatch(1);
            final String[] res = new String[]{"WAIT: no answer"};
            final boolean[] ok = new boolean[]{false};
            FloatingActivity.triggerOn(c.button, new FloatingActivity.TriggerCb() {
                @Override public void done(boolean success, String message) { ok[0] = success; res[0] = message; done.countDown(); }
            });
            try { done.await(4, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
            if (ok[0]) {
                lastFireAt = SystemClock.elapsedRealtime();
                end(me, "Triggered ✔ " + res[0]);
                return;
            }
            last = res[0];
            if (res[0].startsWith("FATAL")) { end(me, "Error: " + res[0]); return; }
            publish("Waiting for menu…");
            SystemClock.sleep(500L);
        }
        if (alive(me)) end(me, "Error: " + last);
    }

    private void publish(String s) {
        if (s.equals(state)) return;
        state = s;
        try { ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NID, notif(s)); } catch (Throwable ignored) {}
    }

    private void end(int me, String msg) {
        if (!alive(me)) return;
        state = msg;
        if (msg.startsWith("Error")) { lastError = msg; Log.e(TAG, msg); } else Log.i(TAG, msg);
        running = false;
        try { ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NID, notif(msg)); } catch (Throwable ignored) {}
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() { @Override public void run() {
            try { stopForeground(false); } catch (Throwable ignored) {}
            stopSelf();
        } }, 2500L);
    }

    private Notification notif(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Auto-Trigger", NotificationManager.IMPORTANCE_LOW));
        Intent ci = new Intent(this, AutoTrigger.class).setAction(ACT_CANCEL);
        PendingIntent pi = PendingIntent.getService(this, 7, ci, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_search)
                .setContentTitle("MHX Auto-Trigger")
                .setContentText(text)
                .setOngoing(running)
                .addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", pi).build())
                .build();
    }
}
