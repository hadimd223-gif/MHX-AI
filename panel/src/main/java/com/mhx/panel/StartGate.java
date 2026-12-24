package com.mhx.panel;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Floating logo dabane par menu pehle KHALI khulta hai, bas beech mein START.
 * START dabane par 0 se 100 tak ginti chalti hai, phir menu animation ke saath active ho jata hai.
 *
 * Header (eye = minimise, X = close) ko ye class touch nahi karti, wo hamesha dikhte rehte hain.
 * Ye view panel ke andar khud lag jata hai aur panel ke open/close ko khud pakad leta hai.
 */
public class StartGate extends LinearLayout {

    /** true = har baar logo kholne par START aayega. false = sirf pehli baar (jab tak service chal rahi hai). */
    private static final boolean ASK_EVERY_TIME = false;

    /** 0 se 100 tak ginti kitne milliseconds mein poori ho (kam = zyada fast). */
    private static final long COUNT_MS = 1800L;

    /** A slow server never holds START longer than this; the last synced rules are used instead. */
    private static final long CHECK_TIMEOUT_MS = 4000L;

    private final LinearLayout panel;
    private final View[] body;
    private final TextView btnStart;
    private final TextView tvCount;
    private final TextView tvHint;
    private final FrameLayout barTrack;
    private final View barFill;
    private final int barW;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private ValueAnimator counter;
    private boolean cancelled = false;
    private boolean active = false;
    /** Changes on every reset, so a late answer from an old check is ignored. */
    private int checkRun = 0;

    public StartGate(Context ctx, LinearLayout panel, View... body) {
        super(ctx);
        this.panel = panel;
        this.body = body;
        this.barW = dp(168);

        setOrientation(LinearLayout.VERTICAL);
        setGravity(Gravity.CENTER);
        setBackground(box(0xFF030B18, 0xFF075AAE, 15, 1));
        // Same height as tabs + list + "100% WORKING" + footer, so the panel does not jump in size.
        panel.addView(this, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(282)));

        // START button
        btnStart = new TextView(ctx);
        btnStart.setText("START");
        btnStart.setTextSize(17);
        btnStart.setTextColor(Color.WHITE);
        btnStart.setGravity(Gravity.CENTER);
        btnStart.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC));
        if (Build.VERSION.SDK_INT >= 21) btnStart.setLetterSpacing(0.12f);
        btnStart.setBackground(box(0xFF087DFF, 0xFF58D7FF, 24, 1));
        addView(btnStart, new LinearLayout.LayoutParams(dp(150), dp(46)));
        btnStart.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onStartTapped(); }
        });

        // Counter
        tvCount = new TextView(ctx);
        tvCount.setText("0%");
        tvCount.setTextSize(40);
        tvCount.setTextColor(0xFF18CFFF);
        tvCount.setGravity(Gravity.CENTER);
        tvCount.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC));
        addView(tvCount, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // Thin progress bar
        barTrack = new FrameLayout(ctx);
        barTrack.setBackground(box(0xFF071426, 0xFF075AAE, 5, 1));
        barTrack.setPadding(dp(1), dp(1), dp(1), dp(1));
        barFill = new View(ctx);
        barFill.setBackground(box(0xFF18CFFF, 0xFF18CFFF, 4, 0));
        barTrack.addView(barFill, new FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(barW + dp(2), dp(10));
        barLp.topMargin = dp(10);
        addView(barTrack, barLp);

        // Small status text
        tvHint = new TextView(ctx);
        tvHint.setText("LOADING...");
        tvHint.setTextSize(10);
        tvHint.setTextColor(0xFF9FB4C8);
        tvHint.setGravity(Gravity.CENTER);
        tvHint.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        if (Build.VERSION.SDK_INT >= 21) tvHint.setLetterSpacing(0.15f);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = dp(12);
        addView(tvHint, hintLp);

        showGate(); // initial state: empty panel + START
    }

    /* ───────── panel open / close ───────── */

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (changedView == panel) {
            if (visibility == View.VISIBLE) handleOpen();
            else handleClose();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        checkRun++;
        try { if (counter != null) counter.cancel(); } catch (Throwable ignored) { }
        handler.removeCallbacksAndMessages(null);
    }

    private void handleOpen() {
        if (active && !ASK_EVERY_TIME) {
            // Already active once: go straight to the menu
            handler.removeCallbacksAndMessages(null);
            animate().cancel();
            setAlpha(1f);
            setVisibility(View.GONE);
            showBody(false);
        } else {
            active = false;
            showGate();
        }
    }

    private void handleClose() {
        if (ASK_EVERY_TIME) active = false;
        if (!active) showGate(); // minimised in the middle of counting -> reset to START
    }

    /* ───────── START -> count -> active ───────── */

    private void onStartTapped() {
        if (counter != null && counter.isRunning()) return;
        btnStart.setClickable(false);
        btnStart.animate().cancel();
        btnStart.animate().alpha(0f).scaleX(0.8f).scaleY(0.8f).setDuration(160)
                .withEndAction(new Runnable() {
                    @Override public void run() { validateThenCount(); }
                }).start();
    }

    /* ───────── pre-start validation ───────── */

    private void validateThenCount() {
        btnStart.setVisibility(View.GONE);
        tvHint.setText("CHECKING...");
        fadeIn(tvHint);

        final int run = ++checkRun;
        final Runnable finish = new Runnable() {
            @Override public void run() {
                if (run != checkRun) return;
                checkRun++; // only the first of answer / timeout counts
                handler.removeCallbacksAndMessages(null);
                String missing = missingTarget();
                if (missing == null) {
                    beginCount();
                } else {
                    showGate();
                    tvHint.setText("TARGET APP NOT INSTALLED\n" + missing);
                    fadeIn(tvHint);
                }
            }
        };
        handler.postDelayed(finish, CHECK_TIMEOUT_MS);
        new Thread(new Runnable() {
            @Override public void run() {
                try { Fetcher.refreshRules(); } catch (Throwable ignored) { }
                handler.post(finish);
            }
        }).start();
    }

    /**
     * Null when START may continue: no target is configured, or at least one target is installed.
     * Otherwise the configured package names. Never runs an action; close_app stays tied to a button tap.
     */
    private String missingTarget() {
        try {
            Set<String> targets = new LinkedHashSet<>();
            Fetcher.Rules rules = Fetcher.rules();
            for (LegendNet.PanelButton b : rules.buttons) {
                if (b.locked) continue;
                addTarget(targets, b.targetPackage);
                if (b.closeApp != null) addTarget(targets, b.closeApp.targetPackage);
            }
            for (LegendNet.DynamicButton d : rules.enabledDynamicButtons()) {
                addTarget(targets, d.targetPackage);
                if (d.closeApp != null) addTarget(targets, d.closeApp.targetPackage);
            }
            if (targets.isEmpty()) return null;
            StringBuilder names = new StringBuilder();
            for (String p : targets) {
                if (isInstalled(p)) return null;
                if (names.length() > 0) names.append('\n');
                names.append(p);
            }
            return names.toString();
        } catch (Throwable t) {
            return null; // a broken check must not lock the user out
        }
    }

    private static void addTarget(Set<String> out, String pkg) {
        if (pkg != null && !pkg.isEmpty()) out.add(pkg);
    }

    /** Android 11+: the package must be listed under <queries> in the manifest to be visible. */
    private boolean isInstalled(String pkg) {
        try {
            getContext().getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void beginCount() {
        btnStart.setVisibility(View.GONE);
        tvCount.setText("0%");
        tvHint.setText("LOADING...");
        setBarWidth(0);
        fadeIn(tvCount);
        fadeIn(barTrack);
        fadeIn(tvHint);

        counter = ValueAnimator.ofInt(0, 100);
        counter.setDuration(COUNT_MS);
        counter.setInterpolator(new AccelerateDecelerateInterpolator());
        counter.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                int p = (Integer) a.getAnimatedValue();
                tvCount.setText(p + "%");
                setBarWidth(barW * p / 100);
            }
        });
        cancelled = false;
        counter.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationCancel(Animator a) { cancelled = true; }
            @Override public void onAnimationEnd(Animator a) { if (!cancelled) onCountDone(); }
        });
        counter.start();
    }

    private void onCountDone() {
        active = true;
        tvCount.setText("100%");
        setBarWidth(barW);
        tvHint.setText("FLOATING ACTIVE");
        handler.postDelayed(new Runnable() {
            @Override public void run() { reveal(); }
        }, 350);
    }

    private void reveal() {
        if (!active) return;
        animate().cancel();
        animate().alpha(0f).setDuration(220).withEndAction(new Runnable() {
            @Override public void run() {
                setVisibility(View.GONE);
                setAlpha(1f);
                showBody(true);
            }
        }).start();
    }

    /* ───────── states ───────── */

    private void showGate() {
        checkRun++;
        if (counter != null) {
            try { counter.cancel(); } catch (Throwable ignored) { }
            counter = null;
        }
        handler.removeCallbacksAndMessages(null);
        for (View v : body) {
            v.animate().cancel();
            v.setVisibility(View.GONE);
            v.setAlpha(1f);
            v.setTranslationY(0f);
        }
        animate().cancel();
        setAlpha(1f);
        setVisibility(View.VISIBLE);

        btnStart.animate().cancel();
        btnStart.setAlpha(1f);
        btnStart.setScaleX(1f);
        btnStart.setScaleY(1f);
        btnStart.setClickable(true);
        btnStart.setVisibility(View.VISIBLE);

        tvCount.animate().cancel();
        barTrack.animate().cancel();
        tvHint.animate().cancel();
        tvCount.setVisibility(View.GONE);
        barTrack.setVisibility(View.GONE);
        tvHint.setVisibility(View.GONE);
        tvCount.setAlpha(1f);
        barTrack.setAlpha(1f);
        tvHint.setAlpha(1f);
        setBarWidth(0);
    }

    private void showBody(boolean animate) {
        for (int i = 0; i < body.length; i++) {
            View v = body[i];
            v.animate().cancel();
            v.setVisibility(View.VISIBLE);
            if (animate) {
                v.setAlpha(0f);
                v.setTranslationY(dp(26));
                v.animate().alpha(1f).translationY(0f)
                        .setStartDelay(i * 90L).setDuration(420)
                        .setInterpolator(new DecelerateInterpolator(1.6f)).start();
            } else {
                v.setAlpha(1f);
                v.setTranslationY(0f);
            }
        }
        if (animate) {
            // Small "pop" of the whole panel as it becomes active
            panel.setScaleX(0.96f);
            panel.setScaleY(0.96f);
            ObjectAnimator pop = ObjectAnimator.ofPropertyValuesHolder(panel,
                    PropertyValuesHolder.ofFloat(View.SCALE_X, 0.96f, 1f),
                    PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.96f, 1f));
            pop.setDuration(420);
            pop.setInterpolator(new OvershootInterpolator(1.4f));
            pop.start();
        }
    }

    /* ───────── helpers ───────── */

    private void fadeIn(View v) {
        v.animate().cancel();
        v.setAlpha(0f);
        v.setVisibility(View.VISIBLE);
        v.animate().alpha(1f).setDuration(200).start();
    }

    private void setBarWidth(int w) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) barFill.getLayoutParams();
        lp.width = w;
        barFill.setLayoutParams(lp);
    }

    private GradientDrawable box(int fill, int stroke, int radiusDp, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) d.setStroke(dp(strokeDp), stroke);
        return d;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
