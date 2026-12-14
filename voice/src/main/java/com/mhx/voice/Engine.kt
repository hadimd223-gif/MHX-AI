package com.mhx.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import java.util.concurrent.CopyOnWriteArrayList

/** One voice plays at a time. Tap again = stop. The overlay can also inject into the microphone (inject = true). */
object Engine {
    @Volatile var current = ""
    @Volatile var lastError = ""
    @Volatile var volume = 1.0f
    val listeners = CopyOnWriteArrayList<(String) -> Unit>()
    private var mp: MediaPlayer? = null
    private val active = HashSet<String>()
    private var gen = 0

    private fun fire() { val c = current; for (l in listeners) try { l(c) } catch (_: Throwable) {} }

    private fun ended(g: Int, which: String) {
        synchronized(this) {
            if (g != gen) return
            active.remove(which)
            if (active.isNotEmpty()) return
            current = ""
        }
        fire()
    }

    fun toggle(ctx: Context, v: Voice, inject: Boolean, local: Boolean) {
        if (current == v.id) { stopAll(ctx); return }
        stopAll(ctx, false)
        val g: Int
        synchronized(this) { gen++; g = gen; current = v.id; lastError = ""; active.clear(); if (local) active.add("local"); if (inject) active.add("inject") }
        if (local) startLocal(ctx, v, g)
        if (inject) Thread {
            val err = try { Inject.play(ctx, v) { e -> if (e != null) lastError = e; ended(g, "inject") } } catch (t: Throwable) { t.message ?: "error" }
            if (err != null) { lastError = err; ended(g, "inject") }
        }.start()
        fire()
    }

    private fun startLocal(ctx: Context, v: Voice, g: Int) {
        try {
            val p = MediaPlayer()
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            p.setDataSource(VoiceStore.wav(ctx, v.id).absolutePath)
            p.setVolume(volume, volume)
            p.setOnCompletionListener { ended(g, "local") }
            p.setOnErrorListener { _, _, _ -> ended(g, "local"); true }
            p.prepare(); p.start()
            mp = p
        } catch (_: Throwable) { ended(g, "local") }
    }

    fun stopAll(ctx: Context, notify: Boolean = true) {
        synchronized(this) { gen++; active.clear(); current = "" }
        try { mp?.stop() } catch (_: Throwable) {}
        try { mp?.release() } catch (_: Throwable) {}
        mp = null
        Inject.stop(ctx)
        if (notify) fire()
    }

    fun applyVolume(v: Float) { volume = v; try { mp?.setVolume(v, v) } catch (_: Throwable) {} }
}
