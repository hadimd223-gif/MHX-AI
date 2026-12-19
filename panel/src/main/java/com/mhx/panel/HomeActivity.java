package com.mhx.panel;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONObject;

/** Screen after login: LOCATION on/off, START, STOP, key expiry and the 3-dot menu. Same purple theme as the login screen. */
public class HomeActivity extends Activity {
    private static final int BG = 0xFF05030B, CARD = 0xFF0E0A1A, BORDER = 0xFF4C3A8A;
    private static final int G1 = 0xFF6D28D9, G2 = 0xFFA855F7, TXT = 0xFFECEAF6, SUB = 0xFFA78BFA;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private TextView tvTitle, tvExpiry, tvStatus, btnLoc, btnStart, btnStop;
    private JSONObject home = new JSONObject();
    private boolean busy = false;

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LegendNet.init(this);
        prefs = getSharedPreferences(LegendNet.PREF, MODE_PRIVATE);
        if (LegendNet.token().isEmpty()) { goLogin(); return; }
        build();
        loadHome();
        tick();
    }

    private GradientDrawable shape(int fill, int stroke, int radius, boolean grad) {
        GradientDrawable g = grad ? new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{G1, G2}) : new GradientDrawable();
        if (!grad) g.setColor(fill);
        g.setCornerRadius(dp(radius));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    private TextView button(String text, boolean grad) {
        TextView t = new TextView(this);
        t.setText(text); t.setTextColor(Color.WHITE); t.setTextSize(16); t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER); t.setAllCaps(true);
        t.setBackground(shape(CARD, BORDER, 26, grad));
        t.setClickable(true);
        return t;
    }

    private void build() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(36), dp(20), dp(20));
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        tvTitle = new TextView(this);
        tvTitle.setText(getString(R.string.app_name)); tvTitle.setTextColor(TXT); tvTitle.setTextSize(22); tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(tvTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView dots = new TextView(this);
        dots.setText("⋮"); dots.setTextColor(TXT); dots.setTextSize(30); dots.setGravity(Gravity.CENTER);
        dots.setPadding(dp(14), 0, dp(6), 0);
        dots.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showMenu(v); } });
        head.addView(dots, new LinearLayout.LayoutParams(-2, dp(44)));
        col.addView(head, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(shape(CARD, BORDER, 18, false));
        TextView k = new TextView(this);
        k.setText("KEY EXPIRY"); k.setTextColor(SUB); k.setTextSize(12); k.setTypeface(Typeface.DEFAULT_BOLD);
        tvExpiry = new TextView(this);
        tvExpiry.setTextColor(TXT); tvExpiry.setTextSize(15);
        card.addView(k); card.addView(tvExpiry);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2);
        cl.topMargin = dp(22);
        col.addView(card, cl);

        btnLoc = button("LOCATION", true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(64));
        lp.topMargin = dp(30);
        col.addView(btnLoc, lp);
        btnLoc.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { toggleLocation(); } });

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        btnStart = button("START", true);
        btnStop = button("STOP", false);
        btnStop.setBackground(shape(0xFF3A1020, 0xFFB91C4C, 26, false));
        LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, dp(60), 1f);
        a.rightMargin = dp(8);
        LinearLayout.LayoutParams c = new LinearLayout.LayoutParams(0, dp(60), 1f);
        c.leftMargin = dp(8);
        row.addView(btnStart, a); row.addView(btnStop, c);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
        rl.topMargin = dp(16);
        col.addView(row, rl);
        btnStart.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { startFloating(); } });
        btnStop.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            stopService(new Intent(HomeActivity.this, FloatingActivity.class));
            status("Floating stopped");
        } });

        tvStatus = new TextView(this);
        tvStatus.setTextColor(SUB); tvStatus.setTextSize(13); tvStatus.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
        sl.topMargin = dp(18);
        col.addView(tvStatus, sl);
        setContentView(root);
        paintLoc();
    }

    private void status(String s) { if (tvStatus != null) tvStatus.setText(s); }

    private void paintLoc() {
        boolean on = prefs.getBoolean("locOn", false);
        String label = home.optString("location_label", "LOCATION");
        btnLoc.setText(label + (on ? "  •  ON" : "  •  OFF"));
        btnLoc.setBackground(on ? shape(0, 0, 26, true) : shape(CARD, BORDER, 26, false));
    }

    private void tick() {
        long until = prefs.getLong("untilMs", 0);
        String v = prefs.getString("validity", "--");
        long left = until - System.currentTimeMillis();
        String rem = "";
        if (until > 0) {
            if (left <= 0) rem = "  (expired)";
            else {
                long m = left / 60000, d = m / 1440, h = (m % 1440) / 60;
                rem = "  (" + (d > 0 ? d + "d " : "") + h + "h " + (m % 60) + "m left)";
            }
        }
        if (tvExpiry != null) tvExpiry.setText(v + rem);
        ui.postDelayed(new Runnable() { @Override public void run() { tick(); } }, 30000);
    }

    private void goLogin() {
        LegendNet.clearLogin();
        startActivity(new Intent(this, LoginActivity.class));
        finish();
    }

    private void loadHome() {
        new Thread(new Runnable() { @Override public void run() {
            Object[] r = LegendNet.post("/api/legend/home", new JSONObject(), true);
            final int code = (Integer) r[0];
            try {
                if (code == 401) { ui.post(new Runnable() { @Override public void run() { Toast.makeText(HomeActivity.this, "Key expired or blocked", Toast.LENGTH_LONG).show(); goLogin(); } }); return; }
                if (code != 200) return;
                final JSONObject j = new JSONObject((String) r[1]);
                prefs.edit().putInt("floatSecs", j.optInt("float_seconds", 0)).apply();
                LegendNet.checkMe();
                ui.post(new Runnable() { @Override public void run() {
                    home = j;
                    if (tvTitle != null) tvTitle.setText(j.optString("app_name", getString(R.string.app_name)));
                    paintLoc();
                } });
            } catch (Throwable ignored) {}
        } }).start();
    }

    private void showMenu(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        Menu menu = m.getMenu();
        menu.add(0, 1, 0, "Update Channel");
        menu.add(0, 2, 1, "Chat Channel");
        menu.add(0, 3, 2, "Admin Support");
        menu.add(0, 4, 3, "Logout");
        m.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override public boolean onMenuItemClick(android.view.MenuItem it) {
                switch (it.getItemId()) {
                    case 1: open(home.optString("update_channel", "")); break;
                    case 2: open(home.optString("chat_channel", "")); break;
                    case 3: open(home.optString("admin_support", "")); break;
                    case 4:
                        stopService(new Intent(HomeActivity.this, FloatingActivity.class));
                        new Thread(new Runnable() { @Override public void run() { LegendNet.post("/api/panel/logout", new JSONObject(), true); } }).start();
                        goLogin();
                        break;
                }
                return true;
            }
        });
        m.show();
    }

    private void open(String url) {
        if (url == null || url.isEmpty()) { Toast.makeText(this, "Link not set yet", Toast.LENGTH_SHORT).show(); return; }
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Throwable t) { Toast.makeText(this, "Cannot open link", Toast.LENGTH_SHORT).show(); }
    }

    private void startFloating() {
        try {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                Toast.makeText(this, "Please grant overlay permission", Toast.LENGTH_SHORT).show();
                return;
            }
            Intent svc = new Intent(this, FloatingActivity.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc); else startService(svc);
            int s = prefs.getInt("floatSecs", 0);
            status(s > 0 ? "Floating started — closes in " + s + "s" : "Floating started");
        } catch (Throwable t) { Toast.makeText(this, "Error: " + t.getMessage(), Toast.LENGTH_LONG).show(); }
    }

    // ---------- LOCATION file on/off ----------
    private String destination(String url) {
        String p = home.optString("location_path", "").trim();
        String name = home.optString("location_file_name", "").trim();
        if (p.isEmpty()) return "";
        if (p.endsWith("/")) {
            if (name.isEmpty()) {
                String u = url == null ? "" : url;
                int q = u.indexOf('?'); if (q > 0) u = u.substring(0, q);
                name = u.substring(u.lastIndexOf('/') + 1);
            }
            return name.isEmpty() ? "" : p + name;
        }
        return p;
    }

    private void toggleLocation() {
        if (busy) return;
        final String mod = home.optString("location_mod_url", "");
        final String org = home.optString("location_original_url", "");
        final boolean turnOn = !prefs.getBoolean("locOn", false);
        final String dst = destination(turnOn ? mod : (org.isEmpty() ? mod : org));
        if (mod.isEmpty() || dst.isEmpty()) { Toast.makeText(this, "Admin has not set the file/path yet", Toast.LENGTH_LONG).show(); return; }
        busy = true;
        status(turnOn ? "Installing file..." : "Restoring original...");
        new Thread(new Runnable() { @Override public void run() {
            String err = null;
            try {
                if (!RootUtil.hasRoot()) throw new Exception("Root access not available");
                String parent = dst.substring(0, dst.lastIndexOf('/'));
                if (parent.length() > 0) RootUtil.su("mkdir -p " + RootUtil.q(parent), 20000L);
                if (turnOn || !org.isEmpty()) {
                    File tmp = new File(getCacheDir(), "loc.tmp");
                    download(turnOn ? mod : org, tmp);
                    boolean ok = RootUtil.replaceFile(tmp.getAbsolutePath(), dst);
                    tmp.delete();
                    if (!ok) throw new Exception("Could not write to the path");
                } else {
                    RootUtil.remove(dst); // no original given: just delete our file
                }
            } catch (Throwable t) { err = t.getMessage() == null ? "Failed" : t.getMessage(); }
            final String fe = err;
            ui.post(new Runnable() { @Override public void run() {
                busy = false;
                if (fe == null) {
                    prefs.edit().putBoolean("locOn", turnOn).apply();
                    status(turnOn ? "File installed ✔" : "Original restored ✔");
                } else status("Failed: " + fe);
                paintLoc();
            } });
        } }).start();
    }

    private void download(String url, File out) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000); c.setReadTimeout(60000); c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "MHX-PANEL/1.0");
        if (c.getResponseCode() / 100 != 2) throw new Exception("Download failed (HTTP " + c.getResponseCode() + ")");
        InputStream in = c.getInputStream();
        FileOutputStream os = new FileOutputStream(out);
        byte[] buf = new byte[16384]; int n;
        while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        os.close(); in.close(); c.disconnect();
        if (out.length() == 0) throw new Exception("Empty file");
    }

    @Override protected void onResume() { super.onResume(); if (tvTitle != null) loadHome(); }
}
