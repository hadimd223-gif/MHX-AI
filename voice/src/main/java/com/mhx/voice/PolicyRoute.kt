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
 *
 * AUTO mode (default): the helper process stays alive but the AudioPolicy is only registered while a voice is playing
 * (+ a short tail). The rest of the time NO policy exists, so other apps hear your real microphone directly.
 * ALWAYS mode (pref cfg_always): policy stays registered and the real mic is passed through by this class.
 */
object PolicyRoute {
    @Volatile var ready = false
    @Volatile var rate = 48000
    @Volatile var ch = 1
    @Volatile var micOn = false
    @Volatile var uidExcluded = true
    @Volatile var armMs = 0L
    @Volatile var error = ""
    @Volatile var always = false
    @Volatile var muteMicWhilePlaying = true
    @Volatile private var lastFail = 0L
    @Volatile private var proc: Process? = null
    @Volatile private var pumping = false
    @Volatile private var actLatch: CountDownLatch? = null
    @Volatile private var actErr = ""
    @Volatile private var stopGen = 0      // bumped by every stop; a start that began before a stop must not play
    @Volatile private var cutNow = false   // stop pressed -> remove the policy immediately (no 0.5 s tail)
    val log = StringBuffer()

    // ---- live "clone voice": the privileged helper itself records the mic, changes it and feeds the other apps
    @Volatile var live = false
    @Volatile var preset = 1
    @Volatile private var liveThread: Thread? = null
    @Volatile var peakNow = 0
    @Volatile var sentFrames = 0L
    @Volatile var onLiveEnd: ((String) -> Unit)? = null
    @Volatile private var liveLatch: CountDownLatch? = null
    @Volatile private var liveErr = ""

    private fun send(vararg b: Int): Boolean = try {
        val os = proc!!.outputStream
        synchronized(sess) { os.write(ByteArray(b.size) { b[it].toByte() }); os.flush() }
        true
    } catch (_: Throwable) { false }

    private fun enableMicService(ctx: Context, mode: String): Boolean {
        if (MicService.on) return true
        val me = ctx.packageName + "/com.mhx.voice.MicService"
        Priv.run("c=$(settings get secure enabled_accessibility_services); case \"${'$'}c\" in *$me*) ;; null|'') settings put secure enabled_accessibility_services $me ;; " +
            "*) settings put secure enabled_accessibility_services \"${'$'}c:$me\" ;; esac; settings put secure accessibility_enabled 1", mode, 8000)
        var i = 0
        while (!MicService.on && i++ < 40) Thread.sleep(100)
        return MicService.on
    }

    fun startLive(ctx: Context, asPreset: Int): String? {
        val p = proc
        if (!ready || p == null) return "AudioPolicy route is not active: " + error.take(90)
        if (!uidExcluded) return "This phone cannot keep MHX VOICE out of the mic route"
        if (ctx.checkSelfPermission("android.permission.RECORD_AUDIO") != PackageManager.PERMISSION_GRANTED) return "Allow the microphone permission in the app first"
        if (!enableMicService(ctx, Inject.mode)) return "Settings > Accessibility > M H X VOICE চালু করুন, তারপর আবার Start চাপুন"
        stopVoice()
        var i = 0
        while (pumping && i++ < 100) Thread.sleep(20)
        val r = rate; val c = ch
        val frames = r / 100
        val rec = try {
            val min = AudioRecord.getMinBufferSize(r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, frames * 8))
        } catch (t: Throwable) { return "Could not open the microphone: " + t.message }
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return "Could not open the microphone" }
        synchronized(sess) {
            val active = CountDownLatch(1)
            actErr = ""; actLatch = active
            if (!send(1)) { rec.release(); return "helper pipe closed" }
            if (!active.await(3, TimeUnit.SECONDS) || actErr.isNotEmpty()) { rec.release(); return "policy activation failed $actErr" }
        }
        preset = asPreset; sentFrames = 0L; peakNow = 0; live = true
        liveThread = Thread {
            val mic = ShortArray(frames)
            val bytes = ByteArray(1 + frames * c * 2)
            var changer: VoiceChanger? = null
            var cur = preset
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
                rec.startRecording()
                while (live && proc === p) {
                    val n = rec.read(mic, 0, frames)
                    if (n <= 0) { liveFailed("Microphone read error $n"); break }
                    if (n < frames) java.util.Arrays.fill(mic, n, frames, 0.toShort())
                    var peak = 0
                    for (s in mic) peak = maxOf(peak, Math.abs(s.toInt()))
                    peakNow = peak
                    var v = changer
                    if (v == null || cur != preset) { cur = preset; v = VoiceChanger(r, cur); changer = v }
                    v.process(mic, frames)
                    for (k in 0 until frames) for (j in 0 until c) {
                        val o = 1 + (k * c + j) * 2
                        bytes[o] = mic[k].toInt().toByte(); bytes[o + 1] = (mic[k].toInt() shr 8).toByte()
                    }
                    synchronized(sess) { p.outputStream.write(bytes); p.outputStream.flush() }
                    sentFrames++
                }
            } catch (t: Throwable) { liveFailed("Live voice stopped: " + t.javaClass.simpleName) }
            try { rec.stop() } catch (_: Throwable) {}
            rec.release()
        }.also { it.isDaemon = true; it.start() }
        return null
    }

    fun stopLive() {
        live = false
        try { liveThread?.join(1000) } catch (_: Throwable) {}
        liveThread = null
        send(2)
    }

    private fun liveFailed(why: String) {
        if (!live) return
        live = false
        onLiveEnd?.invoke(why)
    }

    private const val TAIL_MS = 500L
    private val lock = Any()
    private val sess = Any()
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
        val cmd = "CLASSPATH='$apk' exec app_process /system/bin com.mhx.voice.PolicyHelper ${android.os.Process.myUid()} ${if (always) "always" else "auto"}"
        val p = Priv.start(cmd, mode) ?: return fail("could not start the helper ($mode)")
        val latch = CountDownLatch(1)
        val res = arrayOf("")
        Thread {
            try {
                p.inputStream.bufferedReader().forEachLine { l ->
                    if (l.startsWith("METER ")) {
                        val t = l.split(" ")
                        peakNow = t.getOrNull(1)?.toIntOrNull() ?: 0
                        sentFrames = t.getOrNull(2)?.toLongOrNull() ?: 0L
                        return@forEachLine
                    }
                    log.append(l).append('\n')
                    if (l.startsWith("LIVEOK")) liveLatch?.countDown()
                    else if (l.startsWith("FAILLIVE")) { liveErr = l.removePrefix("FAILLIVE "); liveLatch?.countDown(); liveFailed(liveErr) }
                    if (log.length > 8000) log.delete(0, 3000)
                    if (l.startsWith("READY ")) {
                        val t = l.trim().split(" ")
                        rate = t.getOrNull(1)?.toIntOrNull() ?: 48000
                        ch = t.getOrNull(2)?.toIntOrNull() ?: 1
                        uidExcluded = t.getOrNull(3) != "0"
                        res[0] = "OK"; latch.countDown()
                    } else if (l.startsWith("FAIL2")) { actErr = l; actLatch?.countDown() }
                    else if (l.startsWith("FAIL")) { res[0] = l; latch.countDown() }
                    else if (l.startsWith("ACTIVE")) { actErr = ""; actLatch?.countDown() }
                }
            } catch (_: Throwable) {}
            if (res[0].isEmpty()) res[0] = "helper exited: " + log.toString().trim().lines().lastOrNull().orEmpty().take(100)
            latch.countDown()
            actErr = "helper exited"; actLatch?.countDown()
            liveErr = "helper exited"; liveLatch?.countDown()
            if (proc === p) { ready = false; proc = null; pumping = false; liveFailed("Mic helper stopped") }
        }.also { it.isDaemon = true }.start()
        if (!latch.await(9, TimeUnit.SECONDS)) { try { p.destroy() } catch (_: Throwable) {}; return fail("helper timeout") }
        if (res[0] != "OK") { try { p.destroy() } catch (_: Throwable) {}; return fail(res[0]) }
        proc = p
        ready = true
        armMs = System.currentTimeMillis() - t0
        if (always) { pumping = true; startPump(ctx, p) }
        return null
    }

    /** AUTO mode: asks the helper to register the policy and starts feeding it. */
    private fun beginSession(ctx: Context, p: Process): String? {
        val l = CountDownLatch(1)
        actErr = ""; actLatch = l
        try { p.outputStream.write(1); p.outputStream.flush() } catch (t: Throwable) { return "helper pipe closed" }
        if (!l.await(3, TimeUnit.SECONDS)) return "policy activation timeout"
        if (actErr.isNotEmpty()) return actErr
        pumping = true
        startPump(ctx, p)
        try { Thread.sleep(150) } catch (_: Throwable) {}   // pre-roll: let the apps' recorders attach before the voice starts
        return null
    }

    private fun startPump(ctx: Context, p: Process) {
        val r = rate; val c = ch
        Thread {
            val frames = r / 100
            val mic = ShortArray(frames)
            val bytes = ByteArray(1 + frames * c * 2)       // [0] = tag 0 (PCM frame)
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
            var lastBusy = System.currentTimeMillis()
            var broken = false
            try {
                while (proc === p) {
                    var n = 0
                    if (rec != null) n = try { rec.read(mic, 0, frames) } catch (_: Throwable) { -1 }
                    if (n < frames) java.util.Arrays.fill(mic, maxOf(0, n), frames, 0.toShort())
                    if (n <= 0) {            // no real mic data -> keep real-time pace ourselves
                        next += 10_000_000L
                        val wait = (next - System.nanoTime()) / 1_000_000L
                        if (wait > 0) Thread.sleep(wait) else next = System.nanoTime()
                    }
                    var v: ShortArray?; var vp: Int
                    synchronized(vl) { v = voice; vp = vpos }
                    val cur = v
                    if (cur != null) lastBusy = System.currentTimeMillis()
                    val muteMic = cur != null && muteMicWhilePlaying
                    var pos = vp
                    for (i in 0 until frames) {
                        var s = if (muteMic) 0 else mic[i].toInt()
                        if (cur != null && pos < cur.size) { s += cur[pos].toInt(); pos++ }
                        if (s > 32767) s = 32767 else if (s < -32768) s = -32768
                        for (k in 0 until c) { val o = 1 + (i * c + k) * 2; bytes[o] = s.toByte(); bytes[o + 1] = (s shr 8).toByte() }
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

                    // AUTO mode: voice finished a moment ago -> remove the policy, the real mic works normally again
                    if (!always && (cutNow || System.currentTimeMillis() - lastBusy > TAIL_MS)) {
                        var stop = false
                        synchronized(sess) {
                            synchronized(vl) { if (voice == null) stop = true }
                            if (stop) { try { os.write(2); os.flush() } catch (_: Throwable) {}; pumping = false }
                        }
                        if (stop) break
                    }
                }
            } catch (t: Throwable) {
                broken = true
                log.append("APP pump stopped: ").append(t.javaClass.simpleName).append('\n')
            } finally {
                try { rec?.stop() } catch (_: Throwable) {}
                try { rec?.release() } catch (_: Throwable) {}
                micOn = false
                if (broken && proc === p) { ready = false; proc = null }
                if (broken || always) pumping = false
            }
        }.also { it.isDaemon = true; it.name = "mhx-pump" }.start()
    }

    /** Starts mixing the voice into the microphone. Returns an error text or null. onEnd(null) when it finished by itself. */
    fun inject(ctx: Context, v: Voice, onEnd: (String?) -> Unit): String? {
        val p = proc
        if (live) return "Stop clone voice first"
        if (!ready || p == null) return "AudioPolicy route is not active"
        return try {
            val f = VoiceStore.wav(ctx, v.id)
            val key = v.id + "_" + rate + "_" + f.lastModified()
            val pcm = synchronized(cache) { cache.getOrPut(key) { Wav.convert(Wav.read(f), rate, 1) } }
            val g = stopGen
            synchronized(sess) {
                if (!always && !pumping) {
                    val e = beginSession(ctx, p)
                    if (e != null) return e
                }
                // the user pressed stop while the policy was still being switched on -> do NOT start the voice
                if (stopGen != g) { cutNow = true; return null }
                synchronized(vl) { voice = null; vpos = 0; vEnd = onEnd; voice = pcm }
                cutNow = false
            }
            null
        } catch (t: Throwable) { "Voice load failed: " + (t.message ?: t.javaClass.simpleName) }
    }

    fun stopVoice() {
        stopGen++
        synchronized(vl) { voice = null; vEnd = null; vpos = 0 }
        if (!always && !live) cutNow = true
    }

    fun disarm() {
        liveFailed("Mic route closed")
        stopVoice()
        val p = proc
        proc = null; ready = false; pumping = false
        try { p?.outputStream?.close() } catch (_: Throwable) {}   // helper sees EOF -> removes the policy and exits
        try { p?.destroy() } catch (_: Throwable) {}
    }

    fun summary(): String =
        if (ready) "Mic route: AudioPolicy ✓ ($rate Hz, $ch ch, ${armMs} ms, " + (if (always) "always on" else "only while a voice plays") + ")"
        else "AudioPolicy unavailable: " + error.take(110)
}
