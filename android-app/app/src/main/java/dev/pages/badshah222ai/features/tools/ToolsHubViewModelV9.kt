package dev.pages.badshah222ai.features.tools

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A5 — Tools Hub catalogue. APK-DESIGN §3 A5.
 * Tools are the 100+ features list
 * (~/workspace/badshah-interface-redesign/BADSHAH-AI-100-FEATURES.md):
 * only 🟢 ready and 🟡 in-progress features are listed — 🔴 moonshots are
 * excluded by Boss order. Each tool names the v9.0 screen that owns it
 * (route) where one exists; tools whose screen is built by another team
 * or in a later phase say so honestly in their detail sheet instead of
 * pretending to work. "Most used" is the on-device tap count (this phone
 * only, never synced).
 *
 * COUNT (Automation System, 2026-12-03 — v9.0.1):
 * 46 tool entries (35 ready, 11 not-ready). Automation is the 45th and
 * Browser the 46th — REAL tool entries (V9Tool( in the list below).
 * The old "44" count was off by one because a naive grep for `V9Tool(`
 * also matched the `data class V9Tool` declaration; this 46 counts 46
 * V9Tool( entries in the list.
 */
data class V9Tool(
    val id: String,
    val name: String,
    val use: String,
    val category: String,
    val ready: Boolean, // 🟢 ready in v9.0
    val route: String?, // v9.0 screen route, null = no screen yet
    val detail: String,
)

class ToolsHubViewModelV9 : ViewModel() {
    val query = MutableStateFlow("")
    val category = MutableStateFlow("All")
    val opened = MutableStateFlow<V9Tool?>(null)
    val mostUsedIds = MutableStateFlow<List<String>>(listOf("image", "video", "website", "chat", "call"))

    val categories = listOf(
        "All", "Voice & Call", "Phone Control", "Vision", "Memory",
        "Create", "Talk For Me", "Money", "Study", "Safety", "Travel",
    )

    val tools = listOf(
        V9Tool("chat", "AI Chat", "Ask anything, get instant answers", "Voice & Call", true, dev.pages.badshah222ai.features.v9.V9Routes.A1_CHAT, "Direct AI chat with BADSHAH AI — the app home. Memory and proactive items lead the greeting."),
        V9Tool("call", "Voice Call", "Talk to BADSHAH in a real voice", "Voice & Call", true, dev.pages.badshah222ai.features.v9.V9Routes.A2_CALL, "Live voice call with orb, waveform and live transcript. Runs on the native Gemini Live client (gemini-3.8-live only)."),
        V9Tool("voice-print", "Boss Voice-Print Lock", "Only your voice unlocks the assistant", "Voice & Call", false, null, "Voice-print enrolment lives in Settings → Voice & Avatar (Team E, A14). Voice-prints never leave the phone. This is a convenience lock, not biometric-grade."),
        V9Tool("translate-call", "Live Call Translator", "English to Urdu and back, in your voice", "Voice & Call", false, null, "Live translation during calls. Arrives with the native Live client work — no screen yet."),
        V9Tool("mood-reply", "Mood-Aware Replies", "Soft tone when you are upset, fun when you are happy", "Voice & Call", true, dev.pages.badshah222ai.features.v9.V9Routes.A1_CHAT, "The chat brain reads your mood from your words and answers in matching tone."),
        V9Tool("trilingual", "Three Languages At Once", "Urdu + Pashto + English in one sentence", "Voice & Call", true, dev.pages.badshah222ai.features.v9.V9Routes.A1_CHAT, "Speak the way you speak — the assistant follows all three languages mixed together."),
        V9Tool("type-anywhere", "Type In Any App", "WhatsApp, Facebook, SMS — it types and sends for you", "Phone Control", false, null, "Now in Automation — open Tools Hub → Automation. Needs the Accessibility service (screen reading). The permission note lives in Settings → Default Assistant (Team E, A21)."),
        V9Tool("automation", "Automation", "WhatsApp, Facebook, YouTube and more — done for you", "Phone Control", true, dev.pages.badshah222ai.features.v9.V9Routes.AUTOMATION, "Automate tasks in any app on this phone: ready-made automations for WhatsApp, Facebook, YouTube, Instagram, TikTok and Messenger, custom automations you record once yourself, and business tasks like messaging customers and posting offers. Needs the Accessibility service (turn it on in Settings → Default Assistant). Every send, post, like, follow and subscribe asks you to tap Confirm first — nothing is ever sent silently. Mostly official — every automation is labelled Official or Unofficial (Accessibility)."),
        V9Tool("browser", "Browser", "Search the web and open any site in Chrome", "Phone Control", true, dev.pages.badshah222ai.features.v9.V9Routes.BROWSER, "Your browser: search the web and open any site in your own Chrome, read the page and have it explained, and keep recent sites and bookmarks. Pages open in Chrome on your phone — this screen manages browsing; it does not render pages itself. Needs the Accessibility service for reading and driving Chrome."),
        V9Tool("screen-work", "Work From The Screen", "Reads the screen and presses buttons like a person", "Phone Control", true, dev.pages.badshah222ai.features.v9.V9Routes.A12_WATCH, "Screen Watch — permission-scoped only, with the system consent dialog every session. See A12."),
        V9Tool("self-heal", "Phone Cleanup", "Junk, cache and battery-hungry apps — cleaned", "Phone Control", false, null, "Proactive cleanup is part of the ProactiveEngine (Team C). Battery Saver itself cannot be turned on by a normal app — the action only suggests opening Settings."),
        V9Tool("scam-alert", "Scam Alert", "Fake call, fake link or fraud message — stopped before you speak", "Phone Control", false, null, "Scam checks arrive with the proactive engine (Team C)."),
        V9Tool("emergency", "Emergency Mode", "Sends location to family and dials the hospital number", "Phone Control", false, null, "Emergency actions always need your confirmation first. Screen lives in a later phase."),
        V9Tool("see-world", "See The World", "Point the camera — it tells you what it sees", "Vision", true, dev.pages.badshah222ai.features.v9.V9Routes.A12_WATCH, "Awareness camera: front sees you (mood + boss check), rear sees the world (signs, shops, landmarks). Default OFF."),
        V9Tool("read-paper", "Read Paper & Board", "Photo a page — it reads and explains it", "Vision", true, dev.pages.badshah222ai.features.v9.V9Routes.A3_IMAGE, "Send a photo in chat or generate from it — Gemini Vision reads the page and explains it step by step."),
        V9Tool("guide-me", "Guide Me By Sight", "Camera watches the road and says turn right, shop in 100m", "Vision", true, dev.pages.badshah222ai.features.v9.V9Routes.A12_WATCH, "Landmark guidance from camera vision. Honest limit: no live turn-by-turn GPS — turn-by-turn opens Google Maps."),
        V9Tool("photo-memory", "Visual Memories", "Remembers what the camera saw — with the photo", "Vision", true, dev.pages.badshah222ai.features.v9.V9Routes.A9_MEMORY, "Visual notes are TEXT descriptions only, never the image itself. Cap 20 on-device. See A9 Memory."),
        V9Tool("memory", "Memory — Personal Brain", "People, promises, visual memories, mood history", "Memory", true, dev.pages.badshah222ai.features.v9.V9Routes.A9_MEMORY, "Inspect, approve and delete everything the assistant remembers. Low-confidence facts wait in a pending queue, never auto-sync."),
        V9Tool("people", "People Records", "Every person: name, number, first meeting, likes, dues", "Memory", true, dev.pages.badshah222ai.features.v9.V9Routes.A10_CONTACTS, "Contacts stay on this phone — they never leave it. See A10."),
        V9Tool("promises", "Promise Reminders", "Reminds you on time, checks when it is done", "Memory", true, dev.pages.badshah222ai.features.v9.V9Routes.A9_MEMORY, "Promises are memory cards with a due time. The proactive engine reminds you within an hour of the due time."),
        V9Tool("mood-history", "Mood History", "How you felt each day — and what spoiled the mood", "Memory", true, dev.pages.badshah222ai.features.v9.V9Routes.A9_MEMORY, "Mood is recorded from calls and chats, shown on the Memory timeline."),
        V9Tool("briefing", "Morning Briefing", "Today, weather, money, work, one good thought", "Memory", true, dev.pages.badshah222ai.features.v9.V9Routes.A11_BRIEFING, "Your morning briefing on wake. See A11."),
        V9Tool("image", "Make An Image", "Say it — poster, thumbnail, logo, photo", "Create", true, dev.pages.badshah222ai.features.v9.V9Routes.A3_IMAGE, "Prompt to image with style chips, download, share, variations and wallpaper. See A3."),
        V9Tool("artist", "Artist", "Perfect, realistic images — photoreal detail", "Create", true, dev.pages.badshah222ai.features.v9.V9Routes.ARTIST, "Perfect + realistic image creator (Boss definition 2026-12-03 15:50 PKT). Type a plain prompt, Artist enhances it into a photorealistic prompt — shown and editable before generating — pick a style (Realistic / Photorealistic / Portrait / Landscape / Product) and generate via the same FtFusion → Pollinations chain as Make An Image. Download, share, generate again or set as wallpaper. A SEPARATE tool from A3 — A3 is the general image generator, Artist is the realism specialist."),
        V9Tool("video", "Make A Video", "Shop ad or short — video with voice and music", "Create", true, dev.pages.badshah222ai.features.v9.V9Routes.A4_VIDEO, "Prompt to short video via the Worker /api/video (NovAI CogVideoX / Agnes). See A4."),
        V9Tool("website", "Make A Website", "Say it — a full website, live", "Create", true, dev.pages.badshah222ai.features.v9.V9Routes.A6_WEBSITE, "Prompt to website code with live preview card. See A6."),
        V9Tool("thumbnail", "Thumbnail That Gets Clicks", "YouTube thumbnail — 3 words, bold colours, your photo", "Create", true, dev.pages.badshah222ai.features.v9.V9Routes.A3_IMAGE, "Use Image Generation with the Thumbnail style — built for click-stopping thumbnails."),
        V9Tool("package", "Full Package In One Click", "Video + thumbnail + title + description + hashtags", "Create", false, null, "One order, everything together. Arrives in a later phase — the video, image and website screens are not wired together yet."),
        V9Tool("whatsapp-reply", "WhatsApp Replies For You", "Drafts replies to friends — sends only with your yes", "Talk For Me", false, null, "Drafts are written in chat today. Sending needs your confirmation every time, and the WhatsApp agent only messages its creator."),
        V9Tool("email", "Read & Answer Email", "Cleans the inbox, answers the important mail", "Talk For Me", false, null, "Email is decided panel-only (Cloudflare Email is blocked). No in-app email screen in v9.0."),
        V9Tool("chat-summary", "Chat & Call Summary", "A long chat or call in 3 lines", "Talk For Me", true, dev.pages.badshah222ai.features.v9.V9Routes.A8_HISTORY, "Every call ends with a structured summary — what was talked about, what was promised, next step. See A8."),
        V9Tool("call-notes", "Notes From Call Recordings", "Call ends — notes ready: who promised what", "Talk For Me", true, dev.pages.badshah222ai.features.v9.V9Routes.A8_HISTORY, "Notes live on each call in Call History. See A8."),
        V9Tool("expenses", "Expense Log", "Every expense written down, month-end report", "Money", false, null, "Expense tracking arrives in a later phase — no screen yet."),
        V9Tool("price-guide", "Price Guide", "What to charge for a website — market rate", "Money", true, dev.pages.badshah222ai.features.v9.V9Routes.A1_CHAT, "Ask in chat: \"What should I charge for a website?\" — the assistant checks the market rate and answers."),
        V9Tool("invoice", "Make An Invoice", "Professional invoice — name, work, money — as PDF", "Money", false, null, "Invoice generation arrives in a later phase — no screen yet."),
        V9Tool("teacher", "Teacher Who Never Tires", "Maths, English, Physics — step by step", "Study", true, dev.pages.badshah222ai.features.v9.V9Routes.A1_CHAT, "Ask any study question in chat — step-by-step explanations, in your language."),
        V9Tool("past-papers", "Past Paper Practice", "Guess papers from old papers, then a test", "Study", true, dev.pages.badshah222ai.features.v9.V9Routes.A1_CHAT, "Ask in chat for past-paper practice and a test on any topic."),
        V9Tool("notes-maker", "Notes From A Photo", "Photo the book — clean notes, key points out", "Study", true, dev.pages.badshah222ai.features.v9.V9Routes.A3_IMAGE, "Send a photo of the book page — Vision reads it and makes clean notes."),
        V9Tool("exam-plan", "Exam Plan", "Days left, what to study — a plan for each day", "Study", true, dev.pages.badshah222ai.features.v9.V9Routes.A11_BRIEFING, "Your daily briefing carries today's study plan. See A11."),
        V9Tool("medicine", "Medicine Reminders", "Reminds at medicine time, warns before it runs out", "Safety", true, dev.pages.badshah222ai.features.v9.V9Routes.A9_MEMORY, "Save a medicine reminder as a memory with a due time — the proactive engine reminds you."),
        V9Tool("family", "Family Care", "Parents' health, medicine, birthdays — all remembered", "Safety", true, dev.pages.badshah222ai.features.v9.V9Routes.A10_CONTACTS, "Family members are people records with birthdays and notes. See A10."),
        V9Tool("prayer", "Prayer & Fast Reminders", "Prayer time, fast, Friday — reminded before", "Safety", true, dev.pages.badshah222ai.features.v9.V9Routes.A11_BRIEFING, "Prayer times appear in the Daily Briefing. See A11."),
        V9Tool("pakistan-guide", "Pakistan Guide", "Any city — route, bus, hotel, food", "Travel", true, dev.pages.badshah222ai.features.v9.V9Routes.A1_CHAT, "Ask in chat about any Pakistani city — routes, buses, hotels and food."),
        V9Tool("weather", "Weather Warning First", "Rain, heat — told before, so you know what to wear", "Travel", true, dev.pages.badshah222ai.features.v9.V9Routes.A11_BRIEFING, "Live weather from Open-Meteo in the Daily Briefing. See A11."),
        V9Tool("market-price", "Market Prices", "Vegetables, petrol, dollar — today's price at once", "Travel", true, dev.pages.badshah222ai.features.v9.V9Routes.A1_CHAT, "Ask in chat for today's price of vegetables, petrol or the dollar."),
        V9Tool("news", "News That Matters To You", "Only the news that is your work — AI, money, Pakistan, cricket", "Travel", true, dev.pages.badshah222ai.features.v9.V9Routes.A7_FEED, "The Feed carries updates that matter to you. See A7."),
    )

    fun filtered(): List<V9Tool> {
        val q = query.value.trim()
        return tools.filter { t ->
            (category.value == "All" || t.category == category.value) &&
                (q.isBlank() || t.name.contains(q, ignoreCase = true) || t.use.contains(q, ignoreCase = true))
        }
    }

    fun mostUsed(): List<V9Tool> = mostUsedIds.value.mapNotNull { id -> tools.firstOrNull { it.id == id } }

    fun open(tool: V9Tool) { opened.value = tool }
    fun close() { opened.value = null }

    /** Records a tap so "Most used" reflects real use (this phone only). */
    fun recordUse(tool: V9Tool) {
        val ids = (listOf(tool.id) + mostUsedIds.value).distinct().take(5)
        mostUsedIds.value = ids
    }
}
