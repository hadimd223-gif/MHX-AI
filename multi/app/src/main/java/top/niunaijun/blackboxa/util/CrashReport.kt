package top.niunaijun.blackboxa.util

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import top.niunaijun.blackbox.core.CrashHandler

object CrashReport {
    fun share(context: Context) {
        val text = StringBuilder("MHX fix4 | Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) | ")
            .append("${Build.MANUFACTURER} ${Build.MODEL} | ${Build.SUPPORTED_ABIS.joinToString()}\n")
        // also covers native crashes, which the Java handler cannot see
        if (Build.VERSION.SDK_INT >= 30) {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.getHistoricalProcessExitReasons(context.packageName, 0, 8).forEach {
                text.append("${it.processName} reason=${it.reason} status=${it.status} ${it.description}\n")
            }
        }
        val file = CrashHandler.logFile()
        if (file.exists()) text.append(file.readText().takeLast(20000))
        val intent = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text.toString())
        context.startActivity(Intent.createChooser(intent, "Crash Log"))
    }
}
