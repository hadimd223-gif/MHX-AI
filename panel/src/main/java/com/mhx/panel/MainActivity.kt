package com.mhx.panel

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var status: TextView
    private var active = false
    private val prefs by lazy { getSharedPreferences("panel", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
            setBackgroundColor(0xFF07111D.toInt())
        }
        fun text(t: String, size: Float, color: Int) = TextView(this).apply {
            text = t; textSize = size; setTextColor(color); setPadding(0, 12, 0, 12); box.addView(this)
        }
        fun button(t: String, run: () -> Unit) = box.addView(Button(this).apply { text = t; setOnClickListener { run() } })
        text("MHX PANEL", 28f, -1)
        val key = EditText(this).apply { hint = "License key"; setTextColor(-1); setHintTextColor(0xFF7892A8.toInt()); setSingleLine() }
        box.addView(key)
        button("GET CONFIRM") { activate(key.text.toString().trim()) }
        status = text("Enter your license key.", 15f, 0xFF35D9F5.toInt())
        button("START FLOATING PANEL") {
            if (!Settings.canDrawOverlays(this)) startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            else if (active) startForegroundService(Intent(this, FloatingOverlayService::class.java))
            else status.text = "Activate a license first."
        }
        button("STOP") { stopService(Intent(this, FloatingOverlayService::class.java)) }
        setContentView(box)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
    }

    override fun onResume() {
        super.onResume()
        Update.check(this, Net.base(this))
        verify()
    }

    private fun deviceId() = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) ?: ""

    private fun body() = JSONObject().put("cid", deviceId())
        .put("dev", JSONObject().put("model", Build.MODEL).put("android", Build.VERSION.RELEASE)
            .put("app", packageManager.getPackageInfo(packageName, 0).versionName))

    private fun activate(key: String) {
        if (key.length < 4) { status.text = "Enter a valid key."; return }
        status.text = "Checking…"
        send("/api/panel/activate", body().put("key", key), "")
    }

    /** Re-checks the saved session, so a ban or a deleted key takes effect. */
    private fun verify() {
        val token = prefs.getString("token", "") ?: ""
        if (token.isNotEmpty()) send("/api/panel/me", body(), token)
    }

    private fun send(path: String, data: JSONObject, token: String) {
        Thread {
            val (code, txt) = Net.post(this, path, data.toString(), token)
            val j = try { JSONObject(txt) } catch (e: Exception) { JSONObject() }
            runOnUiThread {
                if (code == 200) {
                    active = true
                    if (j.has("token")) prefs.edit().putString("token", j.getString("token")).apply()
                    status.text = "License active • " + j.optString("tier", "basic")
                } else {
                    active = false
                    if (code == 401) prefs.edit().remove("token").apply()
                    if (code == 401 || code == 403) stopService(Intent(this, FloatingOverlayService::class.java))
                    status.text = j.optString("error", "Server error ($code)")
                }
            }
        }.start()
    }
}
