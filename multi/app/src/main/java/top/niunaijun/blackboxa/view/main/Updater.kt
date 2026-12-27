package top.niunaijun.blackboxa.view.main

import android.app.Activity
import android.app.Dialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Bottom popup for a newer APK uploaded in Admin > MHX MULTI APP. */
object Updater {
    private const val SERVER = "https://zkeftuyj7t.apps.bot-hosting.cloud"

    fun check(a: Activity) {
        Thread {
            try {
                val cur = a.packageManager.getPackageInfo(a.packageName, 0).versionName ?: "0"
                val c = URL("$SERVER/api/app/latest?app=multi&cur=" + Uri.encode(cur)).openConnection() as HttpURLConnection
                c.connectTimeout = 8000; c.readTimeout = 8000
                val j = JSONObject(c.inputStream.bufferedReader().readText())
                if (j.isNull("version") || !newer(j.getString("version"), cur)) return@Thread
                a.runOnUiThread { if (!a.isFinishing) show(a, j) }
            } catch (_: Exception) {}
        }.start()
    }

    private fun show(a: Activity, j: JSONObject) {
        val dp = a.resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val blocked = j.optBoolean("blocked")
        val d = Dialog(a)
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(22), px(22), px(22), px(22))
            background = GradientDrawable().apply { setColor(Color.parseColor("#14103A")); cornerRadius = 26 * dp }
        }
        fun text(t: String, size: Float, color: String) = TextView(a).apply {
            text = t; textSize = size; setTextColor(Color.parseColor(color)); setPadding(0, 0, 0, px(10))
        }
        box.addView(text("New Update Available  v" + j.getString("version"), 20f, "#FFFFFF"))
        box.addView(ScrollView(a).apply { addView(text(j.optString("notes"), 14f, "#C9D6FF")) },
            LinearLayout.LayoutParams(-1, 0, 1f))
        val button = Button(a).apply {
            text = "DOWNLOAD NOW"; setTextColor(Color.WHITE)
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#00C6FF"), Color.parseColor("#7C5CFF"))).apply { cornerRadius = 18 * dp }
        }
        button.setOnClickListener { download(a, SERVER + j.getString("url"), j.getString("version"), button) }
        box.addView(button, LinearLayout.LayoutParams(-1, px(52)))
        d.setContentView(box)
        d.setCancelable(!blocked)
        d.window?.apply { setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)) }
        d.show()
        d.window?.apply { setGravity(Gravity.BOTTOM); setLayout(-1, -2) }
    }

    private fun download(a: Activity, url: String, version: String, button: Button) {
        val dm = a.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val id = dm.enqueue(DownloadManager.Request(Uri.parse(url))
            .setTitle("MHX MULTI APP $version")
            .setMimeType("application/vnd.android.package-archive")
            .setDestinationInExternalFilesDir(a, Environment.DIRECTORY_DOWNLOADS, "mhx-multi-$version.apk"))
        button.isEnabled = false; button.text = "Downloading..."
        val h = Handler(Looper.getMainLooper())
        h.post(object : Runnable {
            override fun run() {
                if (a.isFinishing) return
                var state = DownloadManager.STATUS_FAILED
                dm.query(DownloadManager.Query().setFilterById(id)).use {
                    if (it.moveToFirst()) state = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                }
                when (state) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        button.isEnabled = true; button.text = "INSTALL"
                        val install = Intent(Intent.ACTION_VIEW)
                            .setDataAndType(dm.getUriForDownloadedFile(id), "application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        button.setOnClickListener { a.startActivity(install) }
                        a.startActivity(install)
                    }
                    DownloadManager.STATUS_FAILED -> { button.isEnabled = true; button.text = "RETRY" }
                    else -> h.postDelayed(this, 700)
                }
            }
        })
    }

    private fun newer(a: String, b: String): Boolean {
        val x = a.split(".").map { it.toIntOrNull() ?: 0 }; val y = b.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val p = x.getOrElse(i) { 0 }; val q = y.getOrElse(i) { 0 }
            if (p != q) return p > q
        }
        return false
    }
}
