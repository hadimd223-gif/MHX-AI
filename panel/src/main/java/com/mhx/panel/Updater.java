package com.mhx.panel;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import org.json.JSONObject;

/**
 * "UPDATE AVAILABLE" popup. The admin releases a new APK from Admin > MHX PANEL (app = panel);
 * every phone running an older version sees this big animated card. UPDATE NOW downloads the newest
 * APK with a live % and then opens the Android installer.
 */
public final class Updater {
    private Updater() {}

    private static boolean shown = false;
    private static Dialog current;

    public static void check(final Activity a) {
        LegendNet.init(a);
        new Thread(new Runnable() { @Override public void run() {
            try {
                final String cur = a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName;
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(
                        LegendNet.base() + "/api/app/latest?app=panel&cur=" + Uri.encode(cur == null ? "0" : cur)).openConnection();
                c.setConnectTimeout(10000); c.setReadTimeout(10000);
                if (c.getResponseCode() != 200) return;
                java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream(), "UTF-8"));
                StringBuilder sb = new StringBuilder(); String ln;
                while ((ln = r.readLine()) != null) sb.append(ln);
                r.close();
                final JSONObject j = new JSONObject(sb.toString());
                final String v = j.optString("version", "");
                if (v.isEmpty() || v.equals("null") || !newer(v, cur == null ? "0" : cur)) return;
                final boolean blocked = j.optBoolean("blocked", false) || j.optBoolean("force", false);
                final String url = abs(j.optString("url", ""));
                final String notes = j.optString("notes", "");
                new Handler(Looper.getMainLooper()).post(new Runnable() { @Override public void run() {
                    if (a.isFinishing()) return;
                    if (shown && !blocked) return;
                    if (current != null && current.isShowing()) return;
                    shown = true;
                    show(a, v, cur, notes, url, blocked);
                } });
            } catch (Throwable ignored) {}
        } }).start();
    }

    private static String abs(String u) {
        if (u == null || u.isEmpty()) return "";
        return u.startsWith("http") ? u : LegendNet.base() + u;
    }

    static boolean newer(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? num(x[i]) : 0, q = i < y.length ? num(y[i]) : 0;
            if (p != q) return p > q;
        }
        return false;
    }

    private static int num(String s) { try { return Integer.parseInt(s.replaceAll("[^0-9]", "")); } catch (Throwable t) { return 0; } }

    private static int dp(Activity a, int v) { return (int) (v * a.getResources().getDisplayMetrics().density + 0.5f); }

    private static GradientDrawable box(Activity a, int fill, int stroke, int radius, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill); d.setCornerRadius(dp(a, radius));
        if (strokeDp > 0) d.setStroke(dp(a, strokeDp), stroke);
        return d;
    }

    private static TextView tv(Activity a, String t, int sp, int color, boolean bold) {
        TextView x = new TextView(a);
        x.setText(t); x.setTextSize(sp); x.setTextColor(color);
        x.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        x.setGravity(Gravity.CENTER);
        return x;
    }

    private static void show(final Activity a, String ver, String cur, String notes, final String url, final boolean blocked) {
        final Dialog d = new Dialog(a, android.R.style.Theme_Translucent_NoTitleBar);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setCancelable(!blocked);
        current = d;

        FrameLayout root = new FrameLayout(a);
        root.setBackgroundColor(0xCC03010A);
        root.setPadding(dp(a, 22), dp(a, 22), dp(a, 22), dp(a, 22));

        final LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(a, 22), dp(a, 26), dp(a, 22), dp(a, 22));
        card.setBackground(box(a, 0xFF120A26, 0xFF8B5CF6, 26, 2));
        if (Build.VERSION.SDK_INT >= 21) card.setElevation(dp(a, 18));
        root.addView(card, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));

        // pulsing arrow badge
        final TextView badge = tv(a, "⬆", 38, Color.WHITE, true);
        badge.setBackground(box(a, 0xFF7C3AED, 0xFFC026D3, 60, 3));
        card.addView(badge, new LinearLayout.LayoutParams(dp(a, 92), dp(a, 92)));
        ObjectAnimator pulse = ObjectAnimator.ofPropertyValuesHolder(badge,
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.12f),
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.12f));
        pulse.setDuration(900); pulse.setRepeatCount(ValueAnimator.INFINITE); pulse.setRepeatMode(ValueAnimator.REVERSE);
        pulse.start();

        TextView title = tv(a, "UPDATE AVAILABLE", 24, Color.WHITE, true);
        if (Build.VERSION.SDK_INT >= 21) title.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2); tl.topMargin = dp(a, 16);
        card.addView(title, tl);

        TextView vv = tv(a, "New version v" + ver + "   •   current v" + cur, 13, 0xFFC4B5FD, true);
        LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(-2, -2); vl.topMargin = dp(a, 6);
        card.addView(vv, vl);

        if (notes != null && notes.trim().length() > 0) {
            ScrollView sv = new ScrollView(a);
            TextView nt = tv(a, notes.trim(), 14, 0xFFE9E3FF, false);
            nt.setGravity(Gravity.START);
            nt.setPadding(dp(a, 14), dp(a, 12), dp(a, 14), dp(a, 12));
            nt.setBackground(box(a, 0x33000000, 0x33FFFFFF, 14, 1));
            sv.addView(nt);
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, dp(a, 110)); sl.topMargin = dp(a, 14);
            card.addView(sv, sl);
        }

        // progress area (hidden until UPDATE NOW)
        final LinearLayout prog = new LinearLayout(a);
        prog.setOrientation(LinearLayout.VERTICAL);
        prog.setGravity(Gravity.CENTER_HORIZONTAL);
        prog.setVisibility(View.GONE);
        final TextView pct = tv(a, "0%", 34, 0xFF22D3EE, true);
        prog.addView(pct);
        final FrameLayout track = new FrameLayout(a);
        track.setBackground(box(a, 0xFF1E1438, 0xFF4C1D95, 6, 1));
        final View fill = new View(a);
        fill.setBackground(box(a, 0xFFA855F7, 0, 6, 0));
        track.addView(fill, new FrameLayout.LayoutParams(0, -1));
        LinearLayout.LayoutParams trl = new LinearLayout.LayoutParams(-1, dp(a, 10)); trl.topMargin = dp(a, 8);
        prog.addView(track, trl);
        final TextView st = tv(a, "Downloading update...", 12, 0xFFA78BFA, true);
        LinearLayout.LayoutParams stl = new LinearLayout.LayoutParams(-2, -2); stl.topMargin = dp(a, 8);
        prog.addView(st, stl);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-1, -2); pl.topMargin = dp(a, 16);
        card.addView(prog, pl);

        final TextView btn = tv(a, "UPDATE NOW", 17, Color.WHITE, true);
        btn.setBackground(box(a, 0xFF7C3AED, 0xFFC026D3, 28, 2));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, dp(a, 54)); bl.topMargin = dp(a, 20);
        card.addView(btn, bl);

        final TextView later = tv(a, "LATER", 14, 0xFFA78BFA, true);
        later.setPadding(0, dp(a, 12), 0, dp(a, 4));
        if (!blocked) card.addView(later, new LinearLayout.LayoutParams(-2, -2));
        later.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { d.dismiss(); } });

        final File apk = new File(a.getCacheDir(), "update/mhx-panel-update.apk");
        final boolean[] busy = {false};
        final boolean[] downloaded = {false};
        final int[] barW = {0};
        track.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) { barW[0] = r - l; }
        });

        btn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            if (busy[0]) return;
            if (downloaded[0]) { install(a, apk, st); return; }
            if (url.isEmpty()) { Toast.makeText(a, "Download link not set by admin", Toast.LENGTH_LONG).show(); return; }
            busy[0] = true;
            btn.setAlpha(0.45f); btn.setText("DOWNLOADING...");
            later.setVisibility(View.GONE);
            prog.setVisibility(View.VISIBLE);
            prog.setAlpha(0f); prog.animate().alpha(1f).setDuration(250).start();
            final Handler ui = new Handler(Looper.getMainLooper());
            new Thread(new Runnable() { @Override public void run() {
                apk.getParentFile().mkdirs();
                final Fetcher.Result r = Fetcher.download(url, apk, new Fetcher.Progress() {
                    @Override public void on(final long done, final long total) {
                        final int p = total > 0 ? (int) Math.min(100, done * 100 / total) : 0;
                        ui.post(new Runnable() { @Override public void run() {
                            pct.setText(total > 0 ? p + "%" : (done / 1048576) + " MB");
                            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) fill.getLayoutParams();
                            lp.width = total > 0 ? barW[0] * p / 100 : 0;
                            fill.setLayoutParams(lp);
                        } });
                    }
                });
                ui.post(new Runnable() { @Override public void run() {
                    busy[0] = false;
                    if (r.ok && apk.length() > 100000) {
                        downloaded[0] = true;
                        pct.setText("100%");
                        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) fill.getLayoutParams();
                        lp.width = barW[0]; fill.setLayoutParams(lp);
                        st.setText("Download complete ✔");
                        btn.setAlpha(1f); btn.setText("INSTALL NOW");
                        install(a, apk, st);
                    } else {
                        st.setText("Download failed: " + r.error);
                        btn.setAlpha(1f); btn.setText("TRY AGAIN");
                        if (!blocked) later.setVisibility(View.VISIBLE);
                    }
                } });
            } }).start();
        } });

        d.setContentView(root, new ViewGroup.LayoutParams(-1, -1));
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(-1, -1);
        }
        d.show();
        card.setScaleX(0.7f); card.setScaleY(0.7f); card.setAlpha(0f);
        card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(420).setInterpolator(new OvershootInterpolator(1.3f)).start();
    }

    private static void install(Activity a, File apk, TextView st) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
                st.setText("Allow \"Install unknown apps\" for this app, come back and tap INSTALL NOW");
                Toast.makeText(a, "Please allow installing from this app", Toast.LENGTH_LONG).show();
                a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())));
                return;
            }
            Uri u = androidx.core.content.FileProvider.getUriForFile(a, a.getPackageName() + ".fileprovider", apk);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(u, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
            st.setText("Installer opened — tap INSTALL");
        } catch (Throwable t) {
            st.setText("Cannot open installer: " + t.getMessage());
        }
    }
}
