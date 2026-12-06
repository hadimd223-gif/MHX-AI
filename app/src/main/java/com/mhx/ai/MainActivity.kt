package com.mhx.ai

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
        val perms = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT >= 23) requestPermissions(perms.toTypedArray(), 1)
        web.loadUrl(getString(R.string.server_url))
    }

    private var pendingSetup = false

    inner class Bridge {
        @JavascriptInterface fun startFloat() { runOnUiThread { pendingSetup = true; continueSetup() } }
        @JavascriptInterface fun isReady(): Boolean = AssistService.instance != null && Settings.canDrawOverlays(this@MainActivity)
        // --- floating window (optional, off by default) ---
        @JavascriptInterface fun getBubble(): Boolean = getSharedPreferences("mhx", 0).getBoolean("bubble", false)
        @JavascriptInterface fun setBubble(on: Boolean) { runOnUiThread {
            getSharedPreferences("mhx", 0).edit().putBoolean("bubble", on).apply()
            if (on && !Settings.canDrawOverlays(this@MainActivity)) {
                toast("Allow “Display over other apps” to use the floating window")
                startActivityForResult(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")), REQ_BUBBLE)
            } else if (FloatService.running) sendSvc(if (on) FloatService.ACT_BUBBLE_ON else FloatService.ACT_BUBBLE_OFF)
        } }
        // --- built-in voice (offline TTS), male / female ---
        @JavascriptInterface fun speak(text: String) { runOnUiThread { if (speaker.voiceOn && !speaker.speak(text)) toast("No voice installed for this language (Settings → Text-to-speech)") } }
        @JavascriptInterface fun preview(text: String) { runOnUiThread { speaker.speak(text) } }
        @JavascriptInterface fun stopSpeak() { runOnUiThread { speaker.stop() } }
        @JavascriptInterface fun getVoiceOn(): Boolean = speaker.voiceOn
        @JavascriptInterface fun setVoiceOn(v: Boolean) { runOnUiThread { speaker.voiceOn = v } }
        @JavascriptInterface fun getGender(): String = speaker.gender
        @JavascriptInterface fun setGender(g: String) { runOnUiThread { speaker.gender = if (g == "m") "m" else "f" } }
    }

    private fun accessEnabled(): Boolean {
        if (AssistService.instance != null) return true
        val v = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return v.contains(packageName) && v.contains("AssistService")
    }

    /** Walks through every permission the assistant needs, one at a time, then starts the floating bubble. */
    private fun continueSetup() {
        if (!pendingSetup) return
        if (!Settings.canDrawOverlays(this)) {
            toast("Step 1/3: allow “Display over other apps”")
            startActivityForResult(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")), REQ_OVERLAY); return
        }
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (need.isNotEmpty()) { requestPermissions(need.toTypedArray(), REQ_PERM); return }
        if (!accessEnabled()) {
            android.app.AlertDialog.Builder(this)
                .setTitle("Step 3/3: Turn on MHX AI")
                .setMessage("In the next screen open “MHX AI” (it may be under Installed apps or Downloaded apps) and switch it ON. This lets the assistant open apps, tap buttons and send messages for you.\n\nIf the switch is greyed out: open Settings → Apps → MHX AI → ⋮ menu → “Allow restricted settings”, then try again.")
                .setPositiveButton("Open settings") { _, _ -> startActivityForResult(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), REQ_ACCESS) }
                .setNegativeButton("Skip") { _, _ -> pendingSetup = false; startAssistant() }
                .setOnCancelListener { pendingSetup = false }
                .show()
            return
        }
        pendingSetup = false; startAssistant()
    }

    private fun sendSvc(action: String) {
        val i = Intent(this, FloatService::class.java).setAction(action)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
    }

    /** Starts the background assistant (it keeps running without the app) and leaves the app. */
    private fun startAssistant() {
        saveToken()
        sendSvc(FloatService.ACT_START)
        toast("MHX AI assistant is on — just speak. Use the notification to talk again.")
        moveTaskToBack(true)
    }

    private fun toast(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show()

    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(c, p, r)
        if (c == REQ_PERM) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { pendingSetup = false; toast("Microphone permission is needed for voice commands") }
            else continueSetup()
        }
    }

    override fun onResume() { super.onResume(); if (pendingSetup && Settings.canDrawOverlays(this) && accessEnabled()) continueSetup() }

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
            REQ_OVERLAY -> if (Settings.canDrawOverlays(this)) continueSetup() else { pendingSetup = false; toast("Overlay permission is required for the floating assistant") }
            REQ_BUBBLE -> if (Settings.canDrawOverlays(this) && FloatService.running) sendSvc(FloatService.ACT_BUBBLE_ON)
            REQ_ACCESS -> if (accessEnabled()) continueSetup() else { pendingSetup = false; toast("Accessibility is still off — tap ✦ to try again") }
        }
    }

    override fun onBackPressed() { if (web.canGoBack()) web.goBack() else super.onBackPressed() }

    companion object { const val REQ_FILE = 11; const val REQ_OVERLAY = 12; const val REQ_ACCESS = 13; const val REQ_PERM = 14; const val REQ_BUBBLE = 15 }
}
