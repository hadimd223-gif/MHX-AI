package com.mhx.glory

import android.content.Context
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Talks to Railway's public GraphQL API straight from the user's phone (the token never touches our server). */
object Railway {
    private const val URL = "https://backboard.railway.com/graphql/v2"
    const val PASSWORD = "@mhxffv11"            // same value the build puts (as a hash) on top of every .py
    private const val PREFIX = "mhx-glory"
    private val PIP = "aiohttp httpx requests urllib3 pycryptodome protobuf>=7.35.1 protobuf-decoder blackboxprotobuf colorama google-play-scraper"
    private val JSON = "application/json".toMediaType()
    private val http = OkHttpClient.Builder().callTimeout(60, TimeUnit.SECONDS).build()

    class Err(msg: String) : Exception(msg)

    // Railway has only 4 regions (no Bangladesh / India): Asia -> Singapore is the nearest.
    val REGIONS = linkedMapOf(
        "auto" to "Auto",
        "asia-southeast1-eqsg3a" to "Singapore",
        "europe-west4-drams3a" to "Europe",
        "us-east4-eqdc4a" to "US East",
        "us-west2" to "US West")

    fun autoRegion(ctx: Context): String {
        val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE) as? android.telephony.TelephonyManager
        val cc = (tm?.networkCountryIso?.takeIf { it.isNotBlank() } ?: tm?.simCountryIso?.takeIf { it.isNotBlank() }
            ?: Locale.getDefault().country).uppercase()
        val asia = setOf("BD","IN","PK","LK","NP","BT","MV","MM","TH","VN","MY","SG","ID","PH","KH","LA","BN","CN","HK","TW","JP","KR","AU","NZ","AE","SA","QA","KW","OM","BH")
        val eu = setOf("GB","IE","FR","DE","ES","PT","IT","NL","BE","CH","AT","SE","NO","DK","FI","PL","CZ","RO","GR","TR","UA","RU","EG","ZA","NG","KE","MA")
        return when {
            cc in asia -> "asia-southeast1-eqsg3a"
            cc in eu -> "europe-west4-drams3a"
            cc in setOf("US","CA","MX") -> "us-west2"
            else -> "us-east4-eqdc4a"
        }
    }

    private fun gql(token: String, query: String, vars: JSONObject = JSONObject()): JSONObject {
        val body = JSONObject().put("query", query).put("variables", vars).toString().toRequestBody(JSON)
        val req = Request.Builder().url(URL).header("Authorization", "Bearer $token").post(body).build()
        val resp = http.newCall(req).execute()
        val code = resp.code
        val txt = try { resp.body?.string().orEmpty() } finally { resp.close() }
        val j = try { JSONObject(txt) } catch (_: Exception) { throw Err("HTTP $code") }
        if (j.has("errors")) throw Err(j.getJSONArray("errors").getJSONObject(0).optString("message", "error"))
        return j.getJSONObject("data")
    }

    /** Account token check. Workspace / project tokens do not work for `me`. */
    fun verify(token: String): String =
        gql(token, "query{me{name email}}").getJSONObject("me").let { it.optString("name").ifBlank { it.optString("email") } }

    private fun bundle(ctx: Context): String {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for (n in ctx.assets.list("engine").orEmpty()) {
                z.putNextEntry(ZipEntry(n)); z.write(ctx.assets.open("engine/$n").readBytes()); z.closeEntry()
            }
        }
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private const val BOOT = """import os,base64,io,zipfile,subprocess,sys
d=base64.b64decode(''.join(os.environ['MHX_C%d'%i] for i in range(int(os.environ['MHX_N']))))
os.makedirs('/app',exist_ok=True)
zipfile.ZipFile(io.BytesIO(d)).extractall('/app')
def pip(*a): return subprocess.call([sys.executable,'-m','pip','install','--no-cache-dir','--disable-pip-version-check','--root-user-action=ignore']+list(a))
P=os.environ['MHX_PIP'].split()
PB=[x for x in P if x.startswith('protobuf>=')][0]
print('MHX: installing modules',flush=True)
pip(PB)
for x in P:
    if x!=PB and x!='blackboxprotobuf': pip(x)
pip('--no-deps','blackboxprotobuf'); pip('six')
pip(PB)
subprocess.call([sys.executable,'-c','import google.protobuf as g;print("MHX: protobuf",g.__version__);from google.protobuf import runtime_version'])
os.chdir('/app')
print('MHX: starting engine',flush=True)
os.execv(sys.executable,[sys.executable,'railway_entry.py'])"""

    /** Creates ONE project in the user's account, puts the python files inside, starts it. Returns the project id. */
    fun start(ctx: Context, token: String, guild: String, bots: Int, regionPref: String, cfg: JSONObject = JSONObject(), accounts: String = "[]"): String {
        val region = if (regionPref == "auto") autoRegion(ctx) else regionPref
        val b64 = bundle(ctx)
        val chunks = b64.chunked(24000)
        val vars = JSONObject().put("MHX_KEY", PASSWORD).put("GUILD_UID", guild).put("BOT_COUNT", bots.toString())
            .put("MHX_PIP", PIP).put("MHX_BOOT", BOOT).put("MHX_N", chunks.size.toString()).put("PYTHONUNBUFFERED", "1")
            .put("MHX_CFG", cfg.toString()).put("MHX_TTL", ((cfg.optInt("session_min", 35).coerceAtLeast(1)) * 60 + 240).toString()).put("MHX_RW_TOKEN", token)
        if (accounts.length > 2 && accounts.length < 20000) vars.put("MHX_ACCOUNTS", accounts)
        chunks.forEachIndexed { i, c -> vars.put("MHX_C$i", c) }

        val pin = JSONObject().put("name", "$PREFIX-${System.currentTimeMillis() % 100000}")
        // Railway requires a workspaceId: take the first workspace of the account
        var wsId = ""
        try { val ws = gql(token, "query{me{workspaces{id name}}}").getJSONObject("me").getJSONArray("workspaces"); if (ws.length() > 0) wsId = ws.getJSONObject(0).getString("id") } catch (_: Exception) {}
        if (wsId.isEmpty()) try { val ws = gql(token, "query{workspaces{id}}").getJSONArray("workspaces"); if (ws.length() > 0) wsId = ws.getJSONObject(0).getString("id") } catch (_: Exception) {}
        if (wsId.isEmpty()) throw Err("Workspace পাওয়া যায়নি — Railway-তে একটা workspace আছে কিনা দেখুন, তারপর নতুন Account token বানান")
        pin.put("workspaceId", wsId)
        val p = gql(token, "mutation(\$i:ProjectCreateInput!){projectCreate(input:\$i){id environments{edges{node{id}}}}}",
            JSONObject().put("i", pin)).getJSONObject("projectCreate")
        val pid = p.getString("id")
        val env = p.getJSONObject("environments").getJSONArray("edges").getJSONObject(0).getJSONObject("node").getString("id")
        save(ctx, pid, token); vars.put("MHX_PID", pid)
        try {
            val sid = gql(token, "mutation(\$i:ServiceCreateInput!){serviceCreate(input:\$i){id}}", JSONObject().put("i", JSONObject()
                .put("projectId", pid).put("environmentId", env).put("name", "engine")
                .put("source", JSONObject().put("image", "python:3.11-slim")).put("variables", vars))).getJSONObject("serviceCreate").getString("id")
            gql(token, "mutation(\$s:String!,\$e:String!,\$i:ServiceInstanceUpdateInput!){serviceInstanceUpdate(serviceId:\$s,environmentId:\$e,input:\$i)}",
                JSONObject().put("s", sid).put("e", env).put("i", JSONObject().put("region", region)
                    .put("startCommand", "python -c \"import os;exec(os.environ['MHX_BOOT'])\"")))
            try { gql(token, "mutation(\$s:String!,\$e:String!,\$i:ServiceInstanceUpdateInput!){serviceInstanceUpdate(serviceId:\$s,environmentId:\$e,input:\$i)}",
                JSONObject().put("s", sid).put("e", env).put("i", JSONObject().put("restartPolicyType", "NEVER"))) } catch (_: Exception) {}  // best effort: no crash-loop that creates accounts again and again
            gql(token, "mutation(\$s:String!,\$e:String!){serviceInstanceDeploy(serviceId:\$s,environmentId:\$e)}",
                JSONObject().put("s", sid).put("e", env))
            ctx.getSharedPreferences("rw", 0).edit().putString("sid", sid).putString("env", env).putString("region", region).putString("guild", guild).putLong("t0", System.currentTimeMillis()).putInt("ttl", cfg.optInt("session_min", 35).coerceAtLeast(1) * 60).apply()
            resetLogs()
        } catch (e: Exception) { try { stop(ctx) } catch (_: Exception) {}; throw e }
        return pid
    }

    /** STOP = delete the whole project (python files, variables, service) from the user's Railway account. */
    fun stop(ctx: Context) {
        val sp = ctx.getSharedPreferences("rw", 0)
        val token = sp.getString("token", "") ?: ""
        if (token.isEmpty()) return
        val ids = linkedSetOf<String>(); val savedPid = sp.getString("pid", "") ?: ""; if (savedPid.isNotEmpty()) ids.add(savedPid)
        try {   // leftovers of earlier runs (same prefix) are removed too
            val a = gql(token, "query{projects{edges{node{id name}}}}").getJSONObject("projects").getJSONArray("edges")
            for (i in 0 until a.length()) { val nd = a.getJSONObject(i).getJSONObject("node"); if (nd.getString("name").startsWith(PREFIX)) ids.add(nd.getString("id")) }
        } catch (_: Exception) {}
        var fail: Exception? = null
        for (id in ids) try { gql(token, "mutation(\$id:String!){projectDelete(id:\$id)}", JSONObject().put("id", id)) } catch (e: Exception) { if (e.message?.contains("not found", true) != true) fail = e }   // already gone (time-out delete) = fine
        if (fail != null) throw fail
        sp.edit().remove("pid").remove("sid").remove("env").remove("t0").apply(); resetLogs()
    }

    fun status(ctx: Context): String {
        val sp = ctx.getSharedPreferences("rw", 0)
        val token = sp.getString("token", "") ?: ""; val pid = sp.getString("pid", "") ?: ""; val sid = sp.getString("sid", "") ?: ""
        if (token.isEmpty() || pid.isEmpty()) return "IDLE"
        return try {
            val e = gql(token, "query(\$i:DeploymentListInput!){deployments(first:1,input:\$i){edges{node{status}}}}",
                JSONObject().put("i", JSONObject().put("projectId", pid).put("serviceId", sid))).getJSONObject("deployments").getJSONArray("edges")
            if (e.length() == 0) "STARTING" else e.getJSONObject(0).getJSONObject("node").getString("status")
        } catch (_: Exception) { "UNKNOWN" }
    }


    // ---------- live view for the old console page: B.logs() -> state, up, stats, lines ----------
    private val cache = java.util.Collections.synchronizedList(ArrayList<String>())
    private val total = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile private var lastTs = ""
    @Volatile private var runnerState = JSONObject()

    fun runnerStateStr(): String = runnerState.optString("state", "")

    /** Floating terminal: returns (total, lines newer than `since`). total < since means the log was reset. */
    fun linesSince(since: Int): Pair<Int, List<String>> {
        val t = total.get()
        val n = (t - since).coerceIn(0, cache.size)
        val out = ArrayList<String>(n)
        synchronized(cache) { val sz = cache.size; for (i in (sz - n) until sz) out.add(cache[i]) }
        return Pair(t, out)
    }
    fun runnerStats(): JSONObject = runnerState.optJSONObject("stats") ?: JSONObject()
    fun runnerUp(): Int = runnerState.optInt("up", 0)

    fun resetLogs() { cache.clear(); total.set(0); lastTs = ""; runnerState = JSONObject() }

    fun pollLogs(ctx: Context) {
        val sp = ctx.getSharedPreferences("rw", 0)
        val token = sp.getString("token", "") ?: ""; val pid = sp.getString("pid", "") ?: ""; val sid = sp.getString("sid", "") ?: ""
        if (token.isEmpty() || pid.isEmpty()) return
        try {
            val e = gql(token, "query(\$i:DeploymentListInput!){deployments(first:1,input:\$i){edges{node{id}}}}",
                JSONObject().put("i", JSONObject().put("projectId", pid).put("serviceId", sid))).getJSONObject("deployments").getJSONArray("edges")
            if (e.length() == 0) return
            val did = e.getJSONObject(0).getJSONObject("node").getString("id")
            val a = gql(token, "query(\$d:String!){deploymentLogs(deploymentId:\$d,limit:400){message timestamp}}", JSONObject().put("d", did)).getJSONArray("deploymentLogs")
            val fresh = ArrayList<Pair<String, String>>(); var mx = lastTs
            for (i in 0 until a.length()) { val o = a.getJSONObject(i); val ts = o.optString("timestamp"); if (ts > lastTs) { fresh.add(Pair(ts, o.optString("message"))); if (ts > mx) mx = ts } }
            fresh.sortBy { it.first }; lastTs = mx
            for ((_, m) in fresh) {
                if (m.startsWith("MHXSTATE ")) { try { runnerState = JSONObject(m.removePrefix("MHXSTATE ").trim()) } catch (_: Exception) {}; continue }
                cache.add(m.take(300)); total.incrementAndGet(); if (cache.size > 1500) cache.removeAt(0)
            }
        } catch (_: Exception) {}
    }

    fun upSeconds(ctx: Context): Int { val t0 = ctx.getSharedPreferences("rw", 0).getLong("t0", 0L); return if (t0 == 0L || !running(ctx)) 0 else ((System.currentTimeMillis() - t0) / 1000).toInt() }
    fun ttlSeconds(ctx: Context) = ctx.getSharedPreferences("rw", 0).getInt("ttl", 0)
    fun guild(ctx: Context) = ctx.getSharedPreferences("rw", 0).getString("guild", "") ?: ""

    fun logsJson(ctx: Context, since: Int, state: String): String {
        val t = total.get(); val n = (t - since).coerceIn(0, cache.size)
        val lines = org.json.JSONArray(); synchronized(cache) { cache.takeLast(n).forEach { lines.put(it) } }
        val rs = runnerState
        val st = if (state == "RUNNING" && rs.optString("state") == "STOPPING") "STOPPING" else state
        val up = if (state == "RUNNING" && rs.has("up") && rs.optInt("up") > 0) rs.optInt("up") else upSeconds(ctx)
        val o = JSONObject().put("last", t).put("state", st).put("up", up).put("lines", lines)
            .put("stats", rs.optJSONObject("stats") ?: JSONObject().put("matches", 0).put("live", 0).put("done", 0))
        if (rs.has("ginfo")) o.put("ginfo", rs.get("ginfo"))
        if (rs.has("guild")) o.put("guild", rs.get("guild"))
        return o.toString()
    }

    fun running(ctx: Context) = !ctx.getSharedPreferences("rw", 0).getString("pid", "").isNullOrEmpty()
    fun savedToken(ctx: Context) = ctx.getSharedPreferences("rw", 0).getString("token", "") ?: ""
    private fun save(ctx: Context, pid: String, token: String) = ctx.getSharedPreferences("rw", 0).edit().putString("pid", pid).putString("token", token).apply()
    fun setToken(ctx: Context, t: String) = ctx.getSharedPreferences("rw", 0).edit().putString("token", t).apply()
    fun forgetToken(ctx: Context) = ctx.getSharedPreferences("rw", 0).edit().remove("token").apply()
}
