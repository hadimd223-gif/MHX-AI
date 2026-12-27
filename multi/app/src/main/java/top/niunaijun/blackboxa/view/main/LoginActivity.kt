package top.niunaijun.blackboxa.view.main

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.widget.*
import org.json.JSONObject
import top.niunaijun.blackboxa.R
import java.net.HttpURLConnection
import java.net.URL

private const val SERVER = "https://CHANGE-ME.example.com"   // your server.py address

class LoginActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("mhx", Context.MODE_PRIVATE) }
    private val device by lazy { Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) }
    private lateinit var input: EditText
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(64, 64, 64, 64)
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#102A48"), Color.parseColor("#060D17")))
        }
        box.addView(ImageView(this).apply { setImageResource(R.drawable.mhx_logo); adjustViewBounds = true })
        input = EditText(this).apply {
            hint = "Password"; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        box.addView(input, -1, -2)
        box.addView(button("LOGIN", "#1D7FE0") { login(input.text.toString().trim()) }, -1, -2)
        box.addView(button("GET FREE PASSWORD (24 HOURS)", "#E89A1C") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("$SERVER/multikey?c=$device")))
        }, -1, -2)
        status = TextView(this).apply { setTextColor(Color.WHITE); gravity = Gravity.CENTER }
        box.addView(status)
        setContentView(ScrollView(this).apply { isFillViewport = true; addView(box) })
        prefs.getString("key", null)?.let { login(it) }
    }

    private fun button(label: String, color: String, action: () -> Unit) = Button(this).apply {
        text = label; setTextColor(Color.WHITE)
        background = GradientDrawable().apply { setColor(Color.parseColor(color)); cornerRadius = 40f }
        setOnClickListener { action() }
    }

    private fun login(key: String) {
        status.text = "Checking..."
        Thread {
            val message = try {
                val c = URL("$SERVER/api/multi/activate").openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 15000; c.readTimeout = 15000
                c.setRequestProperty("Content-Type", "application/json")
                val body = JSONObject().put("key", key).put("cid", device)
                    .put("dev", JSONObject().put("model", Build.MODEL).put("android", Build.VERSION.RELEASE).put("app", "1.0"))
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                val ok = c.responseCode == 200
                val j = JSONObject((if (ok) c.inputStream else c.errorStream).bufferedReader().readText())
                if (ok) {
                    val exp = j.optDouble("until", 0.0).toLong() * 1000
                    prefs.edit().putString("key", key).putLong("until", if (exp == 0L) Long.MAX_VALUE else exp).apply()
                    null
                } else {
                    prefs.edit().clear().apply()
                    j.optString("error", "Login failed")
                }
            } catch (e: Exception) {
                "Network error: ${e.message}"
            }
            runOnUiThread {
                if (message == null) {
                    startActivity(Intent(this, WelcomeActivity::class.java)); finish()
                } else status.text = message
            }
        }.start()
    }
}
