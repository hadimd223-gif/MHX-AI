package com.mhx.keyboard

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

class KeyboardService : InputMethodService() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var theme: Theme
    private lateinit var sounds: KeySounds
    private lateinit var root: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var status: TextView
    private lateinit var keyArea: LinearLayout
    private var micBtn: TextView? = null

    private var bn = false          // false = English, true = Bangla
    private var shift = false
    private var caps = false
    private var symbols = false
    private var aiMode = false
    private var moreOpen = false
    private val aiBuf = StringBuilder()
    private var rec: MediaRecorder? = null
    private var recFile: File? = null
    private var delRunnable: Runnable? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun prefs() = getSharedPreferences("kb", 0)

    // ---------------------------------------------------------------- layouts
    private val enRows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    private val bnRows = listOf(listOf("ঙ", "য", "ড", "প", "ট", "চ", "জ", "হ", "গ", "ড়"), listOf("ৃ", "ু", "ি", "া", "্", "ব", "ক", "ত", "দ"), listOf("ো", "ও", "ে", "র", "ল", "স", "ম"))
    private val bnShift = listOf(listOf("ং", "য়", "ঢ", "ফ", "ঠ", "ছ", "ঝ", "ঞ", "ঘ", "ঢ়"), listOf("ঋ", "ূ", "ী", "অ", "।", "ভ", "খ", "থ", "ধ"), listOf("ৈ", "ঔ", "ৈ", "ৎ", "ঃ", "ষ", "শ"))
    private val symRows = listOf(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"), listOf("@", "#", "৳", "%", "&", "-", "+", "(", ")"), listOf("*", "\"", "'", ":", ";", "!", "?"))

    // ---------------------------------------------------------------- lifecycle
    override fun onCreateInputView(): View {
        theme = Themes.current(this)
        sounds = KeySounds(this)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(theme.bg); setPadding(dp(3), dp(4), dp(3), dp(6)) }
        topBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        keyArea = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(topBar, LinearLayout.LayoutParams(-1, dp(44)))
        root.addView(keyArea, LinearLayout.LayoutParams(-1, -2))
        render()
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (::root.isInitialized) { theme = Themes.current(this); aiMode = false; moreOpen = false; aiBuf.setLength(0); render() }
    }

    override fun onDestroy() { stopRecordingQuiet(); if (::sounds.isInitialized) sounds.release(); super.onDestroy() }

    // ---------------------------------------------------------------- drawing
    private fun bg(color: Int, r: Int = 8) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }

    private fun tv(label: String, size: Float = 20f, color: Int = theme.text) = TextView(this).apply {
        text = label; textSize = size; setTextColor(color); gravity = Gravity.CENTER; typeface = Typeface.DEFAULT
    }

    private fun render() {
        root.setBackgroundColor(theme.bg)
        topBar.removeAllViews(); keyArea.removeAllViews(); micBtn = null
        buildTop()
        if (moreOpen) buildMore() else buildKeys()
    }

    private fun topBtn(label: String, on: Boolean = false, tap: () -> Unit): TextView {
        val b = tv(label, 17f, if (on) Color.WHITE else theme.text)
        b.background = bg(if (on) theme.accent else theme.special, 16)
        b.setPadding(dp(14), 0, dp(14), 0)
        b.setOnClickListener { sounds.play(0); tap() }
        topBar.addView(b, LinearLayout.LayoutParams(-2, dp(36)).apply { setMargins(dp(3), 0, dp(3), 0) })
        return b
    }

    private fun buildTop() {
        topBtn("✦ AI", aiMode) { aiMode = !aiMode; moreOpen = false; aiBuf.setLength(0); render() }
        micBtn = topBtn(if (rec != null) "⏹" else "🎤", rec != null) { toggleMic() }
        status = tv(statusText(), 13f, theme.text).apply { alpha = 0.85f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL or Gravity.START }
        topBar.addView(status, LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(dp(8), 0, dp(4), 0) })
        if (aiMode) topBtn("Send ➤", true) { sendAi() }
        topBtn(if (moreOpen) "✕" else "⋯") { moreOpen = !moreOpen; render() }
    }

    private fun statusText(): String = when {
        rec != null -> "Listening… tap ⏹ to finish"
        aiMode -> if (aiBuf.isEmpty()) "Tell AI what to write…" else aiBuf.toString()
        else -> if (bn) "বাংলা" else "English"
    }

    private fun refreshStatus() { if (::status.isInitialized) status.text = statusText() }

    private fun buildMore() {
        fun row(vararg items: Pair<String, () -> Unit>) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((l, a) in items) {
                val b = tv(l, 16f).apply { background = bg(theme.key, 12) }
                b.setOnClickListener { sounds.play(0); a() }
                r.addView(b, LinearLayout.LayoutParams(0, dp(56), 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            }
            keyArea.addView(r, LinearLayout.LayoutParams(-1, -2))
        }
        row("⚙  Settings" to { moreOpen = false; startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); render() },
            "✦  AI" to { moreOpen = false; aiMode = true; aiBuf.setLength(0); render() })
        row("🎨  Theme: ${theme.name}" to { val i = (Themes.all.indexOf(theme) + 1) % Themes.all.size; prefs().edit().putInt("theme", i).apply(); theme = Themes.all[i]; render() },
            (if (prefs().getBoolean("sound", true)) "🔊  Sound: On" else "🔈  Sound: Off") to { prefs().edit().putBoolean("sound", !prefs().getBoolean("sound", true)).apply(); render() })
        row("⌨  Keyboard: " + (if (bn) "বাংলা" else "English") to { bn = !bn; shift = false; moreOpen = false; render() },
            "🌐  Switch keyboard" to { try { (getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showInputMethodPicker() } catch (_: Exception) {} })
    }

    // ---------------------------------------------------------------- keys
    private fun key(label: String, weight: Float, kind: Int, special: Boolean = false, out: String = label, accent: Boolean = false): TextView {
        val v = tv(label, if (label.length > 2) 15f else 21f, if (accent) Color.WHITE else theme.text)
        v.background = bg(if (accent) theme.accent else if (special) theme.special else theme.key)
        v.setOnTouchListener { view, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { view.alpha = 0.6f; feedback(kind); onKey(kind, out); if (kind == K_DEL) startRepeat() }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { view.alpha = 1f; stopRepeat() }
            }
            true
        }
        return v
    }

    private fun addRow(keys: List<TextView>, weights: List<Float>) {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        keys.forEachIndexed { i, k -> r.addView(k, LinearLayout.LayoutParams(0, dp(48), weights[i]).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) }) }
        keyArea.addView(r, LinearLayout.LayoutParams(-1, -2))
    }

    private fun buildKeys() {
        val up = shift || caps
        val rows: List<List<String>> = when {
            symbols -> symRows
            bn -> if (up) bnShift else bnRows
            else -> enRows.map { r -> r.map { (if (up) it.uppercaseChar() else it).toString() } }
        }
        for (i in 0..1) addRow(rows[i].map { key(it, 1f, K_CHAR) }, rows[i].map { 1f })
        val last = rows[2]
        val third = mutableListOf<TextView>(); val w = mutableListOf<Float>()
        if (!symbols) { third.add(key(if (caps) "⇪" else "⇧", 1.5f, K_SHIFT, true, accent = up)); w.add(1.5f) }
        else { third.add(key("", 0.3f, K_NONE, true)); w.add(0.3f) }
        last.forEach { third.add(key(it, 1f, K_CHAR)); w.add(1f) }
        third.add(key("⌫", 1.5f, K_DEL, true)); w.add(1.5f)
        addRow(third, w)
        val b = listOf(
            key(if (symbols) (if (bn) "ক" else "ABC") else "?123", 1.4f, K_SYM, true),
            key(if (bn) "EN" else "বাং", 1.2f, K_LANG, true),
            key(",", 0.9f, K_CHAR),
            key(if (bn) "বাংলা" else "MHX", 4f, K_SPACE, false, " "),
            key(if (bn) "।" else ".", 0.9f, K_CHAR),
            key("↵", 1.4f, K_ENTER, true, accent = true))
        addRow(b, b.mapIndexed { i, _ -> listOf(1.4f, 1.2f, 0.9f, 4f, 0.9f, 1.4f)[i] })
    }

    @Suppress("DEPRECATION")
    private fun feedback(kind: Int) {
        if (prefs().getBoolean("sound", true)) sounds.play(when (kind) { K_DEL -> 1; K_SPACE, K_ENTER -> 2; else -> 0 })
        try {
            val vb = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= 26) vb.vibrate(VibrationEffect.createOneShot(8, 60)) else vb.vibrate(8)
        } catch (_: Exception) {}
    }

    private fun startRepeat() {
        stopRepeat()
        val r = object : Runnable { override fun run() { onKey(K_DEL, ""); if (prefs().getBoolean("sound", true)) sounds.play(1); main.postDelayed(this, 55) } }
        delRunnable = r; main.postDelayed(r, 400)
    }
    private fun stopRepeat() { delRunnable?.let { main.removeCallbacks(it) }; delRunnable = null }

    private fun onKey(kind: Int, out: String) {
        val ic: InputConnection? = currentInputConnection
        when (kind) {
            K_CHAR, K_SPACE -> {
                if (aiMode) { aiBuf.append(out); refreshStatus() } else ic?.commitText(out, 1)
                if (shift && !caps) { shift = false; render() }
            }
            K_DEL -> if (aiMode) { if (aiBuf.isNotEmpty()) aiBuf.setLength(aiBuf.length - 1); refreshStatus() }
                     else { val sel = ic?.getSelectedText(0); if (sel != null && sel.isNotEmpty()) ic?.commitText("", 1) else ic?.deleteSurroundingText(1, 0) }
            K_ENTER -> if (aiMode) sendAi() else {
                val a = currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: EditorInfo.IME_ACTION_NONE
                if (a != EditorInfo.IME_ACTION_NONE && a != EditorInfo.IME_ACTION_UNSPECIFIED &&
                    ((currentInputEditorInfo?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0) ic?.performEditorAction(a)
                else ic?.commitText("\n", 1)
            }
            K_SHIFT -> { if (shift && !caps) { caps = true } else if (caps) { caps = false; shift = false } else shift = true; render() }
            K_SYM -> { symbols = !symbols; render() }
            K_LANG -> { bn = !bn; shift = false; caps = false; symbols = false; render() }
        }
    }

    // ---------------------------------------------------------------- AI: typed straight into the message box
    private fun sendAi() {
        val q = aiBuf.toString().trim()
        if (q.isEmpty()) { toast("Type what you want AI to write"); return }
        val ctx = currentInputConnection?.getTextBeforeCursor(500, 0)?.toString() ?: ""
        status.text = "✦ Writing…"
        thread {
            val (j, e) = Net.post(this, "/api/kbd/ai", JSONObject().put("prompt", q).put("context", ctx).put("lang", if (bn) "bn" else "en"))
            main.post {
                val t = j?.optString("text") ?: ""
                if (t.isNotEmpty()) { currentInputConnection?.commitText(t, 1); aiBuf.setLength(0); aiMode = false; render() }
                else { toast(if (e == "Session expired") "Open MHX Keyboard app and log in" else (e ?: "AI error")); refreshStatus() }
            }
        }
    }

    // ---------------------------------------------------------------- voice
    private fun toggleMic() {
        if (rec != null) { finishRecording(); return }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            toast("Allow the microphone in the MHX Keyboard app")
            startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return
        }
        try {
            val f = File(cacheDir, "rec.m4a"); if (f.exists()) f.delete()
            @Suppress("DEPRECATION")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC); r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC); r.setAudioSamplingRate(16000); r.setAudioEncodingBitRate(48000)
            r.setOutputFile(f.absolutePath); r.prepare(); r.start()
            rec = r; recFile = f; render()
        } catch (e: Exception) { stopRecordingQuiet(); toast("Microphone busy"); render() }
    }

    private fun stopRecordingQuiet() { try { rec?.stop() } catch (_: Exception) {}; try { rec?.release() } catch (_: Exception) {}; rec = null }

    private fun finishRecording() {
        stopRecordingQuiet(); val f = recFile; render(); status.text = "Converting speech…"
        if (f == null || !f.exists() || f.length() < 1500) { refreshStatus(); return }
        thread {
            val b64 = Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)
            val (j, e) = Net.post(this, "/api/kbd/stt", JSONObject().put("audio", "data:audio/mp4;base64,$b64").put("mode", if (bn) "bn" else "en"))
            main.post {
                val t = j?.optString("text")?.trim() ?: ""
                if (t.isNotEmpty()) {
                    if (aiMode) { aiBuf.append(t) } else currentInputConnection?.commitText(t, 1)
                } else if (e != null) toast(if (e == "Session expired") "Open MHX Keyboard app and log in" else e)
                refreshStatus()
            }
        }
    }

    private fun toast(m: String) = android.widget.Toast.makeText(this, m, android.widget.Toast.LENGTH_SHORT).show()

    companion object { const val K_CHAR = 0; const val K_SHIFT = 1; const val K_DEL = 2; const val K_SPACE = 3; const val K_ENTER = 4; const val K_SYM = 5; const val K_LANG = 6; const val K_NONE = 7 }
}
