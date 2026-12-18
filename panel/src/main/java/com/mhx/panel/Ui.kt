package com.mhx.panel

import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.TextView

object T {
    val BG1 = Color.parseColor("#07060F")
    val BG2 = Color.parseColor("#1B1043")
    val ACC = Color.parseColor("#7C5CFF")
    val ACC2 = Color.parseColor("#B07CFF")
    val CYAN = Color.parseColor("#35D9F5")
    val GREEN = Color.parseColor("#22C55E")
    val GREEN2 = Color.parseColor("#12A150")
    val RED = Color.parseColor("#EF4444")
    val RED2 = Color.parseColor("#B91C3C")
    val GLASS = Color.parseColor("#33FFFFFF")
    val GLASS_LINE = Color.parseColor("#44FFFFFF")
    val TXT = Color.WHITE
    val MUT = Color.parseColor("#A39FC4")
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun shape(c: Context, fill: Int, radiusDp: Int, strokeDp: Int = 0, stroke: Int = 0) = GradientDrawable().apply {
    setColor(fill); cornerRadius = c.dp(radiusDp).toFloat()
    if (strokeDp > 0) setStroke(c.dp(strokeDp), stroke)
}

fun grad(c: Context, a: Int, b: Int, radiusDp: Int, strokeDp: Int = 0, stroke: Int = 0) =
    GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(a, b)).apply {
        cornerRadius = c.dp(radiusDp).toFloat()
        if (strokeDp > 0) setStroke(c.dp(strokeDp), stroke)
    }

private fun settle(v: View) {
    v.animate().rotationX(0f).rotationY(0f).scaleX(1f).scaleY(1f).setDuration(340)
        .setInterpolator(OvershootInterpolator(2.2f)).start()
}

/** Light 3D press effect: the view tilts toward the finger, then springs back. Click goes to setOnClickListener. */
fun View.tilt(max: Float = 9f) {
    cameraDistance = resources.displayMetrics.density * 9000f
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val nx = (e.x / v.width.coerceAtLeast(1) - 0.5f).coerceIn(-0.5f, 0.5f)
                val ny = (e.y / v.height.coerceAtLeast(1) - 0.5f).coerceIn(-0.5f, 0.5f)
                v.animate().rotationY(nx * 2f * max).rotationX(-ny * 2f * max).scaleX(0.96f).scaleY(0.96f)
                    .setDuration(90).setInterpolator(DecelerateInterpolator()).start()
            }
            MotionEvent.ACTION_UP -> {
                settle(v)
                if (e.x >= 0f && e.x <= v.width && e.y >= 0f && e.y <= v.height) v.performClick()
            }
            MotionEvent.ACTION_CANCEL -> settle(v)
        }
        true
    }
}

fun premiumButton(c: Context, text: String, a: Int, b: Int, onClick: () -> Unit) = TextView(c).apply {
    this.text = text; setTextColor(Color.WHITE); textSize = 16f; typeface = Typeface.DEFAULT_BOLD
    gravity = Gravity.CENTER; letterSpacing = 0.05f
    background = grad(c, a, b, 18, 1, Color.parseColor("#66FFFFFF"))
    elevation = c.dp(10).toFloat()
    setOnClickListener { onClick() }
    tilt()
}

fun ghostButton(c: Context, text: String, onClick: () -> Unit) = TextView(c).apply {
    this.text = text; setTextColor(T.MUT); textSize = 14f; gravity = Gravity.CENTER
    setPadding(c.dp(12), c.dp(12), c.dp(12), c.dp(12))
    background = shape(c, Color.TRANSPARENT, 14, 1, T.GLASS_LINE)
    setOnClickListener { onClick() }
    tilt(6f)
}

fun glassField(c: Context, hint: String) = EditText(c).apply {
    this.hint = hint; setHintTextColor(T.MUT); setTextColor(T.TXT); textSize = 17f; gravity = Gravity.CENTER
    setSingleLine(); letterSpacing = 0.08f
    background = shape(c, Color.parseColor("#22FFFFFF"), 16, 1, T.GLASS_LINE)
    setPadding(c.dp(16), c.dp(15), c.dp(16), c.dp(15))
}

fun label(c: Context, t: String, size: Float, color: Int = T.TXT, bold: Boolean = false) = TextView(c).apply {
    text = t; textSize = size; setTextColor(color); gravity = Gravity.CENTER
    if (bold) typeface = Typeface.DEFAULT_BOLD
}

fun popIn(v: View, delay: Long = 0) {
    v.alpha = 0f; v.translationY = v.context.dp(28).toFloat(); v.scaleX = 0.92f; v.scaleY = 0.92f
    v.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setStartDelay(delay).setDuration(520)
        .setInterpolator(OvershootInterpolator(1.05f)).start()
}

/** Slow 3D swing around the Y axis (used for logos). */
fun swing3d(v: View) {
    v.cameraDistance = v.context.resources.displayMetrics.density * 9000f
    ObjectAnimator.ofFloat(v, "rotationY", -20f, 20f).apply {
        duration = 2800; repeatMode = ObjectAnimator.REVERSE; repeatCount = ObjectAnimator.INFINITE
        interpolator = AccelerateDecelerateInterpolator(); start()
    }
}

/** Soft glowing orb for the animated background. */
fun orb(c: Context, color: Int, sizeDp: Int): View = View(c).apply {
    background = GradientDrawable().apply {
        shape = GradientDrawable.OVAL; gradientType = GradientDrawable.RADIAL_GRADIENT
        gradientRadius = c.dp(sizeDp) / 2f; colors = intArrayOf(color, Color.TRANSPARENT)
    }
    layoutParams = android.widget.FrameLayout.LayoutParams(c.dp(sizeDp), c.dp(sizeDp))
}

fun drift(v: View, dx: Float, dy: Float, ms: Long) {
    ObjectAnimator.ofFloat(v, "translationX", 0f, dx).apply { duration = ms; repeatMode = ObjectAnimator.REVERSE; repeatCount = ObjectAnimator.INFINITE; start() }
    ObjectAnimator.ofFloat(v, "translationY", 0f, dy).apply { duration = ms + 1700; repeatMode = ObjectAnimator.REVERSE; repeatCount = ObjectAnimator.INFINITE; start() }
}

fun fmtLeft(s: Long): String = when {
    s > 3650L * 86400 -> "∞ UNLIMITED"
    s <= 0 -> "00:00:00"
    s >= 86400 -> "${s / 86400}d ${(s % 86400) / 3600}h ${(s % 3600) / 60}m"
    else -> String.format("%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
}
