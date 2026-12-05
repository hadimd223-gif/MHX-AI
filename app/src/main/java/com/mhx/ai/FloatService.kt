package com.mhx.ai

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.util.Base64
import android.view.*
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

class FloatService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var bubble: TextView
    private lateinit var panel: LinearLayout
    private lateinit var answer: TextView
    private lateinit var input: EditText
    private lateinit var useScreen: CheckBox
    private lateinit var bp: WindowManager.LayoutParams
    private lateinit var pp: WindowManager.LayoutParams
    private var proj: MediaProjection? = null
    private var reader: ImageReader? = null
    private var vd: VirtualDisplay? = null
    private var last: Bitmap? = null
    private var open = false
    private val h = Handler(Looper.getMainLooper())
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        startFg()
        val code = i?.getIntExtra("code", 0) ?: 0
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) i?.getParcelableExtra("data", Intent::class.java) else i?.getParcelableExtra("data")
        if (proj == null && data != null) { setupCapture(code, data); buildUi() }
        return START_NOT_STICKY
    }

    private fun startFg() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("mhx", "MHX AI", NotificationManager.IMPORTANCE_LOW))
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "mhx") else Notification.Builder(this))
            .setContentTitle("MHX AI ফ্লোটিং চালু").setSmallIcon(android.R.drawable.ic_dialog_info).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) else startForeground(1, n)
    }

    private fun setupCapture(code: Int, data: Intent) {
        val m = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val p = m.getMediaProjection(code, data); proj = p
        p.registerCallback(object : MediaProjection.Callback() { override fun onStop() { stopSelf() } }, h)
        val d = resources.displayMetrics
        reader = ImageReader.newInstance(d.widthPixels, d.heightPixels, PixelFormat.RGBA_8888, 2)
        vd = p.createVirtualDisplay("mhx", d.widthPixels, d.heightPixels, d.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, h)
    }

    private fun buildUi() {
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val T = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        bubble = TextView(this).apply {
            text = "✦"; textSize = 24f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; elevation = 12f
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF7C5CFF.toInt(), 0xFFFF9AA8.toInt())).apply { shape = GradientDrawable.OVAL }
        }
        bp = WindowManager.LayoutParams(dp(56), dp(56), T,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.START; x = 0; y = dp(200) }
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false; var t0 = 0L
        bubble.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = bp.x; oy = bp.y; moved = false; t0 = System.currentTimeMillis() }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - sx).toInt(); val dy = (e.rawY - sy).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) moved = true
                    if (moved) { bp.x = ox + dx; bp.y = oy + dy; wm.updateViewLayout(bubble, bp) }
                }
                MotionEvent.ACTION_UP -> if (!moved) { if (System.currentTimeMillis() - t0 > 700) stopSelf() else toggle() }
            }
            true
        }
        wm.addView(bubble, bp)

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply { setColor(0xF2171132.toInt()); cornerRadius = dp(24).toFloat(); setStroke(dp(1), 0xFF342A63.toInt()) }
        }
        answer = TextView(this).apply { setTextColor(Color.WHITE); textSize = 14f; text = "স্ক্রিনে কোনো সমস্যা থাকলে বা কিছু জানতে প্রশ্ন করুন।" }
        val sv = ScrollView(this); sv.addView(answer)
        panel.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(180)))
        input = EditText(this).apply { hint = "প্রশ্ন লিখুন…"; setTextColor(Color.WHITE); setHintTextColor(0xFF9D93C9.toInt()) }
        panel.addView(input)
        useScreen = CheckBox(this).apply { text = "স্ক্রিন দেখাও"; isChecked = true; setTextColor(Color.WHITE) }
        panel.addView(useScreen)
        val row = LinearLayout(this)
        row.addView(Button(this).apply { text = "পাঠান"; setOnClickListener { send() } })
        row.addView(Button(this).apply { text = "বন্ধ"; setOnClickListener { toggle() } })
        panel.addView(row)
        pp = WindowManager.LayoutParams(resources.displayMetrics.widthPixels - dp(32), ViewGroup.LayoutParams.WRAP_CONTENT, T,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(80); softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE }
    }

    private fun toggle() { if (open) wm.removeView(panel) else wm.addView(panel, pp); open = !open }

    private fun send() {
        val q = input.text.toString().trim(); val scr = useScreen.isChecked
        if (q.isEmpty() && !scr) return
        answer.text = "…"; input.setText("")
        Thread {
            var img: String? = null
            if (scr) { h.post { panel.alpha = 0f; bubble.alpha = 0f }; Thread.sleep(450); img = grab(); h.post { panel.alpha = 1f; bubble.alpha = 1f } }
            val prompt = if (scr) "এটা আমার ফোনের বর্তমান স্ক্রিন। " + (if (q.isEmpty()) "স্ক্রিনে কী আছে বলো, আর কোনো সমস্যা থাকলে ধাপে ধাপে সমাধান বলো।" else q) else q
            val res = ask(prompt, img)
            h.post { answer.text = res }
        }.start()
    }

    private fun grab(): String? {
        val r = reader ?: return null
        val img = r.acquireLatestImage()
        if (img != null) {
            try {
                val p = img.planes[0]
                val bmp = Bitmap.createBitmap(p.rowStride / p.pixelStride, img.height, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(p.buffer)
                last = Bitmap.createBitmap(bmp, 0, 0, img.width, img.height)
            } finally { img.close() }
        }
        val b = last ?: return null
        val k = minOf(1f, 1280f / maxOf(b.width, b.height))
        val s = Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true)
        val o = ByteArrayOutputStream(); s.compress(Bitmap.CompressFormat.JPEG, 80, o)
        return "data:image/jpeg;base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP)
    }

    private fun ask(text: String, img: String?): String = try {
        val tok = getSharedPreferences("mhx", 0).getString("t", "")
        val m = JSONObject().put("role", "user").put("text", text)
        if (img != null) m.put("img", img)
        val body = JSONObject().put("messages", JSONArray().put(m)).put("edit", false)
        val c = URL((getSharedPreferences("mhx", 0).getString("server", null) ?: getString(R.string.server_url)).trim().trimEnd('/') + "/api/chat").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 20000; c.readTimeout = 120000; c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("X-Token", tok)
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val ok = c.responseCode == 200
        val j = JSONObject((if (ok) c.inputStream else c.errorStream).bufferedReader().readText())
        if (ok) j.getString("text") else "⚠ " + j.optString("error", "ত্রুটি")
    } catch (e: Exception) { "⚠ " + e.message }

    override fun onDestroy() {
        try { if (open) wm.removeView(panel); wm.removeView(bubble) } catch (_: Exception) {}
        vd?.release(); reader?.close(); proj?.stop()
        super.onDestroy()
    }
}
