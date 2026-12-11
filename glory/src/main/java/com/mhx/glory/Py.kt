package com.mhx.glory

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.util.concurrent.Executors

/** One place that talks to Python (runner.py). Nothing here may block the UI thread. */
object Py {
    private val worker = Executors.newSingleThreadExecutor()
    private val urgent = Executors.newSingleThreadExecutor()   // STOP never waits behind a slow start / restart
    @Volatile private var ready = false
    @Volatile private var app: Context? = null

    private fun sp() = app!!.getSharedPreferences("glory_run", 0)

    /** Returns at once; Python boots on the worker, and later calls queue up behind it. */
    fun init(ctx: Context) {
        val c = ctx.applicationContext
        app = c
        if (ready) return
        worker.execute {
            if (ready) return@execute
            try {
                if (!Python.isStarted()) Python.start(AndroidPlatform(c))
                runner().callAttr("init", c.filesDir.absolutePath + "/glory")
                ready = true
            } catch (e: Exception) { android.util.Log.e("glory", "python init", e) }
        }
    }

    private fun runner() = Python.getInstance().getModule("runner")

    private const val IDLE_LOGS = "{\"last\":0,\"state\":\"IDLE\",\"up\":0,\"lines\":[]}"
    private const val IDLE_STATUS = "{\"state\":\"IDLE\",\"guild\":\"\"}"

    fun logs(since: Int): String = if (!ready) IDLE_LOGS else try { runner().callAttr("get_logs", since).toString() } catch (e: Exception) { IDLE_LOGS }
    fun status(): String = if (!ready) IDLE_STATUS else try { runner().callAttr("status").toString() } catch (e: Exception) { IDLE_STATUS }
    fun state(): String = try { org.json.JSONObject(status()).optString("state", "IDLE") } catch (e: Exception) { "IDLE" }

    fun configure(accountsJson: String, count: Int, cfg: String) {
        try { sp().edit().putString("acc", accountsJson).putInt("count", count).putString("cfg", cfg).apply() } catch (_: Exception) {}
        worker.execute { try { runner().callAttr("configure", accountsJson, count, cfg) } catch (_: Exception) {} }
    }

    fun command(text: String) {
        val l = text.trim().lowercase()
        val stop = l == "stop" || l == "/stop"
        if (stop) setResume(false)      // the user stopped the bots on purpose
        (if (stop && ready) urgent else worker).execute { try { runner().callAttr("command", text) } catch (_: Exception) {} }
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
            worker.execute {              // runs after init, so the state is real
                try {
                    val p = sp()
                    if (!p.getBoolean("resume", false)) return@execute
                    val guild = p.getString("guild", "") ?: ""
                    if (guild.isEmpty() || state() != "WAIT_GUILD") return@execute
                    val r = runner()
                    r.callAttr("configure", p.getString("acc", "[]"), p.getInt("count", 4), p.getString("cfg", "{}"))
                    r.callAttr("command", guild)
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
    }
}
