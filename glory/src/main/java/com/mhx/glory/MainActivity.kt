package com.mhx.glory

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan

/** Premium palette (deep violet-black + gold). */
private object C {
    val BG = Color.parseColor("#0B0714"); val SURFACE = Color.parseColor("#151026"); val CARD = Color.parseColor("#1F1838")
    val GOLD = Color.parseColor("#F2C879"); val GOLD2 = Color.parseColor("#C9993F"); val VIOLET = Color.parseColor("#8B5CF6")
    val TEXT = Color.parseColor("#F4EFFF"); val MUTED = Color.parseColor("#9C92B8"); val LINE = Color.parseColor("#2E2552")
    val OK = Color.parseColor("#3DDC97"); val BAD = Color.parseColor("#FF5C7A")
}

class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var root: FrameLayout
    private lateinit var panel: LinearLayout
    private lateinit var rw: WebView
    private lateinit var fab: TextView
    private lateinit var tokenBox: EditText
    private lateinit var statusTv: TextView
    private val ui = Handler(Looper.getMainLooper())
    private var rwLoaded = false
    private var bots = 4
    private var accJson = "[]"
    private var cfgJson = "{}"
    private var pendingGuild: String? = null
    @Volatile private var stopping = false
    private var polling = false

    // ---- floating live terminal ----
    private lateinit var termBtn: TextView
    private lateinit var termWin: LinearLayout
    private lateinit var termScroll: ScrollView
    private lateinit var termText: TextView
    private lateinit var termInfo: TextView
    private lateinit var termDot: TextView
    private val termSb = SpannableStringBuilder()
    private var termSeen = 0
    private var termLines = 0
    private var termAuto = true
    @Volatile private var termOpen = false
    private val termTick = object : Runnable { override fun run() { if (!termOpen) return; termRefresh(); ui.postDelayed(this, 700) } }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun shape(color: Int, r: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(r).toFloat(); if (stroke != 0) setStroke(dp(1), stroke)
    }
    private fun goldBtn(t: String, onClick: () -> Unit) = TextView(this).apply {
        text = t; setTextColor(Color.parseColor("#1A1205")); textSize = 14f; typeface = android.graphics.Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER; setPadding(dp(16), dp(11), dp(16), dp(11))
        background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(C.GOLD, C.GOLD2)).apply { cornerRadius = dp(14).toFloat() }
        setOnClickListener { onClick() }
    }
    private fun ghostBtn(t: String, color: Int, onClick: () -> Unit) = TextView(this).apply {
        text = t; setTextColor(color); textSize = 14f; typeface = android.graphics.Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER; setPadding(dp(16), dp(11), dp(16), dp(11)); background = shape(C.CARD, 14, color)
        setOnClickListener { onClick() }
    }
    private fun field(hint: String) = EditText(this).apply {
        setHint(hint); setHintTextColor(C.MUTED); setTextColor(C.TEXT); textSize = 13f; setSingleLine()
        setPadding(dp(12), dp(10), dp(12), dp(10)); background = shape(C.CARD, 12, C.LINE)
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = C.BG; window.navigationBarColor = C.BG
        root = FrameLayout(this).apply { setBackgroundColor(C.BG) }
        setContentView(root)

        web = WebView(this)
        root.addView(web, ViewGroup.LayoutParams(-1, -1))
        web.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; allowFileAccess = false }
        web.setBackgroundColor(C.BG)
        web.overScrollMode = View.OVER_SCROLL_NEVER
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: android.webkit.WebResourceRequest): Boolean {
                val sch = r.url.scheme ?: ""
                return !(sch == "http" || sch == "https")      // every shortener link stays inside the app; intent:/market:/tg: tricks are blocked
            }
            override fun onPageStarted(v: WebView, u: String?, f: android.graphics.Bitmap?) { lockdown(isExternal(u)) }
            override fun onPageFinished(v: WebView, u: String?) {
                v.evaluateJavascript(SKIN, null)
                if (isExternal(u)) v.evaluateJavascript(NOCOPY, null)
            }
        }
        web.setDownloadListener { _, _, _, _, _ -> }
        web.webChromeClient = WebChromeClient()
        web.addJavascriptInterface(Bridge(), "MHXGlory")
        web.addJavascriptInterface(Bridge(), "MHXAndroid")
        web.loadUrl(getString(R.string.server_url))

        buildPanel()
        fab = TextView(this).apply {
            text = "☁  Railway"; setTextColor(Color.parseColor("#1A1205")); textSize = 13f; typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(dp(16), dp(10), dp(16), dp(10)); elevation = dp(8).toFloat()
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(C.GOLD, C.GOLD2)).apply { cornerRadius = dp(22).toFloat() }
            setOnClickListener { openCloud() }
        }
        root.addView(fab, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(14), dp(18)) })

        buildTerminal()

        Update.check(this, getString(R.string.server_url)) { web.visibility = View.INVISIBLE }
        if (Railway.running(this)) pollLoop()
    }


    private val serverHost: String by lazy { Uri.parse(getString(R.string.server_url)).host ?: "" }
    private fun isExternal(u: String?): Boolean { val h = try { Uri.parse(u ?: "").host } catch (_: Exception) { null }; return !h.isNullOrEmpty() && h != serverHost }

    /** On a shortener (any page that is not our server) nothing can be copied, selected, shared or screenshotted: the link stays hidden. */
    private fun lockdown(on: Boolean) {
        web.setOnLongClickListener { on }
        web.isLongClickable = !on
        try { if (on) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) } catch (_: Exception) {}
    }

    // ---------- bottom panel: from the middle of the phone down to the bottom ----------
    private fun buildPanel() {
        val h = (resources.displayMetrics.heightPixels * 0.62).toInt()
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE; elevation = dp(16).toFloat()
            setPadding(dp(12), dp(10), dp(12), dp(12))
            background = GradientDrawable().apply { setColor(C.SURFACE); setStroke(dp(1), C.LINE)
                cornerRadii = floatArrayOf(dp(24).toFloat(), dp(24).toFloat(), dp(24).toFloat(), dp(24).toFloat(), 0f, 0f, 0f, 0f) }
        }
        root.addView(panel, FrameLayout.LayoutParams(-1, h, Gravity.BOTTOM))

        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply { text = "☁  Railway Cloud"; setTextColor(C.GOLD); textSize = 16f; typeface = android.graphics.Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(TextView(this).apply { text = "✕"; setTextColor(C.MUTED); textSize = 18f; setPadding(dp(10), 0, dp(4), 0); setOnClickListener { closeCloud() } })
        panel.addView(head)

        // the line on top: paste the API token here and confirm
        tokenBox = field("এখানে Railway API টোকেন বসান").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(tokenBox, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(goldBtn("Confirm") { confirmToken() }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        panel.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        panel.addView(TextView(this).apply {
            text = "১) নিচে Google/GitHub দিয়ে লগইন করুন  ২) Create Token (Workspace: No workspace)  ৩) কপি করে উপরে বসান।  Google লগইন না চললে 'ব্রাউজারে খুলুন'।"
            setTextColor(C.MUTED); textSize = 11f; setPadding(dp(2), dp(6), dp(2), dp(6))
            setOnClickListener { openUrl("https://railway.com/account/tokens") }
        })

        rw = WebView(this).apply {
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true; setBackgroundColor(C.BG)
            webViewClient = WebViewClient(); webChromeClient = WebChromeClient()
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        }
        panel.addView(rw, LinearLayout.LayoutParams(-1, 0, 1f))

        panel.addView(ghostBtn("STOP & DELETE", C.BAD) { stopCloud() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        statusTv = TextView(this).apply { text = if (Railway.running(this@MainActivity)) "Running…" else "Idle"; setTextColor(C.MUTED); textSize = 12f; setPadding(dp(2), dp(8), dp(2), 0) }
        panel.addView(statusTv)
        if (Railway.savedToken(this).isNotEmpty()) tokenBox.setText(Railway.savedToken(this))
    }

    private fun openCloud() {
        if (!rwLoaded) { rwLoaded = true; rw.loadUrl("https://railway.com/account/tokens") }
        panel.visibility = View.VISIBLE; panel.translationY = panel.height.toFloat().coerceAtLeast(dp(400).toFloat())
        panel.animate().translationY(0f).setDuration(260).start(); fab.visibility = View.GONE
    }
    private fun closeCloud() {
        panel.animate().translationY(panel.height.toFloat()).setDuration(200).withEndAction { panel.visibility = View.GONE; fab.visibility = View.VISIBLE }.start()
    }
    private fun say(t: String, color: Int = C.MUTED) = ui.post { statusTv.text = t; statusTv.setTextColor(color) }

    private fun confirmToken() {
        val t = tokenBox.text.toString().trim(); if (t.isEmpty()) { say("টোকেন বসান", C.BAD); return }
        say("Checking…")
        Thread {
            try { val n = Railway.verify(t); Railway.setToken(this, t); say("✓ Connected: $n", C.OK)
                  pendingGuild?.let { g -> pendingGuild = null; ui.post { closeCloud() }; cloudStart(g) } }
            catch (e: Exception) { say("✗ " + (e.message ?: "error") + "  (Account token লাগবে, Workspace: No workspace)", C.BAD) }
        }.start()
    }

    /** The old console page calls command("<guild id>") after Confirm: it starts here, on the user's Railway. */
    private fun cloudStart(guild: String) {
        var t = Railway.savedToken(this)
        if (t.isEmpty()) { val typed = runOnUiThreadResult { tokenBox.text.toString().trim() }; if (typed.length >= 30) { t = typed; Railway.setToken(this, typed) } }
        if (t.isEmpty()) { pendingGuild = guild; runOnUiThread { openCloud(); say("আগে Railway API টোকেন বসিয়ে Confirm করুন — তারপর বট নিজেই চালু হবে", C.GOLD) }; return }
        if (Railway.running(this)) return
        say("Deploying to your Railway…")
        Thread {
            try {
                Railway.start(this, t, guild, bots, "auto", try { org.json.JSONObject(cfgJson) } catch (_: Exception) { org.json.JSONObject() }, accJson)
                say("✓ Deployed — starting…", C.OK); ui.post { pollLoop() }
            } catch (e: Exception) { val m = e.message ?: "error"; say("✗ $m", C.BAD); ui.post { showError(m) } }
        }.start()
    }

    /** Shows the real Railway error (the panel is NOT reopened). */
    private fun showError(m: String) {
        try {
            android.app.AlertDialog.Builder(this).setTitle("Railway error").setMessage(m + "\n\n(Account token লাগবে — Workspace: No workspace)")
                .setPositiveButton("OK", null).setNeutralButton("Copy") { _, _ ->
                    (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("err", m)) }.show()
        } catch (_: Exception) {}
    }

    private fun <T> runOnUiThreadResult(f: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return f()
        var r: T? = null; val l = java.util.concurrent.CountDownLatch(1)
        runOnUiThread { try { r = f() } finally { l.countDown() } }; l.await()
        @Suppress("UNCHECKED_CAST") return r as T
    }

    private fun stopCloud(after: (() -> Unit)? = null) {
        if (stopping) return; stopping = true
        say("Deleting files from your Railway…")
        Thread {
            try { Railway.stop(this); say("✓ Stopped, everything deleted", C.OK); stopping = false; after?.invoke() }
            catch (e: Exception) { stopping = false; say("✗ Delete failed: " + (e.message ?: "error") + " — আবার STOP চাপুন", C.BAD) }
        }.start()
    }

    private fun stateStr() = if (stopping) "STOPPING" else if (Railway.running(this)) "RUNNING" else "IDLE"

    /** Reads the Railway logs + status every 6 s; also stops by itself when the session time is over. */
    private fun pollLoop() {
        if (polling) return; polling = true
        Thread {
            var lastStat = 0L
            while (Railway.running(this)) {
                Railway.pollLogs(this)
                val now = System.currentTimeMillis()
                if (now - lastStat >= 10000) { lastStat = now; val s = Railway.status(this); say("Railway: $s", if (s == "SUCCESS") C.OK else if (s == "FAILED" || s == "CRASHED") C.BAD else C.MUTED) }
                val rst = Railway.runnerStateStr()      // the engine stopped by itself (time over / crash): the container cleans up, the app follows
                if ((rst == "WAIT_GUILD" || rst == "IDLE") && Railway.upSeconds(this) > 90 && !stopping) stopCloud()
                val ttl = Railway.ttlSeconds(this)
                if (ttl > 0 && Railway.upSeconds(this) >= ttl + 20 && !stopping) stopCloud()
                try { Thread.sleep(if (termOpen) 2000L else 6000L) } catch (_: Exception) {}   // terminal window open = live (2 s)
            }
            polling = false
        }.start()
    }

    // ---------- FLOATING LIVE TERMINAL: tap the >_ button -> a draggable / resizable window shows the engine console ----------
    private fun termColor(l: String): Int {
        val s = l.lowercase()
        return when {
            s.contains("traceback") || s.contains("error") || s.contains("exception") || s.contains("failed") || l.contains("✗") || l.contains("❌") -> C.BAD
            l.contains("✓") || l.contains("✅") || s.contains("success") || s.contains("joined") -> C.OK
            l.startsWith("[SYSTEM]") -> C.GOLD
            l.startsWith("MHX") -> Color.parseColor("#B79CFF")
            else -> C.TEXT
        }
    }

    private fun termBtnLook(open: Boolean) {
        termBtn.setTextColor(if (open) Color.parseColor("#1A1205") else C.GOLD)
        termBtn.background = shape(if (open) C.GOLD else Color.parseColor("#E61F1838"), 21, C.GOLD2)
    }

    private fun tb(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label; setTextColor(C.GOLD); textSize = 12f; typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(9), dp(5), dp(9), dp(5)); setOnClickListener { onClick() }
    }

    private fun buildTerminal() {
        val dm = resources.displayMetrics
        val w = (dm.widthPixels * 0.94).toInt().coerceAtMost(dp(460))
        val h = (dm.heightPixels * 0.40).toInt()

        termWin = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE; elevation = dp(20).toFloat(); isClickable = true
            background = shape(Color.parseColor("#F0070510"), 16, C.GOLD2)
        }
        root.addView(termWin, FrameLayout.LayoutParams(w, h, Gravity.TOP or Gravity.START))
        termWin.translationX = ((dm.widthPixels - w) / 2).toFloat(); termWin.translationY = dp(80).toFloat()

        // header = drag handle
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(6), dp(4), dp(4))
            background = GradientDrawable().apply { setColor(C.CARD); val r = dp(16).toFloat(); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
        }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        termDot = TextView(this).apply { text = "●"; textSize = 11f; setTextColor(C.MUTED); setPadding(0, 0, dp(6), 0) }
        row.addView(termDot)
        row.addView(TextView(this).apply { text = "LIVE TERMINAL"; setTextColor(C.GOLD); textSize = 13f; typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(tb("↓") { termAuto = true; termToBottom() })
        row.addView(tb("Copy") {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("MHX TERMINAL", termSb.toString()))
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show() })
        row.addView(tb("Clear") { termSb.clear(); termLines = 0; termRender() })
        row.addView(tb("✕") { closeTerm() })
        head.addView(row)
        termInfo = TextView(this).apply { setTextColor(C.MUTED); textSize = 10.5f; typeface = Typeface.MONOSPACE }
        head.addView(termInfo)
        termWin.addView(head, LinearLayout.LayoutParams(-1, -2))

        var dx = 0f; var dy = 0f
        head.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx = termWin.translationX - e.rawX; dy = termWin.translationY - e.rawY }
                MotionEvent.ACTION_MOVE -> {
                    termWin.translationX = (e.rawX + dx).coerceIn(0f, (root.width - termWin.width).toFloat().coerceAtLeast(0f))
                    termWin.translationY = (e.rawY + dy).coerceIn(0f, (root.height - dp(48)).toFloat().coerceAtLeast(0f))
                }
            }
            true
        }

        // console body
        termText = TextView(this).apply { setTextColor(C.TEXT); textSize = 10.5f; typeface = Typeface.MONOSPACE; setLineSpacing(0f, 1.1f) }
        termScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = true; setPadding(dp(8), dp(6), dp(8), dp(2)); clipToPadding = false
            addView(termText, ViewGroup.LayoutParams(-1, -2))
            // scrolling up = pause auto-follow; reaching the bottom again = follow again
            setOnTouchListener { v, e ->
                if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) v.postDelayed({
                    val c = termScroll.getChildAt(0)
                    if (c != null) { termAuto = c.bottom - (termScroll.height + termScroll.scrollY) < dp(28); termInfoUpdate() }
                }, 250)
                false
            }
        }
        termWin.addView(termScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // footer: resize handle
        val foot = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), 0, dp(2), 0) }
        foot.addView(TextView(this).apply { text = "উপরে স্ক্রল = থামবে · ↓ = লাইভে ফিরুন"; setTextColor(C.MUTED); textSize = 9.5f }, LinearLayout.LayoutParams(0, -2, 1f))
        val handle = TextView(this).apply { text = "◢"; setTextColor(C.GOLD2); textSize = 18f; setPadding(dp(14), dp(2), dp(8), dp(2)) }
        foot.addView(handle)
        termWin.addView(foot, LinearLayout.LayoutParams(-1, -2))
        var sw = 0; var sh = 0; var rx = 0f; var ry = 0f
        handle.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sw = termWin.width; sh = termWin.height; rx = e.rawX; ry = e.rawY }
                MotionEvent.ACTION_MOVE -> {
                    val lp = termWin.layoutParams
                    lp.width = (sw + (e.rawX - rx)).toInt().coerceIn(dp(220), maxOf(dp(220), root.width))
                    lp.height = (sh + (e.rawY - ry)).toInt().coerceIn(dp(130), maxOf(dp(130), root.height))
                    termWin.layoutParams = lp
                }
            }
            true
        }

        // the small round >_ button (draggable; a tap opens / closes the window)
        termBtn = TextView(this).apply {
            text = ">_"; textSize = 14f; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); gravity = Gravity.CENTER; elevation = dp(12).toFloat()
        }
        termBtnLook(false)
        root.addView(termBtn, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(64), dp(10), 0) })
        var bx = 0f; var by = 0f; var btx = 0f; var bty = 0f; var moved = false
        termBtn.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { bx = e.rawX; by = e.rawY; btx = v.translationX; bty = v.translationY; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val ddx = e.rawX - bx; val ddy = e.rawY - by
                    if (!moved && (kotlin.math.abs(ddx) > dp(6) || kotlin.math.abs(ddy) > dp(6))) moved = true
                    if (moved) {
                        v.translationX = (btx + ddx).coerceIn((-v.left).toFloat(), (root.width - v.width - v.left).toFloat().coerceAtLeast((-v.left).toFloat()))
                        v.translationY = (bty + ddy).coerceIn((-v.top).toFloat(), (root.height - v.height - v.top).toFloat().coerceAtLeast((-v.top).toFloat()))
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved) toggleTerm()
            }
            true
        }
        termRender()
    }

    private fun toggleTerm() { if (termOpen) closeTerm() else openTerm() }

    private fun openTerm() {
        termOpen = true; termAuto = true
        termWin.visibility = View.VISIBLE; termWin.alpha = 0f; termWin.animate().alpha(1f).setDuration(160).start()
        termBtnLook(true)
        termRefresh(); ui.removeCallbacks(termTick); ui.postDelayed(termTick, 700)
        if (Railway.running(this) && !polling) pollLoop()
    }

    private fun closeTerm() {
        termOpen = false; ui.removeCallbacks(termTick); termBtnLook(false)
        termWin.animate().alpha(0f).setDuration(140).withEndAction { if (!termOpen) termWin.visibility = View.GONE }.start()
    }

    /** Takes the new lines from the Railway log cache (local, cheap) and draws them. */
    private fun termRefresh() {
        var snap = Railway.linesSince(termSeen)
        if (snap.first < termSeen) { termSb.clear(); termLines = 0; snap = Railway.linesSince(0) }   // log was reset (new run / stop)
        termSeen = snap.first
        if (snap.second.isNotEmpty()) {
            for (l in snap.second) {
                val st = termSb.length
                termSb.append(l).append('\n')
                termSb.setSpan(ForegroundColorSpan(termColor(l)), st, termSb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                termLines++
            }
            while (termLines > 600) { val i = termSb.indexOf("\n"); if (i < 0) break; termSb.delete(0, i + 1); termLines-- }
            termRender()
        }
        termInfoUpdate()
    }

    private fun termRender() {
        if (termLines == 0) { termText.text = "বট চালু করলে এখানে লাইভ টার্মিনাল দেখা যাবে…"; termText.setTextColor(C.MUTED) }
        else { termText.setTextColor(C.TEXT); termText.text = termSb }
        if (termAuto) termToBottom()
    }

    private fun termToBottom() { termScroll.post { termScroll.fullScroll(View.FOCUS_DOWN) } }

    private fun termInfoUpdate() {
        val st = stateStr(); val up = Railway.runnerUp().let { if (it > 0) it else Railway.upSeconds(this) }
        val stats = Railway.runnerStats()
        termDot.setTextColor(if (st == "RUNNING") C.OK else C.MUTED)
        termInfo.text = "$st · " + "%02d:%02d".format(up / 60, up % 60) + " · live ${stats.optInt("live")} · match ${stats.optInt("matches")}" + if (termAuto) "" else " · ⏸"
    }

    private fun openUrl(u: String) { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {} }

    override fun onResume() {
        super.onResume()
        // token copied in the browser is pasted automatically
        try {
            if (panel.visibility == View.VISIBLE && tokenBox.text.isNullOrBlank()) {
                val c = ((getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.text ?: "").toString().trim()
                if (Regex("[0-9a-fA-F-]{36}").matches(c)) tokenBox.setText(c)
            }
        } catch (_: Throwable) {}
    }

    override fun onDestroy() { ui.removeCallbacks(termTick); super.onDestroy() }

    override fun onBackPressed() {
        if (panel.visibility == View.VISIBLE) { if (rw.canGoBack()) rw.goBack() else closeCloud() }
        else if (web.canGoBack()) web.goBack() else moveTaskToBack(true)
    }

    /** What the server page (glory.html) may call. Old console helpers are harmless stubs now. */
    inner class Bridge {
        @JavascriptInterface fun openCloud() { runOnUiThread { this@MainActivity.openCloud() } }
        @JavascriptInterface fun configure(a: String, c: Int, cfg: String) { accJson = a; if (c > 0) bots = c; cfgJson = cfg }
        @JavascriptInterface fun command(text: String) {
            val t = text.trim(); val l = t.lowercase()
            when {
                t.isNotEmpty() && t.all { it.isDigit() } -> cloudStart(t)
                l == "stop" || l == "/stop" -> { if (Railway.running(this@MainActivity)) { stopCloud() } }
                l == "restart" -> { val g = Railway.guild(this@MainActivity).ifEmpty { "" }
                    if (Railway.running(this@MainActivity)) { stopCloud({ if (g.isNotEmpty()) cloudStart(g) }) } else { if (g.isNotEmpty()) cloudStart(g) } }
            }
        }
        @JavascriptInterface fun logs(since: Int): String = Railway.logsJson(this@MainActivity, since, stateStr())
        @JavascriptInterface fun status(): String = org.json.JSONObject().put("state", stateStr()).put("guild", Railway.guild(this@MainActivity)).toString()
        @JavascriptInterface fun clearAccounts(): String = "ok:0"
        @JavascriptInterface fun openUrl(u: String) { runOnUiThread { this@MainActivity.openUrl(u) } }
        @JavascriptInterface fun copyText(s: String) = runOnUiThread {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("MHX GLORY", s))
        }
        @JavascriptInterface fun getClipboard(): String = try {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
        } catch (_: Exception) { "" }
        @JavascriptInterface fun getDeviceInfo(): String = try {
            val v = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { "" }
            org.json.JSONObject().put("model", (android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL).trim())
                .put("android", android.os.Build.VERSION.RELEASE ?: "").put("app", v ?: "").toString()
        } catch (_: Exception) { "{}" }
        @JavascriptInterface fun getDeviceId(): String {
            val aid = try { Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) } catch (_: Exception) { null }
            return if (!aid.isNullOrBlank()) "and:$aid" else "gen:" + getSharedPreferences("glory", 0).let { p ->
                p.getString("dev", null) ?: java.util.UUID.randomUUID().toString().replace("-", "").also { p.edit().putString("dev", it).apply() } }
        }
        // ---- removed local-engine helpers: kept only so the old page does not crash ----
        @JavascriptInterface fun init() {}
        @JavascriptInterface fun isBatteryOk(): Boolean = true
        @JavascriptInterface fun isFloatOn(): Boolean = false
        @JavascriptInterface fun toggleFloat() {}
        @JavascriptInterface fun isBackground(): Boolean = false
        @JavascriptInterface fun setBackground(v: Boolean) {}
    }

    companion object {
        /** Minimal premium skin injected into the server page (the page's own CSS lives on the server). */
        private const val NOCOPY = "(function(){var s=document.createElement('style');s.textContent='*{-webkit-user-select:none!important;user-select:none!important;-webkit-touch-callout:none!important}';document.head.appendChild(s);document.addEventListener('contextmenu',function(e){e.preventDefault()},true);document.addEventListener('copy',function(e){e.preventDefault()},true)})()"
        private const val SKIN = "(function(){var s=document.createElement('style');s.textContent='html,body{background:radial-gradient(120% 80% at 50% 0%,#1B1238 0%,#0B0714 60%)!important;color:#F4EFFF}" +
            "button,.btn{border-radius:14px!important}::selection{background:#8B5CF6}';document.head.appendChild(s)})()"
    }
}
