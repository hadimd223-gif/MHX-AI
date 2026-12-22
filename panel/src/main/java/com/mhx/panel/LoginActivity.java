package com.mhx.panel;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.ClipboardManager;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.AsyncTask;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;
import androidx.appcompat.app.AppCompatActivity;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.ValueEventListener;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;

public class LoginActivity extends AppCompatActivity {

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private LinearLayout cardContainer;
    private EditText etAccessKey;
    private Button btnLogin, btnGetKey, btnGetTelegram, btnPasteKey, btnSaveKey;
    private WebView webViewBg;
    private VideoView bgVideoView;
    private String currentVideoUrl = "";
    private boolean videoPrepared = false;
    private boolean videoWasPlaying = false;
    private ImageView heroLogo;
    private TextView tvWelcome, tvTitle, tvSubtitle, tvFooter;
    private DatabaseReference dbRoot;
    private SharedPreferences cache;
    private ObjectAnimator floatAnim;

    // Typewriter animation state (admin text is always "written" on screen)
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final HashMap<TextView, Runnable> typing = new HashMap<>();
    private final HashMap<TextView, String> typed = new HashMap<>();

    // Background music
    private MediaPlayer bgMusic;
    private boolean musicStarted = false;
    private boolean musicPreparing = false;
    private String currentSongUrl = "";

    private File logoCacheFile;

    // Get Free: claim the same server-issued 24h key that is bound to this Android ID.
    private volatile boolean claimingFreeKey = false;
    private long claimFreeUntil = 0L;
    private final Handler freeKeyHandler = new Handler(Looper.getMainLooper());
    private final Runnable freeKeyPoll = new Runnable() {
        @Override public void run() {
            if (!claimingFreeKey) return;
            if (System.currentTimeMillis() > claimFreeUntil) {
                claimingFreeKey = false;
                Toast.makeText(LoginActivity.this, "Key claim timed out. Return to Get Free and try again.", Toast.LENGTH_LONG).show();
                return;
            }
            new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        org.json.JSONObject b = new org.json.JSONObject();
                        b.put("kind", "panel");
                        b.put("cid", "a:" + LegendNet.deviceId());
                        Object[] r = LegendNet.post("/api/short/claim", b, false);
                        if ((Integer) r[0] == 200) {
                            org.json.JSONObject j = new org.json.JSONObject((String) r[1]);
                            final String key = j.optString("key", "");
                            if (!key.isEmpty()) runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    claimingFreeKey = false;
                                    freeKeyHandler.removeCallbacks(freeKeyPoll);
                                    etAccessKey.setText(key);
                                    etAccessKey.setSelection(key.length());
                                    cache.edit().putString("savedAccessKey", key).apply();
                                    Toast.makeText(LoginActivity.this, "Your 24-hour device key is ready.", Toast.LENGTH_LONG).show();
                                }
                            });
                        }
                    } catch (Throwable ignored) {}
                    if (claimingFreeKey) freeKeyHandler.postDelayed(freeKeyPoll, 2500);
                }
            }).start();
        }
    };

    private void openPanelShortener() {
        claimingFreeKey = true;
        claimFreeUntil = System.currentTimeMillis() + 30L * 60L * 1000L;
        freeKeyHandler.removeCallbacks(freeKeyPoll);
        freeKeyHandler.postDelayed(freeKeyPoll, 1800);
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(LegendNet.base() + "/panelkey?kind=panel&c=" + Uri.encode("a:" + LegendNet.deviceId())));
            startActivity(i);
        } catch (Throwable e) {
            claimingFreeKey = false;
            freeKeyHandler.removeCallbacks(freeKeyPoll);
            Toast.makeText(this, "Shortener page could not be opened.", Toast.LENGTH_LONG).show();
        }
    }

    private String cfgLogoUrl = "";
    private String cfgWelcomeText = "LOGIN TO CONTINUE";
    private String cfgTitle = "M H X PANEL";
    private String cfgSubtitle = "";
    private String cfgFooter = "Secured by M H X PANEL";
    private String cfgLoginBtnText = "Login";
    private String cfgGetKeyBtnText = "GET FREE KEY";
    private String cfgGetTelegramBtnText = "GET KEY";
    private String cfgHintText = "Enter license key...";
    private String cfgLoadingText = "CHECKING...";
    private String cfgSuccessText = "LOGIN SUCCESS";
    private String cfgTelegramUsername = "";
    private String cfgTelegramMessage = "Hello, I need a key.";
    private String cfgSongUrl = "";
    private String cfgMediaMode = "audio";
    private String backgroundHtml = "";
    private String cfgCardBg = "#CC0A0714";
    private String cfgCardBorder = "#4C3A8A";
    private int cfgCardBorderWidth = 1;
    private int cfgCardRadius = 22;
    private String cfgWelcomeColor = "#B9B3D6";
    private String cfgTitleColor = "#ECEAF6";
    private String cfgSubtitleColor = "#A78BFA";
    private String cfgFooterColor = "#9A94B8";
    private String cfgBtnGradStart = "#6D28D9";
    private String cfgBtnGradEnd = "#A855F7";
    private String cfgBtnTextColor = "#FFFFFF";
    private int cfgBtnRadius = 26;
    private String cfgInputBg = "#0E0A1A";
    private String cfgInputBorder = "#4C3A8A";
    private String cfgInputTextColor = "#FFFFFF";
    private String cfgInputHintColor = "#8A84A8";

    // ==================== BACKGROUND (soft purple, light side animations) ====================
    private static final String BG_HTML = "<!DOCTYPE html><html><head>" +
            "<meta name='viewport' content='width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no'>" +
            "<style>" +
            "*{margin:0;padding:0;box-sizing:border-box;user-select:none}" +
            "html,body{width:100%;height:100%;overflow:hidden;position:fixed;background:#05030B}" +
            ".base{position:absolute;top:0;left:0;right:0;bottom:0;background:radial-gradient(ellipse at 50% 28%,#140C26 0%,#080512 55%,#030208 100%)}" +
            ".smoke{position:absolute;border-radius:50%;filter:blur(46px);opacity:.55}" +
            ".s1{width:70vw;height:38vh;left:-26vw;bottom:14vh;background:radial-gradient(ellipse,rgba(109,70,210,.30),transparent 70%);animation:driftA 16s ease-in-out infinite alternate}" +
            ".s2{width:64vw;height:34vh;right:-24vw;top:36vh;background:radial-gradient(ellipse,rgba(109,70,210,.24),transparent 70%);animation:driftB 19s ease-in-out infinite alternate}" +
            "@keyframes driftA{from{transform:translate(0,0) scale(.95)}to{transform:translate(8vw,-5vh) scale(1.1)}}" +
            "@keyframes driftB{from{transform:translate(0,0) scale(1.05)}to{transform:translate(-7vw,6vh) scale(.92)}}" +
            ".eg{position:absolute;top:0;bottom:0;width:14vw;background:linear-gradient(90deg,rgba(109,70,210,.16),transparent);animation:edgePulse 7s ease-in-out infinite alternate}" +
            ".eg.r{right:0;transform:scaleX(-1)}.eg.l{left:0}" +
            "@keyframes edgePulse{from{opacity:.35}to{opacity:1}}" +
            ".ln{position:absolute;height:1px;background:linear-gradient(90deg,transparent,rgba(139,108,235,.34),transparent)}" +
            ".ln i{position:absolute;top:-1px;left:-25%;width:22%;height:3px;border-radius:3px;opacity:0;background:linear-gradient(90deg,transparent,rgba(167,139,250,.9),transparent);animation:slide 7s linear infinite}" +
            "@keyframes slide{0%{left:-25%;opacity:0}15%{opacity:1}85%{opacity:1}100%{left:105%;opacity:0}}" +
            ".la{left:-2vw;top:40vh;width:46vh;transform-origin:left center;transform:rotate(-52deg)}" +
            ".lb{left:-2vw;top:66vh;width:58vh;transform-origin:left center;transform:rotate(-56deg)}" +
            ".ra{right:-2vw;top:12vh;width:44vh;transform-origin:right center;transform:rotate(-52deg)}" +
            ".rb{right:-2vw;top:50vh;width:34vh;transform-origin:right center;transform:rotate(-50deg)}" +
            ".lb i{animation-duration:9s;animation-delay:-3s}.ra i{animation-duration:8s;animation-delay:-5s}.rb i{animation-duration:10s;animation-delay:-1s}" +
            "canvas{position:absolute;top:0;left:0;width:100%;height:100%;z-index:3;pointer-events:none}" +
            ".vig{position:absolute;top:0;left:0;right:0;bottom:0;z-index:4;pointer-events:none;background:radial-gradient(ellipse at center,transparent 45%,rgba(0,0,0,.45) 100%)}" +
            "</style></head><body>" +
            "<div class='base'></div><div class='smoke s1'></div><div class='smoke s2'></div>" +
            "<div class='eg l'></div><div class='eg r'></div>" +
            "<div class='ln la'><i></i></div><div class='ln lb'><i></i></div><div class='ln ra'><i></i></div><div class='ln rb'><i></i></div>" +
            "<canvas id='bgCanvas'></canvas><div class='vig'></div>" +
            "<script>" +
            "var c=document.getElementById('bgCanvas'),x=c.getContext('2d'),w=0,h=0,dpr=Math.min(window.devicePixelRatio||1,1.5);" +
            "function resize(){w=window.innerWidth;h=window.innerHeight;c.width=w*dpr;c.height=h*dpr;x.setTransform(dpr,0,0,dpr,0,0)}resize();window.addEventListener('resize',resize);" +
            "function sideX(){var s=Math.random()*w*.2;return Math.random()<.5?s:w-s}" +
            "var P=[];for(var i=0;i<26;i++)P.push({x:sideX(),y:Math.random()*h,r:Math.random()*1.3+.5,v:.12+Math.random()*.22,p:Math.random()*6.28,d:(Math.random()-.5)*.2});" +
            "function draw(){requestAnimationFrame(draw);x.clearRect(0,0,w,h);" +
            "for(var i=0;i<P.length;i++){var a=P[i];a.y-=a.v;a.x+=a.d;a.p+=.02;if(a.y<-6){a.y=h+6;a.x=sideX()}" +
            "var al=.18+Math.sin(a.p)*.12;x.beginPath();x.arc(a.x,a.y,a.r,0,6.283);x.fillStyle='rgba(190,170,255,'+al+')';x.fill()}}" +
            "draw();</script></body></html>";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            getWindow().setStatusBarColor(Color.parseColor("#07040F"));
            getWindow().setNavigationBarColor(Color.parseColor("#07040F"));
        } catch (Exception ignored) { }
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);

        cache = getSharedPreferences("FIXAMODS_LOGIN_CFG", MODE_PRIVATE);
        loadFromCache();
        logoCacheFile = new File(getCacheDir(), "login_logo.png");

        FrameLayout rootLayout = new FrameLayout(this);
        rootLayout.setLayoutParams(new ViewGroup.LayoutParams(MATCH, MATCH));
        rootLayout.setBackgroundColor(Color.parseColor("#05030B"));

        buildBackground(rootLayout);
        buildContent(rootLayout);
        setContentView(rootLayout);

        backgroundHtml = BG_HTML;
        applyBackgroundMedia();
        applyConfigToUI();

        // Cached logo shows instantly, network refresh happens after
        if (logoCacheFile.exists()) {
            try {
                Bitmap cachedBmp = BitmapFactory.decodeFile(logoCacheFile.getAbsolutePath());
                if (cachedBmp != null) heroLogo.setImageBitmap(cachedBmp);
            } catch (Exception ignored) { }
        }
        if (cfgLogoUrl != null && cfgLogoUrl.length() > 0) loadLogoFromUrl(cfgLogoUrl);

        // Restore a previously saved key without submitting it
        String savedKey = cache.getString("savedAccessKey", "");
        if (savedKey != null && savedKey.length() > 0) {
            etAccessKey.setText(savedKey);
            etAccessKey.setSelection(etAccessKey.getText().length());
            btnSaveKey.setVisibility(View.VISIBLE);
        }

        etAccessKey.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (btnSaveKey == null) return;
                if (s != null && s.toString().trim().length() > 0) {
                    if (btnSaveKey.getVisibility() != View.VISIBLE) {
                        btnSaveKey.setAlpha(0f);
                        btnSaveKey.setVisibility(View.VISIBLE);
                        btnSaveKey.animate().alpha(1f).setDuration(180).start();
                    }
                } else {
                    btnSaveKey.animate().cancel();
                    btnSaveKey.setVisibility(View.GONE);
                }
            }
            @Override public void afterTextChanged(Editable s) { }
        });

        playEntrance();

        LegendNet.init(this);
        if (getSharedPreferences(LegendNet.PREF, MODE_PRIVATE).getLong("untilMs", 0) > System.currentTimeMillis()
                && LegendNet.token().length() > 0) {
            startActivity(new Intent(this, HomeActivity.class)); finish(); return;
        }
        dbRoot = FirebaseDatabase.getInstance().getReference();
        loadConfigFromAdmin();

        btnLogin.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(final View v) {
                v.animate().setStartDelay(0).scaleX(0.96f).scaleY(0.96f).setDuration(100).withEndAction(new Runnable() {
                    @Override public void run() {
                        v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(150).start();
                        performLogin();
                    }
                }).start();
            }
        });

        btnGetKey.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(final View v) {
                v.animate().setStartDelay(0).scaleX(0.96f).scaleY(0.96f).setDuration(100).withEndAction(new Runnable() {
                    @Override public void run() {
                        v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(150).start();
                        openPanelShortener();
                    }
                }).start();
            }
        });
        btnGetTelegram.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(final View v) {
                v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(100).withEndAction(new Runnable() {
                    @Override public void run() {
                        v.animate().scaleX(1f).scaleY(1f).setDuration(150).start();
                        openTelegram();
                    }
                }).start();
            }
        });

        btnPasteKey.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (clipboard != null && clipboard.hasPrimaryClip()
                            && clipboard.getPrimaryClip() != null
                            && clipboard.getPrimaryClip().getItemCount() > 0) {
                        CharSequence copied = clipboard.getPrimaryClip().getItemAt(0).coerceToText(LoginActivity.this);
                        if (copied != null && copied.toString().trim().length() > 0) {
                            etAccessKey.setText(copied.toString().trim());
                            etAccessKey.setSelection(etAccessKey.getText().length());
                            Toast.makeText(LoginActivity.this, "KEY PASTED", Toast.LENGTH_SHORT).show();
                        } else {
                            Toast.makeText(LoginActivity.this, "CLIPBOARD IS EMPTY", Toast.LENGTH_SHORT).show();
                        }
                    } else {
                        Toast.makeText(LoginActivity.this, "CLIPBOARD IS EMPTY", Toast.LENGTH_SHORT).show();
                    }
                } catch (Exception e) {
                    Toast.makeText(LoginActivity.this, "PASTE FAILED", Toast.LENGTH_SHORT).show();
                }
            }
        });

        btnSaveKey.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String keyToSave = etAccessKey.getText().toString().trim();
                if (keyToSave.length() == 0) {
                    Toast.makeText(LoginActivity.this, "ENTER KEY FIRST", Toast.LENGTH_SHORT).show();
                    return;
                }
                cache.edit().putString("savedAccessKey", keyToSave).apply();
                Toast.makeText(LoginActivity.this, "KEY SAVED", Toast.LENGTH_SHORT).show();
            }
        });
    }

    // ==================== UI BUILDING ====================
    private void buildBackground(FrameLayout root) {
        bgVideoView = new VideoView(this);
        bgVideoView.setLayoutParams(new FrameLayout.LayoutParams(MATCH, MATCH));
        bgVideoView.setBackgroundColor(Color.BLACK);
        bgVideoView.setMediaController(null);
        bgVideoView.setFocusable(false);
        bgVideoView.setFocusableInTouchMode(false);
        bgVideoView.setClickable(false);
        root.addView(bgVideoView);

        webViewBg = new WebView(this);
        webViewBg.setLayoutParams(new FrameLayout.LayoutParams(MATCH, MATCH));
        webViewBg.setBackgroundColor(Color.TRANSPARENT);
        webViewBg.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        webViewBg.setClickable(false);
        webViewBg.setFocusable(false);
        webViewBg.setFocusableInTouchMode(false);
        webViewBg.setLongClickable(false);
        webViewBg.setHapticFeedbackEnabled(false);

        WebSettings ws = webViewBg.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setSupportZoom(false);
        ws.setBuiltInZoomControls(false);
        ws.setDisplayZoomControls(false);
        ws.setLoadWithOverviewMode(false);
        ws.setUseWideViewPort(false);
        ws.setSupportMultipleWindows(false);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setTextZoom(100);
        ws.setMediaPlaybackRequiresUserGesture(false);
        webViewBg.setVerticalScrollBarEnabled(false);
        webViewBg.setHorizontalScrollBarEnabled(false);
        webViewBg.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webViewBg.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent event) { return true; }
        });
        root.addView(webViewBg);
    }

    private void buildContent(FrameLayout root) {
        ScrollView scroll = new ScrollView(this);
        scroll.setLayoutParams(new FrameLayout.LayoutParams(MATCH, MATCH));
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout col = new LinearLayout(this);
        col.setLayoutParams(new FrameLayout.LayoutParams(MATCH, MATCH));
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dpToPx(22), dpToPx(14), dpToPx(22), dpToPx(16));

        // --- Crown / logo (comes from the Admin logo URL) ---
        heroLogo = new ImageView(this);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dpToPx(220), dpToPx(150));
        hp.gravity = Gravity.CENTER_HORIZONTAL;
        heroLogo.setLayoutParams(hp);
        heroLogo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        heroLogo.setImageResource(android.R.drawable.sym_def_app_icon);
        col.addView(heroLogo);

        // --- Big title ---
        tvTitle = new TextView(this);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(WRAP, WRAP);
        tp.gravity = Gravity.CENTER_HORIZONTAL;
        tp.topMargin = dpToPx(2);
        tvTitle.setLayoutParams(tp);
        tvTitle.setTypeface(Typeface.create("sans-serif-black", Typeface.ITALIC));
        tvTitle.setIncludeFontPadding(false);
        tvTitle.setMaxLines(1);
        tvTitle.setPadding(0, 0, dpToPx(6), 0);
        tvTitle.setShadowLayer(dpToPx(5), 0, 0, 0x408B6CEB);
        spacing(tvTitle, 0.02f);
        col.addView(tvTitle);

        // --- Subtitle with side lines ---
        tvSubtitle = new TextView(this);
        tvSubtitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD_ITALIC));
        tvSubtitle.setMaxLines(1);
        spacing(tvSubtitle, 0.22f);
        col.addView(lineRow(tvSubtitle, 4));

        // --- Welcome text with side lines ---
        tvWelcome = new TextView(this);
        tvWelcome.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvWelcome.setMaxLines(1);
        spacing(tvWelcome, 0.28f);
        col.addView(lineRow(tvWelcome, 22));

        // --- Flexible space pushes the card toward the lower part ---
        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(MATCH, 0, 1f));
        col.addView(spacer);

        // --- Card ---
        cardContainer = new LinearLayout(this);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(MATCH, WRAP);
        cp.topMargin = dpToPx(24);
        cardContainer.setLayoutParams(cp);
        cardContainer.setOrientation(LinearLayout.VERTICAL);
        cardContainer.setPadding(dpToPx(14), dpToPx(12), dpToPx(14), dpToPx(14));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setLayoutParams(new LinearLayout.LayoutParams(MATCH, WRAP));

        ImageView keyIcon = new ImageView(this);
        keyIcon.setLayoutParams(new LinearLayout.LayoutParams(dpToPx(18), dpToPx(18)));
        keyIcon.setImageResource(android.R.drawable.ic_lock_idle_lock);
        keyIcon.setColorFilter(Color.parseColor("#A78BFA"));
        head.addView(keyIcon);

        TextView keyLabel = new TextView(this);
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(WRAP, WRAP);
        kp.leftMargin = dpToPx(8);
        keyLabel.setLayoutParams(kp);
        keyLabel.setText("License Key");
        keyLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        keyLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        keyLabel.setTextColor(Color.parseColor("#E8E6F2"));
        head.addView(keyLabel);

        View hs = new View(this);
        hs.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        head.addView(hs);

        btnPasteKey = new Button(this);
        btnPasteKey.setLayoutParams(new LinearLayout.LayoutParams(dpToPx(60), dpToPx(26)));
        btnPasteKey.setText("PASTE");
        btnPasteKey.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        btnPasteKey.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        flat(btnPasteKey);
        head.addView(btnPasteKey);

        btnSaveKey = new Button(this);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dpToPx(60), dpToPx(26));
        sp.leftMargin = dpToPx(6);
        btnSaveKey.setLayoutParams(sp);
        btnSaveKey.setText("SAVE");
        btnSaveKey.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        btnSaveKey.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        flat(btnSaveKey);
        btnSaveKey.setVisibility(View.GONE);
        head.addView(btnSaveKey);
        cardContainer.addView(head);

        etAccessKey = new EditText(this);
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(MATCH, dpToPx(48));
        ep.topMargin = dpToPx(10);
        etAccessKey.setLayoutParams(ep);
        etAccessKey.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        etAccessKey.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        etAccessKey.setInputType(InputType.TYPE_CLASS_TEXT);
        etAccessKey.setSingleLine(true);
        cardContainer.addView(etAccessKey);
        col.addView(cardContainer);

        // --- Buttons ---
        btnLogin = new Button(this);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(MATCH, dpToPx(52));
        bp.topMargin = dpToPx(18);
        btnLogin.setLayoutParams(bp);
        btnLogin.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        btnLogin.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        spacing(btnLogin, 0.06f);
        flat(btnLogin);
        col.addView(btnLogin);

        btnGetKey = new Button(this);
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(MATCH, dpToPx(44));
        gp.topMargin = dpToPx(10);
        btnGetKey.setLayoutParams(gp);
        btnGetKey.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        btnGetKey.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        spacing(btnGetKey, 0.1f);
        flat(btnGetKey);
        col.addView(btnGetKey);

        btnGetTelegram = new Button(this);
        LinearLayout.LayoutParams tg = new LinearLayout.LayoutParams(MATCH, dpToPx(44));
        tg.topMargin = dpToPx(8);
        btnGetTelegram.setLayoutParams(tg);
        btnGetTelegram.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        btnGetTelegram.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        spacing(btnGetTelegram, 0.1f);
        flat(btnGetTelegram);
        col.addView(btnGetTelegram);

        // --- Footer with lock icon and side lines ---
        LinearLayout footerCenter = new LinearLayout(this);
        footerCenter.setOrientation(LinearLayout.HORIZONTAL);
        footerCenter.setGravity(Gravity.CENTER_VERTICAL);
        ImageView lock = new ImageView(this);
        lock.setLayoutParams(new LinearLayout.LayoutParams(dpToPx(15), dpToPx(15)));
        lock.setImageResource(android.R.drawable.ic_lock_idle_lock);
        lock.setColorFilter(Color.parseColor("#A78BFA"));
        footerCenter.addView(lock);
        tvFooter = new TextView(this);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(WRAP, WRAP);
        fp.leftMargin = dpToPx(7);
        tvFooter.setLayoutParams(fp);
        tvFooter.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tvFooter.setMaxLines(1);
        footerCenter.addView(tvFooter);
        col.addView(lineRow(footerCenter, 20));

        scroll.addView(col);
        root.addView(scroll);
    }

    private void flat(Button b) {
        b.setAllCaps(false);
        b.setPadding(0, 0, 0, 0);
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setMinimumHeight(0);
        b.setMinimumWidth(0);
        if (Build.VERSION.SDK_INT >= 21) b.setStateListAnimator(null);
    }

    private void spacing(TextView t, float em) {
        if (Build.VERSION.SDK_INT >= 21) t.setLetterSpacing(em);
    }

    private View lineView(boolean leftSide) {
        View v = new View(this);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                leftSide ? new int[]{0x00A78BFA, 0x66A78BFA} : new int[]{0x66A78BFA, 0x00A78BFA});
        v.setBackground(g);
        return v;
    }

    private LinearLayout lineRow(View center, int topDp) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(MATCH, WRAP);
        rp.topMargin = dpToPx(topDp);
        row.setLayoutParams(rp);
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, dpToPx(1), 1f);
        l1.rightMargin = dpToPx(10);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, dpToPx(1), 1f);
        l2.leftMargin = dpToPx(10);
        row.addView(lineView(true), l1);
        row.addView(center, new LinearLayout.LayoutParams(WRAP, WRAP));
        row.addView(lineView(false), l2);
        return row;
    }

    // ==================== ENTRANCE + IDLE ANIMATION ====================
    private void enter(View v, long delay, float fromY) {
        if (v == null) return;
        v.setAlpha(0f);
        v.setTranslationY(fromY);
        v.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(650)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    private void playEntrance() {
        heroLogo.setAlpha(0f);
        heroLogo.setScaleX(0.88f);
        heroLogo.setScaleY(0.88f);
        heroLogo.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(900)
                .setInterpolator(new DecelerateInterpolator()).start();

        enter(cardContainer, 900, dpToPx(40));
        enter(btnLogin, 1050, dpToPx(30));
        enter(btnGetKey, 1200, dpToPx(24));
        enter(btnGetTelegram, 1300, dpToPx(24));

        // Very light idle float on the logo
        floatAnim = ObjectAnimator.ofFloat(heroLogo, "translationY", 0f, -dpToPx(6));
        floatAnim.setDuration(2800);
        floatAnim.setStartDelay(1000);
        floatAnim.setRepeatCount(ValueAnimator.INFINITE);
        floatAnim.setRepeatMode(ValueAnimator.REVERSE);
        floatAnim.setInterpolator(new AccelerateDecelerateInterpolator());
        floatAnim.start();
    }

    // ==================== TYPEWRITER (admin text is written letter by letter) ====================
    private void typeText(final TextView tv, String text, final int charDelay, int startDelay, final boolean hint) {
        if (tv == null) return;
        final String full = text == null ? "" : text;
        String last = typed.get(tv);
        if (full.equals(last)) return; // same text already shown or being written

        Runnable old = typing.remove(tv);
        if (old != null) uiHandler.removeCallbacks(old);
        typed.put(tv, full);
        putText(tv, "", hint);

        final int total = full.codePointCount(0, full.length());
        if (total == 0) return;
        final int[] n = {0};
        Runnable r = new Runnable() {
            @Override public void run() {
                n[0]++;
                putText(tv, full.substring(0, full.offsetByCodePoints(0, n[0])), hint);
                if (n[0] < total) uiHandler.postDelayed(this, charDelay);
                else typing.remove(tv);
            }
        };
        typing.put(tv, r);
        uiHandler.postDelayed(r, last == null ? startDelay : 0);
    }

    private void putText(TextView tv, String s, boolean hint) {
        if (hint) tv.setHint(s); else tv.setText(s);
    }

    private void setLabel(TextView tv, String s) {
        typeText(tv, s, 30, 0, false);
    }

    private float wDp() {
        return getResources().getDisplayMetrics().widthPixels / getResources().getDisplayMetrics().density;
    }

    private float fit(String t, float maxSp, float minSp, float availDp, float em) {
        int len = Math.max(1, t == null ? 1 : t.length());
        float sp = availDp / (len * em);
        return Math.max(minSp, Math.min(maxSp, sp));
    }

    // ==================== LOGO ====================
    private void loadLogoFromUrl(String url) {
        if (url == null || url.trim().length() == 0) return;
        final String cleanUrl = url.trim();

        String lastLogoUrl = cache.getString("lastLoadedLogoUrl", "");
        if (cleanUrl.equals(lastLogoUrl) && logoCacheFile != null && logoCacheFile.exists()) return;

        new AsyncTask<Void, Void, Bitmap>() {
            @Override
            protected Bitmap doInBackground(Void... voids) {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_MORE_FAVORABLE);
                try {
                    URL u = new URL(cleanUrl);
                    HttpURLConnection conn = (HttpURLConnection) u.openConnection();
                    conn.setDoInput(true);
                    conn.setConnectTimeout(5000);
                    conn.setReadTimeout(7000);
                    conn.setInstanceFollowRedirects(true);
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android)");
                    conn.connect();
                    InputStream is = conn.getInputStream();
                    Bitmap bmp = BitmapFactory.decodeStream(is);
                    is.close();
                    if (bmp != null && logoCacheFile != null) {
                        try {
                            FileOutputStream fos = new FileOutputStream(logoCacheFile);
                            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
                            fos.close();
                            cache.edit().putString("lastLoadedLogoUrl", cleanUrl).apply();
                        } catch (Exception e) { }
                    }
                    return bmp;
                } catch (Exception e) {
                    return null;
                }
            }
            @Override
            protected void onPostExecute(Bitmap bmp) {
                if (bmp != null && heroLogo != null) {
                    try { heroLogo.setImageBitmap(bmp); } catch (Exception e) { }
                }
            }
        }.executeOnExecutor(AsyncTask.THREAD_POOL_EXECUTOR);
    }

    // ==================== ADMIN-CONTROLLED LOGIN BACKGROUND MEDIA ====================
    private void applyBackgroundMedia() {
        try {
            if (webViewBg == null || backgroundHtml == null || backgroundHtml.length() == 0) return;

            boolean videoMode = "video".equalsIgnoreCase(cfgMediaMode)
                    && cfgSongUrl != null && cfgSongUrl.trim().length() > 0;

            if (videoMode) {
                stopBgMusic();
                startBgVideo(cfgSongUrl.trim());

                // Video stays visible; only a light dim + the side animations remain on top.
                String videoHtml = backgroundHtml.replace(
                        "</head>",
                        "<style>html,body{background:rgba(0,0,0,.30)!important}"
                        + ".base,.smoke,.vig{display:none!important}"
                        + "</style></head>");
                webViewBg.setBackgroundColor(Color.TRANSPARENT);
                webViewBg.loadDataWithBaseURL("https://localhost/", videoHtml, "text/html", "UTF-8", null);
            } else {
                stopBgVideo();
                webViewBg.setBackgroundColor(Color.BLACK);
                webViewBg.loadDataWithBaseURL("https://localhost/", backgroundHtml, "text/html", "UTF-8", null);
                if (cfgSongUrl != null && cfgSongUrl.trim().length() > 0) startBgMusic(cfgSongUrl);
                else stopBgMusic();
            }
        } catch (Throwable e) {
            try {
                stopBgVideo();
                if (webViewBg != null) {
                    webViewBg.setBackgroundColor(Color.BLACK);
                    webViewBg.loadDataWithBaseURL("https://localhost/", backgroundHtml, "text/html", "UTF-8", null);
                }
            } catch (Throwable ignored) { }
        }
    }

    private void startBgVideo(String url) {
        if (bgVideoView == null || url == null || url.trim().length() == 0) return;
        final String cleanUrl = url.trim();
        if (cleanUrl.equals(currentVideoUrl) && (videoPrepared || videoWasPlaying)) {
            if (videoPrepared && !bgVideoView.isPlaying() && videoWasPlaying) {
                try { bgVideoView.start(); videoWasPlaying = false; } catch (Exception ignored) { }
            }
            return;
        }
        try { bgVideoView.stopPlayback(); } catch (Exception ignored) { }
        currentVideoUrl = cleanUrl;
        videoPrepared = false;
        videoWasPlaying = false;
        try {
            bgVideoView.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer mp) {
                    try {
                        mp.setLooping(true);
                        mp.setVolume(1.0f, 1.0f);
                        videoPrepared = true;
                        bgVideoView.setVisibility(View.VISIBLE);
                        bgVideoView.start();
                    } catch (Exception ignored) { }
                }
            });
            bgVideoView.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer mp, int what, int extra) {
                    videoPrepared = false;
                    videoWasPlaying = false;
                    return true;
                }
            });
            bgVideoView.setVideoURI(Uri.parse(cleanUrl));
        } catch (Exception e) {
            videoPrepared = false;
        }
    }

    private void pauseBgVideo() {
        try {
            if (bgVideoView != null && videoPrepared && bgVideoView.isPlaying()) {
                bgVideoView.pause();
                videoWasPlaying = true;
            }
        } catch (Exception ignored) { }
    }

    private void resumeBgVideo() {
        try {
            if (bgVideoView != null && videoPrepared && videoWasPlaying) {
                bgVideoView.start();
                videoWasPlaying = false;
            }
        } catch (Exception ignored) { }
    }

    private void stopBgVideo() {
        try { if (bgVideoView != null) bgVideoView.stopPlayback(); } catch (Exception ignored) { }
        currentVideoUrl = "";
        videoPrepared = false;
        videoWasPlaying = false;
    }

    // ==================== MUSIC PLAYER ====================
    private void startBgMusic(String url) {
        try {
            if (url == null || url.trim().length() == 0) {
                stopBgMusic();
                return;
            }
            final String cleanUrl = url.trim();

            if (currentSongUrl.equals(cleanUrl) && bgMusic != null && musicStarted) return;
            if (currentSongUrl.equals(cleanUrl) && musicPreparing) return;

            if (bgMusic != null) {
                try { bgMusic.release(); } catch (Exception e) { }
                bgMusic = null;
            }

            currentSongUrl = cleanUrl;
            musicStarted = false;
            musicPreparing = true;

            bgMusic = new MediaPlayer();

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build();
                bgMusic.setAudioAttributes(attrs);
            } else {
                bgMusic.setAudioStreamType(android.media.AudioManager.STREAM_MUSIC);
            }

            bgMusic.setLooping(true);
            bgMusic.setVolume(0.7f, 0.7f);

            bgMusic.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer mp) {
                    musicPreparing = false;
                    try { mp.start(); musicStarted = true; } catch (Exception e) { }
                }
            });

            bgMusic.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer mp, int what, int extra) {
                    musicPreparing = false;
                    return true;
                }
            });

            bgMusic.setDataSource(cleanUrl);

            Thread prepThread = new Thread(new Runnable() {
                @Override public void run() {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_MORE_FAVORABLE);
                    try { bgMusic.prepare(); } catch (Exception e) { musicPreparing = false; }
                }
            });
            prepThread.setPriority(Thread.MAX_PRIORITY);
            prepThread.start();

        } catch (Exception e) {
            musicPreparing = false;
            if (bgMusic != null) {
                try { bgMusic.release(); } catch (Exception ex) { }
                bgMusic = null;
            }
        }
    }

    private void pauseBgMusic() {
        try { if (bgMusic != null && bgMusic.isPlaying()) bgMusic.pause(); } catch (Exception e) { }
    }

    private void resumeBgMusic() {
        try { if (bgMusic != null && !bgMusic.isPlaying() && musicStarted) bgMusic.start(); } catch (Exception e) { }
    }

    private void stopBgMusic() {
        try {
            if (bgMusic != null) {
                if (bgMusic.isPlaying()) bgMusic.stop();
                bgMusic.release();
            }
        } catch (Exception e) { }
        bgMusic = null;
        musicStarted = false;
        musicPreparing = false;
        currentSongUrl = "";
    }

    @Override
    protected void onPause() {
        super.onPause();
        pauseBgMusic();
        pauseBgVideo();
        try { if (webViewBg != null) webViewBg.onPause(); } catch (Throwable ignored) { }
    }

    @Override
    protected void onResume() {
        super.onResume();
        try { if (webViewBg != null) webViewBg.onResume(); } catch (Throwable ignored) { }
        if ("video".equalsIgnoreCase(cfgMediaMode)) resumeBgVideo();
        else resumeBgMusic();
        if (claimingFreeKey) {
            freeKeyHandler.removeCallbacks(freeKeyPoll);
            freeKeyHandler.post(freeKeyPoll);
        }
    }

    @Override
    protected void onDestroy() {
        claimingFreeKey = false;
        freeKeyHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
        uiHandler.removeCallbacksAndMessages(null);
        try { if (floatAnim != null) floatAnim.cancel(); } catch (Throwable ignored) { }
        stopBgMusic();
        stopBgVideo();
        try { if (webViewBg != null) { webViewBg.stopLoading(); webViewBg.destroy(); webViewBg = null; } } catch (Throwable ignored) { }
    }

    // ==================== CONFIG CACHE ====================
    private void loadFromCache() {
        cfgLogoUrl = cache.getString("logoUrl", cfgLogoUrl);
        cfgWelcomeText = cache.getString("welcomeText", cfgWelcomeText);
        cfgTitle = cache.getString("title", cfgTitle);
        cfgSubtitle = cache.getString("subtitle", cfgSubtitle);
        cfgFooter = cache.getString("footer", cfgFooter);
        cfgLoginBtnText = cache.getString("loginButtonText", cfgLoginBtnText);
        cfgGetKeyBtnText = cache.getString("getKeyButtonText", cfgGetKeyBtnText);
        cfgGetTelegramBtnText = cache.getString("getTelegramButtonText", cfgGetTelegramBtnText);
        cfgHintText = cache.getString("hintText", cfgHintText);
        cfgLoadingText = cache.getString("loadingText", cfgLoadingText);
        cfgSuccessText = cache.getString("successText", cfgSuccessText);
        cfgTelegramUsername = cache.getString("whatsappNumber", cfgTelegramUsername);
        cfgTelegramMessage = cache.getString("whatsappMessage", cfgTelegramMessage);
        cfgSongUrl = cache.getString("songUrl", "");
        cfgMediaMode = cache.getString("mediaMode", "audio");
        cfgCardBg = cache.getString("cardBg", cfgCardBg);
        cfgCardBorder = cache.getString("cardBorder", cfgCardBorder);
        cfgCardBorderWidth = cache.getInt("cardBorderWidth", cfgCardBorderWidth);
        cfgCardRadius = cache.getInt("cardRadius", cfgCardRadius);
        cfgWelcomeColor = cache.getString("welcomeColor", cfgWelcomeColor);
        cfgTitleColor = cache.getString("titleColor", cfgTitleColor);
        cfgSubtitleColor = cache.getString("subtitleColor", cfgSubtitleColor);
        cfgFooterColor = cache.getString("footerColor", cfgFooterColor);
        cfgBtnGradStart = cache.getString("btnGradStart", cfgBtnGradStart);
        cfgBtnGradEnd = cache.getString("btnGradEnd", cfgBtnGradEnd);
        cfgBtnTextColor = cache.getString("btnTextColor", cfgBtnTextColor);
        cfgBtnRadius = cache.getInt("btnRadius", cfgBtnRadius);
        cfgInputBg = cache.getString("inputBg", cfgInputBg);
        cfgInputBorder = cache.getString("inputBorder", cfgInputBorder);
        cfgInputTextColor = cache.getString("inputTextColor", cfgInputTextColor);
        cfgInputHintColor = cache.getString("inputHintColor", cfgInputHintColor);
        upgradeLegacyThemeColors();
    }

    private boolean isOld(String cur, String... olds) {
        for (String o : olds) if (o.equalsIgnoreCase(cur)) return true;
        return false;
    }

    // Old built-in defaults (crimson / electric blue) are moved to the new soft purple theme.
    // Any custom color the Admin Panel set is left untouched.
    private void upgradeLegacyThemeColors() {
        if (isOld(cfgCardBg, "#0A0000", "#020817")) cfgCardBg = "#CC0A0714";
        if (isOld(cfgCardBorder, "#FF0044", "#168BFF")) cfgCardBorder = "#4C3A8A";
        if (isOld(cfgWelcomeColor, "#FFD34F")) cfgWelcomeColor = "#B9B3D6";
        if (isOld(cfgSubtitleColor, "#B8D7FF")) cfgSubtitleColor = "#A78BFA";
        if (isOld(cfgFooterColor, "#AAB9D5")) cfgFooterColor = "#9A94B8";
        if (isOld(cfgBtnGradStart, "#FF0044", "#006BFF")) cfgBtnGradStart = "#6D28D9";
        if (isOld(cfgBtnGradEnd, "#FF8800", "#E000D8")) cfgBtnGradEnd = "#A855F7";
        if (isOld(cfgInputBg, "#0A0000", "#020817")) cfgInputBg = "#0E0A1A";
        if (isOld(cfgInputBorder, "#FF0044", "#168BFF")) cfgInputBorder = "#4C3A8A";
        if (isOld(cfgInputHintColor, "#666666", "#8197B7")) cfgInputHintColor = "#8A84A8";
        if (cfgCardRadius == 30) cfgCardRadius = 22;
        if (cfgBtnRadius == 15) cfgBtnRadius = 26;
        if (cfgCardBorderWidth == 2) cfgCardBorderWidth = 1;
    }

    private void saveToCache() {
        cache.edit()
                .putString("logoUrl", cfgLogoUrl)
                .putString("welcomeText", cfgWelcomeText)
                .putString("title", cfgTitle)
                .putString("subtitle", cfgSubtitle)
                .putString("footer", cfgFooter)
                .putString("loginButtonText", cfgLoginBtnText)
                .putString("getKeyButtonText", cfgGetKeyBtnText)
                .putString("getTelegramButtonText", cfgGetTelegramBtnText)
                .putString("hintText", cfgHintText)
                .putString("loadingText", cfgLoadingText)
                .putString("successText", cfgSuccessText)
                .putString("whatsappNumber", cfgTelegramUsername)
                .putString("whatsappMessage", cfgTelegramMessage)
                .putString("songUrl", cfgSongUrl)
                .putString("mediaMode", cfgMediaMode)
                .putString("cardBg", cfgCardBg)
                .putString("cardBorder", cfgCardBorder)
                .putInt("cardBorderWidth", cfgCardBorderWidth)
                .putInt("cardRadius", cfgCardRadius)
                .putString("welcomeColor", cfgWelcomeColor)
                .putString("titleColor", cfgTitleColor)
                .putString("subtitleColor", cfgSubtitleColor)
                .putString("footerColor", cfgFooterColor)
                .putString("btnGradStart", cfgBtnGradStart)
                .putString("btnGradEnd", cfgBtnGradEnd)
                .putString("btnTextColor", cfgBtnTextColor)
                .putInt("btnRadius", cfgBtnRadius)
                .putString("inputBg", cfgInputBg)
                .putString("inputBorder", cfgInputBorder)
                .putString("inputTextColor", cfgInputTextColor)
                .putString("inputHintColor", cfgInputHintColor)
                .apply();
    }

    private int parse(String c, String fallback) {
        try { return Color.parseColor(c); } catch (Exception e) { return Color.parseColor(fallback); }
    }

    private void applyAllStyles() {
        if (cardContainer == null) return;

        // Card
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setShape(GradientDrawable.RECTANGLE);
        cardBg.setColor(parse(cfgCardBg, "#CC0A0714"));
        cardBg.setCornerRadius(dpToPx(cfgCardRadius));
        cardBg.setStroke(dpToPx(cfgCardBorderWidth), parse(cfgCardBorder, "#4C3A8A"));
        cardContainer.setBackground(cardBg);

        // Input
        int border = parse(cfgInputBorder, "#4C3A8A");
        int text = parse(cfgInputTextColor, "#FFFFFF");
        GradientDrawable inputBg = new GradientDrawable();
        inputBg.setShape(GradientDrawable.RECTANGLE);
        inputBg.setColor(parse(cfgInputBg, "#0E0A1A"));
        inputBg.setCornerRadius(dpToPx(14));
        inputBg.setStroke(dpToPx(1), border);
        etAccessKey.setBackground(inputBg);
        etAccessKey.setPadding(dpToPx(14), 0, dpToPx(14), 0);
        etAccessKey.setTextColor(text);
        etAccessKey.setHintTextColor(parse(cfgInputHintColor, "#8A84A8"));
        typeText(etAccessKey, cfgHintText, 40, 1500, true);

        // Paste / Save (small outlined)
        int soft = parse(cfgSubtitleColor, "#A78BFA");
        for (Button b : new Button[]{btnPasteKey, btnSaveKey}) {
            if (b == null) continue;
            GradientDrawable g = new GradientDrawable();
            g.setColor(Color.TRANSPARENT);
            g.setCornerRadius(dpToPx(8));
            g.setStroke(dpToPx(1), border);
            b.setBackground(g);
            b.setTextColor(soft);
        }

        // Buttons
        int startC = parse(cfgBtnGradStart, "#6D28D9");
        int endC = parse(cfgBtnGradEnd, "#A855F7");
        GradientDrawable btnBg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{startC, endC});
        btnBg.setCornerRadius(dpToPx(cfgBtnRadius));
        btnLogin.setBackground(btnBg);
        btnLogin.setTextColor(parse(cfgBtnTextColor, "#FFFFFF"));
        typeText(btnLogin, cfgLoginBtnText, 45, 1800, false);

        GradientDrawable getBg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#30204F"), Color.parseColor("#171126"), Color.parseColor("#3A214B")});
        getBg.setCornerRadius(dpToPx(cfgBtnRadius));
        getBg.setStroke(dpToPx(1), Color.parseColor("#A78BFA"));
        btnGetKey.setBackground(getBg);
        btnGetKey.setTextColor(Color.parseColor("#E9D5FF"));
        if (Build.VERSION.SDK_INT >= 21) btnGetKey.setElevation(dpToPx(7));
        btnGetKey.setLetterSpacing(0.12f);
        typeText(btnGetKey, cfgGetKeyBtnText, 45, 2100, false);
        GradientDrawable tgBg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#102B3B"), Color.parseColor("#101B2C"), Color.parseColor("#123044")});
        tgBg.setCornerRadius(dpToPx(cfgBtnRadius));
        tgBg.setStroke(dpToPx(1), Color.parseColor("#22D3EE"));
        btnGetTelegram.setBackground(tgBg);
        btnGetTelegram.setTextColor(Color.parseColor("#CFFAFE"));
        if (Build.VERSION.SDK_INT >= 21) btnGetTelegram.setElevation(dpToPx(6));
        btnGetTelegram.setLetterSpacing(0.12f);
        typeText(btnGetTelegram, cfgGetTelegramBtnText, 45, 2200, false);

        // Texts (all admin text is typed in)
        float w = wDp();
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, fit(cfgTitle, 46f, 24f, w - 50, 0.76f));
        tvTitle.setTextColor(parse(cfgTitleColor, "#ECEAF6"));
        typeText(tvTitle, cfgTitle, 90, 300, false);

        tvSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, fit(cfgSubtitle, 24f, 11f, w - 130, 0.85f));
        tvSubtitle.setTextColor(soft);
        typeText(tvSubtitle, cfgSubtitle, 70, 800, false);

        tvWelcome.setTextSize(TypedValue.COMPLEX_UNIT_SP, fit(cfgWelcomeText, 13f, 9f, w - 110, 0.9f));
        tvWelcome.setTextColor(parse(cfgWelcomeColor, "#B9B3D6"));
        typeText(tvWelcome, cfgWelcomeText, 50, 1200, false);

        tvFooter.setTextSize(TypedValue.COMPLEX_UNIT_SP, fit(cfgFooter, 12f, 9f, w - 140, 0.62f));
        tvFooter.setTextColor(parse(cfgFooterColor, "#9A94B8"));
        typeText(tvFooter, cfgFooter, 40, 2400, false);
    }

    private void applyConfigToUI() {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                try { applyAllStyles(); } catch (Exception e) { }
            }
        });
    }

    // ==================== ADMIN CONFIG (Firebase) ====================
    private void loadConfigFromAdmin() {

        dbRoot.child("FIXAMODS_CONFIG").child("login")
                .addValueEventListener(new ValueEventListener() {
                    @Override
                    public void onDataChange(DataSnapshot snap) {
                        if (!snap.exists()) return;
                        try {
                            String newLogoUrl = getStr(snap, "logoUrl", cfgLogoUrl);
                            String newSongUrl = getStr(snap, "songUrl", cfgSongUrl);
                            String newMediaMode = getStr(snap, "mediaMode", cfgMediaMode);

                            boolean logoChanged = (newLogoUrl != null && !newLogoUrl.equals(cfgLogoUrl));
                            boolean songChanged = (newSongUrl != null && !newSongUrl.equals(cfgSongUrl));
                            boolean mediaModeChanged = (newMediaMode != null && !newMediaMode.equals(cfgMediaMode));

                            cfgLogoUrl = newLogoUrl;
                            cfgWelcomeText = getStr(snap, "welcomeText", cfgWelcomeText);
                            cfgTitle = getStr(snap, "title", cfgTitle);
                            cfgSubtitle = getStr(snap, "subtitle", cfgSubtitle);
                            cfgFooter = getStr(snap, "footer", cfgFooter);
                            cfgLoginBtnText = getStr(snap, "loginButtonText", cfgLoginBtnText);
                            cfgGetKeyBtnText = getStr(snap, "getKeyButtonText", cfgGetKeyBtnText);
                            cfgGetTelegramBtnText = getStr(snap, "getTelegramButtonText", cfgGetTelegramBtnText);
                            cfgHintText = getStr(snap, "hintText", cfgHintText);
                            cfgLoadingText = getStr(snap, "loadingText", cfgLoadingText);
                            cfgSuccessText = getStr(snap, "successText", cfgSuccessText);
                            cfgTelegramUsername = getStr(snap, "whatsappNumber", cfgTelegramUsername);
                            cfgTelegramMessage = getStr(snap, "whatsappMessage", cfgTelegramMessage);
                            cfgSongUrl = newSongUrl;
                            cfgMediaMode = "video".equalsIgnoreCase(newMediaMode) ? "video" : "audio";
                            cfgCardBg = getStr(snap, "cardBg", cfgCardBg);
                            cfgCardBorder = getStr(snap, "cardBorder", cfgCardBorder);
                            cfgCardBorderWidth = getInt(snap, "cardBorderWidth", cfgCardBorderWidth);
                            cfgCardRadius = getInt(snap, "cardRadius", cfgCardRadius);
                            cfgWelcomeColor = getStr(snap, "welcomeColor", cfgWelcomeColor);
                            cfgTitleColor = getStr(snap, "titleColor", cfgTitleColor);
                            cfgSubtitleColor = getStr(snap, "subtitleColor", cfgSubtitleColor);
                            cfgFooterColor = getStr(snap, "footerColor", cfgFooterColor);
                            cfgBtnGradStart = getStr(snap, "btnGradStart", cfgBtnGradStart);
                            cfgBtnGradEnd = getStr(snap, "btnGradEnd", cfgBtnGradEnd);
                            cfgBtnTextColor = getStr(snap, "btnTextColor", cfgBtnTextColor);
                            cfgBtnRadius = getInt(snap, "btnRadius", cfgBtnRadius);
                            cfgInputBg = getStr(snap, "inputBg", cfgInputBg);
                            cfgInputBorder = getStr(snap, "inputBorder", cfgInputBorder);
                            cfgInputTextColor = getStr(snap, "inputTextColor", cfgInputTextColor);
                            cfgInputHintColor = getStr(snap, "inputHintColor", cfgInputHintColor);

                            upgradeLegacyThemeColors();
                            saveToCache();
                            applyConfigToUI();

                            if (logoChanged && cfgLogoUrl != null && cfgLogoUrl.length() > 0) {
                                loadLogoFromUrl(cfgLogoUrl);
                            }
                            if (songChanged || mediaModeChanged) {
                                applyBackgroundMedia();
                            }
                        } catch (Exception e) { }
                    }
                    @Override public void onCancelled(DatabaseError error) { }
                });

        dbRoot.child("APP_CONFIG").child("maintenance")
                .addValueEventListener(new ValueEventListener() {
                    @Override public void onDataChange(DataSnapshot snap) {
                        if (snap.exists()) {
                            Boolean enabled = snap.child("enabled").getValue(Boolean.class);
                            if (enabled != null && enabled) {
                                String title = getStr(snap, "title", "UNDER MAINTENANCE");
                                String message = getStr(snap, "message", "Please try again later.");
                                String btn = getStr(snap, "buttonText", "OK");
                                String endTime = getStr(snap, "endTime", "");
                                if (!endTime.isEmpty()) message += "\n\nEnds: " + endTime;

                                new android.app.AlertDialog.Builder(LoginActivity.this)
                                        .setTitle(title).setMessage(message).setCancelable(false)
                                        .setPositiveButton(btn, new DialogInterface.OnClickListener() {
                                            @Override
                                            public void onClick(DialogInterface dialog, int which) {
                                                finishAffinity();
                                                System.exit(0);
                                            }
                                        })
                                        .show();
                            }
                        }
                    }
                    @Override public void onCancelled(DatabaseError error) { }
                });

        // New APK releases (Admin > MHX PANEL > APK) show the big animated UPDATE popup.
        Updater.check(LoginActivity.this);
    }

    // ==================== LOGIN (MHX server) ====================
    private void performLogin() {
        final String inputKey = etAccessKey.getText().toString().trim();
        if (inputKey.length() == 0) {
            Toast.makeText(LoginActivity.this, "ENTER KEY", Toast.LENGTH_SHORT).show();
            return;
        }
        btnLogin.setEnabled(false);
        setLabel(btnLogin, cfgLoadingText);

        new Thread(new Runnable() {
            @Override public void run() {
                String errMsg = null;
                org.json.JSONObject okJson = null;
                try {
                    org.json.JSONObject body = new org.json.JSONObject();
                    body.put("key", inputKey);
                    body.put("cid", LegendNet.deviceId());
                    body.put("dev", LegendNet.devInfo());
                    Object[] r = LegendNet.post("/api/panel/activate", body, false);
                    int code = (Integer) r[0];
                    String txt = (String) r[1];
                    if (code == 200) okJson = new org.json.JSONObject(txt);
                    else if (code == 0) errMsg = "NO INTERNET";
                    else errMsg = LegendNet.errorOf(txt, "LOGIN FAILED");
                } catch (Throwable t) { errMsg = "LOGIN ERROR"; }

                final String fErr = errMsg;
                final org.json.JSONObject fOk = okJson;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (fOk == null) {
                            Toast.makeText(LoginActivity.this, fErr == null ? "LOGIN ERROR" : fErr, Toast.LENGTH_LONG).show();
                            setLabel(btnLogin, cfgLoginBtnText); btnLogin.setEnabled(true);
                            return;
                        }
                        LegendNet.saveLogin(inputKey, fOk);
                        btnLogin.setEnabled(false);
                        setLabel(btnLogin, cfgSuccessText);
                        Toast.makeText(getApplicationContext(), "Login Successful ✔", Toast.LENGTH_SHORT).show();
                        startActivity(new Intent(LoginActivity.this, HomeActivity.class));
                        finish();
                    }
                });
            }
        }).start();
    }

    private void openTelegram() {
        try {
            String value = cfgTelegramUsername == null ? "" : cfgTelegramUsername.trim();
            if (value.isEmpty()) {
                Toast.makeText(this, "Telegram link is not configured in Admin Control", Toast.LENGTH_LONG).show();
                return;
            }
            String url;
            if (value.startsWith("https://") || value.startsWith("http://") || value.startsWith("tg://")) {
                url = value;
            } else {
                String username = value.startsWith("@") ? value.substring(1) : value;
                if (username.startsWith("+")) url = "https://t.me/" + username;
                else if (username.matches("^[0-9]+$")) url = "https://t.me/+" + username;
                else url = "https://t.me/" + username;
            }
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Could not open Telegram link", Toast.LENGTH_LONG).show();
        }
    }

    private String getStr(DataSnapshot snap, String key, String def) {
        try {
            if (!snap.child(key).exists()) return def;
            Object v = snap.child(key).getValue();
            if (v == null) return def;
            String s = String.valueOf(v);
            if (s.equals("null") || s.isEmpty()) return def;
            return s;
        } catch (Exception e) { return def; }
    }

    private int getInt(DataSnapshot snap, String key, int def) {
        try {
            if (!snap.child(key).exists()) return def;
            Object v = snap.child(key).getValue();
            if (v == null) return def;
            return Integer.parseInt(String.valueOf(v));
        } catch (Exception e) { return def; }
    }

    private int dpToPx(int dp) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp,
                getResources().getDisplayMetrics());
    }
}
