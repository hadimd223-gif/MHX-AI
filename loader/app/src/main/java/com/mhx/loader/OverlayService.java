package com.mhx.loader;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;

/**
 * Floating box, opened/closed by the module's service.sh (extras: cmd=show|hide, dir, name, server, delay).
 *
 * The password is typed ONCE on the MHX Loader page (module "Open" / app icon). Here there is no password box any more:
 *   show : the saved password logs in by itself (START is on screen at once when the saved password has not expired,
 *          the server check runs in the background).
 *   START: the box stays 5 s and goes away; the service keeps working: file1 is placed, then after <delay> seconds file2.
 * Files are placed with RootUtil.deployExact (same root code as MHX PANEL).
 */
public class OverlayService extends Service {
    private WindowManager wm;
    private LinearLayout root;
    private WindowManager.LayoutParams lp;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String dir = "", server = "", deviceId = "", name = "MHX", pass = "", pkg = "";
    private int delay = 15;
    private JSONArray payloads = new JSONArray();
    private Button action;
    private TextView status;
    private volatile String lastWhy = "";
    private boolean unlocked = false, busy = false, jobRunning = false, needOpen = false;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        startFg();   // must be called quickly after every start-foreground-service
        String cmd = i == null ? null : i.getStringExtra("cmd");
        if ("hide".equals(cmd)) {
            gen++; checking = false;
            removeOverlay();
            if (!jobRunning) stopSelf();
            return START_NOT_STICKY;
        }
        SharedPreferences p = Api.prefs(this);
        if (i != null) {
            if (i.getStringExtra("dir") != null) dir = i.getStringExtra("dir");
            if (i.getStringExtra("server") != null) server = i.getStringExtra("server");
            if (i.getStringExtra("name") != null) name = i.getStringExtra("name");
            if (i.getStringExtra("pkg") != null) pkg = i.getStringExtra("pkg");
            delay = i.getIntExtra("delay", delay);
        }
        if (server.isEmpty()) server = p.getString("server", "");
        if (name.equals("MHX") && !p.getString("name", "").isEmpty()) name = p.getString("name", "MHX");
        deviceId = Api.deviceId(this);
        if (server.isEmpty()) { logError("missing server extra"); stopSelf(); return START_NOT_STICKY; }
        try {
            if (root == null && !jobRunning) checkThenBuild();
        } catch (Throwable t) { logError(t); stopSelf(); }
        return START_NOT_STICKY;
    }

    /** root can read /data/data/com.mhx.loader/files/last_error.txt (mhx_debug.sh prints it) */
    private void logError(Object what) {
        try {
            String txt = what instanceof Throwable ? android.util.Log.getStackTraceString((Throwable) what) : String.valueOf(what);
            try (FileOutputStream o = new FileOutputStream(new File(getFilesDir(), "last_error.txt"))) {
                o.write((new java.util.Date() + "\n" + txt).getBytes("UTF-8"));
            }
        } catch (Exception ignored) { }
    }

    private void startFg() {
        String ch = "mhx_loader";
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(ch, "MHX Loader", NotificationManager.IMPORTANCE_MIN));
        Notification n = new Notification.Builder(this, ch).setContentTitle("MHX Loader")
                .setSmallIcon(android.R.drawable.ic_menu_manage).build();
        startForeground(77, n);
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private int gen = 0;
    private boolean checking = false;

    private static org.json.JSONObject status(String server) {
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                    new java.net.URL(server.replaceAll("/+$", "") + "/api/ai/status").openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(5000);
            try (java.util.Scanner s = new java.util.Scanner(c.getInputStream(), "UTF-8")) {
                return new org.json.JSONObject(s.useDelimiter("\\A").next());
            }
        } catch (Exception e) { return null; }
    }

    private void checkThenBuild() {
        if (checking) return;
        checking = true;
        final int mine = ++gen;
        new Thread(() -> {
            final org.json.JSONObject j = status(server);
            ui.post(() -> {
                if (mine != gen) return;
                checking = false;
                try {
                    if (j != null && j.optBoolean("maintenance_enabled")) maintenance(j.optString("maintenance_message"));
                    else if (root == null) build();
                } catch (Throwable t) { logError(t); stopSelf(); }
            });
        }).start();
    }

    private void maintenance(String reason) {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(dp(24), dp(28), dp(24), dp(28));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#FA190A0E"));
        bg.setCornerRadius(dp(20));
        bg.setStroke(dp(3), Color.RED);
        root.setBackground(bg);
        TextView h = new TextView(this);
        h.setText("MAINTENANCE");
        h.setTextColor(Color.RED);
        h.setTextSize(32);
        h.setTypeface(null, android.graphics.Typeface.BOLD);
        h.setGravity(Gravity.CENTER);
        root.addView(h);
        TextView r = new TextView(this);
        r.setText(reason);
        r.setTextColor(Color.WHITE);
        r.setTextSize(17);
        r.setGravity(Gravity.CENTER);
        r.setPadding(0, dp(14), 0, 0);
        root.addView(r);
        lp = new WindowManager.LayoutParams(dp(320), -2,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, android.graphics.PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.CENTER;
        wm.addView(root, lp);
        final String target = pkg.isEmpty() ? Api.prefs(this).getString("pkg", "") : pkg;
        jobRunning = true;   // a "hide" must not stop the service before the app is closed
        ui.postDelayed(() -> new Thread(() -> {
            try {
                if (target.matches("[A-Za-z0-9._]+"))
                    Runtime.getRuntime().exec(new String[]{"su", "-c", "am force-stop " + target}).waitFor();
            } catch (Exception e) { logError(e); }
            ui.post(() -> { jobRunning = false; removeOverlay(); stopSelf(); });
        }).start(), 5000);
    }

    private void build() {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        unlocked = false; needOpen = false;
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(10), dp(14), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#F2141A2A"));
        bg.setCornerRadius(dp(18));
        bg.setStroke(dp(1), Color.parseColor("#FF7A00"));
        root.setBackground(bg);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText(name);
        title.setTextColor(Color.parseColor("#FF9A3D"));
        title.setTextSize(15);
        title.setSingleLine(true);
        head.addView(title, new LinearLayout.LayoutParams(dp(180), -2, 1));
        TextView close = new TextView(this);
        close.setText("  ✕  ");
        close.setTextColor(Color.WHITE);
        close.setTextSize(18);
        close.setOnClickListener(v -> { removeOverlay(); if (!jobRunning) stopSelf(); });
        head.addView(close);
        root.addView(head);

        action = new Button(this);
        action.setOnClickListener(v -> onAction());
        root.addView(action, new LinearLayout.LayoutParams(dp(220), -2));

        status = new TextView(this);
        status.setTextColor(Color.parseColor("#B8C2D6"));
        status.setTextSize(12);
        root.addView(status);

        lp = new WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = dp(24);
        lp.y = dp(90);

        head.setOnTouchListener(new View.OnTouchListener() {   // drag by the title bar
            int sx, sy; float tx, ty;
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (root == null) return false;
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN: sx = lp.x; sy = lp.y; tx = e.getRawX(); ty = e.getRawY(); return true;
                    case MotionEvent.ACTION_MOVE:
                        lp.x = sx + (int) (e.getRawX() - tx); lp.y = sy + (int) (e.getRawY() - ty);
                        wm.updateViewLayout(root, lp); return true;
                }
                return false;
            }
        });
        try { wm.addView(root, lp); } catch (Exception ex) {
            logError("addView failed (overlay permission?): " + ex);
            root = null; stopSelf(); return;
        }
        autoLogin();
    }

    private void removeOverlay() {
        try { if (root != null && wm != null) wm.removeView(root); } catch (Exception ignored) { }
        root = null;
    }

    // ---------------- automatic login with the password saved on the MHX Loader page ----------------
    private void autoLogin() {
        SharedPreferences p = Api.prefs(this);
        final String saved = p.getString("pw", "");
        final long exp = p.getLong("exp", 0);
        if (saved.isEmpty()) { askOpen("Enter the password once in MHX Loader"); return; }

        long now = System.currentTimeMillis() / 1000L;
        boolean stillValid = exp == 0 || exp > now;
        if (stillValid) {                       // START is there immediately; the server check runs in the background
            pass = saved;
            unlocked = true;
            action.setText("START");
            action.setEnabled(true);
            status.setText("Logged in ✓");
        } else {
            action.setEnabled(false);
            status.setText("Logging in…");
        }
        busy = !stillValid;
        new Thread(() -> {
            final Api.Auth a = Api.activate(server, saved, deviceId);
            ui.post(() -> loginDone(a, saved));
        }).start();
    }

    private void loginDone(Api.Auth a, String code) {
        busy = false;
        if (status == null || action == null) return;
        if (a.ok) {
            unlocked = true; needOpen = false;
            pass = code;
            payloads = a.payloads;
            Api.prefs(this).edit().putLong("exp", a.expires).apply();
            action.setText("START");
            action.setEnabled(true);
            status.setText("Logged in ✓");
        } else if (a.error.equals("NETWORK")) {
            if (!unlocked) { action.setText("RETRY"); action.setEnabled(true); status.setText(Api.pretty(a.error)); }
        } else {
            unlocked = false;
            askOpen(Api.pretty(a.error));
        }
    }

    private void askOpen(String msg) {
        needOpen = true;
        if (action == null || status == null) return;
        action.setText("OPEN MHX LOADER");
        action.setEnabled(true);
        status.setText(msg);
    }

    private void onAction() {
        if (busy || jobRunning) return;
        if (needOpen) { openPage(); return; }
        if (!unlocked) { autoLogin(); return; }       // RETRY
        start();
    }

    private void openPage() {
        try {
            Intent it = new Intent(this, MainActivity.class);
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            it.putExtra("dir", dir); it.putExtra("name", name); it.putExtra("server", server);
            it.putExtra("pkg", pkg); it.putExtra("delay", delay);
            startActivity(it);
        } catch (Throwable t) { logError(t); }
    }

    // ---------------- START: the job outlives the box ----------------
    private void start() {
        if (jobRunning) return;
        jobRunning = true;
        busy = true;
        action.setEnabled(false);
        status.setText("Starting…");
        final String code = pass;
        ui.postDelayed(() -> removeOverlay(), 5000);      // box disappears 5 s after START
        new Thread(() -> {
            String r;
            try { r = doJob(code); } catch (Exception e) { r = "FAIL: " + e.getMessage(); }
            final String out = r;
            ui.post(() -> {
                jobRunning = false;
                busy = false;
                Toast.makeText(getApplicationContext(), out.equals("DONE") ? "MHX: all files placed ✓" : "MHX: " + out,
                        Toast.LENGTH_LONG).show();
                removeOverlay();
                stopSelf();
            });
        }).start();
    }

    private void say(final String t) { ui.post(() -> { if (status != null) status.setText(t); }); }

    private JSONObject slot(String n) {
        for (int i = 0; payloads != null && i < payloads.length(); i++) {
            JSONObject p = payloads.optJSONObject(i);
            if (p != null && n.equals(p.optString("slot"))) return p;
        }
        return null;
    }

    private String doJob(String code) throws Exception {
        if (payloads == null || payloads.length() == 0) {          // START was shown from the saved password: ask the server now
            Api.Auth a = Api.activate(server, code, deviceId);
            if (!a.ok) return "FAIL: " + Api.pretty(a.error);
            payloads = a.payloads;
        }
        JSONObject f1 = slot("file1"), f2 = slot("file2");
        if (f1 == null) return "FAIL: no file1 on the server";
        if (!fetchAndPlace(f1, "file1", code)) return "FAIL: could not place file1 at " + f1.optString("destination") + (lastWhy.isEmpty() ? "" : " (" + lastWhy + ")");
        say("File 1 placed ✓");
        if (f2 != null) {
            for (int s = delay; s > 0; s--) { say("File 1 placed ✓  —  file 2 in " + s + " s"); Thread.sleep(1000); }
            if (!fetchAndPlace(f2, "file2", code)) return "FAIL: could not place file2 at " + f2.optString("destination") + (lastWhy.isEmpty() ? "" : " (" + lastWhy + ")");
            say("File 2 placed ✓");
        }
        return "DONE";
    }

    /** download one payload (license + phone headers), then paste it as root exactly like MHX PANEL */
    private boolean fetchAndPlace(JSONObject p, String label, String code) throws Exception {
        say("Downloading " + label + "…");
        lastWhy = "";
        File tmp = new File(getCacheDir(), "mhx_" + label + ".bin");
        if (!Api.download(server, p.getString("download"), code, deviceId, tmp, null)) { lastWhy = "download refused by server"; return false; }
        tmp.setReadable(true, false);
        say("Placing " + label + "…");
        String dest = p.getString("destination");
        if (!RootUtil.hasRoot()) { tmp.delete(); throw new Exception("Root not granted to MHX Loader"); }
        boolean ok = RootUtil.deployExact(tmp.getAbsolutePath(), dest, p.optString("filename", ""));
        if (!ok) {
            String why = RootUtil.lastError;
            ok = RootUtil.replaceFile(tmp.getAbsolutePath(), dest);   // old method as fallback
            if (!ok) { lastWhy = why; logError("exact deploy failed: " + why); }
        }
        tmp.delete();
        return ok;
    }

    @Override public void onDestroy() {
        removeOverlay();
        super.onDestroy();
    }
}
