package com.mhx.ai

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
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
        f.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, a)
    }

    fun scroll(down: Boolean): Boolean {
        val pk = currentPackage()
        // feeds / reels / shorts react best to a real finger swipe
        if ((pk.contains("instagram") || pk.contains("tiktok") || pk.contains("facebook") || pk.contains("youtube")) && swipe(if (down) "up" else "down")) return true
        val root = rootInActiveWindow ?: return swipe(if (down) "up" else "down")
        val n = walk(root) { it.isScrollable } ?: return swipe(if (down) "up" else "down")
        return n.performAction(if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) || swipe(if (down) "up" else "down")
    }


    /** Text dump of what is on screen so the AI planner can "see" the current app. */
    private val lastDump = ArrayList<AccessibilityNodeInfo>()

    fun dump(): String {
        val root = rootInActiveWindow ?: return "(no screen access)"
        val sb = StringBuilder(root.packageName?.toString() ?: "?").append('\n')
        lastDump.clear()
        var n = 0
        fun rec(x: AccessibilityNodeInfo?) {
            if (x == null || n > 140) return
            val t = x.text?.toString()?.trim().orEmpty(); val d = x.contentDescription?.toString()?.trim().orEmpty()
            if ((t.isNotEmpty() || d.isNotEmpty()) || x.isEditable) {
                n++; lastDump.add(x); val kind = if (x.isEditable) "input" else if (x.isClickable) "button" else "text"
                sb.append("[").append(n).append("] ").append(kind).append(' ').append(t.take(60)).append(if (d.isNotEmpty() && d != t) " / " + d.take(60) else "").append('\n')
            }
            for (i in 0 until x.childCount) rec(x.getChild(i))
        }
        rec(root); return sb.toString()
    }

    fun currentPackage(): String = rootInActiveWindow?.packageName?.toString() ?: ""

    /** Tap the search icon / search box of whatever app is open. */
    fun clickSearch(): Boolean {
        val root = rootInActiveWindow ?: return false
        val key = listOf("search", "সার্চ", "খুঁজুন", "খোঁজ")
        val n = walk(root) { x ->
            val id = (x.viewIdResourceName ?: "").lowercase(); val d = (x.contentDescription?.toString() ?: "").lowercase(); val t = (x.text?.toString() ?: "").lowercase()
            (x.isClickable || x.isEditable) && (key.any { d.contains(it) || t.contains(it) } || id.contains("search"))
        } ?: walk(root) { x -> val d = (x.contentDescription?.toString() ?: "").lowercase(); key.any { d.contains(it) } }
        return clickNode(n)
    }

    /** Press the keyboard's Enter/Search key on the focused field (Android 11+), else tap a search-like button. */
    fun submit(): Boolean {
        val root = rootInActiveWindow ?: return false
        val f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (f != null && Build.VERSION.SDK_INT >= 30 && f.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) return true
        return clickText("search", "go", "সার্চ", "খুঁজুন")
    }

    /** Wait until the screen has an editable field, then type. */
    fun typeWhenReady(s: String, tries: Int = 10): Boolean {
        repeat(tries) { if (typeText(s)) return true; Thread.sleep(300) }
        return false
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


    // ================= extra powers: gestures, numbered clicks, lock / unlock, power =================

    private fun dispatch(p: Path, ms: Long): Boolean {
        if (Build.VERSION.SDK_INT < 24) return false
        val latch = CountDownLatch(1); var ok = false
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, ms)).build()
        val sent = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { ok = true; latch.countDown() }
            override fun onCancelled(d: GestureDescription?) { latch.countDown() }
        }, null)
        if (!sent) return false
        latch.await(2, TimeUnit.SECONDS); return ok
    }

    /** Finger swipe on the screen: [dir] = up / down / left / right (up = next reel / short / scroll the list down). */
    fun swipe(dir: String, ms: Long = 230): Boolean {
        val dm = resources.displayMetrics; val w = dm.widthPixels.toFloat(); val h = dm.heightPixels.toFloat()
        val p = Path()
        when (dir) {
            "up" -> { p.moveTo(w / 2, h * 0.78f); p.lineTo(w / 2, h * 0.26f) }
            "down" -> { p.moveTo(w / 2, h * 0.26f); p.lineTo(w / 2, h * 0.78f) }
            "left" -> { p.moveTo(w * 0.85f, h / 2); p.lineTo(w * 0.15f, h / 2) }
            else -> { p.moveTo(w * 0.15f, h / 2); p.lineTo(w * 0.85f, h / 2) }
        }
        return dispatch(p, ms)
    }

    fun tap(x: Float, y: Float): Boolean { val p = Path(); p.moveTo(x, y); p.lineTo(x + 1, y + 1); return dispatch(p, 60) }

    /** Click item number [i] from the last screen dump the AI planner saw. */
    fun clickIndex(i: Int): Boolean { val n = lastDump.getOrNull(i - 1) ?: return false; return clickNode(n) || n.performAction(AccessibilityNodeInfo.ACTION_CLICK) }

    fun longClick(vararg labels: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val ls = labels.map { it.lowercase() }
        val n = walk(root) { x ->
            val t = (x.text?.toString() ?: "").lowercase(); val d = (x.contentDescription?.toString() ?: "").lowercase()
            ls.any { it == t || it == d || (t.isNotEmpty() && t.contains(it)) || (d.isNotEmpty() && d.contains(it)) }
        } ?: return false
        var c: AccessibilityNodeInfo? = n
        while (c != null) { if (c.isLongClickable && c.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return true; c = c.parent }
        return false
    }

    /** "Play video number N": clicks the Nth video card (top to bottom) on a result / feed list. */
    fun clickNth(n: Int): Boolean {
        val root = rootInActiveWindow ?: return false
        val items = ArrayList<Pair<Int, AccessibilityNodeInfo>>()
        val key = Regex("(views|view|play video|minutes|minute|seconds|second| ago|দেখা|মিনিট|সেকেন্ড|আগে|ভিউ)", RegexOption.IGNORE_CASE)
        val r = Rect()
        fun rec(x: AccessibilityNodeInfo?) {
            if (x == null) return
            val d = x.contentDescription?.toString().orEmpty(); val id = (x.viewIdResourceName ?: "").lowercase()
            val card = x.isClickable && ((d.length > 28 && key.containsMatchIn(d)) || id.endsWith("video_item") || id.contains("thumbnail") || id.contains("result_item"))
            if (card) { x.getBoundsInScreen(r); if (r.height() > 120 && x.isVisibleToUser) { items.add(r.top to x); return } }
            for (i in 0 until x.childCount) rec(x.getChild(i))
        }
        rec(root)
        val t = items.sortedBy { it.first }.getOrNull(n - 1)?.second ?: return false
        return clickNode(t)
    }

    fun notifications() = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun quickSettings() = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
    fun lockScreen(): Boolean = if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) else false

    /** Opens the power menu and presses "Power off" (a phone cannot be switched off silently without root; some phones ask once more). */
    fun powerOff(): Boolean {
        if (!performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)) return false
        val labels = arrayOf("power off", "switch off", "shut down", "turn off", "poweroff", "পাওয়ার অফ", "পাওয়ার বন্ধ", "বন্ধ করুন", "সুইচ অফ")
        repeat(2) { Thread.sleep(900); clickText(*labels) }
        return true
    }

    // ---- unlock with a PIN (not pattern / fingerprint) ----
    private fun allRoots(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        try { windows?.forEach { w -> w.root?.let { out.add(it) } } } catch (_: Exception) {}
        rootInActiveWindow?.let { out.add(it) }
        return out
    }

    private fun findDigit(c: Char): AccessibilityNodeInfo? {
        val d = c.toString()
        for (r in allRoots()) {
            val n = walk(r) { x -> (x.text?.toString() ?: "") == d || (x.contentDescription?.toString() ?: "") == d }
            if (n != null) return n
        }
        return null
    }

    private fun locked(): Boolean = try { (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked } catch (_: Exception) { false }

    fun unlock(pin: String): Boolean {
        val d = pin.filter { it.isDigit() }
        if (d.length < 3) return false
        if (!locked()) return true
        repeat(3) { if (findDigit('5') == null) { swipe("up", 280); Thread.sleep(600) } }   // slide up to reveal the PIN pad
        if (findDigit('5') == null) return false
        for (c in d) { val n = findDigit(c) ?: return false; if (!clickNode(n)) return false; Thread.sleep(80) }
        Thread.sleep(250)
        if (locked()) {   // some phones need the Enter key
            for (r in allRoots()) {
                val n = walk(r) { x -> val t = (x.contentDescription?.toString() ?: x.text?.toString() ?: "").lowercase(); t == "enter" || t == "ok" || t == "ঠিক আছে" }
                if (n != null && clickNode(n)) break
            }
            Thread.sleep(500)
        }
        return !locked()
    }

    companion object { @Volatile var instance: AssistService? = null }
}
