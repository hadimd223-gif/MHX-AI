package com.mhx.glory

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.util.concurrent.Executors

/** One place that talks to Python (runner.py). Slow calls (start / stop / restart) run on a worker thread. */
object Py {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var ready = false

    @Synchronized fun init(ctx: Context) {
        if (ready) return
        val app = ctx.applicationContext
        if (!Python.isStarted()) Python.start(AndroidPlatform(app))
        runner().callAttr("init", app.filesDir.absolutePath + "/glory")
        ready = true
    }

    private fun runner() = Python.getInstance().getModule("runner")

    fun logs(since: Int): String = try { runner().callAttr("get_logs", since).toString() } catch (e: Exception) { "{\"last\":0,\"state\":\"IDLE\",\"lines\":[]}" }
    fun status(): String = try { runner().callAttr("status").toString() } catch (e: Exception) { "{\"state\":\"IDLE\",\"guild\":\"\"}" }
    fun state(): String = try { org.json.JSONObject(status()).optString("state", "IDLE") } catch (e: Exception) { "IDLE" }
    fun configure(accountsJson: String, count: Int, cfg: String) { worker.execute { try { runner().callAttr("configure", accountsJson, count, cfg) } catch (_: Exception) {} } }
    fun command(text: String) { worker.execute { try { runner().callAttr("command", text) } catch (_: Exception) {} } }
    fun start() { worker.execute { try { runner().callAttr("start") } catch (_: Exception) {} } }
}
