package dev.pages.badshah222ai.domain

/**
 * Turns a spoken/typed command into a [PhoneAction], or null when it is an ordinary
 * question for the AI. Understands English plus common Roman-Urdu/Hindi phrasing
 * ("youtube kholo", "ali ko call karo", "5 minute ka timer").
 */
object CommandParser {
    private val OPEN_VERBS = "open|launch|start|run|kholo|khol do|khol|chalao|chala do"
    private val digitsOnly = Regex("^[+]?[0-9][0-9 \\-]{5,}$")

    fun parse(raw: String): PhoneAction? {
        val t = raw.trim().replace(Regex("\\s+"), " ").trimEnd('.', '!', '?')
        if (t.isEmpty()) return null
        val l = t.lowercase()

        // ---- timer / alarm (checked first: they contain numbers) ----
        parseTimer(l)?.let { return it }
        parseAlarm(l)?.let { return it }

        // ---- flashlight / torch ----
        if (Regex("\\b(flash ?light|torch)\\b").containsMatchIn(l)) {
            val off = Regex("\\b(off|band|close|stop|bujha)\\b").containsMatchIn(l)
            return PhoneAction.Flashlight(!off)
        }

        // ---- messages: whatsapp / sms ----
        Regex("^(?:send (?:a |an )?)?(?:whatsapp|whats app)(?: message| msg)?(?: to)? (.+?)(?: (?:saying|that says|that|message|msg)|:) (.+)$").find(l)?.let {
            return PhoneAction.WhatsAppMessage(cleanName(it.groupValues[1]), original(t, it.groupValues[2]))
        }
        Regex("^send (?:a |an )?(?:sms|text|text message|message)(?: to)? (.+?)(?: (?:saying|that says|that|with message)|:) (.+)$").find(l)?.let {
            return PhoneAction.Sms(cleanName(it.groupValues[1]), original(t, it.groupValues[2]))
        }
        Regex("^(.+?) ko (?:whatsapp|whats app) (?:karo|kar do|bhejo)(?: (?:ke|k|ki) )?(.*)$").find(l)?.let {
            return PhoneAction.WhatsAppMessage(cleanName(it.groupValues[1]), original(t, it.groupValues[2]))
        }
        Regex("^(.+?) ko (?:sms|message|msg) (?:karo|kar do|bhejo)(?: (?:ke|k|ki) )?(.*)$").find(l)?.let {
            return PhoneAction.Sms(cleanName(it.groupValues[1]), original(t, it.groupValues[2]))
        }

        // ---- automation (v9.0.1, §8.2): AFTER the WhatsApp/SMS draft
        // patterns above, so "Ali ko WhatsApp karo: salam" still opens a
        // draft exactly as today (D3). Auto-send is the NEW path only.
        Regex("^auto-?send (?:a )?(?:whatsapp|whats app)(?: message| msg)?(?: to)? (.+?)(?: (?:saying|that says|that)|:) (.+)$").find(l)?.let {
            return PhoneAction.Automate("whatsapp", "send_message", contact = cleanName(it.groupValues[1]), message = original(t, it.groupValues[2]))
        }
        Regex("^automate (?:a )?(?:whatsapp|whats app)(?: message| msg)?(?: to)? (.+?)(?: (?:saying|that says|that)|:) (.+)$").find(l)?.let {
            return PhoneAction.Automate("whatsapp", "send_message", contact = cleanName(it.groupValues[1]), message = original(t, it.groupValues[2]))
        }
        Regex("^send (?:whatsapp|whats app)(?: message| msg)? to (.+?) yourself: (.+)$").find(l)?.let {
            return PhoneAction.Automate("whatsapp", "send_message", contact = cleanName(it.groupValues[1]), message = original(t, it.groupValues[2]))
        }
        Regex("^(.+?) ko (?:whatsapp|whats app) par (?:auto|khud) (?:bhejo|bhej do|send karo|kar do): (.+)$").find(l)?.let {
            return PhoneAction.Automate("whatsapp", "send_message", contact = cleanName(it.groupValues[1]), message = original(t, it.groupValues[2]))
        }
        Regex("^post (?:on |to )?(?:facebook|fb): (.+)$").find(l)?.let {
            return PhoneAction.Automate("facebook", "post_text", text = original(t, it.groupValues[1]))
        }
        Regex("^facebook par post karo: (.+)$").find(l)?.let {
            return PhoneAction.Automate("facebook", "post_text", text = original(t, it.groupValues[1]))
        }
        Regex("^subscribe to (.+?) on (?:youtube|you tube)$").find(l)?.let {
            val name = cleanName(it.groupValues[1])
            return PhoneAction.Automate("youtube", "subscribe_channel", contact = name, query = original(t, it.groupValues[1]))
        }
        Regex("^(?:youtube|you tube) par (.+?) ko subscribe karo$").find(l)?.let {
            val name = cleanName(it.groupValues[1])
            return PhoneAction.Automate("youtube", "subscribe_channel", contact = name, query = original(t, it.groupValues[1]))
        }
        Regex("^like this video on (?:youtube|you tube)$").find(l)?.let {
            return PhoneAction.Automate("youtube", "like_video")
        }
        Regex("^(?:youtube|you tube) par is video ko like karo$").find(l)?.let {
            return PhoneAction.Automate("youtube", "like_video")
        }
        Regex("^follow (.+?) on instagram$").find(l)?.let {
            return PhoneAction.Automate("instagram", "follow_user", contact = cleanName(it.groupValues[1]))
        }
        Regex("^instagram par (.+?) ko follow karo$").find(l)?.let {
            return PhoneAction.Automate("instagram", "follow_user", contact = cleanName(it.groupValues[1]))
        }
        Regex("^message (.+?) on instagram: (.+)$").find(l)?.let {
            return PhoneAction.Automate("instagram", "send_dm", contact = cleanName(it.groupValues[1]), message = original(t, it.groupValues[2]))
        }
        Regex("^search tiktok for (.+)$").find(l)?.let {
            return PhoneAction.Automate("tiktok", "search_and_watch", query = original(t, it.groupValues[1]))
        }
        Regex("^tiktok par (.+?) search karo$").find(l)?.let {
            return PhoneAction.Automate("tiktok", "search_and_watch", query = original(t, it.groupValues[1]))
        }
        Regex("^message (.+?) on messenger: (.+)$").find(l)?.let {
            return PhoneAction.Automate("messenger", "send_message", contact = cleanName(it.groupValues[1]), message = original(t, it.groupValues[2]))
        }
        Regex("^replay (?:my automation|automation) (.+)$").find(l)?.let {
            return PhoneAction.Automate("", "skill_replay", skillName = it.groupValues[1].trim().replace(Regex("\\s+"), "_"))
        }
        Regex("^meri automation (.+?) chalao$").find(l)?.let {
            return PhoneAction.Automate("", "skill_replay", skillName = it.groupValues[1].trim().replace(Regex("\\s+"), "_"))
        }

        // ---- calls ----
        Regex("^(?:please )?(?:call|dial|phone|ring)(?: up)? (.+)$").find(l)?.let { return PhoneAction.Call(cleanName(it.groupValues[1])) }
        Regex("^(.+?) ko (?:call|phone|dial) (?:karo|kar do|lagao|laga do)$").find(l)?.let { return PhoneAction.Call(cleanName(it.groupValues[1])) }

        // ---- contacts, search ----
        if (Regex("^(?:pick|select|choose|show|open) (?:a |my )?contacts?$").matches(l)) return PhoneAction.PickContact
        // ---- automation search routing (§10.5): app-named searches go to
        // that app; a bare Google search goes to Chrome. Checked BEFORE
        // the generic WebSearch pattern below.
        Regex("^search (?:youtube|you tube) for (.+)$").find(l)?.let {
            return PhoneAction.Automate("youtube", "search_and_play", query = original(t, it.groupValues[1]))
        }
        Regex("^(?:youtube|you tube) par (.+?) search karo$").find(l)?.let {
            return PhoneAction.Automate("youtube", "search_and_play", query = original(t, it.groupValues[1]))
        }
        Regex("^search google for (.+)$").find(l)?.let {
            return PhoneAction.Automate("chrome", "search_web", query = original(t, it.groupValues[1]))
        }
        Regex("^google par (.+?) search karo$").find(l)?.let {
            return PhoneAction.Automate("chrome", "search_web", query = original(t, it.groupValues[1]))
        }
        // "browser ... search karo" is an in-app Browser search, not a bare
        // Chrome search — the browser check below owns anything mentioning
        // "browser", so the bare-search catch-all must not swallow it.
        // (Fix-12: "browser mein cricket search karo" was routed to Chrome
        // here and never reached the browser check.)
        if (!l.contains("browser")) {
            Regex("^(.+?) search karo$").find(l)?.let {
                return PhoneAction.Automate("chrome", "search_web", query = original(t, it.groupValues[1]))
            }
        }
        Regex("^(?:search|google|look up)(?: the web)?(?: for)? (.+)$").find(l)?.let { return PhoneAction.WebSearch(original(t, it.groupValues[1])) }

        // ---- gallery videos / files (before generic open: they contain "video"/"file") ----
        if (Regex("\\b(videos?|movies?)\\b").containsMatchIn(l) && Regex("\\b(open|kholo|khol|chalao|lagao|dikhao|play|watch)\\b").containsMatchIn(l)) return PhoneAction.OpenVideos
        if (Regex("\\b(files?|downloads?|file manager|documents?)\\b").containsMatchIn(l) && Regex("\\b(open|kholo|khol|chalao|dikhao|show)\\b").containsMatchIn(l)) return PhoneAction.OpenFiles

        // ---- device info + volume (MYRA-style system control) ----
        if (l.contains("battery")) return PhoneAction.DeviceInfo("battery")
        if (l.contains("storage") || l.contains("space kitna") || l.contains("space kitni")) return PhoneAction.DeviceInfo("storage")
        if (l.contains("time kya") || l.contains("waqt kya") || l.contains("kitne baje") || l.contains("time batao")) return PhoneAction.DeviceInfo("time")
        if (l.contains("date kya") || l.contains("tareekh") || l.contains("tarikh") || l.contains("aaj ki date")) return PhoneAction.DeviceInfo("date")
        if (l.contains("mute") && (l.contains("kar") || l.contains("volume") || l.contains("awaz") || l.contains("aawaz"))) return PhoneAction.Volume("mute")
        if ((l.contains("volume") || l.contains("awaz") || l.contains("aawaz")) && (l.contains("barha") || l.contains("tez") || l.contains("zyada") || l.contains("increase"))) return PhoneAction.Volume("up")
        if ((l.contains("volume") || l.contains("awaz") || l.contains("aawaz")) && (l.contains("kam") || l.contains("halki") || l.contains("down") || l.contains("low"))) return PhoneAction.Volume("down")

        // ---- screen share: "meri screen dekho / screen share karo" ----
        if (l.contains("screen") && (l.contains("share") || l.contains("dekho") || l.contains("dikhao") || l.contains("dekh") || l.contains("show"))) return PhoneAction.OpenScreen

        // ---- the assistant's own browser: anything mentioning "browser" opens it in-app ----
        if (l.contains("browser")) {
            val q = l.replace(Regex("\\b(browser|kholo|khol|open|mein|par|pe|search|karo|kar|do|chalao|the|app|mera|meri|apna)\\b"), " ")
                .replace(Regex("\\s+"), " ").trim()
            return PhoneAction.OpenBrowser(q)
        }

        // ---- chrome: any site or task goes to the user's Chrome (§10.5) ----
        Regex("^open (.+?) in chrome$").find(l)?.let {
            return PhoneAction.Automate("chrome", "open_site", query = it.groupValues[1].trim())
        }
        Regex("^chrome par (.+?) (?:kholo|khol do|open karo|open kar do)$").find(l)?.let {
            return PhoneAction.Automate("chrome", "open_site", query = it.groupValues[1].trim())
        }
        Regex("^(.+?) (?:site|website) (?:kholo|khol do|open karo|open kar do)$").find(l)?.let {
            return PhoneAction.Automate("chrome", "open_site", query = it.groupValues[1].trim())
        }
        Regex("^([a-z0-9][a-z0-9\\-]*(\\.[a-z0-9\\-]+)+)(?: (?:kholo|khol do|open karo|open|chalao))?$").find(l)?.let {
            return PhoneAction.Automate("chrome", "open_site", query = it.groupValues[1])
        }

        // ---- open things ----
        val opened = Regex("^(?:$OPEN_VERBS) (?:the )?(.+?)(?: app)?$").find(l)?.groupValues?.get(1)
            ?: Regex("^(.+?)(?: app)? (?:open karo|open kar do|kholo|khol do|chalao|chala do|open)$").find(l)?.groupValues?.get(1)
        if (opened != null) return openTarget(opened.trim())
        return null
    }

    private fun openTarget(name: String): PhoneAction = when (name) {
        "youtube", "you tube", "yt" -> PhoneAction.OpenYouTube
        "whatsapp", "whats app", "whatsapp messenger" -> PhoneAction.OpenWhatsApp
        "chrome", "google chrome" -> PhoneAction.OpenChrome
        "browser" -> PhoneAction.OpenBrowser("")
        "camera", "the camera" -> PhoneAction.OpenCamera
        "gallery", "photos", "my photos", "photo gallery", "google photos" -> PhoneAction.OpenGallery
        "videos", "my videos", "gallery videos", "movies" -> PhoneAction.OpenVideos
        "files", "file manager", "downloads", "my files", "documents" -> PhoneAction.OpenFiles
        else -> PhoneAction.OpenApp(name)
    }

    private fun parseTimer(l: String): PhoneAction? {
        val unit = "(second|seconds|sec|secs|minute|minutes|min|mins|hour|hours|hr|hrs|ghanta|ghante|minat|minute ka)"
        val m = Regex("(?:timer|countdown).*?(\\d+(?:\\.\\d+)?) ?$unit").find(l)
            ?: Regex("(\\d+(?:\\.\\d+)?) ?$unit(?: ka| ke)? (?:timer|countdown)").find(l) ?: return null
        val n = m.groupValues[1].toDouble(); val u = m.groupValues[2]
        val secs = when {
            u.startsWith("sec") -> n
            u.startsWith("min") -> n * 60
            else -> n * 3600
        }.toInt()
        return if (secs in 1..86_400) PhoneAction.StartTimer(secs) else null
    }

    private fun parseAlarm(l: String): PhoneAction? {
        if (!Regex("\\b(alarm|jaga|uthao)\\b").containsMatchIn(l)) return null
        val m = Regex("(\\d{1,2})(?:[: .](\\d{2}))? ?(am|pm|a\\.m\\.|p\\.m\\.)?").findAll(l).lastOrNull { it.groupValues[1].isNotEmpty() } ?: return null
        var h = m.groupValues[1].toInt(); val min = m.groupValues[2].ifEmpty { "0" }.toInt()
        val ap = m.groupValues[3].replace(".", "")
        if (ap == "pm" && h in 1..11) h += 12
        if (ap == "am" && h == 12) h = 0
        return if (h in 0..23 && min in 0..59) PhoneAction.SetAlarm(h, min) else null
    }

    private fun cleanName(s: String) = s.trim().removePrefix("to ").removePrefix("my ").trim().let {
        if (digitsOnly.matches(it)) it.replace(" ", "").replace("-", "") else it.split(' ').joinToString(" ") { w -> w.replaceFirstChar { c -> c.uppercase() } }
    }

    /** Keep the user's original capitalisation for message bodies. */
    private fun original(full: String, lowerTail: String): String {
        if (lowerTail.isEmpty()) return ""
        val i = full.lowercase().lastIndexOf(lowerTail)
        return if (i >= 0) full.substring(i, i + lowerTail.length) else lowerTail
    }
}
