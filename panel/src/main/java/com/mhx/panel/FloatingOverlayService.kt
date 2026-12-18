package com.mhx.panel

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.animation.ObjectAnimator
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject

class FloatingOverlayService : Service() {
    private class MaxScroll(c: Context, private val maxH: Int) : ScrollView(c) {
        override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
    }

    private lateinit var wm: WindowManager
    private lateinit var bubble: FrameLayout
    private lateinit var bubbleImg: ImageView
    private lateinit var bubbleTxt: TextView
    private lateinit var bubbleLp: WindowManager.LayoutParams
    private lateinit var panel: LinearLayout
    private lateinit var panelLp: WindowManager.LayoutParams
    private lateinit var titleTv: TextView
    private lateinit var headLogo: ImageView
    private lateinit var list: LinearLayout
    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var running = true
    private val active = HashSet<Int>()
    private val busy = HashSet<Int>()
    private val timers = HashMap<Int, Runnable>()
    private var last: JSONObject? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForeground(41, notification())
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        buildBubble(); buildPanel(); applyConfig()
        startPolling()
    }

    private fun notification(): Notification {
        val id = "mhx_overlay"
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(id, "MHX Floating Utility", NotificationManager.IMPORTANCE_LOW))
        return Notification.Builder(this, id).setContentTitle(Panel.s("app_name", "M H X PANEL")).setContentText("Floating panel চালু আছে")
            .setSmallIcon(android.R.drawable.ic_menu_view).build()
    }

    private fun lpOf(w: Int, h: Int) = WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
        .apply { gravity = Gravity.TOP or Gravity.START }

    private fun buildBubble() {
        val size = dp(60)
        bubble = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(T.ACC, T.CYAN)).apply { shape = GradientDrawable.OVAL; setStroke(dp(2), Color.parseColor("#99FFFFFF")) }
            clipToOutline = true; outlineProvider = ViewOutlineProvider.BACKGROUND; elevation = dp(14).toFloat()
        }
        bubbleImg = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        bubbleTxt = TextView(this).apply { text = "MHX"; setTextColor(Color.WHITE); textSize = 14f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER }
        bubble.addView(bubbleTxt, FrameLayout.LayoutParams(-1, -1)); bubble.addView(bubbleImg, FrameLayout.LayoutParams(-1, -1))
        bubbleLp = lpOf(size, size).apply { x = dp(12); y = dp(200) }
        var sx = 0; var sy = 0; var tx = 0f; var ty = 0f; var moved = false
        bubble.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = bubbleLp.x; sy = bubbleLp.y; tx = e.rawX; ty = e.rawY; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - tx).toInt(); val dy = (e.rawY - ty).toInt()
                    if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) moved = true
                    bubbleLp.x = sx + dx; bubbleLp.y = sy + dy; wm.updateViewLayout(bubble, bubbleLp)
                }
                MotionEvent.ACTION_UP -> if (!moved) toggle()
            }
            true
        }
        wm.addView(bubble, bubbleLp)
        ObjectAnimator.ofFloat(bubble, "scaleX", 1f, 1.07f).apply { duration = 1400; repeatMode = ObjectAnimator.REVERSE; repeatCount = ObjectAnimator.INFINITE; start() }
        ObjectAnimator.ofFloat(bubble, "scaleY", 1f, 1.07f).apply { duration = 1400; repeatMode = ObjectAnimator.REVERSE; repeatCount = ObjectAnimator.INFINITE; start() }
    }

    private fun buildPanel() {
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(14)); visibility = View.GONE
            background = grad(this@FloatingOverlayService, Color.parseColor("#F2150E30"), Color.parseColor("#F2271A55"), 24, 1, Color.parseColor("#77B07CFF"))
            elevation = dp(16).toFloat()
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        headLogo = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; setImageResource(R.drawable.mhx_logo)
            background = shape(this@FloatingOverlayService, Color.parseColor("#22FFFFFF"), 10); clipToOutline = true
        }
        head.addView(headLogo, LinearLayout.LayoutParams(dp(34), dp(34)))
        titleTv = TextView(this).apply { setTextColor(Color.WHITE); textSize = 16f; typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.05f; setPadding(dp(10), 0, 0, 0) }
        head.addView(titleTv, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(TextView(this).apply { text = "✕"; setTextColor(Color.parseColor("#B7B3D9")); textSize = 18f; setPadding(dp(12), dp(4), dp(4), dp(4)); setOnClickListener { toggle() } })
        panel.addView(head)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val sv = MaxScroll(this, (resources.displayMetrics.heightPixels * 0.55).toInt()).apply { addView(list); overScrollMode = View.OVER_SCROLL_NEVER }
        panel.addView(sv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        panelLp = lpOf(dp(280), WindowManager.LayoutParams.WRAP_CONTENT)
        wm.addView(panel, panelLp)
    }

    private fun toggle() {
        if (panel.visibility == View.VISIBLE) {
            panel.animate().alpha(0f).scaleX(0.85f).scaleY(0.85f).setDuration(160).withEndAction { panel.visibility = View.GONE }.start(); return
        }
        val sw = resources.displayMetrics.widthPixels
        panelLp.x = if (bubbleLp.x + dp(70) + dp(280) > sw) bubbleLp.x - dp(280) - dp(8) else bubbleLp.x + dp(70)
        panelLp.y = bubbleLp.y; wm.updateViewLayout(panel, panelLp)
        panel.pivotX = if (panelLp.x < bubbleLp.x) dp(280).toFloat() else 0f; panel.pivotY = 0f
        panel.alpha = 0f; panel.scaleX = 0.8f; panel.scaleY = 0.8f; panel.visibility = View.VISIBLE
        panel.cameraDistance = resources.displayMetrics.density * 9000f; panel.rotationY = if (panelLp.x < bubbleLp.x) 18f else -18f
        panel.animate().alpha(1f).scaleX(1f).scaleY(1f).rotationY(0f).setDuration(380).setInterpolator(OvershootInterpolator(1.1f)).start()
    }

    // ---------- live config ----------
    private fun startPolling() {
        Thread {
            while (running) {
                val before = Panel.cfg
                val code = Panel.refresh(this)
                if (code == 401 || code == 403) { ui.post { Toast.makeText(this, "সেশন শেষ / ব্লক করা হয়েছে", Toast.LENGTH_LONG).show(); stopSelf() }; break }
                if (code == 200 && Panel.cfg !== before) ui.post { applyConfig() }
                try { Thread.sleep(6000) } catch (_: InterruptedException) { break }
            }
        }.start()
    }

    private fun applyConfig() {
        titleTv.text = Panel.s("app_name", "M H X PANEL")
        val u = Panel.s("float_logo_url").ifBlank { Panel.s("logo_url") }
        if (u.isNotBlank()) { Img.load(u, bubbleImg); Img.load(u, headLogo) }
        else { bubbleImg.tag = null; bubbleImg.setImageResource(R.drawable.mhx_logo); headLogo.tag = null; headLogo.setImageResource(R.drawable.mhx_logo) }
        render()
    }

    private fun render() {
        list.removeAllViews()
        val arr: JSONArray = Panel.cfg?.optJSONArray("buttons") ?: JSONArray()
        if (arr.length() == 0) list.addView(TextView(this).apply { text = "কোনো বাটন নেই"; setTextColor(Color.parseColor("#A39FC4")); gravity = Gravity.CENTER; setPadding(0, dp(16), 0, dp(16)) })
        for (i in 0 until arr.length()) list.addView(row(arr.getJSONObject(i)))
    }

    private fun row(b: JSONObject): TextView {
        val id = b.getInt("id"); val name = b.optString("name")
        val locked = b.optBoolean("locked"); val on = active.contains(id); val wait = busy.contains(id)
        return TextView(this).apply {
            text = when { locked -> "🔒  $name"; wait -> "⏳  $name…"; on -> "✔  $name অ্যাক্টিভেটেড"; else -> name }
            setTextColor(if (locked) Color.parseColor("#7C789C") else Color.WHITE); textSize = 15f; typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER; setPadding(dp(10), dp(15), dp(10), dp(15))
            background = when {
                on -> grad(this@FloatingOverlayService, Color.parseColor("#5522C55E"), Color.parseColor("#3312A150"), 16, 2, T.GREEN)
                else -> shape(this@FloatingOverlayService, Color.parseColor("#22FFFFFF"), 16, 1, Color.parseColor("#33FFFFFF"))
            }
            elevation = dp(if (on) 12 else 4).toFloat()
            if (on) setShadowLayer(dp(8).toFloat(), 0f, 0f, T.GREEN)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(6), 0, dp(2)) }
            tilt(8f)
            setOnClickListener {
                if (locked) Toast.makeText(this@FloatingOverlayService, "🔒 এই বাটন আপনার প্যাকেজে নেই — আপগ্রেড করুন", Toast.LENGTH_SHORT).show()
                else press(b)
            }
        }
    }

    private fun press(b: JSONObject) {
        val id = b.getInt("id"); if (busy.contains(id)) return
        val name = b.optString("name"); val turnOn = !active.contains(id)
        val url = if (turnOn) b.optString("mod_url") else b.optString("original_url")
        busy.add(id); render()
        Thread {
            val configuredName = b.optString("file_name").trim()
            val stableName = configuredName.takeIf { it.isNotEmpty() }
                ?: if (turnOn) null else Root.fileName(b.optString("mod_url"))
            val err = Root.deploy(this, url, b.optString("target_path"), stableName)
            ui.post {
                busy.remove(id)
                if (err == null) {
                    timers.remove(id)?.let { ui.removeCallbacks(it) }
                    if (turnOn) { active.add(id); scheduleRevert(b) } else active.remove(id)
                    Toast.makeText(this, if (turnOn) "$name অ্যাক্টিভেটেড" else "$name আগের অবস্থায় ফিরেছে", Toast.LENGTH_SHORT).show()
                } else Toast.makeText(this, "$name: $err", Toast.LENGTH_LONG).show()
                render()
            }
        }.start()
    }

    /** After revert_seconds the original file is put back automatically. */
    private fun scheduleRevert(b: JSONObject) {
        val id = b.getInt("id"); val sec = b.optInt("revert_seconds", 0); val orig = b.optString("original_url")
        if (sec <= 0 || orig.isBlank()) return
        val r = Runnable {
            timers.remove(id)
            if (!active.contains(id)) return@Runnable
            Thread {
                val configuredName = b.optString("file_name").trim()
                val installName = configuredName.takeIf { it.isNotEmpty() } ?: Root.fileName(b.optString("mod_url"))
                val err = Root.deploy(this, orig, b.optString("target_path"), installName)
                ui.post {
                    if (err == null) { active.remove(id); Toast.makeText(this, b.optString("name") + " অরিজিনাল ফিরেছে", Toast.LENGTH_SHORT).show(); render() }
                }
            }.start()
        }
        timers[id] = r; ui.postDelayed(r, sec * 1000L)
    }

    override fun onDestroy() {
        running = false
        timers.values.forEach { ui.removeCallbacks(it) }
        runCatching { wm.removeView(panel) }; runCatching { wm.removeView(bubble) }
        super.onDestroy()
    }
}
