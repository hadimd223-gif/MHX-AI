package com.mhx.ai

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Tiny helper for calling the MHX AI server with the logged-in user's token. */
object Net {
    fun post(ctx: Context, path: String, body: JSONObject, timeout: Int = 15000): JSONObject? = try {
        val tok = ctx.getSharedPreferences("mhx", 0).getString("t", "") ?: ""
        val c = URL(ctx.getString(R.string.server_url).trimEnd('/') + path).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = timeout; c.readTimeout = timeout; c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("X-Token", tok)
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val ok = c.responseCode == 200
        val txt = (if (ok) c.inputStream else c.errorStream).bufferedReader().readText()
        if (ok) JSONObject(txt) else null
    } catch (_: Exception) { null }
}
