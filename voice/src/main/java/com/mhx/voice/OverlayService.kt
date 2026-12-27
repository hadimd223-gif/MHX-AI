package com.mhx.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject

/** The floating soundboard that sits above every app (games, calls ...). */
class OverlayService : Service() {
    companion object {
        @Volatile var running = false
        private var inst: OverlayService? = null
        private const val CH = "mhxvoice"
        fun start(ctx: Context) {
            val i = Intent(ctx, OverlayService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, OverlayService::class.java)) }
        fun canDraw(ctx: Context) = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(ctx)
        fun refresh(ctx: Context) { inst?.let { s -> s.ui.post { s.fill() } } }
    }

    private val BG = Color.parseColor("#F507090F")
    private val LINE = Color.parseColor("#FF4A3A1C")
    private val CYAN = Color.parseColor("#FFF6D27F")
    private val BLUE = Color.parseColor("#FFC8912F")
    private val TXT = Color.parseColor("#FFF4F1E8")
    private val MUTED = Color.parseColor("#FF9AA3B5")
    private val OK = Color.parseColor("#FF37E6BF")
    private val BAD = Color.parseColor("#FFFF4D7A")

    val ui = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var panel: LinearLayout? = null
    private var bubble: ImageView? = null
    private var panelLp: WindowManager.LayoutParams? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private lateinit var connBtn: TextView
    private lateinit var soundChip: TextView
    private lateinit var status: TextView
    private lateinit var rows: LinearLayout
    private var scroll: ScrollView? = null
    private var titleTv: TextView? = null
    private val sizeChips = ArrayList<TextView>()
    private var sizeIdx = 1   // 0 = Small, 1 = Medium, 2 = Large
    private val rings = HashMap<String, View>()
    private var voices: List<Voice> = emptyList()
    private var soundOn = false
    private var cloneTab = false
    private var cloneBusy = false
    private val tabs = ArrayList<TextView>()
    private val genders = ArrayList<TextView>()
    private lateinit var cloneBox: LinearLayout
    private lateinit var liveBtn: TextView
    private val sliders = ArrayList<android.widget.SeekBar>()
    private val sliderText = ArrayList<TextView>()
    private val adjKeys = arrayOf("vol", "noise", "tone", "sharp")
    private val adjNames = arrayOf("Volume", "Noise reduction", "Tone", "চিকন / ভারী")
    private val adjMin = intArrayOf(0, 0, -12, -10)
    private val adjMax = intArrayOf(100, 100, 12, 10)
    private val adjDef = intArrayOf(50, 0, 0, 0)
    private val listener: (String) -> Unit = { id ->
        ui.post {
            refreshPlaying(id)
            if (Engine.lastError.isNotEmpty()) { say("⚠ " + Engine.lastError, BAD) }
            else if (id.isNotEmpty()) say("▶ Playing…", OK)
            else say("Tap a voice to play · tap again to stop", MUTED)
        }
    }
    private val tick = object : Runnable {
        override fun run() {
            checkSession()
            ui.postDelayed(this, 45000)
        }
    }

    private fun prefs() = getSharedPreferences("voice", 0)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun shape(color: Int, r: Int, stroke: Int = 0, sw: Int = 1) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(r).toFloat(); if (stroke != 0) setStroke(dp(sw), stroke)
    }
    private fun grad(c1: Int, c2: Int, r: Int) = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(c1, c2)).apply { cornerRadius = dp(r).toFloat() }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        inst = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") { stopSelf(); return START_NOT_STICKY }
        goForeground()
        if (!sessionOk()) { Toast.makeText(this, "Login first / Key expired", Toast.LENGTH_LONG).show(); stopSelf(); return START_NOT_STICKY }
        if (!canDraw(this)) { stopSelf(); return START_NOT_STICKY }
        if (panel == null) {
            try {
                soundOn = prefs().getBoolean("soundon", false)
                build()
                Engine.listeners.add(listener)
                running = true
                ui.postDelayed(tick, 45000)
            } catch (e: Throwable) {
                Toast.makeText(this, "Overlay failed: " + (e.message ?: ""), Toast.LENGTH_LONG).show()
                stopSelf()
            }
        } else fill()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        inst = null
        ui.removeCallbacksAndMessages(null)
        Engine.listeners.remove(listener)
        try { Engine.stopAll(this) } catch (_: Throwable) {}
        PolicyRoute.onLiveEnd = null
        try { Inject.disarm() } catch (_: Throwable) {}
        try { panel?.let { wm.removeView(it) } } catch (_: Throwable) {}
        try { bubble?.let { wm.removeView(it) } } catch (_: Throwable) {}
        panel = null; bubble = null
        super.onDestroy()
    }

    private fun goForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CH, "M H X VOICE", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, OverlayService::class.java).setAction("STOP"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else @Suppress("DEPRECATION") Notification.Builder(this)
        b.setContentTitle("M H X VOICE").setContentText("Floating soundboard is on").setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(open).setOngoing(true)
        if (Build.VERSION.SDK_INT >= 23) b.addAction(Notification.Action.Builder(null, "Stop", stop).build())
        else @Suppress("DEPRECATION") b.addAction(0, "Stop", stop)
        val n = b.build()
        if (Build.VERSION.SDK_INT >= 34) {
            var t = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            // the microphone type is only allowed once RECORD_AUDIO is granted (else the system throws)
            if (checkSelfPermission("android.permission.RECORD_AUDIO") == android.content.pm.PackageManager.PERMISSION_GRANTED) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            try { startForeground(7, n, t) } catch (_: Throwable) { startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) }
        } else startForeground(7, n)
    }

    private fun sessionOk(): Boolean {
        val u = prefs().getLong("until", 0L) * 1000L + prefs().getLong("skew", 0L)
        return prefs().getString("token", "").orEmpty().isNotEmpty() && u > System.currentTimeMillis()
    }

    private fun checkSession() {
        if (!sessionOk()) { ui.post { Toast.makeText(this, "M H X VOICE: key expired", Toast.LENGTH_LONG).show(); stopSelf() }; return }
        Thread {
            val tok = prefs().getString("token", "").orEmpty()
            val r = Net.post(this, "/api/voice/me", "{}", tok)
            if (r.first == 401 || r.first == 403) {
                prefs().edit().remove("token").apply()
                ui.post { Toast.makeText(this, "M H X VOICE: logged out by server", Toast.LENGTH_LONG).show(); stopSelf() }
            }
        }.start()
    }

    private fun lp(w: Int, h: Int): WindowManager.LayoutParams {
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        return WindowManager.LayoutParams(w, h, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.START }
    }

    private fun drag(handle: View, params: () -> WindowManager.LayoutParams, target: () -> View?, onTap: (() -> Unit)? = null) {
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        handle.setOnTouchListener { _, e ->
            val p = params()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = p.x; oy = p.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - sx).toInt(); val dy = (e.rawY - sy).toInt()
                    if (!moved && (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6))) moved = true
                    if (moved) {
                        p.x = ox + dx; p.y = oy + dy
                        target()?.let { try { wm.updateViewLayout(it, p) } catch (_: Throwable) {} }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) onTap?.invoke()
                    else prefs().edit().putInt("ox", p.x).putInt("oy", p.y).apply()
                }
            }
            true
        }
    }

    private fun build() {
        val dm = resources.displayMetrics
        sizeIdx = prefs().getInt("size", 1).coerceIn(0, 2)
        val w = panelW()
        val ox = prefs().getInt("ox", dp(10)); val oy = prefs().getInt("oy", dp(80))

        val p = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(BG, 26, LINE, 2)
            setPadding(dp(10), dp(8), dp(10), dp(10)); elevation = dp(16).toFloat()
        }
        // ---- header: logo + name (drag here) ... SOUND chip, minimize, close
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val logo = ImageView(this).apply { setImageResource(R.drawable.logo_round) }
        head.addView(logo, LinearLayout.LayoutParams(dp(34), dp(34)))
        val title = TextView(this).apply {
            text = "M H X  VOICE  ♛"; setTextColor(CYAN); textSize = 12.5f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.06f; maxLines = 1
        }
        titleTv = title
        title.visibility = if (sizeIdx == 0) View.GONE else View.VISIBLE
        head.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(8) })
        soundChip = TextView(this).apply {
            textSize = 10.5f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); gravity = Gravity.CENTER
            setPadding(dp(9), dp(5), dp(9), dp(5)); setOnClickListener { setSound(!soundOn) }
        }
        head.addView(soundChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        fun iconBtn(t: String, click: () -> Unit) = TextView(this).apply {
            text = t; setTextColor(TXT); textSize = 19f; gravity = Gravity.CENTER; setOnClickListener { click() }
            background = shape(Color.parseColor("#26FFFFFF"), 14)
        }
        head.addView(iconBtn("–") { minimize() }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { leftMargin = dp(12) })
        head.addView(iconBtn("✕") { stopSelf() }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { leftMargin = dp(14) })
        p.addView(head, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))

        // ---- connect button
        connBtn = TextView(this).apply {
            gravity = Gravity.CENTER; textSize = 13.5f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(10), dp(11), dp(10), dp(11)); setOnClickListener { connect() }
        }
        idleConn()
        p.addView(connBtn, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(9) })
        status = TextView(this).apply { textSize = 10.5f; setTextColor(MUTED); gravity = Gravity.CENTER; setPadding(0, dp(5), 0, dp(5)); maxLines = 2 }
        p.addView(status, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        say("Tap a voice to play · tap again to stop", MUTED)

        // ---- category tabs
        val tabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tabs.clear()
        listOf("🎙 ভয়েস", "🧬 ক্লোন ভয়েস").forEachIndexed { i, t ->
            val c = pill(t) { showTab(i == 1) }
            tabs.add(c)
            tabRow.addView(c, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i == 1) leftMargin = dp(6) })
        }
        p.addView(tabRow, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })

        // ---- window size: Small / Medium / Large
        val sizeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        sizeRow.addView(TextView(this).apply { text = "Size"; setTextColor(MUTED); textSize = 11f }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sizeChips.clear()
        listOf("Small", "Medium", "Large").forEachIndexed { i, t ->
            val c = TextView(this).apply {
                text = t; textSize = 11f; gravity = Gravity.CENTER; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(dp(11), dp(6), dp(11), dp(6)); setOnClickListener { setSize(i) }
            }
            sizeChips.add(c)
            sizeRow.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6) })
        }
        p.addView(sizeRow, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        paintSizeChips()

        // ---- voices
        val sv = ScrollView(this).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sv.addView(rows, FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        scroll = sv
        p.addView(sv, LinearLayout.LayoutParams(-1, scrollH()))

        cloneBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        genders.clear()
        val names = listOf("🚫\nNone", "👩\nমেয়ে", "👨\nছেলে", "😎\nSmooth", "🐿\nCartoon", "👽\nAlien", "🧝\nElf", "🗿\nHeavy", "🎚\nCustomize")
        names.chunked(3).forEachIndexed { row, list ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            list.forEachIndexed { col, t ->
                val id = row * 3 + col
                val c = pill(t) {
                    if (id == 8 && VoiceChanger.customF0 <= 0) { say("আগে অডিও আপলোড করুন", BAD); return@pill }
                    prefs().edit().putInt("clonepreset", id).apply()
                    PolicyRoute.preset = id      // switches at once, also while running
                    loadAdjust(id)
                    paintClone()
                }
                genders.add(c)
                line.addView(c, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (col > 0) leftMargin = dp(6) })
            }
            repeat(3 - list.size) { line.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { leftMargin = dp(6) }) }
            cloneBox.addView(line, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        }
        val up = pill("⬆ ৩০ সেকেন্ডের অডিও আপলোড") {
            startActivity(Intent(this, PickVoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        paintPill(up, false)
        cloneBox.addView(up, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        val saved = getSharedPreferences("mhxclone", Context.MODE_PRIVATE)
        VoiceChanger.customF0 = saved.getFloat("f0", 0f).toDouble()
        VoiceChanger.customTilt = saved.getFloat("tilt", 0f).toDouble()
        sliders.clear(); sliderText.clear()
        adjKeys.indices.forEach { k ->
            val label = TextView(this).apply { textSize = 12f; setTextColor(MUTED) }
            val bar = android.widget.SeekBar(this).apply { max = adjMax[k] - adjMin[k] }
            bar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: android.widget.SeekBar?, v: Int, user: Boolean) {
                    val value = v + adjMin[k]
                    showAdjust(k, value)
                    if (user) {
                        saved.edit().putInt(adjKeys[k] + prefs().getInt("clonepreset", 1), value).apply()
                        setAdjust(k, value)
                    }
                }
                override fun onStartTrackingTouch(s: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(s: android.widget.SeekBar?) {}
            })
            sliders.add(bar); sliderText.add(label)
            cloneBox.addView(label, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
            cloneBox.addView(bar, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        loadAdjust(prefs().getInt("clonepreset", 1))
        liveBtn = pill("") { toggleLive() }.apply { textSize = 16f; setPadding(dp(10), dp(15), dp(10), dp(15)) }
        cloneBox.addView(liveBtn, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        val rep = pill("📋 রিপোর্ট কপি করুন") { copyReport() }
        paintPill(rep, false)
        cloneBox.addView(rep, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        val cs = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(cloneBox) }
        p.addView(cs, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        PolicyRoute.onLiveEnd = { why -> ui.post { paintClone(); say("⚠ $why", BAD) } }

        panel = p
        panelLp = lp(w, ViewGroup.LayoutParams.WRAP_CONTENT).apply { x = ox; y = oy }
        drag(head, { panelLp!! }, { panel })
        wm.addView(p, panelLp)
        setSound(soundOn)
        fill()
        showTab(cloneTab)

        // ---- minimized bubble
        val b = ImageView(this).apply {
            setImageResource(R.drawable.logo_round); background = shape(Color.parseColor("#EE07090F"), 30, CYAN, 2)
            setPadding(dp(4), dp(4), dp(4), dp(4)); elevation = dp(10).toFloat(); visibility = View.GONE
        }
        bubble = b
        bubbleLp = lp(dp(58), dp(58)).apply { x = ox; y = oy }
        drag(b, { bubbleLp!! }, { bubble }) { expand() }
        wm.addView(b, bubbleLp)
    }

    private fun pill(t: String, click: () -> Unit) = TextView(this).apply {
        text = t; textSize = 12f; gravity = Gravity.CENTER; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setPadding(dp(8), dp(9), dp(8), dp(9)); setOnClickListener { click() }
    }

    private fun paintPill(c: TextView, on: Boolean) {
        c.setTextColor(if (on) Color.parseColor("#FF1A1204") else MUTED)
        c.background = if (on) grad(CYAN, BLUE, 12) else shape(Color.parseColor("#26FFFFFF"), 12, LINE)
    }

    private fun showTab(clone: Boolean) {
        cloneTab = clone
        tabs.forEachIndexed { i, c -> paintPill(c, (i == 1) == clone) }
        scroll?.visibility = if (clone) View.GONE else View.VISIBLE
        (cloneBox.parent as View).apply {
            visibility = if (clone) View.VISIBLE else View.GONE
            if (clone) layoutParams = (layoutParams as LinearLayout.LayoutParams).apply { height = scrollH() }
        }
        paintClone()
    }

    private fun showAdjust(k: Int, v: Int) {
        sliderText[k].text = adjNames[k] + "   " + (if (k >= 2 && v > 0) "+$v" else "$v")
    }

    private fun setAdjust(k: Int, v: Int) {
        when (k) {
            0 -> VoiceChanger.adjVolume = v
            1 -> VoiceChanger.adjNoise = v
            2 -> VoiceChanger.adjTone = v
            else -> VoiceChanger.adjSharp = v
        }
    }

    /** Every voice keeps its own slider positions. */
    private fun loadAdjust(id: Int) {
        if (sliders.size < adjKeys.size) return
        val saved = getSharedPreferences("mhxclone", Context.MODE_PRIVATE)
        adjKeys.indices.forEach { k ->
            val v = saved.getInt(adjKeys[k] + id, adjDef[k])
            sliders[k].progress = v - adjMin[k]
            showAdjust(k, v)
            setAdjust(k, v)
        }
    }

    private fun paintClone() {
        val sel = prefs().getInt("clonepreset", 1)
        genders.forEachIndexed { i, c -> paintPill(c, i == sel) }
        val on = PolicyRoute.live
        liveBtn.text = if (cloneBusy) "চালু হচ্ছে…" else if (on) "■  Stop" else "▶  Start"
        liveBtn.isEnabled = !cloneBusy
        liveBtn.setTextColor(if (on) Color.WHITE else Color.parseColor("#FF04140E"))
        liveBtn.background = if (on) grad(BAD, Color.parseColor("#FFB02A55"), 16) else grad(OK, Color.parseColor("#FF19B88C"), 16)
    }

    private val meter = object : Runnable {
        override fun run() {
            if (!PolicyRoute.live) return
            val lvl = minOf(100, PolicyRoute.peakNow * 100 / 8000)
            say("● লাইভ · মাইক $lvl% · পাঠানো ${PolicyRoute.sentFrames / 50} সেকেন্ড", if (lvl > 0) OK else BAD)
            ui.postDelayed(this, 500)
        }
    }

    private fun copyReport() {
        say("রিপোর্ট বানানো হচ্ছে…", MUTED)
        // taken now, so keep Start on and the other app's call open while pressing this
        val head = "live=${PolicyRoute.live} ready=${PolicyRoute.ready} micOn=${PolicyRoute.micOn} peak=${PolicyRoute.peakNow} sent=${PolicyRoute.sentFrames} mode=${Inject.mode} error=${PolicyRoute.error}"
        Thread {
            val dump = try {
                if (Inject.mode.isEmpty()) "not connected" else Priv.run(
                    "getprop ro.product.model; getprop ro.build.version.release; appops get $packageName RECORD_AUDIO; " +
                    "dumpsys audio | grep -iE 'rec(ord|ording)|silenced|AudioPolicy|mix' | tail -n 60; " +
                    "dumpsys media.audio_policy | grep -iE -A3 'input|mix|silenced' | head -n 120", Inject.mode, 15000).second
            } catch (t: Throwable) { t.message ?: "error" }
            val text = head + "\n" + PolicyRoute.log.toString().takeLast(3000) + "\n" + dump.take(12000)
            ui.post {
                (getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                    .setPrimaryClip(android.content.ClipData.newPlainText("mhx report", text))
                say("রিপোর্ট কপি হয়েছে — চ্যাটে পেস্ট করুন", OK)
            }
        }.start()
    }

    private fun toggleLive() {
        if (PolicyRoute.live) { Thread { PolicyRoute.stopLive(); ui.post { paintClone(); say("ক্লোন ভয়েস বন্ধ", MUTED) } }.start(); return }
        if (!sessionOk()) { stopSelf(); return }
        goForeground()      // adds the microphone service type if the permission was granted after the window opened
        cloneBusy = true; paintClone()
        val sel = prefs().getInt("clonepreset", 1)
        Thread {
            var connectedNow = false
            val err = try {
                if (!Inject.connected) connectedNow = Inject.connect(this).startsWith("OK:")
                if (!Inject.connected) "Shizuku বা Root permission দিন"
                else {
                    if (Inject.mode == "root") Priv.run("appops set $packageName RECORD_AUDIO allow", Inject.mode, 5000)
                    if (PolicyRoute.always) { PolicyRoute.disarm(); PolicyRoute.always = false }
                    if (!PolicyRoute.ready) PolicyRoute.arm(this, Inject.mode, true)
                    if (running) PolicyRoute.startLive(this, sel) else null
                }
            } catch (t: Throwable) { t.message ?: "error" }
            ui.post {
                cloneBusy = false
                if (!running) { PolicyRoute.disarm(); return@post }
                if (connectedNow) paintConnected("OK:" + Inject.mode)
                paintClone()
                if (err != null) say("⚠ $err", BAD) else { ui.removeCallbacks(meter); ui.post(meter) }
            }
        }.start()
    }

    private fun panelW(): Int {
        val maxW = resources.displayMetrics.widthPixels - dp(20)
        return minOf(maxW, dp(when (sizeIdx) { 0 -> 250; 2 -> 390; else -> 312 }))
    }

    private fun scrollH(): Int {
        val maxH = resources.displayMetrics.heightPixels
        return when (sizeIdx) {
            0 -> minOf(dp(190), (maxH * 0.30f).toInt())
            2 -> minOf(dp(440), (maxH * 0.58f).toInt())
            else -> minOf(dp(270), (maxH * 0.42f).toInt())
        }
    }

    private fun paintSizeChips() {
        sizeChips.forEachIndexed { i, c ->
            val on = i == sizeIdx
            c.setTextColor(if (on) Color.parseColor("#FF1A1204") else MUTED)
            c.background = if (on) grad(CYAN, BLUE, 12) else shape(Color.parseColor("#26FFFFFF"), 12, LINE)
        }
    }

    private fun setSize(i: Int) {
        sizeIdx = i
        prefs().edit().putInt("size", i).apply()
        paintSizeChips()
        titleTv?.visibility = if (i == 0) View.GONE else View.VISIBLE
        val pl = panelLp ?: return
        pl.width = panelW()
        scroll?.let { it.layoutParams = (it.layoutParams as LinearLayout.LayoutParams).apply { height = scrollH() } }
        panel?.let { try { wm.updateViewLayout(it, pl) } catch (_: Throwable) {} }
        fill()
    }

    private fun minimize() {
        val bl = bubbleLp ?: return; val pl = panelLp ?: return
        bl.x = pl.x; bl.y = pl.y
        panel?.visibility = View.GONE
        bubble?.let { it.visibility = View.VISIBLE; try { wm.updateViewLayout(it, bl) } catch (_: Throwable) {} }
    }

    private fun expand() {
        val bl = bubbleLp ?: return; val pl = panelLp ?: return
        pl.x = bl.x; pl.y = bl.y
        bubble?.visibility = View.GONE
        panel?.let { it.visibility = View.VISIBLE; try { wm.updateViewLayout(it, pl) } catch (_: Throwable) {} }
        fill()
    }

    private fun say(t: String, c: Int) { status.text = t; status.setTextColor(c) }

    private fun setSound(on: Boolean) {
        soundOn = on
        prefs().edit().putBoolean("soundon", on).apply()
        soundChip.text = if (on) "🔊 SOUND ON" else "🔇 SOUND OFF"
        soundChip.setTextColor(if (on) Color.parseColor("#FF1A1204") else MUTED)
        soundChip.background = if (on) grad(CYAN, BLUE, 12) else shape(Color.parseColor("#26FFFFFF"), 12, LINE)
    }

    private fun idleConn() {
        connBtn.text = "⚡  Connecting"
        connBtn.setTextColor(Color.parseColor("#FF1A1204"))
        connBtn.background = grad(CYAN, BLUE, 16)
    }

    private fun paintConnected(r: String) {
        val m = if (r.endsWith("shizuku")) "Shizuku" else "Root"
        connBtn.text = "✓  Connected • $m"
        connBtn.setTextColor(Color.parseColor("#FF04140E")); connBtn.background = grad(OK, Color.parseColor("#FF19B88C"), 16)
        say(Inject.info.lines().lastOrNull().orEmpty(), if (Inject.info.contains("⚠")) BAD else MUTED)
    }

    private fun paintNoPerm() {
        connBtn.text = "✕  Permission not allowed"
        connBtn.setTextColor(Color.WHITE); connBtn.background = grad(BAD, Color.parseColor("#FFB02A55"), 16)
        say(Inject.info.ifEmpty { "Give Shizuku or Root permission to M H X VOICE, then tap again" }, BAD)
    }

    private fun connect() {
        connBtn.text = "Connecting…"; connBtn.isEnabled = false
        Thread {
            val r = try { Inject.connect(this) } catch (t: Throwable) { Inject.info = "Error: " + (t.message ?: ""); "NOPERM" }
            ui.post {
                connBtn.isEnabled = true
                if (r.startsWith("OK:")) paintConnected(r) else paintNoPerm()
            }
        }.start()
    }

    private fun decode(path: String): Bitmap? = try {
        val o = BitmapFactory.Options().apply { inSampleSize = 4 }
        BitmapFactory.decodeFile(path, o)
    } catch (_: Throwable) { null }

    /** (re)builds the voice grid */
    fun fill() {
        voices = VoiceStore.list(this)
        rows.removeAllViews(); rings.clear()
        if (voices.isEmpty()) {
            rows.addView(TextView(this).apply {
                text = "No voices yet.\nOpen the app → ➕ Add voice"; setTextColor(MUTED); textSize = 12f; gravity = Gravity.CENTER; setPadding(0, dp(26), 0, dp(26))
            }, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
            return
        }
        val inner = (panelLp?.width ?: dp(312)) - dp(20)
        val gap = dp(6)
        val size = (inner - gap * 2) / 3
        var i = 0
        while (i < voices.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (k in 0 until 3) {
                val v = voices.getOrNull(i + k)
                if (v != null) row.addView(tile(v, size), LinearLayout.LayoutParams(size, size).apply { rightMargin = if (k < 2) gap else 0 })
                else row.addView(View(this), LinearLayout.LayoutParams(size, size).apply { rightMargin = if (k < 2) gap else 0 })
            }
            rows.addView(row, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = gap })
            i += 3
        }
        refreshPlaying(Engine.current)
    }

    private fun tile(v: Voice, size: Int): View {
        val f = FrameLayout(this)
        f.background = shape(Color.parseColor("#FF111522"), 16, LINE)
        f.clipToOutline = true
        val bm = if (v.img) decode(VoiceStore.img(this, v.id).absolutePath) else null
        if (bm != null) {
            val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageBitmap(bm) }
            f.addView(iv, FrameLayout.LayoutParams(-1, -1))
        } else {
            f.addView(TextView(this).apply { text = "🎙"; textSize = 24f; gravity = Gravity.CENTER; alpha = 0.85f }, FrameLayout.LayoutParams(-1, -1))
        }
        f.addView(TextView(this).apply {
            text = v.name; setTextColor(Color.WHITE); textSize = 10f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER
            setPadding(dp(4), dp(3), dp(4), dp(3)); setBackgroundColor(Color.parseColor("#B8050B14"))
        }, FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        val ring = FrameLayout(this).apply { background = shape(Color.parseColor("#22F6D27F"), 16, CYAN, 3); visibility = View.GONE }
        ring.addView(TextView(this).apply { text = "■"; setTextColor(CYAN); textSize = 16f; gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
        f.addView(ring, FrameLayout.LayoutParams(-1, -1))
        rings[v.id] = ring
        f.setOnClickListener { toggle(v) }
        return f
    }

    private fun toggle(v: Voice) {
        if (!sessionOk()) { stopSelf(); return }
        if (PolicyRoute.live) { say("আগে ক্লোন ভয়েস Stop করুন", BAD); return }
        if (Inject.connected) { Engine.toggle(this, v, true, soundOn); return }
        // not connected yet -> connect automatically, then play
        say("Connecting…", MUTED)
        Thread {
            val r = try { Inject.connect(this) } catch (t: Throwable) { Inject.info = "Error: " + (t.message ?: ""); "NOPERM" }
            ui.post {
                if (r.startsWith("OK:")) { paintConnected(r); Engine.toggle(this, v, true, soundOn) }
                else { paintNoPerm() }
            }
        }.start()
    }

    private fun refreshPlaying(id: String) {
        for ((k, r) in rings) r.visibility = if (k == id && id.isNotEmpty()) View.VISIBLE else View.GONE
    }
}
