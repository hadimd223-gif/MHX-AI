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
 * MHX AI background service. Two independent features live here:
 *
 *  1) MHX voice assistant  - listens quietly in the background (survives swiping the app away). Only reacts when a sentence
 *     STARTS with the wake word "MHX" ("MHX open YouTube"). Phone actions are silent; questions are answered aloud.
 *     Free users: 1 hour per day (counted on the server). VIP: unlimited.
 *  2) Screen share         - a round floating bubble. Tap it, ask about your screen, the AI looks at a screenshot and answers.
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
    private var panelOpen = false

    private var mode = M_NONE            // what the recogniser is doing right now
    private var tok = 0                  // bumps whenever listening is (re)started or cancelled -> stale callbacks are ignored
    private var busy = false             // a command is being processed
    private var wakePending = false      // start-up check (daily limit) in progress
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
            ACT_STOP -> { endWake(); endScreen(); stopSelf(); return START_NOT_STICKY }
            ACT_WAKE_ON -> beginWake()
            ACT_WAKE_OFF -> endWake()
            ACT_SCREEN_ON -> beginScreen()
            ACT_SCREEN_OFF -> endScreen()
            else -> {   // restarted by the system after being killed: restore what was on
                if (prefs.getBoolean("assist_on", false)) beginWake()
                if (prefs.getBoolean("screen_on", false)) beginScreen()
            }
        }
        refreshNote()
        checkIdle()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) { /* keep running when the app is swiped away */ super.onTaskRemoved(rootIntent) }

    private fun checkIdle() { if (!assistOn && !wakePending && !screenOn) stopSelf() }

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
        val txt = if (assistOn && screenOn) "Voice assistant + screen share are on" else if (screenOn) "Screen share is on" else "Voice assistant is on"
        b.setContentTitle("MHX AI").setContentText(txt).setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true).setShowWhen(false).setVisibility(Notification.VISIBILITY_SECRET).setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop)
        if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_MIN)
        return b.build()
    }

    private fun startFg() {
        val n = buildNote()
        if (Build.VERSION.SDK_INT >= 30) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(1, n)
    }

    private fun refreshNote() { try { (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(1, buildNote()) } catch (_: Exception) {} }

    // ================= MHX voice assistant (always listening for the wake word) =================
    private fun beginWake() {
        if (assistOn || wakePending) return
        wakePending = true
        Thread {
            // fail-open when offline, fail-closed only when the server says today's free hour is used up
            val st = Net.post(this, "/api/assist/status", JSONObject())
            val allowed = st == null || st.optBoolean("allowed", true)
            h.post {
                wakePending = false
                if (!allowed) {
                    prefs.edit().putBoolean("assist_on", false).apply()
                    toast(if (langBn) "আজকের ফ্রি ১ ঘন্টা শেষ। VIP নিলে সীমাহীন ব্যবহার করতে পারবেন।" else "Today's free hour is over. VIP users have no limit.")
                    checkIdle()
                } else {
                    assistOn = true
                    prefs.edit().putBoolean("assist_on", true).apply()
                    refreshNote()
                    startRec(M_WAKE)
                    h.removeCallbacks(pingTask); h.postDelayed(pingTask, 30000)
                }
            }
        }.start()
    }

    private fun endWake() {
        assistOn = false; wakePending = false
        prefs.edit().putBoolean("assist_on", false).apply()
        h.removeCallbacks(pingTask)
        if (mode == M_WAKE || mode == M_NONE) cancelRec()
        refreshNote()
    }

    /** Tells the server every 30 s that the assistant is on, so free users get exactly 1 hour per day. */
    private val pingTask = object : Runnable {
        override fun run() {
            if (!assistOn) return
            Thread {
                val r = Net.post(this@FloatService, "/api/assist/ping", JSONObject().put("secs", 30))
                if (r != null && !r.optBoolean("allowed", true)) h.post {
                    toast(if (langBn) "আজকের ফ্রি ১ ঘন্টা শেষ। VIP নিলে সীমাহীন ব্যবহার করতে পারবেন।" else "Today's free hour is over. VIP users have no limit.")
                    endWake(); checkIdle()
                }
            }.start()
            h.postDelayed(this, 30000)
        }
    }

    // ---------- wake word ----------
    private val fillers = setOf("hey", "hi", "ok", "okay", "hello", "হে", "হাই", "ওকে", "হ্যালো", "এই")
    private fun normTok(s: String) = s.lowercase().filter { !it.isWhitespace() && it !in ".,!?।;:'\"-_()[]“”‘’…" }

    /** Sound-skeleton of a word: Bangla/English spellings of "MHX" (emhex, এমএইচএক্স, em aitch ex, amhacks …) all collapse to "mhx". */
    private fun skeleton(w: String): String {
        val sb = StringBuilder()
        for (c in w.lowercase()) sb.append(when (c) {
            'ম' -> "m"; 'হ', 'চ', 'ছ' -> "h"; 'ক', 'খ' -> "k"; 'স', 'ষ', 'শ' -> "s"; 'ঃ' -> "h"
            'ে', 'ৈ', 'ো', 'ৌ', 'া', 'ি', 'ী', 'ু', 'ূ', 'ৃ', '্', 'ং', 'ঁ', '\u200c', '\u200d' -> ""
            'অ', 'আ', 'ই', 'ঈ', 'উ', 'ঊ', 'এ', 'ঐ', 'ও', 'ঔ' -> "a"
            else -> if (c in 'a'..'z') c.toString() else ""
        })
        var t = sb.toString()
        t = t.replace("tch", "h").replace("ch", "h").replace(Regex("[aeiouyw]"), "")
        t = t.replace("cks", "x").replace("cs", "x").replace("kx", "x").replace("ks", "x").replace("c", "k")
        return t.replace(Regex("(.)\\1+"), "$1")
    }
    private val strongWake = setOf("mhx", "mhs", "mhks", "mhxs", "mh x")
    private val looseWake = setOf("max", "mix", "mex", "mecs", "mics", "mexx", "emx", "emex", "mhex", "mekx", "mks", "mxs")
    private fun isWake(acc: String): Boolean {
        if (acc.isEmpty() || acc.length > 14) return false
        val bn = acc.any { it.code in 0x0980..0x09FF }
        val sk = skeleton(acc)
        if (sk in strongWake) return true
        if (bn && (sk == "mx" || sk == "mhx")) return true      // Bangla "এম এক্স" is never an ordinary word
        return acc in looseWake
    }

    /** "MHX open YouTube" -> "open YouTube".  "MHX" alone -> "".  No wake word -> null.  Tolerates mis-heard / split spellings. */
    private fun stripWake(raw: String): String? {
        val toks = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        for (skip in 0..1) {                                  // the wake word may follow one filler / stray word
            var i = skip
            if (skip == 0) while (i < toks.size && i < 2 && normTok(toks[i]) in fillers) i++
            else if (toks.isEmpty()) break
            var acc = ""; var j = i
            while (j < toks.size && j < i + 4) {
                acc += normTok(toks[j]); j++
                if (isWake(acc)) return toks.drop(j).joinToString(" ").trim()
            }
        }
        return null
    }

    /** True while a phone call / WhatsApp call / ringing is going on: the assistant must not touch the microphone then. */
    private fun inCall(): Boolean = try {
        val m = (getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode
        m == AudioManager.MODE_IN_CALL || m == AudioManager.MODE_IN_COMMUNICATION || m == AudioManager.MODE_RINGTONE ||
            (Build.VERSION.SDK_INT >= 29 && m == AudioManager.MODE_CALL_SCREENING)
    } catch (_: Exception) { false }

    // ---------- recogniser ----------
    private fun later(ms: Long, f: () -> Unit) { val t = tok; h.postDelayed({ if (t == tok) f() }, ms) }
    private fun resumeWake(ms: Long) { if (assistOn) later(ms) { startRec(M_WAKE) } }

    private fun cancelRec() {
        tok++; mode = M_NONE
        h.post { try { recognizer?.cancel(); recognizer?.destroy() } catch (_: Exception) {}; recognizer = null; micState(false) }
    }

    private fun startRec(m: Int) {
        if (busy) return
        if (m == M_WAKE && inCall()) { mode = M_NONE; later(2500) { startRec(M_WAKE) }; return }   // phone / WhatsApp call: stay silent, check again soon
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { toast("Microphone permission is needed"); endWake(); checkIdle(); return }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { toast("Speech recognition is not available on this phone"); endWake(); checkIdle(); return }
        val my = ++tok
        mode = m
        h.post {
            if (my != tok) return@post
            try { recognizer?.destroy() } catch (_: Exception) {}
            if (m == M_CMD) speaker.stop()
            val r = SpeechRecognizer.createSpeechRecognizer(this)
            recognizer = r
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) { if (m == M_CMD) { micState(true); setStatus(if (langBn) "শুনছি…" else "Listening…") } }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() { micState(false) }
                override fun onError(e: Int) { if (my != tok) return; micState(false); onRecError(m, e) }
                override fun onResults(b: Bundle?) {
                    if (my != tok) return
                    micState(false)
                    onRecResults(m, b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf())
                }
                override fun onPartialResults(b: Bundle?) { if (m == M_CMD) b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { s -> input?.setText(s) } }
                override fun onEvent(t: Int, p: Bundle?) {}
            })
            val ri = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (langBn) "bn-BD" else "en-US")
                .putStringArrayListExtra("android.speech.extra.ADDITIONAL_LANGUAGES", arrayListOf(if (langBn) "en-US" else "bn-BD"))
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, m == M_CMD)
            r.startListening(ri)
        }
    }

    private fun onRecError(m: Int, e: Int) {
        if (m == M_CMD) { mode = M_NONE; setStatus(if (langBn) "কিছু শুনতে পাইনি — 🎤 চাপুন" else "Didn't hear anything — tap 🎤"); resumeWake(300); return }
        if (!assistOn) { mode = M_NONE; return }
        when (e) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> later(150) { startRec(M_WAKE) }
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> later(900) { startRec(M_WAKE) }
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> { toast("Microphone permission is needed"); endWake(); checkIdle() }
            else -> later(1500) { startRec(M_WAKE) }
        }
    }

    private val stopWords = setOf("stop", "stop listening", "that's all", "thanks", "থামো", "থাম", "বন্ধ", "ধন্যবাদ", "আর কিছু না")

    private fun onRecResults(m: Int, list: List<String>) {
        if (list.isEmpty()) { onRecError(m, SpeechRecognizer.ERROR_NO_MATCH); return }
        if (m == M_WAKE) {
            var cmd: String? = null
            val alts = ArrayList<String>()
            for (s in list) { val rem = stripWake(s) ?: continue; if (cmd == null) cmd = rem else alts.add(rem) }
            val c = cmd
            if (c == null) { mode = M_NONE; resumeWake(100); return }              // not for us: no wake word -> ignore silently
            if (c.isBlank()) { mode = M_NONE; cmdFromPanel = false; later(100) { startRec(M_CMD) }; return }   // just "MHX": wait for the command
            if (normTok(c) in stopWords.map { normTok(it) }) { speaker.stop(); mode = M_NONE; resumeWake(100); return }
            runCommand(c, alts, false)
        } else {
            val first = stripWake(list[0]) ?: list[0]
            val alts = list.drop(1).map { stripWake(it) ?: it }
            runCommand(first, alts, cmdFromPanel)
        }
    }

    private val screenWords = Regex("(screen|স্ক্রিন|স্ক্রীন)", RegexOption.IGNORE_CASE)
    private fun looksFailed(r: String) = Regex("(couldn't|can't|cannot|not found|too short|enable the|What should|No text field|failed)", RegexOption.IGNORE_CASE).containsMatchIn(r)

    private fun buildPrompt(q: String, hasImg: Boolean, dump: String?): String = when {
        hasImg -> "This is a screenshot of my phone screen right now. Look at it very carefully. $q\n(If I ask what is on the screen, tell me everything you can see: the app, all texts, buttons, icons, images, notifications and what is happening. Answer in the same language I used.)"
        dump != null -> "Here is a text dump of what is on my phone screen right now:\n$dump\n\n$q\n(Answer in the same language I used.)"
        else -> q
    }

    /** Phone commands run silently. Anything else is a question for the AI (answered aloud). [withScreen] = look at the screen too. */
    private fun runCommand(q: String, alts: List<String>, withScreen: Boolean) {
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
                    if (withScreen || screenWords.containsMatchIn(q)) {
                        h.post { panel?.alpha = 0f; bubble?.alpha = 0f }
                        Thread.sleep(450)
                        img = grab()
                        if (img == null) dump = AssistService.instance?.dump()
                        h.post { panel?.alpha = 1f; bubble?.alpha = 1f }
                    }
                    if (!withScreen) h.post { card.show(q) }
                    reply = ask(buildPrompt(q, img != null, dump), img)
                }
            } catch (e: Exception) { reply = "⚠ " + (e.message ?: "error") }
            val fin = reply; val dev = device
            val useCard = !withScreen
            h.post { finishCommand(fin, dev, useCard) }
        }.start()
    }

    private fun finishCommand(reply: String, device: Boolean, useCard: Boolean) {
        busy = false
        if (!useCard) answer?.text = reply
        if (device) { if (looksFailed(reply)) toast(reply); resumeWake(200); return }
        if (reply.startsWith("⚠")) { card.hide(); toast(reply); resumeWake(300); return }
        if (!useCard || !card.canShow()) { speakIt(reply) { resumeWake(300) }; return }
        val shown = reply.replace(Regex("[*`#]+"), "").replace(Regex("\\n{3,}"), "\n\n").trim()
        if (!speaker.voiceOn) {   // silent mode: just write the answer
            card.reveal(shown, 0) { card.hideAfter(9000); resumeWake(300) }
            return
        }
        // the window shows the thinking dots while the voice is prepared, then text and voice start together (same voice as in the profile)
        val spoken = minOf(shown.length, 700).coerceAtLeast(1)
        speaker.speakNatural(shown.take(700),
            onStart = { dur -> card.reveal(shown, if (dur > 0) dur * shown.length / spoken else 0) },
            done = { h.post { card.hideAfter(6000); resumeWake(300) } })
    }

    private fun speakIt(text: String, done: () -> Unit) {
        if (!speaker.voiceOn) { done(); return }
        speaker.speakNatural(text.take(700), null) { h.post { done() } }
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
    }

    private fun endScreen() {
        screenOn = false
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
        top.addView(TextView(this).apply { text = "🖥 Screen share"; setTextColor(Color.WHITE); textSize = 16f; typeface = android.graphics.Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        langBtn = chip(if (langBn) "বাং" else "EN") { langBn = !langBn; langBtn?.text = if (langBn) "বাং" else "EN"; setStatus(if (langBn) "ভাষা: বাংলা" else "Language: English") }
        top.addView(langBtn!!)
        voiceBtn = chip(if (speaker.voiceOn) "🔊 On" else "🔇 Off") { speaker.voiceOn = !speaker.voiceOn; voiceBtn?.text = if (speaker.voiceOn) "🔊 On" else "🔇 Off" }
        top.addView(voiceBtn!!)
        top.addView(chip("✕") { endScreen(); checkIdle() })
        p.addView(top)
        status = TextView(this).apply { setTextColor(0xFF8B909A.toInt()); textSize = 12f; text = "Tap 🎤 and ask: “what is on my screen now?”"; setPadding(0, dp(6), 0, dp(6)) }
        p.addView(status!!)
        answer = TextView(this).apply { setTextColor(0xFFECECF0.toInt()); textSize = 14.5f; setLineSpacing(0f, 1.15f); text = "I can see your screen. Ask me anything about it." }
        val sv = ScrollView(this); sv.addView(answer!!); p.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(130)))
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), dp(4), dp(6), dp(4)); background = pill(0xFF14161A.toInt(), 0xFF31353D.toInt()) }
        input = EditText(this).apply {
            hint = "Type a question about your screen…"; setTextColor(Color.WHITE); setHintTextColor(0xFF6B7078.toInt()); background = null; textSize = 14.5f
            setSingleLine(true); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, _, _ -> submit(); true }
        }
        row.addView(input!!, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        mic = circle("🎤", 0xFF1C1F24.toInt(), Color.WHITE) { if (mode == M_CMD) { cancelRec(); resumeWake(200) } else startCmd() }
        row.addView(mic!!, LinearLayout.LayoutParams(dp(42), dp(42)))
        row.addView(circle("↑", 0xFFFFFFFF.toInt(), Color.BLACK) { submit() }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { leftMargin = dp(6) })
        p.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        panel = p
        pp = WindowManager.LayoutParams(resources.displayMetrics.widthPixels - dp(24), ViewGroup.LayoutParams.WRAP_CONTENT, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(70); softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE }
    }

    /** Tap the bubble -> panel opens and the mic starts listening straight away. */
    private fun startCmd() { if (busy) return; cmdFromPanel = true; startRec(M_CMD) }
    private fun submit() { val q = input?.text?.toString()?.trim().orEmpty(); if (q.isNotEmpty() && !busy) { cancelRec(); runCommand(q, emptyList(), true) } }
    private fun togglePanel() {
        if (panelOpen) { closePanel(); if (mode == M_CMD) { cancelRec(); resumeWake(200) } }
        else panel?.let { try { wm.addView(it, pp); panelOpen = true; startCmd() } catch (_: Exception) {} }
    }
    private fun closePanel() { if (panelOpen) { try { panel?.let { wm.removeView(it) } } catch (_: Exception) {}; panelOpen = false } }

    override fun onDestroy() {
        running = false; assistOn = false; screenOn = false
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
        @Volatile var assistOn = false      // MHX voice assistant is listening
        @Volatile var screenOn = false      // floating screen-share bubble is shown
        private const val M_NONE = 0; private const val M_WAKE = 1; private const val M_CMD = 2
        const val ACT_WAKE_ON = "mhx.WAKE_ON"; const val ACT_WAKE_OFF = "mhx.WAKE_OFF"; const val ACT_STOP = "mhx.STOP"
        const val ACT_SCREEN_ON = "mhx.SCREEN_ON"; const val ACT_SCREEN_OFF = "mhx.SCREEN_OFF"
    }
}
