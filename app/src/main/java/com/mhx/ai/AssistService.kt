package com.mhx.ai

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Gives MHX AI the ability to press Home/Back, tap buttons, type and take screenshots on voice command. */
class AssistService : AccessibilityService() {
    override fun onServiceConnected() { super.onServiceConnected(); instance = this }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(i: android.content.Intent?): Boolean { instance = null; return super.onUnbind(i) }
    override fun onDestroy() { instance = null; super.onDestroy() }

    fun home() = performGlobalAction(GLOBAL_ACTION_HOME)
    fun back() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun recents() = performGlobalAction(GLOBAL_ACTION_RECENTS)

    private fun walk(n: AccessibilityNodeInfo?, f: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (n == null) return null
        if (f(n)) return n
        for (i in 0 until n.childCount) { val r = walk(n.getChild(i), f); if (r != null) return r }
        return null
    }

    private fun clickNode(n: AccessibilityNodeInfo?): Boolean {
        var c = n
        while (c != null) { if (c.isClickable && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true; c = c.parent }
        return false
    }

    /** Tap the first on-screen element whose text or description matches. */
    fun clickText(vararg labels: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val ls = labels.map { it.lowercase() }
        val n = walk(root) { x ->
            val t = (x.text?.toString() ?: "").lowercase(); val d = (x.contentDescription?.toString() ?: "").lowercase()
            ls.any { it == t || it == d }
        } ?: walk(root) { x ->
            val t = (x.text?.toString() ?: "").lowercase(); val d = (x.contentDescription?.toString() ?: "").lowercase()
            ls.any { (t.isNotEmpty() && t.contains(it)) || (d.isNotEmpty() && d.contains(it)) }
        }
        return clickNode(n)
    }

    fun clickId(vararg ids: String): Boolean {
        val root = rootInActiveWindow ?: return false
        for (id in ids) { val l = root.findAccessibilityNodeInfosByViewId(id); if (l.isNotEmpty() && clickNode(l[0])) return true }
        return false
    }

    fun typeText(s: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: walk(root) { it.isEditable } ?: return false
        val a = android.os.Bundle(); a.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, s)
        return f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, a)
    }

    fun scroll(down: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        val n = walk(root) { it.isScrollable } ?: return false
        return n.performAction(if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
    }

    /** Screenshot (Android 11+). Call from a background thread. */
    fun screenshot(): Bitmap? {
        if (Build.VERSION.SDK_INT < 30) return null
        var out: Bitmap? = null
        val latch = CountDownLatch(1)
        takeScreenshot(Display.DEFAULT_DISPLAY, Executors.newSingleThreadExecutor(), object : TakeScreenshotCallback {
            override fun onSuccess(r: ScreenshotResult) {
                try { val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace); out = hw?.copy(Bitmap.Config.ARGB_8888, false) }
                catch (_: Exception) {} finally { r.hardwareBuffer.close(); latch.countDown() }
            }
            override fun onFailure(code: Int) { latch.countDown() }
        })
        latch.await(4, TimeUnit.SECONDS)
        return out
    }

    companion object { @Volatile var instance: AssistService? = null }
}
