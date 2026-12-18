package com.mhx.panel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.provider.Settings
import android.util.LruCache
import android.widget.ImageView
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Shared state + server calls for the app and the floating window. */
object Panel {
    @Volatile var rev = 0
    @Volatile var cfg: JSONObject? = null          // last full config from /api/panel/config (settings + buttons)
    @Volatile var pub: JSONObject? = null          // /api/panel/public (settings + packages) – usable before login
    @Volatile var pubRev = -1
    @Volatile var tier = ""
    @Volatile var until = 0.0
    @Volatile var skew = 0.0                       // server clock - phone clock (seconds)

    fun prefs(c: Context) = c.getSharedPreferences("panel", Context.MODE_PRIVATE)
    fun token(c: Context) = prefs(c).getString("token", "") ?: ""
    fun cid(c: Context): String = Settings.Secure.getString(c.contentResolver, Settings.Secure.ANDROID_ID) ?: ""
    fun appVersion(c: Context): String = try { c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "" } catch (e: Throwable) { "" }
    fun dev(c: Context): JSONObject = JSONObject().put("model", Build.MODEL).put("android", Build.VERSION.RELEASE).put("app", appVersion(c))

    /** Setting value. After login the live config is the truth; before login the public one is used. */
    fun s(k: String, d: String = ""): String {
        val src = cfg?.optJSONObject("settings") ?: pub?.optJSONObject("settings")
        val v = src?.optString(k, "") ?: ""
        return if (v.isNotBlank()) v else d
    }

    fun remaining(): Long = (until - (System.currentTimeMillis() / 1000.0 + skew)).toLong()

    /** Blocking. Returns the HTTP code (0 = no network). cfg is replaced only when the admin changed something. */
    fun refresh(c: Context): Int {
        val body = JSONObject().put("cid", cid(c)).put("dev", dev(c)).put("rev", rev).put("tier", tier)
        val (code, txt) = Net.post(c, "/api/panel/config", body.toString(), token(c))
        if (code != 200) {
            if (code == 401 || code == 403) prefs(c).edit().remove("token").apply()
            return code
        }
        val j = try { JSONObject(txt) } catch (e: Exception) { return 0 }
        rev = j.optInt("rev", rev)
        tier = j.optString("tier", tier)
        until = j.optDouble("until", until)
        val now = j.optDouble("now", 0.0)
        if (now > 0) skew = now - System.currentTimeMillis() / 1000.0
        if (!j.optBoolean("same", false)) cfg = j
        return 200
    }

    /** Blocking. true when the public settings/packages changed. */
    fun fetchPublic(c: Context): Boolean {
        val (code, txt) = Net.get(c, "/api/panel/public")
        if (code != 200) return false
        val j = try { JSONObject(txt) } catch (e: Exception) { return false }
        val changed = pub == null || j.optInt("rev") != pubRev
        pub = j; pubRev = j.optInt("rev")
        return changed
    }

    fun clearSession(c: Context) {
        prefs(c).edit().remove("token").apply()
        cfg = null; rev = 0; tier = ""; until = 0.0
    }
}

object Img {
    private val cache = LruCache<String, Bitmap>(16)

    fun load(url: String?, v: ImageView) {
        if (url.isNullOrBlank()) return
        if (v.tag == url) return
        v.tag = url
        val hit = cache.get(url)
        if (hit != null) { v.setImageBitmap(hit); return }
        Thread {
            try {
                val cn = URL(url).openConnection() as HttpURLConnection
                cn.connectTimeout = 10000; cn.readTimeout = 15000; cn.instanceFollowRedirects = true
                val raw = cn.inputStream.use { it.readBytes() }
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(raw, 0, raw.size, o)
                var ss = 1
                while (o.outWidth / ss > 600) ss *= 2
                val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = ss })
                if (bmp != null) {
                    cache.put(url, bmp)
                    v.post { if (v.tag == url) v.setImageBitmap(bmp) }
                }
            } catch (_: Throwable) {
                v.post { if (v.tag == url) v.tag = null }
            }
        }.start()
    }
}

object Root {
    private fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    private fun run(args: List<String>, script: String): Pair<Int, String> = try {
        val p = ProcessBuilder(args + script).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        Pair(p.waitFor(), out)
    } catch (e: Throwable) { Pair(-1, e.message ?: "su not found") }

    fun su(cmd: String): Pair<Int, String> = run(listOf("su", "-c"), cmd)

    fun hasRoot(): Boolean = su("id").second.contains("uid=0")

    private fun download(url: String, out: File): Boolean = try {
        val cn = URL(url).openConnection() as HttpURLConnection
        cn.connectTimeout = 20000; cn.readTimeout = 60000; cn.instanceFollowRedirects = true
        cn.setRequestProperty("Cache-Control", "no-cache")
        if (cn.responseCode != 200) false else {
            cn.inputStream.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
            out.length() > 0
        }
    } catch (e: Throwable) { false }

    /** File name taken from the link (…/name.ext?x=1 -> name.ext). */
    private fun nameOf(url: String): String {
        val seg = try { URL(url).path.substringAfterLast('/') } catch (e: Throwable) { url.substringBefore('?').substringAfterLast('/') }
        val n = try { java.net.URLDecoder.decode(seg, "UTF-8") } catch (e: Throwable) { seg }
        return n.replace(Regex("[\\u0000-\\u001f/]"), "_").ifBlank { "file.bin" }
    }

    /** Real storage path: some root shells do not see the emulated /sdcard of the app, /data/media/0 is the same place. */
    private fun realPath(t: String): String? {
        for (pre in listOf("/sdcard", "/storage/emulated/0", "/storage/self/primary", "/mnt/sdcard")) {
            if (t == pre || t.startsWith("$pre/")) return "/data/media/0" + t.removePrefix(pre)
        }
        return null
    }

    private fun script(src: File, target: String, name: String, size: Long): String {
        val guessDir = if (target.substringAfterLast('/').contains('.')) 0 else 1
        return """
T=${q(target)}; N=${q(name)}; S=${q(src.absolutePath)}; G=$guessDir
case "${'$'}T" in
*/) D="${'$'}{T%/}"; F="${'$'}D/${'$'}N";;
*) if [ -d "${'$'}T" ] || { [ "${'$'}G" = 1 ] && [ ! -f "${'$'}T" ]; }; then D="${'$'}T"; F="${'$'}T/${'$'}N"; else D="${'$'}{T%/*}"; F="${'$'}T"; fi;;
esac
[ -z "${'$'}D" ] && D=/
mkdir -p "${'$'}D" || exit 11
cat "${'$'}S" > "${'$'}F" || exit 12
chmod 666 "${'$'}F" 2>/dev/null
o=${'$'}(stat -c %u:%g "${'$'}D" 2>/dev/null) && chown "${'$'}o" "${'$'}F" 2>/dev/null
restorecon "${'$'}F" 2>/dev/null
[ "${'$'}(wc -c < "${'$'}F")" -eq $size ] || exit 13
echo "OK:${'$'}F"
"""
    }

    /**
     * Downloads [url] and puts it into [target] with root. [target] may be a FOLDER (the file keeps the name from the link)
     * or a full file path. Several root styles are tried. Returns null on success, otherwise a short error text.
     */
    fun deploy(c: Context, url: String, target: String): String? {
        if (url.isBlank()) return "লিংক সেট করা নেই"
        if (!target.startsWith("/")) return "পাথ সেট করা নেই"
        val tmp = File(c.cacheDir, "dl_" + System.nanoTime() + ".bin")
        try {
            if (!download(url, tmp)) return "ডাউনলোড হয়নি (লিংক / ইন্টারনেট দেখুন)"
            val name = nameOf(url)
            val shells = listOf(listOf("su", "-c"), listOf("su", "--mount-master", "-c"))
            val paths = listOfNotNull(target, realPath(target))
            var last = ""
            for (p in paths) for (sh in shells) {
                val r = run(sh, script(tmp, p, name, tmp.length()))
                if (r.first == 0 && r.second.contains("OK:")) return null
                last = when {
                    r.first == 11 -> "ফোল্ডার বানানো যায়নি"
                    r.first == 12 -> "ফাইল লেখা যায়নি"
                    r.first == 13 -> "ফাইলের সাইজ মেলেনি"
                    r.second.contains("denied", true) || r.first == -1 -> "Root পারমিশন দেওয়া হয়নি"
                    else -> "Root দিয়ে বসানো যায়নি"
                }
            }
            return last
        } finally {
            tmp.delete()
        }
    }
}
