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
            // fallback = the phone speaker plays the voice loudly and the mic hears it (used only when the injection route fails)
            fun fallback(e: String) {
                if (local || !Inject.fallbackEnabled(ctx) || gen != g) { lastError = e; ended(g, "inject"); return }
                lastError = "$e → speaker fallback"
                synchronized(this) { active.add("local") }
                startLocal(ctx, v, g, true)
                ended(g, "inject")
                fire()
            }
            if (gen != g) return@Thread                      // stop was pressed before this thread even started
            val err = try { Inject.play(ctx, v) { e -> if (e != null) fallback(e) else ended(g, "inject") } } catch (t: Throwable) { t.message ?: "error" }
            if (gen != g) { try { Inject.stop(ctx) } catch (_: Throwable) {}; return@Thread }   // stop was pressed while it was starting
            if (err != null) fallback(err)
        }.start()
        fire()
    }

    private fun startLocal(ctx: Context, v: Voice, g: Int, mic: Boolean = false) {
        try {
            val p = MediaPlayer()
            val usage = if (mic) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA
            val ct = if (mic) AudioAttributes.CONTENT_TYPE_SPEECH else AudioAttributes.CONTENT_TYPE_MUSIC
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(usage).setContentType(ct).build())
            p.setDataSource(VoiceStore.wav(ctx, v.id).absolutePath)
            if (mic) try {
                val a = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                a.setStreamVolume(android.media.AudioManager.STREAM_VOICE_CALL, a.getStreamMaxVolume(android.media.AudioManager.STREAM_VOICE_CALL), 0)
                a.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, a.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC), 0)
            } catch (_: Throwable) {}
            p.setVolume(if (mic) 1f else volume, if (mic) 1f else volume)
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
