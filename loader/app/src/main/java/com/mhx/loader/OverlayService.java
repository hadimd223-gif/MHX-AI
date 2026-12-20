package com.mhx.loader;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Floating box, opened/closed by the module's service.sh (extras: cmd=show|hide, dir, name, server, delay).
 *
 * show : box appears. If a password is in the clipboard (or was used last time) it logs in by itself and
 *        the START button appears. Otherwise type the password and tap UNLOCK.
 * START: (files are placed with RootUtil, the same root code as MHX PANEL)  the box stays 5 seconds, then disappears. The service keeps running in the background:
 *        file1 is downloaded + placed, then after <delay> seconds file2. A toast tells the result.
 * hide : (target app left for good) box removed; the service stops unless a file job is still running.
 */
public class OverlayService extends Service {
    private static final Pattern PW = Pattern.compile("[A-Za-z0-9._@#!$%+\\-]{4,64}");
    private WindowManager wm;
    private LinearLayout root;
    private WindowManager.LayoutParams lp;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String dir = "", server = "", deviceId = "", name = "MHX", pass = "";
    private int delay = 15;
    private JSONArray payloads = new JSONArray();
    private EditText pw;
    private Button action;
    private TextView status;
    private boolean unlocked = false, busy = false, jobRunning = false, autoTried = false;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        startFg();   // must be called quickly after every start-foreground-service
        String cmd = i == null ? null : i.getStringExtra("cmd");
        if ("hide".equals(cmd)) {
            removeOverlay();
            if (!jobRunning) stopSelf();
            return START_NOT_STICKY;
        }
        if (i != null) {
            if (i.getStringExtra("dir") != null) dir = i.getStringExtra("dir");
            if (i.getStringExtra("server") != null) server = i.getStringExtra("server");
            if (i.getStringExtra("name") != null) name = i.getStringExtra("name");
            delay = i.getIntExtra("delay", delay);
        }
        deviceId = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
        if (dir.isEmpty() || server.isEmpty()) { logError("missing dir/server extras"); stopSelf(); return START_NOT_STICKY; }
        try {
            if (root == null && !jobRunning) build();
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

    private void build() {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        autoTried = false;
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
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView close = new TextView(this);
        close.setText("  ✕  ");
        close.setTextColor(Color.WHITE);
        close.setTextSize(18);
        close.setOnClickListener(v -> { removeOverlay(); if (!jobRunning) stopSelf(); });
        head.addView(close);
        root.addView(head);

        pw = new EditText(this);
        pw.setHint("Password");
        pw.setHintTextColor(Color.GRAY);
        pw.setTextColor(Color.WHITE);
        pw.setSingleLine(true);
        pw.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        root.addView(pw, new LinearLayout.LayoutParams(dp(220), -2));

        action = new Button(this);
        action.setOnClickListener(v -> onAction());
        root.addView(action, new LinearLayout.LayoutParams(-1, -2));

        status = new TextView(this);
        status.setTextColor(Color.parseColor("#B8C2D6"));
        status.setTextSize(12);
        root.addView(status);

        if (unlocked) { pw.setVisibility(View.GONE); action.setText("START"); status.setText("Unlocked. Tap START."); }
        else { action.setText("UNLOCK"); status.setText("Copy your password, or type it"); }

        lp = new WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = dp(24);
        lp.y = dp(90);
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN;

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

        // Android lets an app read the clipboard only while its window has focus -> do it on first focus
        root.getViewTreeObserver().addOnWindowFocusChangeListener(new ViewTreeObserver.OnWindowFocusChangeListener() {
            @Override public void onWindowFocusChanged(boolean hasFocus) {
                if (hasFocus && !autoTried && !unlocked) { autoTried = true; ui.postDelayed(() -> autoLogin(), 200); }
            }
        });
    }

    private void removeOverlay() {
        try { if (root != null && wm != null) wm.removeView(root); } catch (Exception ignored) { }
        root = null;
    }

    // ---------------- password handling ----------------
    private SharedPreferences prefs() { return getSharedPreferences("mhx", MODE_PRIVATE); }

    private void autoLogin() {
        if (unlocked || busy || root == null) return;
        List<String> c = new ArrayList<>();
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                ClipData cd = cm.getPrimaryClip();
                if (cd != null && cd.getItemCount() > 0) {
                    CharSequence t = cd.getItemAt(0).coerceToText(this);
                    if (t != null) { String x = t.toString().trim(); if (PW.matcher(x).matches()) c.add(x); }
                }
            }
        } catch (Exception ignored) { }
        String saved = prefs().getString("pw", "");
        if (PW.matcher(saved).matches() && !c.contains(saved)) c.add(saved);
        if (c.isEmpty()) return;               // nothing to try: the person types the password
        unlock(c, true);
    }

    private void onAction() {
        if (busy) return;
        if (!unlocked) {
            String t = pw.getText().toString().trim();
            if (t.isEmpty()) { status.setText("Enter the password"); return; }
            List<String> c = new ArrayList<>();
            c.add(t);
            unlock(c, false);
        } else {
            start();
        }
    }

    private void unlock(final List<String> candidates, final boolean auto) {
        busy = true;
        action.setEnabled(false);
        status.setText(auto ? "Logging in…" : "Checking password…");
        new Thread(() -> {
            String result = "ERR:invalid_license";
            String used = "";
            try {
                for (String code : candidates) {
                    result = doUnlock(code);
                    used = code;
                    if (result.equals("OK") || !result.equals("ERR:invalid_license")) break;
                }
            } catch (Exception e) { result = "NETWORK"; }
            final String out = result, ok = used;
            ui.post(() -> unlocked(out, ok, auto));
        }).start();
    }

    private void unlocked(String out, String code, boolean auto) {
        busy = false;
        if (action != null) action.setEnabled(true);
        if (status == null) return;
        if (out.equals("OK")) {
            unlocked = true;
            pass = code;
            prefs().edit().putString("pw", code).apply();
            pw.setVisibility(View.GONE);
            action.setText("START");
            status.setText("Unlocked. Tap START.");
        } else if (out.equals("NETWORK")) {
            status.setText("No internet / server not reachable");
        } else if (out.startsWith("ERR:")) {
            status.setText(auto && out.equals("ERR:invalid_license") ? "Copy your password, or type it" : pretty(out.substring(4)));
        } else status.setText(out);
    }

    private HttpURLConnection open(String path) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(server + path).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(60000);
        return c;
    }

    private String doUnlock(String code) throws Exception {
        HttpURLConnection c = open("/api/ai/activate");
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        JSONObject b = new JSONObject();
        b.put("license", code);
        b.put("device_id", deviceId);
        try (OutputStream o = c.getOutputStream()) { o.write(b.toString().getBytes("UTF-8")); }
        int rc = c.getResponseCode();
        InputStream in = rc >= 400 ? c.getErrorStream() : c.getInputStream();
        StringBuilder sb = new StringBuilder();
        if (in != null) {
            BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            String l;
            while ((l = r.readLine()) != null) sb.append(l);
        }
        JSONObject j = new JSONObject(sb.toString());
        if (j.optBoolean("ok")) { payloads = j.optJSONArray("payloads"); return "OK"; }
        return "ERR:" + j.optString("error", "unknown");
    }

    private String pretty(String err) {
        switch (err) {
            case "invalid_license": return "Wrong password";
            case "expired": return "This password has expired";
            case "device_limit": return "Phone limit reached for this password";
            case "too_many_tries": return "Too many tries, wait a few minutes";
            case "missing_fields": return "Enter the password";
            default: return err;
        }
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
        JSONObject f1 = slot("file1"), f2 = slot("file2");
        if (f1 == null) return "FAIL: no file1 on the server";
        if (!fetchAndPlace(f1, "file1", code)) return "FAIL: could not place file1 at " + f1.optString("destination");
        say("File 1 placed ✓");
        if (f2 != null) {
            for (int s = delay; s > 0; s--) { say("File 1 placed ✓  —  file 2 in " + s + " s"); Thread.sleep(1000); }
            if (!fetchAndPlace(f2, "file2", code)) return "FAIL: could not place file2 at " + f2.optString("destination");
            say("File 2 placed ✓");
        }
        return "DONE";
    }

    /** download one payload (license + phone headers), then place it as root with <module>/mhx_place.sh */
    private boolean fetchAndPlace(JSONObject p, String label, String code) throws Exception {
        say("Downloading " + label + "…");
        File tmp = new File(getCacheDir(), "mhx_" + label + ".bin");
        HttpURLConnection c = open(p.getString("download"));
        c.setRequestProperty("X-AI-License", code);
        c.setRequestProperty("X-AI-Device", deviceId);
        if (c.getResponseCode() != 200) return false;
        try (InputStream in = c.getInputStream(); FileOutputStream o = new FileOutputStream(tmp)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        }
        tmp.setReadable(true, false);
        say("Placing " + label + "…");
        String dest = p.getString("destination");
        // same root method as the MHX PANEL app: every su mode, temp file + mv, owner/SELinux copy, byte-verify
        if (!RootUtil.hasRoot()) { tmp.delete(); throw new Exception("Root not granted to MHX Loader"); }
        boolean ok = RootUtil.replaceFile(tmp.getAbsolutePath(), dest);
        if (!ok) {
            String parent = dest.contains("/") ? dest.substring(0, dest.lastIndexOf('/')) : "/";
            logError("could not write " + dest + "\n" + RootUtil.su("id; getenforce; ls -ldZ " + RootUtil.q(parent), 20000L).out);
        }
        tmp.delete();
        return ok;
    }

    @Override public void onDestroy() {
        removeOverlay();
        super.onDestroy();
    }
}
