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

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Py.init(this)
        web = WebView(this)
        setContentView(web)
        web.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; allowFileAccess = false }
        web.setBackgroundColor(0xFF070A12.toInt())
        web.overScrollMode = android.view.View.OVER_SCROLL_NEVER
        web.webViewClient = WebViewClient()
        web.webChromeClient = WebChromeClient()
        web.addJavascriptInterface(Bridge(), "MHXGlory")      // the console page
        web.addJavascriptInterface(Bridge(), "MHXAndroid")    // same helpers the shortener pages already use (copy, device id)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        web.loadUrl(getString(R.string.server_url))
        checkUpdate()
    }

    /** Old/blocked version: bots are stopped and the page is hidden behind the non-cancelable update dialog. */
    private fun checkUpdate() {
        Update.check(this, getString(R.string.server_url)) {
            try { Py.command("stop") } catch (_: Throwable) {}
            try { GloryService.ensure(this, GloryService.ACT_FLOAT_OFF) } catch (_: Throwable) {}
            try { web.visibility = android.view.View.INVISIBLE } catch (_: Throwable) {}
        }
    }

    private fun prefs() = getSharedPreferences("glory", 0)

    inner class Bridge {
        @JavascriptInterface fun setToken(t: String) {
            Py.init(this@MainActivity); Py.setToken(t)
            if (t.isNotEmpty()) runOnUiThread { try { GloryService.ensure(this@MainActivity, GloryService.ACT_LINK) } catch (_: Throwable) {}; askBattery() }
        }
        @JavascriptInterface fun isLinkOn(): Boolean = Tunnel.connected

        @JavascriptInterface fun isFloatOn(): Boolean = GloryService.floatOn
        @JavascriptInterface fun toggleFloat() = runOnUiThread {
            if (!GloryService.canOverlay(this@MainActivity)) {
                Toast.makeText(this@MainActivity, "Display over other apps → MHX GLORY BOT চালু করুন", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else GloryService.ensure(this@MainActivity, GloryService.ACT_FLOAT)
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

    /** The phone link must not be put to sleep by Android: ask once for "no battery restriction". */
    private fun askBattery() {
        try {
            if (Build.VERSION.SDK_INT < 23 || (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)) return
            if (prefs().getBoolean("asked_bat", false)) return
            prefs().edit().putBoolean("asked_bat", true).apply()
            Toast.makeText(this, "ব্যাকগ্রাউন্ডে চালাতে 'Allow' চাপুন", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (_: Throwable) {}
    }

    override fun onPause() { GloryService.visible = false; super.onPause() }

    override fun onResume() {
        super.onResume(); GloryService.visible = true
        try { if (!(prefs().getString("tok", "") ?: "").isEmpty()) GloryService.ensure(this, GloryService.ACT_LINK) } catch (_: Throwable) {}
        try { checkUpdate() } catch (_: Throwable) {}
    }

    override fun onBackPressed() { if (web.canGoBack()) web.goBack() else moveTaskToBack(true) }
}
