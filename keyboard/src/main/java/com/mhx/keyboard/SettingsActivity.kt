package com.mhx.keyboard

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.*
import org.json.JSONObject
import kotlin.concurrent.thread

/** Setup screen: enable the keyboard, allow the microphone, log in with the MHX AI ID/key, choose theme. */
class SettingsActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        try { Update.check(this, getString(R.string.server_url)) } catch (_: Throwable) {}
        val p = Net.prefs(this)
        val sv = ScrollView(this); sv.setBackgroundColor(0xFF0E0F13.toInt())
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(40), dp(20), dp(30)) }
        sv.addView(col)

        fun title(t: String) = TextView(this).apply { text = t; textSize = 22f; setTextColor(Color.WHITE); setPadding(0, dp(18), 0, dp(6)) }
        fun note(t: String) = TextView(this).apply { text = t; textSize = 13f; setTextColor(0xFF9AA0AC.toInt()); setPadding(0, 0, 0, dp(6)) }
        fun btn(t: String, accent: Boolean = false, a: () -> Unit) = Button(this).apply {
            text = t; isAllCaps = false; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(if (accent) 0xFF2F80FF.toInt() else 0xFF24262D.toInt()); cornerRadius = dp(12).toFloat() }
            setOnClickListener { a() }
        }.also { col.addView(it, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(8) }) }
        fun edit(h: String, v: String, pw: Boolean = false) = EditText(this).apply {
            hint = h; setText(v); setTextColor(Color.WHITE); setHintTextColor(0xFF6B7280.toInt()); isSingleLine = true
            if (pw) inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            background = GradientDrawable().apply { setColor(0xFF1A1C22.toInt()); cornerRadius = dp(12).toFloat() }; setPadding(dp(14), 0, dp(14), 0)
        }.also { col.addView(it, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) }) }

        col.addView(title("MHX Keyboard"))
        col.addView(note("Bangla + English keyboard with MHX AI, voice typing (Bangla speech becomes Banglish in the English keyboard), themes and tap sounds. Raise the MEDIA volume to hear key sounds."))
        col.addView(title("1. Turn on"))
        btn("Enable MHX Keyboard") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        btn("Select MHX Keyboard", true) { (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker() }
        btn("Allow microphone (voice typing)") {
            if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 1)
            else Toast.makeText(this, "Microphone already allowed", Toast.LENGTH_SHORT).show()
        }

        col.addView(title("2. Log in to MHX AI"))
        col.addView(note("Use the same ID and access key as the MHX AI website. Needed for AI writing and voice typing."))
        val id = edit("ID", p.getString("uid", "") ?: ""); val key = edit("Access key", p.getString("ukey", "") ?: "", true)
        val st = note(if ((p.getString("t", "") ?: "").isNotEmpty()) "✓ Logged in" else "Not logged in")
        btn("Log in", true) {
            st.text = "Logging in…"
            val dev = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) ?: ""
            thread {
                val (j, e) = Net.post(this, "/api/kbd/login", JSONObject().put("id", id.text.toString().trim()).put("key", key.text.toString().trim()).put("device", dev), 20000)
                main.post {
                    val t = j?.optString("token") ?: ""
                    if (t.isNotEmpty()) { p.edit().putString("t", t).putString("uid", id.text.toString().trim()).putString("ukey", key.text.toString().trim()).apply(); st.text = "✓ Logged in" }
                    else st.text = "✗ " + (e ?: "Login failed")
                }
            }
        }
        col.addView(st)
        val tst = note("")
        btn("Test AI connection") {
            tst.text = "Testing…"
            thread {
                val (j, e) = Net.post(this, "/api/kbd/ai", JSONObject().put("prompt", "Write one short friendly hello").put("lang", "en"), 30000)
                main.post { tst.text = if (j != null && j.optString("text").isNotEmpty()) "✓ Working: " + j.optString("text") else "✗ " + (e ?: "No answer") }
            }
        }
        col.addView(tst)

        col.addView(title("3. Theme"))
        val names = Themes.all.map { it.name }
        val sp = Spinner(this); sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names); sp.setSelection(p.getInt("theme", 0))
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(a: AdapterView<*>?, v: android.view.View?, i: Int, l: Long) { p.edit().putInt("theme", i).apply() }
            override fun onNothingSelected(a: AdapterView<*>?) {}
        }
        col.addView(sp, LinearLayout.LayoutParams(-1, dp(48)))
        val snd = Switch(this).apply { text = "Key sound"; setTextColor(Color.WHITE); isChecked = p.getBoolean("sound", true); setOnCheckedChangeListener { _, c -> p.edit().putBoolean("sound", c).apply() } }
        col.addView(snd, LinearLayout.LayoutParams(-1, dp(52)))
        val nr = Switch(this).apply { text = "Number row"; setTextColor(Color.WHITE); isChecked = p.getBoolean("numrow", true); setOnCheckedChangeListener { _, c -> p.edit().putBoolean("numrow", c).apply() } }
        col.addView(nr, LinearLayout.LayoutParams(-1, dp(52)))
        col.addView(note("Tip: you can also change the theme from the keyboard: ⋯ → Theme."))
        setContentView(sv)
    }
}
