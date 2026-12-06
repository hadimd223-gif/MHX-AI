package com.mhx.ai

import android.content.Context
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale

/** On-device (offline, built-in) text-to-speech with a male / female choice and automatic language detection. */
class Speaker(private val ctx: Context) {
    private var tts: TextToSpeech? = null
    private var ready = false
    private val pending = ArrayList<Pair<String, (() -> Unit)?>>()
    private var onDone: (() -> Unit)? = null
    private var player: MediaPlayer? = null
    private val prefs get() = ctx.getSharedPreferences("mhx", 0)

    var voiceOn: Boolean
        get() = prefs.getBoolean("voice_on", true)
        set(v) { prefs.edit().putBoolean("voice_on", v).apply(); if (!v) stop() }
    var gender: String                       // "m" or "f"
        get() = prefs.getString("gender", "f") ?: "f"
        set(v) { prefs.edit().putString("gender", v).apply() }

    /** Saved voice "thickness" per gender: 1.0 = natural, lower = deeper / thicker, higher = thinner / sharper. */
    var pitchM: Float
        get() = prefs.getFloat("pitch_m", 1f)
        set(v) { prefs.edit().putFloat("pitch_m", v.coerceIn(0.6f, 1.6f)).apply() }
    var pitchF: Float
        get() = prefs.getFloat("pitch_f", 1f)
        set(v) { prefs.edit().putFloat("pitch_f", v.coerceIn(0.6f, 1.6f)).apply() }
    fun pitchFor(g: String) = if (g == "m") pitchM else pitchF

    @Volatile private var gen = 0                 // bumps on stop() -> running speech queues stop themselves
    @Volatile var speaking = false

    init {
        tts = TextToSpeech(ctx.applicationContext) { st ->
            ready = st == TextToSpeech.SUCCESS
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onError(id: String?) { if (id == "last") fin() }
                override fun onDone(id: String?) { if (id == "last") fin() }
            })
            if (ready) { val l = ArrayList(pending); pending.clear(); l.forEach { speak(it.first, it.second) } }
        }
    }

    private fun fin() { val d = onDone; onDone = null; d?.invoke() }

    fun stop() {
        gen++; speaking = false
        streamQ?.offer(STREAM_END); streamQ = null; streamPending.clear()
        try { tts?.stop() } catch (_: Exception) {}
        try { player?.stop(); player?.release() } catch (_: Exception) {}
        player = null; onDone = null
    }
    fun shutdown() { stop(); try { tts?.shutdown() } catch (_: Exception) {}; tts = null }

    private fun lang(s: String): String {
        var bn = 0; var hi = 0; var ar = 0; var zh = 0; var ja = 0; var ko = 0; var ru = 0; var th = 0; var ta = 0; var la = 0
        for (c in s) when (c.code) {
            in 0x0980..0x09FF -> bn++; in 0x0900..0x097F -> hi++; in 0x0600..0x06FF -> ar++; in 0x4E00..0x9FFF -> zh++
            in 0x3040..0x30FF -> ja++; in 0xAC00..0xD7AF -> ko++; in 0x0400..0x04FF -> ru++; in 0x0E00..0x0E7F -> th++
            in 0x0B80..0x0BFF -> ta++; in 0x41..0x24F -> if (c.isLetter()) la++
        }
        val m = maxOf(bn, hi, ar, zh, ja, ko, ru, th, ta, la)
        return when { m == 0 -> "en"; bn == m -> "bn"; hi == m -> "hi"; ar == m -> "ar"; zh == m -> "zh"; ja == m -> "ja"; ko == m -> "ko"; ru == m -> "ru"; th == m -> "th"; ta == m -> "ta"; else -> "en" }
    }

    /** Make text sound natural when read aloud: no markdown symbols, links or emoji. */
    private fun clean(t: String): String = t
        .replace(Regex("```[\\s\\S]*?```"), " ")
        .replace(Regex("https?://\\S+"), " ")
        .replace(Regex("[*_`#>~|]+"), " ")
        .replace(Regex("[\\u2600-\\u27BF\\uD83C-\\uDBFF\\uDC00-\\uDFFF\\u2B00-\\u2BFF\\uFE0F]"), " ")
        .replace(Regex("\\s+"), " ").trim()

    private fun pickVoice(code: String): Voice? {
        val all = try { tts?.voices?.toList() } catch (_: Exception) { null } ?: return null
        val cand = all.filter { it.locale.language == code && !it.features.contains("notInstalled") }
        if (cand.isEmpty()) return null
        val want = gender
        // gender hints in the voice name: "female" / "male" or Google's codes like "en-us-x-sfg" / "bn-in-x-bnf" (3rd letter f = female, m = male)
        fun mark(v: Voice): Char? {
            val n = v.name.lowercase()
            if (n.contains("female")) return 'f'
            if (n.contains("male")) return 'm'
            val m = Regex("-x-[a-z]{2}([fm])(?:-|$)").find(n) ?: return null
            return m.groupValues[1][0]
        }
        val order = compareBy<Voice>({ it.isNetworkConnectionRequired }, { -it.quality }, { it.name })
        val tagged = cand.filter { mark(it) == want[0] }
        if (tagged.isNotEmpty()) return tagged.sortedWith(order).first()
        val other = cand.filter { mark(it) != null }          // the phone has voices of the other gender only -> keep them, pitch does the rest
        val sorted = cand.sortedWith(order)
        return if (want == "f") sorted.first() else sorted.last().takeIf { other.isEmpty() } ?: sorted.first()
    }

    /** Downloads one chunk of natural speech from the server (male / female = [g] or the saved account voice). */
    private fun fetchAudio(t: String, g: String?): java.io.File? {
        return try {
            val tok = prefs.getString("t", "") ?: ""
            val body = JSONObject().put("text", t)
            if (g != null) body.put("voice", if (g == "m") "male" else "female")
            val c = URL(ctx.getString(R.string.server_url).trimEnd('/') + "/api/tts").openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.connectTimeout = 15000; c.readTimeout = 60000; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("X-Token", tok)
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            if (c.responseCode != 200) return null
            val j = JSONObject(c.inputStream.bufferedReader().readText())
            if (g == null) {   // keep the offline fallback in sync with the account voice
                val acc = j.optString("voice")
                if (acc == "male" && gender != "m") gender = "m"
                if (acc == "female" && gender != "f") gender = "f"
            }
            val bytes = Base64.decode(j.getString("audio"), Base64.DEFAULT)
            val file = java.io.File(ctx.cacheDir, "tts_" + System.nanoTime() + (if (j.optString("mime").contains("mpeg")) ".mp3" else ".wav"))
            file.writeBytes(bytes); file
        } catch (_: Exception) { null }
    }

    /** Plays one audio file with the chosen pitch and waits until it is finished (or the queue was stopped). */
    private fun playBlocking(file: java.io.File, pitch: Float, my: Int, onStart: ((Long) -> Unit)?) {
        val latch = java.util.concurrent.CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            try {
                if (my != gen) { file.delete(); latch.countDown(); return@post }
                val mp = MediaPlayer()
                player = mp
                mp.setDataSource(file.absolutePath)
                mp.setOnCompletionListener { m -> try { m.release() } catch (_: Exception) {}; file.delete(); if (player === m) player = null; latch.countDown() }
                mp.setOnErrorListener { m, _, _ -> try { m.release() } catch (_: Exception) {}; file.delete(); if (player === m) player = null; latch.countDown(); true }
                mp.prepare(); onStart?.invoke(mp.duration.toLong()); mp.start()
                if (android.os.Build.VERSION.SDK_INT >= 23 && kotlin.math.abs(pitch - 1f) > 0.01f) {
                    try { mp.playbackParams = android.media.PlaybackParams().setPitch(pitch).setSpeed(1f) } catch (_: Exception) {}
                }
            } catch (_: Exception) { file.delete(); latch.countDown() }
        }
        while (!latch.await(200, java.util.concurrent.TimeUnit.MILLISECONDS)) { if (my != gen) break }
    }

    /** One sentence per clip, so the pause after every full stop / danda is exact. Very long sentences are cut at a space. */
    private fun chunks(t: String): List<String> {
        val out = ArrayList<String>()
        for (sent in t.split(Regex("(?<=[.!?।؟？。])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }) {
            var r = sent
            while (r.length > 260) {
                var cut = r.lastIndexOf(' ', 240); if (cut < 80) cut = 240
                out.add(r.substring(0, cut).trim()); r = r.substring(cut).trim()
            }
            if (r.isNotEmpty()) out.add(r)
        }
        return out
    }

    /** True when this sentence ends with a full stop / danda / ! / ? -> the voice waits exactly [GAP_MS] before the next sentence. */
    private fun pauseAfter(t: String): Boolean { val c = t.trimEnd().lastOrNull() ?: return false; return c in ".!?।؟？。" }
    private fun sleepGen(ms: Long, my: Int, stopIf: (() -> Boolean)? = null) {
        var left = ms
        while (left > 0 && my == gen && stopIf?.invoke() != true) { val st = minOf(left, 50L); try { Thread.sleep(st) } catch (_: Exception) { break }; left -= st }
    }
    private val GAP_MS = 1000L

    /**
     * Reads the WHOLE text aloud (no length limit). Uses the natural server voice (male / female = the saved one, or [g] for a preview)
     * with the saved thickness ([p] overrides it for a preview); the next sentence group is downloaded while the current one plays.
     * Falls back to the built-in phone voice when the server is not reachable. [onStart] gets the estimated total duration in ms.
     */
    fun speakAll(text: String, g: String? = null, p: Float? = null, onStart: ((Long) -> Unit)? = null, done: (() -> Unit)? = null) {
        val t = clean(text)
        if (t.isEmpty()) { onStart?.invoke(0); done?.invoke(); return }
        stop()
        val my = gen
        speaking = true
        val parts = chunks(t)
        Thread {
            val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
            try {
                // the next sentences are downloaded while the current one is playing -> no waiting at the full stop, only the 1 s pause
                val jobs = ArrayList<java.util.concurrent.Future<java.io.File?>>()
                fun submitNext() { val k = jobs.size; if (k < parts.size) { val q = parts[k]; jobs.add(pool.submit<java.io.File?> { fetchAudio(q, g) }) } }
                repeat(3) { submitNext() }
                for (i in parts.indices) {
                    if (my != gen) break
                    val f = try { jobs[i].get() } catch (_: Exception) { null }
                    submitNext()
                    if (my != gen) { f?.delete(); break }
                    val who = g ?: gender
                    val pitch = p ?: pitchFor(who)
                    val first = i == 0
                    val cb: ((Long) -> Unit)? = if (first) ({ d: Long -> onStart?.invoke(if (d > 0) d * t.length / maxOf(1, parts[0].length) else 0L) }) else null
                    if (f != null) playBlocking(f, pitch, my, cb)
                    else {
                        if (first) onStart?.invoke(0)
                        val latch = java.util.concurrent.CountDownLatch(1)
                        Handler(Looper.getMainLooper()).post { if (my != gen || !speakDevice(parts[i], g, p, true) { latch.countDown() }) latch.countDown() }
                        while (!latch.await(200, java.util.concurrent.TimeUnit.MILLISECONDS)) { if (my != gen) break }
                    }
                    if (i < parts.lastIndex && pauseAfter(parts[i])) sleepGen(GAP_MS, my)
                }
            } catch (_: Exception) {}
            pool.shutdownNow()
            if (my == gen) { speaking = false; Handler(Looper.getMainLooper()).post { done?.invoke() } }
        }.start()
    }

    /** Natural human-like voice from the server (male/female as saved); falls back to the built-in voice. */
    fun speakNatural(text: String, onStart: ((Long) -> Unit)? = null, done: (() -> Unit)? = null) = speakAll(text, null, null, onStart, done)

    // ---------- streaming speech: speaks each sentence AS IT ARRIVES from the AI, instead of waiting for the whole reply ----------
    private var streamQ: java.util.concurrent.LinkedBlockingQueue<String>? = null
    private val streamPending = ArrayList<String>()      // sentences fed before streamStart() ran -> never lost (this was the "first lines are skipped" bug)
    private val STREAM_END = "\u0000END\u0000"
    private class Job(val text: String, val fut: java.util.concurrent.Future<java.io.File?>)

    /** Call once when a new reply starts arriving. Then call streamFeed() for each finished sentence, and streamEnd() when the reply is complete. */
    fun streamStart(done: (() -> Unit)? = null) {
        val carried = ArrayList(streamPending); streamPending.clear()
        stop()
        val my = gen
        speaking = true
        val q = java.util.concurrent.LinkedBlockingQueue<String>()
        streamQ = q
        carried.forEach { q.offer(it) }
        Thread {
            val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
            val playQ = java.util.concurrent.LinkedBlockingQueue<Any>()
            val END = Any()
            // fetcher: starts downloading every sentence immediately (up to 2 at once) while the player is still speaking the previous one
            val fetcher = Thread {
                try {
                    while (my == gen) {
                        val item = q.take()
                        if (item == STREAM_END || my != gen) { playQ.put(END); break }
                        playQ.put(Job(item, pool.submit<java.io.File?> { fetchAudio(item, null) }))
                    }
                } catch (_: Exception) {}
            }
            fetcher.start()
            try {
                while (my == gen) {
                    val x = playQ.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                    if (x === END) break
                    val job = x as Job
                    val f = try { job.fut.get() } catch (_: Exception) { null }
                    if (my != gen) { f?.delete(); break }
                    if (f != null) playBlocking(f, pitchFor(gender), my, null) else speakDeviceSync(job.text, my)
                    // exactly 1 second at a full stop / danda, then the next sentence (skipped when the reply is finished)
                    if (pauseAfter(job.text)) sleepGen(GAP_MS, my) { playQ.peek() === END }
                }
            } catch (_: Exception) {}
            pool.shutdownNow()
            if (my == gen) { speaking = false; Handler(Looper.getMainLooper()).post { done?.invoke() } }
        }.start()
    }

    /** Feed the next finished sentence/chunk of the reply as soon as it is known. Safe to call several times, even before streamStart(). */
    fun streamFeed(text: String) {
        val t = clean(text)
        if (t.isEmpty()) return
        val q = streamQ
        if (q != null) q.offer(t) else streamPending.add(t)
    }

    /** Marks the reply as complete; the queue finishes speaking what is left, then [streamStart]'s done callback fires. */
    fun streamEnd() { streamQ?.offer(STREAM_END); streamQ = null; streamPending.clear() }

    private fun speakDeviceSync(text: String, my: Int) {
        val latch = java.util.concurrent.CountDownLatch(1)
        Handler(Looper.getMainLooper()).post { if (my != gen || !speakDevice(text, null, null, true) { latch.countDown() }) latch.countDown() }
        while (!latch.await(200, java.util.concurrent.TimeUnit.MILLISECONDS)) { if (my != gen) break }
    }

    /** Returns false when the phone has no voice for this language (the caller can tell the user). */
    fun speak(text: String, done: (() -> Unit)? = null): Boolean = speakDevice(text, null, null, false, done)

    private fun speakDevice(text: String, g: String?, p: Float?, noGap: Boolean = false, done: (() -> Unit)?): Boolean {
        val t = clean(text)
        if (t.isEmpty()) { done?.invoke(); return true }
        if (!ready) { pending.add(t to done); return true }
        val code = lang(t)
        val e = tts ?: return false
        val loc = if (code == "en") Locale.US else Locale(code)
        val av = e.isLanguageAvailable(loc)
        if (av < TextToSpeech.LANG_AVAILABLE) { done?.invoke(); return false }
        e.setLanguage(loc)
        val who = g ?: gender
        val keep = gender; if (g != null) gender = g
        pickVoice(code)?.let { try { e.setVoice(it) } catch (_: Exception) {} }
        if (g != null) gender = keep
        // same voice engine, different pitch -> clearly male vs female even when the phone has only one voice; the saved thickness scales it
        val base = if (who == "m") 0.74f else 1.45f
        e.setPitch((base * (p ?: pitchFor(who))).coerceIn(0.4f, 2.0f))
        e.setSpeechRate(0.96f)
        e.stop()
        val parts = t.split(Regex("(?<=[.!?।؟？。])\\s+")).filter { it.isNotBlank() }.flatMap { if (it.length > 300) it.chunked(280) else listOf(it) }
        onDone = done
        parts.forEachIndexed { i, p2 ->
            val last = i == parts.lastIndex
            e.speak(p2, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, Bundle(), if (last) "last" else "p$i")
            if (!last && pauseAfter(p2)) e.playSilentUtterance(GAP_MS, TextToSpeech.QUEUE_ADD, "gap$i")   // exactly 1 s at a full stop / danda
        }
        return true
    }
}
