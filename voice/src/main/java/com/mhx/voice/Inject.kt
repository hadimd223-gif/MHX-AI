package com.mhx.voice

import android.content.Context
import android.media.AudioManager
import java.io.File

/**
 * Sends a voice into the phone's microphone path with Shizuku / root.
 *
 * How: the voice (WAV) is copied to /data/local/tmp and played by the privileged shell straight into the call-uplink mixer
 * ("Incall_Music" route of the audio chip, using tinymix + tinyplay). The real microphone is muted while a voice plays, so only the voice
 * goes into the call. Audio chips differ between phones, so every command can be edited in Shizuku / Root options.
 */
object Inject {
    private const val OLD_PREP = "tinymix set 'Incall_Music Audio Mixer MultiMedia{n}' 1 || tinymix 'Incall_Music Audio Mixer MultiMedia{n}' 1"
    private const val OLD_STOP = "pkill tinyplay; tinymix set 'Incall_Music Audio Mixer MultiMedia{n}' 0 || tinymix 'Incall_Music Audio Mixer MultiMedia{n}' 0"
    const val DEF_PREP = "{tm} set '{ctl}' 1 || {tm} set-value '{ctl}' 1 || {tm} '{ctl}' 1"
    const val DEF_PLAY = "tinyplay {file} -D 0 -d {dev}"
    const val DEF_STOP = "pkill tinyplay; {tm} set '{ctl}' 0 || {tm} set-value '{ctl}' 0 || {tm} '{ctl}' 0"
    const val DEF_FMT = "48000:2"
    private const val DIR = "/data/local/tmp/mhxv"

    @Volatile var connected = false
    @Volatile var mode = ""
    @Volatile var n = 2
    @Volatile var dev = 1
    @Volatile var tm = "tinymix"
    @Volatile var ctl = "Incall_Music Audio Mixer MultiMedia2"
    @Volatile var info = ""
    @Volatile private var cur: Process? = null
    @Volatile private var prevMute: Boolean? = null
    private val pushed = HashSet<String>()

    private fun p(ctx: Context) = ctx.getSharedPreferences("voice", 0)
    fun cfg(ctx: Context, k: String, def: String): String =
        p(ctx).getString("cfg_$k", null)?.takeIf { it.isNotBlank() && it != OLD_PREP && it != OLD_STOP } ?: def
    fun micMuteEnabled(ctx: Context) = p(ctx).getBoolean("cfg_mutemic", true)

    private fun tpl(s: String, file: String = "") = s.replace("{tm}", tm).replace("{ctl}", ctl).replace("{n}", n.toString()).replace("{dev}", dev.toString()).replace("{file}", file)

    /** Returns "OK:<mode>" or "NOPERM". Never blocks longer than a few seconds. */
    fun connect(ctx: Context): String {
        connected = false; info = ""
        val pref = p(ctx).getString("cfg_mode", "auto") ?: "auto"
        val m = when (pref) {
            "shizuku" -> if (Priv.shizukuGranted()) "shizuku" else ""
            "root" -> if (Priv.rootOk(true)) "root" else ""
            else -> if (Priv.shizukuGranted()) "shizuku" else if (Priv.rootOk(true)) "root" else ""
        }
        if (m.isEmpty()) return "NOPERM"
        mode = m
        val sb = StringBuilder()
        val who = Priv.run("id", m, 5000)
        sb.append(who.second.trim().take(80)).append('\n')
        val scan = "for t in tinymix tinymix_stock /vendor/bin/tinymix /system/bin/tinymix /system/vendor/bin/tinymix /vendor/bin/hw/tinymix /odm/bin/tinymix; do " +
            "for a in '' contents 'get-controls'; do o=\$(\$t \$a 2>&1); if echo \"\$o\" | grep -qi 'incall'; then echo \"TM=\$t\"; echo \"\$o\" | grep -i incall | head -n 40; exit 0; fi; done; done; echo NOTM"
        val res = Priv.run(scan, m, 15000).second
        val tmLine = Regex("TM=(\\S+)").find(res)
        val names = Regex("(Incall_Music\\w* Audio Mixer MultiMedia(\\d+))", RegexOption.IGNORE_CASE).findAll(res).toList()
        val pick = names.firstOrNull { !it.groupValues[1].contains("_") } ?: names.firstOrNull()
        if (pick != null) {
            tm = tmLine?.groupValues?.get(1) ?: "tinymix"
            ctl = pick.groupValues[1]
            n = pick.groupValues[2].toInt(); dev = maxOf(0, n - 1)
            sb.append("Mixer: ").append(ctl).append(" ✓")
        } else {
            val noTm = res.contains("NOTM")
            sb.append("⚠ ").append(if (noTm) "tinymix / Incall_Music mixer not found on this phone" else "Incall_Music mixer not found")
                .append(" — voice will still try to play; edit the commands in Shizuku / Root options if there is no sound")
        }
        info = sb.toString()
        Priv.run("mkdir -p $DIR && chmod 777 $DIR", m, 5000)
        connected = true
        return "OK:$m"
    }

    private fun fmtOf(ctx: Context): Pair<Int, Int> {
        val f = cfg(ctx, "fmt", DEF_FMT).split(":")
        return Pair(f.getOrNull(0)?.toIntOrNull() ?: 48000, f.getOrNull(1)?.toIntOrNull() ?: 2)
    }

    private fun mute(ctx: Context, on: Boolean) {
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (on) { if (prevMute == null) prevMute = am.isMicrophoneMute; am.isMicrophoneMute = true }
            else { val pm = prevMute; if (pm != null) { am.isMicrophoneMute = pm; prevMute = null } }
        } catch (_: Throwable) {}
    }

    /** Starts injecting the voice. Returns an error text, or null when it started. onEnd(err) is called when it finishes. */
    fun play(ctx: Context, v: Voice, onEnd: (String?) -> Unit): String? {
        if (!connected) return "Not connected"
        val (rate, ch) = fmtOf(ctx)
        val remote = "$DIR/${v.id}_${rate}_$ch.wav"
        try {
            if (!pushed.contains(remote)) {
                val chk = Priv.run("[ -s $remote ] && echo yes", mode, 5000)
                if (!chk.second.contains("yes")) {
                    val tmp = File(ctx.cacheDir, "push.wav")
                    Wav.write(tmp, rate, ch, Wav.convert(Wav.read(VoiceStore.wav(ctx, v.id)), rate, ch))
                    val r = Priv.run("mkdir -p $DIR && chmod 777 $DIR; cat > $remote && chmod 666 $remote", mode, 30000, tmp.readBytes())
                    tmp.delete()
                    val chk2 = Priv.run("[ -s $remote ] && echo yes", mode, 5000)
                    if (!chk2.second.contains("yes")) return "Could not copy the voice (" + r.second.trim().take(80) + ")"
                }
                pushed.add(remote)
            }
        } catch (e: Throwable) { return "Copy failed: " + (e.message ?: "") }
        if (micMuteEnabled(ctx)) mute(ctx, true)
        Priv.run(tpl(cfg(ctx, "prep", DEF_PREP)), mode, 5000)
        val proc = Priv.start(tpl(cfg(ctx, "play", DEF_PLAY), remote), mode)
        if (proc == null) { mute(ctx, false); return "Could not start the player" }
        cur = proc
        val t0 = System.currentTimeMillis()
        Thread {
            var out = ""
            try { out = proc.inputStream.bufferedReader().readText() } catch (_: Throwable) {}
            val code = try { proc.waitFor() } catch (_: Throwable) { -1 }
            val mine = cur === proc
            if (mine) { cur = null; mute(ctx, false) }
            val quick = System.currentTimeMillis() - t0 < 1500
            onEnd(if (mine && code != 0 && quick) out.trim().take(120).ifEmpty { "Player stopped (code $code)" } else null)
        }.start()
        return null
    }

    fun stop(ctx: Context) {
        val c = cur
        cur = null
        if (c != null) {
            try { c.destroy() } catch (_: Throwable) {}
            val m = mode
            val stopCmd = tpl(cfg(ctx, "stop", DEF_STOP))
            Thread { try { Priv.run(stopCmd, m, 5000) } catch (_: Throwable) {} }.start()
        }
        mute(ctx, false)
    }

    fun resetCfg(ctx: Context) {
        p(ctx).edit().remove("cfg_prep").remove("cfg_play").remove("cfg_stop").remove("cfg_fmt").remove("cfg_mutemic").apply()
    }
}
