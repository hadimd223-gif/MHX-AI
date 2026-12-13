package com.mhx.glory

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform

/** Thin bridge to src/main/python/runner.py (the engine runs on the phone through Chaquopy). */
object Py {
    private var ctx: Context? = null
    @Volatile private var ready = false
    @Volatile var initError = ""

    fun attach(c: Context) { if (ctx == null) ctx = c.applicationContext }

    @Synchronized fun init(c: Context) {
        if (ready) return
        val app = c.applicationContext; ctx = app
        try {
            if (!Python.isStarted()) Python.start(AndroidPlatform(app))
            Python.getInstance().getModule("runner").callAttr("init", app.filesDir.absolutePath)
            ready = true; initError = ""
        } catch (e: Throwable) { initError = e.message ?: e.toString(); throw e }
    }

    private fun ensure(): Boolean { if (!ready) ctx?.let { try { init(it) } catch (_: Throwable) {} }; return ready }
    private fun py() = Python.getInstance().getModule("runner")
    private fun prefs() = ctx?.getSharedPreferences("glory", 0)

    @Volatile private var errShown = false

    /** Never blocks (polled every second): before the engine is ready it returns an empty page; a start-up error is shown once. */
    fun logs(since: Int): String {
        if (!ready) {
            if (initError.isNotEmpty() && !errShown) {
                errShown = true
                val m = "[SYSTEM] Engine error: " + initError.replace("\"", "'").replace("\n", " ").take(300)
                return "{\"last\":1,\"state\":\"IDLE\",\"up\":0,\"lines\":[{\"i\":1,\"t\":\"\",\"m\":\"$m\"}]}"
            }
            return "{\"last\":0,\"state\":\"IDLE\",\"up\":0,\"lines\":[]}"
        }
        return try { py().callAttr("get_logs", since).toString() } catch (_: Throwable) { "{}" }
    }
    fun status(): String = try { if (ensure()) py().callAttr("status").toString() else "{}" } catch (_: Throwable) { "{}" }
    fun configure(accounts: String, count: Int, cfg: String) { try { if (ensure()) py().callAttr("configure", accounts, count, cfg) } catch (_: Throwable) {} }
    fun clearAccounts(): String = try { if (ensure()) py().callAttr("clear_accounts").toString() else "ok:0" } catch (_: Throwable) { "ok:0" }

    fun commandSync(t: String) { try { if (ensure()) py().callAttr("command", t) } catch (_: Throwable) {} }
    /** Commands can take a moment (account set-up) -> never on the UI thread. */
    fun command(t: String) { Thread { commandSync(t) }.start() }

    /** Remember the running guild: if Android kills the process while the bots run, the service starts them again. */
    fun setResume(on: Boolean, guild: String = "") {
        try { prefs()?.edit()?.apply { putBoolean("resume", on); if (on && guild.isNotEmpty()) putString("resume_guild", guild) }?.apply() } catch (_: Throwable) {}
    }
    fun resumeIfNeeded() {
        try {
            val p = prefs() ?: return
            val g = p.getString("resume_guild", "") ?: ""
            if (p.getBoolean("resume", false) && g.isNotEmpty()) command(g)
        } catch (_: Throwable) {}
    }
}
