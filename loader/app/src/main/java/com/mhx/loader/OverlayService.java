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

import java.io.BufferedReader;
import java.io.InputStreamReader;

/**
 * Floating box opened by the module's service.sh when the target app is in front.
 * Step 1: password -> runs  su -c "sh <dir>/mhx_check.sh '<password>'"
 * Step 2: START    -> runs  su -c "sh <dir>/mhx_start.sh '<password>'"  (file1, wait, file2)
 * Extras: "dir" = module folder, "name" = title.
 */
public class OverlayService extends Service {
    private WindowManager wm;
    private LinearLayout root;
    private WindowManager.LayoutParams lp;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String dir = "", pass = "";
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
            if (dir.isEmpty()) { stopSelf(); return START_NOT_STICKY; }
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
            run("mhx_check.sh", false);
        } else {
            run("mhx_start.sh", true);
        }
    }

    private static String q(String s) { return "'" + s.replace("'", "'\\''") + "'"; }

    private void run(final String script, final boolean start) {
        busy = true;
        action.setEnabled(false);
        status.setText(start ? "Starting…" : "Checking…");
        new Thread(() -> {
            final StringBuilder all = new StringBuilder();
            try {
                Process p = new ProcessBuilder("su", "-c", "sh " + q(dir + "/" + script) + " " + q(pass))
                        .redirectErrorStream(true).start();
                BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
                String line;
                while ((line = r.readLine()) != null) {
                    final String l = line.trim();
                    all.append(l).append('\n');
                    ui.post(() -> status.setText(pretty(l)));
                }
                p.waitFor();
            } catch (Exception e) {
                all.append("NO_ROOT");
            }
            final String out = all.toString();
            ui.post(() -> finish(start, out));
        }).start();
    }

    private String pretty(String l) {
        if (l.startsWith("WAIT")) return "File 1 done. Waiting " + l.substring(4).trim() + " s for file 2…";
        switch (l) {
            case "FILE1_START": return "Placing file 1…";
            case "FILE1_OK": return "File 1 placed";
            case "FILE2_START": return "Placing file 2…";
            case "FILE2_OK": return "File 2 placed";
            case "DONE": return "Done ✓";
            case "WRONG_PASSWORD": return "Wrong password";
            default: return l;
        }
    }

    private void finish(boolean start, String out) {
        busy = false;
        action.setEnabled(true);
        if (out.contains("WRONG_PASSWORD")) { status.setText("Wrong password"); return; }
        if (out.contains("NO_ROOT")) { status.setText("Root not granted"); return; }
        if (!start) {
            if (out.contains("OK")) {
                unlocked = true;
                pw.setVisibility(View.GONE);
                action.setText("START");
                status.setText("Unlocked. Tap START.");
            } else status.setText("Check failed");
        } else {
            if (out.contains("FAIL")) status.setText("Failed: " + out.trim());
            else if (out.contains("DONE")) { action.setText("START again"); status.setText("Done ✓"); }
        }
    }

    @Override public void onDestroy() {
        try { if (root != null) wm.removeView(root); } catch (Exception ignored) { }
        root = null;
        super.onDestroy();
    }
}
