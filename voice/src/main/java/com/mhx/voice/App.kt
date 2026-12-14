package com.mhx.voice

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Catches every crash and opens a screen that shows the exact error (so it can be fixed). */
class App : Application() {
    override fun attachBaseContext(b: Context) {
        super.attachBaseContext(b)
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                if (!Thread.currentThread().name.contains("crash")) {
                    val trace = (Log.getStackTraceString(e)).take(9000)
                    val i = Intent(b, CrashActivity::class.java).putExtra("t", trace).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    b.startActivity(i)
                    Thread.sleep(400)
                }
            } catch (_: Throwable) {}
            try { old?.uncaughtException(t, e) } catch (_: Throwable) {}
            android.os.Process.killProcess(android.os.Process.myPid())
            System.exit(10)
        }
    }
}

class CrashActivity : Activity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val trace = intent.getStringExtra("t") ?: "no data"
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#060D17")); setPadding(28, 60, 28, 28) }
        col.addView(TextView(this).apply { text = "M H X VOICE crashed — send this text"; setTextColor(Color.parseColor("#35C8FF")); textSize = 17f })
        val tv = TextView(this).apply { text = trace; setTextColor(Color.WHITE); textSize = 11f; setTextIsSelectable(true) }
        col.addView(ScrollView(this).apply { addView(tv) }, LinearLayout.LayoutParams(-1, 0, 1f))
        col.addView(Button(this).apply {
            text = "Copy"
            setOnClickListener { (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("crash", trace)) }
        })
        setContentView(col)
    }
}
