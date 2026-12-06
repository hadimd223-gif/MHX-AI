package com.mhx.ai

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.app.KeyguardManager
import android.media.AudioManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Turns a spoken/typed command into a phone action. Returns null when it is not a device command (then it goes to the AI chat).
 * Understands mis-heard names (fuzzy + phonetic matching, Bangla or English) and can drive ANY app step by step through the
 * AI planner (/api/agent) + the accessibility service.
 */
class Commands(private val ctx: Context) {
    private data class App(val label: String, val pkg: String)

    private val alias = mapOf(
        "ইউটিউব" to "youtube", "ইউটুব" to "youtube", "ইউটিউভ" to "youtube", "ইউ টিউব" to "youtube", "youtub" to "youtube", "utube" to "youtube", "you tube" to "youtube",
        "হোয়াটসঅ্যাপ" to "whatsapp", "হোয়াটসএপ" to "whatsapp", "হোয়াটস অ্যাপ" to "whatsapp", "হোয়াটসঅ্যাপে" to "whatsapp", "whats app" to "whatsapp", "watsapp" to "whatsapp", "whatsap" to "whatsapp",
        "ফেসবুক" to "facebook", "ফেইসবুক" to "facebook", "face book" to "facebook",
        "মেসেঞ্জার" to "messenger", "ইনস্টাগ্রাম" to "instagram", "ইন্সটাগ্রাম" to "instagram", "ইনস্টা" to "instagram",
        "টিকটক" to "tiktok", "ক্রোম" to "chrome", "গুগল" to "google", "জিমেইল" to "gmail", "ক্যামেরা" to "camera",
        "গ্যালারি" to "gallery", "ছবি" to "photos", "সেটিংস" to "settings", "সেটিং" to "settings", "ম্যাপস" to "maps", "ম্যাপ" to "maps",
        "টেলিগ্রাম" to "telegram", "বিকাশ" to "bkash", "নগদ" to "nagad", "স্পটিফাই" to "spotify", "নেটফ্লিক্স" to "netflix",
        "ক্যালকুলেটর" to "calculator", "ফোন" to "phone", "মেসেজ" to "messages", "ঘড়ি" to "clock", "প্লে স্টোর" to "play store"
    )
    private val openWords = listOf("please", "open", "launch", "start", "go to", "go into", "enter", "run", "the", "app", "application", "now",
        "ঢোকো", "ঢুকো", "ঢুকে", "খোলো", "খুলে", "খুলো", "চালু করো", "চালু কর", "যাও", "ওপেন করো", "ওপেন কর", "ওপেন", "অ্যাপ", "অ্যাপটা", "অ্যাপে", "এ", "তে", "টা", "টি", "একটু", "দাও", "করে", "দাও না")
    private val exitWords = listOf("exit", "close", "leave", "quit", "go home", "home screen", "stop app", "বের হও", "বের হয়ে যাও", "বন্ধ করো", "বন্ধ কর", "হোমে যাও", "হোম")
    private val backWords = listOf("go back", "back", "ফিরে যাও", "পিছনে যাও", "ব্যাক")

    /** Words that signal "do something on the phone" (so normal questions still go to the chat AI). */
    private val controlHint = Regex("(open|search|click|tap|press|scroll|swipe|type|play|send|call|go to|select|download|install|subscribe|like|follow|share|comment|inbox|dm|message|reel|short|next|" +
        "খোলো|ওপেন|সার্চ|খুঁজ|ক্লিক|চাপ|ট্যাপ|স্ক্রল|লেখো|লিখ|প্লে|চালাও|চালু|সেন্ড|পাঠাও|কল|ঢোকো|ঢুকে|যাও|সিলেক্ট|ডাউনলোড|সাবস্ক্রাইব|লাইক|ফলো|শেয়ার|কমেন্ট|ইনবক্স|মেসেজ|রিলস|শর্ট|নম্বর|পরের|আনো|দেখো|দেখাও)", RegexOption.IGNORE_CASE)

    private fun digits(s: String): String {
        val bn = "০১২৩৪৫৬৭৮৯"
        return s.map { c -> if (c in bn) ('0' + bn.indexOf(c)) else c }.filter { it.isDigit() || it == '+' }.joinToString("")
    }
    private fun normPhone(raw: String): String {
        var d = digits(raw).removePrefix("+")
        if (d.length == 11 && d.startsWith("01")) d = "880" + d.substring(1)
        return d
    }

    private var appCache: List<App>? = null; private var appCacheT = 0L
    private fun apps(): List<App> {
        if (appCache != null && System.currentTimeMillis() - appCacheT < 60000) return appCache!!
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        appCache = ctx.packageManager.queryIntentActivities(i, 0).map { App(it.loadLabel(ctx.packageManager).toString(), it.activityInfo.packageName) }
            .filter { it.pkg != ctx.packageName }.distinctBy { it.pkg }
        appCacheT = System.currentTimeMillis(); return appCache!!
    }

    // ---------- fuzzy / phonetic matching ----------
    private val bnMap = mapOf('ক' to "k", 'খ' to "k", 'গ' to "g", 'ঘ' to "g", 'ঙ' to "n", 'চ' to "C", 'ছ' to "C", 'জ' to "j", 'ঝ' to "j", 'ঞ' to "n",
        'ট' to "t", 'ঠ' to "t", 'ড' to "d", 'ঢ' to "d", 'ণ' to "n", 'ত' to "t", 'থ' to "t", 'দ' to "d", 'ধ' to "d", 'ন' to "n", 'প' to "p", 'ফ' to "f",
        'ব' to "b", 'ভ' to "b", 'ম' to "m", 'র' to "r", 'ল' to "l", 'শ' to "s", 'ষ' to "s", 'স' to "s", 'ৎ' to "t", 'ং' to "n")

    /** Sound-alike key: Bangla and English spellings of the same word end up (almost) identical. */
    private fun key(raw: String): String {
        var s = raw.lowercase()
        s = s.replace("ch", "C").replace("sh", "s").replace("ph", "f").replace("th", "t").replace("kh", "k").replace("gh", "g")
            .replace("bh", "b").replace("dh", "d").replace("ck", "k").replace("x", "ks")
        val sb = StringBuilder()
        for (c in s) {
            val m = bnMap[c]
            when {
                m != null -> sb.append(m)
                c == 'c' || c == 'q' -> sb.append('k')
                c == 'z' -> sb.append('j')
                c == 'v' -> sb.append('b')
                c == 'C' || c in "bdfgjklmnprst" -> sb.append(c)
            }
        }
        val o = StringBuilder(); for (c in sb) if (o.isEmpty() || o.last() != c) o.append(c)
        return o.toString()
    }

    private fun lev(a: String, b: String): Int {
        if (a == b) return 0
        var p = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val c = IntArray(b.length + 1); c[0] = i
            for (j in 1..b.length) c[j] = minOf(c[j - 1] + 1, p[j] + 1, p[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            p = c
        }
        return p[b.length]
    }
    private fun sim(a: String, b: String): Double { val m = maxOf(a.length, b.length); return if (m == 0) 0.0 else 1.0 - lev(a, b).toDouble() / m }

    private fun score(q: String, label: String): Double {
        val l = label.lowercase(); val ql = q.lowercase()
        if (l == ql) return 1.0
        if (l.startsWith(ql) && ql.length >= 3) return 0.95
        var best = sim(ql, l)
        val kq = key(ql); val kl = key(l)
        if (kq.length >= 2 && kl.length >= 2) best = maxOf(best, sim(kq, kl) * 0.97)
        for (w in l.split(" ", "-", "_")) if (w.length >= 3) { best = maxOf(best, sim(ql, w) * 0.95); val kw = key(w); if (kq.length >= 2 && kw.length >= 2) best = maxOf(best, sim(kq, kw) * 0.93) }
        return best
    }

    /** Best matching installed app for any of the recogniser's guesses. */
    private fun findApp(names: List<String>): App? {
        val all = apps(); var best: App? = null; var bs = 0.0; var second = 0.0
        for (n in names) {
            val q = n.trim().lowercase().let { alias[it] ?: it }
            if (q.length < 2) continue
            for (a in all) {
                val s = score(q, a.label)
                if (s > bs) { second = bs; bs = s; best = a } else if (s > second && a.pkg != best?.pkg) second = s
            }
        }
        return if (best != null && bs >= 0.72 && (bs - second >= 0.04 || bs >= 0.9)) best else null
    }

    private fun launch(a: App): Boolean {
        val i = ctx.packageManager.getLaunchIntentForPackage(a.pkg) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        start(i); return true
    }
    private fun start(i: Intent) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); (AssistService.instance ?: ctx).startActivity(i) }
    // ---------- contacts (message / call by name) ----------
    private data class Contact(val name: String, val number: String)
    private var contactCache: List<Contact>? = null; private var contactT = 0L
    private fun contacts(): List<Contact> {
        if (ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return emptyList()
        if (contactCache != null && System.currentTimeMillis() - contactT < 120000) return contactCache!!
        val out = ArrayList<Contact>()
        try {
            ctx.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { cur ->
                while (cur.moveToNext()) { val n = cur.getString(0) ?: continue; val p = cur.getString(1) ?: continue; out.add(Contact(n, p)) }
            }
        } catch (_: Exception) {}
        contactCache = out; contactT = System.currentTimeMillis(); return out
    }
    private fun findContact(names: List<String>): Contact? {
        val all = contacts(); if (all.isEmpty()) return null
        var best: Contact? = null; var bs = 0.0; var second = 0.0
        for (n in names) {
            val q = n.trim().lowercase(); if (q.length < 2) continue
            for (k in all) {
                val s = score(q, k.name)
                if (s > bs) { second = bs; bs = s; best = k } else if (s > second && k.name != best?.name) second = s
            }
        }
        return if (best != null && bs >= 0.72 && (bs - second >= 0.04 || bs >= 0.9)) best else null
    }
    private fun noContact(who: String) =
        if (ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
            "I couldn't read contacts — allow the Contacts permission for MHX AI." else "I couldn't find “$who” in your contacts."

    private fun installed(pkg: String) = try { ctx.packageManager.getPackageInfo(pkg, 0); true } catch (_: Exception) { false }

    private fun stripOpen(t: String): String {
        var name = t
        for (w in openWords.sortedByDescending { it.length }) name = name.replace(Regex("(^|\\s)" + Regex.escape(w) + "(?=\\s|$)"), " ")
        // Bangla suffixes glued to the name: ইউটিউবে, হোয়াটসঅ্যাপে
        for ((bn, en) in alias) if (name.contains(bn)) return en
        return name.replace(Regex("(ে|তে|কে|টা|টি)$"), "").replace(Regex("\\s+"), " ").trim()
    }

    // ---------- main entry ----------
    /** [raw] = best transcript, [alts] = other guesses from the recogniser. Runs on a background thread. */
    fun run(raw: String, alts: List<String> = emptyList()): String? {
        val text = raw.trim()
        val t = text.lowercase().trim { it in ".,!?। " }
        if (t.isEmpty()) return null
        val svc = AssistService.instance
        val noSvc = "Please enable the MHX AI accessibility service first."

        // phone-level powers: volume, lock / unlock with PIN, power off, shorts / reels, "video number N", next video ...
        phonePowers(text, t, svc)?.let { return it }

        // send message
        val msg = Regex("""(?:send|write|text|message|whatsapp|sms)\s*(?:a\s+)?(?:whatsapp\s+|sms\s+)?(?:message|msg|text)?\s*(?:to|on)?\s*(\+?[\d০-৯][\d০-৯\s\-]{7,18})\s*(?:saying|that says|that|with|:|-|,)?\s*(.*)""", RegexOption.IGNORE_CASE).find(text)
            ?: Regex("""(\+?[\d০-৯][\d০-৯\s\-]{7,18})\s*(?:নাম্বারে|নম্বরে|এ|তে)\s*(.+?)\s*(?:লিখে|লিখো)?\s*(?:সেন্ড|পাঠাও|পাঠান)""").find(text)
        if (msg != null) {
            val num = normPhone(msg.groupValues[1]); val body = msg.groupValues[2].trim()
            if (num.length < 8) return "That phone number looks too short."
            if (body.isEmpty()) return "What should the message say?"
            return if (t.contains("sms") && !t.contains("whatsapp")) sendSms(num, body, svc) else sendWhatsApp(num, body, svc)
        }
        Regex("""^(?:call|dial|ring)\s+(\+?[\d০-৯][\d০-৯\s\-]{5,18})""", RegexOption.IGNORE_CASE).find(text)?.let {
            start(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + digits(it.groupValues[1])))); return "Opening dialer…"
        }
        Regex("""^(?:search|play|find)\s+(.+?)\s+(?:on|in)\s+youtube$""", RegexOption.IGNORE_CASE).find(t)?.let {
            start(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(it.groupValues[1])))); return "Searching YouTube for “${it.groupValues[1]}”"
        }

        // message / call a saved contact by NAME (English or Bangla)
        val nameMsg = Regex("""^(?:please\s+)?(?:send|write|text|message|whatsapp|sms)\s+(?:a\s+)?(?:whatsapp\s+|sms\s+)?(?:message|msg|text)?\s*(?:to\s+)?(.+?)\s+(?:saying|say|that says|that|with message|:)\s*(.+)$""", RegexOption.IGNORE_CASE).find(text)
            ?: Regex("""^(.+?)\s*কে\s+(?:(?:হোয়াটসঅ্যাপে|হোয়াটসঅ্যাপ|হোয়াটসএপে|এসএমএস|মেসেজ|মেসেজে|টেক্সট)\s+)*(?:দিয়ে\s+দাও|দাও|পাঠাও|লিখো|লেখো|বলো|জানাও|সেন্ড\s*করো)\s*(?:যে\s+)?(.+)$""").find(text)
        if (nameMsg != null) {
            val who = nameMsg.groupValues[1].trim(); val body = nameMsg.groupValues[2].trim()
            val k = findContact(listOf(who)) ?: return noContact(who)
            if (body.isEmpty()) return "What should the message say?"
            val num = normPhone(k.number)
            val sms = Regex("sms|এসএমএস", RegexOption.IGNORE_CASE).containsMatchIn(t) && !t.contains("whatsapp") && !t.contains("হোয়াটস")
            return if (sms) sendSms(num, body, svc) else sendWhatsApp(num, body, svc)
        }
        val callName = Regex("""^(?:call|dial|ring)\s+(.+)$""", RegexOption.IGNORE_CASE).find(text)
            ?: Regex("""^(.+?)\s*কে\s+(?:ফোন|কল)\s*(?:দাও|করো|কর)$""").find(text)
        if (callName != null) {
            val who = callName.groupValues[1].trim()
            val k = findContact(listOf(who)) ?: return noContact(who)
            start(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + digits(k.number)))); return "Calling ${k.name}…"
        }

        // navigation
        if (exitWords.any { t == it } || Regex("^(?:exit|close|leave|quit|get out of|come out of)\\b.*").matches(t) || exitWords.any { t.endsWith(it) && it.length > 3 }) {
            return if (svc != null) { svc.home(); "Done — back on the home screen." } else noSvc
        }
        if (backWords.any { t == it }) return if (svc != null) { svc.back(); "Went back." } else noSvc
        if (t == "recent apps" || t == "recents") { svc?.recents(); return "Showing recent apps." }
        if (t.startsWith("scroll down") || t == "scroll" || t == "নিচে স্ক্রল করো") { svc?.scroll(true); return "Scrolled down." }
        if (t.startsWith("scroll up") || t == "উপরে স্ক্রল করো") { svc?.scroll(false); return "Scrolled up." }
        Regex("""^(?:tap|click|press)\s+(?:on\s+)?(.+)$""", RegexOption.IGNORE_CASE).find(t)?.let {
            return if (svc?.clickText(it.groupValues[1]) == true) "Tapped “${it.groupValues[1]}”." else "I couldn't find “${it.groupValues[1]}” on the screen."
        }
        Regex("""^type\s+(.+)$""", RegexOption.IGNORE_CASE).find(text)?.let {
            return if (svc?.typeText(it.groupValues[1]) == true) "Typed." else "No text field is focused."
        }
        // search inside whatever app is open (English; Bangla goes through the planner below)
        Regex("""^(?:search|find)\s+(?:for\s+)?(.+?)(?:\s+(?:on|in)\s+(?:this app|here|search))?$""", RegexOption.IGNORE_CASE).find(t)?.let {
            if (svc != null && svc.currentPackage() != ctx.packageName) return searchHere(svc, it.groupValues[1])
        }

        // open an app — tolerant of mis-heard names
        val guesses = (listOf(text) + alts).map { stripOpen(it.lowercase().trim { c -> c in ".,!?। " }) }.filter { it.isNotEmpty() && it.split(" ").size <= 3 }
        if (guesses.isNotEmpty()) findApp(guesses)?.let { return if (launch(it)) "Opening ${it.label}…" else "I couldn't open ${it.label}." }

        // anything else that sounds like phone control -> AI planner drives the phone step by step
        if (svc != null && controlHint.containsMatchIn(t)) return agent(text, svc)
        return null
    }


    // ================= phone-level powers (instant: no AI round-trip) =================
    private val I = RegexOption.IGNORE_CASE
    private val bnDig = "০১২৩৪৫৬৭৮৯"
    private fun latinDigits(s: String) = s.map { if (it in bnDig) '0' + bnDig.indexOf(it) else it }.joinToString("")
    private val w2d = mapOf("zero" to "0", "one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5", "six" to "6", "seven" to "7", "eight" to "8", "nine" to "9",
        "শূন্য" to "0", "এক" to "1", "দুই" to "2", "তিন" to "3", "চার" to "4", "পাঁচ" to "5", "ছয়" to "6", "সাত" to "7", "আট" to "8", "নয়" to "9")
    private val wordNum = mapOf("first" to 1, "second" to 2, "third" to 3, "fourth" to 4, "fifth" to 5, "sixth" to 6, "seventh" to 7, "eighth" to 8,
        "প্রথম" to 1, "দ্বিতীয়" to 2, "তৃতীয়" to 3, "চতুর্থ" to 4, "পঞ্চম" to 5, "ষষ্ঠ" to 6, "সপ্তম" to 7, "অষ্টম" to 8)

    private fun pinFrom(t: String): String {
        var s = latinDigits(t)
        for ((w, d) in w2d) s = s.replace(Regex("(^|\\s)" + Regex.escape(w) + "(?=\\s|$)"), " $d ")
        val m = Regex("""\d(?:[\s\-]*\d){2,}""").findAll(s).maxByOrNull { r -> r.value.count { it.isDigit() } } ?: return ""
        return m.value.filter { it.isDigit() }
    }

    private fun isLocked(): Boolean = try { (ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked } catch (_: Exception) { false }

    private fun wakeScreen() {
        try {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            @Suppress("DEPRECATION")
            val wl = pm.newWakeLock(android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP, "mhx:wake")
            wl.acquire(3000)
        } catch (_: Exception) {}
    }

    private fun nthIndex(t: String): Int? {
        val s = latinDigits(t)
        if (!Regex("(video|ভিডিও|result|রেজাল্ট|reel|রিল)", I).containsMatchIn(s)) return null
        Regex("""(?:video|result|reel|ভিডিও|রেজাল্ট|রিল)\s*(?:number|no\.?|নম্বর|নাম্বার|নং|#)?\s*(\d{1,2})(?!\d)""", I).find(s)?.let { return it.groupValues[1].toInt() }
        Regex("""(?<!\d)(\d{1,2})\s*(?:st|nd|rd|th)?\s*(?:number|no\.?|নম্বর|নাম্বার|নং)?\s*(?:video|result|reel|ভিডিও|রেজাল্ট|রিল)""", I).find(s)?.let { return it.groupValues[1].toInt() }
        for ((w, n) in wordNum) if (Regex("(^|\\s)" + Regex.escape(w) + "(\\s|$)").containsMatchIn(s)) return n
        return null
    }

    private fun volume(t: String): String? {
        if (!Regex("(volume|sound|সাউন্ড|ভলিউম|আওয়াজ|শব্দ)", I).containsMatchIn(t)) return null
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val st = AudioManager.STREAM_MUSIC
        val mx = am.getStreamMaxVolume(st); val cur = am.getStreamVolume(st); val step = maxOf(1, mx / 5)
        fun set(v: Int, msg: String): String { am.setStreamVolume(st, v.coerceIn(0, mx), AudioManager.FLAG_SHOW_UI); return msg }
        val pct = Regex("""(\d{1,3})\s*(?:%|percent|পার্সেন্ট|শতাংশ)""").find(latinDigits(t))?.groupValues?.get(1)?.toIntOrNull()
        return when {
            pct != null -> set(mx * pct.coerceIn(0, 100) / 100, "Volume $pct%")
            Regex("(\\bmax\\b|\\bfull\\b|maximum|ফুল|সর্বোচ্চ|একদম বেশি)", I).containsMatchIn(t) -> set(mx, "Volume at maximum.")
            Regex("(mute|silent|বন্ধ|মিউট|নিঃশব্দ)", I).containsMatchIn(t) -> set(0, "Muted.")
            Regex("(\\bdown\\b|decrease|lower|reduce|quiet|কমা|কমান|কম |আস্তে|ধীরে)", I).containsMatchIn(t) -> set(cur - step, "Volume down.")
            Regex("(\\bup\\b|increase|raise|louder|\\bmore\\b|বাড়া|বাড়ান|বেশি|জোরে)", I).containsMatchIn(t) -> set(cur + step, "Volume up.")
            else -> null
        }
    }

    private fun openTab(pkg: String, labels: Array<String>, name: String, svc: AssistService?): String {
        val s = svc ?: return "Please enable the MHX AI accessibility service first."
        if (!installed(pkg)) return "$name needs its app installed."
        if (s.currentPackage() != pkg) {
            launch(App(name, pkg))
            val t0 = System.currentTimeMillis()
            while (System.currentTimeMillis() - t0 < 5000 && s.currentPackage() != pkg) Thread.sleep(120)
            Thread.sleep(700)
        }
        repeat(8) { if (s.clickText(*labels)) return "$name opened ✓"; Thread.sleep(300) }
        return "I opened the app but couldn't find the $name tab."
    }

    private fun phonePowers(text: String, t: String, svc: AssistService?): String? {
        val noSvc = "Please enable the MHX AI accessibility service first."
        val pin = pinFrom(t)

        // unlock with a PIN:  "unlock 1020" / "ফোনের লক খোলো পাসওয়ার্ড ১০২০" / "phone open 1020"
        if (Regex("(unlock|আনলক|লক খোল|লক খুল|লকটা খোল|ফোন খোল|ফোন ওপেন|মোবাইল খোল|মোবাইল ওপেন|open (?:the |my )?phone|phone open|পাসওয়ার্ড|password|\\bpin\\b|পিন)", I).containsMatchIn(t)
            && (pin.length >= 3 || isLocked())) {
            wakeScreen()
            if (pin.length < 3) return "Tell me the PIN too, for example “unlock 1020”."
            if (!isLocked()) { Thread.sleep(300); if (!isLocked()) return "The phone is already unlocked." }
            val s = svc ?: return noSvc
            Thread.sleep(500)
            return if (s.unlock(pin)) "Unlocked ✓" else "I couldn't unlock it — only a PIN pad works (not pattern or fingerprint)."
        }

        // switch the phone off (power menu) — must come before the generic "close / বন্ধ করো" handling
        val offTarget = Regex("(data|ডাটা|ডেটা|wifi|wi-fi|ওয়াইফাই|bluetooth|ব্লুটুথ|sound|volume|সাউন্ড|ভলিউম|screen|স্ক্রিন|flash|ফ্ল্যাশ|airplane|hotspot|হটস্পট|torch|টর্চ|notification|নোটিফিকেশন|app|অ্যাপ)", I).containsMatchIn(t)
        if (!offTarget && (Regex("(power off|shut ?down|switch off|পাওয়ার অফ|সুইচ অফ)", I).containsMatchIn(t) ||
                Regex("(ফোন|মোবাইল|phone|mobile|device).*(বন্ধ|অফ|\\boff\\b)", I).containsMatchIn(t))) {
            val s = svc ?: return noSvc
            return if (s.powerOff()) "Power menu opened — switching off…" else "I couldn't open the power menu."
        }
        // lock the screen
        if (Regex("((?<!un)lock (?:the )?(?:phone|screen)|phone lock|screen off|turn off (?:the )?screen|ফোন লক|স্ক্রিন বন্ধ|স্ক্রিন অফ|লক করো|লক কর)", I).containsMatchIn(t)) {
            val s = svc ?: return noSvc
            return if (s.lockScreen()) "Locked." else "This phone cannot lock the screen by voice (needs Android 9+)."
        }
        volume(t)?.let { return it }
        if (Regex("(notification|নোটিফিকেশন)", I).containsMatchIn(t) && Regex("(show|open|pull|দেখ|খোল|নামাও)", I).containsMatchIn(t)) {
            val s = svc ?: return noSvc; s.notifications(); return "Notifications."
        }

        // short videos: YouTube Shorts / Instagram Reels
        val reels = Regex("(\\breels?\\b|রিলস?|রীলস?)", I).containsMatchIn(t)
        val shorts = Regex("(\\bshorts?\\b|শর্টস?|শর্ট ভিডিও)", I).containsMatchIn(t)
        val wantsOpen = Regex("(open|go|show|watch|play|bring|দেখ|খোল|আনো|চালু|যাও|ঢোক|চালাও|ওপেন)", I).containsMatchIn(t)
        if (reels && wantsOpen) {
            val pkg = if (installed("com.instagram.android")) "com.instagram.android" else "com.facebook.katana"
            return openTab(pkg, arrayOf("reels", "reel", "রিলস"), "Reels", svc)
        }
        if (shorts && !reels && wantsOpen) {
            if (installed("com.google.android.youtube")) { start(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/shorts")).setPackage("com.google.android.youtube")); return "Opening YouTube Shorts ✓" }
            return openTab("com.google.android.youtube", arrayOf("shorts"), "Shorts", svc)
        }

        // "play video number 2" / "২ নম্বর ভিডিও চালু করো" / "first video"
        val nth = nthIndex(t)
        if (nth != null && svc != null && Regex("(play|open|click|tap|watch|start|চালু|চালাও|ওপেন|খোল|ক্লিক|চাপ|দেখ|ঢোক)", I).containsMatchIn(t)) {
            return if (svc.clickNth(nth)) "Playing video $nth ✓" else agent("tap the video number $nth in the list", svc)
        }
        // next / previous short, reel or video; plain scrolling
        if (svc != null) {
            if (Regex("(scroll up|swipe down|উপরে স্ক্রল|উপরে যাও|আগের (?:ভিডিও|রিল|শর্ট)|previous (?:video|reel|short))", I).containsMatchIn(t)) { svc.scroll(false); return "Scrolled up." }
            if (t.split(" ").size <= 6 && Regex("(scroll|স্ক্রল|swipe up|next (?:video|reel|short|one)|পরের (?:ভিডিও|রিল|শর্ট)|পরেরটা|নিচে নামাও|নিচে যাও)", I).containsMatchIn(t)) { svc.scroll(true); return "Next ✓" }
        }
        return null
    }

    private fun searchHere(svc: AssistService, q: String): String {
        if (!svc.clickSearch()) { /* some apps already have a focused search field */ }
        Thread.sleep(700)
        if (!svc.typeWhenReady(q)) return "I couldn't find a search box here."
        Thread.sleep(250); svc.submit()
        return "Searching “$q”."
    }

    // ---------- AI planner loop ----------
    private fun post(path: String, body: JSONObject): JSONObject? = try {
        val tok = ctx.getSharedPreferences("mhx", 0).getString("t", "")
        val c = URL(ctx.getString(R.string.server_url).trimEnd('/') + path).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 15000; c.readTimeout = 40000; c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("X-Token", tok)
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        if (c.responseCode == 200) JSONObject(c.inputStream.bufferedReader().readText()) else null
    } catch (_: Exception) { null }

    private var lastFail = false

    private fun waitChange(svc: AssistService, before: Int, maxMs: Long = 1800) {
        val t0 = System.currentTimeMillis()
        Thread.sleep(150)
        while (System.currentTimeMillis() - t0 < maxMs) { if (svc.dump().hashCode() != before) { Thread.sleep(180); return }; Thread.sleep(120) }
    }

    /** Runs ONE planner action. Returns the final answer text when the task is over, or null to keep going. */
    private fun exec(a: JSONObject, svc: AssistService, done: StringBuilder): String? {
        val act = a.optString("action")
        val before = svc.dump().hashCode()
        var ok = true; var ui = true
        when (act) {
            "open_app" -> {
                val p = a.optString("package"); val app = apps().firstOrNull { it.pkg == p } ?: return "I couldn't find that app."
                launch(app); ui = false
                val t0 = System.currentTimeMillis()
                while (System.currentTimeMillis() - t0 < 4500 && svc.currentPackage() != p) Thread.sleep(120)
                Thread.sleep(500)
            }
            "click" -> ok = svc.clickText(a.optString("text"))
            "click_index" -> ok = svc.clickIndex(a.optInt("index"))
            "long_click" -> ok = svc.longClick(a.optString("text"))
            "click_search" -> ok = svc.clickSearch()
            "type" -> { ok = svc.typeWhenReady(a.optString("text"), 8); if (ok && a.optBoolean("submit")) { Thread.sleep(250); svc.submit() } }
            "scroll" -> ok = svc.scroll(a.optString("dir") != "up")
            "swipe" -> ok = svc.swipe(a.optString("dir", "up"))
            "tap_nth" -> ok = svc.clickNth(a.optInt("n", 1))
            "back" -> svc.back()
            "home" -> svc.home()
            "recents" -> svc.recents()
            "notifications" -> svc.notifications()
            "volume" -> { ui = false; val pc = a.optInt("percent", -1); ok = volume(if (pc >= 0) "volume $pc%" else "volume " + a.optString("dir", "up")) != null }
            "lock" -> ok = svc.lockScreen()
            "unlock" -> { ui = false; wakeScreen(); Thread.sleep(400); ok = svc.unlock(a.optString("pin")) }
            "power_off" -> { ui = false; ok = svc.powerOff() }
            "wait" -> { ui = false; Thread.sleep(a.optLong("ms", 800).coerceIn(100, 4000)) }
            else -> return a.optString("say")           // "reply" or anything unknown = finished
        }
        lastFail = !ok
        done.append(act).append(if (ok) " " else "(FAILED) ")
        if (ui) waitChange(svc, before)
        return null
    }

    private fun agent(cmd: String, svc: AssistService): String {
        val appList = apps().joinToString(";") { it.label + "|" + it.pkg }
        val done = StringBuilder(); var say = ""; var fails = 0
        for (step in 1..20) {
            val b = JSONObject().put("cmd", cmd).put("apps", appList).put("screen", svc.dump()).put("history", done.toString().takeLast(1000))
            val r = post("/api/agent", b) ?: return if (say.isNotEmpty()) say else "I couldn't reach the AI to do that."
            if (r.optString("say").isNotEmpty()) say = r.optString("say")
            val arr = r.optJSONArray("actions")
            val list = ArrayList<JSONObject>()
            if (arr != null) { for (i in 0 until minOf(arr.length(), 5)) arr.optJSONObject(i)?.let { list.add(it) } } else list.add(r)
            if (list.isEmpty()) return say.ifEmpty { "Done." }
            for (a in list) {
                if (a.optString("say").isNotEmpty()) say = a.optString("say")
                val fin = exec(a, svc, done)
                if (fin != null) return fin.ifEmpty { say.ifEmpty { "Done." } }
                fails = if (lastFail) fails + 1 else 0
                if (fails >= 4) return say.ifEmpty { "I couldn't finish that." }
            }
        }
        return say.ifEmpty { "Done." }
    }

    // ---------- messaging ----------
    private fun sendWhatsApp(num: String, body: String, svc: AssistService?): String {
        val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { installed(it) } ?: return sendSms(num, body, svc)
        start(Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$num&text=" + Uri.encode(body))).setPackage(pkg))
        if (svc == null) return "WhatsApp is open — tap Send (enable the accessibility service to do this automatically)."
        repeat(24) {
            Thread.sleep(500)
            if (svc.clickId("$pkg:id/send") || svc.clickText("send", "পাঠান", "পাঠাও")) return "Message sent on WhatsApp to +$num ✓"
        }
        return "WhatsApp opened with your message, but I couldn't press Send. Please tap it."
    }

    private fun sendSms(num: String, body: String, svc: AssistService?): String {
        start(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$num")).putExtra("sms_body", body))
        if (svc == null) return "Messages app is open — tap Send."
        repeat(16) {
            Thread.sleep(500)
            if (svc.clickText("send", "send sms", "send message", "পাঠান")) return "SMS sent to +$num ✓"
        }
        return "Messages opened with your text, but I couldn't press Send. Please tap it."
    }
}
