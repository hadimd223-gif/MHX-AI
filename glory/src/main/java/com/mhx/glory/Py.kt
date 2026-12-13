package com.mhx.glory

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.util.concurrent.Executors

/** One place that talks to Python (runner.py). Slow calls (start / stop / restart) run on a worker thread. */
object Py {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var ready = false
    @Volatile private var app: Context? = null

    private fun sp() = app!!.getSharedPreferences("glory_run", 0)

    @Synchronized fun init(ctx: Context) {
        app = ctx.applicationContext
        if (ready) return
        if (!Python.isStarted()) Python.start(AndroidPlatform(app!!))
        runner().callAttr("init", app!!.filesDir.absolutePath + "/glory")
        ready = true
    }

    private fun runner() = Python.getInstance().getModule("runner")

    fun logs(since: Int): String = try { runner().callAttr("get_logs", since).toString() } catch (e: Exception) { "{\"last\":0,\"state\":\"IDLE\",\"lines\":[]}" }
    fun status(): String = try { runner().callAttr("status").toString() } catch (e: Exception) { "{\"state\":\"IDLE\",\"guild\":\"\"}" }
    fun state(): String = try { org.json.JSONObject(status()).optString("state", "IDLE") } catch (e: Exception) { "IDLE" }

    fun configure(accountsJson: String, count: Int, cfg: String) {
        try { sp().edit().putString("acc", accountsJson).putInt("count", count).putString("cfg", cfg).apply() } catch (_: Exception) {}
        worker.execute { try { runner().callAttr("configure", accountsJson, count, cfg) } catch (_: Exception) {} }
    }

    fun command(text: String) {
        val l = text.trim().lowercase()
        if (l == "stop" || l == "/stop") setResume(false)      // the user stopped the bots on purpose
        worker.execute { try { runner().callAttr("command", text) } catch (_: Exception) {} }
    }

    /** Red button: wipes every saved account (files + remembered list). Returns "ok:<n>" or "busy". */
    fun clearAccounts(): String {
        return try {
            val r = runner().callAttr("clear_accounts").toString()
            if (r.startsWith("ok")) { try { sp().edit().remove("acc").putBoolean("resume", false).apply() } catch (_: Exception) {} }
            r
        } catch (e: Exception) { "error" }
    }

    fun start() { worker.execute { try { runner().callAttr("start") } catch (_: Exception) {} } }

    /** While the bots run we remember it, so that if Android kills the process the service brings them back by itself. */
    fun setResume(on: Boolean, guild: String? = null) {
        try { sp().edit().putBoolean("resume", on).apply { if (guild != null) putString("guild", guild) }.apply() } catch (_: Exception) {}
    }

    fun resumeIfNeeded() {
        try {
            val p = sp()
            if (!p.getBoolean("resume", false)) return
            val guild = p.getString("guild", "") ?: ""
            if (guild.isEmpty() || state() != "WAIT_GUILD") return
            worker.execute {
                try {
                    val r = runner()
                    r.callAttr("configure", p.getString("acc", "[]"), p.getInt("count", 4), p.getString("cfg", "{}"))
                    r.callAttr("command", guild)
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
    }
}
