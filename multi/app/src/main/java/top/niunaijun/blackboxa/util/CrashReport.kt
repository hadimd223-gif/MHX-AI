package top.niunaijun.blackboxa.util

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import top.niunaijun.blackbox.core.CrashHandler
import java.io.File

object CrashReport {
    fun share(context: Context) {
        val text = StringBuilder("MHX fix6 | Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) | ")
            .append("${Build.MANUFACTURER} ${Build.MODEL} | ${Build.SUPPORTED_ABIS.joinToString()}\n")
        // also covers native crashes, which the Java handler cannot see
        if (Build.VERSION.SDK_INT >= 30) {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.getHistoricalProcessExitReasons(context.packageName, 0, 8).forEach {
                text.append("${it.processName} reason=${it.reason} status=${it.status} ${it.description}\n")
            }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            text.append(nativeTrace(context))
        }
        File(context.filesDir, "tombstones").listFiles()?.maxByOrNull { it.lastModified() }?.let {
            text.append("== tombstone ==\n").append(it.readText().take(8000)).append("\n")
        }
        val file = CrashHandler.logFile()
        if (file.exists()) text.append(file.readText().takeLast(20000))
        val intent = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text.toString())
        context.startActivity(Intent.createChooser(intent, "Crash Log"))
    }

    // Android keeps the native tombstone (protobuf); its readable strings name the abort and the frames
    private fun nativeTrace(context: Context): String = try {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val bytes = am.getHistoricalProcessExitReasons(context.packageName, 0, 16)
            .filter { it.reason == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE }
            .asSequence()
            .mapNotNull { info -> info.traceInputStream?.use { it.readBytes() } }
            .firstOrNull()
        if (bytes == null) {
            "no native trace\n"
        } else {
            val all = Regex("[ -~]{6,}").findAll(String(bytes, Charsets.ISO_8859_1))
                .map { it.value }.distinct().toList()
            val key = Regex("(?i)abort|check failed|jni |fatal|error|blackbox|shadowhook|pine")
            "== native ==\n" + all.filter { key.containsMatchIn(it) }.joinToString("\n").take(6000) +
                "\n== head ==\n" + all.joinToString("\n").take(6000) + "\n"
        }
    } catch (e: Exception) {
        "trace read failed: $e\n"
    }
}
