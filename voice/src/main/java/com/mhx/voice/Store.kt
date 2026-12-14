package com.mhx.voice

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class Voice(val id: String, var name: String, val img: Boolean, val ms: Long)

/** WAV helpers. Every voice is stored once as a 48 kHz / 16-bit / stereo WAV; other formats are made on demand. */
object Wav {
    class Data(val rate: Int, val ch: Int, val pcm: ShortArray)

    fun write(f: File, rate: Int, ch: Int, pcm: ShortArray) {
        val n = pcm.size * 2
        FileOutputStream(f).use { fo ->
            val o = BufferedOutputStream(fo, 1 shl 16)
            val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()); h.putInt(36 + n); h.put("WAVE".toByteArray()); h.put("fmt ".toByteArray())
            h.putInt(16); h.putShort(1); h.putShort(ch.toShort()); h.putInt(rate); h.putInt(rate * ch * 2)
            h.putShort((ch * 2).toShort()); h.putShort(16); h.put("data".toByteArray()); h.putInt(n)
            o.write(h.array())
            val chunk = ByteBuffer.allocate(32768).order(ByteOrder.LITTLE_ENDIAN)
            var i = 0
            while (i < pcm.size) {
                chunk.clear()
                val c = minOf(16384, pcm.size - i)
                for (k in 0 until c) chunk.putShort(pcm[i + k])
                o.write(chunk.array(), 0, c * 2)
                i += c
            }
            o.flush()
        }
    }

    fun read(f: File): Data {
        val b = f.readBytes()
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        var p = 12; var rate = 48000; var ch = 2; var off = 44; var len = maxOf(0, b.size - 44)
        while (p + 8 <= b.size) {
            val id = String(b, p, 4, Charsets.US_ASCII)
            val sz = bb.getInt(p + 4)
            if (id == "fmt ") { ch = bb.getShort(p + 10).toInt(); rate = bb.getInt(p + 12) }
            else if (id == "data") { off = p + 8; len = minOf(sz.toLong() and 0xffffffffL, (b.size - off).toLong()).toInt(); break }
            if (sz < 0) break
            p += 8 + sz + (sz and 1)
        }
        val sh = ShortArray(len / 2)
        ByteBuffer.wrap(b, off, len - len % 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(sh)
        return Data(rate, maxOf(1, ch), sh)
    }

    /** Sample-rate + channel conversion (linear interpolation). */
    fun convert(d: Data, rate: Int, ch: Int): ShortArray {
        if (d.rate == rate && d.ch == ch) return d.pcm
        val inF = d.pcm.size / d.ch
        if (inF == 0) return ShortArray(0)
        val outF = (inF.toLong() * rate / d.rate).toInt()
        val out = ShortArray(outF * ch)
        val ratio = d.rate.toDouble() / rate
        fun s(frame: Int, c: Int): Int {
            val fr = if (frame >= inF) inF - 1 else frame
            return d.pcm[fr * d.ch + minOf(c, d.ch - 1)].toInt()
        }
        for (i in 0 until outF) {
            val pos = i * ratio
            val i0 = pos.toInt()
            val fr = pos - i0
            for (c in 0 until ch) {
                val a: Double
                val b: Double
                if (ch == 1 && d.ch > 1) {
                    var sa = 0; var sb = 0
                    for (k in 0 until d.ch) { sa += s(i0, k); sb += s(i0 + 1, k) }
                    a = sa.toDouble() / d.ch; b = sb.toDouble() / d.ch
                } else {
                    a = s(i0, c).toDouble(); b = s(i0 + 1, c).toDouble()
                }
                out[i * ch + c] = (a + (b - a) * fr).toInt().coerceIn(-32768, 32767).toShort()
            }
        }
        return out
    }
}

private class ShortBuf {
    var a = ShortArray(1 shl 18)
    var size = 0
    fun add(t: ShortArray) {
        if (size + t.size > a.size) a = a.copyOf(maxOf(a.size * 2, size + t.size))
        System.arraycopy(t, 0, a, size, t.size); size += t.size
    }
    fun toArray(): ShortArray = a.copyOf(size)
}

object VoiceStore {
    private val lock = Any()
    private const val MAX_SECONDS = 120          // longest voice that is imported (longer ones are cut)

    fun dir(ctx: Context): File = File(ctx.filesDir, "voices").also { it.mkdirs() }
    fun wav(ctx: Context, id: String) = File(dir(ctx), "$id.wav")
    fun img(ctx: Context, id: String) = File(dir(ctx), "$id.jpg")
    private fun meta(ctx: Context) = File(ctx.filesDir, "voices.json")
    private fun newId() = java.util.UUID.randomUUID().toString().replace("-", "").take(12)

    fun list(ctx: Context): MutableList<Voice> = synchronized(lock) {
        val out = ArrayList<Voice>()
        try {
            val a = JSONArray(meta(ctx).readText())
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val id = o.getString("id")
                if (wav(ctx, id).exists()) out.add(Voice(id, o.optString("name", "Voice"), img(ctx, id).exists(), o.optLong("ms")))
            }
        } catch (_: Throwable) {}
        out
    }

    fun save(ctx: Context, l: List<Voice>) = synchronized(lock) {
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("ms", it.ms)) }
        meta(ctx).writeText(a.toString())
    }

    private fun displayName(ctx: Context, uri: Uri): String {
        var n = ""
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) n = it.getString(0) ?: "" }
        } catch (_: Throwable) {}
        if (n.isEmpty()) n = uri.lastPathSegment ?: "Voice"
        n = n.substringBeforeLast('.').trim()
        return (if (n.isEmpty()) "Voice" else n).take(40)
    }

    /** audio or video file -> 48 kHz stereo WAV inside the app. */
    fun importMedia(ctx: Context, uri: Uri): Voice {
        val id = newId()
        val ms = decodeToWav(ctx, uri, wav(ctx, id))
        val v = Voice(id, displayName(ctx, uri), false, ms)
        synchronized(lock) { val l = list(ctx); l.add(v); save(ctx, l) }
        return v
    }

    private fun decodeToWav(ctx: Context, uri: Uri, out: File): Long {
        val ex = MediaExtractor()
        ex.setDataSource(ctx, uri, null)
        var track = -1
        var fmt: MediaFormat? = null
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) { track = i; fmt = f; break }
        }
        if (track < 0 || fmt == null) { ex.release(); throw IOException("no audio track") }
        ex.selectTrack(track)
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, null, null, 0)
        codec.start()
        var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val info = MediaCodec.BufferInfo()
        val acc = ShortBuf()
        var inDone = false
        var outDone = false
        var guard = 0
        try {
            while (!outDone) {
                if (!inDone) {
                    val ib = codec.dequeueInputBuffer(10000)
                    if (ib >= 0) {
                        val buf = codec.getInputBuffer(ib)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) { codec.queueInputBuffer(ib, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { codec.queueInputBuffer(ib, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val ob = codec.dequeueOutputBuffer(info, 10000)
                if (ob >= 0) {
                    val buf = codec.getOutputBuffer(ob)!!
                    if (info.size > 0) {
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        val sb = buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val tmp = ShortArray(sb.remaining()); sb.get(tmp); acc.add(tmp)
                    }
                    codec.releaseOutputBuffer(ob, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                    if (acc.size > rate * ch * MAX_SECONDS) outDone = true
                    guard = 0
                } else if (ob == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val nf = codec.outputFormat
                    rate = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else if (++guard > 2000) throw IOException("decoder stuck")
            }
        } finally {
            try { codec.stop() } catch (_: Throwable) {}
            try { codec.release() } catch (_: Throwable) {}
            ex.release()
        }
        if (acc.size == 0) throw IOException("empty audio")
        val pcm = Wav.convert(Wav.Data(rate, maxOf(1, ch), acc.toArray()), 48000, 2)
        Wav.write(out, 48000, 2, pcm)
        return pcm.size / 2 * 1000L / 48000
    }

    /** picture -> square JPEG (max 512 px) */
    fun compressImage(ctx: Context, uri: Uri, out: File): Boolean {
        try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            var s = 1
            while (o.outWidth / s > 1100 || o.outHeight / s > 1100) s *= 2
            val o2 = BitmapFactory.Options().apply { inSampleSize = s }
            val bm = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) } ?: return false
            val side = minOf(bm.width, bm.height)
            val sq = Bitmap.createBitmap(bm, (bm.width - side) / 2, (bm.height - side) / 2, side, side)
            val fin = if (side > 512) Bitmap.createScaledBitmap(sq, 512, 512, true) else sq
            FileOutputStream(out).use { fin.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            return true
        } catch (_: Throwable) { return false }
    }

    fun delete(ctx: Context, id: String) {
        synchronized(lock) {
            val l = list(ctx); l.removeAll { it.id == id }; save(ctx, l)
            wav(ctx, id).delete(); img(ctx, id).delete()
        }
    }

    /** ---- Export: one zip with manifest.json + audio/<id>.wav + images/<id>.jpg ---- */
    fun export(ctx: Context, os: OutputStream): Int {
        val l = list(ctx)
        ZipOutputStream(BufferedOutputStream(os)).use { z ->
            val m = JSONObject().put("app", "MHXVOICE").put("v", 1)
            val a = JSONArray()
            l.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("img", it.img).put("ms", it.ms)) }
            m.put("voices", a)
            z.putNextEntry(ZipEntry("manifest.json")); z.write(m.toString().toByteArray(Charsets.UTF_8)); z.closeEntry()
            for (v in l) {
                z.putNextEntry(ZipEntry("audio/${v.id}.wav")); wav(ctx, v.id).inputStream().use { it.copyTo(z) }; z.closeEntry()
                if (v.img) { z.putNextEntry(ZipEntry("images/${v.id}.jpg")); img(ctx, v.id).inputStream().use { it.copyTo(z) }; z.closeEntry() }
            }
        }
        return l.size
    }

    /** ---- Import: everything is added next to the voices that are already there ---- */
    fun importZip(ctx: Context, ins: InputStream): Int {
        val tmp = File(ctx.cacheDir, "imp")
        tmp.deleteRecursively(); tmp.mkdirs()
        var manifest: String? = null
        ZipInputStream(BufferedInputStream(ins)).use { z ->
            var e = z.nextEntry
            while (e != null) {
                val n = e.name
                if (!e.isDirectory) {
                    if (n == "manifest.json") manifest = z.readBytes().toString(Charsets.UTF_8)
                    else if (n.startsWith("audio/") || n.startsWith("images/")) {
                        val f = File(tmp, n.replace('/', '_'))      // flattened name: nothing can escape the folder
                        FileOutputStream(f).use { z.copyTo(it) }
                    }
                }
                z.closeEntry(); e = z.nextEntry
            }
        }
        val items = ArrayList<Triple<String, String, Long>>()      // old id, name, ms
        try {
            val a = JSONObject(manifest ?: "").getJSONArray("voices")
            for (i in 0 until a.length()) { val o = a.getJSONObject(i); items.add(Triple(o.getString("id"), o.optString("name", "Voice"), o.optLong("ms"))) }
        } catch (_: Throwable) {
            tmp.listFiles()?.filter { it.name.startsWith("audio_") && it.name.endsWith(".wav") }?.forEach {
                val id = it.name.removePrefix("audio_").removeSuffix(".wav"); items.add(Triple(id, id, 0L))
            }
        }
        var added = 0
        synchronized(lock) {
            val l = list(ctx)
            for ((old, name, ms) in items) {
                val a = File(tmp, "audio_$old.wav")
                if (!a.exists()) continue
                val id = newId()
                a.copyTo(wav(ctx, id), true)
                val im = File(tmp, "images_$old.jpg")
                if (im.exists()) im.copyTo(img(ctx, id), true)
                l.add(Voice(id, name.take(40), false, ms)); added++
            }
            save(ctx, l)
        }
        tmp.deleteRecursively()
        return added
    }
}
