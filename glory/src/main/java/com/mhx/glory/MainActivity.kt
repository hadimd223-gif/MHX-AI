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
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import android.graphics.Typeface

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
    private lateinit var fltBtn: TextView
    private val ui = Handler(Looper.getMainLooper())

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun shape(color: Int, r: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(r).toFloat(); if (stroke != 0) setStroke(dp(1), stroke)
    }
    private fun prefs() = getSharedPreferences("glory", 0)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = C.BG; window.navigationBarColor = C.BG
        Py.attach(this)
        Thread { try { Py.init(this) } catch (_: Throwable) {} }.start()      // engine warms up while the page loads
        try { if (android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 11) } catch (_: Throwable) {}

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

        buildFloatButton()
        Update.check(this, getString(R.string.server_url)) { web.visibility = View.INVISIBLE }
        if (prefs().getBoolean("resume", false) || prefs().getBoolean("float", false)) try { GloryService.ensure(this) } catch (_: Throwable) {}
    }

    private val serverHost: String by lazy { Uri.parse(getString(R.string.server_url)).host ?: "" }
    private fun isExternal(u: String?): Boolean { val h = try { Uri.parse(u ?: "").host } catch (_: Exception) { null }; return !h.isNullOrEmpty() && h != serverHost }

    /** On a shortener (any page that is not our server) nothing can be copied, selected, shared or screenshotted: the link stays hidden. */
    private fun lockdown(on: Boolean) {
        web.setOnLongClickListener { on }
        web.isLongClickable = !on
        try { if (on) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) } catch (_: Exception) {}
    }

    // ---------- the >_ button: tap = show / hide the floating live-terminal bubble (it floats over every app) ----------
    private fun buildFloatButton() {
        fltBtn = TextView(this).apply {
            text = ">_"; textSize = 14f; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); gravity = Gravity.CENTER; elevation = dp(12).toFloat()
        }
        floatLook()
        root.addView(fltBtn, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(64), dp(10), 0) })
        var bx = 0f; var by = 0f; var btx = 0f; var bty = 0f; var moved = false
        fltBtn.setOnTouchListener { v, e ->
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
                MotionEvent.ACTION_UP -> if (!moved) toggleFloat()
            }
            true
        }
    }

    private fun floatLook() {
        val on = GloryService.floatOn
        fltBtn.setTextColor(if (on) Color.parseColor("#1A1205") else C.GOLD)
        fltBtn.background = shape(if (on) C.GOLD else Color.parseColor("#E61F1838"), 21, C.GOLD2)
    }

    private fun toggleFloat() {
        if (!GloryService.canOverlay(this)) {
            try {
                Toast.makeText(this, "\"Display over other apps\" চালু করুন", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } catch (_: Throwable) {}
            return
        }
        try { GloryService.ensure(this, GloryService.ACT_FLOAT) } catch (_: Throwable) {}
        ui.postDelayed({ floatLook() }, 500)
    }

    private fun batteryOk(): Boolean = try {
        if (android.os.Build.VERSION.SDK_INT < 23) true
        else (getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isIgnoringBatteryOptimizations(packageName)
    } catch (_: Throwable) { true }

    private fun openUrl(u: String) { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {} }

    override fun onResume() { super.onResume(); try { floatLook() } catch (_: Throwable) {} }

    override fun onBackPressed() { if (web.canGoBack()) web.goBack() else moveTaskToBack(true) }

    /** What the server page (glory.html) may call. */
    inner class Bridge {
        @JavascriptInterface fun init() { Thread { try { Py.init(applicationContext) } catch (_: Throwable) {} }.start() }
        @JavascriptInterface fun configure(a: String, c: Int, cfg: String) { Py.configure(a, c, cfg) }
        @JavascriptInterface fun command(text: String) {
            val t = text.trim()
            if (t.isNotEmpty() && t.all { it.isDigit() } && prefs().getBoolean("bg", false)) try { GloryService.ensure(applicationContext) } catch (_: Throwable) {}
            Py.command(t)
        }
        @JavascriptInterface fun logs(since: Int): String = Py.logs(since)
        @JavascriptInterface fun status(): String = Py.status()
        @JavascriptInterface fun clearAccounts(): String = Py.clearAccounts()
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
        // ---- floating window + background run ----
        @JavascriptInterface fun isFloatOn(): Boolean = GloryService.floatOn
        @JavascriptInterface fun toggleFloat() { runOnUiThread { this@MainActivity.toggleFloat() } }
        @JavascriptInterface fun isBatteryOk(): Boolean = batteryOk()
        @JavascriptInterface fun isBackground(): Boolean = prefs().getBoolean("bg", false)
        @JavascriptInterface fun setBackground(v: Boolean) {
            prefs().edit().putBoolean("bg", v).apply()
            runOnUiThread {
                if (v) {
                    try { GloryService.ensure(this@MainActivity) } catch (_: Throwable) {}
                    if (!batteryOk()) try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) } catch (_: Throwable) {}
                }
            }
        }
    }

    companion object {
        /** Minimal premium skin injected into the server page (the page's own CSS lives on the server). */
        private const val NOCOPY = "(function(){var s=document.createElement('style');s.textContent='*{-webkit-user-select:none!important;user-select:none!important;-webkit-touch-callout:none!important}';document.head.appendChild(s);document.addEventListener('contextmenu',function(e){e.preventDefault()},true);document.addEventListener('copy',function(e){e.preventDefault()},true)})()"
        private const val SKIN = "(function(){var s=document.createElement('style');s.textContent='html,body{background:radial-gradient(120% 80% at 50% 0%,#1B1238 0%,#0B0714 60%)!important;color:#F4EFFF}" +
            "button,.btn{border-radius:14px!important}::selection{background:#8B5CF6}';document.head.appendChild(s)})()"
    }
}
