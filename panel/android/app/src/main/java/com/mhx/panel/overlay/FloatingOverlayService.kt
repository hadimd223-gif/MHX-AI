package com.mhx.panel.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.mhx.panel.R

class FloatingOverlayService : Service() {
    private lateinit var windowManager: WindowManager
    private var bubble: TextView? = null
    private var menu: LinearLayout? = null
    private lateinit var bubbleParams: WindowManager.LayoutParams
    private var expanded = false
    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0

    override fun onCreate() {
        super.onCreate()
        startForeground(41, notification())
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createBubble()
    }

    private fun notification(): Notification {
        val channelId = "mhx_overlay"
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(channelId, "MHX Floating Utility", NotificationManager.IMPORTANCE_LOW))
        }
        return if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channelId)
            .setContentTitle("MHX PANEL").setContentText("Floating utility is active")
            .setSmallIcon(android.R.drawable.ic_menu_view).build()
        else Notification.Builder(this).setContentTitle("MHX PANEL").setSmallIcon(android.R.drawable.ic_menu_view).build()
    }

    private fun overlayType() = if (Build.VERSION.SDK_INT >= 26)
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE

    private fun createBubble() {
        bubbleParams = WindowManager.LayoutParams(
            58, 58, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 24; y = 220; alpha = 1f }
        bubble = TextView(this).apply {
            text = "MHX"
            textSize = 15f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setBackgroundColor(0xFF087F9C.toInt())
            setOnTouchListener { _, event ->
                when (event.action) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX; downY = event.rawY
                        startX = bubbleParams.x; startY = bubbleParams.y
                        true
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        bubbleParams.x = startX + (event.rawX - downX).toInt()
                        bubbleParams.y = startY + (event.rawY - downY).toInt()
                        windowManager.updateViewLayout(this, bubbleParams)
                        true
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        if (kotlin.math.abs(event.rawX - downX) < 8 && kotlin.math.abs(event.rawY - downY) < 8) toggleMenu()
                        true
                    }
                    else -> true
                }
            }
        }
        windowManager.addView(bubble, bubbleParams)
    }

    private fun toggleMenu() {
        if (expanded) {
            menu?.let { windowManager.removeView(it) }
            menu = null
            expanded = false
            return
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 16, 18, 16)
            setBackgroundColor(0xF0182B40.toInt())
            addView(TextView(this@FloatingOverlayService).apply {
                text = "MHX CONTROL"; textSize = 16f; setTextColor(0xFF35D9F5.toInt())
            })
            listOf("Managed action A", "Managed action B").forEach { title ->
                addView(Button(this@FloatingOverlayService).apply {
                    text = title
                    isAllCaps = false
                    setOnClickListener {
                        // Dynamic actions are loaded from authenticated backend configuration in the production extension.
                    }
                })
            }
            addView(Button(this@FloatingOverlayService).apply {
                text = "Close"; setOnClickListener { toggleMenu() }
            })
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(), WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = bubbleParams.x; y = bubbleParams.y + 70 }
        windowManager.addView(panel, params)
        menu = panel
        expanded = true
    }

    override fun onDestroy() {
        menu?.let { runCatching { windowManager.removeView(it) } }
        bubble?.let { runCatching { windowManager.removeView(it) } }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
