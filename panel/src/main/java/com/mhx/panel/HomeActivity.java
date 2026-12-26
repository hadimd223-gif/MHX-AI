package com.mhx.panel;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.view.Window;
import android.content.Context;
import android.content.Intent;
import android.content.ActivityNotFoundException;
import androidx.core.content.FileProvider;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.graphics.PixelFormat;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONObject;

/** Screen after login: premium dashboard — key countdown, MODULE information, START / STOP and an animated 3-dot menu. */
public class HomeActivity extends Activity {
    private static final int P1 = 0xFF1F5C99, P2 = 0xFF2F8CD8, CY = 0xFF22D3EE, GOLD = 0xFFFBBF24;
    private static final int TXT = 0xFFF5F3FF, SUB = 0xFF9FB3CF, DIM = 0xFF7F8CA3, OK = 0xFF34D399, BAD = 0xFFFB7185;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private FrameLayout root;
    private TechUi.Bg aurora;
    private TextView tvTitle, tvCount, tvValidity, tvChip, tvStatus, tvLocLabel, tvLocSub, btnStart, btnStop, dots;
    private View chipDot, locCard, knob, track;
    private ObjectAnimator locPulse;
    private FrameLayout menuOverlay;
    private LinearLayout menuCard;
    private JSONObject home = new JSONObject();
    private static final int REQ_ZIP_PICK = 7341;
    private boolean busy = false, menuOpen = false, syncing = false;
    private boolean gateOk = false, dynBusy = false;                      // gateOk: all mandatory files are downloaded + verified
    private LinearLayout dynWrap, dynBox;
    private final java.util.Set<Integer> dynApplied = new java.util.HashSet<Integer>();
    private final java.util.Set<Integer> dynSelected = new java.util.HashSet<Integer>();   // ticked buttons: pasted when START is pressed
    private Runnable afterStartRun = null;                                               // opens the target app once everything is pasted + started
    private TextView gatePill;                                                          // small floating progress pill while the mandatory download runs
    private FrameLayout loaderOverlay;
    private LinearLayout loaderCard;
    private TextView ldTitle, ldPct, ldFile, ldInfo;
    private View ldBarFill, ldRing;
    private FrameLayout ldTrack;
    private ObjectAnimator ldSpin;
    private final Runnable tickRun = new Runnable() { @Override public void run() { tick(); ui.postDelayed(this, 1000); } };

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    /* ───────────────────────── lifecycle ───────────────────────── */
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LegendNet.init(this);
        prefs = getSharedPreferences(LegendNet.PREF, MODE_PRIVATE);
        if (LegendNet.token().isEmpty()) { goLogin(); return; }
        build();
        startGate();
    }

    @Override protected void onResume() {
        super.onResume();
        if (root == null) return;
        if (aurora != null) aurora.start();
        ui.removeCallbacks(tickRun);
        ui.post(tickRun);
        dashAlive = true;
        ui.removeCallbacks(dashRun);
        ui.postDelayed(dashRun, 400);
        loadHome();
        Updater.check(this);
    }

    @Override protected void onPause() {
        super.onPause();
        if (aurora != null) aurora.stop();
        dashAlive = false;
        ui.removeCallbacks(dashRun);
        ui.removeCallbacks(tickRun);
    }

    @Override public void onBackPressed() {
        if (menuOpen) { closeMenu(null); return; }
        super.onBackPressed();
    }

    /* ───────────────────────── custom views ───────────────────────── */
    /** Slow drifting colour blobs behind everything. */
    static class AuroraView extends View {
        private float t = 0f;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private ValueAnimator va;
        AuroraView(Context c) { super(c); }
        void start() {
            if (va != null && va.isRunning()) return;
            va = ValueAnimator.ofFloat(0f, 1f);
            va.setDuration(14000);
            va.setRepeatCount(ValueAnimator.INFINITE);
            va.setRepeatMode(ValueAnimator.REVERSE);
            va.setInterpolator(new AccelerateDecelerateInterpolator());
            va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) { t = (Float) a.getAnimatedValue(); invalidate(); }
            });
            va.start();
        }
        void stop() { if (va != null) va.cancel(); }
        private void blob(Canvas c, float x, float y, float r, int color) {
            p.setShader(new RadialGradient(x, y, r, color, color & 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r, p);
        }
        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            c.drawColor(0xFF050D1B);
            blob(c, w * (0.10f + 0.30f * t), h * (0.10f + 0.06f * t), w * 0.95f, 0x771F5C99);
            blob(c, w * (0.98f - 0.32f * t), h * (0.46f + 0.10f * t), w * 0.90f, 0x4D2F8CD8);
            blob(c, w * (0.15f + 0.25f * t), h * (0.98f - 0.12f * t), w * 1.00f, 0x3322D3EE);
        }
    }

    /** Rotating gradient ring around the logo. */
    static class RingView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float stroke;
        RingView(Context c, float strokePx) {
            super(c); stroke = strokePx;
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(strokePx);
        }
        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            p.setShader(new SweepGradient(w / 2f, h / 2f, new int[]{P1, P2, CY, GOLD, P1}, null));
        }
        @Override protected void onDraw(Canvas c) {
            float r = Math.min(getWidth(), getHeight()) / 2f - stroke / 2f;
            c.drawCircle(getWidth() / 2f, getHeight() / 2f, r, p);
        }
    }

    /* ───────────────────────── helpers ───────────────────────── */
    private GradientDrawable glass(int radius, int fill, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill); g.setCornerRadius(dp(radius));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    private GradientDrawable grad(int radius, int a, int b) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{a, b});
        g.setCornerRadius(dp(radius));
        return g;
    }

    private void gradientText(TextView t) {
        if (true) { TechUi.metalText(t, false); return; }
        float w = t.getPaint().measureText(t.getText().toString());
        if (w < 1f) return;
        t.getPaint().setShader(new LinearGradient(0, 0, w, 0, new int[]{0xFFFFFFFF, 0xFFD8B4FE, 0xFFF0ABFC}, null, Shader.TileMode.CLAMP));
        t.invalidate();
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    /** Soft press-scale feedback; does not swallow the click. */
    private void press(final View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View view, MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(110).setInterpolator(new DecelerateInterpolator()).start();
                else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) view.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(new OvershootInterpolator(2.2f)).start();
                return false;
            }
        });
    }

    private void intro(View v, int index) {
        v.setAlpha(0f); v.setTranslationY(dp(34));
        v.animate().alpha(1f).translationY(0f).setStartDelay(120 + index * 90L).setDuration(560)
                .setInterpolator(new DecelerateInterpolator(2.2f)).start();
    }

    private void lift(View v, int elevDp, int glow) {
        v.setElevation(dp(elevDp));
        if (Build.VERSION.SDK_INT >= 28) {
            try { v.setOutlineSpotShadowColor(glow); v.setOutlineAmbientShadowColor(glow); } catch (Throwable ignored) {}
        }
    }

    /* ───────────────────────── UI ───────────────────────── */
    private void build() {
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF050D1B);
        aurora = new TechUi.Bg(this);
        root.addView(aurora, new FrameLayout.LayoutParams(-1, -1));
        ImageView dragon = new ImageView(this);
        dragon.setImageResource(R.drawable.bg_dragon);
        dragon.setScaleType(ImageView.ScaleType.FIT_START);
        dragon.setAlpha(0.8f);
        int dw = (int) (getResources().getDisplayMetrics().widthPixels * 0.55f);
        FrameLayout.LayoutParams dgl = new FrameLayout.LayoutParams(dw, (int) (dw * 497f / 330f), Gravity.TOP | Gravity.END);
        root.addView(dragon, dgl);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true); sv.setVerticalScrollBarEnabled(false);
        root.addView(sv, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(42), dp(20), dp(26));
        sv.addView(col, new ViewGroup.LayoutParams(-1, -2));

        /* ===== header: emblem badge, silver title, VIP line, crown + gear badges ===== */
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout logoBox = new FrameLayout(this);
        View halo = new TechUi.Halo(this);
        logoBox.addView(halo, new FrameLayout.LayoutParams(-1, -1));
        ObjectAnimator spin = ObjectAnimator.ofFloat(halo, "rotation", 0f, 360f);
        spin.setDuration(14000); spin.setRepeatCount(ValueAnimator.INFINITE); spin.setInterpolator(new LinearInterpolator()); spin.start();
        ImageView logo = new ImageView(this);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logo.setImageResource(R.drawable.emblem);
        logo.setBackground(new TechUi.Badge(this, false));
        logo.setPadding(dp(5), dp(9), dp(5), dp(9));
        logoBox.addView(logo, new FrameLayout.LayoutParams(dp(50), dp(50), Gravity.CENTER));
        head.addView(logoBox, new LinearLayout.LayoutParams(dp(60), dp(60)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(12), 0, dp(6), 0);
        tvTitle = text(getString(R.string.app_name), 22, Color.WHITE, true);
        tvTitle.setLetterSpacing(0.05f);
        tvTitle.setSingleLine(true);
        TechUi.metalText(tvTitle, false);
        titles.addView(tvTitle);
        TextView vip = text("★ VIP ACCESS  •  ULTRA PREMIUM", 10f, TechUi.GOLD1, true);
        vip.setLetterSpacing(0.1f);
        vip.setSingleLine(true);
        titles.addView(vip);
        head.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView crown = text("♛", 22, TechUi.GOLD1, true);
        crown.setGravity(Gravity.CENTER);
        crown.setBackground(new TechUi.Badge(this, true));
        LinearLayout.LayoutParams crl = new LinearLayout.LayoutParams(dp(46), dp(46));
        crl.rightMargin = dp(8);
        head.addView(crown, crl);
        dots = new TextView(this);
        dots.setText("⚙"); dots.setTextColor(0xFFE3EBF7); dots.setTextSize(22); dots.setGravity(Gravity.CENTER);
        dots.setBackground(new TechUi.Badge(this, true));
        press(dots);
        dots.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (menuOpen) closeMenu(null); else openMenu(); } });
        head.addView(dots, new LinearLayout.LayoutParams(dp(46), dp(46)));
        col.addView(head, new LinearLayout.LayoutParams(-1, -2));
        intro(head, 0);

        /* ===== key status frame ===== */
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20), dp(16), dp(20), dp(16));
        card.setBackground(new TechUi.Frame(this, 12));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView k = text("KEY STATUS", 12, 0xFFC7D2E3, true);
        k.setLetterSpacing(0.2f);
        top.addView(k, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout chip = new LinearLayout(this);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(10), dp(4), dp(12), dp(4));
        chip.setBackground(glass(20, 0x2234D399, 0xAA34D399));
        chipDot = new View(this);
        chipDot.setBackground(glass(10, OK, 0));
        chip.addView(chipDot, new LinearLayout.LayoutParams(dp(8), dp(8)));
        tvChip = text("ACTIVE", 11, OK, true);
        tvChip.setLetterSpacing(0.1f);
        tvChip.setPadding(dp(7), 0, 0, 0);
        chip.addView(tvChip);
        top.addView(chip);
        card.addView(top);
        ObjectAnimator dotPulse = ObjectAnimator.ofFloat(chipDot, "alpha", 1f, 0.25f);
        dotPulse.setDuration(900); dotPulse.setRepeatCount(ValueAnimator.INFINITE); dotPulse.setRepeatMode(ValueAnimator.REVERSE); dotPulse.start();

        tvCount = text("--", 30, Color.WHITE, true);
        tvCount.setPadding(0, dp(12), 0, 0);
        tvCount.setSingleLine(true);
        TechUi.metalText(tvCount, true);
        card.addView(tvCount);
        tvValidity = text("", 12.5f, 0xFF9FB3CF, false);
        tvValidity.setPadding(0, dp(2), 0, 0);
        card.addView(tvValidity);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2);
        cl.topMargin = dp(20);
        col.addView(card, cl);
        intro(card, 1);

        /* ===== MODULE card (frame + toggle) ===== */
        LinearLayout loc = new LinearLayout(this);
        loc.setGravity(Gravity.CENTER_VERTICAL);
        loc.setPadding(dp(16), 0, dp(18), 0);
        loc.setClickable(true);
        locCard = loc;
        TextView ico = text("▦", 22, TechUi.GOLD1, true);
        ico.setGravity(Gravity.CENTER);
        ico.setBackground(glass(12, 0xFF10203E, TechUi.GOLD2));
        loc.addView(ico, new LinearLayout.LayoutParams(dp(46), dp(46)));
        LinearLayout lt = new LinearLayout(this);
        lt.setOrientation(LinearLayout.VERTICAL);
        lt.setPadding(dp(14), 0, dp(8), 0);
        tvLocLabel = text("MODULE", 17, Color.WHITE, true);
        tvLocLabel.setLetterSpacing(0.1f);
        tvLocSub = text("Magisk ZIPs • manual install", 12, 0xFF9FB3CF, false);
        lt.addView(tvLocLabel); lt.addView(tvLocSub);
        loc.addView(lt, new LinearLayout.LayoutParams(0, -2, 1f));
        FrameLayout sw = new FrameLayout(this);
        track = new View(this);
        knob = new View(this);
        sw.addView(track, new FrameLayout.LayoutParams(dp(56), dp(30), Gravity.CENTER_VERTICAL));
        FrameLayout.LayoutParams kp = new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER_VERTICAL);
        kp.leftMargin = dp(3);
        sw.addView(knob, kp);
        loc.addView(sw, new LinearLayout.LayoutParams(dp(56), dp(30)));
        press(loc);
        loc.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showModuleInfo(); } });
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, dp(84));
        ll.topMargin = dp(14);
        col.addView(loc, ll);
        intro(loc, 2);

        /* ===== DYNAMIC BUTTONS (admin-made) — shown right above START ===== */
        dynWrap = new LinearLayout(this);
        dynWrap.setOrientation(LinearLayout.VERTICAL);
        TextView dynHead = text("QUICK ACTIONS", 11, TechUi.GOLD2, true);
        dynHead.setLetterSpacing(0.3f);
        dynWrap.addView(dynHead);
        dynBox = new LinearLayout(this);
        dynBox.setOrientation(LinearLayout.VERTICAL);
        dynWrap.addView(dynBox, new LinearLayout.LayoutParams(-1, -2));
        dynWrap.setVisibility(View.GONE);
        LinearLayout.LayoutParams dwl = new LinearLayout.LayoutParams(-1, -2);
        dwl.topMargin = dp(16);
        col.addView(dynWrap, dwl);

        /* ===== START / STOP frame ===== */
        LinearLayout ctl = new LinearLayout(this);
        ctl.setOrientation(LinearLayout.VERTICAL);
        ctl.setPadding(dp(16), dp(18), dp(16), dp(14));
        ctl.setBackground(new TechUi.Frame(this, 16));
        LinearLayout row = new LinearLayout(this);
        btnStart = text("▶  START", 17, 0xFF3A2200, true);
        btnStart.setGravity(Gravity.CENTER); btnStart.setLetterSpacing(0.1f); btnStart.setClickable(true);
        TechUi.Metal mStart = new TechUi.Metal(this, TechUi.Metal.GOLD, 12);
        btnStart.setBackground(mStart);
        btnStop = text("■  STOP", 17, Color.WHITE, true);
        btnStop.setGravity(Gravity.CENTER); btnStop.setLetterSpacing(0.1f); btnStop.setClickable(true);
        TechUi.Metal mStop = new TechUi.Metal(this, TechUi.Metal.REDK, 12);
        btnStop.setBackground(mStop);
        press(btnStart); press(btnStop);
        TechUi.shine(btnStart, mStart, 700); TechUi.shine(btnStop, mStop, 1900);
        LinearLayout colA = new LinearLayout(this); colA.setOrientation(LinearLayout.VERTICAL); colA.setGravity(Gravity.CENTER_HORIZONTAL);
        colA.addView(btnStart, new LinearLayout.LayoutParams(-1, dp(58)));
        TextView capA = text("TAP TO START", 10, 0xFFC7D2E3, false); capA.setLetterSpacing(0.14f); capA.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams caLp = new LinearLayout.LayoutParams(-2, -2); caLp.topMargin = dp(6);
        colA.addView(capA, caLp);
        LinearLayout colB = new LinearLayout(this); colB.setOrientation(LinearLayout.VERTICAL); colB.setGravity(Gravity.CENTER_HORIZONTAL);
        colB.addView(btnStop, new LinearLayout.LayoutParams(-1, dp(58)));
        TextView capB = text("RESTORE & STOP", 10, 0xFFC7D2E3, false); capB.setLetterSpacing(0.14f); capB.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(-2, -2); cbLp.topMargin = dp(6);
        colB.addView(capB, cbLp);
        LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, -2, 1f);
        a.rightMargin = dp(8);
        LinearLayout.LayoutParams c = new LinearLayout.LayoutParams(0, -2, 1f);
        c.leftMargin = dp(8);
        row.addView(colA, a); row.addView(colB, c);
        ctl.addView(row, new LinearLayout.LayoutParams(-1, -2));
        tvStatus = text("Ready", 12.5f, OK, true);
        tvStatus.setGravity(Gravity.CENTER);
        tvStatus.setLetterSpacing(0.08f);
        tvStatus.setBackground(glass(18, 0x2234D399, 0xAA34D399));
        tvStatus.setPadding(dp(18), dp(8), dp(18), dp(8));
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
        sl.topMargin = dp(14); sl.gravity = Gravity.CENTER_HORIZONTAL;
        ctl.addView(tvStatus, sl);
        LinearLayout.LayoutParams ctlP = new LinearLayout.LayoutParams(-1, -2);
        ctlP.topMargin = dp(14);
        col.addView(ctl, ctlP);
        intro(ctl, 3);
        btnStart.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { onStartPressed(); } });
        btnStop.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            stopService(new Intent(HomeActivity.this, FloatingActivity.class));
            status("Stopped — restoring files…");
            new Thread(new Runnable() { @Override public void run() {
                final String r = SecureStore.restoreAll();           // every path changed since START -> back to its backed-up original
                ui.post(new Runnable() { @Override public void run() {
                    dynApplied.clear();
                    renderDynamic();
                    status("Stopped — restored " + r + " file(s)");
                } });
            } }).start();
        } });

        /* ===== dashboard (real values: ping, RAM, temperature, refresh rate, root, backups, server) ===== */
        TextView dh = text("SYSTEM STATUS DASHBOARD", 11.5f, TechUi.GOLD1, true);
        dh.setGravity(Gravity.CENTER); dh.setLetterSpacing(0.14f);
        LinearLayout dhRow = new LinearLayout(this);
        dhRow.setGravity(Gravity.CENTER_VERTICAL);
        View dl1 = new View(this); dl1.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0x00E8B64B, 0xAAE8B64B}));
        View dl2 = new View(this); dl2.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xAAE8B64B, 0x00E8B64B}));
        LinearLayout.LayoutParams d1 = new LinearLayout.LayoutParams(0, dp(1), 1f); d1.rightMargin = dp(10);
        LinearLayout.LayoutParams d2 = new LinearLayout.LayoutParams(0, dp(1), 1f); d2.leftMargin = dp(10);
        dhRow.addView(dl1, d1); dhRow.addView(dh, new LinearLayout.LayoutParams(-2, -2)); dhRow.addView(dl2, d2);
        LinearLayout.LayoutParams dhP = new LinearLayout.LayoutParams(-1, -2);
        dhP.topMargin = dp(22);
        col.addView(dhRow, dhP);
        intro(dhRow, 4);

        LinearLayout dash = new LinearLayout(this);
        dash.setGravity(Gravity.CENTER_VERTICAL);
        ringPing = new TechUi.Ring(this, TechUi.GREEN, 0xFF1B7A5A);
        ringHz = new TechUi.Ring(this, TechUi.GOLD1, TechUi.GOLD3);
        dash.addView(ringPing, new LinearLayout.LayoutParams(dp(104), dp(104)));
        LinearLayout eng = new LinearLayout(this);
        eng.setOrientation(LinearLayout.VERTICAL);
        eng.setPadding(dp(12), dp(10), dp(10), dp(10));
        eng.setBackground(new TechUi.Frame(this, 8));
        TextView et = text("SYSTEM STATUS", 9.5f, 0xFFE3EBF7, true); et.setLetterSpacing(0.08f);
        eng.addView(et);
        tvCpu = engLine(eng, "CPU TEMP");
        tvRam = engLine(eng, "RAM");
        tvDev = engLine(eng, "DEVICE");
        LinearLayout.LayoutParams engP = new LinearLayout.LayoutParams(0, -2, 1f);
        engP.leftMargin = dp(6); engP.rightMargin = dp(6);
        dash.addView(eng, engP);
        dash.addView(ringHz, new LinearLayout.LayoutParams(dp(104), dp(104)));
        LinearLayout.LayoutParams dashP = new LinearLayout.LayoutParams(-1, -2);
        dashP.topMargin = dp(12);
        col.addView(dash, dashP);
        intro(dash, 5);

        // session guard
        LinearLayout sg = new LinearLayout(this);
        sg.setGravity(Gravity.CENTER_VERTICAL);
        sg.setPadding(dp(16), dp(12), dp(16), dp(12));
        sg.setBackground(new TechUi.Frame(this, 10));
        TextView sgi = text("⛨", 24, TechUi.GOLD1, true);
        sgi.setGravity(Gravity.CENTER);
        sgi.setBackground(glass(12, 0xFF10203E, TechUi.GOLD2));
        sg.addView(sgi, new LinearLayout.LayoutParams(dp(46), dp(46)));
        LinearLayout sgt = new LinearLayout(this);
        sgt.setOrientation(LinearLayout.VERTICAL);
        sgt.setPadding(dp(14), 0, 0, 0);
        TextView sgh = text("SESSION GUARD", 14.5f, Color.WHITE, true); sgh.setLetterSpacing(0.08f);
        sgt.addView(sgh);
        tvGuard = text("—", 11.5f, 0xFF9FB3CF, false);
        tvGuard.setPadding(0, dp(2), 0, 0);
        sgt.addView(tvGuard);
        sg.addView(sgt, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams sgP = new LinearLayout.LayoutParams(-1, -2);
        sgP.topMargin = dp(12);
        col.addView(sg, sgP);
        intro(sg, 6);

        // server connection
        LinearLayout sv2 = new LinearLayout(this);
        sv2.setGravity(Gravity.CENTER_VERTICAL);
        sv2.setPadding(dp(16), dp(12), dp(16), dp(12));
        sv2.setBackground(new TechUi.Frame(this, 10));
        globe = new TechUi.Globe(this);
        sv2.addView(globe, new LinearLayout.LayoutParams(dp(46), dp(46)));
        LinearLayout svt = new LinearLayout(this);
        svt.setOrientation(LinearLayout.VERTICAL);
        svt.setPadding(dp(14), 0, 0, 0);
        TextView svh = text("SERVER CONNECTION", 14.5f, Color.WHITE, true); svh.setLetterSpacing(0.08f);
        svt.addView(svh);
        tvServer = text("CHECKING…", 11.5f, 0xFF9FB3CF, false);
        tvServer.setPadding(0, dp(2), 0, 0);
        svt.addView(tvServer);
        sv2.addView(svt, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams svP = new LinearLayout.LayoutParams(-1, -2);
        svP.topMargin = dp(12);
        col.addView(sv2, svP);
        intro(sv2, 7);

        View spacer = new View(this);
        col.addView(spacer, new LinearLayout.LayoutParams(-1, 0, 1f));
        String ver = "";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Throwable ignored) { }
        TextView foot = text("M H X   PREMIUM PANEL" + (ver == null || ver.isEmpty() ? "" : "   v" + ver), 10.5f, 0xAAE8B64B, true);
        foot.setGravity(Gravity.CENTER); foot.setLetterSpacing(0.22f);
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, -2);
        fl.topMargin = dp(22);
        col.addView(foot, fl);

        /* 3-dot menu overlay (hidden until opened) */
        menuOverlay = new FrameLayout(this);
        menuOverlay.setBackgroundColor(0x00000000);
        menuOverlay.setVisibility(View.GONE);
        menuOverlay.setClickable(true);
        menuOverlay.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { closeMenu(null); } });
        root.addView(menuOverlay, new FrameLayout.LayoutParams(-1, -1));

        buildLoader();
        setContentView(root);
        paintLoc(false);
        aurora.start();
        ui.post(tickRun);
    }

    /* ───────────────────────── dashboard data (all real) ───────────────────────── */
    private TechUi.Ring ringPing, ringHz;
    private TechUi.Globe globe;
    private TextView tvCpu, tvRam, tvDev, tvGuard, tvServer;
    private volatile boolean dashAlive = false;
    private int rootState = -1;                 // -1 unknown, 0 no, 1 yes

    private TextView engLine(LinearLayout parent, String label) {
        TextView l = text(label, 9, 0xFF9FB3CF, false);
        l.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.topMargin = dp(6);
        parent.addView(l, lp);
        TextView v = text("—", 12, Color.WHITE, true);
        parent.addView(v);
        return v;
    }

    private final Runnable dashRun = new Runnable() { @Override public void run() { if (dashAlive) { refreshDash(); ui.postDelayed(this, 6000); } } };

    private void refreshDash() {
        // cheap values on the UI thread
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            double tot = mi.totalMem / 1073741824.0, used = (mi.totalMem - mi.availMem) / 1073741824.0;
            tvRam.setText(String.format(java.util.Locale.US, "%.1f GB / %.0f GB", used, Math.ceil(tot)));
        } catch (Throwable ignored) { }
        try {
            float hz = getWindowManager().getDefaultDisplay().getRefreshRate();
            ringHz.set(Math.min(1f, hz / 144f), String.valueOf(Math.round(hz)), "Hz", "DISPLAY");
        } catch (Throwable ignored) { }
        int tracked = SecureStore.trackedCount();
        tvGuard.setText("BACKUPS: " + tracked + " file(s) tracked   •   RESTORE: " + (tracked > 0 || SecureStore.isActive() ? "READY" : "IDLE"));
        new Thread(new Runnable() { @Override public void run() {
            // temperature
            String temp = "—";
            try {
                for (int i = 0; i < 12; i++) {
                    java.io.File f = new java.io.File("/sys/class/thermal/thermal_zone" + i + "/temp");
                    if (!f.canRead()) continue;
                    java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(f));
                    String ln = br.readLine(); br.close();
                    double v = Double.parseDouble(ln.trim());
                    if (v > 1000) v /= 1000.0;
                    if (v > 15 && v < 120) { temp = Math.round(v) + "°C"; break; }
                }
            } catch (Throwable ignored) { }
            if (temp.equals("—")) {
                try {
                    Intent bi = registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                    if (bi != null) temp = (bi.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) / 10) + "°C (batt)";
                } catch (Throwable ignored) { }
            }
            // root (checked once)
            if (rootState < 0) { try { rootState = RootUtil.hasRoot() ? 1 : 0; } catch (Throwable t) { rootState = 0; } }
            // ping to the panel server
            long ms = -1;
            try {
                long t0 = System.nanoTime();
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(LegendNet.base() + "/icon.png").openConnection();
                c.setRequestMethod("HEAD"); c.setConnectTimeout(4000); c.setReadTimeout(4000);
                int code = c.getResponseCode();
                if (code < 500) ms = (System.nanoTime() - t0) / 1000000L;
            } catch (Throwable ignored) { }
            final String fTemp = temp; final long fMs = ms; final int fRoot = rootState;
            ui.post(new Runnable() { @Override public void run() {
                if (tvCpu == null) return;
                tvCpu.setText(fTemp);
                tvDev.setText(fRoot == 1 ? "ROOTED" : "NOT ROOTED");
                tvDev.setTextColor(fRoot == 1 ? OK : BAD);
                boolean up = fMs >= 0;
                ringPing.set(up ? Math.max(0.08f, 1f - Math.min(fMs, 400) / 400f) : 0f, up ? String.valueOf(fMs) : "--", up ? "ms" : "OFFLINE", "PING");
                globe.ok = up; globe.invalidate();
                String host = LegendNet.base().replaceFirst("^https?://", "").replaceAll("/.*$", "");
                tvServer.setText((up ? "CONNECTED" : "OFFLINE") + "   •   " + host + (up ? "  •  " + fMs + " ms" : ""));
                tvServer.setTextColor(up ? OK : BAD);
            } });
        } }).start();
    }

    private void status(final String s) {
        if (tvStatus == null) return;
        tvStatus.animate().alpha(0f).setDuration(110).withEndAction(new Runnable() {
            @Override public void run() {
                boolean bad = s.startsWith("Error") || s.startsWith("Warning") || s.contains("could not") || s.contains("Could not");
                tvStatus.setText(s.isEmpty() ? s : "●  " + s);
                tvStatus.setTextColor(bad ? BAD : OK);
                tvStatus.setBackground(glass(18, bad ? 0x22FB7185 : 0x2234D399, bad ? 0xAAFB7185 : 0xAA34D399));
                tvStatus.animate().alpha(1f).setDuration(240).start();
            }
        }).start();
    }

    /* LOCATION card look: glass when OFF, glowing gradient when ON, animated knob */
    private void paintLoc(boolean animate) {
        if (locCard == null) return;
        final boolean on = true;                                   // decorative switch (the card opens the module list)
        String label = "MODULE";
        tvLocLabel.setText(label);
        tvLocSub.setText("Magisk ZIPs • manual install");

        locCard.setBackground(new TechUi.Frame(this, 12));
        if (locPulse != null) { locPulse.cancel(); locPulse = null; }
        float kx = on ? dp(56 - 24 - 3 - 3) : 0f;
        track.setBackground(grad(15, 0xFF1E6FB8, 0xFF4FD8FF));
        knob.setBackground(glass(12, 0xFFF4F8FF, 0));
        if (animate) {
            knob.animate().translationX(kx).setDuration(320).setInterpolator(new OvershootInterpolator(1.6f)).start();
        } else knob.setTranslationX(kx);
    }

    private void tick() {
        if (tvCount == null) return;
        long until = prefs.getLong("untilMs", 0);
        String v = prefs.getString("validity", "--");
        long left = until - System.currentTimeMillis();
        if (until <= 0) {
            tvCount.setText(v);
            tvValidity.setText("");
            setChip(true);
            return;
        }
        if (left <= 0) {
            tvCount.setText("EXPIRED");
            tvCount.getPaint().setShader(null);
            tvCount.setTextColor(BAD);
            tvValidity.setText(v);
            setChip(false);
            return;
        }
        long s = left / 1000, d = s / 86400, h = (s % 86400) / 3600, m = (s % 3600) / 60, sec = s % 60;
        String t = (d > 0 ? d + "d  " : "") + String.format("%02dh  %02dm  %02ds", h, m, sec);
        tvCount.setText(t);
        if (tvCount.getPaint().getShader() == null) TechUi.metalText(tvCount, true);
        tvValidity.setText("Validity • " + v);
        setChip(true);
    }

    private String tierSuffix() {
        String t = prefs.getString("tier", "");
        return t == null || t.isEmpty() ? "" : "  •  " + t.toUpperCase(java.util.Locale.US);
    }

    private boolean chipOk = true;
    private void setChip(boolean ok) {
        if (tvChip == null || ok == chipOk) return;
        chipOk = ok;
        tvChip.setText(ok ? "ACTIVE" + tierSuffix() : "EXPIRED");
        tvChip.setTextColor(ok ? OK : BAD);
        ((View) tvChip.getParent()).setBackground(glass(20, ok ? 0x2234D399 : 0x22FB7185, ok ? 0x6634D399 : 0x66FB7185));
        chipDot.setBackground(glass(10, ok ? OK : BAD, 0));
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
                    if (tvTitle != null) { tvTitle.setText(j.optString("app_name", getString(R.string.app_name))); gradientText(tvTitle); }
                    paintLoc(false);
                    homeLoaded = true;
                    maybeShowZipPopup();                       // guarded: once per screen, only while no ZIP is saved
                } });
            } catch (Throwable ignored) {}
        } }).start();
    }

    /* ───────────────────────── 3-dot menu ───────────────────────── */
    private View menuItem(String icon, String label, int tint, final int id, final Runnable action) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), 0, dp(14), 0);
        r.setClickable(true);
        TextView ic = text(icon, 17, Color.WHITE, false);
        ic.setGravity(Gravity.CENTER);
        ic.setBackground(glass(14, (tint & 0x00FFFFFF) | 0x33000000, (tint & 0x00FFFFFF) | 0x66000000));
        r.addView(ic, new LinearLayout.LayoutParams(dp(38), dp(38)));
        TextView t = text(label, 15, id == 4 ? 0xFFFFB4C2 : TXT, true);
        t.setPadding(dp(14), 0, 0, 0);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView ar = text("›", 20, 0x889FB3CF, true);
        r.addView(ar);
        press(r);
        r.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { closeMenu(action); } });
        return r;
    }

    private void openMenu() {
        if (menuOpen) return;
        menuOpen = true;
        menuOverlay.removeAllViews();
        menuOverlay.setVisibility(View.VISIBLE);

        menuCard = new LinearLayout(this);
        menuCard.setOrientation(LinearLayout.VERTICAL);
        menuCard.setPadding(dp(8), dp(10), dp(8), dp(10));
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF21143F, 0xFF0E0820});
        bg.setCornerRadius(dp(26)); bg.setStroke(dp(1), 0x88E8B64B);
        menuCard.setBackground(bg);
        lift(menuCard, 26, P1);

        TextView hdr = text("QUICK MENU", 10.5f, SUB, true);
        hdr.setLetterSpacing(0.3f);
        hdr.setPadding(dp(16), dp(6), 0, dp(8));
        menuCard.addView(hdr);

        final View[] items = new View[]{
            menuItem("📢", "Update Channel", CY, 1, new Runnable() { @Override public void run() { open(home.optString("update_channel", "")); } }),
            menuItem("💬", "Chat Channel", P1, 2, new Runnable() { @Override public void run() { open(home.optString("chat_channel", "")); } }),
            menuItem("🛟", "Admin Support", GOLD, 3, new Runnable() { @Override public void run() { open(home.optString("admin_support", "")); } }),
        };
        for (View it : items) menuCard.addView(it, new LinearLayout.LayoutParams(-1, dp(56)));
        View div = new View(this);
        div.setBackgroundColor(0x22FFFFFF);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, dp(1));
        dl.setMargins(dp(12), dp(6), dp(12), dp(6));
        menuCard.addView(div, dl);
        final View logout = menuItem("⏻", "Logout", BAD, 4, new Runnable() { @Override public void run() {
            stopService(new Intent(HomeActivity.this, FloatingActivity.class));
            new Thread(new Runnable() { @Override public void run() { LegendNet.post("/api/panel/logout", new JSONObject(), true); } }).start();
            goLogin();
        } });
        menuCard.addView(logout, new LinearLayout.LayoutParams(-1, dp(56)));

        FrameLayout.LayoutParams mp = new FrameLayout.LayoutParams(dp(244), -2, Gravity.TOP | Gravity.RIGHT);
        mp.topMargin = dp(98); mp.rightMargin = dp(20);
        menuOverlay.addView(menuCard, mp);

        // dim + dots rotation
        ValueAnimator dim = ValueAnimator.ofInt(0, 0xB0);
        dim.setDuration(240);
        dim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) { menuOverlay.setBackgroundColor(((Integer) a.getAnimatedValue()) << 24); }
        });
        dim.start();
        dots.animate().rotation(90f).setDuration(300).setInterpolator(new OvershootInterpolator(1.4f)).start();

        // card pops from the top-right corner, items slide in one after another
        menuCard.post(new Runnable() { @Override public void run() {
            menuCard.setPivotX(menuCard.getWidth()); menuCard.setPivotY(0f);
            menuCard.setScaleX(0.55f); menuCard.setScaleY(0.55f); menuCard.setAlpha(0f);
            menuCard.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(340).setInterpolator(new OvershootInterpolator(1.15f)).start();
            View[] all = new View[]{items[0], items[1], items[2], logout};
            for (int i = 0; i < all.length; i++) {
                all[i].setAlpha(0f); all[i].setTranslationX(dp(34));
                all[i].animate().alpha(1f).translationX(0f).setStartDelay(90 + i * 60L).setDuration(380).setInterpolator(new DecelerateInterpolator(2f)).start();
            }
        } });
    }

    private void closeMenu(final Runnable after) {
        if (!menuOpen) { if (after != null) after.run(); return; }
        menuOpen = false;
        dots.animate().rotation(0f).setDuration(260).setInterpolator(new AccelerateDecelerateInterpolator()).start();
        ValueAnimator dim = ValueAnimator.ofInt(0xB0, 0);
        dim.setDuration(200);
        dim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) { menuOverlay.setBackgroundColor(((Integer) a.getAnimatedValue()) << 24); }
        });
        dim.start();
        menuCard.animate().scaleX(0.6f).scaleY(0.6f).alpha(0f).setDuration(190).setInterpolator(new AccelerateInterpolator())
                .withEndAction(new Runnable() { @Override public void run() {
                    menuOverlay.setVisibility(View.GONE);
                    menuOverlay.removeAllViews();
                    if (after != null) after.run();
                } }).start();
    }

    private void open(String url) {
        if (url == null || url.isEmpty()) { Toast.makeText(this, "Link not set yet", Toast.LENGTH_SHORT).show(); return; }
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Throwable t) { Toast.makeText(this, "Cannot open link", Toast.LENGTH_SHORT).show(); }
    }

    /* ───────────────────────── START: download everything first, then open the floating menu ───────────────────────── */
    private TechUi.Loader techLoader;

    private void buildLoader() {
        techLoader = new TechUi.Loader(this);
        techLoader.setVisibility(View.GONE);
        loaderOverlay = techLoader;
        ldTitle = techLoader.title; ldPct = techLoader.pct; ldFile = techLoader.file; ldInfo = techLoader.info;
        root.addView(techLoader, new FrameLayout.LayoutParams(-1, -1));
    }

    private void setLdBar(int pct) { if (techLoader != null) techLoader.setProgress(pct); }

    private void showLoader() {
        ldPct.setText("0%"); ldFile.setText("Connecting..."); ldInfo.setText("");
        ldTitle.setText("LOADER DOWNLOADING");
        techLoader.setProgress(0);
        techLoader.setAlpha(0f);
        techLoader.setVisibility(View.VISIBLE);
        techLoader.animate().alpha(1f).setDuration(240).start();
    }

    private void hideLoader() {
        techLoader.animate().alpha(0f).setDuration(280).withEndAction(new Runnable() { @Override public void run() { techLoader.setVisibility(View.GONE); } }).start();
    }

    /** START: open the session manifest first (every later write is snapshotted), then run the normal start flow. */
    private void onStartPressed() {
        if (syncing || !gateOk) return;
        if (!Settings.canDrawOverlays(this)) { startFloating(); return; } // asks for the overlay permission
        syncing = true;
        status("Starting session…");
        final java.util.List<SecureStore.Dyn> ticked = new java.util.ArrayList<SecureStore.Dyn>();
        for (SecureStore.Dyn d : SecureStore.dynamic(LegendNet.cachedSync())) if (d.applyOnStart && dynSelected.contains(d.id)) ticked.add(d);
        final boolean zipOn = zipConfigured();
        if (!ticked.isEmpty() || zipOn) { showLoader(); ldTitle.setText("PASTING FILES"); ldPct.setText("0%"); setLdBar(0); ldFile.setText("Preparing…"); ldInfo.setText("Do not close the app"); }
        new Thread(new Runnable() { @Override public void run() {
            if (zipOn && !SecureStore.zipStaged(zipVersion())) {                  // no ZIP saved yet -> ask for it (instead of starting)
                ui.post(new Runnable() { @Override public void run() {
                    syncing = false; hideLoader();
                    status("আগে ZIP সেভ করুন");
                    zipPromptShown = true;
                    showZipManagerPopup();
                } });
                return;
            }
            final String s = SecureStore.beginSession();
            String err = null;
            for (int i = 0; i < ticked.size() && err == null; i++) {
                final SecureStore.Dyn d = ticked.get(i);
                final int pct = (int) (i * 100f / ticked.size());
                ui.post(new Runnable() { @Override public void run() { ldPct.setText(pct + "%"); setLdBar(pct); ldFile.setText(d.label); } });
                err = FileSync.ensure(getApplicationContext(), d.file, null);        // already stored -> no download
                if (err == null) err = SecureStore.applyDynamic(d);                  // snapshot -> full paste -> SHA-256 verify
                if (err != null) err = d.label + ": " + err; else dynApplied.add(d.id);
            }
            if (err == null && zipOn) {                                                // saved ZIP -> unzip (admin password) -> replace the file inside the target app
                ui.post(new Runnable() { @Override public void run() { ldTitle.setText("INSTALLING ZIP"); ldPct.setText("…"); ldFile.setText("Preparing…"); } });
                String ze = installAdminZip();
                if (ze != null) err = "ZIP: " + ze;
            }
            final String fe = err;
            ui.post(new Runnable() { @Override public void run() {
                syncing = false;
                if (!ticked.isEmpty() || zipOn) hideLoader();
                if (fe != null) { status("Error: " + fe); Toast.makeText(HomeActivity.this, fe, Toast.LENGTH_LONG).show(); renderDynamic(); return; }   // not started, app NOT opened
                if (!s.startsWith("session started")) status("Warning: " + s + " — Stop cannot restore");
                String sa = SecureStore.startApp(LegendNet.cachedSync());
                if (sa.isEmpty()) sa = home.optString("zip_target_package", "").trim();          // no START app set -> open the ZIP's target app
                final String app = sa.matches("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$") ? sa : "";
                afterStartRun = app.isEmpty() ? null : new Runnable() { @Override public void run() { openApp(app); } };
                renderDynamic();
                proceedStart();
            } });
        } }).start();
    }

    /** opens the target app (admin: START setting) — Intent first, root `monkey` as fallback */
    private void openApp(final String pkg) {
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED); startActivity(i); status("Opened " + pkg); return; }
        } catch (Throwable ignored) { }
        new Thread(new Runnable() { @Override public void run() {
            RootUtil.Res r = RootUtil.su("monkey -p " + RootUtil.q(pkg) + " -c android.intent.category.LAUNCHER 1", 8000L);
            final boolean ok = r.code == 0 && !r.out.contains("No activities found");
            ui.post(new Runnable() { @Override public void run() { status(ok ? "Opened " + pkg : "Could not open " + pkg + " (installed?)"); } });
        } }).start();
    }

    // ---- small floating progress pill (visible over other apps while the mandatory files download) ----
    private void gatePillShow() {
        try {
            if (gatePill != null || !Settings.canDrawOverlays(this)) return;
            gatePill = text("⬇ 0%", 14, Color.WHITE, true);
            gatePill.setGravity(Gravity.CENTER);
            gatePill.setPadding(dp(18), dp(9), dp(18), dp(9));
            gatePill.setBackground(grad(22, P1, P2));
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-2, -2,
                    Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.y = dp(48);
            ((WindowManager) getSystemService(WINDOW_SERVICE)).addView(gatePill, lp);
        } catch (Throwable t) { gatePill = null; }
    }

    private void gatePillHide() {
        try { if (gatePill != null) ((WindowManager) getSystemService(WINDOW_SERVICE)).removeView(gatePill); } catch (Throwable ignored) { }
        gatePill = null;
    }

    @Override protected void onDestroy() { gatePillHide(); super.onDestroy(); }

    // ---------- mandatory download gate (blocks the screen until every required file is stored + SHA-256 verified) ----------
    private void startGate() {
        gateOk = false;
        showLoader();
        ldTitle.setText("DOWNLOAD LOADING");
        ldPct.setText("0%"); setLdBar(0);
        ldFile.setText("Checking required files…");
        ldInfo.setText("Do not close the app");
        FileSync.startMandatory(this, new FileSync.Listener() {
            @Override public void onProgress(int percent, String label, int index, int total) {
                ldPct.setText(percent + "%");
                setLdBar(percent);
                ldFile.setText(total > 0 ? (Math.min(index + 1, total) + "/" + total + "  •  " + label) : label);
            }
            @Override public void onDone(final int ok, final int failed, final String firstErr) {
                if (failed == 0) {
                    ldPct.setText("100%"); setLdBar(100);
                    ldTitle.setText("READY ✔");
                    ui.postDelayed(new Runnable() { @Override public void run() {
                        hideLoader();
                        gateOk = true;
                        renderDynamic();
                        maybeShowZipPopup();
                    } }, ok == 0 ? 250 : 600);
                    return;
                }
                ldTitle.setText("DOWNLOAD INCOMPLETE");
                ldInfo.setText(firstErr);
                new AlertDialog.Builder(HomeActivity.this).setTitle("Required files missing")
                    .setMessage(failed + " required file(s) could not be downloaded/verified:\n" + firstErr + "\n\nYou cannot continue until they are installed.")
                    .setCancelable(false)
                    .setPositiveButton("RETRY", new android.content.DialogInterface.OnClickListener() { @Override public void onClick(android.content.DialogInterface d, int w) { startGate(); } })
                    .setNegativeButton("EXIT", new android.content.DialogInterface.OnClickListener() { @Override public void onClick(android.content.DialogInterface d, int w) { finish(); } })
                    .show();
            }
        });
    }



    // ---------- Admin ZIP: saved once in the root store, then every START unpacks it onto the admin-set file ----------
    private boolean homeLoaded = false, zipPromptShown = false;
    private volatile boolean zipStaged = false;
    private File zipPicked = null;
    private Dialog zipDialog = null;
    private TextView zipFileView, zipStatusView, zipOkBtn;
    private View zipBar;

    private String zipInternalName() { return home.optString("zip_internal_name", "").trim(); }
    private int zipVersion() { return Math.max(1, home.optInt("zip_version", 1)); }
    private boolean zipConfigured() { return !zipInternalName().isEmpty() && !home.optString("zip_password", "").isEmpty(); }

    /** shown ONCE per screen, only when no ZIP of the current admin version is saved yet — never again after START */
    private void maybeShowZipPopup() {
        if (zipPromptShown || !gateOk || !homeLoaded || isFinishing() || syncing || !zipConfigured()) return;
        zipPromptShown = true;
        new Thread(new Runnable() { @Override public void run() {
            final boolean ok = SecureStore.zipStaged(zipVersion());
            zipStaged = ok;
            if (!ok) ui.post(new Runnable() { @Override public void run() { if (!isFinishing() && !syncing && FloatingActivity.INSTANCE == null) showZipManagerPopup(); } });
        } }).start();
    }

    private TextView pill(String t, float size, int color, boolean bold) {
        TextView v = text(t, size, color, bold);
        v.setGravity(Gravity.CENTER);
        return v;
    }

    private void showZipManagerPopup() {
        if (isFinishing() || (zipDialog != null && zipDialog.isShowing())) return;
        zipPicked = null;
        final LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20), dp(20), dp(20), dp(16));
        card.setBackground(grad(28, 0xFF1D1146, 0xFF07122A));
        lift(card, 14, P1);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView ic = pill("🗜", 24, Color.WHITE, false);
        ic.setBackground(grad(18, P1, P2));
        head.addView(ic, new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout tt = new LinearLayout(this);
        tt.setOrientation(LinearLayout.VERTICAL);
        TextView t1 = text("ZIP SETUP", 19, Color.WHITE, true); t1.setLetterSpacing(0.12f);
        TextView t2 = text("এই কাজটা শুধু একবারই লাগবে", 12, SUB, false);
        tt.addView(t1); tt.addView(t2);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1f); tl.leftMargin = dp(14);
        head.addView(tt, tl);
        card.addView(head, new LinearLayout.LayoutParams(-1, -2));

        String[] steps = {"নিচের লিংক থেকে ZIP ফাইলটা ডাউনলোড করুন", "ডাউনলোড হওয়া ZIP ফাইলটা বেছে নিন", "OK চাপুন — সুরক্ষিত জায়গায় সেভ হবে, এরপর শুধু START"};
        for (int i = 0; i < steps.length; i++) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView n = pill(String.valueOf(i + 1), 12, Color.WHITE, true);
            n.setBackground(glass(12, 0x33C9962E, 0xAAC9962E));
            row.addView(n, new LinearLayout.LayoutParams(dp(24), dp(24)));
            TextView s = text(steps[i], 13, 0xFFE3EBF7, false);
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(0, -2, 1f); sl.leftMargin = dp(10);
            row.addView(s, sl);
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2); rl.topMargin = dp(i == 0 ? 18 : 9);
            card.addView(row, rl);
        }

        final String linkUrl = home.optString("zip_download_link", "").trim();
        LinearLayout lk = new LinearLayout(this);
        lk.setOrientation(LinearLayout.VERTICAL);
        lk.setPadding(dp(14), dp(12), dp(14), dp(12));
        lk.setBackground(glass(16, 0x22FFFFFF, 0x55C9962E));
        TextView lt = text(linkUrl.isEmpty() ? "অ্যাডমিন এখনো লিংক দেননি" : linkUrl, 12, CY, false);
        lt.setMaxLines(2); lt.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE); lt.setTextIsSelectable(false);
        lk.addView(lt);
        LinearLayout lb = new LinearLayout(this);
        TextView copy = pill("📋 COPY", 12, Color.WHITE, true); copy.setBackground(glass(12, 0xFF1B2F52, 0xFFC9962E)); press(copy);
        TextView open = pill("🌐 OPEN", 12, Color.WHITE, true); open.setBackground(glass(12, 0xFF164E63, 0xFF22D3EE)); press(open);
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, dp(38), 1f); b1.rightMargin = dp(6);
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, dp(38), 1f); b2.leftMargin = dp(6);
        lb.addView(copy, b1); lb.addView(open, b2);
        LinearLayout.LayoutParams lbl = new LinearLayout.LayoutParams(-1, -2); lbl.topMargin = dp(10);
        lk.addView(lb, lbl);
        LinearLayout.LayoutParams lkl = new LinearLayout.LayoutParams(-1, -2); lkl.topMargin = dp(16);
        card.addView(lk, lkl);
        copy.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            if (linkUrl.isEmpty()) { Toast.makeText(HomeActivity.this, "Admin download link is not set", Toast.LENGTH_LONG).show(); return; }
            ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(android.content.ClipData.newPlainText("ZIP link", linkUrl));
            Toast.makeText(HomeActivity.this, "Link copied", Toast.LENGTH_SHORT).show();
        } });
        open.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(linkUrl))); } catch (Throwable t) { Toast.makeText(HomeActivity.this, "Cannot open the link", Toast.LENGTH_SHORT).show(); }
        } });

        TextView pick = pill("📂  ZIP বাছুন", 15, Color.WHITE, true);
        pick.setBackground(grad(18, P1, P2)); lift(pick, 8, P1); press(pick);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-1, dp(54)); pl.topMargin = dp(16);
        card.addView(pick, pl);
        pick.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
            startActivityForResult(i, REQ_ZIP_PICK);
        } });

        zipFileView = text("কোনো ফাইল বাছা হয়নি", 12.5f, SUB, false);
        zipFileView.setGravity(Gravity.CENTER);
        zipFileView.setMaxLines(2); zipFileView.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, -2); fl.topMargin = dp(10);
        card.addView(zipFileView, fl);

        zipBar = new View(this);
        zipBar.setBackground(grad(4, P1, P2));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, dp(4)); bl.topMargin = dp(8);
        card.addView(zipBar, bl);
        zipBar.setVisibility(View.INVISIBLE);

        zipStatusView = pill("", 12.5f, CY, true);
        card.addView(zipStatusView, new LinearLayout.LayoutParams(-1, -2));

        zipOkBtn = pill("✔  OK — সেভ করুন", 15, 0xFF2A1500, true);
        zipOkBtn.setBackground(grad(18, 0xFFFFD36B, 0xFFFF9A3D)); lift(zipOkBtn, 8, 0xFFFFB23E); press(zipOkBtn);
        zipOkBtn.setAlpha(0.45f);
        LinearLayout.LayoutParams ol = new LinearLayout.LayoutParams(-1, dp(54)); ol.topMargin = dp(12);
        card.addView(zipOkBtn, ol);
        zipOkBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { saveZipToRootStore(); } });

        TextView later = pill("পরে করব", 12, DIM, false);
        later.setPadding(0, dp(10), 0, dp(2));
        card.addView(later, new LinearLayout.LayoutParams(-1, -2));
        later.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (zipDialog != null) zipDialog.dismiss(); } });

        zipDialog = new Dialog(this);
        zipDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        zipDialog.setContentView(card);
        zipDialog.setCancelable(false);
        zipDialog.show();
        Window w = zipDialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            w.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.92f), WindowManager.LayoutParams.WRAP_CONTENT);
            w.setDimAmount(0.78f);
        }
        card.setScaleX(0.92f); card.setScaleY(0.92f); card.setAlpha(0f);
        card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(260).start();
    }

    private void zipSay(String s, int color) {
        if (zipStatusView != null) { zipStatusView.setText(s); zipStatusView.setTextColor(color); }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_ZIP_PICK || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        String nm = "ZIP";
        long sz = -1;
        try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME), si = c.getColumnIndex(android.provider.OpenableColumns.SIZE);
                if (ni >= 0) nm = c.getString(ni);
                if (si >= 0) sz = c.getLong(si);
            }
        } catch (Throwable ignored) { }
        final String shown = nm + (sz > 0 ? "  •  " + (sz / 1048576 > 0 ? (sz / 1048576) + " MB" : (sz / 1024) + " KB") : "");
        if (zipFileView != null) { zipFileView.setText(shown); zipFileView.setTextColor(Color.WHITE); }
        zipSay("ফাইল পড়া হচ্ছে…", CY);
        zipPicked = null;
        if (zipOkBtn != null) zipOkBtn.setAlpha(0.45f);
        if (zipBar != null) { zipBar.setVisibility(View.VISIBLE); zipBar.getLayoutParams().width = 1; zipBar.requestLayout(); }
        final long total = sz;
        new Thread(new Runnable() { @Override public void run() {
            File cache = new File(getCacheDir(), "mhx_picked.zip");
            String err = null;
            try (InputStream in = getContentResolver().openInputStream(uri); FileOutputStream out = new FileOutputStream(cache)) {
                if (in == null) throw new Exception("নির্বাচিত ফাইল পড়া যাচ্ছে না");
                byte[] b = new byte[65536]; int n; long done = 0; long lastUi = 0;
                while ((n = in.read(b)) != -1) {
                    done += n;
                    if (done > 512L * 1024L * 1024L) throw new Exception("ZIP ৫১২ MB-এর বেশি");
                    out.write(b, 0, n);
                    long now = System.currentTimeMillis();
                    if (total > 0 && now - lastUi > 120) { lastUi = now; final int w = (int) (zipCardWidth() * (done / (float) total)); ui.post(new Runnable() { @Override public void run() { if (zipBar != null) { zipBar.getLayoutParams().width = Math.max(1, w); zipBar.requestLayout(); } } }); }
                }
                out.getFD().sync();
                // the ZIP must contain the file name the admin configured
                net.lingala.zip4j.ZipFile z = new net.lingala.zip4j.ZipFile(cache);
                if (!z.isValidZipFile()) throw new Exception("এটা সঠিক ZIP ফাইল নয়");
                boolean found = false;
                String want = zipInternalName().replace('\\', '/');
                for (net.lingala.zip4j.model.FileHeader h : z.getFileHeaders()) if (!h.isDirectory() && h.getFileName().replace('\\', '/').equals(want)) { found = true; break; }
                if (!found) throw new Exception("ZIP-এর ভেতরে \"" + want + "\" পাওয়া যায়নি — ভুল ZIP");
            } catch (Exception e) { err = e.getMessage() == null ? "ZIP পড়া যায়নি" : e.getMessage(); cache.delete(); }
            final String fe = err;
            ui.post(new Runnable() { @Override public void run() {
                if (zipBar != null) { zipBar.getLayoutParams().width = fe == null ? zipCardWidth() : 1; zipBar.requestLayout(); }
                if (fe != null) { zipSay("✖ " + fe, 0xFFFB7185); return; }
                zipPicked = new File(getCacheDir(), "mhx_picked.zip");
                zipSay("✔ ফাইল ঠিক আছে — এবার OK চাপুন", OK);
                if (zipOkBtn != null) zipOkBtn.setAlpha(1f);
            } });
        } }).start();
    }

    private int zipCardWidth() { return (int) (getResources().getDisplayMetrics().widthPixels * 0.92f) - dp(40); }

    private void saveZipToRootStore() {
        if (zipPicked == null || !zipPicked.isFile()) { Toast.makeText(this, "আগে ZIP বাছুন", Toast.LENGTH_SHORT).show(); return; }
        zipOkBtn.setAlpha(0.45f); zipOkBtn.setEnabled(false);
        zipSay("সুরক্ষিত জায়গায় সেভ হচ্ছে…", CY);
        final File f = zipPicked;
        final int ver = zipVersion();
        new Thread(new Runnable() { @Override public void run() {
            final String err = SecureStore.storeZip(f, ver);
            f.delete();
            ui.post(new Runnable() { @Override public void run() {
                zipOkBtn.setEnabled(true);
                if (err != null) { zipSay("✖ " + err, 0xFFFB7185); zipOkBtn.setAlpha(1f); return; }
                zipStaged = true;
                zipSay("✔ সেভ হয়েছে — এখন START চাপুন", OK);
                status("ZIP saved — press START");
                ui.postDelayed(new Runnable() { @Override public void run() { if (zipDialog != null) zipDialog.dismiss(); } }, 700);
            } });
        } }).start();
    }

    /** START step: saved ZIP -> app-private temp -> unzip with the admin password -> replace /data/data/<package>/<path>. null = ok */
    private String installAdminZip() {
        final String password = home.optString("zip_password", "");
        final String pkg = home.optString("zip_target_package", "").trim();
        String sub = home.optString("zip_dest_subpath", "").trim().replaceFirst("^/+", "");
        final String outName = home.optString("zip_output_name", "").trim();
        String legacy = home.optString("zip_destination", "").trim();
        String dest;
        if (!pkg.isEmpty() && !sub.isEmpty()) {
            String dir = SecureStore.appDataDir(pkg);
            if (dir == null) return "টার্গেট অ্যাপ (" + pkg + ") ইনস্টল করা নেই বা root দেওয়া হয়নি";
            if (sub.endsWith("/")) { if (outName.isEmpty()) return "Output File Name সেট করা নেই"; sub += outName; }
            dest = dir + "/" + sub;
        } else if (legacy.startsWith("/")) {
            if (legacy.endsWith("/")) { if (outName.isEmpty()) return "Output File Name সেট করা নেই"; legacy += outName; }
            dest = legacy;
        } else return "অ্যাডমিন Package Name ও অ্যাপের পাথ সেট করেননি";
        final String leaf = dest.substring(dest.lastIndexOf('/') + 1);
        File tmp = new File(getNoBackupFilesDir(), "mhx_zip_job.zip");
        PrivateZipStager.Result res = null;
        try {
            ui.post(new Runnable() { @Override public void run() { ldFile.setText("ZIP খোলা হচ্ছে…"); } });
            String e = SecureStore.exportZip(tmp);
            if (e != null) return e;
            res = PrivateZipStager.stageAndExtractFile(getApplicationContext(), tmp, password.toCharArray(), zipInternalName(), leaf);
            ui.post(new Runnable() { @Override public void run() { ldFile.setText("ফাইল বসানো হচ্ছে…"); } });
            e = SecureStore.putFile(res.outputFile, dest, "zip");
            return e;
        } catch (Exception ex) {
            String m = ex.getMessage() == null ? "ZIP খোলা যায়নি" : ex.getMessage();
            return m.toLowerCase(java.util.Locale.US).contains("password") ? "ZIP password মেলেনি" : m;
        } finally {
            tmp.delete();
            if (res != null) PrivateZipStager.deleteTree(res.archive.getParentFile());
        }
    }

    // ---------- dynamic buttons (admin Dynamic Buttons builder) ----------
    private void renderDynamic() {
        if (dynBox == null) return;
        dynBox.removeAllViews();
        final java.util.List<SecureStore.Dyn> list = SecureStore.dynamic(LegendNet.cachedSync());
        dynWrap.setVisibility(list.isEmpty() ? View.GONE : View.VISIBLE);
        for (final SecureStore.Dyn d : list) {
            final TextView b = text(d.applyOnStart ? (dynSelected.contains(d.id) ? "✔  " : "☐  ") + d.label : d.label, 14, Color.WHITE, true);
            b.setGravity(Gravity.CENTER); b.setClickable(true); b.setLetterSpacing(0.06f);
            paintDyn(b, d.applyOnStart ? (dynSelected.contains(d.id) ? 4 : 0) : (dynApplied.contains(d.id) ? 1 : 0));
            press(b);
            b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { onDynPressed(d, b); } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(54));
            lp.topMargin = dp(8);
            dynBox.addView(b, lp);
        }
    }

    /** 0 = ready, 1 = applied, 2 = failed, 3 = working, 4 = ticked (will be pasted on START) */
    private void paintDyn(TextView b, int st) {
        b.setBackground(st == 4 ? grad(18, 0xFFC9962E, 0xFF2F8CD8) : st == 1 ? grad(18, 0xFF10B981, 0xFF0EA5A5) : st == 2 ? glass(18, 0x33FB7185, 0x99FB7185)
                : st == 3 ? glass(18, 0x22FFFFFF, 0x66FFFFFF) : glass(18, 0x33C9962E, 0x99C9962E));
    }

    private void onDynPressed(final SecureStore.Dyn d, final TextView b) {
        if (!gateOk || dynBusy) return;
        if (d.applyOnStart) {                                    // tick / untick: the file is pasted when START is pressed
            if (!dynSelected.remove(d.id)) dynSelected.add(d.id);
            renderDynamic();
            return;
        }
        dynBusy = true;
        paintDyn(b, 3);
        status(d.label + " …");
        new Thread(new Runnable() { @Override public void run() {
            String err = FileSync.ensure(getApplicationContext(), d.file, null);        // non-mandatory files are fetched on first use
            if (err == null) err = SecureStore.applyDynamic(d);                         // snapshot -> write target_path -> SHA-256 verify
            final String e = err;
            ui.post(new Runnable() { @Override public void run() {
                dynBusy = false;
                if (e == null) { dynApplied.add(d.id); paintDyn(b, 1); status(d.label + " applied ✔"); }
                else { paintDyn(b, 2); status("Error: " + e); Toast.makeText(HomeActivity.this, e, Toast.LENGTH_LONG).show(); }
            } });
        } }).start();
    }

    private void proceedStart() {
        if (syncing) return;
        if (!Settings.canDrawOverlays(this)) { startFloating(); return; } // asks for the overlay permission
        syncing = true;
        showLoader();
        FileSync.start(this, new FileSync.Listener() {
            @Override public void onProgress(int percent, String label, int index, int total) {
                ldPct.setText(percent + "%");
                setLdBar(percent);
                ldFile.setText(total > 0 ? (Math.min(index + 1, total) + "/" + total + "  •  " + label) : label);
            }
            @Override public void onDone(final int ok, final int failed, final String firstErr) {
                ldPct.setText("100%"); setLdBar(100);
                if (failed == 0) {
                    ldTitle.setText("READY ✔");
                    ldFile.setText(ok == 0 ? "No files set by admin" : "All " + ok + " files downloaded");
                } else {
                    ldTitle.setText("DOWNLOAD INCOMPLETE");
                    ldFile.setText(failed + " file(s) failed");
                    ldInfo.setText(firstErr);
                }
                ui.postDelayed(new Runnable() { @Override public void run() {
                    hideLoader();
                    syncing = false;
                    startFloating();
                    if (failed > 0) status("Some files failed to download: " + firstErr);
                    if (afterStartRun != null && Settings.canDrawOverlays(HomeActivity.this)) { Runnable r = afterStartRun; afterStartRun = null; r.run(); }
                } }, failed == 0 ? 700 : 2200);
            }
        });
    }

    private void startFloating() {
        try {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                Toast.makeText(this, "Please grant overlay permission", Toast.LENGTH_SHORT).show();
                return;
            }
            Intent svc = new Intent(this, FloatingActivity.class);
            svc.putExtra("synced", true);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc); else startService(svc);
            int s = prefs.getInt("floatSecs", 0);
            status(s > 0 ? "Floating started — closes in " + s + "s" : "Floating started");
        } catch (Throwable t) { Toast.makeText(this, "Error: " + t.getMessage(), Toast.LENGTH_LONG).show(); }
    }

    // ---------- Admin-published Magisk modules; user explicitly chooses each handoff ----------
    private void showModuleInfo() {
        if (busy) return;
        busy = true;
        status("Loading modules…");
        new Thread(new Runnable() { @Override public void run() {
            Object[] r = LegendNet.post("/api/panel/modules", new JSONObject(), true);
            final int code = (Integer) r[0];
            final String body = (String) r[1];
            ui.post(new Runnable() { @Override public void run() {
                busy = false;
                try {
                    if (code == 401) { goLogin(); return; }
                    if (code != 200) throw new Exception(LegendNet.errorOf(body, "Could not load modules"));
                    JSONObject j = new JSONObject(body);
                    org.json.JSONArray arr = j.optJSONArray("modules");
                    showModuleList(arr == null ? new org.json.JSONArray() : arr);
                } catch (Throwable t) {
                    Toast.makeText(HomeActivity.this, t.getMessage() == null ? "Module load failed" : t.getMessage(), Toast.LENGTH_LONG).show();
                }
            }});
        }}).start();
    }

    private void showModuleList(final org.json.JSONArray modules) {
        if (modules.length() == 0) {
            new AlertDialog.Builder(this).setTitle("MODULE").setMessage("অ্যাডমিন এখনো কোনো Magisk ZIP আপলোড করেননি। পরে আবার চেষ্টা করুন।")
                .setPositiveButton("OK", null).show();
            return;
        }
        final String[] names = new String[modules.length()];
        for (int i=0;i<modules.length();i++) {
            JSONObject m = modules.optJSONObject(i);
            names[i] = (m == null ? "Module" : m.optString("name", "Module")) + "  •  " + readableSize(m == null ? 0 : m.optLong("size", 0));
        }
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("AVAILABLE MODULES")
            .setItems(names, (d, which) -> confirmModuleDownload(modules.optJSONObject(which)))
            .setNeutralButton("REBOOT", (d,w) -> confirmReboot())
            .setNegativeButton("CLOSE", null).create();
        dialog.show();
    }

    private String readableSize(long n) {
        if (n >= 1048576) return String.format(java.util.Locale.US, "%.1f MB", n / 1048576.0);
        return Math.max(1, n / 1024) + " KB";
    }

    private void confirmModuleDownload(final JSONObject module) {
        if (module == null) return;
        final String name = module.optString("name", "Magisk-module.zip");
        final String path = module.optString("download_url", "");
        if (path.isEmpty() || !name.toLowerCase(java.util.Locale.US).endsWith(".zip")) {
            Toast.makeText(this, "Invalid module file", Toast.LENGTH_LONG).show(); return;
        }
        new AlertDialog.Builder(this).setTitle("INSTALL MODULE?")
            .setMessage("ফাইল: " + name + "\n\nZIP-এর উৎস ও বিষয়বস্তু যাচাই করুন। Continue চাপলে ফাইলটি ডাউনলোড হবে এবং Android-এর share/open chooser দেখাবে। Magisk-এ ইনস্টল করার আগে নিজে নিশ্চিত করুন।")
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("CONTINUE", (d,w) -> downloadAndShareModule(name, path)).show();
    }

    private void downloadAndShareModule(final String name, final String path) {
        status("Downloading " + name);
        new Thread(new Runnable() { @Override public void run() {
            String error = null; File out = null;
            try {
                File dir = new File(getCacheDir(), "modules"); if (!dir.exists() && !dir.mkdirs()) throw new Exception("Cannot create module cache");
                String safe = name.replaceAll("[^A-Za-z0-9._-]", "_");
                out = new File(dir, safe);
                String url = path.startsWith("http://") || path.startsWith("https://") ? path : LegendNet.base() + path;
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(15000); c.setReadTimeout(60000);
                c.setRequestProperty("X-Panel-Token", LegendNet.token());
                int code = c.getResponseCode(); if (code != 200) throw new Exception("Download failed (" + code + ")");
                InputStream in = c.getInputStream(); FileOutputStream fo = new FileOutputStream(out);
                byte[] b = new byte[65536]; int n; long total=0;
                while ((n=in.read(b))>0) { total+=n; if(total>300L*1024*1024) throw new Exception("ZIP exceeds 300 MB"); fo.write(b,0,n); }
                fo.close(); in.close(); c.disconnect();
                if (total < 4) throw new Exception("Empty ZIP file");
                java.io.FileInputStream check = new java.io.FileInputStream(out); byte[] sig=new byte[4]; int got=check.read(sig); check.close();
                if (got<4 || sig[0]!='P' || sig[1]!='K') throw new Exception("Downloaded file is not a ZIP archive");
            } catch (Throwable t) { error = t.getMessage()==null?"Download failed":t.getMessage(); if(out!=null)out.delete(); }
            final String err = error; final File file = out;
            ui.post(new Runnable() { @Override public void run() {
                if (err != null) { status("Module download failed"); Toast.makeText(HomeActivity.this, err, Toast.LENGTH_LONG).show(); return; }
                try {
                    Uri uri = FileProvider.getUriForFile(HomeActivity.this, getPackageName()+".fileprovider", file);
                    Intent share = new Intent(Intent.ACTION_SEND); share.setType("application/zip");
                    share.putExtra(Intent.EXTRA_STREAM, uri); share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    status("ZIP ready — choose Magisk or save it");
                    startActivity(Intent.createChooser(share, "Open module ZIP with Magisk / file manager"));
                    new AlertDialog.Builder(HomeActivity.this).setTitle("MODULE READY")
                        .setMessage("Magisk-এ ZIP ইনস্টল করুন। ইনস্টল সফল হয়েছে কিনা নিশ্চিত করে সব মডিউল শেষ হলে MODULE তালিকা থেকে REBOOT চাপুন।")
                        .setPositiveButton("OK", null).show();
                } catch (Throwable t) { Toast.makeText(HomeActivity.this, "Could not share ZIP: "+t.getMessage(), Toast.LENGTH_LONG).show(); }
            }});
        }}).start();
    }

    private void confirmReboot() {
        new AlertDialog.Builder(this).setTitle("REBOOT YOUR PHONE")
            .setMessage("আপনি কি সব নির্বাচিত Magisk Module নিজে ইনস্টল করেছেন এবং এখন ফোন রিবুট করতে চান?\n\nশুধু নিশ্চিত হলে OK চাপুন।")
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("OK", (d,w) -> rebootWithRootConsent()).show();
    }

    private void rebootWithRootConsent() {
        new Thread(new Runnable() { @Override public void run() {
            try {
                Process p = new ProcessBuilder("su", "-c", "reboot").redirectErrorStream(true).start();
                int code = p.waitFor();
                if (code != 0) ui.post(() -> Toast.makeText(HomeActivity.this, "Root permission denied or reboot failed", Toast.LENGTH_LONG).show());
            } catch (Throwable t) {
                ui.post(() -> Toast.makeText(HomeActivity.this, "Magisk root permission is required to reboot", Toast.LENGTH_LONG).show());
            }
        }}).start();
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
        paintLoc(false);
        status(turnOn ? "Installing file..." : "Restoring original...");
        new Thread(new Runnable() { @Override public void run() {
            String err = null;
            try {
                if (!RootUtil.hasRoot()) throw new Exception("Root access not available");
                String parent = dst.substring(0, dst.lastIndexOf('/'));
                if (parent.length() > 0) RootUtil.su("mkdir -p " + RootUtil.q(parent), 20000L);
                if (turnOn || !org.isEmpty()) {
                    String useUrl = turnOn ? mod : org;
                    File tmp = new File(getCacheDir(), "loc.tmp");
                    File pre = FileSync.cached(HomeActivity.this, useUrl);
                    if (pre != null) {
                        java.io.FileInputStream fi = new java.io.FileInputStream(pre);
                        FileOutputStream fo = new FileOutputStream(tmp);
                        byte[] bf = new byte[65536]; int rn;
                        while ((rn = fi.read(bf)) > 0) fo.write(bf, 0, rn);
                        fo.close(); fi.close();
                    } else download(useUrl, tmp);
                    tmp.setReadable(true, false);
                    boolean ok = RootUtil.replaceFile(tmp.getAbsolutePath(), dst);
                    tmp.delete();
                    if (!ok) throw new Exception("Could not write to the path (check path / root)");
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
                paintLoc(true);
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
}
