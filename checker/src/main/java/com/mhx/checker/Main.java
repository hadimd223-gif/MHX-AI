package com.mhx.checker;
import android.animation.*;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.*;

public class Main extends Activity {
    static final int GOLD = 0xFFFFC857, RED = 0xFFFF2E55, CARD = 0xE6171724, VIOLET = 0xFF8B5CF6, GREEN = 0xFF37E6BF, MUTED = 0xFF9A94B8, PINK = 0xFFFF6AA8;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout page, list;
    private TextView state, counts;
    private Button fileBtn, pkgBtn;
    private TextView[] chips;
    private int seen = -1, filter = 0;
    private String query = "";
    private static boolean pkgMode;
    private static final String[] CHIP = {"সব", "🆕 নতুন", "🔁 রিপ্লেস", "🗑 মুছেছে", "💾 সেভড"};

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
    GradientDrawable bg(int radius, int stroke, int... colors) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, colors.length > 1 ? colors : new int[]{colors[0], colors[0]});
        g.setCornerRadius(dp(radius));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }
    TextView text(String s, int size, int color) { TextView t = new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color); return t; }
    <T extends View> T add(LinearLayout to, T v, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.topMargin = dp(top); to.addView(v, p); return v;
    }
    void enter(View v, int i) {
        v.setAlpha(0); v.setTranslationY(dp(40));
        v.animate().alpha(1).translationY(0).setStartDelay(i * 120L).setDuration(500).setInterpolator(new android.view.animation.DecelerateInterpolator(2)).start();
    }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    void copy(String s) { ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("MHX Checker", s)); toast("কপি হয়েছে"); }

    static String size(long b) {
        if (b < 0) return "?";
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format(Locale.US, "%.1f KB", b / 1024.0);
        return String.format(Locale.US, "%.2f MB", b / 1048576.0);
    }
    static String time(long t) { return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(t)); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        ScrollView s = new ScrollView(this);
        s.setFillViewport(true);
        s.setFitsSystemWindows(true);
        s.setBackground(bg(0, 0, 0xFF07040F, 0xFF150A2E, 0xFF07040F));
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(22), dp(16), dp(24));
        s.addView(page);
        setContentView(s);
        gate();
    }

    void header() {
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        logo.setBackground(bg(48, GOLD, CARD));
        logo.setClipToOutline(true);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(92), dp(92)); p.gravity = Gravity.CENTER_HORIZONTAL;
        page.addView(logo, p);
        TextView t = add(page, text("MHX CHECKER", 26, GOLD), 12);
        t.setGravity(Gravity.CENTER); t.setLetterSpacing(.2f); t.getPaint().setFakeBoldText(true);
        TextView sub = add(page, text("PREMIUM FILE WATCHER", 10, VIOLET), 0);
        sub.setGravity(Gravity.CENTER); sub.setLetterSpacing(.35f);
        ObjectAnimator a = ObjectAnimator.ofPropertyValuesHolder(logo, PropertyValuesHolder.ofFloat("scaleX", 1f, 1.07f), PropertyValuesHolder.ofFloat("scaleY", 1f, 1.07f));
        a.setDuration(1400); a.setRepeatCount(-1); a.setRepeatMode(ValueAnimator.REVERSE); a.start();
    }

    void gate() {
        page.removeAllViews(); header();
        TextView msg = add(page, text("Root পারমিশন চেক হচ্ছে…", 15, 0xFFCCCCDD), 40);
        msg.setGravity(Gravity.CENTER);
        ProgressBar bar = add(page, new ProgressBar(this), 16);
        new Thread(() -> {
            java.util.List<String> r = Watch.su("id -u");
            ui.post(() -> {
                if (r != null && r.contains("0")) {
                    home();
                    new Thread(() -> Store.repair(this)).start();   // also repairs files saved by the old version
                    return;
                }
                bar.setVisibility(View.GONE);
                msg.setText("Root পারমিশন পাওয়া যায়নি। Magisk/KernelSU থেকে Allow দিন।");
                button(page, "আবার চেষ্টা করুন", v -> gate());
            });
        }).start();
    }

    Button button(LinearLayout to, String label, View.OnClickListener click) {
        Button x = add(to, new Button(this), 14);
        x.setText(label); x.setTextColor(-1); x.setStateListAnimator(null);
        x.setBackground(bg(14, 0, RED, 0xFFB3124F));
        press(x);
        x.setOnClickListener(click);
        return x;
    }
    void press(View x) {
        x.setOnTouchListener((v, e) -> {
            float sc = e.getAction() == MotionEvent.ACTION_DOWN ? .95f : 1f;
            if (e.getAction() != MotionEvent.ACTION_MOVE) v.animate().scaleX(sc).scaleY(sc).setDuration(120).start();
            return false;
        });
    }

    Button card(String title, String hint, String key, int index) {
        LinearLayout c = add(page, new LinearLayout(this), 16);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(16));
        c.setBackground(bg(22, 0x66FFC857, CARD));
        add(c, text(title, 17, GOLD), 0);
        EditText in = add(c, new EditText(this), 10);
        in.setHint(hint); in.setSingleLine(); in.setTextColor(-1); in.setHintTextColor(0xFF777790);
        in.setPadding(dp(14), dp(12), dp(14), dp(12));
        in.setBackground(bg(14, 0x44FFFFFF, 0xFF0D0D17));
        in.setText(getPreferences(0).getString(key, ""));
        boolean isPkg = key.equals("pkg");
        enter(c, index);
        return button(c, "START", v -> {
            if (Watch.running && pkgMode == isPkg) { stopService(new Intent(this, Watch.class)); Watch.running = false; return; }
            String val = in.getText().toString().trim();
            boolean ok = isPkg ? val.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+") && !val.equals(getPackageName()) : val.startsWith("/") && val.length() > 1;
            if (!ok) { in.setError(isPkg ? "সঠিক প্যাকেজ নেম দিন" : "/ দিয়ে শুরু হওয়া লোকেশন দিন"); return; }
            getPreferences(0).edit().putString(key, val).apply();
            pkgMode = isPkg; Watch.running = true;
            startForegroundService(new Intent(this, Watch.class).putExtra(isPkg ? "pkg" : "path", val));
        });
    }

    void home() {
        page.removeAllViews(); header();
        fileBtn = card("📁 চেক ফাইল", "/data/data/…/lib", "path", 0);
        pkgBtn = card("📦 চেক অ্যাপ", "com.example.app", "pkg", 1);
        button(page, "🔍 ২টা ফাইল / APK / ZIP তুলনা", v -> startActivity(new Intent(this, Compare.class)));
        state = add(page, text("", 14, 0xFF6CFFB0), 16);

        // ---------- search + filters + tools ----------
        EditText q = add(page, new EditText(this), 6);
        q.setHint("🔎 ফাইলের নাম, ফোল্ডার বা অরিজিনাল নাম খুঁজুন…"); q.setSingleLine(); q.setTextColor(-1); q.setHintTextColor(0xFF777790);
        q.setPadding(dp(14), dp(12), dp(14), dp(12));
        q.setBackground(bg(16, 0x558B5CF6, 0xFF0D0820));
        q.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable e) { query = e.toString().trim().toLowerCase(Locale.ROOT); rebuild(); }
        });
        HorizontalScrollView hs = add(page, new HorizontalScrollView(this), 8);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout cr = new LinearLayout(this);
        hs.addView(cr);
        chips = new TextView[CHIP.length];
        for (int i = 0; i < CHIP.length; i++) {
            final int idx = i;
            TextView c = text(CHIP[i], 13, -1);
            c.setPadding(dp(14), dp(8), dp(14), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.rightMargin = dp(8);
            cr.addView(c, lp);
            c.setOnClickListener(v -> { filter = idx; rebuild(); });
            chips[i] = c;
        }
        LinearLayout tools = add(page, new LinearLayout(this), 8);
        Button exp = smallBtn(tools, "📝 লগ এক্সপোর্ট", VIOLET, 1f);
        exp.setOnClickListener(v -> exportLog());
        Button clr = smallBtn(tools, "🧹 ক্লিয়ার", PINK, 1f);
        clr.setOnClickListener(v -> { Watch.clear(); new Thread(() -> Watch.su("rm -rf " + Watch.q(Watch.STAGE) + "; mkdir -p " + Watch.q(Watch.STAGE))).start(); });
        counts = add(page, text("", 12, MUTED), 10);
        list = add(page, new LinearLayout(this), 4);
        list.setOrientation(LinearLayout.VERTICAL);
        seen = -1;
        ui.post(refresh);
    }

    Button smallBtn(LinearLayout to, String label, int color, float weight) {
        Button b = new Button(this);
        b.setText(label); b.setTextColor(-1); b.setTextSize(12); b.setAllCaps(false); b.setStateListAnimator(null);
        b.setMinHeight(0); b.setMinimumHeight(0); b.setPadding(dp(10), dp(9), dp(10), dp(9));
        b.setBackground(bg(12, 0, color, color & 0xCCFFFFFF));
        press(b);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), weight); lp.rightMargin = dp(6);
        to.addView(b, lp);
        return b;
    }

    boolean matches(Watch.Ev e) {
        if (filter == 1 && !"NEW".equals(e.kind)) return false;
        if (filter == 2 && !"CHANGED".equals(e.kind)) return false;
        if (filter == 3 && !"DELETED".equals(e.kind)) return false;
        if (filter == 4 && e.savedTo.isEmpty() && e.srcSavedTo.isEmpty()) return false;
        if (query.isEmpty()) return true;
        return (e.path + " " + e.srcPath + " " + e.text).toLowerCase(Locale.ROOT).contains(query);
    }

    void rebuild() {
        if (list == null) return;
        list.removeAllViews();
        ArrayList<Watch.Ev> all = Watch.snapshot();
        int shown = 0, saved = 0;
        for (Watch.Ev e : all) if (!e.savedTo.isEmpty() || !e.srcSavedTo.isEmpty()) saved++;
        for (Watch.Ev e : all) {
            if (!matches(e)) continue;
            if (shown++ >= 80) break;
            View v = card(e);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.topMargin = dp(10);
            list.addView(v, lp);
        }
        if (shown == 0) {
            TextView t = text(all.isEmpty() ? "এখনো কোনো পরিবর্তন নেই — START চাপুন" : "কিছু মেলেনি", 13, MUTED);
            t.setGravity(Gravity.CENTER); t.setPadding(0, dp(20), 0, dp(20));
            list.addView(t);
        }
        counts.setText("মোট " + all.size() + " টি পরিবর্তন • সেভ করা " + saved + " টি" + (shown >= 80 ? " • প্রথম ৮০টি দেখানো হচ্ছে" : ""));
        for (int i = 0; i < chips.length; i++) chips[i].setBackground(i == filter ? bg(18, GOLD, VIOLET, 0xFFC026D3) : bg(18, 0x558B5CF6, 0xFF140C2E));
    }

    TextView label(LinearLayout to, String title, String value, int valueColor) {
        TextView l = add(to, text(title, 11, MUTED), 8);
        l.setLetterSpacing(.05f);
        TextView v = add(to, text(value, 13, valueColor), 1);
        v.setTextIsSelectable(true);
        return v;
    }

    View card(final Watch.Ev e) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(14));
        if ("INFO".equals(e.kind)) {
            c.setBackground(bg(18, 0x66FFC857, CARD));
            c.addView(text(e.text, 13, 0xFFE0E0EE));
            return c;
        }
        boolean nw = "NEW".equals(e.kind), del = "DELETED".equals(e.kind);
        int accent = nw ? GREEN : del ? RED : GOLD;
        c.setBackground(bg(20, accent & 0x99FFFFFF, 0xF01B1233, 0xF0100A22));
        LinearLayout h = new LinearLayout(this);
        h.setGravity(Gravity.CENTER_VERTICAL);
        TextView badge = text(nw ? "🆕 নতুন ফাইল বসেছে" : del ? "🗑 ফাইল মুছে গেছে" : "🔁 ফাইল রিপ্লেস হয়েছে", 12, 0xFF07040F);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setPadding(dp(10), dp(4), dp(10), dp(4));
        badge.setBackground(bg(12, 0, accent));
        h.addView(badge);
        TextView tm = text(time(e.t) + (e.own ? "  • অ্যাপের নিজের" : ""), 11, MUTED);
        tm.setGravity(Gravity.END);
        h.addView(tm, new LinearLayout.LayoutParams(0, -2, 1f));
        c.addView(h);

        // the two file names: the original one that was taken, and the one it now sits as
        boolean haveSrc = !e.srcPath.isEmpty();
        if (!del) {
            label(c, "📥 অরিজিনাল ফাইল (যেটা বসানো হয়েছে)", haveSrc ? e.srcName + e.srcNote : "পাওয়া যায়নি", haveSrc ? 0xFFFFFFFF : MUTED);
            if (haveSrc) label(c, "📍 অরিজিনাল ফাইলের লোকেশন", e.srcPath, 0xFFC4B5FD);
        }
        label(c, del ? "📄 যে ফাইল মুছে গেছে" : "📄 যে ফাইলের উপর বসেছে (শেষে এই নামে আছে)", e.name, GOLD);
        label(c, "📁 কোন ফোল্ডারে", e.folder, 0xFFC4B5FD);
        if (haveSrc && !e.srcName.equals(e.name) && !del) label(c, "🏷 নাম বদল", e.srcName + "   ➜   " + e.name, 0xFFFFD36B);
        if (!del) label(c, "🔁 কোন ফাইল রিপ্লেস হয়েছে", nw ? "কোনো ফাইল রিপ্লেস হয়নি — ফোল্ডারে নতুন বসেছে" : e.name + "  (আগের সাইজ " + size(e.oldSize) + " ➜ এখন " + size(e.newSize) + ")", nw ? GREEN : 0xFFFFFFFF);
        else label(c, "📏 সাইজ ছিল", size(e.oldSize), MUTED);
        if (!e.hash.isEmpty()) label(c, "🔑 MD5", e.hash, MUTED);

        if (!del) {
            LinearLayout b = add(c, new LinearLayout(this), 12);
            Button sv = smallBtn(b, e.savedTo.isEmpty() ? "💾 Save" : "💾 আবার Save", GREEN, 1f);
            sv.setTextColor(0xFF07040F);
            sv.setOnClickListener(v -> save(e, false, sv));
            if (haveSrc && e.srcLive) {
                Button ss = smallBtn(b, e.srcSavedTo.isEmpty() ? "💾 অরিজিনাল" : "💾 আবার অরিজিনাল", VIOLET, 1f);
                ss.setOnClickListener(v -> save(e, true, ss));
            }
            Button cp = smallBtn(b, "📋 Path", 0xFF3B2A78, 1f);
            cp.setOnClickListener(v -> copy(e.path));
        }
        if (!e.savedTo.isEmpty()) label(c, "✅ সেভ হয়েছে", e.savedTo, GREEN);
        if (!e.srcSavedTo.isEmpty()) label(c, "✅ অরিজিনাল সেভ হয়েছে", e.srcSavedTo, GREEN);
        return c;
    }

    void save(final Watch.Ev e, final boolean source, final Button b) {
        b.setEnabled(false);
        new Thread(() -> {
            final String to = Watch.save(this, e, source);
            ui.post(() -> { b.setEnabled(true); toast(to != null ? "সেভ হয়েছে ✔" : "⚠️ সেভ হয়নি — ফাইলটি আর নেই"); });
        }).start();
    }

    void exportLog() {
        final ArrayList<Watch.Ev> all = Watch.snapshot();
        if (all.isEmpty()) { toast("লগ খালি"); return; }
        new Thread(() -> {
            StringBuilder sb = new StringBuilder("MHX CHECKER LOG\n\n");
            for (Watch.Ev e : all) {
                if ("INFO".equals(e.kind)) { sb.append(e.text).append("\n\n"); continue; }
                sb.append(time(e.t)).append("  ").append(e.kind).append('\n');
                if (!e.srcPath.isEmpty()) sb.append("  original : ").append(e.srcName).append("  <-  ").append(e.srcPath).append('\n');
                sb.append("  placed   : ").append(e.path).append('\n');
                sb.append("  folder   : ").append(e.folder).append('\n');
                sb.append("  size     : ").append(size(e.oldSize)).append(" -> ").append(size(e.newSize)).append('\n');
                if (!e.hash.isEmpty()) sb.append("  md5      : ").append(e.hash).append('\n');
                sb.append('\n');
            }
            String res;
            try {
                File f = new File(getCacheDir(), "log.txt");
                try (FileWriter w = new FileWriter(f)) { w.write(sb.toString()); }
                File out = new File(Store.DIR, "log-" + Watch.stamp() + ".txt");
                if (!Store.ready(this)) throw new java.io.IOException();
                try (java.io.InputStream in = new java.io.FileInputStream(f)) { Store.pipe(in, out); }
                Store.scan(this, out);
                res = "লগ সেভ হয়েছে: " + out;
            } catch (Exception ex) { res = "⚠️ লগ সেভ হয়নি"; }
            final String fin = res;
            ui.post(() -> toast(fin));
        }).start();
    }

    private final Runnable refresh = new Runnable() {
        public void run() {
            if (state == null) return;
            state.setText("● " + Watch.status);
            state.setAlpha(Watch.running && (SystemClock.uptimeMillis() / 600) % 2 == 0 ? .5f : 1f);
            fileBtn.setText(Watch.running && !pkgMode ? "STOP" : "START");
            pkgBtn.setText(Watch.running && pkgMode ? "STOP" : "START");
            if (seen != Watch.version) { seen = Watch.version; rebuild(); }
            ui.removeCallbacks(this);
            ui.postDelayed(this, 500);
        }
    };
    @Override protected void onDestroy() { ui.removeCallbacksAndMessages(null); super.onDestroy(); }
}
