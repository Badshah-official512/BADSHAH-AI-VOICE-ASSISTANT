package dev.pages.badshah222ai.features.call

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pages.badshah222ai.BadshahApp
import dev.pages.badshah222ai.core.AwarenessCamera
import dev.pages.badshah222ai.core.BossFaceCheck
import dev.pages.badshah222ai.core.CallService
import dev.pages.badshah222ai.core.EnginePrefs
import dev.pages.badshah222ai.core.FloatingOrbService
import dev.pages.badshah222ai.core.LiveToolExecutor
import dev.pages.badshah222ai.core.ScreenShareService
import dev.pages.badshah222ai.data.voice.live.BadshahLivePrompt
import dev.pages.badshah222ai.data.voice.live.LiveCallbacks
import dev.pages.badshah222ai.data.voice.live.LiveState
import dev.pages.badshah222ai.data.voice.live.LiveTools
import dev.pages.badshah222ai.data.voice.live.NativeLiveClient
import dev.pages.badshah222ai.domain.Feeling
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * A2 — Voice Call ViewModel. APK-DESIGN §3 A2 + §11 (native Live client).
 *
 * INTEGRATION (Team A): the real [NativeLiveClient] is wired here — Team D's
 * V9LiveClient / NoOpLiveClient mirror and NativeLiveClientAdapter stub are
 * DELETED (the swap is one assignment, as briefed, plus the host-side
 * callbacks the client contract requires).
 *
 * Host duties (Team B DEV-LOG §7):
 * - BYOK key from SecureStore (the user's own Gemini key, never hardcoded).
 * - Voice from SecureStore.liveVoiceName (Charon default; the client falls
 *   back to Charon for unknown names). System instruction = the v8.0 chat
 *   prompt + the MemoryStore recall block (facts, summaries, visual notes).
 * - [LiveCallbacks] fire on background threads: transcript / state updates
 *   are posted through viewModelScope (Main) before touching StateFlow
 *   that Compose reads. onToolCall runs the [LiveToolExecutor] on the
 *   calling thread and returns its result map synchronously.
 * - "bas" never ends a call by itself. The "bas hogaya" Live-OFF switch:
 *   when the end_call tool fires AND the last user line said "bas hogaya",
 *   SecureStore.liveEnabled is set to false — the next startCall() refuses
 *   with a plain message until the user turns Live back on in A14
 *   (Voice & Avatar). Saying "end the call" without "bas hogaya" ends the
 *   call but leaves Live ON.
 * - Screen frames feed the call ONLY while Screen Watch is running
 *   (ScreenShareService.onScreenFrameJpeg + liveCallActive) and camera
 *   frames ONLY while Awareness is ON (AwarenessCamera). Stopping the
 *   watch never ends the call.
 * - Boss recognition (§5.5): a presence check on Live start when the A14
 *   setting says live_start/both AND Awareness is ON. ML Kit can only say
 *   "a face is present" — it CANNOT identify the Boss (see BossFaceCheck)
 *   — so the result is reported, never used to gate the call.
 * - Call memory: turns are recorded to MemoryStore on onTurnComplete and
 *   the session is finalised on endCall (structured summary for A8/A9).
 * - The call keeps the phone awake via the screen (FLAG_KEEP_SCREEN_ON,
 *   VoiceCallScreenV9) and alive in background via CallService.
 * - Floating overlay: the VM feeds the call into
 *   [FloatingOrbService] — orb state + mic level (the orb waveform),
 *   final transcript lines (the overlay panel), and the End button hook
 *   (onEndCallRequested → endCall()). The overlay never ends a call
 *   unless a call is actually live.
 * - Team F (v9.0) sections: the call instruction also carries
 *   [BadshahLivePrompt.voiceChangeSection] + [BadshahLivePrompt.feelingsSection]
 *   — the model only ever changes voice on the user's explicit spoken
 *   request, via the client-internal `change_voice` tool (never via the
 *   host). The client takes the instruction as given; it does NOT append
 *   these sections itself, so the host must.
 */

/** Live states, mirroring the NativeLiveClient contract. */
enum class V9LiveState { Idle, Connecting, Connected, Listening, Speaking, Thinking, Error }

/** Transcript line in the live call. */
data class V9TranscriptLine(val role: String, val text: String, val atMs: Long = System.currentTimeMillis())

class VoiceCallViewModelV9(app: Application) : AndroidViewModel(app) {
    private val container = (app as BadshahApp).container
    private val toolExecutor = LiveToolExecutor(app)
    private val enginePrefs = EnginePrefs(app)

    /** The real native Live client (Team B). */
    private val client = NativeLiveClient(app)

    /** True — a real client is wired in (Team D's clientReady flag kept for the screen). */
    val clientReady = MutableStateFlow(true)

    private val _liveState = MutableStateFlow(V9LiveState.Idle)
    val liveState: StateFlow<V9LiveState> = _liveState
    val transcript = MutableStateFlow<List<V9TranscriptLine>>(emptyList())
    val error = MutableStateFlow<String?>(null)
    val muted = MutableStateFlow(false)
    val speakerOn = MutableStateFlow(true)
    val callSeconds = MutableStateFlow(0L)
    val inCall = MutableStateFlow(false)
    val micLevel = MutableStateFlow(0f)

    /** Live 100-feeling feed (QA-FIX F10): the client's [NativeLiveClient.currentFeeling],
     * picked per turn end; the call screen reads it for the orb's colour +
     * pulse. Warm (Feelings.DEFAULT) before the first turn. */
    val currentFeeling: StateFlow<Feeling> = client.currentFeeling

    /** Real low-power source (QA-FIX F13, spec §3.4): the same
     * SecureStore.lowPower the floating orb reads. Plain getter, like
     * HomeViewModel.lowPower — a Settings change is picked up on the next
     * composition; it does not push a recomposition by itself. */
    val lowPower: Boolean get() = container.store.lowPower

    /** In-call Awareness camera (APK-DESIGN §5.1): default OFF, front/rear switch. */
    val cameraOn = MutableStateFlow(false)
    val cameraFront = MutableStateFlow(true)
    val visionState = MutableStateFlow("off")
    val visionError = MutableStateFlow<String?>(null)

    /** Boss-recognition presence check (§5.5): null = not run / skipped. */
    val bossFaceSeen = MutableStateFlow<Boolean?>(null)
    val bossCheckNote = MutableStateFlow<String?>(null)

    private var timerJob: Job? = null
    private var cameraActivity: Activity? = null
    private var bossCheckCameraStarted = false
    private var lastFinalUser = ""
    private var lastFinalAssistant = ""

    private val callbacks = object : LiveCallbacks {
        override fun onTranscript(role: String, text: String, isFinal: Boolean) {
            viewModelScope.launch {
                // Streaming partials update the last line of the same role;
                // the completed turn replaces it once (no transcript flood).
                val list = transcript.value.toMutableList()
                val line = V9TranscriptLine(role, text)
                val lastIdx = list.indexOfLast { it.role == role }
                if (lastIdx >= 0 && !isFinal) list[lastIdx] = line
                else if (lastIdx >= 0 && isFinal) list[lastIdx] = line
                else list.add(line)
                transcript.value = list.takeLast(50)
                if (isFinal) {
                    if (role == "user") lastFinalUser = text else lastFinalAssistant = text
                    // Overlay panel transcript (final turns only — partials
                    // would spam the panel; the A2 screen shows those).
                    if (role == "user" || role == "assistant") {
                        FloatingOrbService.pushTranscript(role, text)
                    }
                }
            }
        }

        override fun onAudio(bytes: ByteArray) {
            // TAP only — the client also plays the audio itself. Never play it again.
        }

        override fun onToolCall(name: String, args: Map<String, Any?>): Map<String, Any?> {
            // "bas hogaya" Live-OFF switch: end_call after a "bas hogaya"
            // farewell also turns Live OFF (Team B DEV-LOG §7.3). Any other
            // end_call (plain "end the call") leaves Live ON.
            if (name == LiveTools.END_CALL) {
                val saidBas = transcript.value.any {
                    it.role == "user" && it.text.contains("bas hogaya", ignoreCase = true)
                }
                if (saidBas) {
                    container.store.liveEnabled = false
                    viewModelScope.launch {
                        bossCheckNote.value = "Live is now off (\"bas hogaya\"). Turn it back on in Settings → Voice & Avatar."
                    }
                }
            }
            viewModelScope.launch {
                transcript.value = (transcript.value + V9TranscriptLine("system", "Tool: $name")).takeLast(50)
            }
            return toolExecutor.execute(name, args)
        }

        override fun onError(message: String) {
            viewModelScope.launch { error.value = message }
        }

        override fun onTurnComplete() {
            // Save the finished turn to long-term memory (A8/A9 read it).
            if (lastFinalUser.isNotBlank()) {
                container.memoryStore.recordTurn("call", "user", lastFinalUser)
            }
            if (lastFinalAssistant.isNotBlank()) {
                container.memoryStore.recordTurn("call", "assistant", lastFinalAssistant)
            }
            lastFinalUser = ""
            lastFinalAssistant = ""
        }

        // Fix pass (2026-12-03, Blocker B5): the client switched voice
        // mid-call on the user's explicit spoken request — persist it so
        // the choice sticks for the NEXT call instead of reverting to the
        // Settings voice. Runs on a background thread; SecureStore writes
        // are thread-safe SharedPreferences edits.
        override fun onVoiceChanged(voiceName: String) {
            container.store.liveVoiceName = voiceName
            viewModelScope.launch {
                bossCheckNote.value = "Voice changed to $voiceName — saved for your next call."
            }
        }
    }

    init {
        viewModelScope.launch {
            client.state.collect { s ->
                _liveState.value = when (s) {
                    LiveState.Idle -> V9LiveState.Idle
                    LiveState.Connecting -> V9LiveState.Connecting
                    LiveState.Connected -> V9LiveState.Connected
                    LiveState.Listening -> V9LiveState.Listening
                    LiveState.Speaking -> V9LiveState.Speaking
                    LiveState.Thinking -> V9LiveState.Thinking
                    is LiveState.Error -> V9LiveState.Error
                }
                if (s is LiveState.Error) error.value = s.message
                // Floating overlay orb state (same mapping as the call UI).
                FloatingOrbService.setOrbState(
                    when (s) {
                        LiveState.Idle, is LiveState.Error -> FloatingOrbService.Companion.OrbState.IDLE
                        LiveState.Connecting, LiveState.Thinking -> FloatingOrbService.Companion.OrbState.THINKING
                        LiveState.Connected -> FloatingOrbService.Companion.OrbState.IDLE
                        LiveState.Listening -> FloatingOrbService.Companion.OrbState.LISTENING
                        LiveState.Speaking -> FloatingOrbService.Companion.OrbState.SPEAKING
                    },
                )
            }
        }
        viewModelScope.launch {
            client.level.collect {
                micLevel.value = it
                // Orb waveform level (the old WebView bridge feed is gone).
                FloatingOrbService.reportVoiceLevel(it)
            }
        }
        viewModelScope.launch {
            // Fix pass (2026-12-03): the 100-feeling feed — the client's
            // currentFeeling (picked per turn end) drives the floating
            // orb's glow colour + pulse via FloatingOrbService.setFeeling.
            client.currentFeeling.collect { feeling ->
                FloatingOrbService.setFeeling(feeling)
            }
        }
        viewModelScope.launch {
            AwarenessCamera.visionState.collect { visionState.value = it }
        }
        viewModelScope.launch {
            AwarenessCamera.visionError.collect { visionError.value = it }
        }
    }

    /** The A2 screen attaches its Activity so the Awareness camera can bind. */
    fun attachCameraActivity(activity: Activity) {
        cameraActivity = activity
    }

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            getApplication(),
            android.Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

    fun startCall() {
        error.value = null
        if (!container.store.liveEnabled) {
            error.value = "Live is turned off. Saying \"bas hogaya\" turns it off — turn it back on in Settings → Voice & Avatar."
            return
        }
        val key = container.store.apiKey(dev.pages.badshah222ai.domain.Provider.GEMINI)
        if (key.isNullOrBlank()) {
            error.value = "Add your Gemini API key in Settings to start a live voice call."
            return
        }
        inCall.value = true
        // The overlay End button ends this call while it is live.
        FloatingOrbService.onEndCallRequested = { endCall() }
        // Screen frames into the call while Screen Watch runs (A12).
        ScreenShareService.liveCallActive = true
        ScreenShareService.onScreenFrameJpeg = { b64 -> client.sendVideoFrame(b64) }
        // Keep the call alive in background + show the call notification.
        try { CallService.start(getApplication()) } catch (e: Exception) { }
        // Speaker on for a voice call (host-owned; LiveAudio owns the mode).
        try {
            val am = getApplication<Application>().getSystemService(Context.AUDIO_SERVICE) as AudioManager
            @Suppress("DEPRECATION") am.isSpeakerphoneOn = speakerOn.value
        } catch (e: Exception) { }
        val recall = container.memoryStore.buildRecallBlock()
        val instruction = container.ai.systemPrompt("Speak warmly and heartily, like a close friend who is genuinely glad to talk.") +
            // Team F (v9.0): voice-change rules + feelings — the client
            // takes the instruction as given and does not append these.
            "\n\n" + BadshahLivePrompt.voiceChangeSection() +
            "\n\n" + BadshahLivePrompt.feelingsSection() +
            // Accessibility port: form-fill / submit / send +
            // audit log + skill tools, and the Confirm-sheet rule.
            "\n\n" + BadshahLivePrompt.a11yConfirmSection() +
            // Automation System (v9.0.1): tasks in other apps via the
            // `automate` tool, gated by the same Confirm sheet.
            "\n\n" + BadshahLivePrompt.automateSection() +
            if (recall.isNotBlank()) "\n\n[Memory — what you know about the Boss]\n$recall" else ""
        client.start(key, container.store.liveVoiceName, instruction, callbacks)
        maybeBossCheck()
        startTimer()
    }

    fun endCall() {
        client.stop()
        inCall.value = false
        FloatingOrbService.onEndCallRequested = null
        FloatingOrbService.setOrbState(FloatingOrbService.Companion.OrbState.IDLE)
        FloatingOrbService.setFeeling(null)
        ScreenShareService.liveCallActive = false
        ScreenShareService.onScreenFrameJpeg = null
        if (cameraOn.value) {
            AwarenessCamera.stop()
            cameraOn.value = false
        }
        if (bossCheckCameraStarted) {
            AwarenessCamera.stop()
            bossCheckCameraStarted = false
        }
        try { CallService.stop(getApplication()) } catch (e: Exception) { }
        container.memoryStore.finalizeSession("call")
        timerJob?.cancel()
        // The finished call is written to the on-device call log (A8 reads it).
        val seconds = callSeconds.value
        if (seconds > 0 || transcript.value.isNotEmpty()) {
            dev.pages.badshah222ai.features.history.CallLogStore.record(
                getApplication(),
                durationSeconds = seconds,
                summary = transcript.value.lastOrNull { it.role == "assistant" }?.text?.take(140)
                    ?: transcript.value.lastOrNull()?.text?.take(140) ?: "Voice call",
                transcript = transcript.value.joinToString("\n") { "${it.role}: ${it.text}" },
            )
        }
        callSeconds.value = 0L
    }

    fun toggleMute() {
        muted.value = !muted.value
        client.setMuted(muted.value)
        if (muted.value) client.interrupt()
    }

    fun toggleSpeaker() {
        speakerOn.value = !speakerOn.value
        try {
            val am = getApplication<Application>().getSystemService(Context.AUDIO_SERVICE) as AudioManager
            @Suppress("DEPRECATION") am.isSpeakerphoneOn = speakerOn.value
        } catch (e: Exception) { }
    }

    /**
     * In-call Awareness camera (A2 camera card). Only runs when Awareness
     * is ON (A12 switch, privacy rule §7.2) — otherwise the toggle refuses
     * with a plain reason and stays off. Frames go to the Live client
     * ONLY while a call is live.
     */
    fun toggleCamera() {
        if (!cameraOn.value) {
            if (!enginePrefs.awarenessEnabled) {
                error.value = "Awareness is off — turn it on in Screen Watch (A12) first. No camera frames are captured while it is off."
                return
            }
            val activity = cameraActivity
            if (activity == null) {
                error.value = "Camera could not start."
                return
            }
            cameraOn.value = true
            AwarenessCamera.start(activity) { b64 ->
                if (inCall.value) client.sendVideoFrame(b64)
            }
        } else {
            cameraOn.value = false
            // Do not stop the camera if the boss check started it and is
            // still waiting — the check stops it itself on first result.
            if (!bossCheckCameraStarted) AwarenessCamera.stop()
        }
    }

    fun switchCamera() {
        // AwarenessCamera.switchCamera() only rebinds while running (it
        // returns false when never started), so flip the lens directly
        // when the camera is not running — the next start uses it.
        if (AwarenessCamera.switchCamera()) {
            cameraFront.value = !cameraFront.value
        } else {
            AwarenessCamera.lensFacing =
                if (cameraFront.value) androidx.camera.core.CameraSelector.LENS_FACING_BACK
                else androidx.camera.core.CameraSelector.LENS_FACING_FRONT
            cameraFront.value = !cameraFront.value
        }
    }

    /**
     * Boss-recognition presence check on Live start (§5.5). Runs only
     * when the A14 setting says live_start/both AND Awareness is ON (the
     * camera never runs for this check alone — privacy rule §7.2). The
     * result is reported, never gating: ML Kit cannot identify the Boss,
     * only that a face is present (see BossFaceCheck).
     */
    private fun maybeBossCheck() {
        val mode = dev.pages.badshah222ai.features.settings.V9Prefs(getApplication()).bossRecognition
        if (mode != "live_start" && mode != "both") return
        if (!AwarenessCamera.checkBossOnLiveStart) return
        if (!enginePrefs.awarenessEnabled) {
            bossCheckNote.value = "Boss check skipped — Awareness is off, so the camera never runs."
            return
        }
        val activity = cameraActivity ?: return
        bossFaceSeen.value = null
        AwarenessCamera.bossCheckHook = { jpeg ->
            BossFaceCheck.check(jpeg) { present ->
                bossFaceSeen.value = present
                bossCheckNote.value = if (present) {
                    "Boss check: a face is in front of the camera. (Presence only — this does not prove it is the Boss.)"
                } else {
                    "Boss check: no face seen in front of the camera."
                }
                // The check only needed one frame: stop the camera again
                // unless the user turned the in-call camera card on.
                if (bossCheckCameraStarted && !cameraOn.value) {
                    AwarenessCamera.stop()
                    bossCheckCameraStarted = false
                }
            }
        }
        // Start the camera for the check if the user has not already
        // turned the in-call camera card on.
        if (!cameraOn.value) {
            bossCheckCameraStarted = true
            AwarenessCamera.start(activity) { b64 ->
                if (inCall.value) client.sendVideoFrame(b64)
            }
        }
    }

    fun sendText(text: String) {
        if (text.isBlank()) return
        transcript.value = (transcript.value + V9TranscriptLine("user", text)).takeLast(50)
        client.sendText(text)
    }

    fun dismissError() { error.value = null }

    private fun startTimer() {
        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            while (true) {
                delay(1000)
                callSeconds.value = callSeconds.value + 1
            }
        }
    }

    override fun onCleared() {
        client.stop()
        FloatingOrbService.onEndCallRequested = null
        FloatingOrbService.setOrbState(FloatingOrbService.Companion.OrbState.IDLE)
        FloatingOrbService.setFeeling(null)
        try { CallService.stop(getApplication()) } catch (e: Exception) { }
        ScreenShareService.liveCallActive = false
        ScreenShareService.onScreenFrameJpeg = null
        if (cameraOn.value || bossCheckCameraStarted) AwarenessCamera.stop()
        timerJob?.cancel()
        super.onCleared()
    }
}
