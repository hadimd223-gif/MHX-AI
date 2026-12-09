package com.mhx.glory

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * PHONE LINK: the bots run on the server, but their internet traffic leaves from THIS phone.
 * One WebSocket to the server; the server sends OPEN host:port / DATA / CLOSE frames, the phone makes the real connections.
 * frame = type(1) + connection id(4) + payload.  1 OPEN | 2 DATA | 3 CLOSE (from server);  4 OPENED | 5 FAIL | 2 | 3 (to server)
 */
object Tunnel {
    @Volatile var connected = false
    @Volatile var wanted = false
    @Volatile var serverRun = false          // the server says bots are running
    @Volatile var lastRunAt = System.currentTimeMillis()

    private class Conn(val sock: Socket) { val q = LinkedBlockingQueue<ByteArray>() }

    private val client = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(15, TimeUnit.SECONDS).build()
    private val pool = Executors.newCachedThreadPool()
    private val conns = ConcurrentHashMap<Int, Conn>()
    private val h = Handler(Looper.getMainLooper())
    @Volatile private var ws: WebSocket? = null
    @Volatile private var ctx: Context? = null
    private var retry = 0

    private fun url(c: Context): String {
        val s = c.getString(R.string.server_url).trimEnd('/')
        val base = s.substringBefore("/glory").ifEmpty { s }
        return base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/api/glory/tunnel"
    }

    @Synchronized fun start(c: Context) {
        ctx = c.applicationContext; wanted = true
        if (ws == null) connect()
    }

    @Synchronized fun stop() {
        wanted = false
        try { ws?.close(1000, "bye") } catch (_: Throwable) {}
        ws = null; connected = false; closeAll()
    }

    private fun connect() {
        val c = ctx ?: return
        val tok = c.getSharedPreferences("glory", 0).getString("tok", "") ?: ""
        if (tok.isEmpty()) { ws = null; h.postDelayed({ if (wanted && ws == null) connect() }, 3000); return }
        val me = client.newWebSocket(Request.Builder().url(url(c)).header("X-Glory-Token", tok).build(), object : WebSocketListener() {
            override fun onOpen(w: WebSocket, r: Response) { connected = true; retry = 0 }
            override fun onMessage(w: WebSocket, text: String) {
                try { val on = org.json.JSONObject(text).optBoolean("run", false); serverRun = on; if (on) lastRunAt = System.currentTimeMillis() } catch (_: Throwable) {}
            }
            override fun onMessage(w: WebSocket, bytes: ByteString) { try { onFrame(w, bytes.toByteArray()) } catch (_: Throwable) {} }
            override fun onClosed(w: WebSocket, code: Int, reason: String) { lost(w) }
            override fun onFailure(w: WebSocket, t: Throwable, r: Response?) { lost(w) }
        })
        ws = me
    }

    @Synchronized private fun lost(w: WebSocket) {
        if (ws !== w) return
        ws = null; connected = false; closeAll()
        if (wanted) { retry = minOf(retry + 1, 6); h.postDelayed({ if (wanted && ws == null) connect() }, 1000L * retry) }
    }

    private fun closeAll() { for (c in conns.values) try { c.sock.close() } catch (_: Throwable) {}; conns.clear() }

    private fun frame(t: Int, id: Int, p: ByteArray = ByteArray(0)): ByteString {
        val b = ByteBuffer.allocate(5 + p.size); b.put(t.toByte()); b.putInt(id); b.put(p); return b.array().toByteString()
    }

    private fun onFrame(w: WebSocket, d: ByteArray) {
        if (d.size < 5) return
        val bb = ByteBuffer.wrap(d); val t = bb.get().toInt(); val id = bb.int
        val p = d.copyOfRange(5, d.size)
        when (t) {
            1 -> pool.execute { open(w, id, String(p)) }
            2 -> conns[id]?.q?.put(p)
            3 -> conns.remove(id)?.let { try { it.q.put(ByteArray(0)); it.sock.close() } catch (_: Throwable) {} }
        }
    }

    private fun open(w: WebSocket, id: Int, target: String) {
        val host = target.substringBeforeLast(":"); val port = target.substringAfterLast(":").toIntOrNull() ?: 443
        val s = Socket()
        try { s.tcpNoDelay = true; s.connect(InetSocketAddress(host, port), 10000) } catch (_: Throwable) { try { s.close() } catch (_: Throwable) {}; w.send(frame(5, id)); return }
        val c = Conn(s); conns[id] = c
        w.send(frame(4, id))
        pool.execute {          // server -> internet
            try { val o = s.getOutputStream(); while (true) { val x = c.q.take(); if (x.isEmpty()) break; o.write(x); o.flush() } } catch (_: Throwable) {}
            try { s.close() } catch (_: Throwable) {}
        }
        try {                    // internet -> server
            val i = s.getInputStream(); val buf = ByteArray(16384)
            while (true) { val n = i.read(buf); if (n < 0) break; if (!w.send(frame(2, id, buf.copyOf(n)))) break }
        } catch (_: Throwable) {}
        if (conns.remove(id) != null) { try { w.send(frame(3, id)) } catch (_: Throwable) {} }
        try { c.q.put(ByteArray(0)); s.close() } catch (_: Throwable) {}
    }
}
