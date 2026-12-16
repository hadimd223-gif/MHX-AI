package com.mhx.voice

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.webkit.WebViewAssetLoader
import org.json.JSONArray
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val BG = Color.parseColor("#05070D")
    private val HOST = "https://appassets.androidplatform.net"
    private val RC_AUDIO = 101; private val RC_IMAGE = 102; private val RC_EXPORT = 103; private val RC_IMPORT = 104; private val RC_SHIZ = 106

    private lateinit var web: WebView
    private lateinit var root: FrameLayout
    private var swrap: FrameLayout? = null
    private var sweb: WebView? = null
    private val pend = HashMap<Int, Int>()
    private val pool = Executors.newCachedThreadPool()
    private val ui = Handler(Looper.getMainLooper())
    private fun prefs() = getSharedPreferences("voice", 0)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private val engineListener: (String) -> Unit = { id ->
        runOnUiThread { js("window.__playing&&window.__playing(${JSONObject.quote(id)})") }
    }
    private val permListener = Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { js("window.__resume&&window.__resume()") } }

    private fun js(code: String) { try { web.evaluateJavascript(code, null) } catch (_: Throwable) {} }
    private fun respond(id: Int, j: Any) { val s = JSONObject.quote(j.toString()); runOnUiThread { js("window.__r($id,$s)") } }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = BG; window.navigationBarColor = BG
        try {
            val need = ArrayList<String>()
            if (Build.VERSION.SDK_INT >= 33) need.add("android.permission.POST_NOTIFICATIONS")
            if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission("android.permission.RECORD_AUDIO") != android.content.pm.PackageManager.PERMISSION_GRANTED) need.add("android.permission.RECORD_AUDIO")
            if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 11)
        } catch (_: Throwable) {}
        root = FrameLayout(this).apply { setBackgroundColor(BG) }
        setContentView(root)
        web = WebView(this)
        root.addView(web, FrameLayout.LayoutParams(-1, -1))
        web.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; allowFileAccess = false; allowContentAccess = false }
        web.setBackgroundColor(BG)
        web.overScrollMode = View.OVER_SCROLL_NEVER
        val lb = WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
        try { lb.addPathHandler("/files/", WebViewAssetLoader.InternalStoragePathHandler(this, filesDir)) } catch (_: Throwable) {}
        try { lb.addPathHandler("/cache/", WebViewAssetLoader.InternalStoragePathHandler(this, cacheDir)) } catch (_: Throwable) {}
        val loader = lb.build()
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? = loader.shouldInterceptRequest(r.url)
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean = true
        }
        web.webChromeClient = WebChromeClient()
        web.addJavascriptInterface(Bridge(), "MHX")
        web.loadUrl("$HOST/assets/index.html")
        Engine.applyVolume(prefs().getInt("vol", 100) / 100f)
        Engine.listeners.add(engineListener)
        try { Shizuku.addRequestPermissionResultListener(permListener) } catch (_: Throwable) {}
        try { Update.check(this, getString(R.string.server_url)) { web.visibility = View.INVISIBLE } } catch (_: Throwable) {}
    }

    override fun onResume() {
        super.onResume(); js("window.__resume&&window.__resume()")
        if (claiming) { ui.removeCallbacks(claimTick); ui.post(claimTick) }     // back from Chrome: ask for the key at once
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        val k = try { i.data?.takeIf { it.scheme == "mhxvoice" }?.getQueryParameter("k") } catch (_: Throwable) { null }
        if (!k.isNullOrBlank()) deliverKey(k)
    }

    // ------------------------------------------------ Get Key: shortener opens in Chrome, the key comes back by itself
    private var claiming = false
    private var claimUntil = 0L
    private val claimTick = object : Runnable {
        override fun run() {
            if (!claiming) return
            if (System.currentTimeMillis() > claimUntil) { claiming = false; return }
            pool.execute { checkClaim() }
            ui.postDelayed(this, 2500)
        }
    }

    private fun deliverKey(key: String) {
        claiming = false; ui.removeCallbacks(claimTick)
        runOnUiThread { js("window.__gotKey&&window.__gotKey(${JSONObject.quote(key.trim().uppercase())})") }
    }

    private fun checkClaim() {
        if (!claiming) return
        val r = Net.post(this, "/api/short/claim", JSONObject().put("kind", "voice").put("cid", "a:" + deviceId()).toString())
        if (r.first != 200) return
        val key = try { JSONObject(r.second).optString("key") } catch (_: Throwable) { "" }
        if (key.isNotBlank()) deliverKey(key)
    }

    override fun onDestroy() {
        Engine.listeners.remove(engineListener)
        try { Shizuku.removeRequestPermissionResultListener(permListener) } catch (_: Throwable) {}
        super.onDestroy()
    }

    override fun onBackPressed() {
        if (swrap != null) { closeShortener(); return }
        web.evaluateJavascript("(window.__back&&window.__back())?'1':'0'") { r -> if (r == null || !r.contains("1")) moveTaskToBack(true) }
    }

    private fun deviceId(): String {
        val aid = try { Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) } catch (_: Exception) { null }
        return if (!aid.isNullOrBlank()) "and:$aid" else "gen:" + (prefs().getString("dev", null) ?: java.util.UUID.randomUUID().toString().replace("-", "").also { prefs().edit().putString("dev", it).apply() })
    }
    private fun copy(s: String) { runOnUiThread { (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("MHX VOICE", s)) } }
    private fun ver(): String = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (_: Exception) { "" }

    // ------------------------------------------------ shortener (stays inside the app, nothing can be copied)
    private val serverHost: String by lazy { Uri.parse(getString(R.string.server_url)).host ?: "" }
    private fun isExternal(u: String?): Boolean { val h = try { Uri.parse(u ?: "").host } catch (_: Exception) { null }; return !h.isNullOrEmpty() && h != serverHost }
    private fun lockdown(on: Boolean) {
        sweb?.setOnLongClickListener { on }; sweb?.isLongClickable = !on
        try { if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) } catch (_: Exception) {}
    }
    private val NOCOPY = "(function(){var s=document.createElement('style');s.textContent='*{-webkit-user-select:none!important;user-select:none!important;-webkit-touch-callout:none!important}';document.head.appendChild(s)})()"

    /** Opens the key page in Chrome (Custom Tab): no share button, no page title, address bar slides away on scroll.
     *  The page gets this phone's id; when the shortener is finished the key is sent back (deep link) or fetched by claimTick. */
    private fun openShortener() {
        val url = Net.base(this) + "/voicekey?c=" + Uri.encode(deviceId())
        claiming = true; claimUntil = System.currentTimeMillis() + 30 * 60 * 1000L
        ui.removeCallbacks(claimTick); ui.postDelayed(claimTick, 4000)
        try {
            val tab = CustomTabsIntent.Builder()
                .setShowTitle(false)
                .setUrlBarHidingEnabled(true)
                .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
                .setInstantAppsEnabled(false)
                .setDefaultColorSchemeParams(CustomTabColorSchemeParams.Builder().setToolbarColor(BG).build())
                .build()
            try { packageManager.getPackageInfo("com.android.chrome", 0); tab.intent.setPackage("com.android.chrome") } catch (_: Throwable) {}
            tab.launchUrl(this, Uri.parse(url))
        } catch (_: Throwable) {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Throwable) {}
        }
    }

    private fun closeShortener() {
        val w = swrap ?: return
        try { sweb?.stopLoading(); sweb?.destroy() } catch (_: Throwable) {}
        root.removeView(w); swrap = null; sweb = null
        try { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) } catch (_: Exception) {}
    }

    inner class ShortBridge {
        @JavascriptInterface fun getDeviceId(): String = deviceId()
        @JavascriptInterface fun copyText(s: String) = copy(s)
        @JavascriptInterface fun closeShortener() { runOnUiThread { this@MainActivity.closeShortener() } }
        @JavascriptInterface fun keyReady(key: String) {
            runOnUiThread { this@MainActivity.closeShortener(); js("window.__gotKey&&window.__gotKey(${JSONObject.quote(key)})") }
        }
    }

    // ------------------------------------------------ bridge for index.html
    inner class Bridge {
        @JavascriptInterface fun deviceId(): String = this@MainActivity.deviceId()
        @JavascriptInterface fun deviceInfo(): String = JSONObject().put("model", (Build.MANUFACTURER + " " + Build.MODEL).trim()).put("android", Build.VERSION.RELEASE ?: "").put("app", ver()).toString()
        @JavascriptInterface fun version(): String = ver()
        @JavascriptInterface fun copy(s: String) = this@MainActivity.copy(s)
        @JavascriptInterface fun clip(): String = try { (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty() } catch (_: Exception) { "" }
        @JavascriptInterface fun toast(s: String) { runOnUiThread { Toast.makeText(this@MainActivity, s, Toast.LENGTH_SHORT).show() } }
        @JavascriptInterface fun rpc(id: Int, op: String, arg: String) {
            pool.execute {
                try { handle(id, op, JSONObject(if (arg.isEmpty()) "{}" else arg)) }
                catch (e: Throwable) { respond(id, JSONObject().put("error", e.message ?: "error")) }
            }
        }
    }

    private fun picker(rc: Int, id: Int, intent: Intent) { pend[rc] = id; try { startActivityForResult(intent, rc) } catch (e: Throwable) { pend.remove(rc); respond(id, JSONObject().put("error", "no file picker")) } }

    private fun privStatus(): JSONObject = JSONObject()
        .put("shizukuInstalled", Priv.shizukuInstalled(this)).put("shizukuRunning", Priv.shizukuRunning()).put("shizukuGranted", Priv.shizukuGranted())
        .put("root", Priv.rootCached())
        .put("mode", prefs().getString("cfg_mode", "auto")).put("prep", Inject.cfg(this, "prep", Inject.DEF_PREP)).put("play", Inject.cfg(this, "play", Inject.DEF_PLAY))
        .put("stop", Inject.cfg(this, "stop", Inject.DEF_STOP)).put("fmt", Inject.cfg(this, "fmt", Inject.DEF_FMT)).put("mutemic", Inject.micMuteEnabled(this))
        .put("selinux", Inject.seEnabled(this)).put("callmode", Inject.callModeEnabled(this)).put("fallback", Inject.fallbackEnabled(this))
        .put("micPerm", Build.VERSION.SDK_INT < 23 || checkSelfPermission("android.permission.RECORD_AUDIO") == android.content.pm.PackageManager.PERMISSION_GRANTED)

    private fun handle(id: Int, op: String, a: JSONObject) {
        val p = prefs()
        when (op) {
            "state" -> respond(id, JSONObject().put("key", p.getString("key", "")).put("token", p.getString("token", "")).put("until", p.getLong("until", 0L))
                .put("skew", p.getLong("skew", 0L)).put("lang", p.getString("lang", "bn")).put("vol", p.getInt("vol", 100)).put("overlay", OverlayService.running).put("ver", ver()))
            "saveSession" -> {
                p.edit().putString("key", a.optString("key")).putString("token", a.optString("token")).putLong("until", a.optLong("until"))
                    .putLong("skew", a.optLong("skew")).apply()
                respond(id, JSONObject().put("ok", true))
            }
            "clearSession" -> {
                p.edit().remove("token").remove("key").remove("until").apply()
                runOnUiThread { OverlayService.stop(this); Engine.stopAll(this) }
                respond(id, JSONObject().put("ok", true))
            }
            "setPref" -> { p.edit().putString(a.optString("k"), a.optString("v")).apply(); if (a.optString("k") == "vol") { val v = a.optString("v").toIntOrNull() ?: 100; p.edit().putInt("vol", v).apply(); Engine.applyVolume(v / 100f) }; respond(id, JSONObject().put("ok", true)) }
            "http" -> {
                val r = Net.post(this, a.optString("path"), a.opt("body")?.toString() ?: "{}", if (a.optBoolean("auth")) p.getString("token", "").orEmpty() else "")
                respond(id, JSONObject().put("code", r.first).put("body", r.second))
            }
            "httpGet" -> { val r = Net.get(this, a.optString("path")); respond(id, JSONObject().put("code", r.first).put("body", r.second)) }
            "voices" -> {
                val arr = JSONArray()
                for (v in VoiceStore.list(this)) arr.put(JSONObject().put("id", v.id).put("name", v.name).put("ms", v.ms)
                    .put("img", if (v.img) "/files/voices/${v.id}.jpg?t=${VoiceStore.img(this, v.id).lastModified()}" else ""))
                respond(id, arr)
            }
            "pickAudio" -> runOnUiThread {
                picker(RC_AUDIO, id, Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "video/*")).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true))
            }
            "pickImage" -> runOnUiThread { picker(RC_IMAGE, id, Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")) }
            "saveVoice" -> {
                val vid = a.optString("id"); val l = VoiceStore.list(this); val v = l.find { it.id == vid }
                if (v != null) {
                    val nm = a.optString("name").trim().take(40); if (nm.isNotEmpty()) v.name = nm
                    val f = VoiceStore.img(this, vid)
                    if (a.optBoolean("clear")) f.delete()
                    if (a.optBoolean("tmp")) { val t = File(cacheDir, "edit_tmp.jpg"); if (t.exists()) { t.copyTo(f, true); t.delete() } }
                    VoiceStore.save(this, l)
                }
                OverlayService.refresh(this)
                respond(id, JSONObject().put("ok", v != null))
            }
            "delVoice" -> { val vid = a.optString("id"); runOnUiThread { Engine.stopAll(this) }; VoiceStore.delete(this, vid); OverlayService.refresh(this); respond(id, JSONObject().put("ok", true)) }
            "play" -> {
                val v = VoiceStore.list(this).find { it.id == a.optString("id") }
                if (v != null) runOnUiThread { Engine.toggle(this, v, false, true) }
                respond(id, JSONObject().put("ok", v != null))
            }
            "stop" -> { runOnUiThread { Engine.stopAll(this) }; respond(id, JSONObject().put("ok", true)) }
            "maxVol" -> {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0)
                p.edit().putInt("vol", 100).apply(); Engine.applyVolume(1f)
                respond(id, JSONObject().put("ok", true))
            }
            "export" -> runOnUiThread {
                val nm = "MHX_VOICE_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date()) + ".zip"
                picker(RC_EXPORT, id, Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip").putExtra(Intent.EXTRA_TITLE, nm))
            }
            "import" -> runOnUiThread {
                picker(RC_IMPORT, id, Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")))
            }
            "overlay" -> runOnUiThread {
                val until = p.getLong("until", 0L) * 1000L + p.getLong("skew", 0L)
                if (OverlayService.running) { OverlayService.stop(this); respond(id, JSONObject().put("running", false)) }
                else if (p.getString("token", "").orEmpty().isEmpty() || until < System.currentTimeMillis()) respond(id, JSONObject().put("running", false).put("need", "login"))
                else if (!OverlayService.canDraw(this)) {
                    try { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) } catch (_: Throwable) {}
                    respond(id, JSONObject().put("running", false).put("need", "overlay"))
                } else {
                    try { OverlayService.start(this) } catch (_: Throwable) {}
                    ui.postDelayed({ respond(id, JSONObject().put("running", OverlayService.running)) }, 500)
                }
            }
            "overlayState" -> respond(id, JSONObject().put("running", OverlayService.running))
            "priv" -> respond(id, privStatus())
            "privRoot" -> { Priv.rootOk(true); respond(id, privStatus()) }
            "privReq" -> { Priv.requestShizuku(RC_SHIZ); respond(id, privStatus()) }
            "openShizuku" -> runOnUiThread {
                val i = packageManager.getLaunchIntentForPackage(Priv.SHIZUKU_PKG)
                try { if (i != null) startActivity(i) else startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))) } catch (_: Throwable) {}
                respond(id, JSONObject().put("ok", true))
            }
            "privSet" -> {
                val e = p.edit()
                for (k in arrayOf("mode", "prep", "play", "stop", "fmt")) if (a.has(k)) e.putString("cfg_$k", a.optString(k).trim())
                if (a.has("mutemic")) e.putBoolean("cfg_mutemic", a.optBoolean("mutemic"))
                for (k in arrayOf("selinux", "callmode", "fallback")) if (a.has(k)) e.putBoolean("cfg_$k", a.optBoolean(k))
                e.apply(); respond(id, privStatus())
            }
            "privDiag" -> { val r = Inject.diagnose(this); respond(id, JSONObject().put("text", r)) }
            "micPerm" -> runOnUiThread {
                try { if (Build.VERSION.SDK_INT >= 23) requestPermissions(arrayOf("android.permission.RECORD_AUDIO"), 12) } catch (_: Throwable) {}
                respond(id, JSONObject().put("ok", true))
            }
            "battery" -> runOnUiThread {
                try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) } catch (_: Throwable) {}
                respond(id, JSONObject().put("ok", true))
            }
            "privReset" -> { Inject.resetCfg(this); respond(id, privStatus()) }
            "privTest" -> {
                val r = Inject.connect(this)
                respond(id, JSONObject().put("ok", r.startsWith("OK:")).put("mode", Inject.mode).put("info", Inject.info).put("status", privStatus()))
            }
            "open" -> runOnUiThread { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(a.optString("url"))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Throwable) {}; respond(id, JSONObject().put("ok", true)) }
            "shortener" -> runOnUiThread { openShortener(); respond(id, JSONObject().put("ok", true)) }
            else -> respond(id, JSONObject().put("error", "unknown op"))
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(rc: Int, res: Int, data: Intent?) {
        super.onActivityResult(rc, res, data)
        val id = pend.remove(rc) ?: return
        if (res != RESULT_OK || data == null) { respond(id, JSONObject().put("cancel", true)); return }
        pool.execute {
            try {
                when (rc) {
                    RC_AUDIO -> {
                        val uris = ArrayList<Uri>()
                        val cd = data.clipData
                        if (cd != null) for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri) else data.data?.let { uris.add(it) }
                        var ok = 0; var bad = 0
                        for (u in uris) { try { VoiceStore.importMedia(this, u); ok++ } catch (_: Throwable) { bad++ } }
                        OverlayService.refresh(this)
                        respond(id, JSONObject().put("added", ok).put("failed", bad))
                    }
                    RC_IMAGE -> {
                        val t = File(cacheDir, "edit_tmp.jpg")
                        val ok = data.data?.let { VoiceStore.compressImage(this, it, t) } ?: false
                        respond(id, JSONObject().put("ok", ok).put("url", "/cache/edit_tmp.jpg?t=" + System.currentTimeMillis()))
                    }
                    RC_EXPORT -> {
                        val n = contentResolver.openOutputStream(data.data!!)!!.use { VoiceStore.export(this, it) }
                        respond(id, JSONObject().put("ok", true).put("count", n))
                    }
                    RC_IMPORT -> {
                        val n = contentResolver.openInputStream(data.data!!)!!.use { VoiceStore.importZip(this, it) }
                        OverlayService.refresh(this)
                        respond(id, JSONObject().put("ok", n > 0).put("count", n))
                    }
                }
            } catch (e: Throwable) { respond(id, JSONObject().put("error", e.message ?: "failed")) }
        }
    }
}
