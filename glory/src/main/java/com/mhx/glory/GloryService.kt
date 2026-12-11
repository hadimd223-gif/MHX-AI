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
    // Avoid rebuilding and reposting an identical foreground notification every polling tick.
    private var lastNotificationText: String? = null
    private val lines = ArrayDeque<Pair<String, Int>>()
    private var netCallback: android.net.ConnectivityManager.NetworkCallback? = null
    private val errorRx = Regex("error|✘|fail", RegexOption.IGNORE_CASE)
    private val gloryRx = Regex("glory|total:", RegexOption.IGNORE_CASE)
    private val okRx = Regex("✅|✓|success|ready|joined", RegexOption.IGNORE_CASE)
    private var idleTicks = 0
    private var wifi: WifiManager.WifiLock? = null
    private lateinit var pollThread: HandlerThread
    private lateinit var bh: Handler          // background handler: polling never blocks the main thread

    companion object {
        const val CH = "glory"
        const val ACT_STOP = "stop"; const val ACT_FLOAT = "float"; const val ACT_FLOAT_OFF = "float_off"
        @Volatile var floatOn = false
        @Volatile var running = false
        private const val MAX_LINES = 70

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
            // HIGH_PERF also works with the screen off; Android 14+ only offers LOW_LATENCY
            val mode = if (Build.VERSION.SDK_INT >= 34) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifi = w.createWifiLock(mode, "mhxglory:wifi").apply { setReferenceCounted(false); acquire() }
        } catch (_: Exception) {}
        try { goForeground("Ready") } catch (_: Throwable) { try { startForeground(7, buildNote("Ready")) } catch (_: Throwable) {} }
        pollThread = HandlerThread("glory-poll").also { it.start() }
        bh = Handler(pollThread.looper)
        bh.post(tick)
        bh.postDelayed({ Py.resumeIfNeeded() }, 1500)
        watchNetwork()
        h.postDelayed({ try { if (prefs().getBoolean("float", false) && canOverlay(this) && !floatOn) addFloat() } catch (_: Throwable) {} }, 600)      // process was killed while the bots ran -> start them again
    }

    /** The process already follows Android's default network. We only react to a switch by polling at once.
     *  (Binding the process to one network left new sockets on a dead one after Wi-Fi <-> data changes.) */
    private fun watchNetwork() {
        try {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val cb = object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(n: android.net.Network) { bh.removeCallbacks(tick); bh.post(tick) }
            }
            cm.registerDefaultNetworkCallback(cb)
            netCallback = cb
        } catch (_: Throwable) {}
    }

    private fun goForeground(text: String) {
        val n = buildNote(text)
        if (Build.VERSION.SDK_INT >= 34) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(7, n)
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        try {
            when (i?.action) {
                ACT_STOP -> { Py.command("stop"); idleTicks = 0 }
                ACT_FLOAT -> if (floatOn) removeFloat() else addFloat()
                ACT_FLOAT_OFF -> removeFloat()
            }
        } catch (_: Throwable) {}
        return START_STICKY
    }

    private val tick = object : Runnable {
        override fun run() {
            try {
                val j = JSONObject(Py.logs(last))
                val st = j.optString("state")
                if (st == "RUNNING") Py.setResume(true, j.optString("guild")) else if (j.optBoolean("timed_out")) Py.setResume(false)
                val txt = when (st) { "RUNNING" -> "Running · ${j.optInt("up") / 60}m · guild ${j.optString("guild")}"; "STOPPING" -> "Stopping…"; else -> "Waiting for Guild UID" }
                if (txt != lastNotificationText) {
                    (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(7, buildNote(txt))
                    lastNotificationText = txt
                }
                // parse and colour here, off the UI thread; the UI gets one batch
                val newest = j.optInt("last")
                val reset = newest < last
                last = newest
                val arr = j.optJSONArray("lines")
                val batch = ArrayList<Pair<String, Int>>()
                if (arr != null) for (k in maxOf(0, arr.length() - MAX_LINES) until arr.length()) {
                    val o = arr.getJSONObject(k); val m = o.optString("m")
                    batch.add("${o.optString("t")}  $m" to colorOf(m))
                }
                h.post {
                    if (reset) lines.clear()
                    if (batch.isNotEmpty()) {
                        for (line in batch) { lines.addLast(line); if (lines.size > MAX_LINES) lines.removeFirst() }
                        renderLog()
                    }
                    bubble?.alpha = if (st == "RUNNING") 1f else 0.7f
                    // nothing running and no floating window -> the service is not needed any more
                    if (st != "RUNNING" && st != "STOPPING" && !floatOn) { if (++idleTicks > 30000 / pollMs()) stopSelf() } else idleTicks = 0
                }
            } catch (_: Throwable) {}
            bh.removeCallbacks(this)
            bh.postDelayed(this, pollMs())
        }
    }

    private fun panelOpen() = floatOn && panel?.visibility == View.VISIBLE
    /** Fast while someone is reading the console, light on the battery otherwise. */
    private fun pollMs(): Long = if (panelOpen()) 400L else 1000L

    private fun buildNote(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, GloryService::class.java).setAction(ACT_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else Notification.Builder(this)
        return b.setContentTitle("MHX GLORY BOT").setContentText(text).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_delete, "Stop", stop).build()).build()
    }

    private fun colorOf(m: String): Int = when {
        errorRx.containsMatchIn(m) -> 0xFFFF4D7A.toInt()
        gloryRx.containsMatchIn(m) -> 0xFFFFC857.toInt()
        m.startsWith("[SYSTEM]") -> 0xFFFFC857.toInt()
        m.startsWith(">") -> 0xFF6AB7FF.toInt()
        okRx.containsMatchIn(m) -> 0xFF37E6BF.toInt()
        else -> 0xFFDDDDEE.toInt()
    }

    private fun renderLog() {
        val lv = logView ?: return
        if (!panelOpen()) return          // hidden panel: no layout work
        val sv = scroll ?: return
        // follow new lines only if the user is already at the bottom
        val follow = lv.height - (sv.scrollY + sv.height) < dp(40)
        val sb = SpannableStringBuilder()
        for ((t, c) in lines) { val s = sb.length; sb.append(t).append('\n'); sb.setSpan(ForegroundColorSpan(c), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        lv.text = sb
        // scrollTo keeps the keyboard focus in the command box (fullScroll could steal it)
        if (follow) sv.post { sv.scrollTo(0, lv.height) }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun screenW(): Int = try { if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.width() else resources.displayMetrics.widthPixels } catch (_: Throwable) { resources.displayMetrics.widthPixels }
    private fun screenH(): Int = try { if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.height() else resources.displayMetrics.heightPixels } catch (_: Throwable) { resources.displayMetrics.heightPixels }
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
            .apply { gravity = Gravity.TOP or Gravity.START; x = (screenW() - dp(70)).coerceAtLeast(0); y = dp(60) }
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        bubble!!.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = bp.x; oy = bp.y; moved = false }
                MotionEvent.ACTION_MOVE -> { val dx = e.rawX - sx; val dy = e.rawY - sy
                    if (abs(dx) > 10 || abs(dy) > 10) moved = true
                    if (moved) {
                        bp.x = (ox + dx.toInt()).coerceIn(0, (screenW() - bp.width).coerceAtLeast(0))
                        bp.y = (oy + dy.toInt()).coerceIn(0, (screenH() - bp.height).coerceAtLeast(0))
                        try { wm.updateViewLayout(bubble, bp) } catch (_: Throwable) {} } }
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
            setOnClickListener { try { val t = input?.text?.toString()?.trim().orEmpty(); if (t.isNotEmpty()) { Py.command(t); input?.setText("") } } catch (_: Throwable) {} } }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(4), dp(8), dp(8))
            addView(input, LinearLayout.LayoutParams(0, dp(38), 1f)); addView(send, LinearLayout.LayoutParams(dp(38), dp(38)).apply { leftMargin = dp(6) }) }
        panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = bg(0xF2070A12.toInt(), 18, 0xFFFFC857.toInt()); elevation = dp(10).toFloat(); visibility = View.GONE
            addView(head); addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)); addView(bar) }
        pp = WindowManager.LayoutParams((dm.widthPixels * 0.82).toInt(), (dm.heightPixels * 0.42).toInt(), type,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.START; softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE }
        try {
            wm.addView(panel, pp); wm.addView(bubble, bp); floatOn = true; renderLog()
            prefs().edit().putBoolean("float", true).apply()          // remember: bring the bubble back after Android kills the process
        } catch (_: Throwable) { floatOn = false; try { panel?.let { wm.removeView(it) } } catch (_: Throwable) {} }
    }

    private fun openPanel() {
        try {
            val w = screenW(); val h = screenH()
            pp.width = (w * 0.82).toInt().coerceAtLeast(dp(220)).coerceAtMost(w)
            pp.height = (h * 0.5).toInt().coerceAtLeast(dp(160)).coerceAtMost(h)
            pp.x = ((w - pp.width) / 2).coerceAtLeast(0)
            val maxY = (h - pp.height - dp(30)).coerceAtLeast(0)
            pp.y = bp.y.coerceIn(0, maxY)
            panel?.visibility = View.VISIBLE; bubble?.visibility = View.GONE
            wm.updateViewLayout(panel, pp); renderLog()
            panel?.let { p -> p.alpha = 0f; p.animate().alpha(1f).setDuration(120).start() }
            scroll?.post { scroll?.scrollTo(0, logView?.height ?: 0) }
            bh.removeCallbacks(tick); bh.post(tick)
        } catch (_: Throwable) { try { closePanel() } catch (_: Throwable) {} }
    }

    private fun closePanel() { try { panel?.visibility = View.GONE; bubble?.visibility = View.VISIBLE } catch (_: Throwable) {} }

    private fun removeFloat(forget: Boolean = true) {
        try { panel?.let { wm.removeView(it) } } catch (_: Throwable) {}
        try { bubble?.let { wm.removeView(it) } } catch (_: Throwable) {}
        panel = null; bubble = null; floatOn = false
        if (forget) try { prefs().edit().putBoolean("float", false).apply() } catch (_: Throwable) {}
    }
    private fun prefs() = getSharedPreferences("glory", 0)

    /** Rotation / game switching orientation: re-clamp the bubble so it can never end up off-screen. */
    override fun onConfigurationChanged(c: android.content.res.Configuration) {
        super.onConfigurationChanged(c)
        h.post { try { if (floatOn) {
            bp.x = bp.x.coerceIn(0, (screenW() - bp.width).coerceAtLeast(0)); bp.y = bp.y.coerceIn(0, (screenH() - bp.height).coerceAtLeast(0))
            wm.updateViewLayout(bubble, bp); closePanel() } } catch (_: Throwable) {} }
    }

    override fun onTaskRemoved(rootIntent: Intent?) { /* keep running: the bots live in this foreground service */ }

    override fun onDestroy() {
        removeFloat(false)
        netCallback?.let { try { (getSystemService(CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).unregisterNetworkCallback(it) } catch (_: Throwable) {} }
        try { bh.removeCallbacks(tick); pollThread.quitSafely() } catch (_: Exception) {}; running = false
        try { wifi?.release() } catch (_: Exception) {}
        try { wake?.release() } catch (_: Exception) {}
        super.onDestroy()
    }
}
