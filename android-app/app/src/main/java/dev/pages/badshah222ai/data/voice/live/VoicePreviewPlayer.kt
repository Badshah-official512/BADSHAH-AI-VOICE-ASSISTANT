package dev.pages.badshah222ai.data.voice.live

import android.content.Context
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * A14 "Try voice" preview — REAL playback through the Gemini Live voice
 * engine (Feature Gaps pass, 2026-12-03). This replaces the old stub in
 * VoiceAvatarViewModelV9, which only showed an error and played nothing.
 *
 * How it works: a short, real [NativeLiveClient] session is opened with the
 * selected voice (model `gemini-3.8-live` ONLY, same as a call) and the
 * client's own auto-greeting is the preview — the model says one short
 * greeting in that voice, the client plays it through the speaker, and the
 * session is stopped as soon as the turn completes. Nothing is simulated:
 * if the session cannot start, [PreviewResult.Failed] carries the real
 * reason (no Gemini key, no microphone permission, network/model refusal).
 *
 * Honest limits (shown in the UI, not hidden):
 * - The preview needs the user's own Gemini API key (BYOK) — without it
 *   there is no Gemini voice to play, and Android TTS is deliberately NOT
 *   used as a stand-in (it would play a different voice while labelled as
 *   the Gemini voice).
 * - The Live client starts the microphone on setup (like a call), so the
 *   preview needs microphone permission even though the user does not
 *   speak. The session is stopped within seconds of the greeting.
 * - No tool calls run during a preview (the model is told to greet only);
 *   any tool call is answered with a failure, never executed.
 */
class VoicePreviewPlayer(context: Context) {
    private val appContext: Context = context.applicationContext

    sealed interface PreviewResult {
        /** The greeting played in the selected voice. */
        data object Done : PreviewResult
        /** Nothing played. [reason] is the real, user-readable cause. */
        data class Failed(val reason: String) : PreviewResult
    }

    companion object {
        /** Hard stop: a preview that has not finished by then is ended and reported as timed out. */
        const val PREVIEW_TIMEOUT_MS = 30_000L
        private const val PREVIEW_INSTRUCTION =
            "You are BADSHAH AI, a friendly voice assistant. " +
                "Say one short warm greeting in your own voice, then stop speaking. " +
                "Do not ask a question and do not call any tool."
    }

    private var client: NativeLiveClient? = null
    private val finished = AtomicBoolean(false)
    /** Guards against a stale timeout thread from an earlier preview ending a newer one. */
    private var generation = 0

    /**
     * Play one preview greeting in [voiceName]. [onResult] fires exactly
     * once, on a background thread — the caller must post to the main
     * thread before touching UI state.
     */
    fun preview(apiKey: String, voiceName: String, onResult: (PreviewResult) -> Unit) {
        stop()
        finished.set(false)
        val gen = ++generation
        val c = NativeLiveClient(appContext)
        client = c
        thread(isDaemon = true, name = "badshah-voice-preview-timeout") {
            Thread.sleep(PREVIEW_TIMEOUT_MS)
            if (gen == generation) {
                finish(PreviewResult.Failed("Voice preview timed out — the Live session did not answer in 30 seconds. Check your connection and try again."), onResult)
            }
        }
        c.start(
            apiKey,
            voiceName,
            PREVIEW_INSTRUCTION,
            object : LiveCallbacks {
                override fun onTranscript(role: String, text: String, isFinal: Boolean) {}
                override fun onAudio(pcm24: ByteArray) {}
                override fun onToolCall(name: String, args: Map<String, Any?>): Map<String, Any?> =
                    LiveTools.resultFail("Voice preview does not run tools.")
                override fun onError(message: String) {
                    finish(PreviewResult.Failed(message), onResult)
                }
                override fun onTurnComplete() {
                    // The greeting turn finished (playback drained first, per
                    // NativeLiveClient) — the user has heard the voice.
                    finish(PreviewResult.Done, onResult)
                }
            },
        )
    }

    /** Stop any preview in progress. Safe to call when idle. */
    fun stop() {
        runCatching { client?.stop() }
        client = null
    }

    private fun finish(result: PreviewResult, onResult: (PreviewResult) -> Unit) {
        if (finished.compareAndSet(false, true)) {
            stop()
            runCatching { onResult(result) }
        }
    }
}
