package com.mhx.ai

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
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
 * MHX AI background assistant.
 *  - Runs as a foreground service: keeps working after you leave the app or swipe it out of recents.
 *  - Listens (conversation mode), runs phone commands, answers questions, optionally speaks the answer.
 *  - The floating bubble/panel is OPTIONAL (off by default, switch on from the app).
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
    private lateinit var bp: WindowManager.LayoutParams
    private lateinit var pp: WindowManager.LayoutParams
    private var useScreen = false
    private var panelOpen = false
    private var loop = false            // conversation listening active
    private var silent = 0
    private var busy = false
    private var recognizer: SpeechRecognizer? = null
    private lateinit var cmds: Commands
    private lateinit var speaker: Speaker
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
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        try { startFg("MHX AI is ready", "Tap Speak and say a command") } catch (_: Exception) { stopSelf(); return START_NOT_STICKY }
        when (i?.action) {
            ACT_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACT_LANG -> { langBn = !langBn; note(if (langBn) "ভাষা: বাংলা" else "Language: English"); if (loop) { stopListen(); h.postDelayed({ listen() }, 300) } }
            ACT_LISTEN -> { silent = 0; loop = true; listen() }
            ACT_BUBBLE_ON -> { prefs.edit().putBoolean("bubble", true).apply(); showBubble() }
            ACT_BUBBLE_OFF -> { prefs.edit().putBoolean("bubble", false).apply(); hideBubble() }
            ACT_START -> { if (prefs.getBoolean("bubble", false)) showBubble(); silent = 0; loop = true; listen() }
            else -> if (prefs.getBoolean("bubble", false)) showBubble()   // restarted by the system
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) { /* keep running when the app is swiped away */ super.onTaskRemoved(rootIntent) }

    // ---------- notification (the always-available control, no floating window needed) ----------
    private fun pi(a: String, code: Int): PendingIntent {
        val fl = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        return PendingIntent.getService(this, code, Intent(this, FloatService::class.java).setAction(a), fl)
    }

    private fun buildNote(title: String, text: String): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("mhx", "MHX AI", NotificationManager.IMPORTANCE_LOW))
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "mhx") else Notification.Builder(this)
        val open = PendingIntent.getActivity(this, 9, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0))
        @Suppress("DEPRECATION")
        return b.setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_btn_speak_now).setOngoing(true).setContentIntent(open)
            .addAction(android.R.drawable.ic_btn_speak_now, "🎤 Speak", pi(ACT_LISTEN, 1))
            .addAction(android.R.drawable.ic_menu_sort_alphabetically, if (langBn) "EN" else "বাং", pi(ACT_LANG, 2))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", pi(ACT_STOP, 3)).build()
    }

    private fun startFg(title: String, text: String) {
        val n = buildNote(title, text)
        if (Build.VERSION.SDK_INT >= 30) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(1, n)
    }

    private fun note(text: String, title: String = "MHX AI") {
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(1, buildNote(title, text))
        h.post { status?.text = text }
    }

    // ---------- voice loop ----------
    private fun listen() {
        if (!::cmds.isInitialized || busy) return
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) { note("Microphone permission is needed"); loop = false; return }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { note("Speech recognition is not available on this phone"); loop = false; return }
        h.post {
            try { recognizer?.destroy() } catch (_: Exception) {}
            speaker.stop()
            recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { r ->
                r.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(p: Bundle?) { micState(true); note(if (langBn) "শুনছি…" else "Listening…") }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(v: Float) {}
                    override fun onBufferReceived(b: ByteArray?) {}
                    override fun onEndOfSpeech() { micState(false) }
                    override fun onError(e: Int) {
                        micState(false)
                        if (!loop) return
                        when (e) {
                            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                                if (++silent >= 2) { loop = false; note(if (langBn) "বলতে চাইলে 🎤 Speak চাপুন" else "Tap 🎤 Speak when you need me") } else h.postDelayed({ listen() }, 250)
                            }
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> h.postDelayed({ listen() }, 700)
                            else -> { loop = false; note("Voice error ($e) — tap 🎤 Speak to retry") }
                        }
                    }
                    override fun onResults(b: Bundle?) {
                        micState(false)
                        val l = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return
                        val t = l.firstOrNull() ?: return
                        silent = 0; handle(t, l.drop(1))
                    }
                    override fun onPartialResults(b: Bundle?) { b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { s -> input?.setText(s) } }
                    override fun onEvent(t: Int, p: Bundle?) {}
                })
                r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (langBn) "bn-BD" else "en-US")
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true))
            }
        }
    }

    private fun stopListen() { loop = false; h.post { try { recognizer?.cancel(); recognizer?.destroy() } catch (_: Exception) {}; recognizer = null; micState(false) } }

    private fun micState(on: Boolean) = h.post { mic?.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (on) 0xFF5AA8FF.toInt() else 0xFF1C1F24.toInt()) } }

    private val stopWords = setOf("stop", "stop listening", "that's all", "thanks", "থামো", "থাম", "বন্ধ", "ধন্যবাদ", "আর কিছু না")

    private fun handle(q: String, alts: List<String>) {
        val t = q.lowercase().trim { it in ".,!?। " }
        if (t in stopWords) { loop = false; note(if (langBn) "ঠিক আছে" else "OK"); speakIt(if (langBn) "ঠিক আছে" else "OK", false); return }
        input?.setText(""); answer?.text = "…"; note(if (langBn) "বুঝছি…" else "Working…", q)
        busy = true
        Thread {
            var reply: String
            try {
                var r = cmds.run(q, alts)
                if (r == null) {
                    var img: String? = null
                    if (useScreen) { h.post { panel?.alpha = 0f; bubble?.alpha = 0f }; Thread.sleep(450); img = grab(); h.post { panel?.alpha = 1f; bubble?.alpha = 1f } }
                    r = ask(if (img != null) "This is my phone's current screen. $q" else q, img)
                }
                reply = r
            } catch (e: Exception) { reply = "⚠ " + e.message }
            busy = false
            h.post { answer?.text = reply; note(reply.take(300), "MHX AI"); if (!reply.startsWith("⚠")) speakIt(reply, loop) else if (loop) h.postDelayed({ listen() }, 400) }
        }.start()
    }

    /** Speak (if voice is on) and then continue listening so the user can keep talking hands-free. */
    private fun speakIt(text: String, thenListen: Boolean) {
        val next = { if (thenListen && loop) h.postDelayed({ listen() }, 300) }
        if (!speaker.voiceOn) { next(); return }
        val ok = speaker.speak(text.take(900)) { h.post { next() } }
        if (!ok) { toast(if (langBn) "এই ভাষার ভয়েস ফোনে নেই (Settings → Text-to-speech)" else "No voice installed for this language"); next() }
    }

    private fun toast(s: String) = h.post { Toast.makeText(this, s, Toast.LENGTH_SHORT).show() }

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
        val body = JSONObject().put("messages", JSONArray().put(m)).put("edit", false)
        val c = URL(getString(R.string.server_url).trimEnd('/') + "/api/chat").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 20000; c.readTimeout = 120000; c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("X-Token", tok)
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val ok = c.responseCode == 200
        val j = JSONObject((if (ok) c.inputStream else c.errorStream).bufferedReader().readText())
        if (ok) j.getString("text") else "⚠ " + j.optString("error", "Error")
    } catch (e: Exception) { "⚠ " + e.message }

    // ---------- optional floating bubble ----------
    private fun pill(color: Int, stroke: Int = 0, r: Int = 999) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat(); if (stroke != 0) setStroke(dp(1), stroke) }
    private fun overlayType() = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    private fun showBubble() {
        if (bubble != null) return
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) { toast("Allow “Display over other apps” first"); return }
        val T = overlayType()
        val bb = TextView(this).apply {
            text = "✦"; textSize = 22f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; elevation = 14f
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF1B2330.toInt(), 0xFF000000.toInt())).apply { shape = GradientDrawable.OVAL; setStroke(dp(2), 0xFF5AA8FF.toInt()) }
        }
        bp = WindowManager.LayoutParams(dp(54), dp(54), T, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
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
        top.addView(TextView(this).apply { text = "MHX AI"; setTextColor(Color.WHITE); textSize = 16f; typeface = android.graphics.Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        langBtn = chip(if (langBn) "বাং" else "EN") { langBn = !langBn; langBtn?.text = if (langBn) "বাং" else "EN"; note(if (langBn) "ভাষা: বাংলা" else "Language: English") }
        top.addView(langBtn)
        voiceBtn = chip(if (speaker.voiceOn) "🔊 On" else "🔇 Off") { speaker.voiceOn = !speaker.voiceOn; voiceBtn?.text = if (speaker.voiceOn) "🔊 On" else "🔇 Off" }
        top.addView(voiceBtn)
        top.addView(chip("Screen: off") { useScreen = !useScreen; (it as TextView).text = if (useScreen) "Screen: on" else "Screen: off"
            it.background = pill(if (useScreen) 0xFFFFFFFF.toInt() else 0xFF14161A.toInt(), 0xFF2A2D33.toInt()); it.setTextColor(if (useScreen) Color.BLACK else Color.WHITE) })
        top.addView(chip("✕") { prefs.edit().putBoolean("bubble", false).apply(); hideBubble() })
        p.addView(top)
        status = TextView(this).apply { setTextColor(0xFF8B909A.toInt()); textSize = 12f; text = "Say “YouTube”, “open WhatsApp”, “exit”…"; setPadding(0, dp(6), 0, dp(6)) }
        p.addView(status)
        answer = TextView(this).apply { setTextColor(0xFFECECF0.toInt()); textSize = 14.5f; setLineSpacing(0f, 1.15f); text = "Hi! Tap the mic and tell me what to do." }
        val sv = ScrollView(this); sv.addView(answer); p.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(130)))
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), dp(4), dp(6), dp(4)); background = pill(0xFF14161A.toInt(), 0xFF31353D.toInt()) }
        input = EditText(this).apply {
            hint = "Type a command or question…"; setTextColor(Color.WHITE); setHintTextColor(0xFF6B7078.toInt()); background = null; textSize = 14.5f
            setSingleLine(true); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, _, _ -> submit(); true }
        }
        row.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        mic = circle("🎤", 0xFF1C1F24.toInt(), Color.WHITE) { if (loop) stopListen() else { silent = 0; loop = true; listen() } }
        row.addView(mic, LinearLayout.LayoutParams(dp(42), dp(42)))
        row.addView(circle("↑", 0xFFFFFFFF.toInt(), Color.BLACK) { submit() }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { leftMargin = dp(6) })
        p.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        panel = p
        pp = WindowManager.LayoutParams(resources.displayMetrics.widthPixels - dp(24), ViewGroup.LayoutParams.WRAP_CONTENT, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(70); softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE }
    }

    private fun submit() { val q = input?.text?.toString()?.trim().orEmpty(); if (q.isNotEmpty()) handle(q, emptyList()) }
    private fun togglePanel() { if (panelOpen) closePanel() else { panel?.let { try { wm.addView(it, pp); panelOpen = true } catch (_: Exception) {} } } }
    private fun closePanel() { if (panelOpen) { try { panel?.let { wm.removeView(it) } } catch (_: Exception) {}; panelOpen = false } }

    override fun onDestroy() {
        running = false
        loop = false
        try { recognizer?.destroy() } catch (_: Exception) {}
        if (::speaker.isInitialized) speaker.shutdown()
        hideBubble()
        super.onDestroy()
    }

    companion object {
        @Volatile var running = false
        const val ACT_START = "mhx.START"; const val ACT_LISTEN = "mhx.LISTEN"; const val ACT_STOP = "mhx.STOP"
        const val ACT_LANG = "mhx.LANG"; const val ACT_BUBBLE_ON = "mhx.BUBBLE_ON"; const val ACT_BUBBLE_OFF = "mhx.BUBBLE_OFF"
    }
}
