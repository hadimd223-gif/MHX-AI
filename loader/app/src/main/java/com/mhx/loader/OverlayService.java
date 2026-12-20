package com.mhx.loader;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import android.provider.Settings;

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

/**
 * Floating box opened by the module's service.sh when the target app is in front.
 * Step 1: password -> POST <server>/api/ai/activate {license, device_id}  (the admin panel decides: phones, days, on/off)
 * Step 2: START    -> downloads file1, places it (su + <dir>/mhx_place.sh), waits <delay> s, same for file2
 * Extras: "dir" = module folder, "name" = title, "server" = https://..., "delay" = seconds.
 */
public class OverlayService extends Service {
    private WindowManager wm;
    private LinearLayout root;
    private WindowManager.LayoutParams lp;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String dir = "", pass = "", server = "", deviceId = "";
    private int delay = 15;
    private JSONArray payloads = new JSONArray();
    private EditText pw;
    private Button action;
    private TextView status;
    private boolean unlocked = false, busy = false;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        startFg();
        if (i != null && root == null) {
            dir = i.getStringExtra("dir") == null ? "" : i.getStringExtra("dir");
            String name = i.getStringExtra("name");
            server = i.getStringExtra("server") == null ? "" : i.getStringExtra("server");
            delay = i.getIntExtra("delay", 15);
            deviceId = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
            if (dir.isEmpty() || server.isEmpty()) { stopSelf(); return START_NOT_STICKY; }
            build(name == null ? "MHX" : name);
        }
        return START_NOT_STICKY;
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

    private void build(String name) {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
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
        close.setOnClickListener(v -> stopSelf());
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
        action.setText("UNLOCK");
        action.setOnClickListener(v -> onAction());
        root.addView(action, new LinearLayout.LayoutParams(-1, -2));

        status = new TextView(this);
        status.setTextColor(Color.parseColor("#B8C2D6"));
        status.setTextSize(12);
        root.addView(status);

        lp = new WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = dp(24);
        lp.y = dp(90);
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN;

        // drag the box by its title bar
        head.setOnTouchListener(new View.OnTouchListener() {
            int sx, sy; float tx, ty;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN: sx = lp.x; sy = lp.y; tx = e.getRawX(); ty = e.getRawY(); return true;
                    case MotionEvent.ACTION_MOVE:
                        lp.x = sx + (int) (e.getRawX() - tx); lp.y = sy + (int) (e.getRawY() - ty);
                        wm.updateViewLayout(root, lp); return true;
                }
                return false;
            }
        });
        try { wm.addView(root, lp); } catch (Exception ex) { stopSelf(); }
    }

    private void onAction() {
        if (busy) return;
        if (!unlocked) {
            pass = pw.getText().toString();
            if (pass.isEmpty()) { status.setText("Enter the password"); return; }
            run("check", false);
        } else {
            run("start", true);
        }
    }

    private static String q(String s) { return "'" + s.replace("'", "'\\''") + "'"; }

    private void say(final String t) { ui.post(() -> status.setText(t)); }

    private void run(final String what, final boolean start) {
        busy = true;
        action.setEnabled(false);
        status.setText(start ? "Starting…" : "Checking password…");
        new Thread(() -> {
            String result;
            try { result = start ? doStart() : doUnlock(); } catch (Exception e) { result = "NETWORK: " + e.getMessage(); }
            final String out = result;
            ui.post(() -> finish(start, out));
        }).start();
    }

    private HttpURLConnection open(String path) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(server + path).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(60000);
        return c;
    }

    private String doUnlock() throws Exception {
        HttpURLConnection c = open("/api/ai/activate");
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        JSONObject b = new JSONObject();
        b.put("license", pass);
        b.put("device_id", deviceId);
        try (OutputStream o = c.getOutputStream()) { o.write(b.toString().getBytes("UTF-8")); }
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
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

    private JSONObject slot(String name) {
        for (int i = 0; payloads != null && i < payloads.length(); i++) {
            JSONObject p = payloads.optJSONObject(i);
            if (p != null && name.equals(p.optString("slot"))) return p;
        }
        return null;
    }

    /** download one payload with license+phone headers, then place it as root */
    private boolean fetchAndPlace(JSONObject p, String label) throws Exception {
        say("Downloading " + label + "…");
        File tmp = new File(getCacheDir(), "mhx_" + label + ".bin");
        HttpURLConnection c = open(p.getString("download"));
        c.setRequestProperty("X-AI-License", pass);
        c.setRequestProperty("X-AI-Device", deviceId);
        if (c.getResponseCode() != 200) return false;
        try (InputStream in = c.getInputStream(); FileOutputStream o = new FileOutputStream(tmp)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        }
        tmp.setReadable(true, false);
        say("Placing " + label + "…");
        Process pr = new ProcessBuilder("su", "-c", "sh " + q(dir + "/mhx_place.sh") + " " + q(tmp.getAbsolutePath())
                + " " + q(p.getString("destination"))).redirectErrorStream(true).start();
        BufferedReader r = new BufferedReader(new InputStreamReader(pr.getInputStream()));
        StringBuilder sb = new StringBuilder();
        String l;
        while ((l = r.readLine()) != null) sb.append(l);
        pr.waitFor();
        tmp.delete();
        return sb.toString().contains("PLACED");
    }

    private String doStart() throws Exception {
        JSONObject f1 = slot("file1"), f2 = slot("file2");
        if (f1 == null) return "FAIL: no file1 on the server";
        if (!fetchAndPlace(f1, "file1")) return "FAIL: file1 (root / path / download)";
        say("File 1 placed ✓");
        if (f2 != null) {
            for (int s = delay; s > 0; s--) { say("File 1 placed ✓  —  file 2 in " + s + " s"); Thread.sleep(1000); }
            if (!fetchAndPlace(f2, "file2")) return "FAIL: file2 (root / path / download)";
        }
        return "DONE";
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

    private void finish(boolean start, String out) {
        busy = false;
        action.setEnabled(true);
        if (out.startsWith("ERR:")) { status.setText(pretty(out.substring(4))); return; }
        if (out.startsWith("NETWORK")) { status.setText("No internet / server not reachable"); return; }
        if (!start) {
            if (out.equals("OK")) {
                unlocked = true;
                pw.setVisibility(View.GONE);
                action.setText("START");
                status.setText("Unlocked. Tap START.");
            } else status.setText(out);
        } else {
            if (out.equals("DONE")) { action.setText("START again"); status.setText("Done ✓"); }
            else status.setText(out);
        }
    }

    @Override public void onDestroy() {
        try { if (root != null) wm.removeView(root); } catch (Exception ignored) { }
        root = null;
        super.onDestroy();
    }
}
