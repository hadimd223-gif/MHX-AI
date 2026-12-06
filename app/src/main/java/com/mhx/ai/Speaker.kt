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

    /** Natural human-like voice from the server (male/female as chosen in the profile); falls back to the built-in voice. */
    fun speakNatural(text: String, onStart: ((Long) -> Unit)? = null, done: (() -> Unit)? = null) {
        val t = clean(text).take(700)
        if (t.isEmpty()) { onStart?.invoke(0); done?.invoke(); return }
        Thread {
            var f: java.io.File? = null
            try {
                val tok = prefs.getString("t", "") ?: ""
                val body = JSONObject().put("text", t)
                val c = URL(ctx.getString(R.string.server_url).trimEnd('/') + "/api/tts").openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.connectTimeout = 15000; c.readTimeout = 60000; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("X-Token", tok)
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                if (c.responseCode == 200) {
                    val j = JSONObject(c.inputStream.bufferedReader().readText())
                    val acc = j.optString("voice")
                    if (acc == "male" && gender != "m") gender = "m"
                    if (acc == "female" && gender != "f") gender = "f"   // keep the offline fallback in sync with the account
                    val bytes = Base64.decode(j.getString("audio"), Base64.DEFAULT)
                    val file = java.io.File(ctx.cacheDir, "tts_" + System.nanoTime() + (if (j.optString("mime").contains("mpeg")) ".mp3" else ".wav"))
                    file.writeBytes(bytes)
                    f = file
                }
            } catch (_: Exception) {}
            val file = f
            Handler(Looper.getMainLooper()).post {
                if (file == null) { onStart?.invoke(0); speak(text, done); return@post }
                try {
                    val mp = MediaPlayer()
                    player = mp
                    mp.setDataSource(file.absolutePath)
                    mp.setOnCompletionListener { m -> try { m.release() } catch (_: Exception) {}; file.delete(); if (player === m) player = null; done?.invoke() }
                    mp.setOnErrorListener { m, _, _ -> try { m.release() } catch (_: Exception) {}; file.delete(); if (player === m) player = null; done?.invoke(); true }
                    mp.prepare(); onStart?.invoke(mp.duration.toLong()); mp.start()
                } catch (_: Exception) { file.delete(); onStart?.invoke(0); speak(text, done) }
            }
        }.start()
    }

    /** Returns false when the phone has no voice for this language (the caller can tell the user). */
    fun speak(text: String, done: (() -> Unit)? = null): Boolean {
        val t = clean(text)
        if (t.isEmpty()) { done?.invoke(); return true }
        if (!ready) { pending.add(t to done); return true }
        val code = lang(t)
        val e = tts ?: return false
        val loc = if (code == "en") Locale.US else Locale(code)
        val av = e.isLanguageAvailable(loc)
        if (av < TextToSpeech.LANG_AVAILABLE) { done?.invoke(); return false }
        e.setLanguage(loc)
        pickVoice(code)?.let { try { e.setVoice(it) } catch (_: Exception) {} }
        // same voice engine, different pitch -> clearly male vs female even when the phone has only one voice
        e.setPitch(if (gender == "m") 0.74f else 1.45f)   // strong, clearly different male / female colour even with a single phone voice
        e.setSpeechRate(0.96f)
        e.stop()
        val parts = t.split(Regex("(?<=[.!?।؟？。])\\s+")).filter { it.isNotBlank() }.flatMap { if (it.length > 300) it.chunked(280) else listOf(it) }
        onDone = done
        parts.forEachIndexed { i, p ->
            val last = i == parts.lastIndex
            e.speak(p, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, Bundle(), if (last) "last" else "p$i")
        }
        return true
    }
}
