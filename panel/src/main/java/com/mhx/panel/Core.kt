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
        val output = StringBuilder()
        val reader = Thread {
            try { p.inputStream.bufferedReader().useLines { lines -> lines.forEach { output.append(it).append('\n') } } }
            catch (_: Throwable) {}
        }
        reader.start()
        if (!p.waitFor(45, java.util.concurrent.TimeUnit.SECONDS)) {
            p.destroyForcibly()
            reader.join(1000)
            Pair(124, output.toString() + "\nRoot command timed out")
        } else {
            reader.join(1500)
            Pair(p.exitValue(), output.toString())
        }
    } catch (e: Throwable) { Pair(-1, e.message ?: "su not found") }

    fun su(cmd: String): Pair<Int, String> = run(listOf("su", "-c"), cmd)

    /** Ask the installed root manager (Magisk/KernelSU/etc.) for a real uid=0 shell. */
    fun hasRoot(): Boolean {
        val r = su("id; echo __MHX_ROOT_OK__")
        return r.first == 0 && r.second.contains("uid=0") && r.second.contains("__MHX_ROOT_OK__")
    }

    private fun download(url: String, out: File): String? {
        return try {
        val parsed = URL(url)
        if (parsed.protocol !in listOf("http", "https")) return "শুধু HTTP/HTTPS ফাইল লিংক ব্যবহার করুন"
        val cn = parsed.openConnection() as HttpURLConnection
        cn.connectTimeout = 20000; cn.readTimeout = 90000; cn.instanceFollowRedirects = true
        cn.setRequestProperty("Cache-Control", "no-cache")
        cn.setRequestProperty("User-Agent", "MHX-Panel/1.0")
        try {
            val code = cn.responseCode
            if (code !in 200..299) return "ডাউনলোড ব্যর্থ (HTTP $code)"
            cn.inputStream.use { input -> out.outputStream().buffered().use { output ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    total += n
                    if (total > 256L * 1024 * 1024) return "ফাইল 256 MB-এর বেশি; নিরাপত্তার জন্য বন্ধ করা হয়েছে"
                    output.write(buf, 0, n)
                }
            } }
            if (out.length() <= 0L) "ডাউনলোড করা ফাইল খালি" else null
        } finally { cn.disconnect() }
        } catch (e: Throwable) { "ডাউনলোড হয়নি: ${e.message ?: "নেটওয়ার্ক সমস্যা"}" }
    }

    /** File name taken from the URL path. Literal '~' is meaningful and must never be rewritten. */
    private fun nameOf(url: String): String {
        val seg = try { URL(url).path.substringAfterLast('/') } catch (e: Throwable) { "" }
        // URLDecoder treats '+' as a space; protect literal plus before percent-decoding.
        // Tilde sequences such as ~2F and ~3D are literal filename characters, not aliases.
        val n = try { java.net.URLDecoder.decode(seg.replace("+", "%2B"), "UTF-8") } catch (e: Throwable) { seg }
        val safe = n.replace(Regex("[\\u0000-\\u001f/\\\\]"), "_").ifBlank { "file.bin" }
        return if (safe == "." || safe == "..") "file.bin" else safe
    }

    /** Keep an admin-selected basename exactly; reject only path traversal and control characters. */
    private fun exactInstallName(raw: String): String? {
        val n = raw.trim()
        if (n.isBlank() || n == "." || n == ".." || n.length > 255) return null
        if (n.any { it.code < 32 || it.code == 127 || it == '/' || it == '\\' }) return null
        return n
    }

    /** Android emulated-storage aliases as seen from a root mount namespace. */
    private fun realPath(t: String): String? {
        val aliases = listOf("/sdcard", "/storage/emulated/0", "/storage/self/primary", "/mnt/sdcard")
        for (pre in aliases) if (t == pre || t.startsWith("$pre/"))
            return "/data/media/0" + t.removePrefix(pre)
        return null
    }

    /**
     * Installs through a same-directory temporary file, verifies its size, then replaces the old file
     * directly (no backup is created). A trailing slash means directory;
     * otherwise an existing directory is detected, and a non-directory path is a file path.
     */
    private fun script(src: File, target: String, name: String, size: Long): String {
        return """
set -eu
T=${q(target)}
N=${q(name)}
S=${q(src.absolutePath)}
EXPECTED=${q(size.toString())}
case "${'$'}T" in
  */) D="${'$'}{T%/}"; [ -n "${'$'}D" ] || D=/; F="${'$'}D/${'$'}N" ;;
  *) if [ -d "${'$'}T" ]; then D="${'$'}T"; F="${'$'}D/${'$'}N"; else F="${'$'}T"; D="${'$'}{F%/*}"; if [ "${'$'}D" = "${'$'}F" ]; then D=/; fi; fi ;;
esac
[ -n "${'$'}D" ] || D=/
mkdir -p "${'$'}D" || { echo 'MKDIR_FAILED'; exit 11; }
# Never let mv treat the intended destination filename as a directory.
# That would silently create a second file inside it instead of replacing it.
if [ -d "${'$'}F" ]; then echo 'TARGET_IS_DIRECTORY'; exit 17; fi
TMP="${'$'}D/.mhx-${'$'}{F##*/}.tmp-${'$'}${'$'}"
cleanup() { rm -f "${'$'}TMP"; }
trap cleanup EXIT
[ -r "${'$'}S" ] || { echo 'SOURCE_NOT_READABLE'; exit 12; }
cat "${'$'}S" > "${'$'}TMP" || { echo 'WRITE_FAILED'; exit 12; }
ACTUAL=${'$'}(wc -c < "${'$'}TMP" | tr -d ' ')
[ "${'$'}ACTUAL" = "${'$'}EXPECTED" ] || { echo 'SIZE_MISMATCH'; exit 13; }
chmod 0644 "${'$'}TMP" 2>/dev/null || true
OWNER=${'$'}(stat -c %u:%g "${'$'}F" 2>/dev/null || stat -c %u:%g "${'$'}D" 2>/dev/null || true)
[ -z "${'$'}OWNER" ] || chown "${'$'}OWNER" "${'$'}TMP" 2>/dev/null || true
if command -v restorecon >/dev/null 2>&1; then restorecon "${'$'}TMP" 2>/dev/null || true; fi
# Same-directory rename replaces an existing file/symlink at exactly F.
# Do not fall back to a renamed copy or move into a directory.
mv -f "${'$'}TMP" "${'$'}F" || { echo 'REPLACE_FAILED'; exit 15; }
[ ! -e "${'$'}TMP" ] || { echo 'REPLACE_FAILED'; exit 15; }
[ ! -d "${'$'}F" ] || { echo 'TARGET_IS_DIRECTORY'; exit 17; }
if command -v restorecon >/dev/null 2>&1; then restorecon "${'$'}F" 2>/dev/null || true; fi
FINAL=${'$'}(wc -c < "${'$'}F" | tr -d ' ')
if [ "${'$'}FINAL" != "${'$'}EXPECTED" ]; then
  echo 'FINAL_VERIFY_FAILED'; exit 16
fi
echo "MHX_DEPLOY_OK:${'$'}F"
""".trimIndent()
    }

    /** Stable destination filename lets the Original URL replace the Custom file even when URL names differ. */
    fun fileName(url: String): String = nameOf(url)

    /** Downloads [url] and installs it at [target] using a root shell. */
    fun deploy(c: Context, url: String, target: String, installName: String? = null): String? {
        if (url.isBlank()) return "ফাইলের লিংক সেট করা নেই"
        if (target.isBlank() || !target.startsWith("/")) return "সঠিক absolute path দিন (যেমন /sdcard/Download/folder/)"
        if (target.any { it.code < 32 } || target.length > 400) return "পাথটি সঠিক নয়"
        val tmp = File(c.cacheDir, "mhx_download_${System.nanoTime()}.bin")
        try {
            val dlError = download(url, tmp)
            if (dlError != null) return dlError
            val name = if (!installName.isNullOrBlank()) {
                exactInstallName(installName) ?: return "ফাইলের নামটি সঠিক নয়; /, \\, বা control character ব্যবহার করবেন না"
            } else nameOf(url)
            val paths = linkedSetOf(target, realPath(target)).filterNotNull()
            // Magisk supports --mount-master; KernelSU/APatch commonly support ordinary `su -c`.
            val shells = listOf(listOf("su", "--mount-master", "-c"), listOf("su", "-c"))
            var last = "Root দিয়ে ফাইল বসানো যায়নি"
            for (path in paths) for (shell in shells) {
                val r = run(shell, script(tmp, path, name, tmp.length()))
                if (r.first == 0 && r.second.contains("MHX_DEPLOY_OK:")) return null
                last = when {
                    r.first == 124 -> "Root কমান্ডের সময়সীমা শেষ হয়েছে"
                    r.first == 11 || r.second.contains("MKDIR_FAILED") -> "ফোল্ডার তৈরি/অ্যাক্সেস করা যায়নি: $path"
                    r.first == 12 || r.second.contains("WRITE_FAILED") -> "Root Shell ডাউনলোড করা ফাইল পড়তে বা লিখতে পারেনি"
                    r.first == 13 || r.second.contains("SIZE_MISMATCH") -> "কপি করা ফাইলের সাইজ মেলেনি"
                    r.first == 15 || r.second.contains("REPLACE_FAILED") -> "নতুন ফাইল দিয়ে পুরোনো ফাইল রিপ্লেস করা যায়নি"
                    r.first == 16 || r.second.contains("FINAL_VERIFY_FAILED") -> "রিপ্লেসের পর ফাইলের সাইজ যাচাই ব্যর্থ হয়েছে"
                    r.first == 17 || r.second.contains("TARGET_IS_DIRECTORY") -> "গন্তব্যটি ফাইল নয়, ফোল্ডার। ফোল্ডার হলে পাথের শেষে / দিন; অ্যাপ নতুন ফাইল তৈরি করেনি।"
                    r.second.contains("denied", true) || r.second.contains("permission", true) -> "Root অনুমতি/SELinux এই পাথে প্রবেশ আটকে দিয়েছে: $path"
                    r.first == -1 -> "su কমান্ড চালু হয়নি: ${r.second.take(120)}"
                    else -> "Root দিয়ে বসানো যায়নি ($path): ${r.second.lineSequence().lastOrNull()?.take(100) ?: "অজানা ত্রুটি"}"
                }
            }
            return last
        } finally { tmp.delete() }
    }
}
