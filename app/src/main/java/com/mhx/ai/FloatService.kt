package com.mhx.ai

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.*
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Base64
import android.view.*
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

/**
 * MHX AI floating assistant (the only assistant mode now - the always-listening "MHX" wake word was removed).
 * A round bubble floats over every app. Tap it -> the panel opens and the mic starts. Say (or type) anything:
 * phone commands run at once (open apps, tap, type, send messages, scroll, volume, lock / unlock ...), everything else is
 * answered by the AI and read aloud in the voice saved in the profile. "Screen" lets the AI look at the screen too.
 * Free users: 1 hour per day while the panel is open (counted on the server). VIP: unlimited.
 */
class FloatService : Service() {
    private lateinit var wm: WindowManager
    private var bubble: TextView? = null
    private var panel: LinearLayout? = null
    private var answer: TextView? = null
    private var input: EditText? = null
    private var mic: TextView? = null
    private var status: TextView? = null
    private var langBtn: TextView? = null
    private var voiceBtn: TextView? = null
    private var screenBtn: TextView? = null
    private var screenAlways = false     // "👁 On": the AI always gets a screenshot with the question
    private lateinit var bp: WindowManager.LayoutParams
    private lateinit var pp: WindowManager.LayoutParams
    private var panelOpen = false

    private var mode = M_NONE            // what the recogniser is doing right now
    private var tok = 0                  // bumps whenever listening is (re)started or cancelled -> stale callbacks are ignored
    private var busy = false             // a command is being processed
    private var cmdFromPanel = false     // the current one-shot listening was started from the bubble panel
    private var recognizer: SpeechRecognizer? = null
    private lateinit var cmds: Commands
    private lateinit var speaker: Speaker
    private lateinit var card: AnswerCard
    private val h = Handler(Looper.getMainLooper())
    private val prefs get() = getSharedPreferences("mhx", 0)
    private var langBn: Boolean
        get() = prefs.getString("lang", "bn") == "bn"
        set(v) { prefs.edit().putString("lang", if (v) "bn" else "en").apply() }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        cmds = Commands(this)
        speaker = Speaker(this)
        card = AnswerCard(this, wm, h)
        if (Build.VERSION.SDK_INT >= 26) { try { (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).deleteNotificationChannel("mhx") } catch (_: Exception) {} }
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        try { startFg() } catch (_: Exception) { stopSelf(); return START_NOT_STICKY }
        when (i?.action) {
            ACT_STOP -> { endScreen(); stopSelf(); return START_NOT_STICKY }
            ACT_WAKE_ON, ACT_SCREEN_ON -> beginScreen()
            ACT_WAKE_OFF, ACT_SCREEN_OFF -> endScreen()
            ACT_LISTEN -> { if (screenOn) startCmd(false) }          // "🎤 Speak" in the notification (works without opening the panel)
            else -> {   // restarted by the system after being killed: restore the floating bubble
                prefs.edit().putBoolean("assist_on", false).apply()
                if (prefs.getBoolean("screen_on", false)) beginScreen()
            }
        }
        refreshNote()
        checkIdle()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) { /* keep running when the app is swiped away */ super.onTaskRemoved(rootIntent) }

    private fun checkIdle() { if (!screenOn) stopSelf() }

    // ---------- the (unavoidable) foreground-service notification: lowest priority, silent, no status-bar icon ----------
    private fun buildNote(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel("mhx_quiet", "MHX AI (background)", NotificationManager.IMPORTANCE_MIN)
            ch.setShowBadge(false); ch.setSound(null, null); ch.enableVibration(false); ch.lockscreenVisibility = Notification.VISIBILITY_SECRET
            nm.createNotificationChannel(ch)
        }
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "mhx_quiet") else Notification.Builder(this)
        val fl = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        val stop = PendingIntent.getService(this, 3, Intent(this, FloatService::class.java).setAction(ACT_STOP), fl)
        val open = PendingIntent.getActivity(this, 9, Intent(this, MainActivity::class.java), fl)
        val speak = PendingIntent.getService(this, 4, Intent(this, FloatService::class.java).setAction(ACT_LISTEN), fl)
        b.setContentTitle("MHX AI").setContentText(if (langBn) "ফ্লোটিং সহকারী চালু আছে" else "Floating assistant is on").setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true).setShowWhen(false).setVisibility(Notification.VISIBILITY_SECRET).setContentIntent(open)
            .addAction(android.R.drawable.ic_btn_speak_now, "🎤 Speak", speak)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop)
        if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_MIN)
        return b.build()
    }

    private fun startFg() {
        val n = buildNote()
        if (Build.VERSION.SDK_INT >= 30) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(1, n)
    }

    private fun refreshNote() { try { (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(1, buildNote()) } catch (_: Exception) {} }

    // ================= usage metering: free users get 1 hour per day while the panel is open =================
    private val pingTask = object : Runnable {
        override fun run() {
            if (!panelOpen) return
            Thread {
                val r = Net.post(this@FloatService, "/api/assist/ping", JSONObject().put("secs", 30))
                if (r != null && !r.optBoolean("allowed", true)) h.post {
                    toast(if (langBn) "আজকের ফ্রি ১ ঘন্টা শেষ। VIP নিলে সীমাহীন ব্যবহার করতে পারবেন।" else "Today's free hour is over. VIP users have no limit.")
                    endScreen(); checkIdle()
                }
            }.start()
            h.postDelayed(this, 30000)
        }
    }

    /** True while a phone call / WhatsApp call / ringing is going on: the assistant must not touch the microphone then. */
    private fun inCall(): Boolean = try {
        val m = (getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode
        m == AudioManager.MODE_IN_CALL || m == AudioManager.MODE_IN_COMMUNICATION || m == AudioManager.MODE_RINGTONE ||
            (Build.VERSION.SDK_INT >= 29 && m == AudioManager.MODE_CALL_SCREENING)
    } catch (_: Exception) { false }

    // ---------- recogniser (one-shot, started by the bubble / the notification button) ----------
    private fun cancelRec() {
        tok++; mode = M_NONE
        h.post { try { recognizer?.cancel(); recognizer?.destroy() } catch (_: Exception) {}; recognizer = null; micState(false) }
    }

    private fun startRec(m: Int) {
        if (busy) return
        if (inCall()) { toast(if (langBn) "কলের সময় মাইক ব্যবহার হয় না" else "The microphone is not used during a call"); return }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { toast("Microphone permission is needed"); return }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { toast("Speech recognition is not available on this phone"); return }
        val my = ++tok
        mode = m
        h.post {
            if (my != tok) return@post
            try { recognizer?.destroy() } catch (_: Exception) {}
            speaker.stop()
            val r = SpeechRecognizer.createSpeechRecognizer(this)
            recognizer = r
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) { micState(true); setStatus(if (langBn) "শুনছি…" else "Listening…") }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() { micState(false) }
                override fun onError(e: Int) { if (my != tok) return; micState(false); mode = M_NONE; setStatus(if (langBn) "কিছু শুনতে পাইনি — 🎤 চাপুন" else "Didn't hear anything — tap 🎤") }
                override fun onResults(b: Bundle?) {
                    if (my != tok) return
                    micState(false)
                    val list = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
                    if (list.isEmpty()) { mode = M_NONE; setStatus(if (langBn) "কিছু শুনতে পাইনি — 🎤 চাপুন" else "Didn't hear anything — tap 🎤"); return }
                    runCommand(list[0], list.drop(1), cmdFromPanel)
                }
                override fun onPartialResults(b: Bundle?) { b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { s -> input?.setText(s) } }
                override fun onEvent(t: Int, p: Bundle?) {}
            })
            val ri = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (langBn) "bn-BD" else "en-US")
                .putStringArrayListExtra("android.speech.extra.ADDITIONAL_LANGUAGES", arrayListOf(if (langBn) "en-US" else "bn-BD"))
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            r.startListening(ri)
        }
    }

    private val screenWords = Regex("(screen|স্ক্রিন|স্ক্রীন)", RegexOption.IGNORE_CASE)
    private fun looksFailed(r: String) = Regex("(couldn't|can't|cannot|not found|too short|enable the|What should|No text field|failed)", RegexOption.IGNORE_CASE).containsMatchIn(r)

    private fun buildPrompt(q: String, hasImg: Boolean, dump: String?): String = when {
        hasImg -> "This is a screenshot of my phone screen right now. Look at it very carefully. $q\n(If I ask what is on the screen, tell me everything you can see: the app, all texts, buttons, icons, images, notifications and what is happening. Answer in the same language I used.)"
        dump != null -> "Here is a text dump of what is on my phone screen right now:\n$dump\n\n$q\n(Answer in the same language I used.)"
        else -> q
    }

    /** Phone commands run silently. Anything else is a question for the AI (answered aloud). [inPanel] = the question came from the floating panel (answer is shown there). */
    private fun runCommand(q: String, alts: List<String>, inPanel: Boolean) {
        busy = true; mode = M_NONE; tok++
        h.post { input?.setText(""); answer?.text = "…"; setStatus(q) }
        Thread {
            var reply = ""
            var device = false
            try {
                val r = cmds.run(q, alts)
                if (r != null) { device = true; reply = r }
                else {
                    var img: String? = null
                    var dump: String? = null
                    if (screenAlways || screenWords.containsMatchIn(q)) {
                        h.post { panel?.alpha = 0f; bubble?.alpha = 0f }
                        Thread.sleep(450)
                        img = grab()
                        if (img == null) dump = AssistService.instance?.dump()
                        h.post { panel?.alpha = 1f; bubble?.alpha = 1f }
                    }
                    if (!inPanel) h.post { card.show(q) }
                    reply = ask(buildPrompt(q, img != null, dump), img)
                }
            } catch (e: Exception) { reply = "⚠ " + (e.message ?: "error") }
            val fin = reply; val dev = device
            val useCard = !inPanel
            h.post { finishCommand(fin, dev, useCard) }
        }.start()
    }

    private fun finishCommand(reply: String, device: Boolean, useCard: Boolean) {
        busy = false; mode = M_NONE
        if (!useCard) answer?.text = reply
        if (device) { if (looksFailed(reply)) toast(reply) else if (!panelOpen) toast(reply); return }
        if (reply.startsWith("⚠")) { card.hide(); toast(reply); return }
        if (!useCard || !card.canShow()) { speakIt(reply) {}; return }
        val shown = reply.replace(Regex("[*`#]+"), "").replace(Regex("\\n{3,}"), "\n\n").trim()
        if (!speaker.voiceOn) {   // silent mode: just write the answer
            card.reveal(shown, 0) { card.hideAfter(9000) }
            return
        }
        // the window shows the thinking dots while the voice is prepared, then text and voice start together (the saved voice, whole answer)
        speaker.speakAll(shown.take(4000), null, null,
            onStart = { dur -> card.reveal(shown, dur) },
            done = { h.post { card.hideAfter(6000) } })
    }

    private fun speakIt(text: String, done: () -> Unit) {
        if (!speaker.voiceOn) { done(); return }
        speaker.speakAll(text.take(4000), null, null, null) { h.post { done() } }
    }

    private fun toast(s: String) = h.post { Toast.makeText(this, s, Toast.LENGTH_SHORT).show() }
    private fun setStatus(s: String) = h.post { status?.text = s }
    private fun micState(on: Boolean) = h.post { mic?.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (on) 0xFF5AA8FF.toInt() else 0xFF1C1F24.toInt()) } }

    private fun grab(): String? {
        val b = AssistService.instance?.screenshot() ?: return null
        val k = minOf(1f, 1280f / maxOf(b.width, b.height))
        val s = Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true)
        val o = ByteArrayOutputStream(); s.compress(Bitmap.CompressFormat.JPEG, 80, o)
        return "data:image/jpeg;base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP)
    }

    private fun ask(text: String, img: String?): String = try {
        val tok = prefs.getString("t", "")
        val m = JSONObject().put("role", "user").put("text", text)
        if (img != null) m.put("img", img)
        val body = JSONObject().put("messages", JSONArray().put(m))
        val c = URL(getString(R.string.server_url).trimEnd('/') + "/api/chat").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 20000; c.readTimeout = 120000; c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("X-Token", tok)
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val ok = c.responseCode == 200
        val j = JSONObject((if (ok) c.inputStream else c.errorStream).bufferedReader().readText())
        if (ok) j.getString("text") else "⚠ " + j.optString("error", "Error")
    } catch (e: Exception) { "⚠ " + e.message }

    // ================= Screen share: the round floating bubble =================
    private fun beginScreen() {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            toast("Allow “Display over other apps” first")
            prefs.edit().putBoolean("screen_on", false).apply(); checkIdle(); return
        }
        screenOn = true
        prefs.edit().putBoolean("screen_on", true).apply()
        showBubble()
        refreshNote()
        // free users: stop at once when today's free hour is already used (fail-open when offline)
        Thread {
            val st = Net.post(this, "/api/assist/status", JSONObject())
            if (st != null && !st.optBoolean("allowed", true)) h.post {
                toast(if (langBn) "আজকের ফ্রি ১ ঘন্টা শেষ। VIP নিলে সীমাহীন ব্যবহার করতে পারবেন।" else "Today's free hour is over. VIP users have no limit.")
                endScreen(); checkIdle()
            }
        }.start()
    }

    private fun endScreen() {
        screenOn = false; h.removeCallbacks(pingTask)
        prefs.edit().putBoolean("screen_on", false).apply()
        hideBubble()
        refreshNote()
    }

    private fun pill(color: Int, stroke: Int = 0, r: Int = 999) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat(); if (stroke != 0) setStroke(dp(1), stroke) }
    private fun overlayType() = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE

    private fun showBubble() {
        if (bubble != null) return
        val T = overlayType()
        val bb = TextView(this).apply {
            text = "✦"; textSize = 22f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; elevation = 14f
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF1B2330.toInt(), 0xFF000000.toInt())).apply { shape = GradientDrawable.OVAL; setStroke(dp(2), 0xFF5AA8FF.toInt()) }
        }
        bp = WindowManager.LayoutParams(dp(56), dp(56), T, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.START; x = dp(8); y = dp(220) }
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        bb.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = bp.x; oy = bp.y; moved = false }
                MotionEvent.ACTION_MOVE -> { val dx = (e.rawX - sx).toInt(); val dy = (e.rawY - sy).toInt(); if (abs(dx) > 10 || abs(dy) > 10) moved = true; if (moved) { bp.x = ox + dx; bp.y = oy + dy; wm.updateViewLayout(bb, bp) } }
                MotionEvent.ACTION_UP -> if (!moved) togglePanel()
            }
            true
        }
        wm.addView(bb, bp); bubble = bb
        buildPanel()
    }

    private fun hideBubble() {
        closePanel()
        try { bubble?.let { wm.removeView(it) } } catch (_: Exception) {}
        bubble = null; panel = null
    }

    private fun chip(label: String, click: (View) -> Unit) = TextView(this).apply {
        text = label; setTextColor(Color.WHITE); textSize = 12f; gravity = Gravity.CENTER
        setPadding(dp(11), dp(5), dp(11), dp(5)); background = pill(0xFF14161A.toInt(), 0xFF2A2D33.toInt())
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6) }
        setOnClickListener { click(this) }
    }

    private fun circle(label: String, bg: Int, fg: Int, click: () -> Unit) = TextView(this).apply {
        text = label; setTextColor(fg); textSize = 17f; gravity = Gravity.CENTER; background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(bg) }
        setOnClickListener { click() }
    }

    private fun buildPanel() {
        val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14)); background = pill(0xF7050506.toInt(), 0xFF2A2D33.toInt(), 28) }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply { text = "✦ MHX AI"; setTextColor(Color.WHITE); textSize = 16f; typeface = android.graphics.Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        langBtn = chip(if (langBn) "বাং" else "EN") { langBn = !langBn; langBtn?.text = if (langBn) "বাং" else "EN"; setStatus(if (langBn) "ভাষা: বাংলা" else "Language: English") }
        top.addView(langBtn!!)
        voiceBtn = chip(if (speaker.voiceOn) "🔊 On" else "🔇 Off") { speaker.voiceOn = !speaker.voiceOn; voiceBtn?.text = if (speaker.voiceOn) "🔊 On" else "🔇 Off" }
        top.addView(voiceBtn!!)
        screenBtn = chip(if (screenAlways) "👁 On" else "👁 Off") { screenAlways = !screenAlways; screenBtn?.text = if (screenAlways) "👁 On" else "👁 Off"; setStatus(if (screenAlways) (if (langBn) "স্ক্রিন দেখা চালু" else "The AI can see your screen") else (if (langBn) "স্ক্রিন দেখা বন্ধ" else "Screen viewing off")) }
        top.addView(screenBtn!!)
        top.addView(chip("✕") { endScreen(); checkIdle() })
        p.addView(top)
        status = TextView(this).apply { setTextColor(0xFF8B909A.toInt()); textSize = 12f; text = "🎤 চাপুন: “ইউটিউবে গিয়ে মোটু পাতলু সার্চ করো”"; setPadding(0, dp(6), 0, dp(6)) }
        p.addView(status!!)
        answer = TextView(this).apply { setTextColor(0xFFECECF0.toInt()); textSize = 14.5f; setLineSpacing(0f, 1.15f); text = "বলুন কী করব — অ্যাপ খোলা, মেসেজ পাঠানো, সার্চ, স্ক্রল, ভলিউম, লক/আনলক… সব পারি।" }
        val sv = ScrollView(this); sv.addView(answer!!); p.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(130)))
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), dp(4), dp(6), dp(4)); background = pill(0xFF14161A.toInt(), 0xFF31353D.toInt()) }
        input = EditText(this).apply {
            hint = "লিখুন বা 🎤 চাপুন…"; setTextColor(Color.WHITE); setHintTextColor(0xFF6B7078.toInt()); background = null; textSize = 14.5f
            setSingleLine(true); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, _, _ -> submit(); true }
        }
        row.addView(input!!, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        mic = circle("🎤", 0xFF1C1F24.toInt(), Color.WHITE) { if (mode == M_CMD) cancelRec() else startCmd() }
        row.addView(mic!!, LinearLayout.LayoutParams(dp(42), dp(42)))
        row.addView(circle("↑", 0xFFFFFFFF.toInt(), Color.BLACK) { submit() }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { leftMargin = dp(6) })
        p.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        panel = p
        pp = WindowManager.LayoutParams(resources.displayMetrics.widthPixels - dp(24), ViewGroup.LayoutParams.WRAP_CONTENT, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(70); softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE }
    }

    /** Tap the bubble -> panel opens and the mic starts listening straight away. */
    private fun startCmd(fromPanel: Boolean = true) { if (busy) return; cmdFromPanel = fromPanel; startRec(M_CMD) }
    private fun submit() { val q = input?.text?.toString()?.trim().orEmpty(); if (q.isNotEmpty() && !busy) { cancelRec(); runCommand(q, emptyList(), true) } }
    private fun togglePanel() {
        if (panelOpen) { closePanel(); if (mode == M_CMD) cancelRec() }
        else panel?.let { try { wm.addView(it, pp); panelOpen = true; startCmd(); h.removeCallbacks(pingTask); h.postDelayed(pingTask, 30000) } catch (_: Exception) {} }
    }
    private fun closePanel() { if (panelOpen) { try { panel?.let { wm.removeView(it) } } catch (_: Exception) {}; panelOpen = false } }

    override fun onDestroy() {
        running = false; screenOn = false
        h.removeCallbacksAndMessages(null)
        tok++
        try { recognizer?.destroy() } catch (_: Exception) {}
        if (::card.isInitialized) card.remove()
        if (::speaker.isInitialized) speaker.shutdown()
        hideBubble()
        super.onDestroy()
    }

    companion object {
        @Volatile var running = false
        @Volatile var screenOn = false      // the floating assistant bubble is shown
        private const val M_NONE = 0; private const val M_CMD = 2
        const val ACT_WAKE_ON = "mhx.WAKE_ON"; const val ACT_WAKE_OFF = "mhx.WAKE_OFF"; const val ACT_STOP = "mhx.STOP"
        const val ACT_SCREEN_ON = "mhx.SCREEN_ON"; const val ACT_SCREEN_OFF = "mhx.SCREEN_OFF"; const val ACT_LISTEN = "mhx.LISTEN"
    }
}
