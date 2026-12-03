package dev.pages.badshah222ai.core

/**
 * BADSHAH AI v9.0.1 — Automation System registry
 * (AUTOMATION-SYSTEM-DESIGN.md §2.2, §4.2, §4.5, §5, §10.3, §10.6).
 *
 * Pure data + step templates; no Android framework calls except the
 * package/label constants. The engine knows NO app by hard-coded `if`
 * chains — every app is an [AutomationAppDef] here (D6).
 *
 * COUNTING (binding, §2.8): one action = one registry action / Live-tool
 * verb. Business tasks reuse §5 actions and are NOT double-counted.
 * Provisional actions (FB/YT/TikTok comments, TikTok follow, FB Page
 * post) are NOT in this registry — they stay Custom-only until the
 * phone test proves their anchors. Launch catalogue:
 * built-ins 4 Official + 21 Unofficial, system actions 20 Official
 * = **24 Official / 21 Unofficial (53% official)**. The mix summary
 * is computed LIVE from these lists ([launchCounts], [mixSummary]) —
 * never hard-coded. See AutomationRegistryTest.
 */

/** Which text of the request a [AutomationStep.TypeText] step types. */
enum class TextKind {
    MESSAGE,            // request.message
    TEXT,               // request.text
    TEXT_OR_MESSAGE,    // request.text if non-blank, else request.message
    QUERY,              // request.query
    CONTACT,            // request.contact
}

/** The ONLY steps the engine can execute (§4.3). No loop type exists (§2.5). */
sealed class AutomationStep {
    /** Launch the app (first installed package of the app def). */
    data class OpenApp(val pkg: String) : AutomationStep()

    /** WhatsApp draft open via the proven wa.me path (PhoneExecutor). */
    object OpenWhatsAppDraft : AutomationStep()

    /** Open the official YouTube results page in the YouTube app. No browser fallback. */
    object OpenYouTubeResults : AutomationStep()

    /** Open the URL (from request.query) in Chrome, pinned to com.android.chrome. */
    object OpenChromeUrl : AutomationStep()

    /** All listed texts must be on screen (case-insensitive substring). */
    data class VerifyScreen(val texts: List<String>) : AutomationStep()

    /**
     * Stop the run if [text] IS on screen (e.g. "Subscribed" /
     * "Following" — the user already did it). [message] is the
     * user-facing sentence, with {contact} / {query} placeholders.
     */
    data class VerifyScreenAbsent(val text: String, val message: String) : AutomationStep()

    /** Tap [anchor], or the first matching alternate. Anchor-verified first. */
    data class TapText(val anchor: String, val alternates: List<String> = emptyList()) : AutomationStep()

    /** Gated tap (Post / Like / Follow / Subscribe) — runs only after the Confirm tap. */
    data class TapGated(val anchor: String, val alternates: List<String> = emptyList()) : AutomationStep()

    /** Type into the focused field. If [fieldAnchor] is given it must be on screen first. */
    data class TypeText(val kind: TextKind, val fieldAnchor: String? = null) : AutomationStep()

    /** Fill a form (fields JSON in request.text). Labels only; sensitive labels refused pre-gate. */
    object FormFill : AutomationStep()

    /** Tap the Send button (service labels). Gated. */
    object PressSend : AutomationStep()

    /** Tap the Submit / Save / Send button (service labels). Gated. Payment submits refused. */
    object SubmitForm : AutomationStep()

    /** Read the current screen (Chrome read_page). The text becomes the result. */
    object ReadPage : AutomationStep()

    data class Scroll(val dir: String = "down") : AutomationStep()
    object Back : AutomationStep()
    object Home : AutomationStep()
    data class Wait(val ms: Long) : AutomationStep()
}

/**
 * One built-in automation action. [result] is a template with
 * {contact} / {query} / {text} / {page} placeholders. [official] is
 * the §2.2 label: true = "Official", false = "Unofficial (Accessibility)".
 */
data class AutomationActionDef(
    val appId: String,
    val id: String,
    val label: String,
    val official: Boolean,
    val mutating: Boolean,
    val gated: Boolean,
    val steps: List<AutomationStep>,
    val result: String,
)

data class AutomationAppDef(
    val id: String,
    val label: String,
    val packages: List<String>,
    val actions: List<AutomationActionDef>,
)

/** One §2.2c official system action — surfaced on the Automation screen. All Official. */
data class SystemActionDef(val id: String, val label: String)

object AutomationRegistry {

    // ---- §2.2a built-in app actions (25: 4 Official + 21 Unofficial) ----

    private val whatsappOpenChat = AutomationActionDef(
        appId = "whatsapp", id = "open_chat", label = "Open chat", official = true,
        mutating = false, gated = false,
        steps = listOf(AutomationStep.OpenWhatsAppDraft, AutomationStep.VerifyScreen(listOf("{contact}"))),
        result = "WhatsApp chat with {contact} is open.",
    )
    private val whatsappSendMessage = AutomationActionDef(
        appId = "whatsapp", id = "send_message", label = "Send message", official = false,
        mutating = true, gated = true,
        steps = listOf(
            AutomationStep.OpenWhatsAppDraft,
            AutomationStep.VerifyScreen(listOf("{contact}")),
            AutomationStep.PressSend,
        ),
        result = "Sent WhatsApp message to {contact}.",
    )

    /** The 25 built-in actions of §2.2a — the counting source of truth. */
    val BUILT_IN_ACTIONS: List<AutomationActionDef> = listOf(
        whatsappOpenChat,
        whatsappSendMessage,
        AutomationActionDef(
            appId = "facebook", id = "post_text", label = "Post text", official = false,
            mutating = true, gated = true,
            steps = listOf(
                AutomationStep.OpenApp("com.facebook.katana"),
                AutomationStep.VerifyScreen(listOf("What's on your mind?")),
                AutomationStep.TapText("What's on your mind?"),
                AutomationStep.VerifyScreen(listOf("Create post")),
                AutomationStep.TypeText(TextKind.TEXT_OR_MESSAGE),
                AutomationStep.TapGated("Post"),
            ),
            result = "Posted on Facebook.",
        ),
        AutomationActionDef(
            appId = "facebook", id = "search", label = "Search", official = false,
            mutating = false, gated = false,
            steps = listOf(
                AutomationStep.OpenApp("com.facebook.katana"),
                AutomationStep.TapText("Search"),
                AutomationStep.TypeText(TextKind.QUERY),
                AutomationStep.VerifyScreen(listOf("{query}")),
                AutomationStep.TapText("{contactOrQuery}"),
            ),
            result = "Opened {contactOrQuery} on Facebook.",
        ),
        AutomationActionDef(
            appId = "facebook", id = "follow_page", label = "Follow page", official = false,
            mutating = true, gated = true,
            steps = listOf(
                AutomationStep.OpenApp("com.facebook.katana"),
                AutomationStep.TapText("Search"),
                AutomationStep.TypeText(TextKind.CONTACT),
                AutomationStep.VerifyScreen(listOf("{contact}")),
                AutomationStep.TapText("{contact}"),
                AutomationStep.VerifyScreen(listOf("Follow")),
                AutomationStep.VerifyScreenAbsent("Following", "You already follow {contact}."),
                AutomationStep.TapGated("Follow"),
            ),
            result = "Following {contact} on Facebook.",
        ),
        AutomationActionDef(
            appId = "facebook", id = "like_top_post", label = "Like top post", official = false,
            mutating = true, gated = true,
            steps = listOf(
                AutomationStep.OpenApp("com.facebook.katana"),
                AutomationStep.VerifyScreen(listOf("Like")),
                AutomationStep.TapGated("Like"),
            ),
            result = "Tapped Like on the top post on Facebook.",
        ),
        AutomationActionDef(
            appId = "youtube", id = "search_and_play", label = "Search & play", official = false,
            mutating = false, gated = false,
            steps = listOf(
                AutomationStep.OpenYouTubeResults,
                AutomationStep.VerifyScreen(listOf("{query}")),
                AutomationStep.TapText("{query}"),
                AutomationStep.VerifyScreen(listOf("Subscribe")),
            ),
            result = "Playing the top result for {query} on YouTube.",
        ),
        AutomationActionDef(
            appId = "youtube", id = "like_video", label = "Like video", official = false,
            mutating = true, gated = true,
            steps = listOf(
                AutomationStep.OpenYouTubeResults,
                AutomationStep.VerifyScreen(listOf("{query}")),
                AutomationStep.TapText("{query}"),
                AutomationStep.VerifyScreen(listOf("Subscribe")),
                AutomationStep.TapGated("Like"),
            ),
            result = "Tapped Like on the video on YouTube.",
        ),
        AutomationActionDef(
            appId = "youtube", id = "subscribe_channel", label = "Subscribe to channel", official = false,
            mutating = true, gated = true,
            steps = listOf(
                AutomationStep.OpenYouTubeResults,
                AutomationStep.VerifyScreen(listOf("{query}")),
                AutomationStep.TapText("{contact}"),
                AutomationStep.VerifyScreen(listOf("Subscribe")),
                AutomationStep.VerifyScreenAbsent("Subscribed", "You already subscribe to {contact}."),
                AutomationStep.TapGated("Subscribe"),
            ),
            result = "Subscribed to {contact} on YouTube.",
        ),
        AutomationActionDef(
            appId = "instagram", id = "send_dm", label = "Send message", official = false,
            mutating = true, gated = true,
            steps = listOf(
                AutomationStep.OpenApp("com.instagram.android"),
                AutomationStep.TapText("Search"),
                AutomationStep.TypeText(TextKind.CONTACT),
                AutomationStep.VerifyScreen(listOf("{contact}")),
                AutomationStep.TapText("{contact}"),
                AutomationStep.TapText("Message"),
                AutomationStep.VerifyScreen(listOf("Message")),
                AutomationStep.TypeText(TextKind.MESSAGE),
                AutomationStep.PressSend,
            ),
            result = "Sent Instagram message to {contact}.",
        ),
        AutomationActionDef(
            appId = "instagram", id = "follow_user", label = "Follow user", official = false,
            mutating = true, gated = true,
            steps = listOf(
                AutomationStep.OpenApp("com.instagram.android"),
                AutomationStep.TapText("Search"),
                AutomationStep.TypeText(TextKind.CONTACT),
                AutomationStep.VerifyScreen(listOf("{contact}")),
                AutomationStep.TapText("{contact}"),
                AutomationStep.VerifyScreen(listOf("Follow")),
                AutomationStep.VerifyScreenAbsent("Following", "You already follow {contact}."),
                AutomationStep.TapGated("Follow"),
            ),
            result = "Following {contact} on Instagram.",
        ),
        AutomationActionDef(
            appId = "instagram", id = "like_top_post", label = "Like top post", official = false,
            mutating = true, gated = true,
            steps = listOf(
                AutomationStep.OpenApp("com.instagram.android"),
                AutomationStep.VerifyScreen(listOf("Like")),
                AutomationStep.TapGated("Like"),
            ),
            result = "Tapped Like on the top post on Instagram.",
        ),
        AutomationActionDef(
            appId = "instagram", id = "search", label = "Search", official = false,
            mutating = false, gated = false,
            steps = listOf(
                AutomationStep.OpenApp("com.instagram.android"),
                AutomationStep.TapText("Search"),
                AutomationStep.TypeText(TextKind.QUERY),
                AutomationStep.VerifyScreen(listOf("{query}")),
                AutomationStep.TapText("{contactOrQuery}"),
            ),
            result = "Opened {contactOrQuery} on Instagram.",
        ),
        AutomationActionDef(
            appId = "tiktok", id = "search_and_watch", label = "Search & watch", official = false,
            mutating = false, gated = false,
            steps = listOf(
                AutomationStep.OpenApp("com.zhiliaoapp.musically"),
                AutomationStep.TapText("Search", listOf("Discover")),
                AutomationStep.TypeText(TextKind.QUERY),
                AutomationStep.VerifyScreen(listOf("{query}")),
                AutomationStep.TapText("{contactOrQuery}"),
            ),
            result = "Opened the top result for {query} on TikTok.",
        ),
        AutomationActionDef(
            appId = "tiktok", id = "like_current_video", label = "Like current video", official = false,
            mutating = true, gated = true,
            steps = listOf(
                AutomationStep.OpenApp("com.zhiliaoapp.musically"),
                AutomationStep.VerifyScreen(listOf("Like")),
                AutomationStep.TapGated("Like"),
            ),
            result = "Tapped Like on the current TikTok video.",
        ),
        AutomationActionDef(
            appId = "messenger", id = "send_message", label = "Send message", official = false,
            mutating = true, gated = true,
            steps = listOf(
                AutomationStep.OpenApp("com.facebook.orca"),
                AutomationStep.TapText("Search"),
                AutomationStep.TypeText(TextKind.CONTACT),
                AutomationStep.VerifyScreen(listOf("{contact}")),
                AutomationStep.TapText("{contact}"),
                AutomationStep.TapText("Message", listOf("Aa")),
                AutomationStep.TypeText(TextKind.MESSAGE),
                AutomationStep.PressSend,
            ),
            result = "Sent Messenger message to {contact}.",
        ),
        AutomationActionDef(
            appId = "telegram", id = "send_message", label = "Send message", official = false,
            mutating = true, gated = true,
            steps = listOf(
                AutomationStep.OpenApp("org.telegram.messenger"),
                AutomationStep.TapText("Search"),
                AutomationStep.TypeText(TextKind.CONTACT),
                AutomationStep.VerifyScreen(listOf("{contact}")),
                AutomationStep.TapText("{contact}"),
                AutomationStep.TapText("Message", listOf("Aa")),
                AutomationStep.TypeText(TextKind.MESSAGE),
                AutomationStep.PressSend,
            ),
            result = "Sent Telegram message to {contact}.",
        ),
        AutomationActionDef(
            appId = "chrome", id = "open_site", label = "Open site", official = true,
            mutating = false, gated = false,
            steps = listOf(
                AutomationStep.OpenChromeUrl,
                AutomationStep.Wait(1500),
                AutomationStep.VerifyScreen(listOf("{host}")),
            ),
            result = "Opened {query} in Chrome.",
        ),
        AutomationActionDef(
            appId = "chrome", id = "search_web", label = "Search the web", official = false,
            mutating = false, gated = false,
            steps = listOf(
                AutomationStep.OpenApp("com.android.chrome"),
                AutomationStep.TapText("Search or type URL", listOf("Address bar")),
                AutomationStep.TypeText(TextKind.QUERY),
                // Go submission: first the search suggestion matching the
                // query, else the omnibox Go affordance (§10.3). No
                // key-event verb exists; tapXY is forbidden.
                AutomationStep.TapText("{query}", listOf("Go")),
                AutomationStep.VerifyScreen(listOf("{query}")),
            ),
            result = "Searching Chrome for {query}.",
        ),
        // F2 (spec deviation, see fix log): §10.3 assumed a foreground
        // Chrome no trigger path guarantees. These five actions now
        // prepend OpenApp(com.android.chrome) + a VerifyScreen on the
        // omnibox anchor, so they act on Chrome even when run from the
        // screen / Live paths. The spec file itself is NOT edited.
        AutomationActionDef(
            appId = "chrome", id = "read_page", label = "Read page", official = true,
            mutating = false, gated = false,
            steps = listOf(
                AutomationStep.OpenApp("com.android.chrome"),
                AutomationStep.VerifyScreen(listOf("Search or type URL")),
                AutomationStep.ReadPage,
            ),
            result = "{page}",
        ),
        AutomationActionDef(
            appId = "chrome", id = "tap_link", label = "Tap link", official = false,
            mutating = false, gated = false,
            steps = listOf(
                AutomationStep.OpenApp("com.android.chrome"),
                AutomationStep.VerifyScreen(listOf("Search or type URL")),
                AutomationStep.VerifyScreen(listOf("{text}")),
                AutomationStep.TapText("{text}"),
                AutomationStep.Wait(1000),
            ),
            result = "Opened the link in Chrome.",
        ),
        AutomationActionDef(
            appId = "chrome", id = "scroll_page", label = "Scroll page", official = true,
            mutating = false, gated = false,
            steps = listOf(
                AutomationStep.OpenApp("com.android.chrome"),
                AutomationStep.VerifyScreen(listOf("Search or type URL")),
                AutomationStep.Scroll("down"),
            ),
            result = "Scrolled the page in Chrome.",
        ),
        AutomationActionDef(
            appId = "chrome", id = "fill_form", label = "Fill form", official = false,
            mutating = true, gated = true,
            steps = listOf(
                AutomationStep.OpenApp("com.android.chrome"),
                AutomationStep.VerifyScreen(listOf("Search or type URL")),
                AutomationStep.FormFill,
            ),
            result = "Filled the form in Chrome.",
        ),
        AutomationActionDef(
            appId = "chrome", id = "submit_form", label = "Submit form", official = false,
            mutating = true, gated = true,
            steps = listOf(
                AutomationStep.OpenApp("com.android.chrome"),
                AutomationStep.VerifyScreen(listOf("Search or type URL")),
                AutomationStep.SubmitForm,
            ),
            result = "Submitted the form in Chrome.",
        ),
        // Custom automations (§6): replays the user's own recorded skill.
        // Labelled Unofficial (Accessibility); handled specially by the engine.
        AutomationActionDef(
            appId = "custom", id = "skill_replay", label = "Replay saved automation", official = false,
            mutating = true, gated = true,
            steps = emptyList(),
            result = "Done — replayed \"{skillName}\".",
        ),
    )

    // ---- §2.2c official system actions (20, all Official) ----

    val SYSTEM_ACTIONS: List<SystemActionDef> = listOf(
        SystemActionDef("open_app", "Open any app"),
        SystemActionDef("open_chrome", "Open Chrome"),
        SystemActionDef("search_web_intent", "Search the web"),
        SystemActionDef("call_dialer", "Call via dialer"),
        SystemActionDef("sms_draft", "SMS draft"),
        SystemActionDef("set_alarm", "Set alarm"),
        SystemActionDef("start_timer", "Start timer"),
        SystemActionDef("torch", "Torch on/off"),
        SystemActionDef("volume", "Volume control"),
        SystemActionDef("device_info", "Device info (battery / storage / time / date)"),
        SystemActionDef("read_screen", "Read screen"),
        SystemActionDef("back", "Back"),
        SystemActionDef("home", "Home"),
        SystemActionDef("recents", "Recents"),
        SystemActionDef("notifications", "Notifications shade"),
        SystemActionDef("record_custom", "Record a custom automation"),
        SystemActionDef("list_saved", "List saved automations"),
        SystemActionDef("last_actions", "View last actions"),
        SystemActionDef("probe", "Check this app"),
        SystemActionDef("read_explain_page", "Read & explain page"),
    )

    // ---- §4.5 app defs (WhatsApp Business shares WhatsApp's actions — the
    // same wa.me draft flow, Business package first; counted ONCE in
    // BUILT_IN_ACTIONS, never double-counted) ----

    val APPS: List<AutomationAppDef> = listOf(
        AutomationAppDef(
            "whatsapp", "WhatsApp", listOf("com.whatsapp", "com.whatsapp.w4b"),
            BUILT_IN_ACTIONS.filter { it.appId == "whatsapp" },
        ),
        AutomationAppDef(
            "whatsapp_business", "WhatsApp Business", listOf("com.whatsapp.w4b"),
            BUILT_IN_ACTIONS.filter { it.appId == "whatsapp" },
        ),
        AutomationAppDef(
            "facebook", "Facebook", listOf("com.facebook.katana"),
            BUILT_IN_ACTIONS.filter { it.appId == "facebook" },
        ),
        AutomationAppDef(
            "youtube", "YouTube", listOf("com.google.android.youtube"),
            BUILT_IN_ACTIONS.filter { it.appId == "youtube" },
        ),
        AutomationAppDef(
            "instagram", "Instagram", listOf("com.instagram.android"),
            BUILT_IN_ACTIONS.filter { it.appId == "instagram" },
        ),
        AutomationAppDef(
            "tiktok", "TikTok", listOf("com.zhiliaoapp.musically"),
            BUILT_IN_ACTIONS.filter { it.appId == "tiktok" },
        ),
        AutomationAppDef(
            "messenger", "Messenger", listOf("com.facebook.orca"),
            BUILT_IN_ACTIONS.filter { it.appId == "messenger" },
        ),
        AutomationAppDef(
            "telegram", "Telegram", listOf("org.telegram.messenger"),
            BUILT_IN_ACTIONS.filter { it.appId == "telegram" },
        ),
        AutomationAppDef(
            "chrome", "Chrome", listOf("com.android.chrome"),
            BUILT_IN_ACTIONS.filter { it.appId == "chrome" },
        ),
    )

    fun findApp(appId: String): AutomationAppDef? = APPS.firstOrNull { it.id == appId }

    /**
     * F7: WhatsApp Business shares WhatsApp's entries (counted ONCE in
     * BUILT_IN_ACTIONS — no entry has appId == "whatsapp_business", so a
     * plain lookup returned null and Business actions were unreachable
     * from the engine even though the screen listed them). Falls back
     * to the `whatsapp` entries for `whatsapp_business`.
     */
    fun findAction(appId: String, actionId: String): AutomationActionDef? =
        BUILT_IN_ACTIONS.firstOrNull { it.appId == appId && it.id == actionId }
            ?: if (appId == "whatsapp_business") {
                BUILT_IN_ACTIONS.firstOrNull { it.appId == "whatsapp" && it.id == actionId }
            } else null

    /** Live launch counts (§2.8): (Official, Unofficial). Computed from the lists above. */
    fun launchCounts(): Pair<Int, Int> {
        val builtInOfficial = BUILT_IN_ACTIONS.count { it.official }
        val builtInUnofficial = BUILT_IN_ACTIONS.size - builtInOfficial
        // System actions are all Official (§2.2c).
        return (builtInOfficial + SYSTEM_ACTIONS.size) to builtInUnofficial
    }

    /** Mix summary bar text (§9.2) — computed live, never hard-coded. */
    fun mixSummary(): String {
        val (official, unofficial) = launchCounts()
        val head = if (official > unofficial) "Mostly official" else "Mixed"
        return "$head — $official Official, $unofficial Unofficial (Accessibility)"
    }

    fun labelFor(official: Boolean): String = if (official) "Official" else "Unofficial (Accessibility)"

    // ---- §4.6 banking blocklist — exactly the AwarenessMonitor keyword set (§1) ----

    val BANKING_KEYWORDS: Set<String> = setOf(
        "bank", "finance", "wallet", "pay", "easypaisa", "jazzcash",
        "sadapay", "nayapay", "keenu", "banking",
    )

    /** True when the app is banking/payment-blocked (keyword rule or the user's never-watch set). */
    fun isBankingBlocked(packageName: String, label: String, neverWatch: Set<String>): Boolean {
        if (packageName in neverWatch) return true
        val hay = (packageName + " " + label).lowercase()
        return BANKING_KEYWORDS.any { hay.contains(it) }
    }

    // ---- §10.6 payment labels — refuse a submit when the screen shows payment intent ----

    val PAYMENT_LABELS: Set<String> = setOf(
        "pay now", "place order", "confirm payment", "checkout", "complete purchase",
    )

    // ---- §10.3 URL normalisation (v8 toUrl rule) ----

    /** Full http(s):// passes through; no-space + dot → prepend https://; anything else → Google search URL. */
    fun toChromeUrl(input: String): String {
        val q = input.trim()
        return when {
            q.startsWith("http://") || q.startsWith("https://") -> q
            !q.contains(" ") && q.contains(".") -> "https://$q"
            else -> "https://www.google.com/search?q=" + java.net.URLEncoder.encode(q, "UTF-8")
        }
    }

    /** Host words for the open_site VerifyScreen step (e.g. "dawn.com" → "dawn"). */
    fun hostWords(input: String): String {
        return try {
            val host = java.net.URI(toChromeUrl(input)).host ?: input
            host.removePrefix("www.").substringBefore(".").ifBlank { input }
        } catch (e: Exception) {
            input
        }
    }

    // ---- §2.5 anti-bot line: bulk requests are declined, never run ----

    // F4: bulk patterns judge the ACTION INTENT only. The bare "all"
    // matched legitimate words ("All items 20% off"), so "all" now
    // needs a bulk object (posts / contacts / followers / …) or a
    // bulk verb ("like all", "message all"). "everyone" / "first N" /
    // "top N" / "mass" / "bulk" are intent words on their own.
    private val BULK_PATTERNS: List<Regex> = listOf(
        Regex("everyone"), Regex("everybody"), Regex("every\\s+one"),
        Regex("first\\s+\\d+"), Regex("top\\s+\\d+"), Regex("\\bmass\\b"), Regex("\\bbulk\\b"),
        Regex("all\\s+(my\\s+|the\\s+)?(posts|contacts|followers|following|videos|photos|messages|chats|groups|friends|people|accounts|subscribers|customers)"),
        Regex("(like|follow|message|send|post|subscribe)\\s+all\\b"),
    )

    /**
     * F4: true when the request asks for a bulk/looping action (like-all,
     * message everyone, …). Scanned inputs are the action INTENT only —
     * [contact] / [query] / [actionId]. The message/post body is NEVER
     * scanned: "All items 20% off" and "Hi everyone" are legitimate
     * texts to send/post, not bulk intent.
     *
     * FIX-2 Gap 2: read-only actions are exempt — a search query that
     * happens to contain a bulk word ("top 10 phones", "mass effect
     * gameplay") is an ordinary search, not a bulk like/follow/post.
     * The patterns above are action-blind, so the exemption is on the
     * action id the engine already passes. Mutating actions keep the
     * full refusal. An unknown/blank action id is NOT exempt (existing
     * callers that pass no action still get the refusal).
     */
    private val BULK_EXEMPT_ACTIONS: Set<String> = setOf(
        "search", "search_web", "search_and_play", "search_and_watch",
        "open_site", "read_page", "scroll_page",
    )

    fun isBulkRequest(contact: String, query: String, actionId: String = ""): Boolean {
        if (actionId in BULK_EXEMPT_ACTIONS) return false
        val hay = "$contact $query $actionId".lowercase()
        return BULK_PATTERNS.any { it.containsMatchIn(hay) }
    }
}
