package dev.pages.badshah222ai.data.voice.live

/**
 * The Live function tools BADSHAH AI declares to the model.
 *
 * Source: BADSHAH v8.0's own web call engine — LIVE_TOOLS in website-v4/app.html
 * (backup ZIP 2026-12-02, read-only). Names + descriptions copied verbatim;
 * only the JSON construction is new. These are BADSHAH's tools.
 *
 * Deliberately NOT included (RANI-only, per APK-PLAN §3.5 / APK-DESIGN §5):
 * end_call_upset, uninstall_self, call_contact, send_sms, set_alarm,
 * set_timer, set_reminder, open_settings, set_volume, get_time, get_battery,
 * play_music, open_camera, take_photo, open_gallery, open_browser,
 * search_chrome, search_youtube, generate_image, generate_video,
 * open_navigation, start_screen_share, set_live_enabled. If a future phase
 * adds one of those, add its declaration here AND its host handler — a tool
 * the model can call but the host cannot run is worse than no tool.
 *
 * Execution contract: the host's LiveCallbacks.onToolCall receives the name +
 * args and returns a result map. The map MUST contain a "result" string
 * (use [resultText]); the client sends it back verbatim as the
 * toolResponse response object (v8.0 shape).
 *
 * SPLIT OF RESPONSIBILITY (Team F, v9.0 — read before implementing):
 * 17 tools go to the host via LiveCallbacks.onToolCall (Team A implements
 * them). The 18th tool, [CHANGE_VOICE], is handled INSIDE
 * [NativeLiveClient] and NEVER reaches the host: the client owns the
 * session (only it can re-setup with a new voice), so it intercepts the
 * call, switches the voice, and sends the toolResponse itself. Team A
 * must NOT implement change_voice in onToolCall — if it ever arrives
 * there, that is a client bug, not a missing host handler.
 * [isClientHandled] marks the tools the client owns.
 */
object LiveTools {

    const val OPEN_APP = "open_app"
    const val OPEN_YOUTUBE = "open_youtube"
    const val OPEN_WHATSAPP = "open_whatsapp"
    const val SET_TORCH = "set_torch"
    const val VOLUME_CONTROL = "volume_control"
    const val TYPE_TEXT = "type_text"
    const val TAP_ON_SCREEN = "tap_on_screen"
    const val SCROLL_SCREEN = "scroll_screen"
    const val PRESS_BACK = "press_back"
    const val GO_HOME = "go_home"
    const val OPEN_RECENTS = "open_recents"
    const val OPEN_NOTIFICATIONS = "open_notifications"
    const val READ_SCREEN = "read_screen"
    const val AGENT_TASK = "agent_task"
    const val AGENT_RESULT = "agent_result"
    const val WHATSAPP_BY_NAME = "whatsapp_by_name"
    const val END_CALL = "end_call"

    /**
     * Team F (v9.0) — the 18th tool. Change the assistant's voice LIVE in
     * the call, on the user's explicit spoken request ONLY ("apni awaz
     * badlo", "girl voice mein bolo", "boy voice mein bolo"). Handled
     * INSIDE [NativeLiveClient] — never dispatched to the host (see the
     * file header). The model must NEVER call it unprompted, and it must
     * NEVER be used to change the voice because of a feeling.
     */
    const val CHANGE_VOICE = "change_voice"

    /** The 17 v8.0 tool names, in v8.0 declaration order. */
    val V8_NAMES: List<String> = listOf(
        OPEN_APP, OPEN_YOUTUBE, OPEN_WHATSAPP, SET_TORCH, VOLUME_CONTROL,
        TYPE_TEXT, TAP_ON_SCREEN, SCROLL_SCREEN, PRESS_BACK, GO_HOME,
        OPEN_RECENTS, OPEN_NOTIFICATIONS, READ_SCREEN, AGENT_TASK, AGENT_RESULT,
        WHATSAPP_BY_NAME, END_CALL,
    )

    /** All 18 tool names: the 17 v8.0 tools + change_voice (Team F, v9.0). */
    val NAMES: List<String> = V8_NAMES + CHANGE_VOICE

    fun isKnown(name: String): Boolean = name in NAMES
    fun isEndCall(name: String): Boolean = name == END_CALL

    /** True when the client handles the tool itself (never sent to the host). */
    fun isClientHandled(name: String): Boolean = name == CHANGE_VOICE
    fun isChangeVoice(name: String): Boolean = name == CHANGE_VOICE

    /** Standard tool result: {"result": "<text>"}. */
    fun resultText(text: String): Map<String, Any?> = LiveJson.obj("result" to text)

    fun resultOk(): Map<String, Any?> = resultText("ok")

    fun resultFail(reason: String): Map<String, Any?> = resultText("Error: $reason")

    // ---- declarations (v8.0 verbatim, plus change_voice — Team F, v9.0) ----

    private fun strProp(description: String): Map<String, Any?> =
        LiveJson.obj("type" to "STRING", "description" to description)

    private fun boolProp(description: String): Map<String, Any?> =
        LiveJson.obj("type" to "BOOLEAN", "description" to description)

    private fun decl(
        name: String,
        description: String,
        properties: Map<String, Any?>,
        required: List<String>,
    ): Map<String, Any?> = LiveJson.obj(
        "name" to name,
        "description" to description,
        "parameters" to LiveJson.obj(
            "type" to "OBJECT",
            "properties" to properties,
            "required" to required,
        ),
    )

    /** The `tools` array for the setup frame: [{functionDeclarations: [...]}]. */
    fun declarations(): List<Map<String, Any?>> {
        val list = listOf(
            decl(
                OPEN_APP,
                "Open ANY app installed on the user Android phone by its name (works only inside the BADSHAH Android app).",
                LiveJson.obj("app" to strProp("App name exactly as the user says it, e.g. WhatsApp, YouTube, Camera, PUBG, JazzCash, any installed app")),
                listOf("app"),
            ),
            decl(
                OPEN_YOUTUBE,
                "Search and open a video/topic on YouTube.",
                LiveJson.obj("query" to strProp("What to search on YouTube")),
                listOf("query"),
            ),
            decl(
                OPEN_WHATSAPP,
                "Open a WhatsApp chat with the given number and a message typed, ready for the user to press send.",
                LiveJson.obj(
                    "number" to strProp("Phone number with country code"),
                    "message" to strProp("Message text"),
                ),
                listOf("number", "message"),
            ),
            decl(
                SET_TORCH,
                "Turn the phone flashlight (torch) on or off (Android app v7+).",
                LiveJson.obj("on" to boolProp("true = torch on, false = torch off")),
                listOf("on"),
            ),
            decl(
                VOLUME_CONTROL,
                "Raise or lower the phone media volume (Android app v7+).",
                LiveJson.obj(
                    "direction" to LiveJson.obj(
                        "type" to "STRING",
                        "enum" to listOf("up", "down"),
                        "description" to "up or down",
                    ),
                ),
                listOf("direction"),
            ),
            decl(
                TYPE_TEXT,
                "Type text into the focused input field of another app (Android app only; needs Accessibility Control ON by the user). Use when the user asks to type or write something inside another app.",
                LiveJson.obj("text" to strProp("The text to type")),
                listOf("text"),
            ),
            decl(
                TAP_ON_SCREEN,
                "Tap a button or element by its visible text on the phone screen (Android app only; needs Accessibility Control ON).",
                LiveJson.obj("text" to strProp("Visible text of the element to tap")),
                listOf("text"),
            ),
            decl(
                SCROLL_SCREEN,
                "Scroll the current app screen down or up (Android app only; needs Accessibility Control ON).",
                LiveJson.obj(
                    "direction" to LiveJson.obj(
                        "type" to "STRING",
                        "enum" to listOf("down", "up"),
                        "description" to "down or up",
                    ),
                ),
                listOf("direction"),
            ),
            decl(
                PRESS_BACK,
                "Press the Android Back button (Android app only; needs Accessibility Control ON).",
                LiveJson.obj(),
                emptyList(),
            ),
            decl(
                GO_HOME,
                "Go to the Android home screen (Android app only; needs Accessibility Control ON).",
                LiveJson.obj(),
                emptyList(),
            ),
            decl(
                OPEN_RECENTS,
                "Open the Android Recents / recent-apps screen (Android app only; needs Accessibility Control ON). Use when the user asks to see or switch to recent apps.",
                LiveJson.obj(),
                emptyList(),
            ),
            decl(
                OPEN_NOTIFICATIONS,
                "Pull down the Android notifications shade (Android app only; needs Accessibility Control ON). Use when the user asks to see their notifications.",
                LiveJson.obj(),
                emptyList(),
            ),
            decl(
                READ_SCREEN,
                "Read the visible text on the current phone screen so you can answer questions about what is on it (Android app only; needs Accessibility Control ON).",
                LiveJson.obj(),
                emptyList(),
            ),
            decl(
                AGENT_TASK,
                "Give a task to the user cloud Agent Computer: web searching, research, opening websites, reading pages, any computer work. Use during the call when the user asks you to search the web, find information, research a topic or do computer work. The computer takes 1-3 minutes; afterwards use agent_result to report what it found.",
                LiveJson.obj("task" to strProp("The work to do, in the user own words, e.g. \"Search: best budget phones in Pakistan 2026\" or \"Open dawn.com and read the top headlines\"")),
                listOf("task"),
            ),
            decl(
                AGENT_RESULT,
                "Check the latest Agent Computer task and report its result to the user. Use when the user asks what the computer found, or whether the work is done.",
                LiveJson.obj(),
                emptyList(),
            ),
            decl(
                WHATSAPP_BY_NAME,
                "Open a WhatsApp chat with a SAVED CONTACT BY NAME and the message typed, ready for the user to press send. Finds the number from the phone contacts. Use when the user gives a person name instead of a number, e.g. \"Ahmed ko WhatsApp par ye bhejo\".",
                LiveJson.obj(
                    "contact" to strProp("Contact name exactly as the user says it"),
                    "message" to strProp("The message to type"),
                ),
                listOf("contact", "message"),
            ),
            decl(
                END_CALL,
                "End this voice call immediately. Use right away when the user asks to end, cut, hang up or stop the call, e.g. \"bas ab call kaat do\", \"call band karo\", \"end the call\", \"hang up\", \"bas khatam karo\". Say a short goodbye and use this tool — do not ask for confirmation.",
                LiveJson.obj(),
                emptyList(),
            ),
            decl(
                CHANGE_VOICE,
                "Change YOUR OWN speaking voice live in this call. Call this tool ONLY when the user EXPLICITLY asks you to change your voice in this call — e.g. \"apni awaz badlo\", \"girl voice mein bolo\", \"boy voice mein bolo\", \"change your voice\", \"speak in a female voice\", \"speak in a male voice\", or names a voice. NEVER call it on your own, never because of a feeling or mood, never randomly, never to surprise the user. After this tool runs, your voice switches and you speak next in the NEW voice — say one short line so the user can hear it. If the user only wants a different TONE or feeling (happy, calm, sad), do NOT use this tool — change your tone in words instead; the voice stays the same.",
                LiveJson.obj(
                    "voice_name" to strProp("Exact voice name to switch to, e.g. Aoede, Kore, Charon, Puck. Optional — use it when the user names a voice. Must be one of the 30 Gemini Live prebuilt voices."),
                    "gender" to LiveJson.obj(
                        "type" to "STRING",
                        "enum" to listOf("female", "male"),
                        "description" to "Use when the user asks for a girl voice (female) or a boy voice (male) without naming one.",
                    ),
                ),
                emptyList(),
            ),
        )
        return listOf(LiveJson.obj("functionDeclarations" to list))
    }
}
