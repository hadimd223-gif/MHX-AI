package com.mhx.keyboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.util.Base64
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.concurrent.thread

class KeyboardService : InputMethodService() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var theme: Theme
    private lateinit var sounds: KeySounds
    private lateinit var root: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var keyArea: LinearLayout
    private var status: TextView? = null

    private var bn = false
    private var shift = false
    private var caps = false
    private var symbols = false
    private var aiMode = false
    private var panel = P_NONE
    private var oneHand = 0            // 0 off, 1 left, 2 right
    private var busy = false
    private var msgOverride: String? = null
    private val aiBuf = StringBuilder()
    private val clips = ArrayList<String>()
    private var lastSpace = 0L

    // voice
    @Volatile private var recording = false
    private var audioRec: AudioRecord? = null
    private var recThread: Thread? = null
    private val pcm = ByteArrayOutputStream()
    private val autoStop = Runnable { if (recording) finishRecording() }

    private var delRunnable: Runnable? = null
    private var lpRunnable: Runnable? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun prefs() = getSharedPreferences("kb", 0)

    // ------------------------------------------------------------ layouts
    private val enRows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    private val bnRows = listOf(listOf("ঙ", "য", "ড", "প", "ট", "চ", "জ", "হ", "গ", "ড়"), listOf("ৃ", "ু", "ি", "া", "্", "ব", "ক", "ত", "দ"), listOf("ো", "ও", "ে", "র", "ল", "স", "ম"))
    private val bnShift = listOf(listOf("ং", "য়", "ঢ", "ফ", "ঠ", "ছ", "ঝ", "ঞ", "ঘ", "ঢ়"), listOf("ঋ", "ূ", "ী", "অ", "।", "ভ", "খ", "থ", "ধ"), listOf("ৈ", "ঔ", "ৗ", "ৎ", "ঃ", "ষ", "শ"))
    private val symRows = listOf(listOf("@", "#", "৳", "%", "&", "-", "+", "(", ")", "/"), listOf("*", "\"", "'", ":", ";", "!", "?", "_", "="), listOf("~", "`", "|", "<", ">", "{", "}"))
    private val enDigits = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
    private val bnDigits = listOf("১", "২", "৩", "৪", "৫", "৬", "৭", "৮", "৯", "০")
    private val altMap = mapOf("q" to "1", "w" to "2", "e" to "3", "r" to "4", "t" to "5", "y" to "6", "u" to "7", "i" to "8", "o" to "9", "p" to "0",
        "a" to "@", "s" to "#", "d" to "$", "f" to "%", "g" to "&", "h" to "-", "j" to "+", "k" to "(", "l" to ")", "z" to "*", "x" to "\"", "c" to "'", "v" to ":", "b" to ";", "n" to "!", "m" to "?")
    private val emojis = ("😀 😃 😄 😁 😆 😅 😂 🤣 😊 😇 🙂 😉 😍 🥰 😘 😗 😋 😛 😜 🤪 🤗 🤔 🤐 😐 😑 😶 😏 😒 🙄 😬 😌 😔 😪 😴 😷 🤒 🤕 🥵 🥶 😵 🤯 😎 🤓 😕 😟 🙁 😮 😲 😳 🥺 😢 😭 😱 😖 😞 😤 😡 😠 🤬 💀 👻 🤖 " +
        "👍 👎 👌 ✌️ 🤞 🤟 🤘 👏 🙌 🙏 💪 👋 🤝 ✍️ 👀 🧠 ❤️ 🧡 💛 💚 💙 💜 🖤 💔 ❣️ 💕 💖 💯 💥 💫 ✨ 🔥 🎉 🎊 🎁 🏆 ⭐ 🌙 ☀️ 🌈 ☔ ❄️ 🌹 🌸 🍎 🍕 🍔 🍟 🍗 🍚 🍜 ☕ 🍰 🍫 ⚽ 🏏 🎮 🎵 📱 💻 📷 ✈️ 🚗 🏠 ✅ ❌ ⚠️ ❓ ❗ 🇧🇩").split(" ")

    // ------------------------------------------------------------ lifecycle
    override fun onCreate() {
        super.onCreate()
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.addPrimaryClipChangedListener { readClip() }
        } catch (_: Exception) {}
    }

    private fun readClip() {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val t = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() ?: return
            if (t.isNotBlank()) { clips.remove(t); clips.add(0, t); while (clips.size > 12) clips.removeAt(clips.size - 1) }
        } catch (_: Exception) {}
    }

    override fun onCreateInputView(): View {
        theme = Themes.current(this)
        sounds = KeySounds(this)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        topBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        keyArea = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(topBar, LinearLayout.LayoutParams(-1, dp(46)))
        root.addView(keyArea, LinearLayout.LayoutParams(-1, -2))
        autoCap(); render()
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (::root.isInitialized) { theme = Themes.current(this); aiMode = false; panel = P_NONE; aiBuf.setLength(0); msgOverride = null; autoCap(); render() }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        if (recording) { stopRecording() }
    }

    override fun onDestroy() { if (recording) stopRecording(); if (::sounds.isInitialized) sounds.release(); super.onDestroy() }

    // ------------------------------------------------------------ small view helpers
    private fun bg(color: Int, r: Int = 8) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }

    private fun tv(label: String, size: Float, color: Int) = TextView(this).apply { text = label; textSize = size; setTextColor(color); gravity = Gravity.CENTER }

    private fun icon(res: Int, color: Int, pad: Int) = ImageView(this).apply {
        setImageResource(res); setColorFilter(color); scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
    }

    private fun click() { if (prefs().getBoolean("sound", true)) sounds.play(0) }

    private fun flash(msg: String) {
        msgOverride = msg; refreshStatus()
        main.postDelayed({ if (msgOverride == msg) { msgOverride = null; refreshStatus() } }, 4000)
    }

    private fun render() {
        stopRepeat()
        theme = Themes.current(this)
        val side = if (oneHand == 0) 0 else (resources.displayMetrics.widthPixels * 0.22f).toInt()
        root.setBackgroundColor(theme.bg)
        root.setPadding(dp(3) + (if (oneHand == 2) side else 0), dp(4), dp(3) + (if (oneHand == 1) side else 0), dp(6))
        topBar.removeAllViews(); keyArea.removeAllViews()
        buildTop()
        when (panel) { P_MORE -> buildMore(); P_EMOJI -> buildEmoji(); P_CLIP -> buildClip(); else -> buildKeys() }
    }

    // ------------------------------------------------------------ top bar: [⋯] [AI] [status] [send] [mic]
    private fun topIcon(res: Int, on: Boolean, tap: () -> Unit): ImageView {
        val b = icon(res, if (on) Color.WHITE else theme.text, 8)
        b.background = bg(if (on) theme.accent else Color.TRANSPARENT, 18)
        b.setOnClickListener { click(); tap() }
        topBar.addView(b, LinearLayout.LayoutParams(dp(40), dp(40)).apply { setMargins(dp(2), 0, dp(2), 0) })
        return b
    }

    private fun buildTop() {
        topIcon(if (panel != P_NONE) R.drawable.ic_close else R.drawable.ic_more, false) { panel = if (panel == P_NONE) P_MORE else P_NONE; render() }
        topIcon(R.drawable.ic_ai, aiMode) { aiMode = !aiMode; panel = P_NONE; aiBuf.setLength(0); render() }
        val s = tv(statusText(), 14f, theme.text).apply { alpha = 0.9f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL or Gravity.START }
        status = s
        topBar.addView(s, LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(dp(8), 0, dp(4), 0) })
        if (aiMode) topIcon(R.drawable.ic_send, true) { sendAi() }
        topIcon(R.drawable.ic_mic, recording) { toggleMic() }
    }

    private fun statusText(): String = msgOverride ?: when {
        recording -> "Listening… tap the mic when done"
        busy -> "Working…"
        aiMode -> if (aiBuf.isEmpty()) "AI: type or speak what to write" else aiBuf.toString()
        else -> if (bn) "বাংলা" else "English"
    }

    private fun refreshStatus() { status?.text = statusText() }

    // ------------------------------------------------------------ keys
    private fun key(label: String?, iconRes: Int?, kind: Int, special: Boolean = false, out: String = label ?: "", accent: Boolean = false, alt: String? = null): View {
        val fg = if (accent) Color.WHITE else theme.text
        val v: View = if (iconRes != null) icon(iconRes, fg, 12) else tv(label ?: "", if ((label?.length ?: 0) > 2) 15f else 22f, fg)
        v.background = bg(if (accent) theme.accent else if (special) theme.special else theme.key)
        var anchor = 0f; var moved = false
        v.setOnTouchListener { view, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    view.alpha = 0.55f; anchor = ev.rawX; moved = false
                    feedback(kind)
                    if (kind == K_SPACE) { /* typed on release, so a swipe can move the cursor instead */ }
                    else { onKey(kind, out); if (kind == K_DEL) startRepeat() }
                    if (alt != null && kind == K_CHAR) {
                        val r = Runnable { replaceLast(alt); if (prefs().getBoolean("sound", true)) sounds.play(2) }
                        lpRunnable = r; main.postDelayed(r, 380)
                    }
                }
                MotionEvent.ACTION_MOVE -> if (kind == K_SPACE) {
                    val step = dp(14).toFloat(); val steps = ((ev.rawX - anchor) / step).toInt()
                    if (steps != 0) {
                        moved = true
                        repeat(kotlin.math.abs(steps)) { sendDownUpKeyEvents(if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT) }
                        anchor += steps * step
                    }
                }
                MotionEvent.ACTION_UP -> { view.alpha = 1f; stopRepeat(); cancelLp(); if (kind == K_SPACE && !moved) onKey(K_SPACE, out) }
                MotionEvent.ACTION_CANCEL -> { view.alpha = 1f; stopRepeat(); cancelLp() }
            }
            true
        }
        return v
    }

    private fun cancelLp() { lpRunnable?.let { main.removeCallbacks(it) }; lpRunnable = null }

    private fun addRow(items: List<Pair<View, Float>>, h: Int = 46) {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((v, w) in items) r.addView(v, LinearLayout.LayoutParams(0, dp(h), w).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) })
        keyArea.addView(r, LinearLayout.LayoutParams(-1, -2))
    }

    private fun buildKeys() {
        val up = shift || caps
        if (prefs().getBoolean("numrow", true) && !symbols) {
            val d = if (bn) bnDigits else enDigits
            addRow(d.map { Pair(key(it, null, K_CHAR, true), 1f) }, 40)
        }
        val rows: List<List<String>> = when {
            symbols -> symRows
            bn -> if (up) bnShift else bnRows
            else -> enRows.map { r -> r.map { (if (up) it.uppercaseChar() else it).toString() } }
        }
        for (i in 0..1) addRow(rows[i].mapIndexed { idx, k -> Pair(key(k, null, K_CHAR, alt = altFor(i, idx, k)), 1f) })
        val third = ArrayList<Pair<View, Float>>()
        if (!symbols) third.add(Pair(key(null, if (caps) R.drawable.ic_caps else if (shift) R.drawable.ic_shift_on else R.drawable.ic_shift, K_SHIFT, true, accent = up), 1.5f))
        else third.add(Pair(View(this), 0.4f))
        rows[2].forEachIndexed { idx, k -> third.add(Pair(key(k, null, K_CHAR, alt = altFor(2, idx, k)), 1f)) }
        third.add(Pair(key(null, R.drawable.ic_back, K_DEL, true), 1.5f))
        addRow(third)
        addRow(listOf(
            Pair(key(if (symbols) (if (bn) "ক" else "ABC") else "?123", null, K_SYM, true), 1.4f),
            Pair(key(if (bn) "EN" else "বাং", null, K_LANG, true), 1.2f),
            Pair(key(null, R.drawable.ic_emoji, K_EMOJI, true), 1.2f),
            Pair(key(if (bn) "বাংলা" else "English", null, K_SPACE, false, " "), 4f),
            Pair(key(if (bn) "।" else ".", null, K_CHAR), 1f),
            Pair(key(null, R.drawable.ic_enter, K_ENTER, true, accent = true), 1.4f)))
    }

    private fun altFor(row: Int, idx: Int, k: String): String? {
        if (symbols) return null
        if (bn) return if (row == 0) bnDigits[idx] else null
        return altMap[k.lowercase()]
    }

    // ------------------------------------------------------------ panels
    private fun panelBtn(row: LinearLayout, label: String, on: Boolean = false, tap: () -> Unit) {
        val b = tv(label, 15f, if (on) Color.WHITE else theme.text).apply { background = bg(if (on) theme.accent else theme.key, 12); maxLines = 2 }
        b.setOnClickListener { click(); tap() }
        row.addView(b, LinearLayout.LayoutParams(0, dp(52), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
    }

    private fun prow(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }.also { keyArea.addView(it, LinearLayout.LayoutParams(-1, -2)) }

    private fun buildMore() {
        val ic = { currentInputConnection }
        var r = prow()
        panelBtn(r, "Settings") { panel = P_NONE; startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); render() }
        panelBtn(r, "AI writer", aiMode) { aiMode = true; panel = P_NONE; aiBuf.setLength(0); render() }
        panelBtn(r, "Theme: " + theme.name) { prefs().edit().putInt("theme", (Themes.all.indexOf(theme) + 1) % Themes.all.size).apply(); render() }
        r = prow()
        panelBtn(r, "Select all") { ic()?.performContextMenuAction(android.R.id.selectAll) }
        panelBtn(r, "Copy") { ic()?.performContextMenuAction(android.R.id.copy) }
        panelBtn(r, "Cut") { ic()?.performContextMenuAction(android.R.id.cut) }
        panelBtn(r, "Paste") { ic()?.performContextMenuAction(android.R.id.paste) }
        r = prow()
        panelBtn(r, "Clipboard") { readClip(); panel = P_CLIP; render() }
        panelBtn(r, "Emoji") { panel = P_EMOJI; render() }
        panelBtn(r, "One-hand: " + (when (oneHand) { 1 -> "Left"; 2 -> "Right"; else -> "Off" })) { oneHand = (oneHand + 1) % 3; render() }
        r = prow()
        panelBtn(r, "Number row: " + (if (prefs().getBoolean("numrow", true)) "On" else "Off")) { prefs().edit().putBoolean("numrow", !prefs().getBoolean("numrow", true)).apply(); render() }
        panelBtn(r, "Sound: " + (if (prefs().getBoolean("sound", true)) "On" else "Off")) { prefs().edit().putBoolean("sound", !prefs().getBoolean("sound", true)).apply(); render() }
        panelBtn(r, "Language: " + (if (bn) "বাংলা" else "English")) { bn = !bn; shift = false; caps = false; panel = P_NONE; render() }
        panelBtn(r, "Switch keyboard") { try { (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker() } catch (_: Exception) {} }
    }

    private fun backBar() {
        val r = prow()
        panelBtn(r, if (bn) "ক" else "ABC", true) { panel = P_NONE; render() }
        val d = key(null, R.drawable.ic_back, K_DEL, true)
        r.addView(d, LinearLayout.LayoutParams(0, dp(52), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
        val sp = key(null, null, K_SPACE, false, " ")
        r.addView(sp, LinearLayout.LayoutParams(0, dp(52), 2f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
    }

    private fun buildEmoji() {
        val sv = ScrollView(this)
        val g = GridLayout(this); g.columnCount = 8
        for (e in emojis) {
            val t = tv(e, 24f, theme.text)
            t.setOnClickListener { click(); commit(e) }
            g.addView(t, GridLayout.LayoutParams().apply { width = (resources.displayMetrics.widthPixels - dp(12)) / 8; height = dp(44) })
        }
        sv.addView(g)
        keyArea.addView(sv, LinearLayout.LayoutParams(-1, dp(190)))
        backBar()
    }

    private fun buildClip() {
        val sv = ScrollView(this); val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (clips.isEmpty()) col.addView(tv("Nothing copied yet. Copy some text and it will appear here.", 14f, theme.text).apply { setPadding(dp(12), dp(24), dp(12), dp(24)) })
        for (c in clips) {
            val t = tv(c, 15f, theme.text).apply { gravity = Gravity.CENTER_VERTICAL or Gravity.START; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; background = bg(theme.key, 10); setPadding(dp(14), 0, dp(14), 0) }
            t.setOnClickListener { click(); commit(c) }
            col.addView(t, LinearLayout.LayoutParams(-1, dp(48)).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
        }
        sv.addView(col)
        keyArea.addView(sv, LinearLayout.LayoutParams(-1, dp(190)))
        backBar()
    }

    // ------------------------------------------------------------ typing logic
    private fun feedback(kind: Int) {
        if (prefs().getBoolean("sound", true)) sounds.play(when (kind) { K_DEL -> 1; K_SPACE, K_ENTER -> 2; else -> 0 })
    }

    private fun startRepeat() {
        stopRepeat()
        val r = object : Runnable { override fun run() { onKey(K_DEL, ""); if (prefs().getBoolean("sound", true)) sounds.play(1); main.postDelayed(this, 50) } }
        delRunnable = r; main.postDelayed(r, 380)
    }
    private fun stopRepeat() { delRunnable?.let { main.removeCallbacks(it) }; delRunnable = null }

    private fun commit(t: String) { if (aiMode) { aiBuf.append(t); refreshStatus() } else currentInputConnection?.commitText(t, 1) }

    private fun replaceLast(alt: String) {
        if (aiMode) { if (aiBuf.isNotEmpty()) aiBuf.setLength(aiBuf.length - 1); aiBuf.append(alt); refreshStatus() }
        else { val ic = currentInputConnection ?: return; ic.deleteSurroundingText(1, 0); ic.commitText(alt, 1) }
    }

    private fun autoCap() {
        if (caps) return
        var want = false
        if (!bn && !symbols && !aiMode) {
            val ic = currentInputConnection; val info = currentInputEditorInfo
            if (ic != null && info != null && info.inputType != 0) want = ic.getCursorCapsMode(info.inputType) != 0
        }
        shift = want
    }

    private fun afterType() { val old = shift; if (!caps) shift = false; autoCap(); if (old != shift) render() }

    private fun onKey(kind: Int, out: String) {
        val ic: InputConnection? = currentInputConnection
        when (kind) {
            K_CHAR -> { commit(out); afterType() }
            K_SPACE -> {
                val now = System.currentTimeMillis()
                var done = false
                if (!aiMode && ic != null && now - lastSpace < 600) {
                    val b = ic.getTextBeforeCursor(2, 0)?.toString() ?: ""
                    if (b.length == 2 && b[1] == ' ' && !b[0].isWhitespace() && b[0] !in ".!?।,:;") { ic.deleteSurroundingText(1, 0); ic.commitText(if (bn) "। " else ". ", 1); done = true }
                }
                if (!done) commit(" ")
                lastSpace = now; afterType()
            }
            K_DEL -> if (aiMode) { if (aiBuf.isNotEmpty()) aiBuf.setLength(aiBuf.length - 1); refreshStatus() }
                     else { val sel = ic?.getSelectedText(0); if (sel != null && sel.isNotEmpty()) ic?.commitText("", 1) else ic?.deleteSurroundingText(1, 0) }
            K_ENTER -> if (aiMode) sendAi() else {
                val opt = currentInputEditorInfo?.imeOptions ?: 0; val a = opt and EditorInfo.IME_MASK_ACTION
                if (a != EditorInfo.IME_ACTION_NONE && a != EditorInfo.IME_ACTION_UNSPECIFIED && (opt and EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0) ic?.performEditorAction(a)
                else ic?.commitText("\n", 1)
                afterType()
            }
            K_SHIFT -> { if (shift && !caps) caps = true else if (caps) { caps = false; shift = false } else shift = true; render() }
            K_SYM -> { symbols = !symbols; render() }
            K_LANG -> { bn = !bn; shift = false; caps = false; symbols = false; autoCap(); render() }
            K_EMOJI -> { panel = P_EMOJI; render() }
        }
    }

    // ------------------------------------------------------------ AI: result is typed straight into the message box
    private fun sendAi() {
        if (busy) return
        val q = aiBuf.toString().trim()
        if (q.isEmpty()) { flash("Type or speak what AI should write"); return }
        val ctx = currentInputConnection?.getTextBeforeCursor(500, 0)?.toString() ?: ""
        busy = true; render()
        thread {
            val (j, e) = Net.post(this, "/api/kbd/ai", JSONObject().put("prompt", q).put("context", ctx).put("lang", if (bn) "bn" else "en"))
            main.post {
                busy = false
                val t = j?.optString("text") ?: ""
                if (t.isNotEmpty()) { currentInputConnection?.commitText(t, 1); aiBuf.setLength(0); aiMode = false; autoCap(); render() }
                else { flash(errText(e)); render() }
            }
        }
    }

    private fun errText(e: String?): String = when {
        e == null -> "AI error, try again"
        e.startsWith("Session") -> "Not logged in: open MHX Keyboard app and log in"
        else -> e
    }

    // ------------------------------------------------------------ voice (records WAV, server turns it into text)
    private fun toggleMic() {
        if (recording) { finishRecording(); return }
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            flash("Allow the microphone in the MHX Keyboard app")
            startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return
        }
        if (!startRecording()) { flash("Microphone is busy, try again"); return }
        main.postDelayed(autoStop, 60000); render()
    }

    private fun startRecording(): Boolean = try {
        val rate = 16000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val ar = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 8192) * 2)
        if (ar.state != AudioRecord.STATE_INITIALIZED) { ar.release(); false } else {
            synchronized(pcm) { pcm.reset() }
            ar.startRecording(); audioRec = ar; recording = true
            recThread = thread {
                val buf = ByteArray(4096)
                while (recording) { val n = ar.read(buf, 0, buf.size); if (n > 0) synchronized(pcm) { pcm.write(buf, 0, n) } else if (n < 0) break }
            }
            true
        }
    } catch (_: Exception) { recording = false; false }

    private fun stopRecording(): ByteArray {
        recording = false; main.removeCallbacks(autoStop)
        try { recThread?.join(600) } catch (_: Exception) {}
        try { audioRec?.stop() } catch (_: Exception) {}
        try { audioRec?.release() } catch (_: Exception) {}
        audioRec = null; recThread = null
        return synchronized(pcm) { pcm.toByteArray() }
    }

    private fun finishRecording() {
        val data = stopRecording()
        if (data.size < 16000 * 2 / 3) { flash("Too short, speak a little longer"); render(); return }
        busy = true; render()
        val modeNow = if (aiMode) "raw" else if (bn) "bn" else "en"
        thread {
            val b64 = Base64.encodeToString(pcmToWav(data, 16000), Base64.NO_WRAP)
            val (j, e) = Net.post(this, "/api/kbd/stt", JSONObject().put("audio", "data:audio/wav;base64,$b64").put("mode", modeNow))
            main.post {
                busy = false
                val t = j?.optString("text")?.trim() ?: ""
                if (t.isNotEmpty()) {
                    if (modeNow == "raw") { aiBuf.setLength(0); aiBuf.append(t); render(); sendAi() }
                    else { commit(t + " "); render() }
                } else { flash(if (e != null) errText(e) else "Could not hear anything, try again"); render() }
            }
        }
    }

    companion object {
        const val K_CHAR = 0; const val K_SHIFT = 1; const val K_DEL = 2; const val K_SPACE = 3; const val K_ENTER = 4
        const val K_SYM = 5; const val K_LANG = 6; const val K_EMOJI = 7
        const val P_NONE = 0; const val P_MORE = 1; const val P_EMOJI = 2; const val P_CLIP = 3
    }
}
