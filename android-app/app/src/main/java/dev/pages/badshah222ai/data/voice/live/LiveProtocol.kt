package dev.pages.badshah222ai.data.voice.live

import java.net.URLEncoder
import java.util.Base64
import kotlin.math.sqrt

/**
 * Pure wire-protocol layer for the native Gemini Live client.
 *
 * No Android imports here on purpose: everything in this file is unit-testable
 * on a plain JVM (CI `testDebugUnitTest`). The transport ([LiveSocket]) and
 * the audio ([LiveAudio]) live in their own files; [NativeLiveClient] wires
 * them together.
 *
 * Protocol facts, grounded in three sources that all agree:
 *  - Google's Live API reference (ai.google.dev/api/live + the
 *    BidiGenerateContent client/server message reference): endpoint
 *    `wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent`,
 *    oneof client messages {setup, clientContent, realtimeInput, toolResponse},
 *    server messages {setupComplete, serverContent, toolCall,
 *    toolCallCancellation, sessionResumptionUpdate, goAway, usageMetadata}.
 *  - BADSHAH v8.0's own web call engine (website-v4/app.html, backup ZIP
 *    2026-12-02, read-only): same endpoint, camelCase setup, VAD
 *    START_SENSITIVITY_HIGH / END_SENSITIVITY_HIGH, prefixPaddingMs 500,
 *    silenceDurationMs 1100, toolResponse shape
 *    `{toolResponse:{functionResponses:[{id,name,response:{result}}]}}`.
 *  - The v8.0 native [dev.pages.badshah222ai.data.voice.LiveSession] (kept
 *    as-is; v9.0 does NOT rewrite it): same endpoint + setup shape, mic
 *    16 kHz PCM16 up, 24 kHz PCM16 down, session resumption + goAway.
 *
 * Boss orders baked in: model is `gemini-3.8-live` ONLY (one request, no
 * ladder, no other model — plain 3.8-live takes NO thinkingConfig, it
 * rejects it). Default voice Charon (BADSHAH's own voice set —
 * VoiceCatalog, 30 Google-verified prebuilt voices).
 */
object LiveProtocol {

    const val MODEL = "gemini-3.8-live"
    const val API_VERSION = "v1beta"
    const val INPUT_SAMPLE_RATE = 16000
    const val OUTPUT_SAMPLE_RATE = 24000
    const val INPUT_MIME_TYPE = "audio/pcm;rate=16000"
    const val OUTPUT_MIME_TYPE = "audio/pcm;rate=24000"

    /** Max setup attempts before the failure is terminal (bad key / model). */
    const val MAX_SETUP_ATTEMPTS = 3
    /** Setup handshake watchdog (matches v8.0 LiveSession: 12 s). */
    const val SETUP_TIMEOUT_MS = 12_000L
    /** Server silence before the client forces a reconnect. */
    const val LIVENESS_SILENCE_MS = 30_000L
    /** Mic audio buffered while no session is ready yet (replayed on setup). */
    const val PRE_SETUP_BUFFER_MAX_BYTES = 64_000 // ~2 s of 16 kHz PCM16

    fun endpointUrl(apiKey: String): String =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.$API_VERSION" +
            ".GenerativeService.BidiGenerateContent?key=" + URLEncoder.encode(apiKey, "UTF-8")

    // ---- client -> server ----

    /**
     * The setup frame. The v8.0-proven camelCase shape (BADSHAH's app.html +
     * LiveSession level-0 attempt): responseModalities AUDIO, prebuilt voice,
     * system instruction, the 17 v8.0 tools, sliding-window compression,
     * server VAD (listen-first: HIGH sensitivities, 500 ms prefix padding,
     * 1100 ms silence), input/output transcription. NO languageCode
     * (native-audio models choose the language themselves), NO thinkingConfig
     * (plain gemini-3.8-live rejects it).
     *
     * @param initialHistory Team F (v9.0 voice switch): true ONLY on a
     *   voice-switch re-setup. Sets `historyConfig.initialHistoryInClientContent`,
     *   so the server waits after setupComplete and treats the following
     *   clientContent turns as restored conversation history WITHOUT
     *   triggering a model call, until a turn with turnComplete=true
     *   arrives (Live API reference, HistoryConfig). Default false — the
     *   normal first setup is unchanged (the auto-greet relies on it).
     */
    fun buildSetup(
        voiceName: String,
        systemInstruction: String,
        resumeHandle: String?,
        initialHistory: Boolean = false,
    ): String {
        val setup = linkedMapOf<String, Any?>(
            "model" to "models/$MODEL",
            "generationConfig" to LiveJson.obj(
                "responseModalities" to listOf("AUDIO"),
                "speechConfig" to LiveJson.obj(
                    "voiceConfig" to LiveJson.obj(
                        "prebuiltVoiceConfig" to LiveJson.obj("voiceName" to voiceName),
                    ),
                ),
            ),
            "systemInstruction" to LiveJson.obj(
                "parts" to listOf(LiveJson.obj("text" to systemInstruction)),
            ),
            "tools" to LiveTools.declarations(),
            "contextWindowCompression" to LiveJson.obj("slidingWindow" to LiveJson.obj()),
            "realtimeInputConfig" to LiveJson.obj(
                "automaticActivityDetection" to LiveJson.obj(
                    "disabled" to false,
                    "startOfSpeechSensitivity" to "START_SENSITIVITY_HIGH",
                    "endOfSpeechSensitivity" to "END_SENSITIVITY_HIGH",
                    "prefixPaddingMs" to 500L,
                    "silenceDurationMs" to 1100L,
                ),
            ),
            "inputAudioTranscription" to LiveJson.obj(),
            "outputAudioTranscription" to LiveJson.obj(),
        )
        if (initialHistory) {
            setup["historyConfig"] = LiveJson.obj("initialHistoryInClientContent" to true)
        }
        if (!resumeHandle.isNullOrEmpty()) {
            setup["sessionResumption"] = LiveJson.obj("handle" to resumeHandle)
        }
        return LiveJson.stringify(LiveJson.obj("setup" to setup))
    }

    /** Greeting the model speaks first on a fresh call (v8.0 behaviour). */
    fun buildGreet(): String = buildTextInput(
        "(The call just connected. Greet me warmly right now, speak first, and ask how you can help.)",
    )

    /**
     * One mic chunk: 16 kHz mono PCM16, base64.
     * @throws IllegalArgumentException on empty or odd-length PCM.
     */
    fun buildAudioInput(pcm16: ByteArray): String {
        require(Pcm.isValidPcm16(pcm16)) { "pcm16 must be non-empty with an even byte count" }
        // Standard base64 with padding, NO_WRAP equivalent — the exact shape
        // the v8.0 native client sent (android.util.Base64 NO_WRAP).
        val data = Base64.getEncoder().encodeToString(pcm16)
        return LiveJson.stringify(
            LiveJson.obj(
                "realtimeInput" to LiveJson.obj(
                    "audio" to LiveJson.obj(
                        "mimeType" to INPUT_MIME_TYPE,
                        "data" to data,
                    ),
                ),
            ),
        )
    }

    /**
     * One camera / screen-share frame (JPEG, base64) into the Live session.
     * Future hook for Awareness (§5.1) / Screen Watch (§5.2) — the client
     * sends audio-only by default; video frames are only ever sent when the
     * user turns Awareness / Screen Watch ON. Shape per the Live API docs
     * (realtimeInput.video); needs a live check with real frames before the
     * Awareness team relies on it (see DEV-LOG open items).
     */
    fun buildVideoInput(base64Jpeg: String): String =
        LiveJson.stringify(
            LiveJson.obj(
                "realtimeInput" to LiveJson.obj(
                    "video" to LiveJson.obj(
                        "mimeType" to "image/jpeg",
                        "data" to base64Jpeg,
                    ),
                ),
            ),
        )

    /** A text turn from the user (also used for the greeting). */
    fun buildTextInput(text: String): String =
        buildClientContentTurns(listOf("user" to text), turnComplete = true)

    /**
     * General clientContent builder (Team F, v9.0). Turns are
     * ("user"|"model", text) pairs. `turnComplete = true` starts
     * generation; `false` appends to history and waits for more
     * (Live API reference, BidiGenerateContentClientContent).
     * [buildTextInput] is this builder with one user turn, turnComplete.
     */
    fun buildClientContentTurns(turns: List<Pair<String, String>>, turnComplete: Boolean): String =
        LiveJson.stringify(
            LiveJson.obj(
                "clientContent" to LiveJson.obj(
                    "turns" to turns.map { (role, text) ->
                        LiveJson.obj(
                            "role" to role,
                            "parts" to listOf(LiveJson.obj("text" to text)),
                        )
                    },
                    "turnComplete" to turnComplete,
                ),
            ),
        )

    /**
     * Team F (v9.0): a context note appended to the live session WITHOUT
     * triggering a model reply — a user-role clientContent turn with
     * turnComplete=false. Used for feeling updates ("from now on, speak
     * with a calm feeling…"): the note sits in history and shapes the
     * NEXT reply instead of interrupting the call with an unprompted turn.
     * Needs a live check (see DEV-LOG-VOICES-FEELINGS.md open items).
     */
    fun buildContextNote(text: String): String =
        buildClientContentTurns(listOf("user" to text), turnComplete = false)

    /**
     * Team F (v9.0): conversation-history restore after a voice-switch
     * re-setup (used together with `buildSetup(..., initialHistory=true)`).
     * The turns are the completed turns of the call so far, oldest first;
     * turnComplete=false so restoring history does not trigger a model
     * call — the caller follows with a turnComplete=true turn (the
     * voice-change announcement) that starts generation in the new voice.
     */
    fun buildHistoryRestore(turns: List<Pair<String, String>>): String =
        buildClientContentTurns(turns, turnComplete = false)

    /**
     * Manual interruption: flush local playback AND tell the server the
     * current audio stream is over (audioStreamEnd finalises the turn under
     * automatic VAD — Live API reference). The server ALSO interrupts us on
     * its own when the user barges in (serverContent.interrupted).
     */
    fun buildInterrupt(): String =
        LiveJson.stringify(
            LiveJson.obj("realtimeInput" to LiveJson.obj("audioStreamEnd" to true)),
        )

    /**
     * Reply to one server tool call. Shape is v8.0-exact:
     * `{toolResponse:{functionResponses:[{id,name,response:{...}}]}}`.
     * The `response` object is the map the host's onToolCall returned — it
     * must contain a "result" string (see [LiveTools.resultText]).
     */
    fun buildToolResponse(id: String, name: String, result: Map<String, Any?>): String =
        LiveJson.stringify(
            LiveJson.obj(
                "toolResponse" to LiveJson.obj(
                    "functionResponses" to listOf(
                        LiveJson.obj("id" to id, "name" to name, "response" to result),
                    ),
                ),
            ),
        )

    // ---- server -> client ----

    data class FunctionCall(val id: String, val name: String, val args: Map<String, Any?>)

    /**
     * One parsed server message. [ServerContent.audioPcm] is the decoded
     * 24 kHz PCM16 chunk, or null when the message carried no audio.
     */
    sealed interface ServerEvent {
        data object SetupComplete : ServerEvent
        data class SessionResumption(val resumable: Boolean, val newHandle: String?) : ServerEvent
        data class GoAway(val timeLeftMs: Long?) : ServerEvent
        data class ToolCall(val calls: List<FunctionCall>) : ServerEvent
        data class ToolCallCancel(val ids: List<String>) : ServerEvent
        data class ServerContent(
            val inputText: String?,
            val outputText: String?,
            val audioPcm: ByteArray?,
            val interrupted: Boolean,
            val turnComplete: Boolean,
        ) : ServerEvent

        data class Error(val message: String) : ServerEvent
        data object Unknown : ServerEvent
    }

    /**
     * Parse one server text frame. Never throws: malformed or unrecognised
     * frames become [ServerEvent.Unknown] — a bad frame must never kill a call.
     */
    fun parseServerMessage(text: String): ServerEvent {
        val root = try {
            LiveJson.asMap(LiveJson.parse(text)) ?: return ServerEvent.Unknown
        } catch (e: Exception) {
            return ServerEvent.Unknown
        }
        LiveJson.asMap(root["error"])?.let { err ->
            val msg = LiveJson.asString(err["message"])?.takeIf { it.isNotEmpty() }
                ?: "Live error ${LiveJson.asLong(err["code"]) ?: ""}".trim()
            return ServerEvent.Error(msg)
        }
        if (root.containsKey("setupComplete")) return ServerEvent.SetupComplete
        LiveJson.asMap(root["sessionResumptionUpdate"])?.let { u ->
            val resumable = LiveJson.asBoolean(u["resumable"]) ?: false
            val handle = LiveJson.asString(u["newHandle"])?.takeIf { it.isNotEmpty() }
            return ServerEvent.SessionResumption(resumable, handle)
        }
        LiveJson.asMap(root["goAway"])?.let { g ->
            val raw = LiveJson.asString(g["timeLeft"])
            return ServerEvent.GoAway(raw?.let { parseDurationToMs(it) })
        }
        LiveJson.asMap(root["toolCall"])?.let { tc ->
            val calls = LiveJson.asList(tc["functionCalls"]).orEmpty().mapNotNull { raw ->
                val fc = LiveJson.asMap(raw) ?: return@mapNotNull null
                val name = LiveJson.asString(fc["name"]) ?: return@mapNotNull null
                val id = LiveJson.asString(fc["id"]) ?: ""
                val args = LiveJson.asMap(fc["args"]).orEmpty()
                FunctionCall(id, name, args)
            }
            return ServerEvent.ToolCall(calls)
        }
        LiveJson.asMap(root["toolCallCancellation"])?.let { tc ->
            val ids = LiveJson.asList(tc["ids"]).orEmpty().mapNotNull { LiveJson.asString(it) }
            return ServerEvent.ToolCallCancel(ids)
        }
        LiveJson.asMap(root["serverContent"])?.let { sc ->
            var inputText: String? = null
            var outputText: String? = null
            var audioPcm: ByteArray? = null
            LiveJson.asMap(sc["inputTranscription"])?.let {
                LiveJson.asString(it["text"])?.takeIf { t -> t.isNotEmpty() }?.let { t -> inputText = t }
            }
            LiveJson.asMap(sc["outputTranscription"])?.let {
                LiveJson.asString(it["text"])?.takeIf { t -> t.isNotEmpty() }?.let { t -> outputText = t }
            }
            LiveJson.asMap(sc["modelTurn"])?.let { turn ->
                LiveJson.asList(turn["parts"]).orEmpty().forEach { part ->
                    val data = LiveJson.asMap(part)
                        ?.let { LiveJson.asMap(it["inlineData"]) }
                        ?.let { LiveJson.asString(it["data"]) }
                    if (!data.isNullOrEmpty()) {
                        val bytes = runCatching { Base64.getDecoder().decode(data) }.getOrNull()
                        if (bytes != null && bytes.isNotEmpty()) {
                            audioPcm = if (audioPcm == null) bytes else audioPcm!! + bytes
                        }
                    }
                }
            }
            return ServerEvent.ServerContent(
                inputText = inputText,
                outputText = outputText,
                audioPcm = audioPcm,
                interrupted = LiveJson.asBoolean(sc["interrupted"]) ?: false,
                turnComplete = LiveJson.asBoolean(sc["turnComplete"]) ?: false,
            )
        }
        return ServerEvent.Unknown
    }

    /**
     * Parse a protobuf Duration string ("60s", "90.5s", "1m30s", "1500ms")
     * to milliseconds. Returns null when unparseable.
     */
    fun parseDurationToMs(raw: String): Long? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        return try {
            when {
                s.endsWith("ms") -> s.dropLast(2).toLong()
                // "1m30s" or "2m" — checked before the "s" branch, because
                // "1m30s" also ends with "s".
                Regex("""^(\d+)m(?:(\d+(?:\.\d+)?)s)?$""").matchEntire(s) != null -> {
                    val m = Regex("""^(\d+)m(?:(\d+(?:\.\d+)?)s)?$""").matchEntire(s)!!
                    val min = m.groupValues[1].toLong()
                    val sec = m.groupValues[2].toDoubleOrNull() ?: 0.0
                    (min * 60_000 + (sec * 1000).toLong())
                }
                s.endsWith("s") -> (s.dropLast(1).toDouble() * 1000).toLong()
                else -> s.toLongOrNull()
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Transcript merge semantics, copied from v8.0's mergeTx: the server
     *  sends cumulative or delta fragments — a fragment that already starts
     *  with the buffer replaces it, one the buffer already starts with is
     *  dropped, anything else appends. All access goes through one lock:
     *  the WebSocket thread appends while the turn-drain thread takes. */
    class TranscriptAccumulator {
        private val lock = Any()
        private val userBuf = StringBuilder()
        private val assistantBuf = StringBuilder()

        fun appendUser(piece: String) {
            synchronized(lock) { mergeInto(userBuf, piece) }
        }

        fun appendAssistant(piece: String) {
            synchronized(lock) { mergeInto(assistantBuf, piece) }
        }

        private fun mergeInto(buf: StringBuilder, piece: String) {
            if (piece.isEmpty()) return
            val prev = buf.toString()
            when {
                prev.isEmpty() -> buf.append(piece)
                piece.startsWith(prev) -> {
                    buf.clear()
                    buf.append(piece)
                }
                prev.startsWith(piece) -> { /* duplicate fragment, drop */ }
                else -> buf.append(piece)
            }
        }

        val userText: String get() = synchronized(lock) { userBuf.toString() }
        val assistantText: String get() = synchronized(lock) { assistantBuf.toString() }

        fun takeUser(): String = synchronized(lock) { userBuf.toString().also { userBuf.clear() } }
        fun takeAssistant(): String = synchronized(lock) { assistantBuf.toString().also { assistantBuf.clear() } }
        fun clear() {
            synchronized(lock) {
                userBuf.clear()
                assistantBuf.clear()
            }
        }
    }

    /** Reconnect backoff: 600 ms x attempt, capped at 10 s (v8.0 values). */
    object ReconnectPolicy {
        fun delayFor(attempt: Int): Long {
            val n = attempt.coerceAtLeast(1)
            return minOf(600L * n, 10_000L)
        }
    }

    /** PCM16 helpers (pure, shared by client + tests). */
    object Pcm {
        fun isValidPcm16(bytes: ByteArray): Boolean = bytes.isNotEmpty() && bytes.size % 2 == 0

        /** Duration of a PCM16 chunk at the given sample rate, in ms. */
        fun durationMs(bytes: ByteArray, sampleRate: Int): Long =
            if (sampleRate <= 0) 0 else (bytes.size / 2L * 1000L) / sampleRate

        /** RMS level 0..1 (same divisor the v8.0 client used for mic: 9000). */
        fun level(bytes: ByteArray, divisor: Double = 9000.0): Float {
            if (bytes.size < 2) return 0f
            var sum = 0.0
            var i = 0
            while (i + 1 < bytes.size) {
                val s = (bytes[i].toInt() and 0xFF) or (bytes[i + 1].toInt() shl 8)
                sum += s.toDouble() * s.toDouble()
                i += 2
            }
            return (sqrt(sum / (bytes.size / 2)) / divisor).toFloat().coerceIn(0f, 1f)
        }
    }
}
