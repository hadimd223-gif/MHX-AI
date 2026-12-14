package com.mhx.voice

import android.content.Context
import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

/** Runs shell commands with Shizuku (shell power) or root (su). */
object Priv {
    const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
    @Volatile private var rootState = -1          // -1 not checked, 0 no, 1 yes

    fun shizukuInstalled(ctx: Context): Boolean = try { ctx.packageManager.getPackageInfo(SHIZUKU_PKG, 0); true } catch (_: Throwable) { false }
    fun shizukuRunning(): Boolean = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
    fun shizukuGranted(): Boolean = try {
        shizukuRunning() && !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) { false }

    fun requestShizuku(code: Int) { try { if (!Shizuku.isPreV11()) Shizuku.requestPermission(code) } catch (_: Throwable) {} }

    fun rootCached(): Int = rootState

    fun rootOk(force: Boolean = false): Boolean {
        if (!force && rootState >= 0) return rootState == 1
        val r = try {
            val p = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
            val res = finish(p, 25000)
            if (res.second.contains("uid=0")) true else {
                // some su builds only read commands from stdin
                val p2 = ProcessBuilder("su").redirectErrorStream(true).start()
                try { p2.outputStream.use { it.write("id\nexit\n".toByteArray()) } } catch (_: Throwable) {}
                finish(p2, 8000).second.contains("uid=0")
            }
        } catch (_: Throwable) { false }
        rootState = if (r) 1 else 0
        return r
    }

    private fun shizukuProc(cmd: String): Process? = try {
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
    } catch (_: Throwable) { null }

    /** Starts a command (mode = "shizuku" or "root") and returns the running process. stderr is merged into stdout. */
    fun start(cmd: String, mode: String): Process? {
        val full = "( $cmd ) 2>&1"
        return try {
            when (mode) {
                "shizuku" -> shizukuProc(full)
                "root" -> ProcessBuilder("su", "-c", full).redirectErrorStream(true).start()
                else -> null
            }
        } catch (_: Throwable) { null }
    }

    fun finish(p: Process, timeoutMs: Long): Pair<Int, String> {
        val sb = StringBuilder()
        val rd = Thread { try { p.inputStream.bufferedReader().forEachLine { sb.appendLine(it) } } catch (_: Throwable) {} }
        rd.start()
        var code = -1
        val w = Thread { try { code = p.waitFor() } catch (_: Throwable) {} }
        w.start()
        w.join(timeoutMs)
        if (w.isAlive) { try { p.destroy() } catch (_: Throwable) {}; code = -2 }
        rd.join(500)
        return Pair(code, sb.toString())
    }

    /** Runs a command, optionally feeding bytes to its stdin, and waits for it. */
    fun run(cmd: String, mode: String, timeoutMs: Long = 8000, input: ByteArray? = null): Pair<Int, String> {
        val p = start(cmd, mode) ?: return Pair(-1, "could not start ($mode)")
        try {
            if (input != null) p.outputStream.use { it.write(input) } else p.outputStream.close()
        } catch (_: Throwable) {}
        return finish(p, timeoutMs)
    }
}
