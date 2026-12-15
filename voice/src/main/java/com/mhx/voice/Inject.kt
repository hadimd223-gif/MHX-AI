package com.mhx.voice

import android.content.Context
import android.media.AudioManager
import java.io.File

/**
 * Sends a voice into the phone's microphone path with Shizuku / root.
 *
 * v19 engine:
 *  1. connect() scans the phone once: sound card number, PCM device list (/proc/asound/pcm), every Incall_Music mixer control,
 *     which player binary exists (tinyplay / tinyplay_ftm), SELinux state.
 *  2. play() pushes the WAV, switches the audio system into "voice call" mode (the DSP voice-uplink only exists in that mode),
 *     opens the mixer route, mutes the real mic, plays the file and - if one route fails - automatically tries the next route.
 *  3. diagnose() gives a full report you can copy and send, so a phone that still stays silent can be fixed by one command edit.
 */
object Inject {
    private const val OLD_PREP = "tinymix set 'Incall_Music Audio Mixer MultiMedia{n}' 1 || tinymix 'Incall_Music Audio Mixer MultiMedia{n}' 1"
    private const val OLD_STOP = "pkill tinyplay; tinymix set 'Incall_Music Audio Mixer MultiMedia{n}' 0 || tinymix 'Incall_Music Audio Mixer MultiMedia{n}' 0"
    private const val V18_PLAY = "tinyplay {file} -D 0 -d {dev}"
    const val DEF_PREP = "{tm} set '{ctl}' 1 || {tm} set-value '{ctl}' 1 || {tm} '{ctl}' 1 || {tm} set '{ctl}' On || {tm} '{ctl}' On"
    const val DEF_PLAY = "{player} {file} -D {card} -d {dev}"
    const val DEF_STOP = "pkill -f tinyplay; killall tinyplay tinyplay_ftm 2>/dev/null; {tm} set '{ctl}' 0 || {tm} set-value '{ctl}' 0 || {tm} '{ctl}' 0 || {tm} set '{ctl}' Off"
    const val DEF_FMT = "48000:2"
    private const val DIR = "/data/local/tmp/mhxv"

    class Route(val ctl: String, val n: Int, val dev: Int)

    @Volatile var connected = false
    @Volatile var mode = ""
    @Volatile var n = 2
    @Volatile var dev = 1
    @Volatile var card = 0
    @Volatile var tm = "tinymix"
    @Volatile var player = "tinyplay"
    @Volatile var ctl = "Incall_Music Audio Mixer MultiMedia2"
    @Volatile var info = ""
    @Volatile var report = ""
    @Volatile var routes: List<Route> = emptyList()
    @Volatile private var routeIdx = 0
    @Volatile private var cur: Process? = null
    @Volatile private var prevMute: Boolean? = null
    @Volatile private var prevMode: Int? = null
    private val pushed = HashSet<String>()

    private fun p(ctx: Context) = ctx.getSharedPreferences("voice", 0)
    fun cfg(ctx: Context, k: String, def: String): String =
        p(ctx).getString("cfg_$k", null)?.takeIf { it.isNotBlank() && it != OLD_PREP && it != OLD_STOP && it != V18_PLAY } ?: def
    fun micMuteEnabled(ctx: Context) = p(ctx).getBoolean("cfg_mutemic", true)
    fun seEnabled(ctx: Context) = p(ctx).getBoolean("cfg_selinux", true)
    fun callModeEnabled(ctx: Context) = p(ctx).getBoolean("cfg_callmode", true)
    fun fallbackEnabled(ctx: Context) = p(ctx).getBoolean("cfg_fallback", true)
    fun policyEnabled(ctx: Context) = p(ctx).getBoolean("cfg_policy", true)
    fun alwaysOn(ctx: Context) = p(ctx).getBoolean("cfg_always", false)
    fun disarm() { PolicyRoute.disarm() }

    private fun tpl(s: String, file: String = "") = s.replace("{tm}", tm).replace("{ctl}", ctl).replace("{n}", n.toString())
        .replace("{dev}", dev.toString()).replace("{card}", card.toString()).replace("{player}", player).replace("{file}", file)

    private fun useRoute(r: Route) { ctl = r.ctl; n = r.n; dev = r.dev }

    /** Returns "OK:<mode>" or "NOPERM". Never blocks longer than a few seconds. */
    fun connect(ctx: Context): String = try { connect2(ctx) } catch (t: Throwable) {
        info = "Connect error: " + (t.message ?: t.javaClass.simpleName)
        // permission itself was fine -> stay connected with defaults, so playing can still be tried
        if (mode.isNotEmpty()) { connected = true; "OK:$mode" } else "NOPERM"
    }

    private fun connect2(ctx: Context): String {
        connected = false; info = ""; report = ""; mode = ""
        val pref = p(ctx).getString("cfg_mode", "auto") ?: "auto"
        val m = when (pref) {
            "shizuku" -> if (Priv.shizukuGranted()) "shizuku" else ""
            "root" -> if (Priv.rootOk(true)) "root" else ""
            else -> if (Priv.shizukuGranted()) "shizuku" else if (Priv.rootOk(true)) "root" else ""
        }
        if (m.isEmpty()) {
            val why = StringBuilder()
            if (pref != "root") {
                why.append(if (!Priv.shizukuInstalled(ctx)) "Shizuku app is not installed. "
                    else if (!Priv.shizukuRunning()) "Shizuku is NOT running - open Shizuku and start it. "
                    else "Shizuku is running but MHX VOICE is not allowed - open Shizuku > Authorized apps and allow it. ")
            }
            if (pref != "shizuku") why.append("Root (su) was denied or not found - allow M H X VOICE in Magisk / KernelSU superuser list.")
            info = why.toString().trim()
            return "NOPERM"
        }
        mode = m
        // root: SELinux often blocks the audio device for the shell domain -> permissive (user's own rooted phone)
        if (m == "root" && seEnabled(ctx)) Priv.run("setenforce 0", m, 4000)
        Priv.run("mkdir -p $DIR && chmod 777 $DIR", m, 5000)

        val scan = """
echo "##ID"; id
echo "##SE"; getenforce 2>&1
echo "##CARDS"; cat /proc/asound/cards 2>&1
echo "##PCM"; cat /proc/asound/pcm 2>&1
echo "##BIN"
for b in tinymix tinymix_stock tinyplay tinyplay_ftm agmplay; do for d in "" /vendor/bin/ /system/bin/ /system/vendor/bin/ /vendor/bin/hw/ /odm/bin/ /system/xbin/ /data/adb/modules/*/system/bin/; do for f in ${'$'}d${'$'}b; do if [ -x "${'$'}f" ]; then echo "BIN=${'$'}b:${'$'}f"; break 2; fi; done; done; done
echo "##MIX"
for t in tinymix tinymix_stock /vendor/bin/tinymix /system/bin/tinymix /system/vendor/bin/tinymix /vendor/bin/hw/tinymix /odm/bin/tinymix; do
  for a in "" contents get-controls; do o=${'$'}(${'$'}t ${'$'}a 2>&1); if echo "${'$'}o" | grep -qi 'incall\|mixer'; then echo "TM=${'$'}t"; echo "${'$'}o" | grep -i 'incall\|voice\|voip' | head -n 60; exit 0; fi; done
done
echo NOTM
""".trimIndent()
        val res = try { Priv.run(scan, m, 20000).second } catch (t: Throwable) { "" }
        report = res.trim()
        if (!res.contains("uid=")) {
            info = "Permission is granted but the privileged shell did not start (" + res.trim().take(100).ifEmpty { "no output" } + ")"
            return "NOPERM"
        }

        fun section(name: String): String {
            val a = res.indexOf("##$name"); if (a < 0) return ""
            val b = res.indexOf("\n##", a + 3)
            return res.substring(a + name.length + 3, if (b < 0) res.length else b)
        }
        val sb = StringBuilder()
        sb.append(section("ID").trim().take(80)).append('\n')

        // sound card number
        card = Regex("^\\s*(\\d+)\\s*\\[", RegexOption.MULTILINE).find(section("CARDS"))?.groupValues?.get(1)?.toIntOrNull() ?: 0
        // player binary
        val bins = Regex("BIN=(\\w+):(\\S+)").findAll(section("BIN")).associate { it.groupValues[1] to it.groupValues[2] }
        player = bins["tinyplay"] ?: bins["tinyplay_ftm"] ?: "tinyplay"
        val tmFound = Regex("TM=(\\S+)").find(section("MIX"))?.groupValues?.get(1)
        tm = tmFound ?: bins["tinymix"] ?: bins["tinymix_stock"] ?: "tinymix"
        // PCM list: "00-01: MultiMedia2 (*) : ..."  -> MultiMediaN -> device number
        val pcmMap = HashMap<Int, Int>()
        for (mm in Regex("(\\d+)-(\\d+):\\s*MultiMedia(\\d+)\\b[^\\n]*playback", RegexOption.IGNORE_CASE).findAll(section("PCM"))) {
            if (mm.groupValues[1].toInt() == card) pcmMap[mm.groupValues[3].toInt()] = mm.groupValues[2].toInt()
        }
        // all Incall_Music playback controls
        val found = ArrayList<Route>()
        val seen = HashSet<String>()
        for (mm in Regex("(Incall_Music\\w* Audio Mixer MultiMedia(\\d+))", RegexOption.IGNORE_CASE).findAll(section("MIX"))) {
            val name = mm.groupValues[1]; val k = mm.groupValues[2].toInt()
            if (!seen.add(name)) continue
            found.add(Route(name, k, pcmMap[k] ?: maxOf(0, k - 1)))
        }
        // best first: plain "Incall_Music" (not _2), MultiMedia2 first, then 1, 3 ...
        val ordered = found.sortedWith(compareBy({ it.ctl.contains("_") }, { if (it.n == 2) 0 else if (it.n == 1) 1 else 2 }, { it.n }))
        routes = ordered; routeIdx = 0
        if (ordered.isNotEmpty()) {
            useRoute(ordered[0])
            sb.append("Mixer: ").append(ctl).append(" ✓  (card ").append(card).append(", dev ").append(dev).append(", ").append(ordered.size).append(" route")
                .append(if (ordered.size > 1) "s" else "").append(")")
        } else {
            val noTm = section("MIX").contains("NOTM")
            sb.append("⚠ ").append(if (noTm) "tinymix / Incall_Music mixer not found on this phone" else "Incall_Music mixer not found")
                .append(" — speaker fallback will be used")
        }
        info = sb.toString()
        connected = true
        // Route 1: AudioPolicy (works in Telegram / WhatsApp / games on any chipset). Route 2 = Incall_Music above. Route 3 = speaker.
        if (policyEnabled(ctx)) {
            PolicyRoute.muteMicWhilePlaying = micMuteEnabled(ctx)
            if (PolicyRoute.always != alwaysOn(ctx)) { PolicyRoute.disarm(); PolicyRoute.always = alwaysOn(ctx) }
            val e = PolicyRoute.arm(ctx, m, true)
            val line = if (e == null) PolicyRoute.summary() else {
                val hint = if (e.contains("MODIFY_AUDIO_ROUTING") || e.contains("SecurityException")) " (Shizuku shell is not allowed here - use Root)" else ""
                PolicyRoute.summary() + hint + " → " + (if (routes.isNotEmpty()) "Incall_Music" else "speaker") + " fallback"
            }
            info = info.lines().filter { !it.startsWith("⚠") || e != null }.joinToString("\n").trim() + "\n" + (if (e != null) "⚠ " else "") + line
        }
        return "OK:$m"
    }

    fun diagnose(ctx: Context): String {
        if (!connected) { val r = connect(ctx); if (!r.startsWith("OK:")) return "No Shizuku / Root permission" }
        val sb = StringBuilder()
        sb.append("MHX VOICE v").append(try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Throwable) { "?" }).append('\n')
        sb.append("Device: ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL).append(" • Android ").append(android.os.Build.VERSION.RELEASE).append('\n')
        sb.append("Mode: ").append(mode).append(" • card=").append(card).append(" • player=").append(player).append(" • tinymix=").append(tm).append('\n')
        sb.append("Routes: ").append(if (routes.isEmpty()) "none" else routes.joinToString(" | ") { "${it.ctl}→dev${it.dev}" }).append("\n\n")
        sb.append(report.take(2500))
        sb.append("\n\n##POLICY ").append(if (PolicyRoute.ready) "ready" else "not ready").append(" ").append(PolicyRoute.error).append('\n')
        sb.append(PolicyRoute.log.toString().takeLast(3000))
        return sb.toString()
    }

    private fun fmtOf(ctx: Context): Pair<Int, Int> {
        val f = cfg(ctx, "fmt", DEF_FMT).split(":")
        return Pair(f.getOrNull(0)?.toIntOrNull() ?: 48000, f.getOrNull(1)?.toIntOrNull() ?: 2)
    }

    private fun am(ctx: Context) = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private fun mute(ctx: Context, on: Boolean) {
        try {
            val a = am(ctx)
            if (on) { if (prevMute == null) prevMute = a.isMicrophoneMute; a.isMicrophoneMute = true }
            else { val pm = prevMute; if (pm != null) { a.isMicrophoneMute = pm; prevMute = null } }
        } catch (_: Throwable) {}
    }

    /** The DSP voice uplink (Incall_Music) only exists while the audio system is in a voice/communication mode. */
    private fun callMode(ctx: Context, on: Boolean) {
        try {
            val a = am(ctx)
            if (on) {
                if (a.mode == AudioManager.MODE_NORMAL) { prevMode = a.mode; a.mode = AudioManager.MODE_IN_COMMUNICATION }
            } else {
                val pm = prevMode
                if (pm != null) { a.mode = pm; prevMode = null }
            }
        } catch (_: Throwable) {}
    }

    private fun pushFile(ctx: Context, v: Voice, rate: Int, ch: Int): Pair<String?, String?> {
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
                    if (!chk2.second.contains("yes")) return Pair(null, "Could not copy the voice (" + r.second.trim().take(80) + ")")
                }
                pushed.add(remote)
            }
        } catch (e: Throwable) { return Pair(null, "Copy failed: " + (e.message ?: "")) }
        return Pair(remote, null)
    }

    /** Starts injecting the voice. Returns an error text, or null when it started. onEnd(err) is called when it finishes. */
    fun play(ctx: Context, v: Voice, onEnd: (String?) -> Unit): String? {
        if (!connected) return "Not connected"
        if (policyEnabled(ctx)) {
            PolicyRoute.muteMicWhilePlaying = micMuteEnabled(ctx)
            if (!PolicyRoute.ready) PolicyRoute.arm(ctx, mode)          // helper died? start it again (rate-limited after a failure)
            if (PolicyRoute.ready && PolicyRoute.inject(ctx, v, onEnd) == null) return null
        }
        val (rate, ch) = fmtOf(ctx)
        val (remote, err) = pushFile(ctx, v, rate, ch)
        if (remote == null) return err ?: "Copy failed"

        if (callModeEnabled(ctx)) callMode(ctx, true)
        if (micMuteEnabled(ctx)) mute(ctx, true)
        startRoute(ctx, remote, onEnd, 0)
        return null
    }

    /** Runs the prep + player for the current route; on a quick failure tries the next route automatically. */
    private fun startRoute(ctx: Context, remote: String, onEnd: (String?) -> Unit, attempt: Int) {
        Priv.run(tpl(cfg(ctx, "prep", DEF_PREP)), mode, 5000)
        val proc = Priv.start(tpl(cfg(ctx, "play", DEF_PLAY), remote), mode)
        if (proc == null) { mute(ctx, false); callMode(ctx, false); onEnd("Could not start the player"); return }
        cur = proc
        val t0 = System.currentTimeMillis()
        Thread {
            var out = ""
            try { out = proc.inputStream.bufferedReader().readText() } catch (_: Throwable) {}
            val code = try { proc.waitFor() } catch (_: Throwable) { -1 }
            val mine = cur === proc
            val quick = System.currentTimeMillis() - t0 < 1500
            if (mine && code != 0 && quick && attempt + 1 < routes.size.coerceAtMost(4)) {
                // this route did not work -> next one
                routeIdx = (routeIdx + 1) % routes.size
                useRoute(routes[routeIdx])
                startRoute(ctx, remote, onEnd, attempt + 1)
                return@Thread
            }
            if (mine) { cur = null; mute(ctx, false); callMode(ctx, false) }
            onEnd(if (mine && code != 0 && quick) out.trim().take(120).ifEmpty { "Player stopped (code $code)" } else null)
        }.start()
    }

    fun stop(ctx: Context) {
        PolicyRoute.stopVoice()
        val c = cur
        cur = null
        if (c != null) {
            try { c.destroy() } catch (_: Throwable) {}
            val m = mode
            val stopCmd = tpl(cfg(ctx, "stop", DEF_STOP))
            Thread { try { Priv.run(stopCmd, m, 5000) } catch (_: Throwable) {} }.start()
        }
        mute(ctx, false)
        callMode(ctx, false)
    }

    fun resetCfg(ctx: Context) {
        p(ctx).edit().remove("cfg_prep").remove("cfg_play").remove("cfg_stop").remove("cfg_fmt").remove("cfg_mutemic")
            .remove("cfg_selinux").remove("cfg_callmode").remove("cfg_fallback").remove("cfg_policy").remove("cfg_always").apply()
    }
}
