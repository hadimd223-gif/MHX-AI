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
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.view.*
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.abs

/** Floating MHX AI bubble: voice/text commands that control the phone, plus AI chat with optional screen view. */
class FloatService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var bubble: TextView
    private lateinit var panel: LinearLayout
    private lateinit var answer: TextView
    private lateinit var input: EditText
    private lateinit var mic: TextView
    private lateinit var status: TextView
    private lateinit var langBtn: TextView
    private lateinit var bp: WindowManager.LayoutParams
    private lateinit var pp: WindowManager.LayoutParams
    private var useScreen = false
    private var open = false
    private var listening = false
    private var langBn = false
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private lateinit var cmds: Commands
    private val h = Handler(Looper.getMainLooper())
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (::bubble.isInitialized) return START_NOT_STICKY
        startFg()
        cmds = Commands(this)
        tts = TextToSpeech(this) { if (it == TextToSpeech.SUCCESS) tts?.language = Locale.US }
        buildUi()
        return START_NOT_STICKY
    }

    private fun startFg() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("mhx", "MHX AI", NotificationManager.IMPORTANCE_LOW))
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "mhx") else Notification.Builder(this))
            .setContentTitle("MHX AI assistant is active").setContentText("Tap the floating bubble to talk").setSmallIcon(android.R.drawable.ic_btn_speak_now).build()
        if (Build.VERSION.SDK_INT >= 30) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(1, n)
    }

    private fun pill(color: Int, stroke: Int = 0, r: Int = 999) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(r).toFloat(); if (stroke != 0) setStroke(dp(1), stroke)
    }

    private fun buildUi() {
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        val T = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE

        // ---- floating bubble (black glass orb with a blue ring) ----
        bubble = TextView(this).apply {
            text = "✦"; textSize = 22f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; elevation = 14f
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF1B2330.toInt(), 0xFF000000.toInt())).apply {
                shape = GradientDrawable.OVAL; setStroke(dp(2), 0xFF5AA8FF.toInt())
            }
        }
        bp = WindowManager.LayoutParams(dp(54), dp(54), T,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.START; x = dp(8); y = dp(220) }
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false; var t0 = 0L
        bubble.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = bp.x; oy = bp.y; moved = false; t0 = System.currentTimeMillis() }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - sx).toInt(); val dy = (e.rawY - sy).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) moved = true
                    if (moved) { bp.x = ox + dx; bp.y = oy + dy; wm.updateViewLayout(bubble, bp) }
                }
                MotionEvent.ACTION_UP -> if (!moved) { if (System.currentTimeMillis() - t0 > 800) stopSelf() else toggle() }
            }
            true
        }
        wm.addView(bubble, bp)

        // ---- panel ----
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14))
            background = pill(0xF7050506.toInt(), 0xFF2A2D33.toInt(), 28)
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply { text = "MHX AI"; setTextColor(Color.WHITE); textSize = 16f; typeface = Typeface_bold() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        langBtn = chip("EN") { langBn = !langBn; langBtn.text = if (langBn) "বাং" else "EN"; setStatus(if (langBn) "Listening language: Bangla" else "Listening language: English") }
        top.addView(langBtn)
        top.addView(chip("Screen: off") { useScreen = !useScreen; (it as TextView).text = if (useScreen) "Screen: on" else "Screen: off"
            it.background = pill(if (useScreen) 0xFFFFFFFF.toInt() else 0xFF14161A.toInt(), 0xFF2A2D33.toInt()); it.setTextColor(if (useScreen) Color.BLACK else Color.WHITE) })
        top.addView(chip("✕") { stopSelf() })
        panel.addView(top)

        status = TextView(this).apply { setTextColor(0xFF8B909A.toInt()); textSize = 12f; text = "Say “YouTube”, “open WhatsApp”, “exit”, or “send message to 017… saying hi”"; setPadding(0, dp(6), 0, dp(6)) }
        panel.addView(status)

        answer = TextView(this).apply { setTextColor(0xFFECECF0.toInt()); textSize = 14.5f; setLineSpacing(0f, 1.15f) }
        val sv = ScrollView(this); sv.addView(answer)
        panel.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(130)))

        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), dp(4), dp(6), dp(4)); background = pill(0xFF14161A.toInt(), 0xFF31353D.toInt()) }
        input = EditText(this).apply {
            hint = "Type a command or question…"; setTextColor(Color.WHITE); setHintTextColor(0xFF6B7078.toInt()); background = null; textSize = 14.5f
            setSingleLine(true); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, _, _ -> submit(); true }
        }
        row.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        mic = circle("🎤", 0xFF1C1F24.toInt(), Color.WHITE) { toggleListen() }
        row.addView(mic, LinearLayout.LayoutParams(dp(42), dp(42)))
        row.addView(circle("↑", 0xFFFFFFFF.toInt(), Color.BLACK) { submit() }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { leftMargin = dp(6) })
        panel.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })

        pp = WindowManager.LayoutParams(resources.displayMetrics.widthPixels - dp(24), ViewGroup.LayoutParams.WRAP_CONTENT, T,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(70); softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE }
        if (!hasAccess()) answer.text = "Accessibility is not enabled yet — open MHX AI and tap the ✦ button to finish setup. Chat still works."
        else answer.text = "Hi! Tap the mic and tell me what to do."
    }

    private fun Typeface_bold() = android.graphics.Typeface.DEFAULT_BOLD
    private fun hasAccess() = AssistService.instance != null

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

    private fun setStatus(s: String) { h.post { status.text = s } }

    private fun toggle() {
        if (open) { stopListen(); wm.removeView(panel) } else wm.addView(panel, pp)
        open = !open
    }

    private fun closePanel() { if (open) { stopListen(); try { wm.removeView(panel) } catch (_: Exception) {}; open = false } }

    // ---------- voice ----------
    private fun toggleListen() { if (listening) stopListen() else startListen() }

    private fun startListen() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { answer.text = "Speech recognition is not available on this phone."; return }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { r ->
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) { listening = true; mic.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF5AA8FF.toInt()) }; setStatus("Listening…") }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() { setStatus("Thinking…") }
                override fun onError(e: Int) { resetMic(); setStatus(if (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) "Didn't catch that — tap the mic and try again" else "Voice error ($e)") }
                override fun onResults(b: Bundle?) {
                    resetMic()
                    val t = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
                    input.setText(t); run(t)
                }
                override fun onPartialResults(b: Bundle?) { b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { input.setText(it) } }
                override fun onEvent(t: Int, p: Bundle?) {}
            })
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (langBn) "bn-BD" else "en-US")
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            r.startListening(i)
        }
    }

    private fun resetMic() { listening = false; mic.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF1C1F24.toInt()) } }
    private fun stopListen() { try { recognizer?.cancel(); recognizer?.destroy() } catch (_: Exception) {}; recognizer = null; if (::mic.isInitialized) resetMic() }

    private fun submit() { val q = input.text.toString().trim(); if (q.isNotEmpty()) run(q) }

    // ---------- run a command, else ask the AI ----------
    private fun run(q: String) {
        input.setText(""); answer.text = "…"; setStatus("Working…")
        Thread {
            val r = try { cmds.run(q) } catch (e: Exception) { "⚠ " + e.message }
            if (r != null) {
                h.post { answer.text = r; setStatus("Done"); speak(r); if (!r.startsWith("⚠") && !r.startsWith("Please enable") && !r.startsWith("What should")) h.postDelayed({ closePanel() }, 900) }
            } else {
                var img: String? = null
                if (useScreen) { h.post { panel.alpha = 0f; bubble.alpha = 0f }; Thread.sleep(450); img = grab(); h.post { panel.alpha = 1f; bubble.alpha = 1f } }
                val prompt = if (img != null) "This is my phone's current screen. " + q else q
                val res = ask(prompt, img)
                h.post { answer.text = res; setStatus("MHX AI"); speak(res.take(240)) }
            }
        }.start()
    }

    private fun speak(s: String) { if (!s.startsWith("⚠")) tts?.speak(s, TextToSpeech.QUEUE_FLUSH, null, "mhx") }

    private fun grab(): String? {
        val b = AssistService.instance?.screenshot() ?: return null
        val k = minOf(1f, 1280f / maxOf(b.width, b.height))
        val s = Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true)
        val o = ByteArrayOutputStream(); s.compress(Bitmap.CompressFormat.JPEG, 80, o)
        return "data:image/jpeg;base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP)
    }

    private fun ask(text: String, img: String?): String = try {
        val tok = getSharedPreferences("mhx", 0).getString("t", "")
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

    override fun onDestroy() {
        stopListen(); tts?.shutdown()
        try { if (open) wm.removeView(panel); wm.removeView(bubble) } catch (_: Exception) {}
        super.onDestroy()
    }
}
