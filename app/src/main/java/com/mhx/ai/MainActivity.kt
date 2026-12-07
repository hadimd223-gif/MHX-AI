package com.mhx.ai

import android.Manifest
import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import android.webkit.*
import androidx.core.content.FileProvider
import java.io.File

class MainActivity : Activity() {
    private lateinit var web: WebView
    private var fileCb: ValueCallback<Array<Uri>>? = null
    private var camUri: Uri? = null
    private lateinit var speaker: Speaker

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        speaker = Speaker(this)
        web = WebView(this)
        setContentView(web)
        web.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false; allowFileAccess = false
        }
        web.isHapticFeedbackEnabled = false
        web.overScrollMode = android.view.View.OVER_SCROLL_NEVER
        web.addJavascriptInterface(Bridge(), "MHXAndroid")
        // a link to an .apk (e.g. from the update popup) is downloaded and handed to the installer
        web.setDownloadListener { url, _, _, mime, _ ->
            if (url.contains(".apk") || (mime ?: "").contains("android.package-archive")) { pendingApkUrl = url; startApkUpdate() }
        }
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView?, u: String?) { saveToken() }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(r: PermissionRequest) { runOnUiThread { r.grant(r.resources) } }
            override fun onShowFileChooser(w: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null); fileCb = cb
                return try {
                    if (p.isCaptureEnabled) {
                        val f = File(cacheDir, "cam_${System.currentTimeMillis()}.jpg")
                        camUri = FileProvider.getUriForFile(this@MainActivity, "$packageName.fp", f)
                        startActivityForResult(Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                            .putExtra(MediaStore.EXTRA_OUTPUT, camUri)
                            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION), REQ_FILE)
                    } else { camUri = null; startActivityForResult(p.createIntent(), REQ_FILE) }
                    true
                } catch (e: Exception) { fileCb = null; false }
            }
        }
        val perms = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS)
        if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT in 23..28) perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        if (Build.VERSION.SDK_INT >= 23) requestPermissions(perms.toTypedArray(), 1)
        web.loadUrl(getString(R.string.server_url))
    }

    private var pendingMode = 0          // 1 = MHX voice assistant, 2 = screen share
    private var askedContacts = false
    private var askedBattery = false

    inner class Bridge {
        @JavascriptInterface fun copyText(s: String) {
            runOnUiThread {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("MHX AI", s))
            }
        }
        // saves a file (base64) into the phone's Downloads folder
        @JavascriptInterface fun saveFile(name: String, b64: String, mime: String): Boolean {
            return try {
                val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                val safe = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "file.txt" }
                if (Build.VERSION.SDK_INT >= 29) {
                    val cv = android.content.ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, safe)
                        put(MediaStore.Downloads.MIME_TYPE, mime.ifBlank { "application/octet-stream" })
                        put(MediaStore.Downloads.RELATIVE_PATH, "Download/MHX AI")
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return false
                    contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                } else {
                    val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "MHX AI")
                    dir.mkdirs()
                    File(dir, safe).writeBytes(bytes)
                }
                true
            } catch (e: Exception) { false }
        }
        // The floating assistant is the only assistant mode. The old "wake word" calls are kept as aliases so older pages keep working.
        @JavascriptInterface fun startAssist() { runOnUiThread { pendingMode = 2; continueSetup() } }
        @JavascriptInterface fun stopAssist() { stopScreen() }
        @JavascriptInterface fun isAssistOn(): Boolean = FloatService.screenOn
        @JavascriptInterface fun startScreen() { runOnUiThread { pendingMode = 2; continueSetup() } }
        @JavascriptInterface fun stopScreen() { runOnUiThread { if (FloatService.running) sendSvc(FloatService.ACT_SCREEN_OFF) else getSharedPreferences("mhx", 0).edit().putBoolean("screen_on", false).apply() } }
        @JavascriptInterface fun isScreenOn(): Boolean = FloatService.screenOn
        @JavascriptInterface fun startFloat() { startScreen() }
        @JavascriptInterface fun getLang(): String = getSharedPreferences("mhx", 0).getString("lang", "bn") ?: "bn"
        @JavascriptInterface fun setLang(l: String) { getSharedPreferences("mhx", 0).edit().putString("lang", if (l == "en") "en" else "bn").apply() }
        // --- built-in voice (offline TTS), male / female ---
        @JavascriptInterface fun speak(text: String) { runOnUiThread { if (speaker.voiceOn && !speaker.speak(text)) toast("No voice installed for this language (Settings → Text-to-speech)") } }
        @JavascriptInterface fun preview(text: String) { runOnUiThread { speaker.speak(text) } }
        @JavascriptInterface fun stopSpeak() { runOnUiThread { speaker.stop() } }
        @JavascriptInterface fun getVoiceOn(): Boolean = speaker.voiceOn
        @JavascriptInterface fun setVoiceOn(v: Boolean) { runOnUiThread { speaker.voiceOn = v } }
        @JavascriptInterface fun getGender(): String = speaker.gender
        @JavascriptInterface fun setGender(g: String) { runOnUiThread { speaker.gender = if (g == "m") "m" else "f" } }
        // --- natural voice for the WHOLE answer (🔊 button under every AI reply, automatic replies) with the saved thickness ---
        @JavascriptInterface fun speakFull(text: String) { runOnUiThread { speaker.speakAll(text) } }
        // --- streaming speech: speaks each sentence the instant it is finished, instead of waiting for the whole reply ---
        @JavascriptInterface fun speakStreamStart() { runOnUiThread { speaker.streamStart { jsCall("window.onStreamSpeechDone&&onStreamSpeechDone()") } } }
        @JavascriptInterface fun speakStreamFeed(text: String) { runOnUiThread { speaker.streamFeed(text) } }
        @JavascriptInterface fun speakStreamEnd() { runOnUiThread { speaker.streamEnd() } }
        @JavascriptInterface fun previewVoice(text: String, g: String, pitch: Double) { runOnUiThread { speaker.speakAll(text, if (g == "m") "m" else "f", pitch.toFloat()) } }
        @JavascriptInterface fun isSpeaking(): Boolean = speaker.speaking
        @JavascriptInterface fun getPitchM(): Double = speaker.pitchM.toDouble()
        @JavascriptInterface fun getPitchF(): Double = speaker.pitchF.toDouble()
        // --- in-app update: version + download + install the APK uploaded from the admin panel ---
        // --- hardware id of this phone: captured at login, lets the account log in again by itself after the app was deleted and re-installed ---
        @JavascriptInterface fun getDeviceId(): String {
            val aid = try { Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) } catch (_: Exception) { null }
            if (!aid.isNullOrBlank() && aid != "9774d56d682e549c") return "and:" + aid
            val sp = getSharedPreferences("mhx", 0)
            var r = sp.getString("dev_fallback", null)
            if (r == null) { r = java.util.UUID.randomUUID().toString().replace("-", ""); sp.edit().putString("dev_fallback", r).apply() }
            return "gen:" + r
        }
        @JavascriptInterface fun getAppVersion(): String = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "0" } catch (_: Exception) { "0" }
        @JavascriptInterface fun installApk(url: String) { runOnUiThread { pendingApkUrl = url; startApkUpdate() } }
        @JavascriptInterface fun setPitches(m: Double, f: Double) { speaker.pitchM = m.toFloat(); speaker.pitchF = f.toFloat() }
    }

    private fun accessEnabled(): Boolean {
        if (AssistService.instance != null) return true
        val v = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return v.contains(packageName) && v.contains("AssistService")
    }

    /** Walks through every permission one at a time, then starts the chosen feature. */
    private fun continueSetup() {
        if (pendingMode == 0) return
        if (!Settings.canDrawOverlays(this)) {
            toast("Step 1: allow “Display over other apps”")
            startActivityForResult(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")), REQ_OVERLAY); return
        }
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (!askedContacts && checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) { askedContacts = true; need.add(Manifest.permission.READ_CONTACTS) }
        if (need.isNotEmpty()) { requestPermissions(need.toTypedArray(), REQ_PERM); return }
        if (!accessEnabled()) {
            android.app.AlertDialog.Builder(this)
                .setTitle("Turn on MHX AI")
                .setMessage("In the next screen open “MHX AI” (it may be under Installed apps or Downloaded apps) and switch it ON. This lets the assistant open apps, tap buttons, send messages and see your screen.\n\nIf the switch is greyed out: open Settings → Apps → MHX AI → ⋮ menu → “Allow restricted settings”, then try again.")
                .setPositiveButton("Open settings") { _, _ -> startActivityForResult(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), REQ_ACCESS) }
                .setNegativeButton("Cancel") { _, _ -> pendingMode = 0 }
                .setOnCancelListener { pendingMode = 0 }
                .show()
            return
        }
        if (!askedBattery && Build.VERSION.SDK_INT >= 23) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                askedBattery = true
                try { startActivityForResult(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")), REQ_BATT); return } catch (_: Exception) {}
            }
        }
        val m = pendingMode; pendingMode = 0
        startMode(m)
    }

    private fun sendSvc(action: String) {
        val i = Intent(this, FloatService::class.java).setAction(action)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
    }

    private fun startMode(m: Int) {
        saveToken()
        sendSvc(FloatService.ACT_SCREEN_ON)
        toast("✦ ফ্লোটিং সহকারী চালু — ভাসমান বলটি চাপুন ও বলুন")
        moveTaskToBack(true)
    }


    // ---------- app update (download APK -> system installer) ----------
    private var pendingApkUrl: String? = null
    private var updating = false

    private fun jsCall(code: String) = runOnUiThread { web.evaluateJavascript(code, null) }

    private fun startApkUpdate() {
        val url = pendingApkUrl ?: return
        if (updating) return
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            toast("“এই উৎস থেকে অ্যাপ ইনস্টল” অনুমতি দিন, তারপর ফিরে এসে আবার ‘আপডেট নাও’ চাপুন")
            jsCall("window.onApkDone&&onApkDone(false,'')")
            try { startActivityForResult(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")), REQ_INSTALL) } catch (_: Exception) {}
            return
        }
        updating = true
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val dir = getExternalFilesDir(null) ?: filesDir
        val f = File(dir, "update.apk"); if (f.exists()) f.delete()
        val id = try {
            dm.enqueue(DownloadManager.Request(Uri.parse(url)).setTitle("MHX AI আপডেট")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationUri(Uri.fromFile(f)))
        } catch (e: Exception) { updating = false; jsCall("onApkDone(false,'ডাউনলোড শুরু করা যায়নি')"); return }
        Thread {
            var last = -1
            while (true) {
                val c = dm.query(DownloadManager.Query().setFilterById(id))
                if (c == null || !c.moveToFirst()) { c?.close(); updating = false; jsCall("onApkDone(false,'ডাউনলোড বাতিল হয়েছে')"); return@Thread }
                val st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val got = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val tot = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                c.close()
                if (st == DownloadManager.STATUS_SUCCESSFUL) {
                    updating = false; jsCall("onApkProgress(100)")
                    runOnUiThread { installFile(f) }; return@Thread
                }
                if (st == DownloadManager.STATUS_FAILED) { updating = false; jsCall("onApkDone(false,'ডাউনলোড ব্যর্থ — ইন্টারনেট দেখে আবার চেষ্টা করুন')"); return@Thread }
                val p = if (tot > 0) (got * 100 / tot).toInt() else 0
                if (p != last) { last = p; jsCall("onApkProgress($p)") }
                try { Thread.sleep(400) } catch (_: Exception) {}
            }
        }.start()
    }

    private fun installFile(f: File) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fp", f)
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            jsCall("onApkDone(true,'')")
        } catch (e: Exception) { jsCall("onApkDone(false,'ইনস্টলার খোলা যায়নি')") }
    }

    private fun toast(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show()

    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(c, p, r)
        if (c == REQ_PERM) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { pendingMode = 0; toast("Microphone permission is needed for voice commands") }
            else continueSetup()
        }
    }

    override fun onResume() { super.onResume(); if (pendingMode != 0 && Settings.canDrawOverlays(this) && accessEnabled()) continueSetup() }

    private fun saveToken() {
        web.evaluateJavascript("localStorage.getItem('mhxT')") { v ->
            val t = v?.trim('"')
            if (!t.isNullOrEmpty() && t != "null") getSharedPreferences("mhx", 0).edit().putString("t", t).apply()
        }
    }

    override fun onDestroy() { speaker.shutdown(); super.onDestroy() }

    override fun onPause() { saveToken(); super.onPause() }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        when (req) {
            REQ_FILE -> {
                val r: Array<Uri>? = if (res == RESULT_OK) {
                    if (data?.data != null || data?.clipData != null) WebChromeClient.FileChooserParams.parseResult(res, data)
                    else camUri?.let { arrayOf(it) }
                } else null
                fileCb?.onReceiveValue(r); fileCb = null
            }
            REQ_OVERLAY -> if (Settings.canDrawOverlays(this)) continueSetup() else { pendingMode = 0; toast("Overlay permission is required") }
            REQ_BATT -> continueSetup()
            REQ_INSTALL -> if (Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()) startApkUpdate()
            REQ_ACCESS -> if (accessEnabled()) continueSetup() else { pendingMode = 0; toast("Accessibility is still off — tap the button again to retry") }
        }
    }

    override fun onBackPressed() { if (web.canGoBack()) web.goBack() else super.onBackPressed() }

    companion object { const val REQ_FILE = 11; const val REQ_OVERLAY = 12; const val REQ_ACCESS = 13; const val REQ_PERM = 14; const val REQ_BATT = 16; const val REQ_INSTALL = 17 }
}
