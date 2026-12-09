package com.mhx.glory

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** The bot engine runs on the server (server.py). This object only sends the Guild UID / commands and reads the console over HTTP. */
object Py {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var app: Context? = null

    fun init(ctx: Context) { app = ctx.applicationContext }

    private fun sp() = app!!.getSharedPreferences("glory", 0)
    private fun base(): String { val s = app!!.getString(R.string.server_url).trimEnd('/'); return s.substringBefore("/glory").ifEmpty { s } }
    fun setToken(t: String) { try { sp().edit().putString("tok", t).apply() } catch (_: Exception) {} }

    private fun post(path: String, body: JSONObject = JSONObject(), timeout: Int = 8000): String {
        val tok = sp().getString("tok", "") ?: ""
        if (tok.isEmpty()) throw IllegalStateException("no token")
        val c = URL(base() + "/api/glory/bot/" + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.connectTimeout = timeout; c.readTimeout = timeout; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("X-Glory-Token", tok)
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            return c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }

    fun logs(since: Int): String = try { post("logs", JSONObject().put("since", since)) } catch (e: Exception) { "{\"last\":0,\"state\":\"IDLE\",\"guild\":\"\",\"lines\":[]}" }
    fun state(): String = try { JSONObject(post("status")).optString("state", "IDLE") } catch (e: Exception) { "IDLE" }

    fun command(text: String) { worker.execute { try { post("command", JSONObject().put("text", text)) } catch (_: Exception) {} } }
}
