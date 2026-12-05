package com.mhx.ai

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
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

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        web = WebView(this)
        setContentView(web)
        web.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false; allowFileAccess = false
        }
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

    inner class Bridge {
        @JavascriptInterface fun startFloat() { runOnUiThread { beginFloat() } }
    }

    private fun beginFloat() {
        if (!Settings.canDrawOverlays(this)) {
            startActivityForResult(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")), REQ_OVERLAY)
        } else askCapture()
    }

    private fun askCapture() {
        val m = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(m.createScreenCaptureIntent(), REQ_CAPTURE)
    }

    private fun saveToken() {
        web.evaluateJavascript("localStorage.getItem('mhxT')") { v ->
            val t = v?.trim('"')
            if (!t.isNullOrEmpty() && t != "null") getSharedPreferences("mhx", 0).edit().putString("t", t).apply()
        }
    }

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
            REQ_OVERLAY -> if (Settings.canDrawOverlays(this)) askCapture()
            REQ_CAPTURE -> if (res == RESULT_OK && data != null) {
                saveToken()
                val i = Intent(this, FloatService::class.java).putExtra("code", res).putExtra("data", data)
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
                moveTaskToBack(true)
            }
        }
    }

    override fun onBackPressed() { if (web.canGoBack()) web.goBack() else super.onBackPressed() }

    companion object { const val REQ_FILE = 11; const val REQ_OVERLAY = 12; const val REQ_CAPTURE = 13 }
}
