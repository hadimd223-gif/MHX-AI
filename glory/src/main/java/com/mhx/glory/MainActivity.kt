package com.mhx.glory

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var web: WebView
    private var offline = false
    private var retryMs = 1000L
    private val reload = Runnable { offline = false; web.loadUrl(getString(R.string.server_url)) }

    /** The page lives on the server: show a waiting screen and retry (1s, 2s, 4s, 8s max) instead of a dead error page. */
    private fun retryLater() {
        offline = true
        web.removeCallbacks(reload)
        web.loadDataWithBaseURL(null, "<body style='background:#070a12;color:#ffc857;font:16px sans-serif;text-align:center;padding-top:45vh'>সার্ভারে কানেক্ট হচ্ছে…</body>", "text/html", "utf-8", null)
        web.postDelayed(reload, retryMs)
        retryMs = (retryMs * 2).coerceAtMost(8000L)
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        web = WebView(this)
        setContentView(web)
        web.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; allowFileAccess = false }
        web.setBackgroundColor(0xFF070A12.toInt())
        web.overScrollMode = android.view.View.OVER_SCROLL_NEVER
        web.webViewClient = object : WebViewClient() {
            override fun onReceivedError(view: WebView, request: android.webkit.WebResourceRequest, error: android.webkit.WebResourceError) {
                if (request.isForMainFrame) retryLater()
            }
            override fun onPageFinished(view: WebView, url: String) {
                if (url.startsWith("http") && !offline) retryMs = 1000L
            }
        }
        web.webChromeClient = WebChromeClient()
        web.addJavascriptInterface(Bridge(), "MHXGlory")      // the console page
        web.addJavascriptInterface(Bridge(), "MHXAndroid")    // same helpers the shortener pages already use (copy, device id)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        Py.init(this)                       // boots in the background while the page loads
        web.loadUrl(getString(R.string.server_url))
    }                                       // update check runs in onResume (it used to run twice)

    /** Old/blocked version: bots are stopped and the page is hidden behind the non-cancelable update dialog. */
    private fun checkUpdate() {
        Update.check(this, getString(R.string.server_url)) {
            try { Py.command("stop") } catch (_: Throwable) {}
            try { GloryService.ensure(this, GloryService.ACT_FLOAT_OFF) } catch (_: Throwable) {}
            try { web.visibility = android.view.View.INVISIBLE } catch (_: Throwable) {}
        }
    }

    private fun prefs() = getSharedPreferences("glory", 0)
    private fun bgOn() = prefs().getBoolean("bg", true)

    inner class Bridge {
        @JavascriptInterface fun init() { Py.init(this@MainActivity) }
        @JavascriptInterface fun configure(accountsJson: String, count: Int, cfg: String) { Py.configure(accountsJson, count, cfg) }
        @JavascriptInterface fun command(text: String) { GloryService.ensure(this@MainActivity); if (text.trim().all { it.isDigit() }) runOnUiThread { needBattery() }; Py.command(text) }
        @JavascriptInterface fun start() { GloryService.ensure(this@MainActivity); runOnUiThread { needBattery() }; Py.start() }
        @JavascriptInterface fun clearAccounts(): String = Py.clearAccounts()
        @JavascriptInterface fun openUrl(u: String) = runOnUiThread {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
        }
        @JavascriptInterface fun isBatteryOk(): Boolean = batteryOk()
        @JavascriptInterface fun logs(since: Int): String = Py.logs(since)
        @JavascriptInterface fun status(): String = Py.status()

        @JavascriptInterface fun isFloatOn(): Boolean = GloryService.floatOn
        @JavascriptInterface fun toggleFloat() = runOnUiThread {
            if (!GloryService.canOverlay(this@MainActivity)) {
                Toast.makeText(this@MainActivity, "Display over other apps → MHX GLORY BOT চালু করুন", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else GloryService.ensure(this@MainActivity, GloryService.ACT_FLOAT)
        }

        @JavascriptInterface fun isBackground(): Boolean = bgOn()
        @JavascriptInterface fun setBackground(v: Boolean) = runOnUiThread {
            prefs().edit().putBoolean("bg", v).apply()
            if (v) askBattery()
        }

        @JavascriptInterface fun copyText(s: String) = runOnUiThread {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("MHX GLORY", s))
        }
        // the key copied on the shortener page is pasted into the Key box automatically
        @JavascriptInterface fun getClipboard(): String = try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
        } catch (_: Exception) { "" }
        /** Phone model / Android version / app version: shown to the admin next to the hardware id. */
        @JavascriptInterface fun getDeviceInfo(): String = try {
            val v = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { "" }
            org.json.JSONObject().put("model", (Build.MANUFACTURER + " " + Build.MODEL).trim())
                .put("android", Build.VERSION.RELEASE ?: "").put("app", v ?: "").toString()
        } catch (_: Exception) { "{}" }
        @JavascriptInterface fun getDeviceId(): String {
            val aid = try { Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) } catch (_: Exception) { null }
            return if (!aid.isNullOrBlank()) "and:$aid" else "gen:" + prefs().getString("dev", null).let { it ?: java.util.UUID.randomUUID().toString().replace("-", "").also { v -> prefs().edit().putString("dev", v).apply() } }
        }
    }

    private fun batteryOk(): Boolean {
        if (Build.VERSION.SDK_INT < 23) return true
        return (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
    }

    /** Background running: Android sleeps ("Doze") apps that are not exempt from battery optimisation, which also cuts the network. */
    private fun askBattery() {
        if (batteryOk()) return
        try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) }
        catch (_: Exception) { try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) {} }
    }

    /** Asked at every start until the user allows it (only when "Background" is ON). */
    private fun needBattery() {
        if (bgOn() && !batteryOk()) {
            Toast.makeText(this, "ব্যাকগ্রাউন্ডে চালাতে 'Allow' চাপুন (Battery: Unrestricted)", Toast.LENGTH_LONG).show()
            askBattery()
        }
    }

    override fun onResume() { super.onResume(); web.onResume(); try { checkUpdate() } catch (_: Throwable) {} }
    override fun onPause() { web.onPause(); super.onPause() }      // no animation work while hidden

    override fun onBackPressed() { if (web.canGoBack()) web.goBack() else moveTaskToBack(true) }

    override fun onDestroy() {
        // "Background: OFF" -> closing the app stops the bots; "ON" -> the foreground service keeps them running
        if (isFinishing && !bgOn() && GloryService.running) { Py.command("stop"); GloryService.ensure(this, GloryService.ACT_FLOAT_OFF) }
        web.removeCallbacks(reload)
        super.onDestroy()
    }
}
