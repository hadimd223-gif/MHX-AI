package com.mhx.voice

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import java.nio.ByteOrder

/** Picks an audio file, measures the pitch and tone of its first 30 s and saves them for "Customize". */
class PickVoiceActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (state != null) return
        Toast.makeText(this, "নিজের কণ্ঠ বা যাঁর অনুমতি আছে তাঁর অডিও দিন", Toast.LENGTH_LONG).show()
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*"), 7)
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri = data?.data
        if (res != RESULT_OK || uri == null) { finish(); return }
        val app = applicationContext
        Thread {
            val msg = try { analyse(app, uri) } catch (t: Throwable) { "অডিও পড়া যায়নি: " + t.javaClass.simpleName }
            runOnUiThread { Toast.makeText(app, msg, Toast.LENGTH_LONG).show(); finish() }
        }.start()
    }

    private fun analyse(ctx: Context, uri: Uri): String {
        val ex = MediaExtractor()
        ex.setDataSource(ctx, uri, null)
        val track = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
        val format = ex.getTrackFormat(track)
        ex.selectTrack(track)
        var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, 0)
        codec.start()
        var pcm = FloatArray(1 shl 16)
        var size = 0
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        val stopAt = System.currentTimeMillis() + 20000
        try {
            while (size < rate * 30 && System.currentTimeMillis() < stopAt) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10000)
                    if (i >= 0) {
                        val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    rate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else if (o >= 0) {
                    val b = codec.getOutputBuffer(o)!!
                    b.position(info.offset); b.limit(info.offset + info.size)
                    val s = b.order(ByteOrder.nativeOrder()).asShortBuffer()
                    while (s.remaining() >= channels) {
                        if (size == pcm.size) pcm = pcm.copyOf(size * 2)
                        pcm[size++] = s.get().toFloat()
                        repeat(channels - 1) { s.get() }
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally { codec.release(); ex.release() }
        size = minOf(size, rate * 30)

        // pitch: median of the clearly voiced frames; tone: how much of the energy sits in the low band
        val len = rate / 25
        val lo = rate / 400
        val hi = rate / 75
        val pitches = ArrayList<Double>()
        var at = 0
        while (at + len + hi < size) {
            var energy = 0.0
            for (i in 0 until len step 4) energy += pcm[at + i].toDouble() * pcm[at + i]
            if (Math.sqrt(energy / (len / 4)) > 500) {
                val c = DoubleArray(hi + 1)
                var max = 0.0
                for (t in lo..hi) {
                    var xy = 0.0; var xx = 1e-9; var yy = 1e-9
                    for (i in 0 until len step 4) {
                        val x = pcm[at + i]; val y = pcm[at + i + t]
                        xy += (x * y).toDouble(); xx += (x * x).toDouble(); yy += (y * y).toDouble()
                    }
                    c[t] = xy / Math.sqrt(xx * yy)
                    if (c[t] > max) max = c[t]
                }
                if (max > 0.6) {
                    var t = lo
                    while (t < hi && c[t] < max * 0.9) t++
                    while (t < hi && c[t + 1] > c[t]) t++
                    pitches.add(rate.toDouble() / t)
                }
            }
            at += len
        }
        if (pitches.size < 25) return "পরিষ্কার কথা পাওয়া যায়নি। গান বা শব্দ ছাড়া অডিও দিন"
        pitches.sort()
        val f0 = pitches[pitches.size / 2]
        val a = 0.1f * 48000 / rate
        var low = 0f
        var lowE = 0.0
        var all = 1.0
        for (i in 0 until size) {
            low += a * (pcm[i] - low)
            lowE += (low * low).toDouble(); all += (pcm[i] * pcm[i]).toDouble()
        }
        val tilt = ((lowE / all - 0.5) * 0.8).coerceIn(-0.3, 0.5)
        ctx.getSharedPreferences("mhxclone", Context.MODE_PRIVATE).edit()
            .putFloat("f0", f0.toFloat()).putFloat("tilt", tilt.toFloat()).apply()
        VoiceChanger.customF0 = f0
        VoiceChanger.customTilt = tilt
        return "Customize তৈরি হয়েছে (পিচ ${f0.toInt()} Hz)"
    }
}
