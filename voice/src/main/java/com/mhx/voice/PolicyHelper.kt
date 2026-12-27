package com.mhx.voice

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.os.Build
import android.os.Looper

/**
 * Runs in a PRIVILEGED process (root or Shizuku shell), started by the app with:
 *   CLASSPATH=<base.apk> app_process /system/bin com.mhx.voice.PolicyHelper <appUid>
 *
 * It registers an Android "AudioPolicy" mix that captures every app's MICROPHONE recording
 * (MIC / VOICE_COMMUNICATION / CAMCORDER / VOICE_RECOGNITION ...) except the MHX app itself,
 * and feeds them the PCM that the app writes to this process' stdin (real mic + voice, mixed by the app).
 * This works on Qualcomm / MediaTek / Exynos alike because it lives above the hardware.
 *
 * Everything touching hidden APIs is reflection, so one build runs on Android 10 .. 16.
 * stdout protocol:  "LOG ..." diagnostics, then "READY <rate> <channels> <uidExcluded 0|1>" or "FAIL <reason>".
 * When stdin closes (app died / disarmed) the policy is removed again, so the real mic is never left hijacked.
 */
object PolicyHelper {
    private const val ROUTE_FLAG_LOOP_BACK = 2
    private val PRESETS = intArrayOf(1, 5, 6, 7, 9, 10)   // MIC, CAMCORDER, VOICE_RECOGNITION, VOICE_COMMUNICATION, UNPROCESSED, VOICE_PERFORMANCE

    private fun out(s: String) { println(s); System.out.flush() }
    private fun why(t: Throwable): String {
        var e: Throwable = t
        var i = 0
        while (e.cause != null && e.cause !== e && i++ < 8) e = e.cause!!
        return e.javaClass.simpleName + ": " + (e.message ?: "")
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val uid = args.getOrNull(0)?.toIntOrNull() ?: -1
        val always = args.getOrNull(1) == "always"
        try { run(uid, always) } catch (t: Throwable) { out("FAIL " + why(t)) }
        System.out.flush()
        Runtime.getRuntime().halt(0)
    }

    // ---------------------------------------------------------------- context (same trick scrcpy uses on shell)
    private fun fld(c: Class<*>, n: String) = c.getDeclaredField(n).also { it.isAccessible = true }

    private fun systemContext(): Context {
        try { Looper.prepareMainLooper() } catch (_: Throwable) {}
        val atc = Class.forName("android.app.ActivityThread")
        val ctor = atc.getDeclaredConstructor().also { it.isAccessible = true }
        val at = ctor.newInstance()
        try { fld(atc, "sCurrentActivityThread").set(null, at) } catch (t: Throwable) { out("LOG sCurrentActivityThread: " + why(t)) }
        try { fld(atc, "mSystemThread").setBoolean(at, true) } catch (t: Throwable) { out("LOG mSystemThread: " + why(t)) }
        try {   // a bound "app" so that AttributionSource / opPackageName is not null (needed on Android 12+)
            val bd = Class.forName("android.app.ActivityThread\$AppBindData")
            val bdc = bd.getDeclaredConstructor().also { it.isAccessible = true }
            val data = bdc.newInstance()
            val ai = ApplicationInfo(); ai.packageName = "com.android.shell"
            fld(bd, "appInfo").set(data, ai)
            fld(atc, "mBoundApplication").set(at, data)
        } catch (t: Throwable) { out("LOG appBindData: " + why(t)) }
        val ctx = atc.getDeclaredMethod("getSystemContext").also { it.isAccessible = true }.invoke(at) as Context
        try {
            val m = Class.forName("android.app.Instrumentation").getDeclaredMethod("newApplication", Class::class.java, Context::class.java)
            val app = m.invoke(null, Application::class.java, ctx)
            fld(atc, "mInitialApplication").set(at, app)
        } catch (t: Throwable) { out("LOG initialApplication: " + why(t)) }
        return ctx
    }

    private fun constInt(c: Class<*>, name: String, def: Int): Int =
        try { fld(c, name).getInt(null) } catch (_: Throwable) { def }

    // ---------------------------------------------------------------- policy
    private class Built(val policy: Any, val mix: Any, val track: AudioTrack, val uidExcluded: Boolean)

    private fun capturePreset(p: Int): AudioAttributes {
        val b = AudioAttributes.Builder()
        val m = AudioAttributes.Builder::class.java.declaredMethods.firstOrNull { it.name == "setInternalCapturePreset" }
            ?: AudioAttributes.Builder::class.java.declaredMethods.firstOrNull { it.name == "setCapturePreset" }
            ?: throw NoSuchMethodException("AudioAttributes.Builder.setCapturePreset")
        m.isAccessible = true
        m.invoke(b, p)
        return b.build()
    }

    private fun build(ctx: Context, am: AudioManager, uid: Int, rate: Int, ch: Int, inMask: Boolean): Built {
        val ruleCls = Class.forName("android.media.audiopolicy.AudioMixingRule")
        val rbC = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
        val rb = rbC.getDeclaredConstructor().newInstance()
        val rulePreset = constInt(ruleCls, "RULE_MATCH_ATTRIBUTE_CAPTURE_PRESET", 2)
        val ruleUid = constInt(ruleCls, "RULE_MATCH_UID", 4)

        val addMix = rbC.methods.firstOrNull { it.name == "addMixRule" && it.parameterTypes.size == 2 }
        val addRule = rbC.methods.firstOrNull { it.name == "addRule" && it.parameterTypes.size == 2 }
        var added = 0
        for (p in PRESETS) {
            try {
                val attrs = capturePreset(p)
                if (addMix != null) addMix.invoke(rb, rulePreset, attrs) else addRule!!.invoke(rb, attrs, rulePreset)
                added++
            } catch (t: Throwable) { out("LOG preset $p skipped: " + why(t)) }
        }
        if (added == 0) throw IllegalStateException("no capture-preset rule could be added")

        // keep the MHX app itself out of the mix, otherwise its own real-mic recording would be hijacked too
        var excluded = false
        if (uid >= 0) {
            try {
                val ex = rbC.methods.firstOrNull { it.name == "excludeMixRule" && it.parameterTypes.size == 2 }
                if (ex != null) { ex.invoke(rb, ruleUid, uid); excluded = true }
            } catch (t: Throwable) { out("LOG excludeMixRule: " + why(t)) }
            if (!excluded) try {
                addMix!!.invoke(rb, ruleUid or 0x8000, uid); excluded = true
            } catch (t: Throwable) { out("LOG exclude uid fallback: " + why(t)) }
        }
        // the helper records the real mic for clone voice, so it must stay outside the mix too
        try {
            val ex = rbC.methods.firstOrNull { it.name == "excludeMixRule" && it.parameterTypes.size == 2 }
            if (ex != null) ex.invoke(rb, ruleUid, android.os.Process.myUid()) else addMix!!.invoke(rb, ruleUid or 0x8000, android.os.Process.myUid())
            selfExcluded = true
        } catch (t: Throwable) { out("LOG exclude helper: " + why(t)) }
        val rule = rbC.getMethod("build").invoke(rb)

        val mask = if (inMask) (if (ch == 1) AudioFormat.CHANNEL_IN_MONO else AudioFormat.CHANNEL_IN_STEREO)
                   else (if (ch == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO)
        val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(mask).build()

        val mixCls = Class.forName("android.media.audiopolicy.AudioMix")
        val mbC = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
        val mb = mbC.getConstructor(ruleCls).newInstance(rule)
        mbC.getMethod("setFormat", AudioFormat::class.java).invoke(mb, fmt)
        mbC.getMethod("setRouteFlags", Int::class.javaPrimitiveType).invoke(mb, constInt(mixCls, "ROUTE_FLAG_LOOP_BACK", ROUTE_FLAG_LOOP_BACK))
        val mix = mbC.getMethod("build").invoke(mb)!!

        val polCls = Class.forName("android.media.audiopolicy.AudioPolicy")
        val pbC = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
        val pb = pbC.getConstructor(Context::class.java).newInstance(ctx)
        pbC.getMethod("addMix", mixCls).invoke(pb, mix)
        val policy = pbC.getMethod("build").invoke(pb)!!

        val reg = AudioManager::class.java.getMethod("registerAudioPolicy", polCls).invoke(am, policy) as Int
        if (reg != 0) throw IllegalStateException("registerAudioPolicy returned $reg (permission MODIFY_AUDIO_ROUTING missing?)")
        try {
            val track = polCls.getMethod("createAudioTrackSource", mixCls).invoke(policy, mix) as AudioTrack
            try { track.setBufferSizeInFrames(rate / 10) } catch (_: Throwable) {}   // 100 ms: enough to ride out jitter
            track.play()
            return Built(policy, mix, track, excluded)
        } catch (t: Throwable) {
            unregister(am, policy)
            throw t
        }
    }

    // ---------------------------------------------------------------- live voice changer
    private var selfExcluded = false
    private var audio: AudioManager? = null
    @Volatile private var liveOn = false
    @Volatile private var liveFemale = true
    private var liveThread: Thread? = null

    private fun openMic(source: Int, rate: Int): AudioRecord? = try {
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate / 10))
        if (r.state == AudioRecord.STATE_INITIALIZED) {
            // these sources do not point at the mic by themselves -> pin the built-in mic
            val builtIn = audio?.getDevices(AudioManager.GET_DEVICES_INPUTS)?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
            out("LOG source $source pin mic=" + (builtIn != null && r.setPreferredDevice(builtIn)))
            r.startRecording()
            out("LOG source $source routed type=" + r.routedDevice?.type)
            if (r.recordingState == AudioRecord.RECORDSTATE_RECORDING) r else { r.release(); null }
        } else { r.release(); null }
    } catch (t: Throwable) { out("LOG mic source $source: " + why(t)); null }

    private fun startLive(track: AudioTrack, rate: Int, ch: Int) {
        if (liveThread?.isAlive == true) return
        liveOn = true
        liveThread = Thread {
            // Only "virtual" sources (1997 echo reference, 1998 radio tuner): Android never silences them, and they never
            // silence the other app's recorder. A normal source (MIC, UNPROCESSED ...) makes WhatsApp / Telegram record silence.
            val sources = intArrayOf(1997, 1998)
            var idx = 0
            var rec: AudioRecord? = null
            while (rec == null && idx < sources.size) rec = openMic(sources[idx++], rate)
            if (rec == null) { out("FAILLIVE Root/Shizuku process could not open the microphone"); return@Thread }
            out("LIVEOK " + sources[idx - 1])
            val frames = rate / 50
            val mic = ShortArray(frames)
            val bytes = ByteArray(frames * ch * 2)
            var changer: VoiceChanger? = null
            var female = liveFemale
            var sent = 0L
            var silent = 0
            var peak = 0
            try {
                while (liveOn) {
                    val n = rec!!.read(mic, 0, frames)
                    if (n <= 0) { out("FAILLIVE microphone read error $n"); break }
                    var pk = 0
                    for (i in 0 until n) pk = maxOf(pk, Math.abs(mic[i].toInt()))
                    peak = maxOf(peak, pk)
                    silent = if (pk == 0) silent + 1 else 0
                    if (silent >= 75 && idx < sources.size) {          // 1.5 s of pure silence -> try the next source
                        val next = openMic(sources[idx++], rate)
                        if (next != null) { rec!!.release(); rec = next; out("LOG silent, switched to source " + sources[idx - 1]) }
                        silent = 0
                        continue
                    }
                    var c = changer
                    if (c == null || female != liveFemale) { female = liveFemale; c = VoiceChanger(rate, if (female) 1 else 2); changer = c }
                    c.process(mic, n)
                    for (i in 0 until n) for (k in 0 until ch) {
                        val o = (i * ch + k) * 2
                        bytes[o] = mic[i].toInt().toByte(); bytes[o + 1] = (mic[i].toInt() shr 8).toByte()
                    }
                    val w = track.write(bytes, 0, n * ch * 2)
                    if (w < 0) { out("FAILLIVE cannot feed the other app ($w)"); break }
                    if (++sent % 25 == 0L) { out("METER $peak $sent"); peak = 0 }
                }
            } catch (t: Throwable) { out("FAILLIVE " + why(t)) }
            try { rec?.stop() } catch (_: Throwable) {}
            try { rec?.release() } catch (_: Throwable) {}
        }.also { it.start() }
    }

    private fun stopLive() {
        liveOn = false
        try { liveThread?.join(1000) } catch (_: Throwable) {}
        liveThread = null
    }

    private fun unregister(am: AudioManager, policy: Any) {
        try {
            val m = AudioManager::class.java.methods.firstOrNull { it.name == "unregisterAudioPolicyAsync" && it.parameterTypes.size == 1 }
                ?: AudioManager::class.java.methods.firstOrNull { it.name == "unregisterAudioPolicy" && it.parameterTypes.size == 1 }
            m?.invoke(am, policy)
        } catch (_: Throwable) {}
    }

    private fun run(uid: Int, always: Boolean) {
        val t0 = System.currentTimeMillis()
        val ctx = systemContext()
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio = am
        out("LOG sdk=" + Build.VERSION.SDK_INT + " device=" + Build.MANUFACTURER + " " + Build.MODEL + " hw=" + Build.HARDWARE + " uid=" + android.os.Process.myUid())

        // (rate, channels, input-style mask?)  - tried in this order until one registers; every failure is logged for the diagnostic report
        val tries = listOf(
            Triple(48000, 1, true), Triple(48000, 1, false), Triple(48000, 2, true), Triple(48000, 2, false),
            Triple(44100, 1, true), Triple(44100, 1, false), Triple(16000, 1, true), Triple(16000, 1, false)
        )
        var built: Built? = null
        var rate = 48000; var ch = 1; var inM = true
        for ((r, c, inMask) in tries) {
            try {
                built = build(ctx, am, uid, r, c, inMask)
                rate = r; ch = c; inM = inMask
                out("LOG ok: rate=$r ch=$c " + (if (inMask) "IN" else "OUT") + " mask")
                break
            } catch (t: Throwable) {
                out("LOG try rate=$r ch=$c " + (if (inMask) "IN" else "OUT") + " failed: " + why(t))
                // a permission failure will not change with another format -> stop early
                if (why(t).contains("MODIFY_AUDIO_ROUTING") || why(t).contains("SecurityException")) break
            }
        }
        if (built == null) { out("FAIL no AudioPolicy configuration worked on this phone"); return }

        var cur: Built? = built
        // Player: keeps a small cushion (40 ms) so that late frames do not become audible gaps
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            var dry = true
            var werr = false
            while (true) {
                try {
                    val frame = queue.poll(40, java.util.concurrent.TimeUnit.MILLISECONDS)
                    if (frame == null) { dry = true; continue }
                    if (dry) {
                        var waited = 0
                        while (queue.size < 3 && waited++ < 15) Thread.sleep(4)
                        dry = false
                    }
                    var done = 0
                    var tries = 0
                    while (done < frame.size && tries++ < 100) {
                        val w = synchronized(trackLock) { cur?.track?.write(frame, done, frame.size - done, AudioTrack.WRITE_NON_BLOCKING) ?: -1 }
                        if (w < 0) {
                            if (cur != null && !werr) { werr = true; out("LOG track.write error $w") }
                            break
                        }
                        done += w
                        if (done < frame.size) Thread.sleep(3)
                    }
                } catch (t: Throwable) { dry = true }
            }
        }.apply { isDaemon = true }.start()

        fun release() {
            stopLive()
            queue.clear()
            val b = cur ?: return
            cur = null
            synchronized(trackLock) {                       // never release while the player is writing
                try { b.track.stop() } catch (_: Throwable) {}
                try { b.track.release() } catch (_: Throwable) {}
            }
            unregister(am, b.policy)
        }
        // "auto": the policy only exists while the app asks for it (voice playing) -> the normal mic works the rest of the time
        val excl = built.uidExcluded
        if (!always) release()
        out("READY $rate $ch " + (if (excl) 1 else 0) + " " + (System.currentTimeMillis() - t0))

        // stdin protocol, one tag byte each:  0 = a 20 ms PCM frame follows | 1 = activate policy | 2 = deactivate policy
        val buf = ByteArray(rate / 100 * ch * 2)
        val inp = System.`in`
        val queue = java.util.concurrent.LinkedBlockingQueue<ByteArray>()
        val trackLock = Any()
        try {
            while (true) {
                val tag = inp.read()
                if (tag < 0) return
                when (tag) {
                    0 -> {
                        var off = 0
                        while (off < buf.size) {
                            val n = inp.read(buf, off, buf.size - off)
                            if (n < 0) return
                            off += n
                        }
                        val b = cur
                        // never queue up old speech: drop frames while a backlog is waiting, and never block on the track
                        if (b != null) {                              // hand over to the player thread, never wait here
                            queue.offer(buf.copyOf())
                            while (queue.size > 20) queue.poll()      // > 200 ms behind: forget the oldest
                        }
                    }
                    1 -> {
                        if (cur == null) {
                            try { cur = build(ctx, am, uid, rate, ch, inM); out("ACTIVE") }
                            catch (t: Throwable) { out("FAIL2 " + why(t)) }
                        } else out("ACTIVE")
                    }
                    2 -> { release(); out("IDLE") }
                    3 -> {
                        liveFemale = inp.read() == 1
                        val b = cur
                        if (b == null) out("FAILLIVE policy is not active") else startLive(b.track, rate, ch)
                    }
                    4 -> stopLive()
                }
            }
        } finally {
            release()
        }
    }
}
