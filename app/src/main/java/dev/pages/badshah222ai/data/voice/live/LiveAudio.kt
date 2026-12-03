package dev.pages.badshah222ai.data.voice.live

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Microphone capture + model-audio playback for the native Live client.
 *
 * - Mic: AudioRecord, VOICE_COMMUNICATION, 16 kHz mono PCM16, 80 ms chunks
 *   (2560 bytes) — the exact capture the v8.0 native LiveSession proved.
 * - Playback: AudioTrack, 24 kHz mono PCM16 streaming, queue-drained on a
 *   worker thread. [flushPlayback] cuts playback instantly (barge-in).
 * - Audio mode: MODE_IN_COMMUNICATION + voice-call stream at max while a
 *   call is live (Boss wants the voice LOUD), restored on [release] — the
 *   v8.0 pattern, kept verbatim.
 *
 * This class owns no network and no protocol: chunks flow out through
 * [onMicChunk], model PCM flows in through [playPcm]. All failures are
 * reported through [onError] instead of throwing.
 */
class LiveAudio(context: Context) {

    private val appContext: Context = context.applicationContext

    private val _level = MutableStateFlow(0f)

    /** Mic / playback RMS level 0..1 — drive the orb waveform from this. */
    val level: StateFlow<Float> = _level

    /** One mic chunk (16 kHz PCM16) ready to send to the server. */
    var onMicChunk: ((ByteArray) -> Unit)? = null

    /** Non-fatal audio failure (mic would not start, player died, ...). */
    var onError: ((String) -> Unit)? = null

    @Volatile
    var isMuted: Boolean = false

    private var recorder: AudioRecord? = null

    @Volatile
    private var micRunning = false

    @Volatile
    private var micThread: Thread? = null

    private var track: AudioTrack? = null
    private val audioQueue = LinkedBlockingQueue<ByteArray>()

    @Volatile
    private var playerRunning = false

    @Volatile
    private var playerThread: Thread? = null

    private var prevCallVolume = -1
    private var commModeSet = false

    /** Put the phone in call audio mode. Call once per call, before startMic. */
    fun setCallAudioMode(on: Boolean) {
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (on) {
            runCatching { am.mode = AudioManager.MODE_IN_COMMUNICATION }
            commModeSet = true
            runCatching {
                prevCallVolume = am.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
                am.setStreamVolume(
                    AudioManager.STREAM_VOICE_CALL,
                    am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL),
                    0,
                )
            }
        } else {
            runCatching { am.mode = AudioManager.MODE_NORMAL }
            commModeSet = false
            if (prevCallVolume >= 0) {
                runCatching { am.setStreamVolume(AudioManager.STREAM_VOICE_CALL, prevCallVolume, 0) }
                prevCallVolume = -1
            }
        }
    }

    /** Start mic capture. Returns false when the mic could not start. */
    fun startMic(): Boolean {
        if (micThread != null) return true
        val minBuf = AudioRecord.getMinBufferSize(
            LiveProtocol.INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                LiveProtocol.INPUT_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, 4096),
            )
        } catch (e: Exception) {
            onError?.invoke("Microphone could not start.")
            return false
        }
        recorder = rec
        try {
            rec.startRecording()
        } catch (e: Exception) {
            onError?.invoke("Microphone could not start.")
            runCatching { rec.release() }
            recorder = null
            return false
        }
        micRunning = true
        micThread = thread(isDaemon = true, name = "badshah-live-mic") {
            val buf = ByteArray(2560) // 80 ms of 16 kHz PCM16
            while (micRunning) {
                val n = try {
                    rec.read(buf, 0, buf.size)
                } catch (e: Exception) {
                    -1
                }
                if (n <= 0) {
                    Thread.sleep(30)
                    continue
                }
                _level.value = LiveProtocol.Pcm.level(buf.copyOf(n), 9000.0)
                if (isMuted) continue
                onMicChunk?.invoke(buf.copyOf(n))
            }
        }
        return true
    }

    fun stopMic() {
        micRunning = false
        micThread = null
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
    }

    /** Start the playback thread. Safe to call before any audio arrives. */
    fun startPlayer() {
        if (playerRunning) return
        val minBuf = AudioTrack.getMinBufferSize(
            LiveProtocol.OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val t = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(LiveProtocol.OUTPUT_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build(),
                )
                .setBufferSizeInBytes(maxOf(minBuf, 8192) * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            onError?.invoke("Speaker could not start.")
            return
        }
        track = t
        try {
            t.play()
        } catch (e: Exception) {
            onError?.invoke("Speaker could not start.")
            runCatching { t.release() }
            track = null
            return
        }
        playerRunning = true
        playerThread = thread(isDaemon = true, name = "badshah-live-player") {
            while (playerRunning) {
                val chunk = try {
                    audioQueue.poll(200, TimeUnit.MILLISECONDS)
                } catch (e: InterruptedException) {
                    null
                } ?: continue
                _level.value = LiveProtocol.Pcm.level(chunk, 7000.0)
                try {
                    t.write(chunk, 0, chunk.size)
                } catch (e: Exception) {
                    break
                }
            }
            playerRunning = false
        }
    }

    /** Queue one decoded model chunk (24 kHz PCM16) for playback. */
    fun playPcm(pcm24: ByteArray) {
        if (pcm24.isEmpty()) return
        audioQueue.offer(pcm24)
    }

    /** True while model audio is still queued or (probably) playing. */
    fun hasQueuedAudio(): Boolean = audioQueue.isNotEmpty()

    /**
     * Barge-in: drop everything queued and cut the speaker instantly.
     * The server's own `interrupted` signal calls this; so does [NativeLiveClient.interrupt].
     */
    fun flushPlayback() {
        audioQueue.clear()
        val t = track ?: return
        runCatching {
            t.pause()
            t.flush()
            t.play()
        }
    }

    fun stopPlayer() {
        playerRunning = false
        playerThread = null
        audioQueue.clear()
        runCatching { track?.stop() }
        runCatching { track?.release() }
        track = null
    }

    /** Release everything (mic + player + audio mode). Safe to call twice. */
    fun release() {
        stopMic()
        stopPlayer()
        _level.value = 0f
        if (commModeSet) setCallAudioMode(false)
    }
}
