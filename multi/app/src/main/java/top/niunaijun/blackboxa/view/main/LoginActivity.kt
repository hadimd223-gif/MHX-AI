package top.niunaijun.blackboxa.view.main

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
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

private const val SERVER = "https://zkeftuyj7t.apps.bot-hosting.cloud"

class LoginActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("mhx", Context.MODE_PRIVATE) }
    private val device by lazy { Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) }
    private lateinit var input: EditText
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#0A0620")
        window.navigationBarColor = Color.parseColor("#04101F")
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        fun space(top: Int, w: Int = -1, h: Int = -2) =
            LinearLayout.LayoutParams(w, h).apply { topMargin = px(top); gravity = Gravity.CENTER_HORIZONTAL }

        val page = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors("#1B0B45", "#07122B", "#04101F"))
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(px(24), px(28), px(24), px(28))
        }

        val logo = ImageView(this).apply {
            setImageResource(R.drawable.mhx_logo)
            background = round(24, "#FF06101F")
            clipToOutline = true
            elevation = px(18).toFloat()
        }
        box.addView(logo, space(0, px(220), px(220)))
        box.addView(TextView(this).apply {
            text = "MHX MULTI APP"; textSize = 28f; gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD); letterSpacing = 0.08f; setTextColor(Color.WHITE)
            setShadowLayer(px(14).toFloat(), 0f, 0f, Color.parseColor("#35C8FF"))
        }, space(18))
        box.addView(TextView(this).apply {
            text = "PREMIUM ACCESS"; textSize = 12f; gravity = Gravity.CENTER
            letterSpacing = 0.4f; setTextColor(Color.parseColor("#FFC857"))
        }, space(2))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(18), px(20), px(18), px(20))
            background = round(26, "#22FFFFFF").apply { setStroke(px(1), Color.parseColor("#5535C8FF")) }
        }
        input = EditText(this).apply {
            hint = "Enter password"; setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#8FA9C2"))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            gravity = Gravity.CENTER
            setPadding(px(16), px(14), px(16), px(14))
            background = round(16, "#AA050B18").apply { setStroke(px(1), Color.parseColor("#7C5CFF")) }
        }
        card.addView(input, space(0))
        card.addView(button("LOGIN", "#00C6FF", "#7C5CFF") { login(input.text.toString().trim()) }, space(16, -1, px(54)))
        card.addView(button("GET FREE PASSWORD (24 HOURS)", "#FFB23E", "#FF4D7A") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("$SERVER/multikey?c=$device")))
        }, space(12, -1, px(54)))
        status = TextView(this).apply { setTextColor(Color.parseColor("#FFD9A0")); gravity = Gravity.CENTER }
        card.addView(status, space(14))
        box.addView(card, space(24))

        setContentView(ScrollView(this).apply { background = page; isFillViewport = true; addView(box) })
        ObjectAnimator.ofFloat(logo, "translationY", 0f, -px(8).toFloat()).apply {
            duration = 1800; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE; start()
        }
        (intent?.data?.getQueryParameter("k") ?: prefs.getString("key", null))?.let { login(it) }
        Updater.check(this)
    }

    private fun colors(vararg c: String) = c.map { Color.parseColor(it) }.toIntArray()

    private fun round(radius: Int, color: String) = GradientDrawable().apply {
        setColor(Color.parseColor(color)); cornerRadius = radius * resources.displayMetrics.density
    }

    private fun button(label: String, from: String, to: String, action: () -> Unit) = Button(this).apply {
        text = label; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD)
        background = RippleDrawable(ColorStateList.valueOf(Color.parseColor("#66FFFFFF")),
            GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors(from, to)).apply {
                cornerRadius = 18 * resources.displayMetrics.density
            }, null)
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
                    .put("dev", JSONObject().put("model", Build.MODEL).put("android", Build.VERSION.RELEASE).put("app", packageManager.getPackageInfo(packageName, 0).versionName))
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
