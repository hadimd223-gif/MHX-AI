package com.mhx.glory

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Asks the server for the newest APK of THIS app. Older versions get a notification; "blocked" versions cannot be used until updated. */
object Update {
    const val APP = "glory"          // keyboard module uses "keyboard", MHX AI uses "ai"
    private var shown = false

    fun check(a: Activity, server: String, onBlocked: (() -> Unit)? = null) {
        Thread {
            try {
                val cur = a.packageManager.getPackageInfo(a.packageName, 0).versionName ?: "0"
                val base = server.trimEnd('/').substringBefore("/glory").let { if (it.isEmpty()) server.trimEnd('/') else it }
                val c = URL("$base/api/app/latest?app=$APP&cur=" + Uri.encode(cur)).openConnection() as HttpURLConnection
                c.connectTimeout = 8000; c.readTimeout = 8000
                val j = JSONObject(c.inputStream.bufferedReader().readText())
                val v = j.optString("version", ""); if (v.isEmpty() || v == "null") return@Thread
                if (!newer(v, cur)) return@Thread
                val blocked = j.optBoolean("blocked", false)
                val url = base + j.optString("url")
                val notes = j.optString("notes", "")
                Handler(Looper.getMainLooper()).post {
                    if (a.isFinishing || (shown && !blocked)) return@post
                    shown = true
                    val d = AlertDialog.Builder(a).setTitle("নতুন আপডেট এসেছে (v$v)")
                        .setMessage((if (notes.isNotBlank()) notes + "\n\n" else "") + if (blocked) "এই ভার্সন আর চলবে না। আপডেট করুন।" else "")
                        .setPositiveButton("আপডেট নাও") { _, _ -> try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Throwable) {}; if (blocked) a.finishAffinity() }
                    if (blocked) { d.setCancelable(false); d.setNegativeButton("বন্ধ করো") { _, _ -> a.finishAffinity() } }
                    else d.setNegativeButton("পরে", null)
                    try { d.show() } catch (_: Throwable) {}
                    if (blocked) onBlocked?.invoke()
                }
            } catch (_: Throwable) {}
        }.start()
    }

    private fun newer(a: String, b: String): Boolean {
        val x = a.split(".").map { it.toIntOrNull() ?: 0 }; val y = b.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) { val p = x.getOrElse(i) { 0 }; val q = y.getOrElse(i) { 0 }; if (p != q) return p > q }
        return false
    }
}
