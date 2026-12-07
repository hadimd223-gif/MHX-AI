package com.mhx.glory

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.wifi.WifiManager
import android.os.*
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.*
import android.widget.*
import org.json.JSONObject
import kotlin.math.abs

/**
 * Keeps MHX GLORY BOT alive in the background (foreground service + wake lock) and owns the FLOATING WINDOW:
 * a round bubble over every app; tap it -> a small live console opens, tap again (or the X) -> back to the bubble.
 */
class GloryService : Service() {
    private lateinit var wm: WindowManager
    private val h = Handler(Looper.getMainLooper())
    private var wake: PowerManager.WakeLock? = null
    private var bubble: TextView? = null
    private var panel: LinearLayout? = null
    private var logView: TextView? = null
    private var scroll: ScrollView? = null
    private var input: EditText? = null
    private lateinit var bp: WindowManager.LayoutParams
    private lateinit var pp: WindowManager.LayoutParams
    @Volatile private var last = 0
    private val lines = ArrayDeque<Pair<String, Int>>()
    private var idleTicks = 0
    private var wifi: WifiManager.WifiLock? = null
    private lateinit var pollThread: HandlerThread
    private lateinit var bh: Handler          // background handler: polling never blocks the main thread

    companion object {
        const val CH = "glory"
        const val ACT_STOP = "stop"; const val ACT_FLOAT = "float"; const val ACT_FLOAT_OFF = "float_off"
        @Volatile var floatOn = false
        @Volatile var running = false

        fun ensure(c: Context, act: String? = null) {
            val i = Intent(c, GloryService::class.java); if (act != null) i.action = act
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
        }
        fun canOverlay(c: Context) = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(c)
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        running = true
        try { Py.init(this) } catch (_: Exception) {}
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mhxglory:run").apply { setReferenceCounted(false); acquire() }
        if (Build.VERSION.SDK_INT >= 26) {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(NotificationChannel(CH, "MHX GLORY BOT", NotificationManager.IMPORTANCE_LOW))
        }
        try {
            val w = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            wifi = w.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "mhxglory:wifi").apply { setReferenceCounted(false); acquire() }
        } catch (_: Exception) {}
        try { goForeground("Ready") } catch (_: Exception) { }
        pollThread = HandlerThread("glory-poll").also { it.start() }
        bh = Handler(pollThread.looper)
        bh.post(tick)
        bh.postDelayed({ Py.resumeIfNeeded() }, 1500)      // process was killed while the bots ran -> start them again
    }

    private fun goForeground(text: String) {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, GloryService::class.java).setAction(ACT_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else Notification.Builder(this)
        val n = b.setContentTitle("MHX GLORY BOT").setContentText(text).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_delete, "Stop", stop).build()).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(7, n)
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        when (i?.action) {
            ACT_STOP -> { Py.command("stop"); idleTicks = 0 }
            ACT_FLOAT -> if (floatOn) removeFloat() else addFloat()
            ACT_FLOAT_OFF -> removeFloat()
        }
        return START_STICKY
    }

    private val tick = object : Runnable {
        override fun run() {
            try {
                val j = JSONObject(Py.logs(last))
                val st = j.optString("state")
                if (st == "RUNNING") Py.setResume(true, j.optString("guild"))
                val txt = when (st) { "RUNNING" -> "Running · ${j.optInt("up") / 60}m · guild ${j.optString("guild")}"; "STOPPING" -> "Stopping…"; else -> "Waiting for Guild UID" }
                (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(7, buildNote(txt))
                h.post {
                    if (j.optInt("last") < last) lines.clear()
                    last = j.optInt("last")
                    val arr = j.optJSONArray("lines")
                    if (arr != null && arr.length() > 0) {
                        for (k in 0 until arr.length()) {
                            val o = arr.getJSONObject(k); val m = o.optString("m")
                            lines.addLast("${o.optString("t")}  $m" to colorOf(m)); if (lines.size > 70) lines.removeFirst()
                        }
                        renderLog()
                    }
                    bubble?.alpha = if (st == "RUNNING") 1f else 0.7f
                    // nothing running and no floating window -> the service is not needed any more
                    if (st != "RUNNING" && st != "STOPPING" && !floatOn) { if (++idleTicks > 30) stopSelf() } else idleTicks = 0
                }
            } catch (_: Exception) {}
            bh.postDelayed(this, 1000)
        }
    }

    private fun buildNote(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, GloryService::class.java).setAction(ACT_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else Notification.Builder(this)
        return b.setContentTitle("MHX GLORY BOT").setContentText(text).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_delete, "Stop", stop).build()).build()
    }

    private fun colorOf(m: String): Int = when {
        Regex("error|✘|fail", RegexOption.IGNORE_CASE).containsMatchIn(m) -> 0xFFFF4D7A.toInt()
        Regex("glory|total:", RegexOption.IGNORE_CASE).containsMatchIn(m) -> 0xFFFFC857.toInt()
        m.startsWith("[SYSTEM]") -> 0xFFFFC857.toInt()
        m.startsWith(">") -> 0xFF6AB7FF.toInt()
        Regex("✅|✓|success|ready|joined", RegexOption.IGNORE_CASE).containsMatchIn(m) -> 0xFF37E6BF.toInt()
        else -> 0xFFDDDDEE.toInt()
    }

    private fun renderLog() {
        val lv = logView ?: return
        val sb = SpannableStringBuilder()
        for ((t, c) in lines) { val s = sb.length; sb.append(t).append('\n'); sb.setSpan(ForegroundColorSpan(c), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        lv.text = sb
        scroll?.post { scroll?.fullScroll(View.FOCUS_DOWN) }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun bg(c: Int, r: Int, stroke: Int = 0) = GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat(); if (stroke != 0) setStroke(dp(1), stroke) }

    private fun addFloat() {
        if (!canOverlay(this) || floatOn) return
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val dm = resources.displayMetrics
        // ----- bubble (starts at the top right) -----
        bubble = TextView(this).apply {
            text = "G"; gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = 20f; typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFFFFB23E.toInt(), 0xFFFF4D7A.toInt())).apply { shape = GradientDrawable.OVAL; setStroke(dp(2), 0x55FFFFFF) }
            elevation = dp(8).toFloat()
        }
        bp = WindowManager.LayoutParams(dp(52), dp(52), type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.START; x = dm.widthPixels - dp(70); y = dp(60) }
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        bubble!!.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = bp.x; oy = bp.y; moved = false }
                MotionEvent.ACTION_MOVE -> { val dx = e.rawX - sx; val dy = e.rawY - sy
                    if (abs(dx) > 10 || abs(dy) > 10) moved = true
                    if (moved) { bp.x = ox + dx.toInt(); bp.y = oy + dy.toInt(); try { wm.updateViewLayout(bubble, bp) } catch (_: Exception) {} } }
                MotionEvent.ACTION_UP -> if (!moved) openPanel()
            }
            true
        }
        // ----- panel (small live console) -----
        val title = TextView(this).apply { text = "● MHX GLORY BOT"; setTextColor(0xFFFFC857.toInt()); textSize = 12f; typeface = android.graphics.Typeface.MONOSPACE; setPadding(dp(10), dp(8), 0, dp(8)) }
        val close = TextView(this).apply { text = "—"; setTextColor(Color.WHITE); textSize = 18f; gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0); setOnClickListener { closePanel() } }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)); addView(close) }
        logView = TextView(this).apply { setTextColor(0xFFDDDDEE.toInt()); textSize = 11f; typeface = android.graphics.Typeface.MONOSPACE; setPadding(dp(10), dp(4), dp(10), dp(4)) }
        scroll = ScrollView(this).apply { addView(logView) }
        input = EditText(this).apply { hint = "command…"; setHintTextColor(0xFF777790.toInt()); setTextColor(Color.WHITE); textSize = 12f; maxLines = 1; isSingleLine = true
            background = bg(0xFF141B30.toInt(), 10, 0xFF2A3350.toInt()); setPadding(dp(10), dp(6), dp(10), dp(6)) }
        val send = TextView(this).apply { text = "➤"; setTextColor(Color.WHITE); gravity = Gravity.CENTER; textSize = 16f
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFF7A3D.toInt()) }
            setOnClickListener { val t = input?.text?.toString()?.trim().orEmpty(); if (t.isNotEmpty()) { Py.command(t); input?.setText("") } } }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(4), dp(8), dp(8))
            addView(input, LinearLayout.LayoutParams(0, dp(38), 1f)); addView(send, LinearLayout.LayoutParams(dp(38), dp(38)).apply { leftMargin = dp(6) }) }
        panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = bg(0xF2070A12.toInt(), 18, 0xFFFFC857.toInt()); elevation = dp(10).toFloat(); visibility = View.GONE
            addView(head); addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)); addView(bar) }
        pp = WindowManager.LayoutParams((dm.widthPixels * 0.82).toInt(), (dm.heightPixels * 0.42).toInt(), type,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.START; softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE }
        try { wm.addView(panel, pp); wm.addView(bubble, bp); floatOn = true; renderLog() } catch (_: Exception) { floatOn = false }
    }

    private fun openPanel() {
        val dm = resources.displayMetrics
        pp.x = (dm.widthPixels - pp.width) / 2; pp.y = (bp.y).coerceIn(dp(30), dm.heightPixels - pp.height - dp(30))
        try { wm.updateViewLayout(panel, pp) } catch (_: Exception) {}
        panel?.visibility = View.VISIBLE; bubble?.visibility = View.GONE; renderLog()
    }

    private fun closePanel() { panel?.visibility = View.GONE; bubble?.visibility = View.VISIBLE }

    private fun removeFloat() {
        try { panel?.let { wm.removeView(it) } } catch (_: Exception) {}
        try { bubble?.let { wm.removeView(it) } } catch (_: Exception) {}
        panel = null; bubble = null; floatOn = false
    }

    override fun onTaskRemoved(rootIntent: Intent?) { /* keep running: the bots live in this foreground service */ }

    override fun onDestroy() {
        removeFloat(); try { bh.removeCallbacks(tick); pollThread.quitSafely() } catch (_: Exception) {}; running = false
        try { wifi?.release() } catch (_: Exception) {}
        try { wake?.release() } catch (_: Exception) {}
        super.onDestroy()
    }
}
