package com.mhx.checker;
import android.animation.*;
import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;

public class Main extends Activity {
    static final int GOLD = 0xFFFFC857, RED = 0xFFFF2E55, CARD = 0xE6171724;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout page;
    private TextView logView, state;
    private Button fileBtn, pkgBtn;
    private int seen = -1;
    private static boolean pkgMode;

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

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        ScrollView s = new ScrollView(this);
        s.setFillViewport(true);
        s.setFitsSystemWindows(true);
        s.setBackground(bg(0, 0, 0xFF07070D, 0xFF1B0B18, 0xFF07070D));
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18), dp(24), dp(18), dp(24));
        s.addView(page);
        setContentView(s);
        gate();
    }

    void header() {
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        logo.setBackground(bg(48, GOLD, CARD));
        logo.setClipToOutline(true);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(96), dp(96)); p.gravity = Gravity.CENTER_HORIZONTAL;
        page.addView(logo, p);
        TextView t = add(page, text("MHX CHECKER", 26, GOLD), 12);
        t.setGravity(Gravity.CENTER); t.setLetterSpacing(.2f); t.getPaint().setFakeBoldText(true);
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
                if (r != null && r.contains("0")) { home(); return; }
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
        x.setOnTouchListener((v, e) -> {
            float sc = e.getAction() == MotionEvent.ACTION_DOWN ? .95f : 1f;
            if (e.getAction() != MotionEvent.ACTION_MOVE) v.animate().scaleX(sc).scaleY(sc).setDuration(120).start();
            return false;
        });
        x.setOnClickListener(click);
        return x;
    }

    Button card(String title, String hint, String key, int index) {
        LinearLayout c = add(page, new LinearLayout(this), 18);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(16), dp(16), dp(16));
        c.setBackground(bg(22, 0x66FFC857, CARD));
        add(c, text(title, 18, GOLD), 0);
        EditText in = add(c, new EditText(this), 10);
        in.setHint(hint); in.setSingleLine(); in.setTextColor(-1); in.setHintTextColor(0xFF777790);
        in.setPadding(dp(14), dp(14), dp(14), dp(14));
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
        state = add(page, text("", 14, 0xFF6CFFB0), 18);
        logView = add(page, text("", 13, 0xFFE0E0EE), 8);
        logView.setPadding(dp(14), dp(14), dp(14), dp(14));
        logView.setBackground(bg(18, 0x33FFFFFF, CARD));
        logView.setTextIsSelectable(true);
        enter(logView, 2);
        seen = -1;
        ui.post(refresh);
    }

    private final Runnable refresh = new Runnable() {
        public void run() {
            if (state == null) return;
            state.setText("● " + Watch.status);
            state.setAlpha(Watch.running && (SystemClock.uptimeMillis() / 600) % 2 == 0 ? .5f : 1f);
            fileBtn.setText(Watch.running && !pkgMode ? "STOP" : "START");
            pkgBtn.setText(Watch.running && pkgMode ? "STOP" : "START");
            if (seen != Watch.version) { seen = Watch.version; logView.setText(seen == 0 || Watch.LOG.isEmpty() ? "এখনো কোনো পরিবর্তন নেই" : Watch.text()); }
            ui.removeCallbacks(this);
            ui.postDelayed(this, 500);
        }
    };
    @Override protected void onDestroy() { ui.removeCallbacksAndMessages(null); super.onDestroy(); }
}
