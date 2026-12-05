package com.mhx.ai

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/** Turns a spoken/typed command into a phone action. Returns null when it is not a device command (then it goes to the AI). */
class Commands(private val ctx: Context) {
    private data class App(val label: String, val pkg: String)

    private val alias = mapOf(
        "ইউটিউব" to "youtube", "হোয়াটসঅ্যাপ" to "whatsapp", "হোয়াটসএপ" to "whatsapp", "ফেসবুক" to "facebook",
        "মেসেঞ্জার" to "messenger", "ইনস্টাগ্রাম" to "instagram", "ইন্সটাগ্রাম" to "instagram", "টিকটক" to "tiktok",
        "ক্রোম" to "chrome", "গুগল" to "google", "জিমেইল" to "gmail", "ক্যামেরা" to "camera", "গ্যালারি" to "gallery",
        "সেটিংস" to "settings", "ম্যাপস" to "maps", "টেলিগ্রাম" to "telegram", "বিকাশ" to "bkash", "নগদ" to "nagad",
        "স্পটিফাই" to "spotify", "নেটফ্লিক্স" to "netflix", "ক্যালকুলেটর" to "calculator", "ফোন" to "phone"
    )
    private val openWords = listOf("please", "open", "launch", "start", "go to", "go into", "enter", "run", "the", "app", "application",
        "ঢোকো", "ঢুকো", "খোলো", "চালু করো", "চালু কর", "যাও", "ওপেন করো", "ওপেন", "অ্যাপ", "এ", "তে", "টা")
    private val exitWords = listOf("exit", "close", "leave", "quit", "go home", "home screen", "stop app", "বের হও", "বের হয়ে যাও", "বন্ধ করো", "বন্ধ কর", "হোমে যাও")
    private val backWords = listOf("go back", "back", "ফিরে যাও", "পিছনে যাও")

    private fun digits(s: String): String {
        val bn = "০১২৩৪৫৬৭৮৯"
        return s.map { c -> if (c in bn) ('0' + bn.indexOf(c)) else c }.filter { it.isDigit() || it == '+' }.joinToString("")
    }

    private fun normPhone(raw: String): String {
        var d = digits(raw).removePrefix("+")
        if (d.length == 11 && d.startsWith("01")) d = "880" + d.substring(1)   // Bangladesh local format
        return d
    }

    private fun apps(): List<App> {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return ctx.packageManager.queryIntentActivities(i, 0).map { App(it.loadLabel(ctx.packageManager).toString(), it.activityInfo.packageName) }
    }

    private fun findApp(name: String): App? {
        val q = name.trim().lowercase().let { alias[it] ?: it }
        if (q.isEmpty()) return null
        val all = apps()
        return all.firstOrNull { it.label.lowercase() == q } ?: all.firstOrNull { it.label.lowercase().startsWith(q) }
            ?: all.firstOrNull { it.label.lowercase().contains(q) }
    }

    private fun launch(a: App): Boolean {
        val i = ctx.packageManager.getLaunchIntentForPackage(a.pkg) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        start(i); return true
    }

    private fun start(i: Intent) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); (AssistService.instance ?: ctx).startActivity(i) }

    private fun installed(pkg: String) = try { ctx.packageManager.getPackageInfo(pkg, 0); true } catch (_: Exception) { false }

    /** Execute; returns the reply to show, or null if not a device command. Runs on a background thread. */
    fun run(raw: String): String? {
        val text = raw.trim()
        val t = text.lowercase().trim { it in ".,!?। " }
        if (t.isEmpty()) return null
        val svc = AssistService.instance

        // ---- send a message: "send message to 01712345678 saying hello" / "whatsapp 0171... hi" ----
        val msg = Regex("""(?:send|write|text|message|whatsapp|sms)\s*(?:a\s+)?(?:whatsapp\s+|sms\s+)?(?:message|msg|text)?\s*(?:to|on)?\s*(\+?[\d০-৯][\d০-৯\s\-]{7,18})\s*(?:saying|that says|that|with|:|-|,)?\s*(.*)""", RegexOption.IGNORE_CASE).find(text)
            ?: Regex("""(\+?[\d০-৯][\d০-৯\s\-]{7,18})\s*(?:নাম্বারে|নম্বরে|এ|তে)\s*(.+?)\s*(?:লিখে|লিখো)?\s*(?:সেন্ড|পাঠাও|পাঠান)""").find(text)
        if (msg != null) {
            val num = normPhone(msg.groupValues[1]); val body = msg.groupValues[2].trim()
            if (num.length < 8) return "That phone number looks too short."
            if (body.isEmpty()) return "What should the message say?"
            return if (t.contains("sms") && !t.contains("whatsapp")) sendSms(num, body, svc) else sendWhatsApp(num, body, svc)
        }

        // ---- call ----
        Regex("""^(?:call|dial|ring)\s+(\+?[\d০-৯][\d০-৯\s\-]{5,18})""", RegexOption.IGNORE_CASE).find(text)?.let {
            start(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + digits(it.groupValues[1])))); return "Opening dialer…"
        }

        // ---- YouTube search / play ----
        Regex("""^(?:search|play|find)\s+(.+?)\s+(?:on|in)\s+youtube$""", RegexOption.IGNORE_CASE).find(t)?.let {
            start(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(it.groupValues[1])))); return "Searching YouTube for “${it.groupValues[1]}”"
        }

        // ---- navigation ----
        if (exitWords.any { t == it } || Regex("^(?:exit|close|leave|quit|get out of|come out of)\\b.*").matches(t) || exitWords.any { t.endsWith(it) && it.length > 3 }) {
            return if (svc != null) { svc.home(); "Done — back on the home screen." } else "Please enable the MHX AI accessibility service first."
        }
        if (backWords.any { t == it }) return if (svc != null) { svc.back(); "Went back." } else "Please enable the MHX AI accessibility service first."
        if (t == "recent apps" || t == "recents") { svc?.recents(); return "Showing recent apps." }
        if (t.startsWith("scroll down") || t == "scroll") { svc?.scroll(true); return "Scrolled down." }
        if (t.startsWith("scroll up")) { svc?.scroll(false); return "Scrolled up." }
        Regex("""^(?:tap|click|press)\s+(?:on\s+)?(.+)$""", RegexOption.IGNORE_CASE).find(t)?.let {
            return if (svc?.clickText(it.groupValues[1]) == true) "Tapped “${it.groupValues[1]}”." else "I couldn't find “${it.groupValues[1]}” on the screen."
        }
        Regex("""^type\s+(.+)$""", RegexOption.IGNORE_CASE).find(text)?.let {
            return if (svc?.typeText(it.groupValues[1]) == true) "Typed." else "No text field is focused."
        }

        // ---- open an app ("YouTube", "open WhatsApp", "ইউটিউবে ঢোকো") ----
        var name = t
        for (w in openWords.sortedByDescending { it.length }) name = name.replace(Regex("(^|\\s)" + Regex.escape(w) + "(?=\\s|$)"), " ")
        for ((bn, en) in alias) if (name.contains(bn)) { name = en; break }
        name = name.trim()
        if (name.isNotEmpty() && name.split(" ").size <= 3) {
            val app = findApp(name)
            if (app != null) return if (launch(app)) "Opening ${app.label}…" else "I couldn't open ${app.label}."
        }
        return null   // not a device command -> ask the AI
    }

    private fun sendWhatsApp(num: String, body: String, svc: AssistService?): String {
        val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { installed(it) } ?: return sendSms(num, body, svc)
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$num&text=" + Uri.encode(body))).setPackage(pkg)
        start(i)
        if (svc == null) return "WhatsApp is open — tap Send (enable the accessibility service to do this automatically)."
        // wait for the chat to load, then press the green Send button
        repeat(24) {
            Thread.sleep(500)
            if (svc.clickId("$pkg:id/send") || svc.clickText("send", "পাঠান", "পাঠাও")) return "Message sent on WhatsApp to +$num ✓"
        }
        return "WhatsApp opened with your message, but I couldn't press Send. Please tap it."
    }

    private fun sendSms(num: String, body: String, svc: AssistService?): String {
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$num")).putExtra("sms_body", body)
        start(i)
        if (svc == null) return "Messages app is open — tap Send."
        repeat(16) {
            Thread.sleep(500)
            if (svc.clickText("send", "send sms", "send message", "পাঠান")) return "SMS sent to +$num ✓"
        }
        return "Messages opened with your text, but I couldn't press Send. Please tap it."
    }
}
