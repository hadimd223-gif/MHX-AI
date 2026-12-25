package com.mhx.panel;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ArgbEvaluator;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.Base64;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;

import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.ValueEventListener;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * ROOT ONLY floating menu.
 *
 * FIXES (lag / game stuck):
 *  1. Menu khulne par FLAG_NOT_FOCUSABLE hata diya jata tha -> overlay focus/touch chheen leta tha.
 *     Ab flags mein FLAG_NOT_FOCUSABLE hamesha rehta hai.
 *  2. Saare "sync" commands hata diye (poore phone ka storage flush karke sab apps atka dete the).
 *  3. Double verify (wc + cmp + stat + cmp) ko kam kiya: ek cmp + ek size check.
 *  4. runSuMode ka busy-wait loop 4ms -> 50ms.
 *  5. Download/apply/delete ab single-thread executor par chalte hain (ek saath kai heavy threads nahi).
 *
 * DEVICE FIX (paste sirf ek device par hota tha):
 *  6. Root mode ab /data/data ke generic probe se decide nahi hota.
 *     Har device par ASLI destination folder par test karke sahi mode (0..3) auto-select hota hai
 *     (Magisk / KernelSU / SuperSU, Android 11..14 sab par kaam karta hai).
 *  7. Paste command mein fallback add kiya: cat fail -> dd, cmp fail -> size check,
 *     chown/chmod fail fatal nahi (kuch devices par permission/SELinux differ karta hai).
 *
 * Firebase switch mein optional field: "fileName" (target file ka exact naam).
 * RootUtil.java same package mein zaroori hai.
 */
public class FloatingActivity extends Service {

    private static final String FB_GLOBAL   = "FIXAMODS_CONFIG/global";
    private static final String FB_SWITCHES = "FIXAMODS_CONFIG/switches";

    private static final String DEFAULT_DESTPATH =
            "/storage/emulated/0/Android/data/com.dts.freefireth/files/contentcache/Optional/android/gameassetbundles/";

    // START menu settings
    /** true = har baar logo kholne par START aayega. false = sirf pehli baar (jab tak service chal rahi hai). */
    private static final boolean ASK_START_EVERY_TIME = false;
    /** 0 se 100 tak ginti kitne milliseconds mein poori ho (kam = zyada fast). */
    private static final long COUNT_MS = 1500L;
    private static final int GATE_H = 130;  // START panel ki body height (dp)
    private static final int BODY_H = 296;  // pure menu ki body height (dp)

    // Optional built-in logo (base64). Khali chhoda hai: logo admin ke Logo URL se aata hai,
    // warna login ka cached logo, warna app icon.
    private static final String DEFAULT_LOGO_BASE64 = "";

    private volatile String currentLogoUrl = "";
    private volatile String zipDownloadLink = "";
    private TextView zipLinkText;
    private volatile String zipPassword = "", zipInternalName = "", zipOutputName = "";
    private String getIntentString(String key) {
        if ("mhx_zip_password".equals(key)) return zipPassword;
        if ("mhx_zip_internal".equals(key)) return zipInternalName;
        if ("mhx_zip_output".equals(key)) return zipOutputName;
        return "";
    }
    private static final String CHANNEL_ID = "CHEAT_mods_channel";
    private static final int    NOTIF_ID   = 1001;

    // Heavy kaam (download / root paste / delete) ek hi background thread par, ek ke baad ek.
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    // Menu band hone par focus na le, aur neeche wala app/game normal chale.
    private static final int FLAGS_COLLAPSED =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE |
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS |
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
    // Menu khula ho tab bhi FLAG_NOT_FOCUSABLE rakho (yehi lag/stuck ka main fix hai).
    private static final int FLAGS_OPEN =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE |
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL |
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;

    private WindowManager windowManager;
    private View floatingView;
    private WindowManager.LayoutParams params;

    private LinearLayout linear1, linear_info, linear_info_panel,
            linear_close, linear_minimize, switchContainer;
    private LinearLayout tabInfo, tabsRow;
    private TextView footerUser;
    private String activeCategory = "";
    private final java.util.List<String> catNames = new java.util.ArrayList<String>();
    private final Map<String, LinearLayout> catTabs = new java.util.LinkedHashMap<String, LinearLayout>();
    private FrameLayout icon;
    private TextView textview1, textview2, headerClose, noSwitchesText;
    private TextView info_user, info_expiry, info_status, info_android, info_device, info_shizuku;
    private TextView info_btn_icon, info_btn_label, info_btn_arrow;
    private ImageView imageview1;

    private static final String COLOR_RED       = "#8B5CF6";
    private static final String COLOR_RED_LIGHT = "#FFD36B";
    private static final String COLOR_BG_PANEL  = "#1A1A1A";

    private SharedPreferences KEY;
    private boolean infoVisible = false;

    private ObjectAnimator pulseAnimator;
    private String gDestPath = DEFAULT_DESTPATH;

    // START gate state
    private GradientDrawable panelBg;
    private LinearLayout gateBox, bodyWrap;
    private TextView gateStart, gateCount, gateHint;
    private FrameLayout gateBarTrack;
    private View gateBarFill;
    private int gateBarW;
    private ValueAnimator gateCounter, gateExpander;
    private boolean menuActive = false;
    private boolean panelOpen = false;
    private final List<Animator> gateAnims = new ArrayList<Animator>();
    private final Handler gateHandler = new Handler(Looper.getMainLooper());

    private final Map<String, SwitchConfig> switchConfigs = new java.util.LinkedHashMap<String, SwitchConfig>();
    private final Map<String, Switch> runtimeSwitches = new TreeMap<String, Switch>();
    // Preserve each switch state when Firebase refreshes rows or the user changes tabs.
    private final Map<String, Boolean> switchStates = new TreeMap<String, Boolean>();

    private DatabaseReference globalRef, switchesRef;
    private ValueEventListener globalListener, switchesListener;

    private final Queue<ToastItem> toastQueue = new LinkedList<ToastItem>();
    private boolean isToastShowing = false;
    private View currentToastView = null;

    private volatile String lastError = "";
    private volatile String lastTarget = "";
    private volatile String lastDispName = "";

    // DEVICE FIX: root mode ko fixed /data/data probe se nahi, ASLI destination folder par
    // test karke decide karte hain. Har device apna sahi mode (0..3) khud pick karega.
    private final Map<String, Integer> dirModeCache = new TreeMap<String, Integer>();
    private volatile int globalMode = -1;

    private static class ToastItem {
        String msg; String type;
        ToastItem(String msg, String type){ this.msg = msg; this.type = type; }
    }

    private static class SwitchConfig {
        String id = "";
        String label = "MOD";
        String category = "FILES";
        int catOrder = 0;
        String url = "";
        String updateMode = "FILE";
        String destPath = "";
        String fileName = "";
        // Optional exact text replacement mode configured from Firebase Admin Panel.
        String targetPath = "";
        String targetFileName = "";
        String searchCode = "";
        String replaceCode = "";
        boolean enabled = true;
        String originalUrl = "";
        int revertSecs = 0;
        // REDIRECT button: 1st tap closes + reopens redirectPkg, the button is then called redirectName, 2nd tap pastes the file
        boolean redirect = false;
        String redirectPkg = "";
        String redirectName = "";
        List<String> deleteFiles = new ArrayList<String>();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Started from the app's START button after every file was downloaded: no second START gate.
        if (intent != null && intent.getBooleanExtra("synced", false)) menuActive = true;
        if (intent != null) {
            zipDownloadLink = intent.getStringExtra("mhx_zip_link") == null ? "" : intent.getStringExtra("mhx_zip_link");
            zipPassword = intent.getStringExtra("mhx_zip_password") == null ? "" : intent.getStringExtra("mhx_zip_password");
            zipInternalName = intent.getStringExtra("mhx_zip_internal") == null ? "" : intent.getStringExtra("mhx_zip_internal");
            zipOutputName = intent.getStringExtra("mhx_zip_output") == null ? "" : intent.getStringExtra("mhx_zip_output");
            if (zipLinkText != null) zipLinkText.post(new Runnable() { @Override public void run() {
                zipLinkText.setText(zipDownloadLink.isEmpty() ? "Admin link not configured" : zipDownloadLink);
            }});
        }
        return super.onStartCommand(intent, flags, startId);
    }

    /* Admin "close after N seconds": the menu disappears at once, but the service stays alive until every
       running paste and every pending "Original" replace has finished, so nothing is ever cut in half. */
    private static final java.util.concurrent.atomic.AtomicInteger BUSY = new java.util.concurrent.atomic.AtomicInteger(0);
    private void hideAndFinish() {
        try { if (floatingView != null && windowManager != null) { windowManager.removeView(floatingView); floatingView = null; } }
        catch (Throwable ignored) {}
        sessionRunning = false;
        sessionHandler.removeCallbacksAndMessages(null);
        sessionHandler.postDelayed(new Runnable() {
            @Override public void run() {
                if (BUSY.get() <= 0 && REVERT_TASKS.isEmpty()) stopSelf();
                else sessionHandler.postDelayed(this, 1000L);
            }
        }, 1000L);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        clearRedirectStates();

        try { startAsForeground(); } catch (Throwable t) { t.printStackTrace(); }
        new Thread(new Runnable() {
            @Override public void run() {
                final boolean granted = isRootReady();
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override public void run() {
                        if (!granted) {
                            Toast.makeText(
                                    FloatingActivity.this,
                                    "\u26A0\uFE0FPLEASE GRANT ROOT PERMISSION\u26A0\uFE0F",
                                    Toast.LENGTH_LONG
                            ).show();
                            stopSelf();
                            return;
                        }
                        createFloatingMenuAfterRoot();
                    }
                });
            }
        }).start();
    }

    private void createFloatingMenuAfterRoot() {
        try {
            floatingView = buildFloatingLayout();
        } catch (Throwable t) {
            stopSelf();
            return;
        }

        int layout_parms = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layout_parms,
                FLAGS_COLLAPSED,
                PixelFormat.TRANSLUCENT);

        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 73;
        params.y = 64;

        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);

        try {
            windowManager.addView(floatingView, params);
        } catch (Throwable t) {
            stopSelf();
            return;
        }

        KEY = getSharedPreferences("FIXAMODS_LOGIN", MODE_PRIVATE);
        LegendNet.init(this);
        startSessionWatch();
        initializeViews();
        setupClickListeners();
        setupTouchListeners();
        loadUserInfo();
        loadDefaultLogo();
        startPulseAnimation();
        loadOnlineConfig();
        updateRootStatus(true);
    }

    /* ═══════════ DYNAMIC SWITCH BUILDING ═══════════ */
    private void rebuildSwitchRows() {
        injectRestoreCfg();
        rebuildCategoryTabs();
        renderRows();
    }

    /* One tab per admin-made category (order set in the admin page). */
    private void rebuildCategoryTabs() {
        if (tabsRow == null) return;
        java.util.List<SwitchConfig> list = new java.util.ArrayList<SwitchConfig>();
        for (SwitchConfig c : switchConfigs.values()) if (c != null && c.enabled) list.add(c);
        java.util.Collections.sort(list, new java.util.Comparator<SwitchConfig>() {
            @Override public int compare(SwitchConfig a, SwitchConfig b) { return a.catOrder - b.catOrder; }
        });
        catNames.clear();
        for (SwitchConfig c : list) if (!catNames.contains(c.category)) catNames.add(c.category);
        if (!catNames.contains(activeCategory)) activeCategory = catNames.isEmpty() ? "" : catNames.get(0);
        tabsRow.removeAllViews();
        catTabs.clear();
        for (final String name : catNames) {
            LinearLayout t = makeCatTab(name);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { selectCategory(name); }
            });
            tabsRow.addView(t);
            catTabs.put(name, t);
        }
        updateTabAppearance();
    }

    private LinearLayout makeCatTab(String label) {
        LinearLayout b = new LinearLayout(this);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(11), dp(4), dp(11), dp(4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(29));
        lp.leftMargin = dp(2);
        lp.rightMargin = dp(2);
        b.setLayoutParams(lp);
        TextView tv = makeText(label, 11, Color.WHITE, true);
        tv.setSingleLine(true);
        tv.setIncludeFontPadding(false);
        tv.setGravity(Gravity.CENTER);
        b.addView(tv, new LinearLayout.LayoutParams(-2, -1));
        return b;
    }

    private void renderRows() {
        if (switchContainer == null) return;

        switchContainer.removeAllViews();
        runtimeSwitches.clear();

        int visible = 0;

        for (Map.Entry<String, SwitchConfig> entry : switchConfigs.entrySet()) {
            SwitchConfig cfg = entry.getValue();
            if (cfg == null || !cfg.enabled) continue;
            if (!cfg.category.equals(activeCategory)) continue;

            try {
                View row = buildSwitchRow(cfg);
                if (row != null) {
                    switchContainer.addView(row);
                    visible++;
                }
            } catch (Throwable t) { t.printStackTrace(); }
        }

        if (noSwitchesText != null) {
            if (visible == 0) {
                noSwitchesText.setVisibility(View.VISIBLE);
                switchContainer.addView(noSwitchesText, new LinearLayout.LayoutParams(-1, dp(130)));
            } else {
                noSwitchesText.setVisibility(View.GONE);
            }
        }
    }

    /* ═══════════ RESTORE category (admin: START ও RESTORE সেটিং) ═══════════
       One category with ONE centred "OK" button: it closes the target app and puts every file changed since START back. */
    private static final String RESTORE_ID = "__restore__";
    private boolean restoring = false;

    private void injectRestoreCfg() {
        switchConfigs.remove(RESTORE_ID);
        try {
            org.json.JSONObject r = SecureStore.restoreCfg(LegendNet.cachedSync());
            if (r == null) return;
            SwitchConfig c = new SwitchConfig();
            c.id = RESTORE_ID;
            c.category = r.optString("category", "Restore");
            c.label = r.optString("label", "Restore");
            c.fileName = r.optString("button_text", "OK");        // button text
            c.redirectPkg = r.optString("target_app", "");        // app that is closed (redirect stays false)
            c.catOrder = 99999;
            c.enabled = true;
            switchConfigs.put(RESTORE_ID, c);
        } catch (Throwable ignored) { }
    }

    private View buildRestoreRow(final SwitchConfig cfg) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackground(gradDrawable(0xFF1A1040, 0xFF0E0922, 0xFF3B2A78, 18, 1, false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(168));
        lp.topMargin = dp(7);
        box.setLayoutParams(lp);
        TextView lbl = makeText(cfg.label.toUpperCase(), 14, 0xFFFFD36B, true);
        lbl.setGravity(Gravity.CENTER);
        box.addView(lbl, new LinearLayout.LayoutParams(-2, -2));
        TextView sub = makeText("Closes the app and restores all changed files", 10, 0xFFA095CF, false);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
        sl.topMargin = dp(4);
        box.addView(sub, sl);
        final String btn = cfg.fileName.isEmpty() ? "OK" : cfg.fileName;
        final TextView ok = makeText(btn, 18, Color.WHITE, true);
        ok.setGravity(Gravity.CENTER);
        ok.setLetterSpacing(0.2f);
        ok.setBackground(gradDrawable(0xFF7C3AED, 0xFFC026D3, 0xFFFFD36B, 28, 1, false));
        LinearLayout.LayoutParams ol = new LinearLayout.LayoutParams(dp(150), dp(54));
        ol.topMargin = dp(16);
        box.addView(ok, ol);
        ok.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { doRestoreAll(ok, cfg, btn); } });
        return box;
    }

    private void doRestoreAll(final TextView ok, final SwitchConfig cfg, final String btn) {
        if (restoring) return;
        restoring = true;
        ok.setText("…");
        ok.setAlpha(0.6f);
        BUSY.incrementAndGet();
        io.execute(new Runnable() {
            @Override public void run() {
                String res = "";
                try {
                    String pkg = cfg.redirectPkg == null ? "" : cfg.redirectPkg.trim();
                    if (pkg.matches("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")) RootUtil.forceStop(pkg);   // leave the target app first
                    res = SecureStore.restoreAll();                                                         // every file changed since START -> original
                    SecureStore.beginSession();                                                             // keep recording from now on
                } catch (Throwable t) { res = "error: " + t; }
                BUSY.decrementAndGet();
                final String r = res;
                new Handler(Looper.getMainLooper()).post(new Runnable() { @Override public void run() {
                    restoring = false;
                    ok.setText(btn);
                    ok.setAlpha(1f);
                    switchStates.clear();
                    clearRedirectStates();
                    if (r.startsWith("error")) toastError("Restore: " + r); else toastSuccess("Restored " + r + " file(s) ✔");
                    renderRows();
                } });
            }
        });
    }

    private View buildSwitchRow(final SwitchConfig cfg) {
        if (RESTORE_ID.equals(cfg.id)) return buildRestoreRow(cfg);
        if (cfg.redirect && cfg.redirectPkg != null && cfg.redirectPkg.length() > 0) return buildRedirectRow(cfg);
        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), 0, dp(10), 0);

        row.setBackground(premiumRowBg(false));

        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44));
        rowLp.topMargin = dp(7);
        row.setLayoutParams(rowLp);

        View accent = new View(this);
        accent.setBackground(gradDrawable(0xFFFFD36B, 0xFF8B5CF6, 0, 3, 0, true));
        LinearLayout.LayoutParams accLp = new LinearLayout.LayoutParams(dp(4), dp(22));
        accLp.leftMargin = dp(1);
        row.addView(accent, accLp);

        TextView tv = new TextView(this);
        tv.setText(cfg.label == null || cfg.label.isEmpty() ? "MOD" : cfg.label.toUpperCase());
        tv.setTextSize(13);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(Color.WHITE);
        LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tvLp.leftMargin = dp(11);
        tv.setLayoutParams(tvLp);
        row.addView(tv);

        final boolean initiallyChecked = Boolean.TRUE.equals(switchStates.get(cfg.id));
        final TextView stateLabel = makeText("", 10, 0xFFAAAAAA, true);
        stylePill(stateLabel, initiallyChecked, initiallyChecked ? "ON" : "OFF");
        LinearLayout.LayoutParams stateLp = new LinearLayout.LayoutParams(-2, -2);
        stateLp.rightMargin = dp(4);
        row.addView(stateLabel, stateLp);

        final Switch sw = new Switch(this);
        sw.setShowText(false);
        styleSwitch(sw);
        // Real Switch state controller hai; row tap par toggle hota hai.
        sw.setVisibility(View.GONE);
        row.addView(sw, new LinearLayout.LayoutParams(0, 0));
        Boolean rememberedState = switchStates.get(cfg.id);
        if (rememberedState != null && rememberedState.booleanValue()) row.setBackground(premiumRowBg(true));
        sw.setChecked(rememberedState != null && rememberedState.booleanValue());
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sw.setChecked(!sw.isChecked()); }
        });

        runtimeSwitches.put(cfg.id, sw);

        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean c) {
                switchStates.put(cfg.id, Boolean.valueOf(c));
                stylePill(stateLabel, c, c ? "ON" : "OFF");
                row.setBackground(premiumRowBg(c));
                cancelRevert(cfg.id);
                if (c) {
                    if ("CODE".equals(cfg.updateMode)) {
                        toast("Searching file for " + cfg.label + "...");
                        replaceCodeInTarget(cfg);
                    } else {
                        toast("FILE".equals(cfg.updateMode) ? "Downloading " + cfg.label + "..." : "Downloading + code patching " + cfg.label + "...");
                        downloadAndApply(cfg);
                    }
                } else {
                    if ("CODE".equals(cfg.updateMode) || "FILE_CODE".equals(cfg.updateMode)) {
                        toast(cfg.label + " update is one-time; original target is not auto-deleted");
                    } else if (cfg.originalUrl != null && cfg.originalUrl.length() > 0) {
                        toast("Restoring original " + cfg.label + "...");
                        restoreOriginal(cfg, true);
                    } else {
                        toast("Removing " + cfg.label + "...");
                        deleteFromDestination(cfg);
                    }
                }
            }
        });

        return row;
    }

    /* ═══════════ look of the rows ═══════════ */
    private GradientDrawable premiumRowBg(boolean on) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                on ? new int[]{0xFF4B2BA6, 0xFF1E1048, 0xFF14092F} : new int[]{0xFF22154F, 0xFF130B2C, 0xFF0B061C});
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(15));
        g.setStroke(dp(1), on ? 0xFFFFD36B : 0xFF4C3794);
        return g;
    }

    /** small capsule at the right of a row: ON (gold) / OFF (dim) / any text */
    private void stylePill(TextView t, boolean on, String text) {
        t.setText(text);
        t.setTextSize(10);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setTextColor(on ? 0xFF2A1A00 : 0xFFB9B0DA);
        t.setPadding(dp(10), dp(4), dp(10), dp(4));
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                on ? new int[]{0xFFFFD36B, 0xFFFFA43B} : new int[]{0x33FFFFFF, 0x1AFFFFFF});
        g.setCornerRadius(dp(20));
        if (!on) g.setStroke(dp(1), 0x33FFFFFF);
        t.setBackground(g);
    }

    /* ═══════════ REDIRECT BUTTON ═══════════
       tap 1 : the target app is closed completely and opened again; the button is now called redirectName
       tap 2 : the custom file is pasted at the admin path, the Original file follows after N seconds (admin);
               the button gets its first name back. Tap again = the same two steps again. */
    private static final String RD_PREF = "mhx_redirect";
    private final Handler rdHandler = new Handler(Looper.getMainLooper());
    private final Map<String, Integer> rdGen = new TreeMap<String, Integer>();

    private boolean rdArmed(String id) { return getSharedPreferences(RD_PREF, MODE_PRIVATE).getBoolean("armed_" + id, false); }
    private void rdSetArmed(String id, boolean v) { getSharedPreferences(RD_PREF, MODE_PRIVATE).edit().putBoolean("armed_" + id, v).apply(); }
    private void clearRedirectStates() { try { getSharedPreferences(RD_PREF, MODE_PRIVATE).edit().clear().apply(); } catch (Throwable ignored) { } }
    private int rdBump(String id) { Integer g = rdGen.get(id); int n = (g == null ? 0 : g.intValue()) + 1; rdGen.put(id, Integer.valueOf(n)); return n; }
    private boolean rdSame(String id, int gen) { Integer g = rdGen.get(id); return g != null && g.intValue() == gen; }

    private void rdPaint(SwitchConfig cfg, TextView tv, TextView pill, LinearLayout row, String busyText) {
        boolean armed = rdArmed(cfg.id);
        String name = (armed && cfg.redirectName != null && cfg.redirectName.length() > 0) ? cfg.redirectName : cfg.label;
        tv.setText((name == null || name.isEmpty() ? "MOD" : name).toUpperCase());
        if (busyText != null) stylePill(pill, true, busyText);
        else if (armed) stylePill(pill, true, "READY");
        else stylePill(pill, false, "TAP");
        row.setBackground(premiumRowBg(armed || busyText != null));
    }

    private View buildRedirectRow(final SwitchConfig cfg) {
        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), 0, dp(10), 0);
        row.setBackground(premiumRowBg(false));
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44));
        rowLp.topMargin = dp(7);
        row.setLayoutParams(rowLp);

        TextView icon = makeText("↻", 17, 0xFFFFD36B, true);
        icon.setGravity(Gravity.CENTER);
        row.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(26)));

        final TextView tv = new TextView(this);
        tv.setTextSize(13);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(Color.WHITE);
        tv.setSingleLine(true);
        LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tvLp.leftMargin = dp(9);
        row.addView(tv, tvLp);

        final TextView pill = makeText("", 10, 0xFFAAAAAA, true);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(-2, -2);
        pLp.rightMargin = dp(4);
        row.addView(pill, pLp);

        rdPaint(cfg, tv, pill, row, null);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onRedirectTap(cfg, tv, pill, row); }
        });
        return row;
    }

    private void onRedirectTap(final SwitchConfig cfg, final TextView tv, final TextView pill, final LinearLayout row) {
        final int gen = rdBump(cfg.id);
        if (!rdArmed(cfg.id)) {
            // ---- STEP 1: close the target app completely, open it again ----
            rdPaint(cfg, tv, pill, row, "RESTART…");
            toast("Restarting " + cfg.redirectPkg + "…");
            BUSY.incrementAndGet();
            io.execute(new Runnable() {
                @Override public void run() {
                    boolean ok = false;
                    String why = "";
                    try {
                        if (!isRootReady()) why = "Root permission required";
                        else {
                            RootUtil.forceStop(cfg.redirectPkg);
                            try { Thread.sleep(600); } catch (Throwable ignored) { }
                            RootUtil.Res r = RootUtil.su("monkey -p " + RootUtil.q(cfg.redirectPkg)
                                    + " -c android.intent.category.LAUNCHER 1", 25000L);
                            String o = r.out == null ? "" : r.out;
                            ok = !o.contains("No activities found") && !o.contains("monkey aborted") && !o.contains("not found");
                            if (!ok) why = "app not installed / cannot be opened: " + cfg.redirectPkg;
                        }
                    } catch (Throwable t) { why = String.valueOf(t.getMessage()); }
                    final boolean fOk = ok;
                    final String fWhy = why;
                    new Handler(Looper.getMainLooper()).post(new Runnable() {
                        @Override public void run() {
                            BUSY.decrementAndGet();
                            if (!rdSame(cfg.id, gen)) return;
                            if (fOk) {
                                rdSetArmed(cfg.id, true);
                                rdPaint(cfg, tv, pill, row, null);
                                toastSuccess("App restarted. Now tap: " + (cfg.redirectName.isEmpty() ? cfg.label : cfg.redirectName));
                            } else {
                                rdPaint(cfg, tv, pill, row, null);
                                toastError("Redirect failed: " + fWhy);
                            }
                        }
                    });
                }
            });
            return;
        }

        // ---- STEP 2: paste the custom file (Original follows after the admin seconds), name goes back ----
        rdSetArmed(cfg.id, false);
        cancelRevert(cfg.id);
        final boolean hasOrig = cfg.originalUrl != null && cfg.originalUrl.length() > 0;
        final int secs = hasOrig ? (cfg.revertSecs > 0 ? cfg.revertSecs : 15) : 0;
        toast("Applying " + cfg.label + "...");
        downloadAndApply(cfg);
        rdPaint(cfg, tv, pill, row, secs > 0 ? "ON " + secs + "s" : "ON");
        tv.setText((cfg.label == null || cfg.label.isEmpty() ? "MOD" : cfg.label).toUpperCase());
        final int[] left = {secs};
        final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!rdSame(cfg.id, gen)) return;
                if (secs > 0 && --left[0] > 0) {
                    stylePill(pill, true, "ON " + left[0] + "s");
                    rdHandler.postDelayed(this, 1000);
                } else {
                    rdPaint(cfg, tv, pill, row, null);
                }
            }
        };
        rdHandler.postDelayed(tick, secs > 0 ? 1000 : 2500);
    }

    private void styleSwitch(Switch sw) {
        if (sw == null) return;

        GradientDrawable trackOn = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xFF8B5CF6, 0xFFC026D3});
        trackOn.setShape(GradientDrawable.RECTANGLE);
        trackOn.setCornerRadius(dp(14));

        GradientDrawable trackOff = new GradientDrawable();
        trackOff.setShape(GradientDrawable.RECTANGLE);
        trackOff.setColor(Color.parseColor("#2A2A2A"));
        trackOff.setCornerRadius(dp(14));

        android.graphics.drawable.StateListDrawable track =
                new android.graphics.drawable.StateListDrawable();
        track.addState(new int[]{android.R.attr.state_checked}, trackOn);
        track.addState(new int[]{}, trackOff);

        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setColor(Color.parseColor("#FFFFFF"));
        thumb.setStroke(dp(1), Color.parseColor(COLOR_RED_LIGHT));
        thumb.setSize(dp(22), dp(22));

        sw.setTrackDrawable(track);
        sw.setThumbDrawable(thumb);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try { sw.setThumbTintList(ColorStateList.valueOf(Color.WHITE)); }
            catch (Exception ignored) {}
        }
    }

    /* Logo: built-in base64 -> login ka cached logo -> app icon */
    private void loadDefaultLogo() {
        try {
            Bitmap bmp = null;
            if (DEFAULT_LOGO_BASE64.length() > 0) {
                try {
                    byte[] data = Base64.decode(DEFAULT_LOGO_BASE64, Base64.DEFAULT);
                    bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
                } catch (Throwable ignored) {}
            }
            if (bmp == null) {
                try {
                    File lf = new File(getCacheDir(), "login_logo.png");
                    if (lf.exists()) bmp = BitmapFactory.decodeFile(lf.getAbsolutePath());
                } catch (Throwable ignored) {}
            }
            if (bmp == null) {
                try {
                    Drawable d = getPackageManager().getApplicationIcon(getApplicationInfo());
                    Bitmap b = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888);
                    Canvas c = new Canvas(b);
                    d.setBounds(0, 0, 192, 192);
                    d.draw(c);
                    bmp = b;
                } catch (Throwable ignored) {}
            }
            applyLogoBitmap(bmp);
        } catch (Throwable t) { t.printStackTrace(); }
    }

    private void applyLogoBitmap(final Bitmap bmp) {
        if (bmp == null) return;
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() {
                try {
                    if (imageview1 != null) imageview1.setImageBitmap(bmp);
                    if (icon != null && icon.getTag() instanceof ImageView) {
                        ((ImageView) icon.getTag()).setImageBitmap(bmp);
                    }
                } catch (Throwable ignored) {}
            }
        });
    }

    private void loadLogoFromUrl(final String rawUrl) {
        final String urlValue = rawUrl == null ? "" : rawUrl.trim();
        currentLogoUrl = urlValue;
        if (urlValue.length() == 0) {
            loadDefaultLogo();
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                HttpURLConnection connection = null;
                InputStream input = null;
                try {
                    URL url = new URL(urlValue);
                    connection = (HttpURLConnection) url.openConnection();
                    connection.setConnectTimeout(10000);
                    connection.setReadTimeout(15000);
                    connection.setInstanceFollowRedirects(true);
                    connection.setRequestProperty("User-Agent", "LEGEND-M1-Logo/1.0");
                    connection.connect();
                    if (connection.getResponseCode() < 200 || connection.getResponseCode() >= 300) {
                        throw new Exception("HTTP " + connection.getResponseCode());
                    }
                    input = connection.getInputStream();
                    Bitmap bmp = BitmapFactory.decodeStream(input);
                    if (bmp != null && urlValue.equals(currentLogoUrl)) applyLogoBitmap(bmp);
                    else if (bmp == null) throw new Exception("URL did not return a supported image");
                } catch (Throwable t) {
                    // Keep the default logo if the URL is invalid or unreachable.
                    if (urlValue.equals(currentLogoUrl)) loadDefaultLogo();
                } finally {
                    try { if (input != null) input.close(); } catch (Throwable ignored) {}
                    if (connection != null) connection.disconnect();
                }
            }
        }).start();
    }

    /* ═══════════ CONFIG LOADER ═══════════ */
    private void loadOnlineConfig() {
        try {
            globalRef = FirebaseDatabase.getInstance().getReference(FB_GLOBAL);
            switchesRef = FirebaseDatabase.getInstance().getReference(FB_SWITCHES);

            globalListener = new ValueEventListener() {
                @Override public void onDataChange(@NonNull DataSnapshot snap) {
                    try {
                        gDestPath = safeStr(snap.child("destPath").getValue(), DEFAULT_DESTPATH);
                        String logoUrl = safeStr(snap.child("logoUrl").getValue(), "");
                        if (!logoUrl.equals(currentLogoUrl)) loadLogoFromUrl(logoUrl);
                        String an = safeStr(snap.child("appName").getValue(), "M H X PANEL");
                        String sub = "MOD MENU";
                        if (textview1 != null) textview1.setText(an);
                        if (textview2 != null) textview2.setText(sub);
                    } catch (Throwable t) { t.printStackTrace(); }
                }
                @Override public void onCancelled(@NonNull DatabaseError e) {}
            };
            globalRef.addValueEventListener(globalListener);

            switchesListener = new ValueEventListener() {
                @Override public void onDataChange(@NonNull DataSnapshot snapshot) {
                    try {
                        switchConfigs.clear();

                        for (DataSnapshot swSnap : snapshot.getChildren()) {
                            String id = swSnap.getKey();
                            if (id == null) continue;

                            SwitchConfig cfg = new SwitchConfig();
                            cfg.id = id;
                            cfg.label = safeStr(swSnap.child("label").getValue(), "MOD");
                            cfg.category = safeStr(swSnap.child("category").getValue(), "FILES").trim();
                            if (cfg.category.isEmpty()) cfg.category = "FILES";
                            try { cfg.catOrder = (int) Double.parseDouble(safeStr(swSnap.child("catOrder").getValue(), "0")); } catch (Throwable ignored) { cfg.catOrder = 0; }
                            cfg.url   = safeStr(swSnap.child("url").getValue(), "");
                            cfg.updateMode = safeStr(swSnap.child("updateMode").getValue(), "FILE").trim().toUpperCase(java.util.Locale.US);
                            if (!"CODE".equals(cfg.updateMode) && !"FILE_CODE".equals(cfg.updateMode) && !"FILE+CODE".equals(cfg.updateMode)) cfg.updateMode = "FILE";
                            if ("FILE+CODE".equals(cfg.updateMode)) cfg.updateMode = "FILE_CODE";
                            cfg.destPath = safeStr(swSnap.child("destPath").getValue(), "");
                            cfg.fileName = safeStr(swSnap.child("fileName").getValue(), "");
                            // Admin Panel compatibility:
                            // Path ID / Target Path may be saved under any of these keys.
                            cfg.targetPath = safeStr(swSnap.child("pathId").getValue(),
                                    safeStr(swSnap.child("pathID").getValue(),
                                    safeStr(swSnap.child("path_id").getValue(),
                                    safeStr(swSnap.child("targetPath").getValue(),
                                    safeStr(swSnap.child("folderId").getValue(),
                                    safeStr(swSnap.child("path").getValue(), ""))))));

                            // The exact target file is resolved by its file name, not by searching
                            // every file in the folder.
                            cfg.targetFileName = safeStr(swSnap.child("targetFileName").getValue(),
                                    safeStr(swSnap.child("fileName").getValue(),
                                    safeStr(swSnap.child("name").getValue(), "")));

                            // Keep code whitespace/newlines intact for exact matching.
                            cfg.searchCode = rawStr(swSnap.child("searchCode").getValue());
                            if (cfg.searchCode.isEmpty()) cfg.searchCode = rawStr(swSnap.child("findCode").getValue());
                            if (cfg.searchCode.isEmpty()) cfg.searchCode = rawStr(swSnap.child("find_code").getValue());
                            cfg.replaceCode = rawStr(swSnap.child("replaceCode").getValue());
                            if (cfg.replaceCode.isEmpty()) cfg.replaceCode = rawStr(swSnap.child("replacementCode").getValue());

                            Object en = swSnap.child("enabled").getValue();
                            cfg.enabled = en == null || Boolean.parseBoolean(String.valueOf(en));
                            cfg.originalUrl = safeStr(swSnap.child("originalUrl").getValue(), "").trim();
                            try { cfg.revertSecs = (int) Double.parseDouble(safeStr(swSnap.child("revertSeconds").getValue(), "0")); } catch (Throwable ignored) { cfg.revertSecs = 0; }
                            cfg.redirect = "true".equalsIgnoreCase(safeStr(swSnap.child("redirect").getValue(), "false"));
                            cfg.redirectPkg = safeStr(swSnap.child("redirectPkg").getValue(), "").trim();
                            cfg.redirectName = safeStr(swSnap.child("redirectName").getValue(), "").trim();

                            DataSnapshot delSnap = swSnap.child("deleteFiles");
                            if (delSnap.exists()) {
                                for (DataSnapshot d : delSnap.getChildren()) {
                                    String fn = safeStr(d.getValue(), "");
                                    if (!fn.isEmpty()) cfg.deleteFiles.add(fn);
                                }
                            }

                            switchConfigs.put(id, cfg);
                        }

                        new Handler(Looper.getMainLooper()).post(new Runnable() {
                            @Override public void run() { rebuildSwitchRows(); }
                        });

                    } catch (Throwable t) { t.printStackTrace(); }
                }
                @Override public void onCancelled(@NonNull DatabaseError error) {}
            };
            switchesRef.addValueEventListener(switchesListener);

        } catch (Throwable t) { t.printStackTrace(); }
    }

    private String safeStr(Object v, String def) {
        if (v == null) return def;
        String s = String.valueOf(v).trim();
        if (s.equals("null") || s.isEmpty()) return def;
        return s;
    }

    // Preserve every space/newline in code fields; exact search depends on it.
    private String rawStr(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    /* ═══════════ FOREGROUND ═══════════ */
    private void startAsForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "M H X PANEL", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Floating menu running");
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }

        Notification notification = null;
        try {
            notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                    .setContentTitle("M H X PANEL")
                    .setContentText("Floating menu is active")
                    .setSmallIcon(android.R.drawable.ic_menu_manage)
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .setOngoing(true)
                    .setColor(Color.parseColor(COLOR_RED))
                    .build();
        } catch (Throwable t) {
            Notification.Builder nb = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(this, CHANNEL_ID)
                    : new Notification.Builder(this);
            nb.setContentTitle("M H X PANEL")
              .setContentText("Floating menu is active")
              .setSmallIcon(android.R.drawable.ic_menu_manage)
              .setOngoing(true);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
                notification = nb.build();
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, notification, 0x40000000);
            } else {
                startForeground(NOTIF_ID, notification);
            }
        } catch (Throwable t) {
            try { startForeground(NOTIF_ID, notification); } catch (Throwable ignored) {}
        }
    }

    /* ═══════════ ROOT ACCESS ═══════════ */
    private void checkAndRequestRoot() {
        io.execute(new Runnable() {
            @Override public void run() {
                final boolean ready = isRootReady();
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override public void run() {
                        if (ready) toastSuccess("Root access granted");
                        else toastError("Root access unavailable or denied");
                        updateRootStatus(ready);
                    }
                });
            }
        });
    }

    private boolean isRootReady() {
        try { if (RootUtil.hasRoot()) return true; } catch (Throwable ignored) {}
        return sh("id", 20000L).out.contains("uid=0");
    }

    private void updateRootStatus(boolean ready) {
        if (info_shizuku != null) {
            info_shizuku.setText(ready ? "Root: Granted" : "Root: Not Granted");
            info_shizuku.setTextColor(ready ? 0xFF4CAF50 : 0xFFFF9800);
        }
    }

    /* ═══════════ INIT VIEWS ═══════════ */
    private void initializeViews() {
        linear1.setVisibility(View.GONE);
        linear_info_panel.setVisibility(View.GONE);
        icon.setVisibility(View.VISIBLE);
        if (noSwitchesText != null) noSwitchesText.setVisibility(View.GONE);
        updateTabAppearance();
    }

    private GradientDrawable panelDrawable(int fill, int stroke, int radiusDp, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(dp(strokeDp), stroke);
        return d;
    }

    /** Premium look: soft two-colour gradient + thin glowing border. */
    private GradientDrawable gradDrawable(int c1, int c2, int stroke, int radiusDp, int strokeDp, boolean vertical) {
        GradientDrawable d = new GradientDrawable(vertical ? GradientDrawable.Orientation.TOP_BOTTOM : GradientDrawable.Orientation.LEFT_RIGHT, new int[]{c1, c2});
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) d.setStroke(dp(strokeDp), stroke);
        return d;
    }

    private TextView makeText(String value, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setTypeface(Typeface.DEFAULT, bold ? Typeface.BOLD : Typeface.NORMAL);
        return t;
    }

    private LinearLayout makeTab(String label, int weight) {
        LinearLayout b = new LinearLayout(this);
        b.setGravity(Gravity.CENTER);
        b.setOrientation(LinearLayout.HORIZONTAL);
        b.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(29), weight);
        lp.leftMargin = dp(2);
        lp.rightMargin = dp(2);
        b.setLayoutParams(lp);
        TextView tabLabel = makeText(label, 11, Color.WHITE, true);
        tabLabel.setSingleLine(true);
        tabLabel.setIncludeFontPadding(false);
        tabLabel.setGravity(Gravity.CENTER);
        b.addView(tabLabel, new LinearLayout.LayoutParams(-1, -1));
        return b;
    }

    /** Floating panel with a slowly turning light around its edge, a soft glow and a top shine. */
    private class GlowPanel extends LinearLayout {
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rect = new android.graphics.RectF();
        private final android.graphics.Matrix mx = new android.graphics.Matrix();
        private android.graphics.SweepGradient sweep;
        private android.graphics.LinearGradient top;
        private float spin = 0f;
        private ValueAnimator spinner;

        GlowPanel(android.content.Context c) {
            super(c);
            setWillNotDraw(false);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(2));
            glowP.setStyle(Paint.Style.STROKE);
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            float in = dp(3);
            rect.set(in, in, w - in, h - in);
            sweep = new android.graphics.SweepGradient(w / 2f, h / 2f,
                    new int[]{0xFF8B5CF6, 0x118B5CF6, 0xFFFFD36B, 0x11FFD36B, 0xFFD946EF, 0x11D946EF, 0xFF8B5CF6}, null);
            top = new android.graphics.LinearGradient(0, 0, 0, Math.max(1, Math.min(h, dp(80))), 0x30FFFFFF, 0x00FFFFFF,
                    android.graphics.Shader.TileMode.CLAMP);
        }

        @Override protected void onDraw(Canvas cv) {
            super.onDraw(cv);
            if (sweep == null) return;
            float rad = dp(22);
            shine.setShader(top);
            cv.drawRoundRect(rect, rad, rad, shine);
            mx.setRotate(spin, getWidth() / 2f, getHeight() / 2f);
            sweep.setLocalMatrix(mx);
            glowP.setShader(sweep);
            for (int i = 2; i >= 1; i--) {
                glowP.setStrokeWidth(dp(2 + i * 3));
                glowP.setAlpha(40 / i);
                cv.drawRoundRect(rect, rad, rad, glowP);
            }
            stroke.setShader(sweep);
            cv.drawRoundRect(rect, rad, rad, stroke);
        }

        @Override public void onVisibilityAggregated(boolean v) {
            super.onVisibilityAggregated(v);
            if (v && isAttachedToWindow()) startSpin(); else stopSpin();
        }

        @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); if (isShown()) startSpin(); }
        @Override protected void onDetachedFromWindow() { stopSpin(); super.onDetachedFromWindow(); }

        private void startSpin() {
            if (spinner != null) return;
            spinner = ValueAnimator.ofFloat(0f, 360f);
            spinner.setDuration(7000);
            spinner.setRepeatCount(ValueAnimator.INFINITE);
            spinner.setInterpolator(new android.view.animation.LinearInterpolator());
            spinner.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) { spin = (Float) a.getAnimatedValue(); invalidate(); }
            });
            spinner.start();
        }

        private void stopSpin() { if (spinner != null) { spinner.cancel(); spinner = null; } }
    }

    // Lightweight vector-drawn minus and close symbols; no font-glyph substitutions.
    private class HeaderGlyphView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean eye;

        HeaderGlyphView(boolean drawEye) {
            super(FloatingActivity.this);
            eye = drawEye;
            paint.setColor(0xFFC4B5FD);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.8f * getResources().getDisplayMetrics().density);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float s = getResources().getDisplayMetrics().density;
            if (eye) {                                       // "−" minimise
                paint.setStrokeWidth(2.4f * s);
                canvas.drawLine(cx - 8*s, cy, cx + 8*s, cy, paint);
                paint.setStrokeWidth(1.8f * s);
            } else {
                canvas.drawLine(cx - 7*s, cy - 7*s, cx + 7*s, cy + 7*s, paint);
                canvas.drawLine(cx + 7*s, cy - 7*s, cx - 7*s, cy + 7*s, paint);
            }
        }
    }

    private View buildFloatingLayout() {
        FrameLayout root = new FrameLayout(this);
        root.setClipChildren(false);
        root.setClipToPadding(false);

        linear1 = new GlowPanel(this);
        linear1.setOrientation(LinearLayout.VERTICAL);
        linear1.setPadding(dp(11), dp(9), dp(9), dp(7));
        panelBg = gradDrawable(0xFF150C33, 0xFF06030D, 0xFF8B5CF6, 24, 2, true);
        linear1.setBackground(panelBg);
        // Responsive floating panel width: wider for readable titles, but never full-screen.
        int availablePanelWidth = getResources().getDisplayMetrics().widthPixels - dp(28);
        int panelWidth = Math.min(dp(368), Math.max(dp(1), availablePanelWidth));
        FrameLayout.LayoutParams panelLp = new FrameLayout.LayoutParams(panelWidth, -2, Gravity.TOP | Gravity.LEFT);
        linear1.setLayoutParams(panelLp);
        root.addView(linear1);

        // Header: title at left, eye/minimize and X/close circles at right.
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(5), dp(1), dp(1), dp(5));
        linear1.addView(header, new LinearLayout.LayoutParams(-1, dp(48)));

        imageview1 = new ImageView(this);
        imageview1.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable headerLogoBg = new GradientDrawable();
        headerLogoBg.setColor(0xFF07040F);
        headerLogoBg.setCornerRadius(dp(18));
        headerLogoBg.setStroke(dp(1), 0xFF8B5CF6);
        imageview1.setBackground(headerLogoBg);
        imageview1.setClipToOutline(true);
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        logoLp.rightMargin = dp(7);
        header.addView(imageview1, logoLp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, -1, 1f));
        textview1 = makeText("M H X PANEL", 17, Color.WHITE, true);
        textview1.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC));
        // Keep custom/long floating titles readable without expanding beyond the screen.
        textview1.setSingleLine(true);
        textview1.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        textview1.setMarqueeRepeatLimit(-1);
        textview1.setSelected(true);
        titleCol.addView(textview1);
        textview1.post(new Runnable() { @Override public void run() {
            try {
                float tw = textview1.getWidth() > 0 ? textview1.getWidth() : dp(170);
                textview1.getPaint().setShader(new android.graphics.LinearGradient(0, 0, tw, 0,
                        new int[]{0xFFFFFFFF, 0xFFC4B5FD, 0xFFFFD36B}, null, android.graphics.Shader.TileMode.CLAMP));
                textview1.invalidate();
            } catch (Throwable ignored) { }
        } });
        textview2 = makeText("MOD MENU", 10, 0xFFFFD36B, true);
        textview2.setPadding(dp(15), 0, 0, 0);
        textview2.setLetterSpacing(0.3f);
        titleCol.addView(textview2);

        linear_minimize = new LinearLayout(this);
        linear_minimize.setGravity(Gravity.CENTER);
        linear_minimize.setBackground(gradDrawable(0x448B5CF6, 0x1AFFD36B, 0xFFA78BFA, 32, 1, false));
        HeaderGlyphView eyeGlyph = new HeaderGlyphView(true);
        linear_minimize.addView(eyeGlyph, new LinearLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams eyeLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        eyeLp.rightMargin = dp(16);                  // clear gap, so minimise and cancel are never hit by mistake
        header.addView(linear_minimize, eyeLp);

        linear_close = new LinearLayout(this);
        linear_close.setGravity(Gravity.CENTER);
        linear_close.setBackground(gradDrawable(0x44FF2D7A, 0x1AFFB23E, 0xFFFF6A9A, 32, 1, false));
        HeaderGlyphView closeGlyph = new HeaderGlyphView(false);
        linear_close.addView(closeGlyph, new LinearLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        closeLp.rightMargin = dp(2);
        header.addView(linear_close, closeLp);
        headerClose = null;

        // Admin-configured download link + file picker shortcut.
        LinearLayout fileCard = new LinearLayout(this);
        fileCard.setOrientation(LinearLayout.VERTICAL);
        fileCard.setPadding(dp(10), dp(8), dp(10), dp(8));
        fileCard.setBackground(gradDrawable(0x332C1A55, 0x22140A2B, 0xFF6D4CC4, 14, 1, false));
        TextView fileTitle = makeText("REQUIRED FILE", 10, 0xFFFFD36B, true);
        fileCard.addView(fileTitle);
        zipLinkText = makeText(zipDownloadLink.isEmpty() ? "Admin link not configured" : zipDownloadLink, 11, Color.WHITE, false);
        zipLinkText.setMaxLines(2);
        zipLinkText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        zipLinkText.setPadding(0, dp(4), 0, dp(6));
        fileCard.addView(zipLinkText);
        LinearLayout fileActions = new LinearLayout(this);
        fileActions.setGravity(Gravity.CENTER_VERTICAL);
        TextView copyLink = makeText("COPY LINK", 10, Color.WHITE, true);
        copyLink.setGravity(Gravity.CENTER);
        copyLink.setPadding(dp(12), dp(8), dp(12), dp(8));
        copyLink.setBackground(gradDrawable(0xFF5734A0, 0xFF39216E, 0xFF9B7BEA, 10, 1, false));
        fileActions.addView(copyLink, new LinearLayout.LayoutParams(0, dp(36), 1f));
        TextView chooseFile = makeText("UPLOAD FILE", 10, Color.WHITE, true);
        chooseFile.setGravity(Gravity.CENTER);
        chooseFile.setPadding(dp(12), dp(8), dp(12), dp(8));
        chooseFile.setBackground(gradDrawable(0xFF8B5CF6, 0xFFC026D3, 0xFFD8B4FE, 10, 1, false));
        LinearLayout.LayoutParams chooseLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        chooseLp.leftMargin = dp(8);
        fileActions.addView(chooseFile, chooseLp);
        fileCard.addView(fileActions);
        copyLink.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (zipDownloadLink == null || zipDownloadLink.trim().isEmpty()) {
                    Toast.makeText(FloatingActivity.this, "Download link not configured", Toast.LENGTH_SHORT).show();
                    return;
                }
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("MHX download link", zipDownloadLink));
                Toast.makeText(FloatingActivity.this, "Link copied", Toast.LENGTH_SHORT).show();
            }
        });
        chooseFile.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent pick = new Intent(FloatingActivity.this, HomeActivity.class);
                pick.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                pick.putExtra("mhx_pick_file", true);
                pick.putExtra("mhx_zip_link", zipDownloadLink);
                pick.putExtra("mhx_zip_password", getIntentString("mhx_zip_password"));
                pick.putExtra("mhx_zip_internal", getIntentString("mhx_zip_internal"));
                pick.putExtra("mhx_zip_output", getIntentString("mhx_zip_output"));
                startActivity(pick);
            }
        });
        LinearLayout.LayoutParams fileCardLp = new LinearLayout.LayoutParams(-1, -2);
        fileCardLp.bottomMargin = dp(8);
        linear1.addView(fileCard, fileCardLp);

        // START menu (shown first) + the real menu body (hidden until START is done)
        buildGate();
        bodyWrap = new LinearLayout(this);
        bodyWrap.setOrientation(LinearLayout.VERTICAL);
        linear1.addView(bodyWrap, new LinearLayout.LayoutParams(-1, -2));

        // Tabs: one per admin-made category (scrolls sideways) + a fixed INFO tab.
        LinearLayout tabs = new LinearLayout(this);
        tabs.setGravity(Gravity.CENTER);
        tabs.setPadding(0, dp(1), 0, dp(6));
        bodyWrap.addView(tabs, new LinearLayout.LayoutParams(-1, dp(38)));
        android.widget.HorizontalScrollView tabScroll = new android.widget.HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        tabsRow = new LinearLayout(this);
        tabsRow.setGravity(Gravity.CENTER_VERTICAL);
        tabScroll.addView(tabsRow, new FrameLayout.LayoutParams(-2, -1));
        tabs.addView(tabScroll, new LinearLayout.LayoutParams(0, -1, 1f));
        tabInfo = makeTab("INFO", 1);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(dp(58), dp(29));
        infoLp.leftMargin = dp(4);
        infoLp.rightMargin = dp(2);
        tabInfo.setLayoutParams(infoLp);
        tabs.addView(tabInfo);

        FrameLayout contentFrame = new FrameLayout(this);
        contentFrame.setBackground(gradDrawable(0xFF0F0A24, 0xFF08051A, 0xFF3B2A78, 16, 1, true));
        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(-1, dp(185));
        contentLp.topMargin = dp(1);
        bodyWrap.addView(contentFrame, contentLp);

        switchContainer = new LinearLayout(this);
        switchContainer.setOrientation(LinearLayout.VERTICAL);
        switchContainer.setPadding(dp(7), dp(3), dp(7), dp(5));
        android.widget.ScrollView switchScroll = new android.widget.ScrollView(this);
        switchScroll.setFillViewport(true);
        switchScroll.setVerticalScrollBarEnabled(false);
        switchScroll.addView(switchContainer, new FrameLayout.LayoutParams(-1, -2));
        contentFrame.addView(switchScroll, new FrameLayout.LayoutParams(-1, -1));
        noSwitchesText = makeText("NO SWITCHES AVAILABLE", 11, 0xFF999999, true);
        noSwitchesText.setGravity(Gravity.CENTER);
        switchContainer.addView(noSwitchesText, new LinearLayout.LayoutParams(-1, dp(130)));

        linear_info_panel = new LinearLayout(this);
        linear_info_panel.setOrientation(LinearLayout.VERTICAL);
        linear_info_panel.setPadding(dp(10), dp(8), dp(10), dp(8));
        contentFrame.addView(linear_info_panel, new FrameLayout.LayoutParams(-1, -1));
        info_user = makeText("User: --", 12, Color.WHITE, true);
        info_expiry = makeText("Expiry: --", 12, Color.WHITE, false);
        info_status = makeText("Status: Active", 12, Color.WHITE, false);
        info_android = makeText("Android: --", 12, Color.WHITE, false);
        info_device = makeText("Device: --", 12, Color.WHITE, false);
        info_shizuku = makeText("Root: Checking...", 12, 0xFFFFB74D, false);
        linear_info_panel.addView(info_user);
        linear_info_panel.addView(info_expiry);
        linear_info_panel.addView(info_status);
        linear_info_panel.addView(info_android);
        linear_info_panel.addView(info_device);
        linear_info_panel.addView(info_shizuku);

        TextView working = makeText("100% WORKING", 11, 0xFFFFD36B, true);
        working.setGravity(Gravity.CENTER);
        working.setTypeface(Typeface.create("sans-serif", Typeface.BOLD_ITALIC));
        working.setBackground(panelDrawable(Color.TRANSPARENT, 0xFF3B2A78, 18, 1));
        LinearLayout.LayoutParams workLp = new LinearLayout.LayoutParams(-1, dp(25));
        workLp.setMargins(dp(24), dp(6), dp(24), dp(2));
        bodyWrap.addView(working, workLp);

        LinearLayout footer = new LinearLayout(this);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        bodyWrap.addView(footer, new LinearLayout.LayoutParams(-1, dp(25)));
        footerUser = makeText("User : --", 10, 0xFFFFD36B, true);
        footer.addView(footerUser, new LinearLayout.LayoutParams(0, -1, 1f));

        icon = new FrameLayout(this);
        icon.setBackground(panelDrawable(0xFF07040F, 0xFF8B5CF6, 40, 2));
        ImageView floatingLogo = new ImageView(this);
        floatingLogo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        floatingLogo.setBackground(panelDrawable(0xFF07040F, 0xFF8B5CF6, 40, 2));
        floatingLogo.setClipToOutline(true);
        icon.addView(floatingLogo, new FrameLayout.LayoutParams(-1, -1));
        icon.setTag(floatingLogo);
        root.addView(icon, new FrameLayout.LayoutParams(dp(54), dp(54), Gravity.TOP | Gravity.LEFT));

        tabInfo.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                infoVisible = !infoVisible;
                if (infoVisible) { loadUserInfo(); animateInfoPanel(true); checkAndRequestRoot(); }
                else animateInfoPanel(false);
                updateTabAppearance();
            }
        });
        updateTabAppearance();
        showGate(); // first state: empty panel + START
        return root;
    }

    private void selectCategory(String category) {
        activeCategory = category;
        infoVisible = false;
        linear_info_panel.setVisibility(View.GONE);
        switchContainer.setVisibility(View.VISIBLE);
        updateTabAppearance();
        renderRows();
    }

    private void updateTabAppearance() {
        if (tabInfo == null) return;
        for (Map.Entry<String, LinearLayout> e : catTabs.entrySet()) {
            boolean on = e.getKey().equals(activeCategory) && !infoVisible;
            e.getValue().setBackground(on ? gradDrawable(0xFF8B5CF6, 0xFFC026D3, 0xFFFFD36B, 14, 1, false)
                    : gradDrawable(0xFF160E33, 0xFF0D0820, 0xFF3B2A78, 14, 1, false));
        }
        tabInfo.setBackground(infoVisible ? gradDrawable(0xFF8B5CF6, 0xFFC026D3, 0xFFFFD36B, 14, 1, false)
                : gradDrawable(0xFF160E33, 0xFF0D0820, 0xFF3B2A78, 14, 1, false));
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    /* ═══════════ START MENU (gate) ═══════════ */

    private void buildGate() {
        gateBarW = dp(168);

        gateBox = new LinearLayout(this);
        gateBox.setOrientation(LinearLayout.VERTICAL);
        gateBox.setGravity(Gravity.CENTER);
        gateBox.setBackground(gradDrawable(0xFF0F0A24, 0xFF08051A, 0xFF3B2A78, 16, 1, true));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-1, dp(GATE_H));
        glp.topMargin = dp(1);
        linear1.addView(gateBox, glp);

        gateStart = makeText("START", 17, Color.WHITE, true);
        gateStart.setGravity(Gravity.CENTER);
        gateStart.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) gateStart.setLetterSpacing(0.12f);
        gateStart.setBackground(gradDrawable(0xFF7C3AED, 0xFFC026D3, 0xFFFFD36B, 24, 1, false));
        gateBox.addView(gateStart, new LinearLayout.LayoutParams(dp(150), dp(46)));
        gateStart.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onGateStartTapped(); }
        });

        gateCount = makeText("0%", 36, 0xFFFFD36B, true);
        gateCount.setGravity(Gravity.CENTER);
        gateCount.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC));
        gateBox.addView(gateCount, new LinearLayout.LayoutParams(-2, -2));

        gateBarTrack = new FrameLayout(this);
        gateBarTrack.setBackground(panelDrawable(0xFF140C2E, 0xFF3B2A78, 5, 1));
        gateBarTrack.setPadding(dp(1), dp(1), dp(1), dp(1));
        gateBarFill = new View(this);
        gateBarFill.setBackground(gradDrawable(0xFF8B5CF6, 0xFFFFD36B, 0xFFFFD36B, 4, 0, false));
        gateBarTrack.addView(gateBarFill, new FrameLayout.LayoutParams(0, -1));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(gateBarW + dp(2), dp(10));
        barLp.topMargin = dp(8);
        gateBox.addView(gateBarTrack, barLp);

        gateHint = makeText("LOADING...", 10, 0xFFA095CF, true);
        gateHint.setGravity(Gravity.CENTER);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) gateHint.setLetterSpacing(0.15f);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(-2, -2);
        hintLp.topMargin = dp(10);
        gateBox.addView(gateHint, hintLp);
    }

    private void onGateStartTapped() {
        if (gateCounter != null && gateCounter.isRunning()) return;
        gateStart.setClickable(false);
        gateStart.animate().cancel();
        gateStart.animate().alpha(0f).scaleX(0.8f).scaleY(0.8f).setDuration(160)
                .withEndAction(new Runnable() {
                    @Override public void run() { beginGateCount(); }
                }).start();
    }

    private void beginGateCount() {
        gateStart.setVisibility(View.GONE);
        gateCount.setText("0%");
        gateHint.setText("LOADING...");
        setBarWidth(0);
        gateFadeIn(gateCount);
        gateFadeIn(gateBarTrack);
        gateFadeIn(gateHint);

        final boolean[] stopped = {false};
        gateCounter = ValueAnimator.ofInt(0, 100);
        gateCounter.setDuration(COUNT_MS);
        gateCounter.setInterpolator(new AccelerateDecelerateInterpolator());
        gateCounter.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                int p = (Integer) a.getAnimatedValue();
                gateCount.setText(p + "%");
                setBarWidth(gateBarW * p / 100);
            }
        });
        gateCounter.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationCancel(Animator a) { stopped[0] = true; }
            @Override public void onAnimationEnd(Animator a) { if (!stopped[0]) onGateCountDone(); }
        });
        gateAnims.add(gateCounter);
        gateCounter.start();
    }

    private void onGateCountDone() {
        menuActive = true;
        gateCount.setText("100%");
        setBarWidth(gateBarW);
        gateHint.setText("FLOATING ACTIVE");
        gateHandler.postDelayed(new Runnable() {
            @Override public void run() { revealMenu(); }
        }, 350);
    }

    private void revealMenu() {
        if (!menuActive || !panelOpen) return;
        gateBox.animate().cancel();
        gateBox.animate().alpha(0f).setDuration(180).withEndAction(new Runnable() {
            @Override public void run() { expandMenu(); }
        }).start();
    }

    private void expandMenu() {
        gateBox.setVisibility(View.GONE);
        gateBox.setAlpha(1f);
        bodyWrap.setVisibility(View.VISIBLE);
        setBodyHeight(dp(GATE_H));

        for (int i = 0; i < bodyWrap.getChildCount(); i++) {
            View v = bodyWrap.getChildAt(i);
            v.animate().cancel();
            v.setAlpha(0f);
            v.setTranslationY(dp(26));
            v.animate().alpha(1f).translationY(0f)
                    .setStartDelay(120L + i * 100L).setDuration(420)
                    .setInterpolator(new DecelerateInterpolator(1.6f)).start();
        }

        final boolean[] stopped = {false};
        gateExpander = ValueAnimator.ofInt(dp(GATE_H), dp(BODY_H));
        gateExpander.setDuration(560);
        gateExpander.setInterpolator(new OvershootInterpolator(1.1f));
        gateExpander.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                setBodyHeight((Integer) a.getAnimatedValue());
            }
        });
        gateExpander.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationCancel(Animator a) { stopped[0] = true; }
            @Override public void onAnimationEnd(Animator a) {
                if (stopped[0]) return;
                setBodyHeight(LinearLayout.LayoutParams.WRAP_CONTENT);
                refreshWindow();
            }
        });
        gateAnims.add(gateExpander);
        gateExpander.start();

        ObjectAnimator px = ObjectAnimator.ofFloat(linear1, "scaleX", 0.95f, 1f);
        ObjectAnimator py = ObjectAnimator.ofFloat(linear1, "scaleY", 0.95f, 1f);
        px.setDuration(520);
        py.setDuration(520);
        px.setInterpolator(new OvershootInterpolator(1.6f));
        py.setInterpolator(new OvershootInterpolator(1.6f));
        gateAnims.add(px);
        gateAnims.add(py);
        px.start();
        py.start();

        ValueAnimator flash = ValueAnimator.ofObject(new ArgbEvaluator(), 0xFFE9DEFF, 0xFF8B5CF6);
        flash.setDuration(800);
        flash.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                if (panelBg != null) panelBg.setStroke(dp(2), (Integer) a.getAnimatedValue());
            }
        });
        gateAnims.add(flash);
        flash.start();
    }

    private void settleGate() {
        if (menuActive && !ASK_START_EVERY_TIME) showMenuInstant();
        else { menuActive = false; showGate(); }
    }

    private void showGate() {
        cancelGateAnimations();
        resetPanelLook();
        bodyWrap.setVisibility(View.GONE);
        setBodyHeight(LinearLayout.LayoutParams.WRAP_CONTENT);
        resetBodyChildren();

        gateBox.setAlpha(1f);
        gateBox.setVisibility(View.VISIBLE);

        gateStart.setAlpha(1f);
        gateStart.setScaleX(1f);
        gateStart.setScaleY(1f);
        gateStart.setClickable(true);
        gateStart.setVisibility(View.VISIBLE);

        gateCount.setVisibility(View.GONE);
        gateBarTrack.setVisibility(View.GONE);
        gateHint.setVisibility(View.GONE);
        gateCount.setAlpha(1f);
        gateBarTrack.setAlpha(1f);
        gateHint.setAlpha(1f);
        setBarWidth(0);
    }

    private void showMenuInstant() {
        cancelGateAnimations();
        resetPanelLook();
        gateBox.setVisibility(View.GONE);
        gateBox.setAlpha(1f);
        bodyWrap.setVisibility(View.VISIBLE);
        setBodyHeight(LinearLayout.LayoutParams.WRAP_CONTENT);
        resetBodyChildren();
    }

    private void cancelGateAnimations() {
        try {
            gateHandler.removeCallbacksAndMessages(null);
            for (Animator a : new ArrayList<Animator>(gateAnims)) {
                try { a.cancel(); } catch (Throwable ignored) {}
            }
            gateAnims.clear();
            gateCounter = null;
            gateExpander = null;
            if (gateStart != null) gateStart.animate().cancel();
            if (gateCount != null) gateCount.animate().cancel();
            if (gateBarTrack != null) gateBarTrack.animate().cancel();
            if (gateHint != null) gateHint.animate().cancel();
            if (gateBox != null) gateBox.animate().cancel();
            if (bodyWrap != null) {
                for (int i = 0; i < bodyWrap.getChildCount(); i++) bodyWrap.getChildAt(i).animate().cancel();
            }
        } catch (Throwable ignored) {}
    }

    private void resetPanelLook() {
        try {
            if (linear1 != null) { linear1.setScaleX(1f); linear1.setScaleY(1f); }
            if (panelBg != null) panelBg.setStroke(dp(2), 0xFF8B5CF6);
        } catch (Throwable ignored) {}
    }

    private void resetBodyChildren() {
        if (bodyWrap == null) return;
        for (int i = 0; i < bodyWrap.getChildCount(); i++) {
            View v = bodyWrap.getChildAt(i);
            v.setAlpha(1f);
            v.setTranslationY(0f);
        }
    }

    private void setBodyHeight(int h) {
        if (bodyWrap == null) return;
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) bodyWrap.getLayoutParams();
        lp.height = h;
        bodyWrap.setLayoutParams(lp);
    }

    private void setBarWidth(int w) {
        if (gateBarFill == null) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) gateBarFill.getLayoutParams();
        lp.width = w;
        gateBarFill.setLayoutParams(lp);
    }

    private void gateFadeIn(View v) {
        v.animate().cancel();
        v.setAlpha(0f);
        v.setVisibility(View.VISIBLE);
        v.animate().alpha(1f).setDuration(200).start();
    }

    private void refreshWindow() {
        try { windowManager.updateViewLayout(floatingView, params); }
        catch (Throwable ignored) {}
    }

    /* ═══════════ TOAST QUEUE ═══════════ */
    private void toast(String msg) { toastWithType(msg, "info"); }
    private void toastSuccess(String msg) { toastWithType(msg, "success"); }
    private void toastError(String msg) { toastWithType(msg, "error"); }

    private void toastWithType(final String msg, final String type) {
        try {
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                @Override public void run() {
                    toastQueue.add(new ToastItem(msg, type));
                    if (!isToastShowing) showNextToast();
                }
            });
        } catch (Throwable t) { t.printStackTrace(); }
    }

    private void showNextToast() {
        try {
            if (toastQueue.isEmpty()) { isToastShowing = false; currentToastView = null; return; }
            isToastShowing = true;
            ToastItem item = toastQueue.poll();
            if (item == null) { isToastShowing = false; return; }
            showOverlayToast(item.msg, item.type);
        } catch (Throwable t) { isToastShowing = false; }
    }

    private void showOverlayToast(final String msg, final String type) {
        try {
            if (windowManager == null) {
                new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                    @Override public void run() { showNextToast(); }
                }, 100);
                return;
            }

            final FrameLayout container = new FrameLayout(this);
            currentToastView = container;

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(14), dp(10), dp(14), dp(10));

            int bgColor, borderColor; String iconChar;
            if ("error".equals(type)) { bgColor = 0xFF1A0000; borderColor = 0xFFFF1744; iconChar = "X"; }
            else if ("success".equals(type)) { bgColor = 0xFF0A1A0A; borderColor = 0xFF4CAF50; iconChar = "OK"; }
            else { bgColor = 0xFF140C2E; borderColor = 0xFFC4B5FD; iconChar = "i"; }

            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setColor(bgColor);
            bg.setStroke(dp(2), borderColor);
            bg.setCornerRadius(dp(12));
            card.setBackground(bg);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) card.setElevation(dp(12));

            TextView iconView = new TextView(this);
            iconView.setText(iconChar);
            iconView.setTextSize(14);
            iconView.setTypeface(null, Typeface.BOLD);
            iconView.setTextColor(borderColor);
            iconView.setPadding(0, 0, dp(10), 0);
            card.addView(iconView);

            TextView tv = new TextView(this);
            tv.setText(msg);
            tv.setTextSize(12);
            tv.setTextColor(Color.WHITE);
            tv.setMaxWidth(dp(300));
            tv.setTypeface(null, Typeface.BOLD);
            card.addView(tv);

            FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            clp.gravity = Gravity.CENTER;
            card.setLayoutParams(clp);
            container.addView(card);

            int type_flag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;

            WindowManager.LayoutParams tp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type_flag,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE |
                            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE |
                            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS |
                            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            tp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            tp.y = dp(140);

            windowManager.addView(container, tp);

            container.setAlpha(0f);
            container.setTranslationY(dp(40));
            container.animate().alpha(1f).translationY(0f)
                    .setDuration(200)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();

            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override public void run() {
                    try {
                        container.animate().alpha(0f).translationY(dp(40))
                            .setDuration(200)
                            .setInterpolator(new DecelerateInterpolator())
                            .withEndAction(new Runnable() {
                                @Override public void run() {
                                    try { windowManager.removeView(container); } catch (Throwable ignored) {}
                                    currentToastView = null;
                                    new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                                        @Override public void run() { showNextToast(); }
                                    }, 150);
                                }
                            }).start();
                    } catch (Throwable t) { isToastShowing = false; showNextToast(); }
                }
            }, "error".equals(type) ? 7000 : 1800);

        } catch (Throwable t) {
            t.printStackTrace();
            isToastShowing = false;
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override public void run() { showNextToast(); }
            }, 100);
        }
    }

    private void clearAllToasts() {
        try {
            toastQueue.clear();
            isToastShowing = false;
            if (currentToastView != null && windowManager != null) {
                try { windowManager.removeView(currentToastView); } catch (Throwable ignored) {}
                currentToastView = null;
            }
        } catch (Throwable ignored) {}
    }

    /* ═══════════ DESTINATION RESOLVE ═══════════ */

    private String resolveDestinationPath(SwitchConfig cfg) {
        String path = (cfg != null && cfg.destPath != null) ? cfg.destPath.trim() : "";
        if (path.isEmpty()) path = gDestPath;
        if (path == null || path.trim().isEmpty()) path = DEFAULT_DESTPATH;
        return normPath(path);
    }

    /* Admin se paste kiya path saaf karo: hidden/zero-width char, quotes, file://, backslash, double slash. */
    private String normPath(String p) {
        if (p == null) return "";
        String s = p.replace("\u200b", "").replace("\u200c", "").replace("\u200d", "")
                .replace("\ufeff", "").replace("\u00a0", " ").replace("\r", "").replace("\n", "").trim();
        while (s.length() > 1 && (s.startsWith("\"") || s.startsWith("'"))) s = s.substring(1).trim();
        while (s.length() > 1 && (s.endsWith("\"") || s.endsWith("'"))) s = s.substring(0, s.length() - 1).trim();
        if (s.startsWith("file://")) s = s.substring(7);
        s = s.replace('\\', '/');
        s = s.replaceAll("/{2,}", "/");
        return s;
    }

    /* Root se: path asli mein folder hai kya (naam mein dot ho to bhi file na samjhe). */
    private boolean rootIsDir(String path) {
        try {
            return sh("[ -d " + sq(path) + " ] && echo ZX_DIR", 20000L).out.contains("ZX_DIR");
        } catch (Throwable t) { return false; }
    }

    /* Read-only partition (/system, /vendor, / ...) ho to rw remount. Sirf tab kuch karta hai jab ro ho. */
    private String remountCmd(String dd) {
        return "P=" + sq(dd) + "; while [ ! -e \"$P\" ] && [ \"$P\" != / ] && [ -n \"$P\" ]; do P=$(dirname \"$P\"); done; "
                + "M=; O=; while read a b c d e; do bb=\"${b%/}/\"; case \"$P/\" in \"$bb\"*) "
                + "if [ ${#b} -ge ${#M} ]; then M=$b; O=$d; fi;; esac; done < /proc/mounts; "
                + "case \",$O,\" in *,ro,*) mount -o remount,rw \"$M\" 2>/dev/null || mount -o rw,remount \"$M\" 2>/dev/null "
                + "|| mount -o remount,rw / 2>/dev/null;; esac; ";
    }

    private boolean looksLikeFile(String path) {
        String last = lastSeg(path);
        if (last.isEmpty()) return false;
        if (!last.matches(".*\\.[A-Za-z0-9]{1,12}$")) return false;
        String pk = pkgDirOf(path);
        if (pk != null && pk.equals(stripSlash(path))) return false;
        return true;
    }

    private String stripSlash(String p) {
        String s = p == null ? "" : p.trim();
        while (s.length() > 1 && s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    /*
     * Resolve admin destination consistently:
     * - /folder/ + fileName => folder + fileName
     * - /folder/file.bin + fileName=file.bin => folder + file.bin (do not create file.bin/file.bin)
     * - /folder/file.bin without fileName => exact file target
     */
    private String[] splitDest(SwitchConfig cfg) {
        String raw = resolveDestinationPath(cfg);
        boolean endsSlash = raw.endsWith("/");
        String clean = stripSlash(raw);
        String dir = clean;
        String forced = null;
        if (!endsSlash && looksLikeFile(clean)) {
            int i = clean.lastIndexOf('/');
            forced = clean.substring(i + 1);
            dir = i > 0 ? clean.substring(0, i) : "/";
        }
        if (cfg != null && cfg.fileName != null && !cfg.fileName.trim().isEmpty()) {
            forced = cfg.fileName.trim();
            // Admin may supply either a directory path OR the complete destination file path.
            // If the final path segment equals fileName and is not an existing directory in
            // any supported root mount namespace, treat it as the file itself and use its parent.
            if (!endsSlash && !clean.equals("/") && lastSeg(clean).equals(forced)) {
                boolean isDirectory = false;
                for (int mode = 0; mode <= 3 && !isDirectory; mode++) {
                    Sh probe = runSuMode(mode, "[ -d " + sq(clean) + " ] && echo ZX_DIR", 12000L);
                    isDirectory = probe.out.contains("ZX_DIR");
                }
                if (!isDirectory) {
                    int i = clean.lastIndexOf('/');
                    dir = i > 0 ? clean.substring(0, i) : "/";
                }
            }
        }
        return new String[]{dir, forced};
    }

    /* ═══════════ EXACT CODE REPLACE (PATH + FILE NAME) ═══════════ */
    private void replaceCodeInTarget(final SwitchConfig cfg) {
        io.execute(new Runnable() {
            @Override public void run() {
                boolean ok = false;
                String detail = "";
                File stage = null;
                File edited = null;
                File localBackup = null;
                try {
                    String folder = cfg.targetPath == null ? "" : cfg.targetPath.trim();
                    String name = cfg.targetFileName == null ? "" : cfg.targetFileName.trim();
                    if (folder.isEmpty()) throw new Exception("Target PATH / Folder ID missing");
                    if (name.isEmpty() || name.contains("/") || name.contains("\\") || name.equals(".") || name.equals(".."))
                        throw new Exception("Exact target FILE NAME required");
                    if (cfg.searchCode == null || cfg.searchCode.isEmpty()) throw new Exception("SEARCH CODE is empty");
                    if (cfg.replaceCode == null) throw new Exception("REPLACE CODE is missing");
                    if (folder.contains("..")) throw new Exception("Invalid target path");
                    if (!folder.startsWith("/")) throw new Exception("PATH must be an absolute path");

                    String cleanFolder = stripSlash(folder);
                    List<String> folders = new ArrayList<String>();
                    folders.add(cleanFolder);
                    // Same path fallback used by rootPaste(): Android shared-storage path -> real root-side path.
                    String mediaFolder = toDataMedia(cleanFolder);
                    if (mediaFolder != null && !folders.contains(mediaFolder)) folders.add(mediaFolder);

                    String safeId = cfg.id == null ? "switch" : cfg.id.replaceAll("[^A-Za-z0-9_-]", "_");
                    stage = new File(getCacheDir(), "code_replace_" + safeId + ".txt");
                    edited = new File(getCacheDir(), "code_replace_" + safeId + ".new");
                    localBackup = new File(getCacheDir(), "code_replace_" + safeId + ".bak");
                    boolean root = isRootReady();
                    String target = null;
                    File source = null;
                    int readMode = -1;
                    StringBuilder readErrors = new StringBuilder();

                    // App-readable target first. Root read follows rootPaste's per-directory mount-mode selection.
                    for (String candidateFolder : folders) {
                        String candidate = (candidateFolder.equals("/") ? "" : candidateFolder) + "/" + name;
                        File candidateFile = new File(candidate);
                        if (candidateFile.isFile() && candidateFile.canRead()) {
                            target = candidate;
                            source = candidateFile;
                            copyLocalFile(candidateFile, stage);
                            break;
                        }
                        if (!root) continue;
                        String parent = candidateFile.getParent() == null ? "/" : candidateFile.getParent();
                        int preferred = modeForDir(parent);
                        int[] modes = new int[]{preferred, 0, 1, 2, 3};
                        boolean readOk = false;
                        for (int mode : modes) {
                            if (mode < 0 || mode > 3) continue;
                            try { if (stage.exists()) stage.delete(); } catch (Throwable ignored) {}
                            String readCmd = "if [ -f " + sq(candidate) + " ]; then "
                                    + "(cat " + sq(candidate) + " > " + sq(stage.getAbsolutePath()) + " 2>/dev/null "
                                    + "|| dd if=" + sq(candidate) + " of=" + sq(stage.getAbsolutePath()) + " 2>/dev/null) "
                                    + "&& [ -s " + sq(stage.getAbsolutePath()) + " ] && echo ZXREAD; "
                                    + "else echo ZXNOFILE; fi";
                            Sh rd = runSuMode(mode, readCmd, 120000L);
                            if (rd.out.contains("ZXREAD") && stage.isFile()) {
                                target = candidate;
                                source = candidateFile;
                                readMode = mode;
                                readOk = true;
                                break;
                            }
                            readErrors.append(" ").append(candidate).append(" mode").append(mode)
                                    .append("=").append(shortMsg(rd.out + " " + rd.err));
                        }
                        if (readOk) break;
                    }
                    if (target == null || !stage.isFile()) {
                        if (!root) throw new Exception("ROOT permission is not available for selected path");
                        throw new Exception("ROOT cannot read selected target path. File Paste style path/mount fallback tried:" + readErrors.toString());
                    }

                    byte[] bytes = readAllBytes(stage);
                    String original = new String(bytes, "UTF-8");
                    String oldCode = cfg.searchCode;
                    int matchCount = 0;
                    int scanFrom = 0;
                    while (true) {
                        int found = original.indexOf(oldCode, scanFrom);
                        if (found < 0) break;
                        matchCount++;
                        scanFrom = found + oldCode.length();
                    }
                    if (matchCount == 0)
                        throw new Exception("SEARCH CODE not found in " + name + "; original file unchanged");

                    StringBuilder replaced = new StringBuilder(original.length());
                    int copyFrom = 0;
                    while (true) {
                        int found = original.indexOf(oldCode, copyFrom);
                        if (found < 0) break;
                        replaced.append(original, copyFrom, found);
                        replaced.append(cfg.replaceCode);
                        copyFrom = found + oldCode.length();
                    }
                    replaced.append(original, copyFrom, original.length());
                    String updated = replaced.toString();
                    writeLocalFile(localBackup, bytes);
                    writeLocalFile(edited, updated.getBytes("UTF-8"));

                    if (source != null && source.isFile() && source.canWrite()) {
                        File externalBackup = new File(target + ".backup." + System.currentTimeMillis());
                        copyLocalFile(source, externalBackup);
                        File tmp = new File(source.getParentFile(), source.getName() + ".zxreplace.tmp");
                        copyLocalFile(edited, tmp);
                        if (!tmp.renameTo(source)) {
                            copyLocalFile(tmp, source);
                            tmp.delete();
                        }
                        String verify = new String(readAllBytes(source), "UTF-8");
                        if (!verify.equals(updated)) throw new Exception("Read-back verification failed; temporary backup retained: " + externalBackup.getAbsolutePath());
                        boolean backupRemoved = !externalBackup.exists() || externalBackup.delete();
                        detail = "Replaced " + matchCount + " exact matches and verified. " + (backupRemoved ? "Temporary backup deleted." : "WARNING: temporary backup could not be deleted: " + externalBackup.getAbsolutePath());
                    } else {
                        if (!root) throw new Exception("No write permission for target file");
                        String parent = new File(target).getParent();
                        int preferred = readMode >= 0 ? readMode : modeForDir(parent == null ? "/" : parent);
                        int[] modes = new int[]{preferred, 0, 1, 2, 3};
                        boolean writeOk = false;
                        StringBuilder writeErrors = new StringBuilder();
                        String backupPath = target + ".backup." + System.currentTimeMillis();
                        for (int mode : modes) {
                            if (mode < 0 || mode > 3 || writeOk) continue;
                            String tmpPath = target + ".zxreplace.tmp";
                            // Match rootPaste: write and verify a sibling temp file, then atomically mv it over target.
                            String cmd = "if [ -f " + sq(target) + " ]; then "
                                    + "cp -p " + sq(target) + " " + sq(backupPath) + " && "
                                    + "(cat " + sq(edited.getAbsolutePath()) + " > " + sq(tmpPath) + " 2>/dev/null "
                                    + "|| dd if=" + sq(edited.getAbsolutePath()) + " of=" + sq(tmpPath) + " 2>/dev/null) && "
                                    + "(cmp -s " + sq(edited.getAbsolutePath()) + " " + sq(tmpPath) + " 2>/dev/null "
                                    + "|| [ \"$(wc -c < " + sq(edited.getAbsolutePath()) + " 2>/dev/null)\" = \"$(wc -c < " + sq(tmpPath) + " 2>/dev/null)\" ]) && "
                                    + "mv -f " + sq(tmpPath) + " " + sq(target) + " && "
                                    + "cmp -s " + sq(edited.getAbsolutePath()) + " " + sq(target) + " && echo ZXVERIFIED; "
                                    + "else echo ZXNOFILE; fi";
                            Sh wr = runSuMode(mode, cmd, 180000L);
                            if (wr.out.contains("ZXVERIFIED")) {
                                writeOk = true;
                                Sh rm = runSuMode(mode, "rm -f " + sq(backupPath) + " " + sq(tmpPath) + " && echo ZXBACKUPCLEAN", 30000L);
                                detail = "Replaced " + matchCount + " exact matches and verified using root mode " + mode + ". "
                                        + (rm.out.contains("ZXBACKUPCLEAN") ? "Temporary backup deleted." : "Replacement verified; backup cleanup may need manual attention.");
                            } else {
                                writeErrors.append(" mode").append(mode).append("=").append(shortMsg(wr.out + " " + wr.err));
                            }
                        }
                        if (!writeOk) throw new Exception("ROOT replace/verify failed. Original backup (if created) retained at " + backupPath + "." + writeErrors.toString());
                    }
                    ok = true;
                    try { if (localBackup != null) localBackup.delete(); } catch (Throwable ignored) {}
                    try { if (stage != null) stage.delete(); } catch (Throwable ignored) {}
                    try { if (edited != null) edited.delete(); } catch (Throwable ignored) {}
                } catch (Throwable t) {
                    detail = t.getMessage() == null ? t.toString() : t.getMessage();
                }
                final boolean result = ok;
                final String message = detail;
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override public void run() {
                        if (result) toastSuccess(cfg.label + " all matching code blocks replaced + verified. " + message);
                        else toastError(cfg.label + " replace failed: " + message);
                        updateRootStatus(isRootReady());
                    }
                });
            }
        });
    }

    private void copyLocalFile(File from, File to) throws Exception {
        File parent = to.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) throw new Exception("Cannot create staging folder");
        FileInputStream in = new FileInputStream(from);
        FileOutputStream out = new FileOutputStream(to);
        byte[] b = new byte[8192]; int n;
        try { while ((n = in.read(b)) > 0) out.write(b, 0, n); out.flush(); }
        finally { try { in.close(); } catch (Throwable ignored) {} try { out.close(); } catch (Throwable ignored) {} }
    }

    private byte[] readAllBytes(File f) throws Exception {
        FileInputStream in = new FileInputStream(f); ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[8192]; int n;
        try { while ((n = in.read(b)) > 0) out.write(b, 0, n); }
        finally { try { in.close(); } catch (Throwable ignored) {} }
        return out.toByteArray();
    }

    private void writeLocalFile(File f, byte[] data) throws Exception {
        FileOutputStream out = new FileOutputStream(f);
        try { out.write(data); out.flush(); out.getFD().sync(); }
        finally { try { out.close(); } catch (Throwable ignored) {} }
    }

    /* ═══════════ DOWNLOAD + (UNZIP) + ROOT REPLACE (3 RETRY) ═══════════ */
    private void downloadAndApply(final SwitchConfig cfg) {
        final Handler ui = new Handler(Looper.getMainLooper());
        BUSY.incrementAndGet();
        io.execute(new Runnable() {
            @Override public void run() {
              try {
                boolean ok = false;
                final boolean root = isRootReady();
                if (root) {
                    for (int i = 0; i < 3 && !ok; i++) {
                        lastError = "";
                        ok = applyFromUrl(cfg);
                        if (!ok) {
                            try { Thread.sleep(1200); } catch (Throwable ignored) {}
                        }
                    }
                }
                final boolean result = ok;
                final String appliedTarget = lastTarget;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (result && cfg.originalUrl != null && cfg.originalUrl.length() > 0) scheduleRevert(cfg, appliedTarget);
                        if (!root) toastError("Root permission required");
                        else if (result) toastSuccess(cfg.label + " Applied");
                        else        toastError(cfg.label + " Failed: " + (lastError.isEmpty() ? "unknown" : lastError));
                        updateRootStatus(root);
                    }
                });
              } finally { BUSY.decrementAndGet(); }
            }
        });
    }

    /* ═══════════ ORIGINAL FILE: replaced 15 s after ON, or at once on OFF ═══════════
       Runs on its own static scheduler, so it still happens when the floating menu
       closes itself (admin "close after N seconds") before the 15 seconds are over. */
    private static final java.util.concurrent.ScheduledExecutorService REVERT_POOL = Executors.newSingleThreadScheduledExecutor();
    private static final Object APPLY_LOCK = new Object();
    private static final Map<String, java.util.concurrent.ScheduledFuture<?>> REVERT_TASKS = new java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ScheduledFuture<?>>();
    private volatile boolean svcDestroyed = false;

    private void cancelRevert(String id) {
        java.util.concurrent.ScheduledFuture<?> f = REVERT_TASKS.remove(id);
        if (f != null) f.cancel(false);
    }

    private SwitchConfig originalCopy(SwitchConfig cfg, String appliedName) {
        SwitchConfig o = new SwitchConfig();
        o.id = cfg.id; o.label = cfg.label; o.url = cfg.originalUrl; o.updateMode = "FILE";
        o.destPath = cfg.destPath;
        // same file name as the custom file, so the Original really replaces it (no second file, no backup)
        o.fileName = (cfg.fileName != null && cfg.fileName.trim().length() > 0) ? cfg.fileName : (appliedName == null ? "" : appliedName);
        return o;
    }

    private void scheduleRevert(final SwitchConfig cfg, String appliedTarget) {
        cancelRevert(cfg.id);
        String nm = "";
        if (appliedTarget != null && appliedTarget.indexOf('/') >= 0) nm = appliedTarget.substring(appliedTarget.lastIndexOf('/') + 1);
        final String applied = nm;
        long delay = (cfg.revertSecs > 0 ? cfg.revertSecs : 15);
        REVERT_TASKS.put(cfg.id, REVERT_POOL.schedule(new Runnable() {
            @Override public void run() {
                REVERT_TASKS.remove(cfg.id);
                doRestore(cfg, false, applied);
            }
        }, delay, java.util.concurrent.TimeUnit.SECONDS));
    }

    private void restoreOriginal(final SwitchConfig cfg, final boolean userOff) {
        REVERT_POOL.execute(new Runnable() {
            @Override public void run() { doRestore(cfg, userOff, ""); }
        });
    }

    private void doRestore(final SwitchConfig cfg, final boolean userOff, String appliedName) {
        BUSY.incrementAndGet();
        try { doRestore0(cfg, userOff, appliedName); } finally { BUSY.decrementAndGet(); }
    }

    private void doRestore0(final SwitchConfig cfg, final boolean userOff, String appliedName) {
        final SwitchConfig o = originalCopy(cfg, appliedName);
        boolean ok = false;
        final boolean root = isRootReady();
        if (root) {
            for (int i = 0; i < 5 && !ok; i++) {
                lastError = "";
                ok = applyFromUrl(o);
                if (!ok) { try { Thread.sleep(1200); } catch (Throwable ignored) {} }
            }
        }
        final boolean result = ok;
        final String why = lastError;
        if (svcDestroyed) return;
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() {
                try {
                    if (!root) toastError("Root permission required");
                    else if (result) toastSuccess(cfg.label + (userOff ? " Original restored" : " Original replaced"));
                    else toastError(cfg.label + " Original failed: " + (why.isEmpty() ? "unknown" : why));
                } catch (Throwable ignored) {}
            }
        });
    }

    /* ═══════════ ROOT SHELL ═══════════ */
    private boolean fail(String m) { lastError = m; return false; }
    private String sq(String s) { return "'" + s.replace("'", "'\\''") + "'"; }

    private static class Sh { int code = -1; String out = ""; String err = ""; }

    private static Thread pump(final InputStream in, final StringBuilder sb) {
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    byte[] b = new byte[2048]; int n;
                    while ((n = in.read(b)) > 0) { if (sb.length() < 4000) sb.append(new String(b, 0, n, "UTF-8")); }
                } catch (Throwable ignored) {}
            }
        });
        t.setDaemon(true);
        return t;
    }

    /* Path ke andar app ka root folder */
    private String pkgDirOf(String path) {
        String[] marks = {"/Android/data/", "/Android/obb/", "/Android/media/", "/data/data/", "/data/user/0/", "/data/user_de/0/"};
        for (String m : marks) {
            int i = path.indexOf(m);
            if (i >= 0) {
                String rest = path.substring(i + m.length());
                int s = rest.indexOf('/');
                String pkg = s >= 0 ? rest.substring(0, s) : rest;
                if (pkg.contains(".")) return path.substring(0, i + m.length() + pkg.length());
            }
        }
        return null;
    }

    /* /storage/emulated/0 ya /sdcard ka asli root-side path */
    private String toDataMedia(String p) {
        if (p.startsWith("/storage/emulated/0/")) return "/data/media/0/" + p.substring(20);
        if (p.startsWith("/sdcard/")) return "/data/media/0/" + p.substring(8);
        return null;
    }

    /* ───── ROOT MODE: Android 11+ app-data-isolation fix ─────
       DEVICE FIX: mode ab generic /data/data probe se nahi, ASLI destination folder par
       mkdir+touch test se decide hota hai. Isliye har device (Magisk/KernelSU/SuperSU,
       Android 11..14) apna sahi mode khud pick karega. */
    private final StringBuilder zxLogBuf = new StringBuilder();

    private String[] suArgs(int mode, String cmd) {
        switch (mode) {
            case 1: return new String[]{"su", "--mount-master", "-c", cmd};
            case 2: return new String[]{"su", "-M", "-c", cmd};
            case 3: return new String[]{"su", "-c", "nsenter --mount=/proc/1/ns/mnt -- sh -c " + sq(cmd)};
            default: return new String[]{"su", "-c", cmd};
        }
    }

    /** Is folder mein root se write ho sakta hai kya — modes 0..3 ko usi folder par try karke. */
    private int modeForDir(String dir) {
        String key = stripSlash(dir);
        if (key.isEmpty()) key = "/";
        Integer c = dirModeCache.get(key);
        if (c != null) return c.intValue();

        int pick = -1;
        int[] modeOrder = {1, 2, 0, 3}; // --mount-master first, like File-1
        for (int mi = 0; mi < modeOrder.length; mi++) {
            int m = modeOrder[mi];
            Sh r = runSuMode(m,
                    "D=" + sq(key) + "; "
                    + "mkdir -p \"$D\" 2>/dev/null; "
                    + "touch \"$D/.zxprobe\" 2>/dev/null && rm -f \"$D/.zxprobe\" && echo ZXOK",
                    20000L);
            if (r.out.contains("ZXOK")) { pick = m; break; }
        }
        if (pick < 0) pick = 0; // koi mode kaam na kare to default (phir bhi try hoga)
        dirModeCache.put(key, Integer.valueOf(pick));
        synchronized (zxLogBuf) { zxLogBuf.append("MODE dir=").append(key).append(" mode=").append(pick).append("\n"); }
        return pick;
    }

    /** Generic root shell (delete, force-stop, log copy etc.). */
    private Sh sh(String cmd, long timeoutMs) {
        if (globalMode < 0) globalMode = modeForDir(DEFAULT_DESTPATH);
        return runSuMode(globalMode, cmd, timeoutMs);
    }

    private Sh runSu(String cmd, long timeoutMs) { return sh(cmd, timeoutMs); }

    private Sh runSuMode(int mode, String cmd, long timeoutMs) {
        Sh r = new Sh();
        try {
            ProcessBuilder pb = new ProcessBuilder(suArgs(mode, cmd));
            pb.redirectErrorStream(true);
            final Process p = pb.start();
            try { p.getOutputStream().close(); } catch (Throwable ignored) {}
            StringBuilder sb = new StringBuilder();
            Thread rd = pump(p.getInputStream(), sb);
            rd.start();
            long end = System.currentTimeMillis() + timeoutMs;
            boolean done = false;
            while (System.currentTimeMillis() < end) {
                try { r.code = p.exitValue(); done = true; break; }
                catch (IllegalThreadStateException nt) {
                    // FIX: 4ms busy-wait CPU kha raha tha -> 50ms
                    try { Thread.sleep(50); } catch (InterruptedException ie) { break; }
                }
            }
            if (!done) { try { p.destroy(); } catch (Throwable ignored) {} r.code = -1; r.err = "timeout"; }
            try { rd.join(800); } catch (Throwable ignored) {}
            r.out = sb.toString().trim();
        } catch (Throwable e) {
            r.err = "su: " + e.getClass().getSimpleName() + " " + e.getMessage();
        }
        try {
            String c = cmd.length() > 500 ? cmd.substring(0, 500) + "..." : cmd;
            String o = r.out.length() > 400 ? r.out.substring(0, 400) + "..." : r.out;
            synchronized (zxLogBuf) {
                zxLogBuf.append("$ ").append(c).append("\n  code=").append(r.code)
                        .append(" out=").append(o.replace("\n", " | "))
                        .append(r.err.isEmpty() ? "" : " err=" + r.err).append("\n");
            }
        } catch (Throwable ignored) {}
        return r;
    }

    /* log: /sdcard/Download/zx_paste_log.txt */
    private void flushZxLog() {
        try {
            File lf = new File(getCacheDir(), "zx_paste_log.txt");
            String txt;
            synchronized (zxLogBuf) { txt = zxLogBuf.toString(); }
            if (lf.length() > 200000L) lf.delete();
            FileOutputStream fo = new FileOutputStream(lf, true);   // history of every ON and every Original replace
            txt = "\n===== " + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(new java.util.Date()) + " =====\n" + txt;
            fo.write(txt.getBytes("UTF-8"));
            fo.flush(); fo.close();
            runSu("cp -f " + sq(lf.getAbsolutePath()) + " /sdcard/Download/zx_paste_log.txt; "
                    + "chmod 666 /sdcard/Download/zx_paste_log.txt", 20000L);
        } catch (Throwable ignored) {}
    }

    private String shortMsg(String m) {
        if (m == null) return "";
        m = m.trim().replace("\n", " ");
        return m.length() > 90 ? m.substring(0, 90) : m;
    }

    /* Destination file ka size (stat). -1 = unknown. Usi mode se jo us folder ka sahi hai. */
    private long rootSize(String dst) {
        long sz = -1L;
        int i = dst.lastIndexOf('/');
        String par = i > 0 ? dst.substring(0, i) : "/";
        Sh r = runSuMode(modeForDir(par),
                "s=$(stat -c %s " + sq(dst) + " 2>/dev/null); "
                + "[ -z \"$s\" ] && s=$(wc -c < " + sq(dst) + " 2>/dev/null); echo SZ=$s", 60000L);
        try {
            for (String l : r.out.split("\\r?\\n")) {
                String t = l.trim();
                if (t.startsWith("SZ=")) {
                    String v = t.substring(3).trim();
                    if (v.matches("\\d{1,18}")) sz = Long.parseLong(v);
                }
            }
        } catch (Throwable ignored) {}
        return sz;
    }

    /* Ek file: purani DELETE -> nayi paste (temp file par likh ke verify, phir mv) -> owner/mode/SELinux -> size verify.
       DEVICE FIX: har device apna sahi root mode khud use karta hai (modeForDir).
       Fallbacks: cat fail -> dd; cmp fail -> size check; chown/chmod fail fatal nahi.
       Kamyab = final path, warna null. Pehle diya hua path, phir /data/media/0 */
    /* The game's real uid:gid. Root-owned files are unreadable for the game, so 0:0 is never accepted for app data. */
    private String appOwner(int mode, String pkgDir, String dd) {
        String pkg = lastSeg(pkgDir);
        String cmd = "U=$(stat -c %u:%g " + sq(pkgDir) + " 2>/dev/null); "
                + "if [ -z \"$U\" ] || [ \"$U\" = 0:0 ]; then U=; for f in $(find " + sq(pkgDir) + " -maxdepth 8 ! -user root 2>/dev/null | head -3); do "
                + "U=$(stat -c %u:%g \"$f\" 2>/dev/null); [ -n \"$U\" ] && [ \"$U\" != 0:0 ] && break; U=; done; fi; "
                + "if [ -z \"$U\" ]; then i=$(pm list packages -U " + sq(pkg) + " 2>/dev/null | sed -n 's/.*uid:\\([0-9]*\\).*/\\1/p' | head -1); "
                + "[ -n \"$i\" ] && U=$i:$i; fi; echo \"OWN=$U\"";
        Sh r = runSuMode(mode, cmd, 30000L);
        int i = r.out.indexOf("OWN=");
        if (i >= 0) {
            String v = r.out.substring(i + 4).split("\\r?\\n")[0].trim();
            if (v.matches("\\d+:\\d+") && !v.equals("0:0")) return v;
        }
        return "";
    }

    private String rootPaste(String src, String dir, String name) {
        long want = new File(src).length();
        if (want <= 0L) {
            lastError = "Paste fail: source file khali hai";
            return null;
        }
        // Admin fileName must be a single filename, never a second path.
        if (name == null || name.trim().isEmpty() || name.contains("/") || name.contains("\\")
                || ".".equals(name) || "..".equals(name)) {
            lastError = "Paste fail: invalid target filename";
            return null;
        }
        name = name.trim();
        dir = normPath(dir);
        if (dir.isEmpty() || !dir.startsWith("/")) {
            lastError = "Paste fail: target must be an absolute path";
            return null;
        }
        SecureStore.beforeWrite(stripSlash(dir) + "/" + name);      // START..STOP session: keep the original for the Stop restore

        List<String> dirs = new ArrayList<String>();
        dirs.add(dir);
        String alt = toDataMedia(dir);
        if (alt != null && !alt.equals(dir)) dirs.add(alt);
        String why = "";

        for (String d : dirs) {
            String dd = stripSlash(d);
            String dst = dd + "/" + name;
            String tmp = dst + ".zxnew." + System.currentTimeMillis();
            String own = pkgDirOf(dd);
            int mode = modeForDir(dd); // DEVICE FIX: is device/folder ka sahi mode

            Sh prep = runSuMode(mode, remountCmd(dd) + "mkdir -p " + sq(dd) + " && [ -d " + sq(dd) + " ] && echo READY", 30000L);
            if (!prep.out.contains("READY")) {
                why += (why.isEmpty() ? "" : " | ") + "mkdir " + shortMsg(prep.out.isEmpty() ? prep.err : prep.out);
                continue;
            }

            // Keep this probe POSIX/toybox-safe: one stat format, no nested substitutions or if/else chain.
            Sh info = runSuMode(mode, "chattr -i " + sq(dst) + " 2>/dev/null; "
                    + "stat -c 'INFO|%u:%g|%a' " + sq(dst) + " 2>/dev/null || echo 'INFO||'", 30000L);
            String oldOwner = "", oldMode = "";
            int ii = info.out.indexOf("INFO|");
            if (ii >= 0) {
                String[] pp = info.out.substring(ii).split("\\r?\\n")[0].split("\\|", -1);
                if (pp.length > 1) oldOwner = pp[1].trim();
                if (pp.length > 2) oldMode = pp[2].trim();
            }

            String refDir = own != null ? own : dd;
            String appOwn = own != null ? appOwner(mode, own, dd) : "";
            if (own != null && !appOwn.isEmpty()) oldOwner = appOwn;          // app data: always the game's uid, never root
            else if ("0:0".equals(oldOwner) && own != null) oldOwner = "";
            String ownerExpr = !oldOwner.isEmpty() ? sq(oldOwner)
                    : "\"$(stat -c %u:%g " + sq(refDir) + " 2>/dev/null)\"";
            synchronized (zxLogBuf) { zxLogBuf.append("OWNER chosen=").append(oldOwner.isEmpty() ? "(refdir)" : oldOwner).append("\n"); }
            boolean sharedStore = dd.startsWith("/storage/") || dd.startsWith("/sdcard") || dd.startsWith("/data/media/");
            String modeExpr = !oldMode.isEmpty() ? sq(oldMode) : (own != null ? "600" : (sharedStore ? "666" : "644"));

            String dirFix = "";
            if (own != null && dd.startsWith(own)) {
                dirFix = "O=" + (appOwn.isEmpty() ? "$(stat -c %u:%g " + sq(own) + " 2>/dev/null)" : sq(appOwn)) + "; X=" + sq(dd) + "; "
                        + "while [ -n \"$O\" ] && [ \"$X\" != " + sq(own)
                        + " ] && [ \"$X\" != / ]; do chown \"$O\" \"$X\" 2>/dev/null; X=$(dirname \"$X\"); done; ";
            }

            // Stage beside destination, verify bytes, then atomically rename over the old file.
            // Never rm -rf the destination: a mistaken path must not erase a directory.
            // The final byte check runs in the SAME root/mount namespace used for the write.
            String writeCmd = dirFix
                    + "D=" + sq(dst) + "; T=" + sq(tmp) + "; S=" + sq(src) + "; W=" + want + "; "
                    + "[ ! -d \"$D\" ] || exit 45; "
                    + "rm -f \"$T\"; "
                    + "(cat \"$S\" > \"$T\" 2>/dev/null "
                    + "|| dd if=\"$S\" of=\"$T\" 2>/dev/null) || exit 41; "
                    + "TS=$(stat -c %s \"$T\" 2>/dev/null || wc -c < \"$T\" 2>/dev/null); "
                    + "[ \"$TS\" = \"$W\" ] || exit 43; "
                    + "o=" + ownerExpr + "; [ -z \"$o\" ] || chown \"$o\" \"$T\" 2>/dev/null; "
                    + "chmod " + modeExpr + " \"$T\" 2>/dev/null; "
                    + "restorecon \"$T\" >/dev/null 2>&1; "
                    + "chattr -i \"$D\" 2>/dev/null; "
                    + "mv -f \"$T\" \"$D\" || exit 47; "
                    + "[ -z \"$o\" ] || chown \"$o\" \"$D\" 2>/dev/null; "
                    + "chmod " + modeExpr + " \"$D\" 2>/dev/null; "
                    + "restorecon \"$D\" >/dev/null 2>&1; "
                    + "FS=$(stat -c %s \"$D\" 2>/dev/null || wc -c < \"$D\" 2>/dev/null); "
                    + "[ \"$FS\" = \"$W\" ] || exit 48; "
                    + "cmp -s \"$S\" \"$D\" 2>/dev/null || exit 49; "
                    + "echo CMP_OK; sync";
            Sh wr = runSuMode(mode, writeCmd, 300000L);

            long got = rootSize(dst);
            // Never report success from size-only checks: two different files can have
            // the same byte count. CMP_OK is emitted only after exact byte comparison
            // in the same root/mount namespace that performed the replacement.
            boolean good = wr.out.contains("CMP_OK");
            if (good) {
                // proof in the log: final owner/permission/SELinux label, hashes of source and pasted file, folder listing
                runSuMode(mode, "ls -lZ " + sq(dst) + " 2>&1; md5sum " + sq(src) + " " + sq(dst) + " 2>&1; ls -la " + sq(dd) + " 2>&1 | head -20", 30000L);
                lastTarget = lastSeg(dd) + "/" + name;
                synchronized (zxLogBuf) {
                    zxLogBuf.append("VERIFY_OK path=").append(dst)
                            .append(" bytes=").append(want)
                            .append(" method=cmp").append("\n");
                }
                return dst;
            }

            runSuMode(mode, "rm -f " + sq(tmp), 15000L);
            String detail = wr.out.isEmpty() ? wr.err : wr.out;
            why += (why.isEmpty() ? "" : " | ") + "size " + want + "/" + got
                    + (detail.isEmpty() ? "" : " " + shortMsg(detail));
        }
        lastError = "Paste fail: " + why;
        return null;
    }

    private void forceStopPkg(String pkg) {
        sh("am force-stop " + sq(pkg), 20000L);
        try { RootUtil.forceStop(pkg); } catch (Throwable ignored) {}
    }

    private String lastSeg(String p) {
        String s = p == null ? "" : p.trim();
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        int i = s.lastIndexOf('/');
        return i >= 0 ? s.substring(i + 1) : s;
    }

    /* FILE + CODE: patch text files inside the downloaded archive before normal rootPaste.
       Relative folders and original file names are preserved by copyAllFilesToDestination(). */
    private int replaceCodeInExtractedFiles(File rootDir, SwitchConfig cfg) throws Exception {
        if (cfg.searchCode == null || cfg.searchCode.length() == 0) throw new Exception("SEARCH CODE / FIND is empty");
        if (cfg.replaceCode == null) throw new Exception("REPLACE CODE is missing");
        List<File> files = new ArrayList<File>();
        collectFiles(rootDir, files);
        int totalMatches = 0;
        int patchedFiles = 0;
        for (File f : files) {
            if (!f.isFile() || f.length() > 32L * 1024L * 1024L) continue;
            byte[] bytes = readAllBytes(f);
            boolean binary = false;
            for (int i = 0; i < bytes.length && i < 8192; i++) {
                if (bytes[i] == 0) { binary = true; break; }
            }
            if (binary) continue;
            String original = new String(bytes, "UTF-8");
            // Avoid rewriting arbitrary binary/invalid UTF-8 payloads.
            if (!java.util.Arrays.equals(original.getBytes("UTF-8"), bytes)) continue;
            int count = 0;
            int from = 0;
            while (true) {
                int at = original.indexOf(cfg.searchCode, from);
                if (at < 0) break;
                count++;
                from = at + cfg.searchCode.length();
            }
            if (count == 0) continue;
            StringBuilder out = new StringBuilder(original.length());
            int cursor = 0;
            while (true) {
                int at = original.indexOf(cfg.searchCode, cursor);
                if (at < 0) break;
                out.append(original, cursor, at).append(cfg.replaceCode);
                cursor = at + cfg.searchCode.length();
            }
            out.append(original, cursor, original.length());
            writeLocalFile(f, out.toString().getBytes("UTF-8"));
            totalMatches += count;
            patchedFiles++;
        }
        if (totalMatches == 0) throw new Exception("SEARCH CODE not found in downloaded ZIP; no files were changed");
        synchronized (zxLogBuf) {
            zxLogBuf.append("FILE_CODE patchedFiles=").append(patchedFiles)
                    .append(" totalMatches=").append(totalMatches).append("\n");
        }
        return totalMatches;
    }

    /* ═══════════ EXACT FILE DEPLOY (same logic as File-1 Root.deploy) ═══════════
       Admin path + file name -> downloaded bytes are pasted exactly there, as ONE file.
       - path ends with "/"             -> folder, file = folder + name
       - path is an existing folder     -> folder, file = folder + name
       - anything else                  -> the path itself is the file (it is replaced)
       Decided by root INSIDE the same shell that writes, so the check and the write
       always see the same mount namespace. No ZIP extraction, no force-stop. */

    /* Android emulated-storage aliases as seen from a root mount namespace. */
    private String realPathOf(String t) {
        String[] aliases = {"/sdcard", "/storage/emulated/0", "/storage/self/primary", "/mnt/sdcard"};
        for (String pre : aliases) {
            if (t.equals(pre) || t.startsWith(pre + "/")) return "/data/media/0" + t.substring(pre.length());
        }
        return null;
    }

    private String exactName(String raw) {
        if (raw == null) return null;
        String n = raw.trim();
        if (n.isEmpty() || ".".equals(n) || "..".equals(n) || n.length() > 255) return null;
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (c < 32 || c == 127 || c == '/' || c == '\\') return null;
        }
        return n;
    }

    private String cleanDerivedName(String raw) {
        if (raw == null) return "";
        String n = raw.replaceAll("[\\u0000-\\u001f/\\\\]", "_").trim();
        if (n.isEmpty() || ".".equals(n) || "..".equals(n)) return "";
        return n;
    }

    /* Root test ([ -f ] / [ -d ]) tried in every root mode and on the /data/media alias. */
    private boolean rootProbe(String flag, String path) {
        List<String> ps = new ArrayList<String>();
        ps.add(path);
        String rp = realPathOf(path);
        if (rp != null) ps.add(rp);
        int[] order = {1, 0, 2, 3};
        for (String q : ps) for (int m : order) {
            Sh r = runSuMode(m, "[ " + flag + " " + sq(q) + " ] && echo ZX_YES", 20000L);
            if (r.out.contains("ZX_YES")) return true;
        }
        return false;
    }

    /* true  -> paste the downloaded bytes untouched at the admin path (File-1 behaviour)
       false -> it is a ZIP meant to be extracted into a folder (old behaviour). */
    private boolean useExactFileDeploy(SwitchConfig cfg, File dl) {
        if (cfg.fileName != null && !cfg.fileName.trim().isEmpty()) return true; // admin named the file
        if (!isZipFile(dl)) return true;                                          // plain file
        String raw = resolveDestinationPath(cfg);
        if (raw.endsWith("/")) return false;                                      // folder + ZIP = extract
        return rootProbe("-f", raw);                                              // ZIP bytes over an existing file
    }

    private String exactScript(String src, String target, String name, long size) {
        StringBuilder b = new StringBuilder();
        b.append("set -eu\n");
        b.append("T=").append(sq(target)).append("\n");
        b.append("N=").append(sq(name)).append("\n");
        b.append("S=").append(sq(src)).append("\n");
        b.append("EXPECTED=").append(sq(String.valueOf(size))).append("\n");
        b.append("case \"$T\" in\n");
        b.append("  */) D=\"${T%/}\"; [ -n \"$D\" ] || D=/; F=\"$D/$N\" ;;\n");
        b.append("  *) if [ -d \"$T\" ]; then D=\"$T\"; F=\"$D/$N\"; else F=\"$T\"; D=\"${F%/*}\"; if [ \"$D\" = \"$F\" ]; then D=/; fi; fi ;;\n");
        b.append("esac\n");
        b.append("[ -n \"$D\" ] || D=/\n");
        b.append("mkdir -p \"$D\" || { echo 'MKDIR_FAILED'; exit 11; }\n");
        b.append("if [ -d \"$F\" ]; then echo 'TARGET_IS_DIRECTORY'; exit 17; fi\n");
        b.append("TMP=\"$D/.mhx-${F##*/}.tmp-$$\"\n");
        b.append("cleanup() { rm -f \"$TMP\"; }\n");
        b.append("trap cleanup EXIT\n");
        b.append("[ -r \"$S\" ] || { echo 'SOURCE_NOT_READABLE'; exit 12; }\n");
        b.append("cat \"$S\" > \"$TMP\" || { echo 'WRITE_FAILED'; exit 12; }\n");
        b.append("ACTUAL=$(wc -c < \"$TMP\" | tr -d ' ')\n");
        b.append("[ \"$ACTUAL\" = \"$EXPECTED\" ] || { echo 'SIZE_MISMATCH'; exit 13; }\n");
        b.append("chattr -i \"$F\" 2>/dev/null || true\n");
        b.append("chmod 0644 \"$TMP\" 2>/dev/null || true\n");
        b.append("OWNER=$(stat -c %u:%g \"$F\" 2>/dev/null || stat -c %u:%g \"$D\" 2>/dev/null || true)\n");
        b.append("[ -z \"$OWNER\" ] || chown \"$OWNER\" \"$TMP\" 2>/dev/null || true\n");
        b.append("if command -v restorecon >/dev/null 2>&1; then restorecon \"$TMP\" 2>/dev/null || true; fi\n");
        b.append("mv -f \"$TMP\" \"$F\" || { echo 'REPLACE_FAILED'; exit 15; }\n");
        b.append("[ ! -e \"$TMP\" ] || { echo 'REPLACE_FAILED'; exit 15; }\n");
        b.append("[ ! -d \"$F\" ] || { echo 'TARGET_IS_DIRECTORY'; exit 17; }\n");
        b.append("if command -v restorecon >/dev/null 2>&1; then restorecon \"$F\" 2>/dev/null || true; fi\n");
        b.append("FINAL=$(wc -c < \"$F\" | tr -d ' ')\n");
        b.append("if [ \"$FINAL\" != \"$EXPECTED\" ]; then echo 'FINAL_VERIFY_FAILED'; exit 16; fi\n");
        b.append("if command -v cmp >/dev/null 2>&1; then cmp -s \"$S\" \"$F\" || { echo 'FINAL_VERIFY_FAILED'; exit 16; }; fi\n");
        b.append("echo \"MHX_DEPLOY_OK:$F\"\n");
        return b.toString();
    }

    /* Returns true on success; sets lastError / lastTarget like the rest of this class. */
    private boolean deployExactFile(File src, String rawTarget, String rawName) {
        long want = src.length();
        if (want <= 0L) return fail("Paste fail: source file khali hai");
        String target = normPath(rawTarget);
        if (target.isEmpty() || !target.startsWith("/")) return fail("Paste fail: target must be an absolute path");
        if (target.length() > 400) return fail("Paste fail: path bohot lamba hai");
        for (int i = 0; i < target.length(); i++) if (target.charAt(i) < 32) return fail("Paste fail: path galat hai");

        String name = exactName(rawName);
        if (name == null) return fail("Paste fail: invalid target filename");
        SecureStore.beforeWrite(stripSlash(target) + "/" + name);   // START..STOP session: keep the original for the Stop restore

        src.setReadable(true, false);
        synchronized (zxLogBuf) {
            zxLogBuf.append("REPLACE_REQUEST(exact) sourceBytes=").append(want)
                    .append(" configuredPath=").append(target)
                    .append(" fileName=").append(name).append("\n");
        }
        List<String> paths = new ArrayList<String>();
        paths.add(target);
        String rp = realPathOf(target);
        if (rp != null && !rp.equals(target)) paths.add(rp);
        int[] modes = {1, 0, 2, 3};   // --mount-master first (global namespace), then plain su, -M, nsenter

        String last = "Root dile file boshano jayni";
        for (String path : paths) {
            String script = exactScript(src.getAbsolutePath(), path, name, want);
            for (int m : modes) {
                Sh r = runSuMode(m, script, 300000L);
                if (r.code == 0 && r.out.contains("MHX_DEPLOY_OK:")) {
                    String fin = r.out.substring(r.out.indexOf("MHX_DEPLOY_OK:") + 14).split("\\r?\\n")[0].trim();
                    lastTarget = fin.indexOf('/') >= 0
                            ? lastSeg(fin.substring(0, fin.lastIndexOf('/'))) + "/" + fin.substring(fin.lastIndexOf('/') + 1)
                            : name;
                    synchronized (zxLogBuf) {
                        zxLogBuf.append("REPLACE_SUCCESS exactTarget=").append(fin)
                                .append(" sourceBytes=").append(want).append(" mode=").append(m).append("\n");
                    }
                    return true;
                }
                if (r.code == 124 || "timeout".equals(r.err)) last = "Root command timeout";
                else if (r.out.contains("MKDIR_FAILED")) last = "Folder banano/access kora jayni: " + path;
                else if (r.out.contains("WRITE_FAILED") || r.out.contains("SOURCE_NOT_READABLE")) last = "Root shell downloaded file porte/likhte parenni";
                else if (r.out.contains("SIZE_MISMATCH")) last = "Copy kora file-er size mile ni";
                else if (r.out.contains("REPLACE_FAILED")) last = "Purano file replace kora jayni: " + path;
                else if (r.out.contains("FINAL_VERIFY_FAILED")) last = "Replace-er por verify fail";
                else if (r.out.contains("TARGET_IS_DIRECTORY")) last = "Destination folder, file na. Folder hole path-er shese / din";
                else last = "Paste fail (" + path + "): " + shortMsg(r.out.isEmpty() ? r.err : r.out);
                synchronized (zxLogBuf) {
                    zxLogBuf.append("EXACT_FAIL mode=").append(m).append(" path=").append(path)
                            .append(" code=").append(r.code).append(" -> ").append(last).append("\n");
                }
            }
        }
        return fail(last);
    }

    private boolean applyFromUrl(SwitchConfig cfg) {
        synchronized (APPLY_LOCK) { return applyFromUrl0(cfg); }
    }

    private boolean applyFromUrl0(SwitchConfig cfg) {
        if (cfg == null || cfg.url == null || cfg.url.isEmpty()) return fail("ZIP URL khali (admin mein SAVE SWITCHES karo)");
        synchronized (zxLogBuf) {
            zxLogBuf.setLength(0);
            zxLogBuf.append("SWITCH=").append(cfg.id).append(" URL=").append(cfg.url)
                    .append(" DEST=").append(cfg.destPath).append(" FILE=").append(cfg.fileName).append("\n");
        }
        // DEVICE FIX: naya apply = purana mode cache reset (har device fresh detect kare)
        dirModeCache.clear();
        globalMode = -1;
        if (!isRootReady()) { flushZxLog(); return fail("Root nahi mila"); }

        File dlFile = null, extractDir = null;
        try {
            File extCache = getCacheDir();
            lastDispName = "";

            dlFile = new File(extCache, "dl_" + System.currentTimeMillis() + ".bin");
            if (dlFile.exists()) dlFile.delete();

            boolean ok = false;
            File pre = FileSync.cached(this, cfg.url);
            if (pre != null) {
                // downloaded at START: just copy from the local cache (no network needed)
                try { copyFile(pre, dlFile); ok = dlFile.length() == pre.length(); } catch (Throwable ce) { ok = false; }
                String nm0 = FileSync.cachedName(this, cfg.url);
                if (ok && nm0 != null && !nm0.isEmpty()) lastDispName = nm0;
                synchronized (zxLogBuf) { zxLogBuf.append("CACHE HIT ").append(pre.getName()).append(" ok=").append(ok).append("\n"); }
            }
            if (!ok) ok = downloadFile(cfg.url, dlFile);
            if (!ok || !dlFile.exists() || dlFile.length() < 1) {
                if (dlFile.exists()) dlFile.delete();
                return fail(lastError.isEmpty() ? "Download fail" : lastError);
            }

            // File-1 behaviour: admin path + file name -> paste the downloaded file AS-IS at exactly that path.
            if (!"FILE_CODE".equals(cfg.updateMode) && useExactFileDeploy(cfg, dlFile)) {
                String nmx = cfg.fileName == null ? "" : cfg.fileName.trim();
                if (nmx.isEmpty()) nmx = cleanDerivedName(lastDispName);
                if (nmx.isEmpty()) nmx = cleanDerivedName(nameFromUrl(cfg.url));
                return deployExactFile(dlFile, resolveDestinationPath(cfg), nmx);
            }

            String[] dest = splitDest(cfg);
            String dir = dest[0];
            String forced = dest[1];
            if ("FILE_CODE".equals(cfg.updateMode)) {
                // In combined mode the Path ID is always a destination folder; keep every archive filename unchanged.
                dir = stripSlash(normPath(cfg.destPath));
                forced = null;
                if (dir.length() == 0) throw new Exception("PATH ID / destination folder is empty");
            }

            if (forced != null && (cfg.fileName == null || cfg.fileName.trim().isEmpty())) {
                String full = stripSlash(resolveDestinationPath(cfg));
                if (rootIsDir(full)) { dir = full; forced = null; }
            }
            if (forced == null && !"FILE_CODE".equals(cfg.updateMode)) {
                // Path has no trailing "/" and no extension, but it is an existing FILE on the phone -> replace exactly that file.
                String rawP = resolveDestinationPath(cfg);
                String full = stripSlash(rawP);
                if (!rawP.endsWith("/") && full.length() > 1 && !rootIsDir(full)
                        && sh("[ -f " + sq(full) + " ] && echo ZX_FILE", 20000L).out.contains("ZX_FILE")) {
                    int sl = full.lastIndexOf('/');
                    forced = full.substring(sl + 1);
                    dir = sl > 0 ? full.substring(0, sl) : "/";
                }
            }

            extractDir = new File(extCache, "ext_" + System.currentTimeMillis());
            deleteRecursive(extractDir);
            extractDir.mkdirs();

            if (isZipFile(dlFile)) {
                unzip(dlFile, extractDir);
            } else {
                String nm = forced;
                if (nm == null || nm.isEmpty()) nm = lastDispName;
                if (nm == null || nm.isEmpty()) nm = nameFromUrl(cfg.url);
                copyFile(dlFile, new File(extractDir, nm));
                forced = null; // naam already set
            }
            if ("FILE_CODE".equals(cfg.updateMode)) {
                int patched = replaceCodeInExtractedFiles(extractDir, cfg);
                synchronized (zxLogBuf) { zxLogBuf.append("FILE_CODE matches=").append(patched).append("; preserving archive file names\n"); }
            }
            return copyAllFilesToDestination(extractDir, dir, forced);

        } catch (Throwable t) {
            t.printStackTrace();
            return fail("Error: " + t.getClass().getSimpleName() + " " + t.getMessage());
        } finally {
            synchronized (zxLogBuf) { zxLogBuf.append("RESULT lastError=").append(lastError).append(" target=").append(lastTarget).append("\n"); }
            flushZxLog();
            if (dlFile != null) try { dlFile.delete(); } catch (Exception ignored) {}
            if (extractDir != null) deleteRecursive(extractDir);
        }
    }

    private boolean isZipFile(File f) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            byte[] b = new byte[4];
            int n = in.read(b);
            return n == 4 && b[0] == 0x50 && b[1] == 0x4B && (b[2] == 0x03 || b[2] == 0x05 || b[2] == 0x07);
        } catch (Throwable t) {
            return false;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
        }
    }

    private String nameFromUrl(String url) {
        try {
            String path = new URL(url.trim()).getPath();
            int s = path.lastIndexOf('/');
            String seg = Uri.decode(s >= 0 ? path.substring(s + 1) : path);
            if (seg != null) {
                seg = seg.replace("/", "").replace("\\", "").trim();
                if (!seg.isEmpty()) return seg;
            }
        } catch (Throwable ignored) {}
        return "mod_file.bin";
    }

    private String nameFromDisposition(String cd) {
        try {
            if (cd == null) return "";
            String low = cd.toLowerCase();
            int i = low.indexOf("filename*=");
            if (i >= 0) {
                String v = cd.substring(i + 10).trim();
                int semi = v.indexOf(';');
                if (semi >= 0) v = v.substring(0, semi);
                int q = v.indexOf("''");
                if (q >= 0) v = v.substring(q + 2);
                v = Uri.decode(v.replace("\"", "")).trim();
                return v.replace("/", "").replace("\\", "");
            }
            i = low.indexOf("filename=");
            if (i >= 0) {
                String v = cd.substring(i + 9).trim();
                int semi = v.indexOf(';');
                if (semi >= 0) v = v.substring(0, semi);
                v = v.replace("\"", "").replace("'", "").trim();
                return v.replace("/", "").replace("\\", "");
            }
        } catch (Throwable ignored) {}
        return "";
    }

    /* ═══════════ UNIVERSAL DOWNLOADER (MediaFire / Dropbox / GitHub / GDrive) ═══════════ */
    private boolean downloadFile(String urlStr, File outFile) {
        try {
            String currentUrl = normalizeUrl(urlStr);
            if (currentUrl == null) return false;

            int hops = 0;

            while (hops++ < 12) {
                HttpURLConnection conn = null;
                try {
                    URL u = new URL(currentUrl);
                    conn = (HttpURLConnection) u.openConnection();
                    conn.setConnectTimeout(30000);
                    conn.setReadTimeout(90000);
                    conn.setInstanceFollowRedirects(false);
                    conn.setUseCaches(false);
                    conn.setRequestProperty("User-Agent",
                            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36");
                    conn.setRequestProperty("Accept", "*/*");
                    conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
                    conn.setRequestProperty("Accept-Encoding", "identity");
                    conn.setRequestProperty("Connection", "keep-alive");

                    int code = conn.getResponseCode();

                    if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                        String loc = conn.getHeaderField("Location");
                        conn.disconnect();
                        if (loc == null || loc.isEmpty()) return false;

                        if (loc.startsWith("/")) {
                            URL base = new URL(currentUrl);
                            loc = base.getProtocol() + "://" + base.getHost() + loc;
                        }
                        currentUrl = loc;
                        continue;
                    }

                    if (code != 200 && code != 206) {
                        lastError = "Download HTTP " + code + " (URL check karo)";
                        conn.disconnect();
                        return false;
                    }

                    String ctype = conn.getContentType();
                    boolean isHtml = ctype != null &&
                            (ctype.toLowerCase().contains("text/html") ||
                             ctype.toLowerCase().contains("application/xhtml"));

                    if (isHtml) {
                        String html = readStream(conn.getInputStream());
                        conn.disconnect();

                        String direct = extractDirectLink(html, currentUrl);
                        if (direct != null && !direct.equals(currentUrl)) {
                            currentUrl = direct;
                            continue;
                        }
                        lastError = "URL direct file nahi, HTML page aaya";
                        return false;
                    }

                    String disp = nameFromDisposition(conn.getHeaderField("Content-Disposition"));
                    if (disp.isEmpty()) {
                        try {
                            String fromFinal = nameFromUrl(currentUrl);
                            if (fromFinal != null && !fromFinal.equals("mod_file.bin")) disp = fromFinal;
                        } catch (Throwable ignored) {}
                    }
                    lastDispName = disp;

                    long expected = -1L;
                    try {
                        String cl = conn.getHeaderField("Content-Length");
                        if (cl != null) expected = Long.parseLong(cl.trim());
                    } catch (Throwable ignored) {}

                    InputStream is = conn.getInputStream();
                    FileOutputStream fos = new FileOutputStream(outFile);
                    byte[] buf = new byte[65536];
                    int len; long total = 0;
                    while ((len = is.read(buf)) > 0) {
                        fos.write(buf, 0, len);
                        total += len;
                    }
                    fos.flush(); fos.close(); is.close();
                    conn.disconnect();

                    if (expected >= 0 && total != expected) {
                        lastError = "Download adhura (size mismatch)";
                        outFile.delete();
                        return false;
                    }
                    return total > 0;

                } catch (Throwable inner) {
                    inner.printStackTrace();
                    lastError = "Net: " + inner.getClass().getSimpleName() + " " + inner.getMessage();
                    if (conn != null) try { conn.disconnect(); } catch (Throwable ignored) {}
                    return false;
                }
            }
            return false;

        } catch (Throwable t) {
            t.printStackTrace();
            return false;
        }
    }

    private String normalizeUrl(String url) {
        if (url == null) return null;
        url = url.trim();
        if (url.isEmpty()) return null;

        if (url.contains("github.com/") && url.contains("/blob/")) {
            url = url.replace("github.com/", "raw.githubusercontent.com/")
                     .replace("/blob/", "/");
        }
        if (url.contains("gist.github.com/") && !url.contains("/raw")) {
            url = url.replaceAll("/+$", "") + "/raw";
        }

        if (url.contains("dropbox.com")) {
            if (url.contains("dl=0")) url = url.replace("dl=0", "dl=1");
            else if (!url.contains("dl=1") && !url.contains("raw=1")) {
                url = url + (url.contains("?") ? "&" : "?") + "dl=1";
            }
        }

        if (url.contains("drive.google.com/file/d/")) {
            try {
                String id = url.substring(url.indexOf("/d/") + 3);
                if (id.contains("/")) id = id.substring(0, id.indexOf("/"));
                if (id.contains("?")) id = id.substring(0, id.indexOf("?"));
                url = "https://drive.google.com/uc?export=download&id=" + id;
            } catch (Throwable ignored) {}
        }
        return url;
    }

    private String extractDirectLink(String html, String baseUrl) {
        if (html == null || html.isEmpty()) return null;

        try {
            String lower = html.toLowerCase();

            int btnIdx = lower.indexOf("downloadbutton");
            if (btnIdx > 0) {
                String link = findHrefNear(html, btnIdx);
                if (link != null && link.startsWith("http")) return link;
            }
            int mf = lower.indexOf("download.mediafire.com");
            if (mf > 0) {
                String link = findHrefNear(html, mf);
                if (link != null && link.startsWith("http")) return link;
                int httpIdx = html.lastIndexOf("http", mf);
                if (httpIdx >= 0) {
                    int end = html.indexOf("\"", mf);
                    int end2 = html.indexOf("'", mf);
                    if (end2 > 0 && (end < 0 || end2 < end)) end = end2;
                    if (end > httpIdx) return html.substring(httpIdx, end);
                }
            }

            int db = lower.indexOf("dl.dropboxusercontent.com");
            if (db > 0) {
                String link = findHrefNear(html, db);
                if (link != null) return link;
                int httpIdx = html.lastIndexOf("http", db);
                if (httpIdx >= 0) {
                    int end = html.indexOf("\"", db);
                    if (end > httpIdx) return html.substring(httpIdx, end);
                }
            }

            int mr = lower.indexOf("http-equiv=\"refresh\"");
            if (mr > 0) {
                int uIdx = lower.indexOf("url=", mr);
                if (uIdx > 0) {
                    int start = uIdx + 4;
                    char q = html.charAt(start);
                    int end;
                    if (q == '"' || q == '\'') { start++; end = html.indexOf(q, start); }
                    else end = html.indexOf(">", start);
                    if (end > start) {
                        String link = html.substring(start, end).trim();
                        if (link.startsWith("http")) return link;
                    }
                }
            }

            String[] jsKeys = {"window.location.href", "location.href", "window.location"};
            for (String key : jsKeys) {
                int ji = lower.indexOf(key.toLowerCase());
                if (ji > 0) {
                    int httpIdx = html.indexOf("http", ji);
                    if (httpIdx > 0 && httpIdx - ji < 200) {
                        int end = html.indexOf("\"", httpIdx);
                        int end2 = html.indexOf("'", httpIdx);
                        if (end2 > 0 && (end < 0 || end2 < end)) end = end2;
                        if (end > httpIdx) {
                            String link = html.substring(httpIdx, end);
                            if (link.length() < 2000) return link;
                        }
                    }
                }
            }

            String[] exts = {".zip", ".rar", ".7z", ".tar"};
            for (String ext : exts) {
                int idx = 0;
                while ((idx = lower.indexOf(ext, idx)) >= 0) {
                    int httpIdx = html.lastIndexOf("http", idx);
                    if (httpIdx >= 0) {
                        int end = idx + ext.length();
                        while (end < html.length()) {
                            char c = html.charAt(end);
                            if (c == '"' || c == '\'' || c == '<' || c == '>' || c == ' ' || c == '\n') break;
                            end++;
                        }
                        String link = html.substring(httpIdx, end);
                        if (link.contains("://") && link.length() < 2000) return link;
                    }
                    idx += ext.length();
                }
            }

        } catch (Throwable t) {
            t.printStackTrace();
        }
        return null;
    }

    private String findHrefNear(String html, int index) {
        try {
            int back = Math.max(0, index - 800);
            int fwd  = Math.min(html.length(), index + 800);
            String region = html.substring(back, fwd);

            int h1 = region.lastIndexOf("href=\"");
            int h2 = region.lastIndexOf("href='");
            int hrefIdx = Math.max(h1, h2);
            if (hrefIdx < 0) {
                int h3 = region.indexOf("href=\"");
                int h4 = region.indexOf("href='");
                if (h3 < 0) hrefIdx = h4;
                else if (h4 < 0) hrefIdx = h3;
                else hrefIdx = Math.min(h3, h4);
            }
            if (hrefIdx < 0) return null;

            char quote = region.charAt(hrefIdx + 5);
            int start = hrefIdx + 6;
            int end = region.indexOf(quote, start);
            if (end <= start) return null;

            String link = region.substring(start, end);
            if (link.startsWith("http")) return link;
            if (link.startsWith("//")) return "https:" + link;
        } catch (Throwable ignored) {}
        return null;
    }

    private String readStream(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int len;
        while ((len = is.read(buf)) > 0) bos.write(buf, 0, len);
        is.close();
        return new String(bos.toByteArray(), "UTF-8");
    }

    /* ═══════════ UNZIP ═══════════ */
    private void unzip(File zipFile, File targetDir) throws Exception {
        ZipInputStream zis = new ZipInputStream(new FileInputStream(zipFile));
        ZipEntry entry; byte[] buf = new byte[8192];
        String base = targetDir.getCanonicalPath() + File.separator;
        while ((entry = zis.getNextEntry()) != null) {
            File outFile = new File(targetDir, entry.getName());
            if (!outFile.getCanonicalPath().startsWith(base)) continue;
            if (entry.isDirectory()) outFile.mkdirs();
            else {
                outFile.getParentFile().mkdirs();
                FileOutputStream fos = new FileOutputStream(outFile);
                int len; while ((len = zis.read(buf)) > 0) fos.write(buf, 0, len);
                fos.close();
            }
            zis.closeEntry();
        }
        zis.close();
    }

    /* ═══════════ ROOT PASTE / REPLACE ═══════════ */
    private boolean copyAllFilesToDestination(File srcDir, String destDir, String forcedName) {
        List<File> allFiles = new ArrayList<File>();
        collectFiles(srcDir, allFiles);
        if (allFiles.isEmpty()) return fail("ZIP khali, koi file nahi mili");

        if (!isRootReady()) return fail("Root nahi mila");

        String dir = stripSlash(destDir);
        if (dir.isEmpty()) return fail("Path khali");

        String base = srcDir.getAbsolutePath();
        boolean single = allFiles.size() == 1;

        // (V5) The target app is NOT force-stopped any more: the file is replaced by atomic rename, exactly like File-1.

        for (File f : allFiles) {
            try { f.setReadable(true, false); } catch (Throwable ignored) {}

            String name = f.getName();
            String targetDir = dir;

            if (single && forcedName != null && !forcedName.isEmpty()) {
                name = forcedName;
            } else {
                String parent = f.getParentFile() == null ? "" : f.getParentFile().getAbsolutePath();
                if (parent.length() > base.length()) {
                    String rel = parent.substring(base.length()).replace("\\", "/");
                    if (!rel.startsWith("/")) rel = "/" + rel;
                    targetDir = dir + rel;
                }
            }

            synchronized (zxLogBuf) {
                zxLogBuf.append("REPLACE_REQUEST sourceName=").append(f.getName())
                        .append(" targetName=").append(name)
                        .append(" targetDir=").append(targetDir).append("\n");
            }
            // The admin-configured target name/path is authoritative. The uploaded
            // file's own name is irrelevant for a single-file upload; rootPaste stages
            // beside the destination and atomically mv -f replaces the old file,
            // regardless of its previous size. Do not use an unverified fallback.
            String dst = rootPaste(f.getAbsolutePath(), targetDir, name);
            if (dst == null) return false;
            synchronized (zxLogBuf) {
                zxLogBuf.append("REPLACE_SUCCESS exactTarget=").append(dst)
                        .append(" sourceBytes=").append(f.length()).append("\n");
            }
        }

        // FIX: global "sync" hata diya (poore storage ko flush karke game ko atkata tha).
        return true;
    }

    private String pkgFromPath(String path) {
        try {
            String[] marks = {"/Android/data/", "/Android/obb/", "/Android/media/", "/data/data/", "/data/user/0/"};
            for (String m : marks) {
                int i = path.indexOf(m);
                if (i >= 0) {
                    String rest = path.substring(i + m.length());
                    int s = rest.indexOf('/');
                    String pkg = s >= 0 ? rest.substring(0, s) : rest;
                    if (pkg.contains(".")) return pkg;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private void collectFiles(File dir, List<File> out) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isFile()) out.add(f);
            else if (f.isDirectory()) collectFiles(f, out);
        }
    }

    private void copyFile(File src, File dst) throws Exception {
        InputStream in = new FileInputStream(src);
        OutputStream out = new FileOutputStream(dst);
        byte[] buf = new byte[65536]; int len;
        while ((len = in.read(buf)) > 0) out.write(buf, 0, len);
        out.flush(); out.close(); in.close();
    }

    private void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] ch = f.listFiles();
            if (ch != null) for (File c : ch) deleteRecursive(c);
        }
        f.delete();
    }

    private void deleteFromDestination(SwitchConfig cfg) {
        if (cfg == null) return;
        final List<String> files = new ArrayList<String>(cfg.deleteFiles);
        final String[] dest = splitDest(cfg);
        if (files.isEmpty() && dest[1] != null && !dest[1].isEmpty()) files.add(dest[1]);
        final String destPath = dest[0];
        io.execute(new Runnable() {
            @Override public void run() {
                try {
                    if (files.isEmpty()) return;
                    if (!isRootReady()) return;

                    String dir = stripSlash(destPath);

                    String alt = toDataMedia(dir);
                    for (String fn : files) {
                        sh("chattr -i " + sq(dir + "/" + fn) + " 2>/dev/null; rm -f " + sq(dir + "/" + fn), 30000L);
                        if (alt != null) sh("rm -f " + sq(alt + "/" + fn), 30000L);
                        try { RootUtil.remove(dir + "/" + fn); } catch (Throwable ignored) {}
                    }
                } catch (Throwable ignored) {}
            }
        });
    }

    /* ═══════════ ANIMATIONS ═══════════ */
    private void startPulseAnimation() {
        // Intentionally no continuous animation: overlay responsive rehta hai.
    }

    private void stopPulseAnimation() {
        try {
            if (pulseAnimator != null) { pulseAnimator.cancel(); pulseAnimator = null; }
            if (icon != null) icon.setAlpha(1f);
        } catch (Throwable ignored) {}
    }

    private void animateIconTap() {
        // Tap response immediate.
    }

    private void animateOpenPanel() {
        linear1.animate().cancel();
        linear1.setVisibility(View.VISIBLE);
        linear1.setAlpha(1f);
        linear1.setScaleX(1f);
        linear1.setScaleY(1f);
    }

    private void animateClosePanel(final Runnable onEnd) {
        linear1.animate().cancel();
        linear1.animate().alpha(0f)
            .setDuration(90)
            .withEndAction(new Runnable() {
                @Override public void run() {
                    linear1.setVisibility(View.GONE);
                    linear1.setAlpha(1f); linear1.setScaleX(1f); linear1.setScaleY(1f);
                    if (onEnd != null) onEnd.run();
                }
            }).start();
    }

    private void animateInfoPanel(final boolean show) {
        if (show) {
            if (switchContainer != null) switchContainer.setVisibility(View.GONE);
            updateInfoButtonText(true);

            linear_info_panel.setVisibility(View.VISIBLE);
            linear_info_panel.setAlpha(0f);
            linear_info_panel.setTranslationY(-20f);
            linear_info_panel.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(250)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        } else {
            linear_info_panel.animate()
                    .alpha(0f)
                    .translationY(-20f)
                    .setDuration(200)
                    .withEndAction(new Runnable() {
                        @Override public void run() {
                            linear_info_panel.setVisibility(View.GONE);
                            linear_info_panel.setAlpha(1f);
                            linear_info_panel.setTranslationY(0f);

                            if (switchContainer != null) {
                                switchContainer.setVisibility(View.VISIBLE);
                                switchContainer.setAlpha(0f);
                                switchContainer.animate().alpha(1f).setDuration(200).start();
                            }

                            updateInfoButtonText(false);
                        }
                    })
                    .start();
        }

        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() {
                try { windowManager.updateViewLayout(floatingView, params); }
                catch (Throwable ignored) {}
            }
        }, 300);
    }

    private void updateInfoButtonText(boolean isInfoOpen) {
        try {
            infoVisible = isInfoOpen;
            updateTabAppearance();
            if (info_btn_icon != null) {
                info_btn_icon.setText(isInfoOpen ? "\u2190" : "\u24D8");
            }
            if (info_btn_label != null) {
                info_btn_label.setText(isInfoOpen ? "BACK TO MENU" : "ACCOUNT INFO");
            }
            if (info_btn_arrow != null) {
                info_btn_arrow.setText(isInfoOpen ? "" : "\u203A");
            }
        } catch (Throwable ignored) {}
    }

    private void animateRow(View v) {
        try {
            final View fv = v;
            fv.animate().scaleX(1.03f).scaleY(1.03f).setDuration(100)
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        fv.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                    }
                })
                .start();
        } catch (Throwable ignored) {}
    }

    /* ═══════════ USER INFO ═══════════ */
    private void loadUserInfo() {
        String user   = KEY.getString("username", "Unknown");
        String expiry = KEY.getString("validity", "--");

        if (info_user != null)    info_user.setText("User: " + user);
        if (footerUser != null)   footerUser.setText("User: " + user);
        if (info_status != null)  info_status.setText("Status: Active");
        if (info_expiry != null)  info_expiry.setText("Expiry: " + (expiry == null || expiry.isEmpty() ? "--" : expiry));
        if (info_android != null) info_android.setText("Android: " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        if (info_device != null)  info_device.setText("Device: " + Build.MANUFACTURER + " " + Build.MODEL);

        if (info_shizuku != null) {
            info_shizuku.setText("Root: Checking...");
            info_shizuku.setTextColor(0xFFFFC107);
        }
    }

    /* ═══════════ CLICK LISTENERS ═══════════ */
    private void setupClickListeners() {
        linear_minimize.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                animateRow(v);
                new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                    @Override public void run() { closeFloatingMenu(); }
                }, 100);
            }
        });

        linear_close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                animateRow(v);
                new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                    @Override public void run() { stopSelf(); }
                }, 150);
            }
        });

        if (headerClose != null) {
            headerClose.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    animateRow(v);
                    new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                        @Override public void run() { stopSelf(); }
                    }, 150);
                }
            });
        }

        icon.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                animateIconTap();
                new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                    @Override public void run() { openFloatingMenu(); }
                }, 120);
            }
        });
    }

    /* ═══════════ DRAG ═══════════ */
    private void setupTouchListeners() {
        icon.setOnTouchListener(new DragTouchListener(true));
        linear1.setOnTouchListener(new DragTouchListener(false));
    }

    private class DragTouchListener implements View.OnTouchListener {
        private final boolean openOnTap;
        private int ix, iy; private float tx, ty;
        private boolean dragging = false;
        private final int SLOP = 10;

        DragTouchListener(boolean t) { openOnTap = t; }

        @Override public boolean onTouch(View v, MotionEvent e) {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    ix = params.x; iy = params.y;
                    tx = e.getRawX(); ty = e.getRawY();
                    dragging = false;
                    stopPulseAnimation();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = Math.abs(e.getRawX() - tx);
                    float dy = Math.abs(e.getRawY() - ty);
                    if (dx > SLOP || dy > SLOP) {
                        dragging = true;
                        int nextX = ix + (int)(e.getRawX() - tx);
                        int nextY = iy + (int)(e.getRawY() - ty);
                        if (Math.abs(nextX - params.x) >= 2 || Math.abs(nextY - params.y) >= 2) {
                            params.x = nextX;
                            params.y = nextY;
                            try { windowManager.updateViewLayout(floatingView, params); }
                            catch (Exception ignored) {}
                        }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (openOnTap && !dragging) openFloatingMenu();
                    if (icon.getVisibility() == View.VISIBLE) startPulseAnimation();
                    return dragging;
            }
            return false;
        }
    }

    private void openFloatingMenu() {
        if (panelOpen) return; // tap par ye do baar bulaya jata hai, dusri baar ignore
        panelOpen = true;
        stopPulseAnimation();
        animateOpenPanel();
        icon.setVisibility(View.GONE);
        infoVisible = false;
        updateInfoButtonText(false);
        if (linear_info_panel != null) linear_info_panel.setVisibility(View.GONE);
        if (switchContainer != null) switchContainer.setVisibility(View.VISIBLE);
        settleGate();

        // FIX (main): FLAG_NOT_FOCUSABLE ab hamesha rehta hai -> neeche wala app/game stuck nahi hoga.
        params.flags = FLAGS_OPEN;
        try { windowManager.updateViewLayout(floatingView, params); }
        catch (Exception ignored) {}
    }

    private void closeFloatingMenu() {
        panelOpen = false;
        cancelGateAnimations();
        animateClosePanel(new Runnable() {
            @Override public void run() {
                settleGate();
                icon.setVisibility(View.VISIBLE);
                icon.setAlpha(0f); icon.setScaleX(0.5f); icon.setScaleY(0.5f);
                icon.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(300).setInterpolator(new OvershootInterpolator(2f))
                    .withEndAction(new Runnable() {
                        @Override public void run() { startPulseAnimation(); }
                    }).start();
            }
        });
        infoVisible = false;
        updateInfoButtonText(false);
        if (linear_info_panel != null) linear_info_panel.setVisibility(View.GONE);
        if (switchContainer != null) switchContainer.setVisibility(View.VISIBLE);

        params.flags = FLAGS_COLLAPSED;
        try { windowManager.updateViewLayout(floatingView, params); }
        catch (Exception ignored) {}
    }

    /* ═══════════ SESSION WATCH (server decides: expired / banned / key deleted) ═══════════ */
    private final Handler sessionHandler = new Handler(Looper.getMainLooper());
    private boolean sessionRunning = false;

    private void startSessionWatch() {
        LegendNet.expiredHook = new Runnable() {
            @Override public void run() {
                try { toastError("Key expired or blocked — login again"); } catch (Throwable ignored) {}
                stopSelf();
            }
        };
        sessionRunning = true;
        try {
            int secs = getSharedPreferences(LegendNet.PREF, MODE_PRIVATE).getInt("floatSecs", 0);
            if (secs > 0) sessionHandler.postDelayed(new Runnable() { @Override public void run() { hideAndFinish(); } }, secs * 1000L);
        } catch (Throwable ignored) {}
        sessionHandler.postDelayed(new Runnable() {
            @Override public void run() {
                if (!sessionRunning) return;
                io.execute(new Runnable() { @Override public void run() { LegendNet.checkMe(); } });
                sessionHandler.postDelayed(this, 60000L);
            }
        }, 20000L);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        svcDestroyed = true;
        sessionRunning = false;
        sessionHandler.removeCallbacksAndMessages(null);
        LegendNet.expiredHook = null;
        stopPulseAnimation();
        cancelGateAnimations();
        clearAllToasts();
        try { io.shutdown(); } catch (Throwable ignored) {}
        try { if (globalRef != null && globalListener != null) globalRef.removeEventListener(globalListener); } catch (Throwable ignored) {}
        try { if (switchesRef != null && switchesListener != null) switchesRef.removeEventListener(switchesListener); } catch (Throwable ignored) {}
        if (floatingView != null && windowManager != null) {
            try { windowManager.removeView(floatingView); } catch (Exception ignored) {}
        }
        try { stopForeground(true); } catch (Throwable ignored) {}
    }
}
