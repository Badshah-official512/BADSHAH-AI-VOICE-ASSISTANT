package dev.pages.badshah222ai.data.voice.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import dev.pages.badshah222ai.domain.Feeling
import dev.pages.badshah222ai.domain.Feelings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Native Gemini Live API client for BADSHAH AI v9.0 (Voice Call screen A2).
 *
 * Kotlin + OkHttp WebSocket — NO WebView anywhere. This replaces the v8.0
 * WebView call engine AND RANI's `rani-live.html` page, both of which are
 * not portable to a fully-native APK (APK-DESIGN §3 A2 / §11).
 *
 * What the v8.0 native [dev.pages.badshah222ai.data.voice.LiveSession] is:
 * it is ALREADY a native WebSocket Live client and it is KEPT AS-IS (v8.0
 * legacy path). This class is the v9.0 client built to the integration
 * contract, with the pieces LiveSession lacks: the exact contract types,
 * BYOK key passed in at runtime (no SecureStore dependency), the 17 v8.0
 * tool declarations + tool-call round-trip, make-before-break goAway
 * handling, and a pure, unit-tested protocol layer underneath. The proven
 * bits (endpoint, setup shape, VAD values, resumption, mic/player setup)
 * are carried over from LiveSession + the v8.0 web engine, not reinvented.
 *
 * Rules baked in (Boss orders):
 * - Model `gemini-3.8-live` ONLY. One request, no ladder, no other model.
 * - Default voice Charon (BADSHAH's own voice set — [VoiceCatalog], the
 *   30 Google-verified prebuilt voices). Any
 *   unknown voice name falls back to Charon.
 * - NO AUTO-CHANGE OF VOICE (Team F, v9.0 — binding): the voice NEVER
 *   changes on its own. No auto-change, no random switching, no
 *   feeling-driven voice change. It changes ONLY when (a) the caller
 *   passes a different voice to [start] (Settings choice), or (b) the
 *   user explicitly asks for it in the call ([switchVoice] via the
 *   `change_voice` tool, handled inside this client). Audit: the only
 *   writes to [voiceName] are [start] and [performVoiceSwitch]; grep
 *   proves it (see DEV-LOG-VOICES-FEELINGS.md §3).
 * - VAD listen-first: the server's automatic activity detection decides
 *   turn ends (HIGH sensitivities, 500 ms prefix, 1100 ms silence). If the
 *   user speaks mid-reply the server sends `interrupted` and playback is
 *   cut instantly. [interrupt] is the manual equivalent.
 * - "bas" never ends the call: only [stop] (user taps End) or the `end_call`
 *   tool ends it. A dropped connection reconnects forever with backoff —
 *   it NEVER auto-ends a live call (v8.0 WS6 F2 rule).
 * - The API key is BYOK, supplied per call, held only in memory, cleared
 *   on stop. NEVER hardcoded, NEVER logged, NEVER stored by this class.
 * - The host owns tool execution through [LiveCallbacks.onToolCall]. This
 *   class only declares the tools, delivers the calls, and sends the
 *   responses back.
 *
 * Threading: all callbacks fire on background threads. The host must post
 * to the main thread before touching UI. [state] is a StateFlow and is
 * safe to collect from anywhere.
 *
 * Team F additions (v9.0, see DEV-LOG-VOICES-FEELINGS.md):
 * - Voice switch ([switchVoice] / `change_voice`): the Live API has NO
 *   mid-session voice-change message — `BidiGenerateContentSetup` is
 *   "sent in the first (and only in the first) client message" and applies
 *   "for the duration of the streaming RPC" (ai.google.dev/api/live).
 *   So a voice change is a FAST RE-SETUP: close the socket, open a new
 *   one with the new voice, restore the conversation as initial history
 *   (`historyConfig.initialHistoryInClientContent`), and the model speaks
 *   its confirmation in the new voice. The mic keeps running through the
 *   switch (chunks buffer and replay); the call itself never ends.
 * - Feelings ([currentFeeling]): the picker ([Feelings.pickFeeling])
 *   runs at every turn end from the user's words + the Awareness mood
 *   ([setDetectedMood]). The current feeling reaches the model as a
 *   context note (clientContent, turnComplete=false — shapes the next
 *   reply without triggering one) and reaches the UI as a StateFlow the
 *   host maps to the orb via [OrbEmotions] /
 *   FloatingOrbService.setOrbState(EMOTION, argb). Feelings NEVER change
 *   the voice identity.
 */
class NativeLiveClient(context: Context) {

    private val appContext: Context = context.applicationContext
    private val audio = LiveAudio(appContext)

    private val _state = MutableStateFlow<LiveState>(LiveState.Idle)
    val state: StateFlow<LiveState> = _state

    /** Mic / playback level 0..1 — drive the orb waveform from this. */
    val level: StateFlow<Float> get() = audio.level

    @Volatile
    private var running = false

    @Volatile
    private var mainSetupDone = false

    private var apiKey: String = ""
    private var voiceName: String = "Charon"
    private var systemInstruction: String = ""
    private var callbacks: LiveCallbacks? = null

    /** Latest session-resumption handle from the server (long-call survival). */
    @Volatile
    private var resumeHandle: String? = null

    /** Consecutive failed setups (pre-setupComplete). Terminal at [LiveProtocol.MAX_SETUP_ATTEMPTS]. */
    @Volatile
    private var setupAttempts = 0

    /** Consecutive failed reconnects after a working session (backoff only). */
    @Volatile
    private var reconnectAttempt = 0

    /** Resume handles that turned out dead (v8.0 A1 rule: 2 dead resumes -> fresh session). */
    @Volatile
    private var failedResumes = 0

    private var greeted = false

    // ---- Team F (v9.0): voice switch + feelings ----
    /** The voice this call is speaking in. Read it — never write it directly. */
    val currentVoiceName: String get() = voiceName

    private val _currentFeeling = MutableStateFlow(Feelings.DEFAULT)
    /** The assistant's current feeling (100-feeling range). Hosts collect
     *  this and drive the orb (OrbEmotions / setOrbState EMOTION). */
    val currentFeeling: StateFlow<Feeling> = _currentFeeling

    /** Latest Awareness-detected user mood ("happy"/"sad"/…/null). Set by
     *  the host via [setDetectedMood]; null when Awareness is OFF. */
    @Volatile
    private var detectedMood: String? = null

    /** True while a voice-switch re-setup is restoring conversation history. */
    @Volatile
    private var voiceSwitchRestore = false

    /**
     * Completed turns of this call, oldest first, as ("user"|"model", text).
     * Kept ONLY in memory, capped (see [appendConversationContext]) — it
     * is the context restored into a voice-switch re-setup so the new
     * session still knows what was said. Never leaves this client.
     */
    private val conversationContext = ArrayDeque<Pair<String, String>>()
    private val contextLock = Any()
    private val maxContextTurns = 8
    private val maxContextChars = 4000

    private val transcripts = LiveProtocol.TranscriptAccumulator()
    private val cancelledToolIds = LinkedHashSet<String>()

    // Pre-setup mic buffer (replayed on setupComplete, v8.0 behaviour).
    private val preSetupBuffer = ArrayDeque<ByteArray>()
    private var preSetupBytes = 0

    @Volatile
    private var lastServerMessageAt = 0L

    // ---- sockets + generations (stale-listener guard) ----
    private val socketLock = Any()

    @Volatile
    private var socket: LiveSocket? = null

    @Volatile
    private var pendingSocket: LiveSocket? = null
    private var mainGeneration = 0
    private var pendingGeneration = 0

    private val reconnectScheduled = AtomicBoolean(false)

    @Volatile
    private var setupToken = 0

    init {
        audio.onMicChunk = { chunk -> sendAudioInternal(chunk) }
        audio.onError = { msg -> fail(msg) }
    }

    // ---- contract ----

    /**
     * Start a Live call.
     *
     * @param apiKey the user's own Gemini API key (BYOK, from the app's
     *   SecureStore — the caller reads it, this class never touches storage).
     * @param voiceName a [VoiceCatalog] name; unknown names fall back to Charon.
     * @param systemInstruction the full system prompt. Blank means
     *   [BadshahLivePrompt.DEFAULT] (the v8.0 BADSHAH prompt).
     */
    fun start(apiKey: String, voiceName: String = "Charon", systemInstruction: String, callbacks: LiveCallbacks) {
        if (running) return
        this.callbacks = callbacks
        if (apiKey.isBlank()) {
            _state.value = LiveState.Error("Add your Google Gemini API key in Settings to use the real voice.")
            callbacks.onError("Add your Google Gemini API key in Settings to use the real voice.")
            return
        }
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _state.value = LiveState.Error("Microphone permission is needed for the voice call.")
            callbacks.onError("Microphone permission is needed for the voice call.")
            return
        }
        this.apiKey = apiKey
        // Team F: validated against the 30-voice VoiceCatalog (was
        // LiveVoices, 12 names — a Settings pick like "Autonoe" would
        // have silently fallen back to Charon). Unknown still → Charon.
        this.voiceName = VoiceCatalog.fromName(voiceName).name
        this.systemInstruction = systemInstruction.ifBlank { BadshahLivePrompt.DEFAULT }
        running = true
        mainSetupDone = false
        setupAttempts = 0
        reconnectAttempt = 0
        failedResumes = 0
        greeted = false
        resumeHandle = null
        voiceSwitchRestore = false
        detectedMood = null
        _currentFeeling.value = Feelings.DEFAULT
        synchronized(contextLock) { conversationContext.clear() }
        transcripts.clear()
        cancelledToolIds.clear()
        synchronized(preSetupBuffer) {
            preSetupBuffer.clear()
            preSetupBytes = 0
        }
        lastServerMessageAt = System.currentTimeMillis()
        _state.value = LiveState.Connecting
        audio.setCallAudioMode(true)
        startLivenessWatchdog()
        connect()
    }

    fun stop() {
        if (!running && _state.value is LiveState.Idle) return
        running = false
        teardownSockets()
        audio.release()
        apiKey = ""
        resumeHandle = null
        voiceSwitchRestore = false
        detectedMood = null
        _currentFeeling.value = Feelings.DEFAULT
        synchronized(contextLock) { conversationContext.clear() }
        synchronized(preSetupBuffer) {
            preSetupBuffer.clear()
            preSetupBytes = 0
        }
        if (_state.value !is LiveState.Error) _state.value = LiveState.Idle
    }

    /** Send a text turn to the model (ignored until the session is live). */
    fun sendText(text: String) {
        if (!running || text.isBlank() || !mainSetupDone) return
        socket?.send(LiveProtocol.buildTextInput(text))
    }

    /**
     * Send one mic-size PCM chunk (16 kHz mono PCM16) into the session.
     * Before setup completes the chunk is buffered and replayed.
     * @throws IllegalArgumentException on empty or odd-length PCM.
     */
    fun sendAudio(pcm16: ByteArray) {
        require(LiveProtocol.Pcm.isValidPcm16(pcm16)) { "pcm16 must be non-empty with an even byte count" }
        sendAudioInternal(pcm16)
    }

    /** Cut the model's reply now and go back to listening (manual barge-in). */
    fun interrupt() {
        if (!running) return
        audio.flushPlayback()
        if (mainSetupDone) socket?.send(LiveProtocol.buildInterrupt())
        if (_state.value is LiveState.Speaking || _state.value is LiveState.Thinking) {
            _state.value = LiveState.Listening
        }
    }

    /**
     * Feed one Awareness / Screen Watch frame (JPEG, base64) into the call.
     * ADDITIVE (not in the base contract): only ever call this while the
     * user has Awareness / Screen Watch ON. Audio-only by default.
     * The video-frame shape still needs a live check with real frames
     * (see DEV-LOG open items).
     */
    fun sendVideoFrame(base64Jpeg: String) {
        if (!running || !mainSetupDone || base64Jpeg.isBlank()) return
        socket?.send(LiveProtocol.buildVideoInput(base64Jpeg))
    }

    /** ADDITIVE (not in the base contract): mute the mic without ending the call. */
    fun setMuted(muted: Boolean) {
        audio.isMuted = muted
    }

    /**
     * ADDITIVE (Team F, v9.0): switch the assistant's voice LIVE in the
     * call. The ONLY in-call voice-change entry point besides the
     * `change_voice` tool (which calls this after resolving the args).
     *
     * - Unknown names fall back to Charon ([VoiceCatalog.fromName]).
     * - Asking for the voice already in use is a no-op (no reconnect).
     * - The switch is a fast re-setup (the Live API cannot change the
     *   voice mid-session — see the class header). The call never ends:
     *   the mic keeps running, buffered speech replays, and the
     *   conversation is restored as initial history.
     * - The new choice is reported via `callbacks.onVoiceChanged` so the
     *   host can persist it to SecureStore.liveVoiceName.
     */
    fun switchVoice(newVoiceName: String) {
        val target = VoiceCatalog.fromName(newVoiceName)
        performVoiceSwitch(target)
    }

    /**
     * ADDITIVE (Team F, v9.0): tell the client the Awareness-detected
     * user mood ("happy" / "sad" / "angry" / "affectionate" / "worried" /
     * "excited" / "tired", or null when Awareness is OFF / unknown).
     * The host (Awareness team / A2 screen) calls this whenever the mood
     * changes; the feeling picker uses it at the next turn end. Passing
     * null clears it. Never a face, never stored anywhere.
     */
    fun setDetectedMood(mood: String?) {
        detectedMood = mood?.trim()?.takeIf { it.isNotEmpty() }
    }

    val isActive: Boolean get() = running

    // ---- internals ----

    private fun sendAudioInternal(pcm16: ByteArray) {
        if (!running) return
        if (!mainSetupDone) {
            synchronized(preSetupBuffer) {
                preSetupBuffer.addLast(pcm16)
                preSetupBytes += pcm16.size
                while (preSetupBytes > LiveProtocol.PRE_SETUP_BUFFER_MAX_BYTES && preSetupBuffer.isNotEmpty()) {
                    preSetupBytes -= preSetupBuffer.removeFirst().size
                }
            }
            return
        }
        socket?.send(LiveProtocol.buildAudioInput(pcm16))
    }

    private fun replayPreSetupBuffer() {
        val chunks: List<ByteArray> = synchronized(preSetupBuffer) {
            val copy = preSetupBuffer.toList()
            preSetupBuffer.clear()
            preSetupBytes = 0
            copy
        }
        for (chunk in chunks) {
            socket?.send(LiveProtocol.buildAudioInput(chunk))
        }
    }

    private fun connect() {
        val gen: Int
        val sock: LiveSocket
        val old: LiveSocket?
        synchronized(socketLock) {
            if (!running) return
            old = socket
            mainGeneration++
            gen = mainGeneration
            sock = LiveSocket(LiveProtocol.endpointUrl(apiKey), SocketListener(pending = false, generation = gen))
            socket = sock
        }
        runCatching { old?.close(1000, "superseded") }
        _state.value = LiveState.Connecting
        startSetupWatchdog(sock, pending = false)
        sock.connect()
    }

    /** Make-before-break replacement socket for a goAway (v8.0 WS6 F3). */
    private fun startMakeBeforeBreak() {
        val gen: Int
        val sock: LiveSocket
        synchronized(socketLock) {
            if (!running || !mainSetupDone || pendingSocket != null) return
            pendingGeneration++
            gen = pendingGeneration
            sock = LiveSocket(LiveProtocol.endpointUrl(apiKey), SocketListener(pending = true, generation = gen))
            pendingSocket = sock
        }
        startSetupWatchdog(sock, pending = true)
        sock.connect()
    }

    private fun abortMakeBeforeBreak() {
        val sock: LiveSocket?
        synchronized(socketLock) {
            sock = pendingSocket
            pendingSocket = null
            pendingGeneration = 0
        }
        runCatching { sock?.close(1000, "mbb-abort") }
    }

    /** The replacement socket is live: swap it in, close the old one. */
    private fun swapToPendingSocket() {
        val old: LiveSocket?
        synchronized(socketLock) {
            old = socket
            socket = pendingSocket
            pendingSocket = null
            mainGeneration = pendingGeneration
            pendingGeneration = 0
        }
        mainSetupDone = true
        setupAttempts = 0
        reconnectAttempt = 0
        lastServerMessageAt = System.currentTimeMillis()
        runCatching { old?.close(1000, "replaced") }
        if (_state.value is LiveState.Connecting || _state.value is LiveState.Connected) {
            _state.value = LiveState.Listening
        }
        replayPreSetupBuffer()
    }

    private fun teardownSockets() {
        val main: LiveSocket?
        val pending: LiveSocket?
        synchronized(socketLock) {
            main = socket
            pending = pendingSocket
            socket = null
            pendingSocket = null
            mainGeneration++
            pendingGeneration = 0
        }
        runCatching { main?.close(1000, "user ended") }
        runCatching { pending?.close(1000, "user ended") }
    }

    private fun startSetupWatchdog(sock: LiveSocket, pending: Boolean) {
        val token = ++setupToken
        thread(isDaemon = true, name = "badshah-live-watchdog") {
            Thread.sleep(LiveProtocol.SETUP_TIMEOUT_MS)
            if (!running || token != setupToken) return@thread
            val stillWaiting = if (pending) {
                synchronized(socketLock) { pendingSocket === sock }
            } else {
                synchronized(socketLock) { socket === sock } && !mainSetupDone
            }
            if (!stillWaiting) return@thread
            if (pending) {
                abortMakeBeforeBreak()
            } else {
                handleSetupFailure("Live connection was not established in 12 seconds.")
            }
        }
    }

    private fun startLivenessWatchdog() {
        thread(isDaemon = true, name = "badshah-live-liveness") {
            while (running) {
                Thread.sleep(5000)
                if (!running) return@thread
                if (mainSetupDone &&
                    System.currentTimeMillis() - lastServerMessageAt > LiveProtocol.LIVENESS_SILENCE_MS
                ) {
                    // Wedged socket: close it — onClosed drives the reconnect.
                    lastServerMessageAt = System.currentTimeMillis()
                    runCatching { socket?.close(1000, "liveness") }
                }
            }
        }
    }

    private fun handleSetupFailure(reason: String) {
        if (!running || mainSetupDone) return
        setupAttempts++
        if (setupAttempts >= LiveProtocol.MAX_SETUP_ATTEMPTS) {
            fail("Live connection failed: $reason")
            return
        }
        scheduleReconnect(LiveProtocol.ReconnectPolicy.delayFor(setupAttempts))
    }

    private fun handleTransportFailure() {
        if (!running) return
        mainSetupDone = false
        reconnectAttempt++
        _state.value = LiveState.Connecting
        scheduleReconnect(LiveProtocol.ReconnectPolicy.delayFor(reconnectAttempt))
    }

    private fun scheduleReconnect(delayMs: Long) {
        if (!reconnectScheduled.compareAndSet(false, true)) return
        thread(isDaemon = true, name = "badshah-live-reconnect") {
            Thread.sleep(delayMs)
            reconnectScheduled.set(false)
            if (!running) return@thread
            if (mainSetupDone && socket?.isOpen == true) return@thread
            connect()
        }
    }

    /** Terminal failure: end the call, report it. Never called for a mid-call drop. */
    private fun fail(message: String) {
        val wasRunning = running
        running = false
        teardownSockets()
        audio.release()
        apiKey = ""
        resumeHandle = null
        _state.value = LiveState.Error(message)
        if (wasRunning) callbacks?.onError(message)
    }

    // ---- socket events ----

    private inner class SocketListener(
        private val pending: Boolean,
        private val generation: Int,
    ) : LiveSocket.Listener {

        private fun isCurrent(): Boolean = synchronized(socketLock) {
            if (pending) generation == pendingGeneration && pendingSocket != null
            else generation == mainGeneration
        }

        private fun socketFor(): LiveSocket? = synchronized(socketLock) {
            if (pending) pendingSocket else socket
        }

        override fun onOpen() {
            if (!running || !isCurrent()) return
            socketFor()?.send(
                LiveProtocol.buildSetup(
                    voiceName, systemInstruction, resumeHandle,
                    initialHistory = voiceSwitchRestore,
                ),
            )
        }

        override fun onText(text: String) {
            if (!running || !isCurrent()) return
            lastServerMessageAt = System.currentTimeMillis()
            handleEvent(LiveProtocol.parseServerMessage(text), pending)
        }

        override fun onFailure(error: Throwable, responseCode: Int?) {
            if (!running || !isCurrent()) return
            if (pending) {
                abortMakeBeforeBreak()
                return
            }
            if (!mainSetupDone) {
                handleSetupFailure(error.message?.take(90) ?: "network error")
            } else {
                handleTransportFailure()
            }
        }

        override fun onClosed(code: Int, reason: String) {
            if (!running || !isCurrent()) return
            if (pending) {
                abortMakeBeforeBreak()
                return
            }
            // Resume rejected: the handle was sent but setup never completed.
            if (!mainSetupDone && resumeHandle != null) {
                failedResumes++
                if (failedResumes >= 2) {
                    resumeHandle = null
                    failedResumes = 0
                }
            }
            if (!mainSetupDone) {
                handleSetupFailure("Live closed (code $code ${reason.take(60)})")
            } else if (code == 1008 || code == 1007) {
                fail("The live voice was refused for this key or model. Check the Gemini API key in Settings.")
            } else {
                handleTransportFailure()
            }
        }
    }

    private fun handleEvent(event: LiveProtocol.ServerEvent, fromPending: Boolean) {
        when (event) {
            is LiveProtocol.ServerEvent.SetupComplete -> {
                if (fromPending) {
                    swapToPendingSocket()
                    return
                }
                mainSetupDone = true
                setupAttempts = 0
                reconnectAttempt = 0
                failedResumes = 0
                lastServerMessageAt = System.currentTimeMillis()
                _state.value = LiveState.Connected
                if (!audio.startMic()) {
                    fail("Microphone could not start.")
                    return
                }
                audio.startPlayer()
                _state.value = LiveState.Listening
                replayPreSetupBuffer()
                if (!greeted) {
                    greeted = true
                    socket?.send(LiveProtocol.buildGreet())
                }
                // Team F (v9.0): voice-switch re-setup — restore the
                // conversation as initial history, then announce the new
                // voice. The history turns have turnComplete=false (no
                // model call); the announcement has turnComplete=true, so
                // the model speaks its confirmation IN THE NEW VOICE.
                // greeted stays true: the new session never re-greets.
                if (voiceSwitchRestore) {
                    voiceSwitchRestore = false
                    val history: List<Pair<String, String>> = synchronized(contextLock) {
                        conversationContext.toList()
                    }
                    if (history.isNotEmpty()) {
                        socket?.send(LiveProtocol.buildHistoryRestore(history))
                    }
                    socket?.send(
                        LiveProtocol.buildTextInput(
                            "(Your voice has just changed to $voiceName. Say one short line in your new voice so the user can hear it, then continue the conversation normally.)",
                        ),
                    )
                }
            }
            is LiveProtocol.ServerEvent.SessionResumption -> {
                if (event.resumable) {
                    event.newHandle?.let { resumeHandle = it }
                }
            }
            is LiveProtocol.ServerEvent.GoAway -> {
                if (fromPending || !mainSetupDone) return
                startMakeBeforeBreak()
            }
            is LiveProtocol.ServerEvent.ToolCall -> {
                if (fromPending || !mainSetupDone) return
                for (call in event.calls) {
                    if (isToolCancelled(call.id)) continue
                    dispatchToolCall(call)
                }
            }
            is LiveProtocol.ServerEvent.ToolCallCancel -> {
                synchronized(cancelledToolIds) {
                    cancelledToolIds.addAll(event.ids)
                    while (cancelledToolIds.size > 50) cancelledToolIds.remove(cancelledToolIds.first())
                }
            }
            is LiveProtocol.ServerEvent.ServerContent -> {
                if (fromPending) return
                handleServerContent(event)
            }
            is LiveProtocol.ServerEvent.Error -> {
                if (fromPending) {
                    abortMakeBeforeBreak()
                    return
                }
                if (!mainSetupDone) handleSetupFailure(event.message) else fail(event.message)
            }
            LiveProtocol.ServerEvent.Unknown -> { /* ignore a bad frame — never kill a call */ }
        }
    }

    private fun isToolCancelled(id: String): Boolean =
        id.isNotEmpty() && synchronized(cancelledToolIds) { cancelledToolIds.contains(id) }

    private fun dispatchToolCall(call: LiveProtocol.FunctionCall) {
        thread(isDaemon = true, name = "badshah-live-tool") {
            if (!running) return@thread
            if (!LiveTools.isKnown(call.name)) {
                socket?.send(
                    LiveProtocol.buildToolResponse(
                        call.id, call.name,
                        LiveTools.resultText("unknown tool: ${call.name}"),
                    ),
                )
                return@thread
            }
            // Team F (v9.0): change_voice is handled INSIDE this client
            // and NEVER reaches the host — the client owns the session,
            // only it can re-setup with a new voice. Team A must NOT
            // implement it in onToolCall (see LiveTools.kt header).
            if (LiveTools.isChangeVoice(call.name)) {
                handleChangeVoice(call)
                return@thread
            }
            val result: Map<String, Any?> = try {
                val r = callbacks?.onToolCall(call.name, call.args)
                    ?: LiveTools.resultFail("no host attached")
                if (r.containsKey("result")) r else LiveJson.obj("result" to LiveJson.stringify(r))
            } catch (e: Exception) {
                LiveTools.resultFail(e.message ?: "failed")
            }
            if (!running) return@thread
            socket?.send(LiveProtocol.buildToolResponse(call.id, call.name, result))
            if (LiveTools.isEndCall(call.name)) {
                // The goodbye line was spoken BEFORE the tool call (per the
                // system prompt). Give trailing audio a moment, then end.
                thread(isDaemon = true, name = "badshah-live-endcall") {
                    Thread.sleep(1500)
                    if (running) stop()
                }
            }
        }
    }

    // ---- Team F (v9.0): voice switch + feelings ----

    /**
     * Handle one `change_voice` tool call, inside the client. Resolves
     * the requested voice (explicit name wins, else gender, else Charon),
     * sends the toolResponse FIRST so the model knows the outcome, then
     * switches. The model is told not to speak until the switch is done —
     * its next line comes from the post-restore announcement, in the NEW
     * voice. Never dispatched to the host.
     */
    private fun handleChangeVoice(call: LiveProtocol.FunctionCall) {
        val requestedName = LiveJson.asString(call.args["voice_name"])
        val requestedGender = LiveJson.asString(call.args["gender"])
        val target = VoiceCatalog.resolve(requestedName, requestedGender)
        val already = target.name.equals(voiceName, ignoreCase = true)
        val resultText = if (already) {
            "You are already speaking in ${target.name} (${if (target.isFemale) "female" else "male"} voice). " +
                "Tell the user that in one short line, in this same voice — no voice switch is needed."
        } else {
            "Your voice is switching to ${target.name} (${if (target.isFemale) "female" else "male"} voice) right now. " +
                "Do NOT speak until the switch completes — after it, say one short line in your NEW voice so the user can hear it, then continue."
        }
        if (!running) return
        socket?.send(LiveProtocol.buildToolResponse(call.id, call.name, LiveTools.resultText(resultText)))
        if (!already) {
            // Give OkHttp a moment to flush the toolResponse frame before
            // the socket is closed for the re-setup (send() enqueues
            // async; the close frame is queued behind it, but a short
            // pause removes all doubt on a slow writer). Background
            // thread — the call is not blocked.
            Thread.sleep(300)
            if (running) performVoiceSwitch(target)
        }
    }

    /**
     * The voice switch itself. The Gemini Live API has NO mid-session
     * voice-change message (`BidiGenerateContentSetup` is first-message
     * only and applies "for the duration of the streaming RPC" —
     * ai.google.dev/api/live, checked 2026-12-03), so this is a FAST
     * RE-SETUP on the same call:
     *
     * 1. Flush playback and drop the partial-turn transcripts (the turn
     *    that asked for the switch never completes; completed turns are
     *    already in [conversationContext]).
     * 2. Close the socket WITHOUT ending the call (`running` stays true,
     *    the mic keeps capturing — chunks buffer and replay on the new
     *    session) and reconnect with the new voice.
     * 3. Fresh session on purpose: the old session-resumption handle
     *    would restore the OLD voice config, so it is dropped. Context
     *    survives through [conversationContext] + initialHistory instead.
     * 4. On setupComplete the history is restored and the model speaks
     *    its confirmation in the new voice (see [handleEvent]).
     *
     * If the call is not live yet, the voice is just recorded for the
     * next setup. If the re-setup fails 3 times, the normal setup-failure
     * policy ends the call (same as a failed first setup) — see the
     * DEV-LOG open items; QA must verify the switch live.
     */
    private fun performVoiceSwitch(target: VoiceCatalog.VoiceInfo) {
        if (!running) return
        voiceName = target.name
        runCatching { callbacks?.onVoiceChanged(target.name) }
        if (!mainSetupDone) return // not live yet — the next setup uses the new voice
        audio.flushPlayback()
        transcripts.clear()
        voiceSwitchRestore = true
        mainSetupDone = false
        setupAttempts = 0
        reconnectAttempt = 0
        failedResumes = 0
        resumeHandle = null // fresh session — a resumed session keeps the old voice
        setupToken++
        teardownSockets()
        _state.value = LiveState.Connecting
        connect()
    }

    /** Keep one completed turn for voice-switch context restore (capped). */
    private fun appendConversationContext(userText: String, assistantText: String) {
        synchronized(contextLock) {
            if (userText.isNotEmpty()) conversationContext.addLast("user" to userText)
            if (assistantText.isNotEmpty()) conversationContext.addLast("model" to assistantText)
            var chars = conversationContext.sumOf { it.second.length }
            while ((conversationContext.size > maxContextTurns || chars > maxContextChars) &&
                conversationContext.isNotEmpty()
            ) {
                chars -= conversationContext.removeFirst().second.length
            }
        }
    }

    /**
     * Pick the feeling for the next reply and tell the model. The pick
     * is deterministic ([Feelings.pickFeeling]): the user's latest words
     * first, the Awareness mood second, else the warm default. The
     * feeling reaches the model as a context note (clientContent,
     * turnComplete=false) — it shapes the NEXT reply without triggering
     * an unprompted turn — and reaches the UI through [currentFeeling].
     * A feeling NEVER changes the voice identity.
     */
    private fun updateFeelingForTurn(userText: String) {
        val picked = Feelings.pickFeeling(detectedMood, userText, "general")
        if (picked == _currentFeeling.value) return
        _currentFeeling.value = picked
        if (running && mainSetupDone) {
            socket?.send(
                LiveProtocol.buildContextNote(
                    "(Feeling update: from now on, speak with a ${picked.name} feeling — " +
                        "${picked.voiceToneHint}. ${picked.wordingCue}. " +
                        "Your voice stays the same; only your tone and words carry the feeling.)",
                ),
            )
        }
    }

    private fun handleServerContent(sc: LiveProtocol.ServerEvent.ServerContent) {
        if (sc.interrupted) {
            audio.flushPlayback()
            if (_state.value is LiveState.Speaking) _state.value = LiveState.Listening
        }
        sc.inputText?.let { text ->
            transcripts.appendUser(text)
            callbacks?.onTranscript("user", transcripts.userText, false)
        }
        sc.outputText?.let { text ->
            if (_state.value !is LiveState.Speaking) _state.value = LiveState.Thinking
            transcripts.appendAssistant(text)
            callbacks?.onTranscript("assistant", transcripts.assistantText, false)
        }
        sc.audioPcm?.let { pcm ->
            audio.playPcm(pcm)
            callbacks?.onAudio(pcm)
            _state.value = LiveState.Speaking
        }
        if (sc.turnComplete) {
            thread(isDaemon = true, name = "badshah-live-turn") {
                // Wait for the playback queue to drain, then close the turn.
                var waited = 0
                while (running && audio.hasQueuedAudio() && waited < 8000) {
                    Thread.sleep(120)
                    waited += 120
                }
                Thread.sleep(350)
                if (!running) return@thread
                if (_state.value is LiveState.Speaking) _state.value = LiveState.Listening
                val userFinal = transcripts.takeUser().trim()
                val assistantFinal = transcripts.takeAssistant().trim()
                if (userFinal.isNotEmpty()) callbacks?.onTranscript("user", userFinal, true)
                if (assistantFinal.isNotEmpty()) callbacks?.onTranscript("assistant", assistantFinal, true)
                if (userFinal.isNotEmpty() || assistantFinal.isNotEmpty()) {
                    // Team F (v9.0): keep the completed turn for voice-switch
                    // context restore, then pick the feeling for the next reply.
                    appendConversationContext(userFinal, assistantFinal)
                    updateFeelingForTurn(userFinal)
                    callbacks?.onTurnComplete()
                }
            }
        }
    }
}
