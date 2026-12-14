package com.mhx.voice

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL

object Net {
    fun base(ctx: Context): String = ctx.getString(R.string.server_url).trimEnd('/')

    /** POST json to the MHX server. Returns (http code, body). code 0 = no network. */
    fun post(ctx: Context, path: String, body: String, token: String = ""): Pair<Int, String> {
        return try {
            val c = URL(base(ctx) + path).openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.connectTimeout = 12000; c.readTimeout = 20000; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            if (token.isNotEmpty()) c.setRequestProperty("X-Voice-Token", token)
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val txt = (if (code in 200..399) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
            Pair(code, txt)
        } catch (e: Throwable) {
            Pair(0, "{\"error\":\"Network error\"}")
        }
    }

    fun get(ctx: Context, path: String): Pair<Int, String> {
        return try {
            val c = URL(base(ctx) + path).openConnection() as HttpURLConnection
            c.connectTimeout = 12000; c.readTimeout = 20000
            val code = c.responseCode
            val txt = (if (code in 200..399) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
            Pair(code, txt)
        } catch (e: Throwable) {
            Pair(0, "{\"error\":\"Network error\"}")
        }
    }
}
