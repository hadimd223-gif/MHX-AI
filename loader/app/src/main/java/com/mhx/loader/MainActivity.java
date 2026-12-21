package com.mhx.loader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * MHX Loader page. Bottom bar:  Home | Files | Profile (far right)
 *  Home    : module name (set in admin), password typed ONCE (saved, the floating box logs in with it by itself)
 *  Files   : categories made in the admin page. Module category -> download + flash with root. Files category -> saved to Download/MHX Panel/
 *  Profile : hardware ID, support PIN, password validity, Extend Validity, Contact (Telegram)
 */
public class MainActivity extends Activity {
    private static final int BG = Color.parseColor("#0B0620"), CARD = Color.parseColor("#1E1145"),
            ORANGE = Color.parseColor("#FF7A00"), TEXT = Color.WHITE, MUTED = Color.parseColor("#B8C2D6"),
            DIM = Color.parseColor("#6B7690");

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private String server = "", name = "MHX Loader", pkg = "", deviceId = "";

    // pages + nav
    private ScrollView pageHome, pageFiles, pageProfile;
    private TextView navHome, navFiles, navProfile;

    // home
    private TextView title, sub, loginInfo;
    private EditText pw;
    private Button unlockBtn, changeBtn;

    // files
    private TextView filesInfo;
    private LinearLayout chipRow, fileList;
    private Button rebootBtn;
    private JSONArray cats = new JSONArray();
    private int selCat = 0;
    private boolean busyJob = false;

    // profile
    private TextView pHw, pPin, pExp, pStatus;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = Api.prefs(this);
        deviceId = Api.deviceId(this);
        applyIntent(getIntent());
        buildUi();
        refreshConfigThenStart();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        applyIntent(i);
        refreshConfigThenStart();
    }

    // ---------------- config: name / server come from the module (mhx.conf) ----------------
    private void applyIntent(Intent i) {
        if (i == null) return;
        String s = i.getStringExtra("server"), n = i.getStringExtra("name"), p = i.getStringExtra("pkg");
        SharedPreferences.Editor e = prefs.edit();
        if (s != null && !s.isEmpty()) e.putString("server", s);
        if (n != null && !n.isEmpty()) e.putString("name", n);
        if (p != null && !p.isEmpty()) e.putString("pkg", p);
        e.apply();
    }

    private static String confVal(String line) {
        int k = line.indexOf('=');
        String v = k < 0 ? "" : line.substring(k + 1).trim();
        if (v.length() >= 2 && v.startsWith("'") && v.endsWith("'")) v = v.substring(1, v.length() - 1).replace("'\\''", "'");
        return v;
    }

    private void refreshConfigThenStart() {
        loadCfgFromPrefs();
        if (!server.isEmpty()) { showState(); return; }
        // opened from the app icon: read the module's config with root
        new Thread(() -> {
            RootUtil.Res r = RootUtil.su("for f in /data/adb/modules/*/mhx.conf; do [ -f \"$f\" ] && { echo \"@@$f\"; cat \"$f\"; }; done", 20000L);
            String nm = "", sv = "", pk = "";
            boolean got = false;
            for (String l : r.out.split("\\r?\\n")) {
                if (l.startsWith("@@")) { if (got) break; got = true; continue; }
                if (l.startsWith("MODNAME=")) nm = confVal(l);
                else if (l.startsWith("SERVER_URL=")) sv = confVal(l);
                else if (l.startsWith("TARGET_PKG=")) pk = confVal(l);
            }
            if (!sv.isEmpty()) prefs.edit().putString("server", sv).putString("name", nm).putString("pkg", pk).apply();
            ui.post(() -> { loadCfgFromPrefs(); showState(); });
        }).start();
    }

    private void loadCfgFromPrefs() {
        server = prefs.getString("server", "");
        String n = prefs.getString("name", "");
        name = n.isEmpty() ? "MHX Loader" : n;
        pkg = prefs.getString("pkg", "");
        if (title != null) { title.setText(name); sub.setText(pkg); }
    }

    // ---------------- small UI helpers ----------------
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private GradientDrawable box(int color, int radius) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{color, Color.rgb(48, 22, 92), Color.rgb(10, 40, 66)});
        g.setCornerRadius(dp(radius));
        g.setStroke(dp(1), Color.argb(190, 0, 229, 255));
        return g;
    }

    private Button btn(String t, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(true);
        b.setTextColor(Color.WHITE);
        GradientDrawable glow = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.rgb(255, 46, 147), Color.rgb(138, 63, 252), Color.rgb(0, 184, 230)});
        glow.setCornerRadius(dp(12));
        glow.setStroke(dp(1), Color.rgb(190, 240, 255));
        b.setBackground(glow);
        b.setOnClickListener(l);
        return b;
    }

    private TextView tv(String t, int size, int color) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(size);
        v.setTextColor(color);
        return v;
    }

    private LinearLayout card(LinearLayout parent, int topMargin) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(14), dp(14), dp(14));
        c.setBackground(box(CARD, 16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(topMargin);
        parent.addView(c, lp);
        return c;
    }

    private LinearLayout pageBody(ScrollView sv) {
        sv.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(45, 10, 70), BG, Color.rgb(4, 36, 56)}));
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(18), dp(34), dp(18), dp(24));
        sv.addView(l);
        return l;
    }

    private void copy(String label, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
        } catch (Throwable ignored) { }
    }

    // ---------------- build the 3 pages + bottom bar ----------------
    private void buildUi() {
        LinearLayout rootCol = new LinearLayout(this);
        rootCol.setOrientation(LinearLayout.VERTICAL);
        rootCol.setBackgroundColor(BG);
        FrameLayout frame = new FrameLayout(this);
        rootCol.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1));

        pageHome = new ScrollView(this);
        pageFiles = new ScrollView(this);
        pageProfile = new ScrollView(this);
        buildHome(pageBody(pageHome));
        buildFiles(pageBody(pageFiles));
        buildProfile(pageBody(pageProfile));
        frame.addView(pageHome);
        frame.addView(pageFiles);
        frame.addView(pageProfile);

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(CARD);
        navHome = navItem("🏠\nHome", 0);
        navFiles = navItem("📁\nFiles", 1);
        navProfile = navItem("👤\nProfile", 2);          // far right
        nav.addView(navHome, new LinearLayout.LayoutParams(0, -2, 1));
        nav.addView(navFiles, new LinearLayout.LayoutParams(0, -2, 1));
        nav.addView(navProfile, new LinearLayout.LayoutParams(0, -2, 1));
        rootCol.addView(nav, new LinearLayout.LayoutParams(-1, -2));
        setContentView(rootCol);
        showTab(0);
    }

    private TextView navItem(String t, final int idx) {
        TextView v = tv(t, 12, DIM);
        v.setGravity(Gravity.CENTER);
        v.setPadding(0, dp(8), 0, dp(8));
        v.setOnClickListener(x -> showTab(idx));
        return v;
    }

    private void showTab(int i) {
        pageHome.setVisibility(i == 0 ? View.VISIBLE : View.GONE);
        pageFiles.setVisibility(i == 1 ? View.VISIBLE : View.GONE);
        pageProfile.setVisibility(i == 2 ? View.VISIBLE : View.GONE);
        navHome.setTextColor(i == 0 ? ORANGE : DIM);
        navFiles.setTextColor(i == 1 ? ORANGE : DIM);
        navProfile.setTextColor(i == 2 ? ORANGE : DIM);
        if (i == 2) drawProfile();
    }

    // ---------------- HOME ----------------
    private void buildHome(LinearLayout l) {
        title = tv(name, 26, ORANGE);
        title.setGravity(Gravity.CENTER);
        l.addView(title);
        sub = tv("", 12, MUTED);
        sub.setGravity(Gravity.CENTER);
        l.addView(sub);

        LinearLayout c = card(l, 22);
        pw = new EditText(this);
        pw.setHint("Password");
        pw.setHintTextColor(Color.GRAY);
        pw.setTextColor(TEXT);
        pw.setSingleLine(true);
        pw.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        c.addView(pw);
        unlockBtn = btn("Unlock", v -> unlock());
        c.addView(unlockBtn);
        loginInfo = tv("", 13, MUTED);
        loginInfo.setPadding(0, dp(6), 0, 0);
        c.addView(loginInfo);
        changeBtn = btn("Change password", v -> {
            prefs.edit().remove("pw").remove("exp").remove("pin").apply();
            cats = new JSONArray();
            drawCats();
            showState();
        });
        changeBtn.setVisibility(View.GONE);
        c.addView(changeBtn);

        TextView how = tv("Enter the password once. After that, open the app: it logs in by itself and the START button appears.", 12, MUTED);
        how.setPadding(dp(4), dp(14), dp(4), 0);
        l.addView(how);

        Button perm = btn("Grant ROOT / overlay", v -> {
            new Thread(() -> {
                final boolean ok = RootUtil.hasRoot();
                ui.post(() -> Toast.makeText(this, ok ? "Root granted ✓" : "Root NOT granted - allow MHX Loader in Magisk / KernelSU", Toast.LENGTH_LONG).show());
            }).start();
            if (!Settings.canDrawOverlays(this))
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
        });
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, -2);
        pp.topMargin = dp(18);
        l.addView(perm, pp);

        LinearLayout help = card(l, 18);
        TextView msg = tv("আপনার কোনো সমস্যা হলে কিংবা আপনার পাসওয়ার্ডের মেয়াদ বাড়াতে হলে যোগাযোগ করুন", 15, TEXT);
        msg.setGravity(Gravity.CENTER);
        msg.setPadding(0, 0, 0, dp(10));
        help.addView(msg);
        help.addView(btn("Contact", v -> new Thread(() -> {
            String link = "";
            try (java.util.Scanner s = new java.util.Scanner(new java.net.URL(
                    server.replaceAll("/+$", "") + "/api/ai/status").openStream(), "UTF-8")) {
                link = new org.json.JSONObject(s.useDelimiter("\\A").next()).optString("telegram");
            } catch (Exception ignored) { }
            final String u = link;
            ui.post(() -> {
                try {
                    if (u.isEmpty()) throw new IllegalStateException();
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u)));
                } catch (Exception e) { Toast.makeText(this, "যোগাযোগ লিংক পাওয়া যায়নি", Toast.LENGTH_LONG).show(); }
            });
        }).start()));
    }

    private void showState() {
        title.setText(name);
        sub.setText(pkg);
        String saved = prefs.getString("pw", "");
        if (saved.isEmpty()) {
            pw.setVisibility(View.VISIBLE);
            unlockBtn.setVisibility(View.VISIBLE);
            changeBtn.setVisibility(View.GONE);
            loginInfo.setText(server.isEmpty() ? "Server address not found - open this from the module (Action) first." : "Enter your password once.");
            filesInfo.setText("Unlock first (Home tab).");
            fileList.removeAllViews();
            chipRow.removeAllViews();
            drawProfile();
            return;
        }
        pw.setVisibility(View.GONE);
        unlockBtn.setVisibility(View.GONE);
        changeBtn.setVisibility(View.VISIBLE);
        loginInfo.setText("Checking password…");
        new Thread(() -> {
            final Api.Auth a = Api.activate(server, saved, deviceId);
            ui.post(() -> {
                if (a.ok) {
                    SharedPreferences.Editor e = prefs.edit().putLong("exp", a.expires);
                    if (!a.pin.isEmpty()) e.putString("pin", a.pin);
                    if (!a.telegram.isEmpty()) e.putString("tg", a.telegram);
                    e.apply();
                    loginInfo.setText("Logged in ✓   " + expiryText(a.expires));
                    drawProfile();
                    loadLibrary();
                } else if (a.error.equals("NETWORK")) {
                    loginInfo.setText("No internet. Saved password is kept. " + expiryText(prefs.getLong("exp", 0)));
                    drawProfile();
                } else {
                    prefs.edit().remove("pw").remove("exp").remove("pin").apply();
                    showState();
                    loginInfo.setText(Api.pretty(a.error) + " - enter a new password.");
                }
            });
        }).start();
    }

    private String expiryText(long exp) {
        if (exp <= 0) return "No expiry";
        return "Valid until " + new SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()).format(new Date(exp * 1000L));
    }

    private void unlock() {
        final String code = pw.getText().toString().trim().toUpperCase(Locale.ROOT);
        if (code.isEmpty()) { loginInfo.setText("Enter the password"); return; }
        if (server.isEmpty()) { loginInfo.setText("Server address not found - open this from the module (Action) first."); return; }
        unlockBtn.setEnabled(false);
        loginInfo.setText("Checking password…");
        new Thread(() -> {
            final Api.Auth a = Api.activate(server, code, deviceId);
            ui.post(() -> {
                unlockBtn.setEnabled(true);
                if (a.ok) {
                    prefs.edit().putString("pw", code).putLong("exp", a.expires).putString("pin", a.pin).putString("tg", a.telegram).apply();
                    pw.setText("");
                    showState();
                } else loginInfo.setText(Api.pretty(a.error));
            });
        }).start();
    }

    // ---------------- FILES ----------------
    private void buildFiles(LinearLayout l) {
        TextView h = tv("FILES", 22, ORANGE);
        l.addView(h);
        filesInfo = tv("", 12, MUTED);
        filesInfo.setPadding(0, dp(4), 0, dp(8));
        l.addView(filesInfo);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(chipRow);
        l.addView(hs);
        fileList = new LinearLayout(this);
        fileList.setOrientation(LinearLayout.VERTICAL);
        l.addView(fileList);
        Button refresh = btn("Refresh", v -> loadLibrary());
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.topMargin = dp(12);
        l.addView(refresh, rp);
        rebootBtn = btn("Reboot phone", v -> confirmReboot());
        rebootBtn.setVisibility(View.GONE);
        l.addView(rebootBtn);
    }

    private void loadLibrary() {
        final String code = prefs.getString("pw", "");
        if (code.isEmpty() || server.isEmpty()) return;
        filesInfo.setText("Loading…");
        new Thread(() -> {
            JSONObject j = null;
            String err = null;
            try { j = Api.library(server, code, deviceId); } catch (Exception e) { err = e.getMessage() == null ? "No internet" : e.getMessage(); }
            final JSONObject res = j;
            final String er = err;
            ui.post(() -> {
                if (er != null) { filesInfo.setText(er); return; }
                SharedPreferences.Editor e = prefs.edit();
                if (!res.optString("telegram").isEmpty()) e.putString("tg", res.optString("telegram"));
                if (!res.optString("support_pin").isEmpty()) e.putString("pin", res.optString("support_pin"));
                e.apply();
                cats = res.optJSONArray("categories") == null ? new JSONArray() : res.optJSONArray("categories");
                if (selCat >= cats.length()) selCat = 0;
                drawCats();
                drawProfile();
            });
        }).start();
    }

    private void drawCats() {
        chipRow.removeAllViews();
        fileList.removeAllViews();
        if (cats.length() == 0) {
            filesInfo.setText(prefs.getString("pw", "").isEmpty() ? "Unlock first (Home tab)." : "Nothing published yet.");
            return;
        }
        filesInfo.setText("");
        for (int i = 0; i < cats.length(); i++) {
            final int idx = i;
            JSONObject c = cats.optJSONObject(i);
            TextView chip = tv(c.optString("name"), 14, i == selCat ? Color.WHITE : MUTED);
            chip.setPadding(dp(16), dp(8), dp(16), dp(8));
            chip.setBackground(box(i == selCat ? ORANGE : CARD, 20));
            chip.setElevation(dp(i == selCat ? 5 : 2));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
            cp.rightMargin = dp(8);
            chip.setOnClickListener(v -> { selCat = idx; drawCats(); });
            chipRow.addView(chip, cp);
        }
        JSONObject cat = cats.optJSONObject(selCat);
        JSONArray files = cat.optJSONArray("files");
        boolean isModule = "module".equals(cat.optString("kind"));
        TextView note = tv(isModule ? "DOWNLOAD & FLASH  •  Reboot after flashing to activate."
                : "DOWNLOAD  •  Saved in Download / MHX Panel.", 12, MUTED);
        note.setPadding(0, dp(10), 0, 0);
        fileList.addView(note);
        if (files == null || files.length() == 0) { fileList.addView(tv("Empty.", 13, DIM)); return; }
        for (int i = 0; i < files.length(); i++) addRow(files.optJSONObject(i), isModule);
    }

    private void addRow(final JSONObject m, final boolean isModule) {
        if (m == null) return;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        row.setBackground(box(CARD, 14));
        row.setElevation(dp(5));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.topMargin = dp(8);
        fileList.addView(row, rp);
        String fname = m.optString("name", "file");
        row.addView(tv(isModule ? fname.replaceAll("(?i)\\.zip$", "") : fname, 16, TEXT));
        row.addView(tv(String.format(Locale.US, "%.1f MB", m.optLong("size") / 1048576.0), 12, MUTED));
        String description = m.optString("description", "").trim();
        if (!description.isEmpty()) {
            TextView detail = tv(description, 13, Color.parseColor("#D6E3F5"));
            detail.setPadding(0, dp(7), 0, dp(8));
            row.addView(detail);
        }
        final TextView st = tv("", 12, MUTED);
        final Button go = btn(isModule ? "Download & flash" : "Download", null);
        row.addView(go);
        row.addView(st);
        go.setOnClickListener(v -> {
            if (busyJob) { st.setText("Wait: another download is running"); return; }
            run(m, isModule, go, st);
        });
    }

    private void say(final TextView st, final String t) { ui.post(() -> st.setText(t)); }

    private void run(final JSONObject m, final boolean isModule, final Button go, final TextView st) {
        final String code = prefs.getString("pw", "");
        busyJob = true;
        go.setEnabled(false);
        new Thread(() -> {
            String result;
            File f = new File(getCacheDir(), "mhx_dl_" + m.optString("id") + ".bin");
            try {
                say(st, "Downloading…");
                boolean ok = Api.download(server, m.getString("download"), code, deviceId, f, (done, total) -> {
                    if (total > 0) say(st, "Downloading " + (done * 100 / total) + "%");
                });
                if (!ok) throw new Exception("download refused by server");
                if (f.length() != m.optLong("size")) throw new Exception("incomplete download, try again");
                String want = m.optString("sha256", "");
                if (!want.isEmpty() && !want.equalsIgnoreCase(Api.sha256(f))) throw new Exception("file check failed (sha256)");
                if (isModule) {
                    String bad = ModuleInstaller.check(f);
                    if (bad != null) throw new Exception(bad);
                    if (!RootUtil.hasRoot()) throw new Exception("Root not granted to MHX Loader");
                    say(st, "Flashing…");
                    String why = ModuleInstaller.install(f, m.optString("name"));
                    result = why == null ? "OK" : why;
                } else {
                    say(st, "Saving…");
                    String why = FileSaver.save(this, f, m.optString("name", "file.bin"));
                    result = why == null ? "OK" : why;
                }
            } catch (Exception e) {
                result = e.getMessage() == null ? "failed" : e.getMessage();
            }
            f.delete();
            final String out = result;
            ui.post(() -> {
                busyJob = false;
                go.setEnabled(true);
                if (out.equals("OK")) {
                    if (isModule) { st.setText("Flashed ✓  - reboot to activate"); go.setText("Flash again"); rebootBtn.setVisibility(View.VISIBLE); }
                    else { st.setText("Saved ✓  Download/" + FileSaver.FOLDER + "/" + m.optString("name")); go.setText("Download again"); }
                } else st.setText("Failed: " + out);
            });
        }).start();
    }

    private void confirmReboot() {
        new AlertDialog.Builder(this)
                .setTitle("Reboot now?")
                .setMessage("The flashed modules work after a reboot. Save anything open first.")
                .setPositiveButton("REBOOT", (d, w) -> new Thread(ModuleInstaller::reboot).start())
                .setNegativeButton("Later", null)
                .show();
    }

    // ---------------- PROFILE ----------------
    private void buildProfile(LinearLayout l) {
        l.addView(tv("PROFILE", 22, ORANGE));
        LinearLayout c = card(l, 14);
        c.addView(tv("Hardware ID", 12, MUTED));
        pHw = tv("", 15, TEXT);
        pHw.setTextIsSelectable(true);
        pHw.setPadding(0, 0, 0, dp(12));
        c.addView(pHw);
        c.addView(tv("Support PIN", 12, MUTED));
        pPin = tv("", 26, ORANGE);
        pPin.setPadding(0, 0, 0, dp(12));
        pPin.setOnClickListener(v -> { copy("Support PIN", prefs.getString("pin", "")); Toast.makeText(this, "Support PIN copied", Toast.LENGTH_SHORT).show(); });
        c.addView(pPin);
        c.addView(tv("Password validity", 12, MUTED));
        pExp = tv("", 15, TEXT);
        c.addView(pExp);
        pStatus = tv("", 13, MUTED);
        pStatus.setPadding(0, dp(2), 0, 0);
        c.addView(pStatus);

        Button extend = btn("Extend Validity", v -> {
            String pin = prefs.getString("pin", "");
            copy("MHX", "Please extend my password validity. Support PIN: " + pin + " | Hardware ID: " + deviceId);
            Toast.makeText(this, "Message copied - paste it in Telegram", Toast.LENGTH_LONG).show();
            openTelegram();
        });
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(-1, -2);
        ep.topMargin = dp(18);
        l.addView(extend, ep);
        Button contact = btn("Contact", v -> openTelegram());
        l.addView(contact);
    }

    private void drawProfile() {
        if (pHw == null) return;
        pHw.setText(deviceId);
        String pin = prefs.getString("pin", "");
        boolean in = !prefs.getString("pw", "").isEmpty();
        pPin.setText(pin.isEmpty() ? "—" : pin);
        if (!in) { pExp.setText("Not logged in"); pStatus.setText("Enter the password on the Home tab."); return; }
        long exp = prefs.getLong("exp", 0), now = System.currentTimeMillis() / 1000L;
        pExp.setText(expiryText(exp));
        if (exp <= 0) pStatus.setText("This password never expires.");
        else if (exp <= now) pStatus.setText("Expired");
        else {
            long days = (exp - now) / 86400L;
            pStatus.setText(days >= 1 ? days + " day" + (days == 1 ? "" : "s") + " left" : "Less than 1 day left");
        }
    }

    private void openTelegram() {
        String tg = prefs.getString("tg", "");
        if (tg.isEmpty()) { Toast.makeText(this, "Contact link is not set yet", Toast.LENGTH_LONG).show(); return; }
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(tg))); }
        catch (Throwable t) { Toast.makeText(this, "Could not open Telegram", Toast.LENGTH_LONG).show(); }
    }
}
