package com.mhx.voice

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Route 1 (works for Telegram / WhatsApp / games, any chipset):
 *   [real mic + voice file] --mixed here--> stdin of PolicyHelper (root/Shizuku) --> AudioPolicy mix --> every app's microphone.
 * While armed the helper owns the "microphone" of other apps, so this class keeps feeding it the REAL mic as well,
 * otherwise the other person would hear silence between voices.
 * If the helper dies (or this app dies) the policy is removed by the system and the normal mic is back.
 */
object PolicyRoute {
    @Volatile var ready = false
    @Volatile var rate = 48000
    @Volatile var ch = 1
    @Volatile var micOn = false
    @Volatile var uidExcluded = true
    @Volatile var armMs = 0L
    @Volatile var error = ""
    @Volatile private var lastFail = 0L
    @Volatile private var proc: Process? = null
    @Volatile var muteMicWhilePlaying = true
    val log = StringBuffer()

    private val lock = Any()
    private val vl = Any()
    private var voice: ShortArray? = null
    private var vpos = 0
    private var vEnd: ((String?) -> Unit)? = null
    private val cache = HashMap<String, ShortArray>()

    /** Starts the privileged helper. Returns null when ready, otherwise a short reason. Never blocks longer than ~9 s. */
    fun arm(ctx: Context, mode: String, force: Boolean = false): String? {
        synchronized(lock) {
            if (ready && proc != null) return null
            if (!force && System.currentTimeMillis() - lastFail < 60_000 && error.isNotEmpty()) return error
            return armLocked(ctx, mode)
        }
    }

    private fun armLocked(ctx: Context, mode: String): String? {
        val t0 = System.currentTimeMillis()
        log.setLength(0); error = ""
        val fail = { e: String -> error = e; lastFail = System.currentTimeMillis(); e }
        val apk = ctx.applicationInfo.sourceDir
        val cmd = "CLASSPATH='$apk' exec app_process /system/bin com.mhx.voice.PolicyHelper ${android.os.Process.myUid()}"
        val p = Priv.start(cmd, mode) ?: return fail("could not start the helper ($mode)")
        val latch = CountDownLatch(1)
        val res = arrayOf("")
        Thread {
            try {
                p.inputStream.bufferedReader().forEachLine { l ->
                    log.append(l).append('\n')
                    if (log.length > 8000) log.delete(0, 3000)
                    if (l.startsWith("READY ")) {
                        val t = l.trim().split(" ")
                        rate = t.getOrNull(1)?.toIntOrNull() ?: 48000
                        ch = t.getOrNull(2)?.toIntOrNull() ?: 1
                        uidExcluded = t.getOrNull(3) != "0"
                        res[0] = "OK"; latch.countDown()
                    } else if (l.startsWith("FAIL")) { res[0] = l; latch.countDown() }
                }
            } catch (_: Throwable) {}
            if (res[0].isEmpty()) res[0] = "helper exited: " + log.toString().trim().lines().lastOrNull().orEmpty().take(100)
            latch.countDown()
            if (proc === p) { ready = false; proc = null }
        }.start()
        if (!latch.await(9, TimeUnit.SECONDS)) { try { p.destroy() } catch (_: Throwable) {}; return fail("helper timeout") }
        if (res[0] != "OK") { try { p.destroy() } catch (_: Throwable) {}; return fail(res[0]) }
        proc = p
        ready = true
        armMs = System.currentTimeMillis() - t0
        startPump(ctx, p)
        return null
    }

    private fun startPump(ctx: Context, p: Process) {
        val r = rate; val c = ch
        Thread {
            val frames = r / 50
            val mic = ShortArray(frames)
            val bytes = ByteArray(frames * c * 2)
            var rec: AudioRecord? = null
            try {
                if (ctx.checkSelfPermission("android.permission.RECORD_AUDIO") == PackageManager.PERMISSION_GRANTED && uidExcluded) {
                    val min = AudioRecord.getMinBufferSize(r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    val a = AudioRecord(MediaRecorder.AudioSource.MIC, r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, frames * 8))
                    if (a.state == AudioRecord.STATE_INITIALIZED) { a.startRecording(); rec = a } else a.release()
                }
            } catch (_: Throwable) { rec = null }
            micOn = rec != null
            log.append("APP mic=").append(if (micOn) "on" else "off").append('\n')
            val os = p.outputStream
            var next = System.nanoTime()
            try {
                while (proc === p) {
                    var n = 0
                    if (rec != null) n = try { rec.read(mic, 0, frames) } catch (_: Throwable) { -1 }
                    if (n < frames) java.util.Arrays.fill(mic, maxOf(0, n), frames, 0.toShort())
                    if (n <= 0) {            // no real mic data -> keep real-time pace ourselves
                        next += 20_000_000L
                        val wait = (next - System.nanoTime()) / 1_000_000L
                        if (wait > 0) Thread.sleep(wait) else next = System.nanoTime()
                    }
                    var v: ShortArray?; var vp: Int
                    synchronized(vl) { v = voice; vp = vpos }
                    val cur = v
                    val muteMic = cur != null && muteMicWhilePlaying
                    var pos = vp
                    for (i in 0 until frames) {
                        var s = if (muteMic) 0 else mic[i].toInt()
                        if (cur != null && pos < cur.size) { s += cur[pos].toInt(); pos++ }
                        if (s > 32767) s = 32767 else if (s < -32768) s = -32768
                        for (k in 0 until c) { val o = (i * c + k) * 2; bytes[o] = s.toByte(); bytes[o + 1] = (s shr 8).toByte() }
                    }
                    var done = false
                    var cb: ((String?) -> Unit)? = null
                    if (cur != null) synchronized(vl) {
                        if (voice === cur) {
                            vpos = pos
                            if (pos >= cur.size) { voice = null; cb = vEnd; vEnd = null; done = true }
                        }
                    }
                    os.write(bytes); os.flush()
                    if (done) try { cb?.invoke(null) } catch (_: Throwable) {}
                }
            } catch (t: Throwable) {
                log.append("APP pump stopped: ").append(t.javaClass.simpleName).append('\n')
            } finally {
                try { rec?.stop() } catch (_: Throwable) {}
                try { rec?.release() } catch (_: Throwable) {}
                micOn = false
                if (proc === p) { ready = false; proc = null }
            }
        }.also { it.isDaemon = true; it.name = "mhx-pump" }.start()
    }

    /** Starts mixing the voice into the microphone. Returns an error text or null. onEnd(null) when it finished by itself. */
    fun inject(ctx: Context, v: Voice, onEnd: (String?) -> Unit): String? {
        if (!ready) return "AudioPolicy route is not active"
        return try {
            val f = VoiceStore.wav(ctx, v.id)
            val key = v.id + "_" + rate + "_" + f.lastModified()
            val pcm = synchronized(cache) { cache.getOrPut(key) { Wav.convert(Wav.read(f), rate, 1) } }
            synchronized(vl) { voice = null; vpos = 0; vEnd = onEnd; voice = pcm }
            null
        } catch (t: Throwable) { "Voice load failed: " + (t.message ?: t.javaClass.simpleName) }
    }

    fun stopVoice() { synchronized(vl) { voice = null; vEnd = null; vpos = 0 } }

    fun disarm() {
        stopVoice()
        val p = proc
        proc = null; ready = false
        try { p?.outputStream?.close() } catch (_: Throwable) {}   // helper sees EOF -> removes the policy and exits
        try { p?.destroy() } catch (_: Throwable) {}
    }

    fun summary(): String =
        if (ready) "Mic route: AudioPolicy ✓ ($rate Hz, $ch ch, ${armMs} ms" + (if (micOn) ", real mic mixed" else ", real mic OFF") + ")"
        else "AudioPolicy unavailable: " + error.take(110)
}
