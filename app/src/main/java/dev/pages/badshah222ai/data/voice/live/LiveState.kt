package dev.pages.badshah222ai.data.voice.live

/**
 * Interface contract for the native Gemini Live client (v9.0, Phase 3).
 * The integration / shell team codes against exactly these types.
 * Do not change them silently — any deviation is recorded in DEV-LOG.md.
 */
sealed interface LiveState {
    /** No call. Initial state, and the state after [NativeLiveClient.stop]. */
    object Idle : LiveState

    /** Handshake / (re)connect in progress. Also used during reconnects. */
    object Connecting : LiveState

    /** Setup accepted by the server; mic + playback starting. */
    object Connected : LiveState

    /** Session live, listening to the user (mic streaming). */
    object Listening : LiveState

    /** Model audio is playing (or queued to play). */
    object Speaking : LiveState

    /** Model is thinking (output transcription arrived, audio not yet). */
    object Thinking : LiveState

    /** Terminal failure. The call is over; start() again to retry. */
    data class Error(val message: String) : LiveState
}

/**
 * Host callbacks. All are invoked on background threads (the WebSocket
 * reader thread, the tool-execution thread, or the audio threads) — the host
 * must post to the main thread before touching UI or Compose state.
 *
 * - [onTranscript]: partial transcripts as they stream (isFinal = false);
 *   the completed turn text arrives once with isFinal = true at turn end.
 *   role is "user" or "assistant".
 * - [onAudio]: a TAP on the decoded 24 kHz PCM16 model audio that the client
 *   is also playing itself through AudioTrack. Use it for the waveform /
 *   level meter — do NOT play it again, or the user hears everything twice.
 * - [onToolCall]: the model asked for a tool. Execute it locally and return
 *   a result map containing a "result" string (see [LiveTools.resultText]).
 *   Runs on a background thread; slow tools (agent_task, generate_*) must
 *   NOT block the voice — return "started" at once and report back in
 *   voice later. "end_call" is also delivered here first (so the host can
 *   log / announce it); the client ends the call itself right after sending
 *   the toolResponse.
 * - [onError]: terminal failure (bad key, model refused, setup retries
 *   exhausted). The state flow also moves to LiveState.Error.
 * - [onTurnComplete]: one user↔assistant turn finished (after final
 *   transcripts). The host uses this to save the turn to memory / history.
 * - [onVoiceChanged]: (Team F, v9.0 ADDITION — default no-op, so existing
 *   implementors keep compiling.) The client switched its voice live in
 *   the call (user's explicit spoken request, `change_voice` tool). The
 *   host should persist it to `SecureStore.liveVoiceName` so the choice
 *   sticks after the call. If the host does not implement it, the voice
 *   still switches for this call but does not persist.
 */
interface LiveCallbacks {
    fun onTranscript(role: String, text: String, isFinal: Boolean)
    fun onAudio(pcm24: ByteArray)
    fun onToolCall(name: String, args: Map<String, Any?>): Map<String, Any?>
    fun onError(message: String)
    fun onTurnComplete()
    fun onVoiceChanged(voiceName: String) {}
}
