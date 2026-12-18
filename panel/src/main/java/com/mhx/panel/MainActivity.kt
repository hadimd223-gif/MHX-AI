package com.mhx.panel

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var stage: FrameLayout
    private val ui = Handler(Looper.getMainLooper())
    private var screen = ""
    private val names = ArrayList<TextView>()
    private val logos = ArrayList<ImageView>()
    private var statusTv: TextView? = null
    private var tierTv: TextView? = null
    private var polling = false
    private var gTier = "basic"
    private var gList: LinearLayout? = null
    private var chosen: JSONObject? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = FrameLayout(this).apply { background = grad(this@MainActivity, T.BG1, T.BG2, 0) }
        val o1 = orb(this, Color.parseColor("#667C5CFF"), 320).apply { translationX = -dp(80).toFloat(); translationY = -dp(40).toFloat() }
        val o2 = orb(this, Color.parseColor("#5535D9F5"), 280).apply { translationX = dp(160).toFloat(); translationY = dp(420).toFloat() }
        root.addView(o1); root.addView(o2); drift(o1, dp(60).toFloat(), dp(80).toFloat(), 5200); drift(o2, -dp(70).toFloat(), -dp(60).toFloat(), 6100)
        stage = FrameLayout(this); root.addView(stage, ViewGroup.LayoutParams(-1, -1))
        setContentView(root)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        showSplash()
        Thread {
            Panel.fetchPublic(this)
            val has = Panel.token(this).isNotEmpty()
            val code = if (has) Panel.refresh(this) else -1
            runOnUiThread {
                applyBrand()
                if (code == 200) showHome() else showLogin(if (has && code == 0) "ইন্টারনেট সংযোগ নেই" else "")
            }
        }.start()
    }

    // ---------- live updates ----------
    private val poll = object : Runnable {
        override fun run() {
            if (!polling) return
            Thread {
                val had = Panel.token(this@MainActivity).isNotEmpty()
                val before = Panel.cfg
                var code = -1
                var pubChanged = false
                if (had) code = Panel.refresh(this@MainActivity) else pubChanged = Panel.fetchPublic(this@MainActivity)
                runOnUiThread {
                    if (had && (code == 401 || code == 403)) {
                        stopService(Intent(this@MainActivity, FloatingOverlayService::class.java))
                        Panel.clearSession(this@MainActivity); showLogin("সেশন শেষ হয়েছে অথবা ব্লক করা হয়েছে")
                    } else {
                        if (Panel.cfg !== before || pubChanged) applyBrand()
                        if (pubChanged && screen == "get") fillPackages()
                    }
                }
            }.start()
            ui.postDelayed(this, 6000)
        }
    }
    private val clock = object : Runnable {
        override fun run() {
            if (screen == "home") {
                val left = Panel.remaining()
                tierTv?.text = Panel.tier.uppercase() + "  •  " + fmtLeft(left)
                if (left <= 0 && Panel.until > 0) { Panel.clearSession(this@MainActivity); stopService(Intent(this@MainActivity, FloatingOverlayService::class.java)); showLogin("মেয়াদ শেষ"); return }
            }
            ui.postDelayed(this, 1000)
        }
    }

    override fun onResume() {
        super.onResume()
        Update.check(this, Net.base(this))
        polling = true; ui.postDelayed(poll, 3000); ui.post(clock)
    }

    override fun onPause() { polling = false; ui.removeCallbacks(poll); ui.removeCallbacks(clock); super.onPause() }

    private fun applyBrand() {
        names.forEach { it.text = Panel.s("app_name", "M H X PANEL") }
        val u = Panel.s("logo_url")
        logos.forEach { if (u.isNotBlank()) Img.load(u, it) else { it.tag = null; it.setImageResource(R.drawable.mhx_logo) } }
    }

    // ---------- building blocks ----------
    private fun page(name: String): LinearLayout {
        screen = name; names.clear(); logos.clear(); statusTv = null; tierTv = null
        stage.removeAllViews()
        val sv = ScrollView(this).apply { isFillViewport = true; overScrollMode = ScrollView.OVER_SCROLL_NEVER }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), dp(56), dp(28), dp(28))
        }
        sv.addView(col, ViewGroup.LayoutParams(-1, -2)); stage.addView(sv)
        return col
    }

    private fun nameView(size: Float) = TextView(this).apply {
        text = Panel.s("app_name", "M H X PANEL"); textSize = size; setTextColor(T.TXT); typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER; letterSpacing = 0.08f; setShadowLayer(dp(10).toFloat(), 0f, 0f, T.ACC)
        names.add(this)
    }

    private fun logoView(sizeDp: Int) = ImageView(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)).apply { setMargins(0, dp(18), 0, dp(18)) }
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = grad(this@MainActivity, Color.parseColor("#33FFFFFF"), Color.parseColor("#117C5CFF"), sizeDp / 4, 2, Color.parseColor("#887C5CFF"))
        clipToOutline = true; elevation = dp(18).toFloat()
        setImageResource(R.drawable.mhx_logo)
        logos.add(this); swing3d(this)
        val u = Panel.s("logo_url"); if (u.isNotBlank()) Img.load(u, this)
    }

    private fun lp(top: Int, h: Int = 54) = LinearLayout.LayoutParams(-1, dp(h)).apply { setMargins(0, dp(top), 0, 0) }

    private fun intro(c: LinearLayout) { for (i in 0 until c.childCount) popIn(c.getChildAt(i), i * 70L) }

    // ---------- screens ----------
    private fun showSplash() {
        val c = page("splash"); c.gravity = Gravity.CENTER
        c.addView(logoView(150)); c.addView(nameView(24f)); intro(c)
    }

    private fun showLogin(msg: String = "") {
        val c = page("login")
        c.addView(logoView(120)); c.addView(nameView(26f))
        c.addView(label(this, "পাসওয়ার্ড দিয়ে প্রবেশ করুন", 13f, T.MUT), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
        val key = glassField(this, "Password").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS }
        c.addView(key, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(26) })
        val st = label(this, msg, 13f, T.RED)
        c.addView(premiumButton(this, "CONFIRM", T.ACC, T.ACC2) { activate(key.text.toString().trim(), st) }, lp(16))
        c.addView(st, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        c.addView(ghostButton(this, "Get Password") { showGet() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        intro(c)
    }

    private fun activate(k: String, st: TextView) {
        if (k.length < 4) { st.setTextColor(T.RED); st.text = "সঠিক পাসওয়ার্ড দিন"; return }
        st.setTextColor(T.MUT); st.text = "যাচাই হচ্ছে…"
        Thread {
            val body = JSONObject().put("key", k).put("cid", Panel.cid(this)).put("dev", Panel.dev(this))
            val (code, txt) = Net.post(this, "/api/panel/activate", body.toString())
            val j = try { JSONObject(txt) } catch (e: Exception) { JSONObject() }
            if (code == 200) {
                Panel.prefs(this).edit().putString("token", j.optString("token")).apply()
                Panel.rev = 0; Panel.tier = ""; Panel.cfg = null
                Panel.refresh(this)
            }
            runOnUiThread {
                if (code == 200) { applyBrand(); showHome() }
                else { st.setTextColor(T.RED); st.text = j.optString("error", "সার্ভার সমস্যা ($code)") }
            }
        }.start()
    }

    private fun showHome() {
        val c = page("home")
        c.addView(nameView(24f)); c.addView(logoView(170))
        tierTv = label(this, "", 13f, T.CYAN, true).apply {
            setPadding(dp(18), dp(8), dp(18), dp(8)); background = shape(this@MainActivity, Color.parseColor("#2235D9F5"), 20, 1, Color.parseColor("#6635D9F5"))
        }
        c.addView(tierTv, LinearLayout.LayoutParams(-2, -2))
        c.addView(premiumButton(this, "▶   START", T.GREEN, T.GREEN2) { start() }, lp(30, 58))
        c.addView(premiumButton(this, "■   STOP", T.RED, T.RED2) {
            stopService(Intent(this, FloatingOverlayService::class.java)); statusTv?.setTextColor(T.MUT); statusTv?.text = "বন্ধ করা হয়েছে"
        }, lp(14, 58))
        statusTv = label(this, "প্রস্তুত", 13f, T.MUT)
        c.addView(statusTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        c.addView(ghostButton(this, "Log out") {
            Thread { Net.post(this, "/api/panel/logout", "{}", Panel.token(this)) }.start()
            stopService(Intent(this, FloatingOverlayService::class.java)); Panel.clearSession(this); showLogin()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22) })
        intro(c)
        tierTv?.text = Panel.tier.uppercase() + "  •  " + fmtLeft(Panel.remaining())
    }

    private fun start() {
        val st = statusTv ?: return
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "“অন্য অ্যাপের উপরে দেখানো” চালু করে আবার START চাপুন", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))); return
        }
        st.setTextColor(T.MUT); st.text = "Root পারমিশন চাওয়া হচ্ছে…"
        Thread {
            val ok = Root.hasRoot()
            runOnUiThread {
                if (!ok) { st.setTextColor(T.RED); st.text = "Root পারমিশন পাওয়া যায়নি"; return@runOnUiThread }
                startForegroundService(Intent(this, FloatingOverlayService::class.java))
                st.setTextColor(T.GREEN); st.text = "চালু আছে ✔"
                moveTaskToBack(true)
            }
        }.start()
    }

    private fun showGet() {
        val c = page("get")
        c.addView(label(this, "Get Password", 24f, T.TXT, true))
        c.addView(label(this, "প্যাকেজ বেছে Continue চাপুন", 13f, T.MUT), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chips = ArrayList<TextView>()
        fun paint() { chips.forEachIndexed { i, t ->
            val on = listOf("basic", "medium", "advance")[i] == gTier
            t.background = if (on) grad(this, T.ACC, T.ACC2, 14, 1, Color.parseColor("#66FFFFFF")) else shape(this, Color.parseColor("#22FFFFFF"), 14, 1, T.GLASS_LINE)
            t.setTextColor(if (on) Color.WHITE else T.MUT) } }
        for (t in listOf("basic", "medium", "advance")) {
            val chip = label(this, t.replaceFirstChar { it.uppercase() }, 14f, T.MUT, true).apply { setPadding(0, dp(12), 0, dp(12)); tilt(7f) }
            chip.setOnClickListener { gTier = t; chosen = null; paint(); fillPackages() }
            chips.add(chip); tabs.addView(chip, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        paint()
        c.addView(tabs, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22) })
        gList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(gList, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        fillPackages()
        c.addView(premiumButton(this, "CONTINUE", T.GREEN, T.GREEN2) {
            val p = chosen
            val url = p?.optString("url").orEmpty().ifBlank { Panel.s("telegram").ifBlank { Panel.s("website") } }
            when {
                p == null -> Toast.makeText(this, "আগে একটি প্যাকেজ বেছে নিন", Toast.LENGTH_SHORT).show()
                url.isBlank() -> Toast.makeText(this, "কেনার লিংক সেট করা নেই", Toast.LENGTH_SHORT).show()
                else -> try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Throwable) {}
            }
        }, lp(20))
        c.addView(ghostButton(this, "Back") { showLogin() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        for (i in 0 until c.childCount) if (c.getChildAt(i) !== gList) popIn(c.getChildAt(i), i * 60L)
    }

    private fun fillPackages() {
        val box = gList ?: return
        box.removeAllViews()
        val arr = Panel.pub?.optJSONArray("packages")
        var n = 0
        for (i in 0 until (arr?.length() ?: 0)) {
            val p = arr!!.getJSONObject(i); if (p.optString("tier") != gTier) continue
            val sel = chosen?.optInt("id") == p.optInt("id")
            val row = TextView(this).apply {
                text = p.optString("label") + (if (p.optString("price").isNotBlank()) "     " + p.optString("price") else "")
                setTextColor(Color.WHITE); textSize = 16f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
                setPadding(dp(12), dp(18), dp(12), dp(18)); elevation = dp(6).toFloat()
                background = if (sel) grad(this@MainActivity, Color.parseColor("#557C5CFF"), Color.parseColor("#3335D9F5"), 16, 2, T.ACC2)
                else shape(this@MainActivity, Color.parseColor("#22FFFFFF"), 16, 1, T.GLASS_LINE)
                tilt(8f)
                setOnClickListener { chosen = p; fillPackages() }
            }
            box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(6), 0, dp(6)) }); popIn(row, n++ * 50L)
        }
        if (n == 0) box.addView(label(this, "এই টিয়ারে এখনো কোনো প্যাকেজ নেই", 13f, T.MUT))
    }

    override fun onBackPressed() { if (screen == "get") showLogin() else super.onBackPressed() }
}
