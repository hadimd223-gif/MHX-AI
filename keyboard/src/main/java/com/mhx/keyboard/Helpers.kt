package com.mhx.keyboard

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Colours of one keyboard theme. */
class Theme(val name: String, val bg: Int, val key: Int, val special: Int, val text: Int, val accent: Int)

object Themes {
    val all = listOf(
        Theme("Dark", 0xFF121317.toInt(), 0xFF2B2D33.toInt(), 0xFF1D1F24.toInt(), 0xFFFFFFFF.toInt(), 0xFF2F80FF.toInt()),
        Theme("Light", 0xFFD9DCE1.toInt(), 0xFFFFFFFF.toInt(), 0xFFB9BEC7.toInt(), 0xFF111111.toInt(), 0xFF1A73E8.toInt()),
        Theme("Midnight Blue", 0xFF0A1330.toInt(), 0xFF1B2A57.toInt(), 0xFF111C40.toInt(), 0xFFFFFFFF.toInt(), 0xFF5AA0FF.toInt()),
        Theme("Purple", 0xFF1A1030.toInt(), 0xFF35235E.toInt(), 0xFF24164A.toInt(), 0xFFFFFFFF.toInt(), 0xFFB57BFF.toInt()),
        Theme("Gold", 0xFF14110A.toInt(), 0xFF2E2819.toInt(), 0xFF1E1A10.toInt(), 0xFFFFF1CC.toInt(), 0xFFE9B949.toInt()),
        Theme("Green", 0xFF08150F.toInt(), 0xFF173325.toInt(), 0xFF0F2218.toInt(), 0xFFFFFFFF.toInt(), 0xFF34D17C.toInt())
    )
    fun current(ctx: Context): Theme = all[(ctx.getSharedPreferences("kb", 0).getInt("theme", 0)).coerceIn(0, all.lastIndex)]
}

object Net {
    fun prefs(ctx: Context) = ctx.getSharedPreferences("kb", 0)
    fun base(ctx: Context): String = (prefs(ctx).getString("server", null)?.takeIf { it.isNotBlank() } ?: ctx.getString(R.string.server_url)).trimEnd('/')

    /** Returns (json, errorMessage). Call from a background thread. */
    fun post(ctx: Context, path: String, body: JSONObject, timeout: Int = 40000): Pair<JSONObject?, String?> = try {
        val c = URL(base(ctx) + path).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = timeout; c.readTimeout = timeout; c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("X-Token", prefs(ctx).getString("t", "") ?: "")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val ok = c.responseCode == 200
        val txt = (if (ok) c.inputStream else c.errorStream).bufferedReader().readText()
        val j = try { JSONObject(txt) } catch (_: Exception) { null }
        if (ok) Pair(j, null) else Pair(null, j?.optString("error")?.ifBlank { null } ?: "Error ${c.responseCode}")
    } catch (e: Exception) { Pair(null, "No internet") }
}

/** Soft, iPhone-like key sounds made in code (no sound files needed). */
class KeySounds(private val ctx: Context) {
    private val pool = SoundPool.Builder().setMaxStreams(4)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
    private val ids = IntArray(3)

    init {
        ids[0] = load("k", 2300.0, 0.030)   // normal key
        ids[1] = load("d", 1700.0, 0.034)   // delete
        ids[2] = load("s", 1250.0, 0.040)   // space / enter
    }

    private fun load(name: String, freq: Double, dur: Double): Int {
        val rate = 22050; val n = (rate * dur).toInt(); val pcm = ByteArrayOutputStream()
        for (i in 0 until n) {
            val t = i.toDouble() / rate
            val env = exp(-t * 130.0)
            val v = (sin(2 * PI * freq * t) * 0.7 + sin(2 * PI * freq * 2.1 * t) * 0.2) * env
            val s = (v * 20000).toInt().coerceIn(-32768, 32767)
            pcm.write(s and 0xFF); pcm.write((s shr 8) and 0xFF)
        }
        val data = pcm.toByteArray(); val h = ByteArrayOutputStream()
        fun i32(x: Int) { h.write(x and 0xFF); h.write((x shr 8) and 0xFF); h.write((x shr 16) and 0xFF); h.write((x shr 24) and 0xFF) }
        fun i16(x: Int) { h.write(x and 0xFF); h.write((x shr 8) and 0xFF) }
        h.write("RIFF".toByteArray()); i32(36 + data.size); h.write("WAVEfmt ".toByteArray()); i32(16); i16(1); i16(1)
        i32(rate); i32(rate * 2); i16(2); i16(16); h.write("data".toByteArray()); i32(data.size)
        val f = File(ctx.cacheDir, "snd_$name.wav"); f.writeBytes(h.toByteArray() + data)
        return pool.load(f.absolutePath, 1)
    }

    fun play(kind: Int) { try { pool.play(ids[kind.coerceIn(0, 2)], 0.8f, 0.8f, 1, 0, 1f) } catch (_: Exception) {} }
    fun release() { pool.release() }
}
