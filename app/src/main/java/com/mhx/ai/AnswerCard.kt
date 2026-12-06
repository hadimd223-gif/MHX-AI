package com.mhx.ai

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Floating answer window. Opens with a soft slide/fade/scale animation when somebody asks MHX a question, shows
 * "thinking" dots, then writes the answer with a smooth, time-based reveal (the window size never changes while it
 * writes, so nothing jumps or flickers). The reveal is stretched to the length of the spoken audio, so the text and
 * the voice go together.
 */
class AnswerCard(private val ctx: Context, private val wm: WindowManager, private val h: Handler) {
    private var root: LinearLayout? = null
    private var qView: TextView? = null
    private var body: TextView? = null
    private var scroll: ScrollView? = null
    private var added = false
    private var token = 0                 // bumps on every show/hide -> stale animations stop themselves
    private var hideTask: Runnable? = null
    private var dotTask: Runnable? = null
    var onClose: (() -> Unit)? = null

    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
    fun canShow() = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(ctx)
    private fun overlayType() = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE

    private fun build() {
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(16))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xF2131A26.toInt(), 0xF2050608.toInt())).apply {
                cornerRadius = dp(26).toFloat(); setStroke(dp(1), 0x665AA8FF)
            }
            elevation = dp(14).toFloat()
        }
        val top = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(ctx).apply { text = "✦ MHX AI"; setTextColor(0xFF5AA8FF.toInt()); textSize = 13f; typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.04f },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(TextView(ctx).apply {
            text = "✕"; setTextColor(0xFFB8BDC7.toInt()); textSize = 15f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x33FFFFFF) }
            setOnClickListener { hide(); onClose?.invoke() }
        }, LinearLayout.LayoutParams(dp(30), dp(30)))
        card.addView(top)
        qView = TextView(ctx).apply { setTextColor(0xFF8B909A.toInt()); textSize = 12.5f; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, dp(6), 0, dp(8)) }
        card.addView(qView)
        body = TextView(ctx).apply { setTextColor(Color.WHITE); textSize = 16f; setLineSpacing(0f, 1.22f); setTextIsSelectable(false) }
        scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(body) }
        val maxH = (ctx.resources.displayMetrics.heightPixels * 0.42f).toInt()
        card.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        scroll!!.viewTreeObserver.addOnGlobalLayoutListener {
            val s = scroll ?: return@addOnGlobalLayoutListener
            val b = body ?: return@addOnGlobalLayoutListener
            if (b.height > maxH && s.layoutParams.height != maxH) { s.layoutParams = s.layoutParams.apply { height = maxH } }
        }
        root = card
    }

    /** Open the window for a new question and show the thinking dots. */
    fun show(question: String) {
        if (!canShow()) return
        val my = ++token
        cancelTimers()
        if (root == null) build()
        qView?.text = question
        body?.text = ""
        scroll?.scrollTo(0, 0)
        val r = root!!
        if (!added) {
            val lp = WindowManager.LayoutParams(ctx.resources.displayMetrics.widthPixels - dp(24), ViewGroup.LayoutParams.WRAP_CONTENT, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT)
                .apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(44) }
            r.alpha = 0f; r.translationY = -dp(36).toFloat(); r.scaleX = 0.94f; r.scaleY = 0.94f
            r.pivotX = (lp.width / 2).toFloat(); r.pivotY = 0f
            try { wm.addView(r, lp); added = true } catch (_: Exception) { return }
            r.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(DecelerateInterpolator(1.7f)).start()
        } else {
            r.animate().cancel(); r.alpha = 1f; r.translationY = 0f; r.scaleX = 1f; r.scaleY = 1f
        }
        // thinking dots
        var n = 0
        val d = object : Runnable { override fun run() { if (my != token) return; n = (n + 1) % 4; body?.text = "· ".repeat(n + 1).trim(); h.postDelayed(this, 320) } }
        dotTask = d; h.post(d)
    }

    /** Write [text] smoothly over [ms] milliseconds (0 = natural reading speed). Calls [done] when the last letter is in. */
    fun reveal(text: String, ms: Long, done: (() -> Unit)? = null) {
        val b = body ?: run { done?.invoke(); return }
        val my = token
        dotTask?.let { h.removeCallbacks(it) }; dotTask = null
        val n = text.length
        if (n == 0) { done?.invoke(); return }
        val total = (if (ms > 0) (ms * 0.94).toLong() else (n * 32L)).coerceIn(500L, 90000L)
        val t0 = SystemClock.uptimeMillis()
        val trail = 7                                  // the newest letters fade in softly
        val fades = intArrayOf(0xB0, 0x80, 0x58, 0x38, 0x22, 0x14, 0x08)
        // the full text is laid out from the first frame -> the window never resizes while writing
        val full = SpannableString(text)
        b.setText(paint(full, 0, n, trail, fades), TextView.BufferType.SPANNABLE)
        val step = object : Runnable {
            override fun run() {
                if (my != token) return
                val p = ((SystemClock.uptimeMillis() - t0).toFloat() / total).coerceIn(0f, 1f)
                var k = (n * p).toInt()
                if (k in 1 until n && Character.isHighSurrogate(text[k - 1])) k++
                b.setText(paint(SpannableString(text), k, n, trail, fades), TextView.BufferType.SPANNABLE)
                follow(k)
                if (p < 1f) h.postDelayed(this, 16) else done?.invoke()
            }
        }
        h.post(step)
    }

    private fun paint(sp: SpannableString, shown: Int, n: Int, trail: Int, fades: IntArray): SpannableString {
        if (shown < n) sp.setSpan(ForegroundColorSpan(Color.TRANSPARENT), shown, n, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        for (i in 1..trail) {
            val pos = shown - i
            if (pos < 0 || pos >= n) continue
            sp.setSpan(ForegroundColorSpan((fades[i - 1] shl 24) or 0xFFFFFF), pos, pos + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sp
    }

    private fun follow(k: Int) {
        val b = body ?: return; val s = scroll ?: return
        val l = b.layout ?: return
        if (k <= 0 || b.height <= s.height) return
        val line = l.getLineForOffset(minOf(k, b.text.length))
        val target = (l.getLineBottom(line) - s.height + dp(8)).coerceAtLeast(0)
        s.scrollTo(0, target)
    }

    fun hideAfter(ms: Long) {
        hideTask?.let { h.removeCallbacks(it) }
        val my = token
        val t = Runnable { if (my == token) hide() }
        hideTask = t; h.postDelayed(t, ms)
    }

    fun hide() {
        token++
        cancelTimers()
        val r = root ?: return
        if (!added) return
        r.animate().cancel()
        r.animate().alpha(0f).translationY(-dp(24).toFloat()).scaleX(0.96f).scaleY(0.96f).setDuration(240).setInterpolator(DecelerateInterpolator())
            .withEndAction { if (r.alpha == 0f) remove() }.start()
    }

    private fun cancelTimers() {
        hideTask?.let { h.removeCallbacks(it) }; hideTask = null
        dotTask?.let { h.removeCallbacks(it) }; dotTask = null
    }

    fun remove() {
        token++
        cancelTimers()
        try { root?.animate()?.cancel(); root?.let { if (added) wm.removeView(it) } } catch (_: Exception) {}
        added = false
    }
}
