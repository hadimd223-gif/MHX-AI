package com.mhx.voice

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Reads nothing from the screen. It exists because Android lets an app with an enabled accessibility service
 * record the mic (VOICE_RECOGNITION) together with another app, without silencing that app.
 */
class MicService : AccessibilityService() {
    companion object { @Volatile var on = false }
    override fun onServiceConnected() { on = true }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(i: android.content.Intent?): Boolean { on = false; return super.onUnbind(i) }
}
