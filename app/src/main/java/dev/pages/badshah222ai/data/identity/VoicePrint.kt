package dev.pages.badshah222ai.data.identity

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Shared helpers for the on-device identity vectors (voice-print).
 *  Vectors are unit-normalised float arrays, stored Base64 in the
 *  encrypted store and never sent anywhere. */
internal object VectorCodec {
    fun encode(v: FloatArray): String {
        val buf = java.nio.ByteBuffer.allocate(v.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        buf.asFloatBuffer().put(v)
        return android.util.Base64.encodeToString(buf.array(), android.util.Base64.NO_WRAP)
    }

    fun decode(s: String): FloatArray? = runCatching {
        val bytes = android.util.Base64.decode(s, android.util.Base64.DEFAULT)
        val buf = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val out = FloatArray(buf.remaining())
        buf.get(out)
        out
    }.getOrNull()

    /** Cosine similarity of two unit-normalised vectors: 1 = identical, 0 = unrelated. */
    fun cosine(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return 0f
        var dot = 0f
        var na = 0f
        var nb = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val d = sqrt(na) * sqrt(nb)
        return if (d > 0f) dot / d else 0f
    }

    fun normalise(v: FloatArray): FloatArray {
        var norm = 0f
        for (x in v) norm += x * x
        norm = sqrt(norm)
        if (norm > 0f) for (i in v.indices) v[i] /= norm
        return v
    }
}

/**
 * Voice-print memory (ported from the companion app's VoicePrint engine,
 * 215 lines, adapted to BADSHAH AI).
 *
 * How it works, all on-device: the Boss records three short samples of his
 * voice (the enrolment screen asks him to say a short sentence three
 * times). Each sample is turned into a 22-dimension feature vector (8 log
 * band energies + spectral centroid + zero-crossing rate + RMS, each as
 * mean + standard deviation over 32 ms frames, unit-normalised). The mean
 * of the three samples is stored AES-256 encrypted and never leaves the
 * phone. Verification records one fresh sample and scores it with cosine
 * similarity (>= 0.80 = the Boss).
 *
 * When the voice-print gate is ON, the assistant only starts a voice
 * session for a verified Boss voice — anyone else hears "Sorry — I only
 * talk to the Boss."
 *
 * HONEST LIMIT (APK-DESIGN §8, binding): this is a lightweight speaker
 * check, NOT a biometric-grade system. Face Lock / voice-print are
 * convenience locks, and the user can switch the gate off in Settings.
 *
 * Gate default: OPTIONAL (Boss default — the assistant works without
 * enrolment until the Boss enrols and turns the gate on).
 *
 * Storage note: BADSHAH's SecureStore does not yet carry voice-print keys
 * and is outside Team C's file ownership, so the profile lives in its own
 * EncryptedSharedPreferences file ("badshah_voiceprint", AES-256,
 * Keystore-backed, same pattern as SecureStore). A later merge into
 * SecureStore is a mechanical move. Voice-prints NEVER leave the phone
 * (§7.6).
 */
class VoicePrint(context: Context) {
    private val secrets: SharedPreferences = try {
        val mk = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(context, "badshah_voiceprint", mk,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    } catch (e: Exception) {
        context.deleteSharedPreferences("badshah_voiceprint")
        val mk = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(context, "badshah_voiceprint", mk,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    }
    private val prefs: SharedPreferences = context.getSharedPreferences("badshah_voiceprint_settings", Context.MODE_PRIVATE)

    private var voicePrintProfile: String?
        get() = secrets.getString("voice_print", null)
        set(v) = secrets.edit().apply { if (v == null) remove("voice_print") else putString("voice_print", v) }.apply()

    val enrolled: Boolean get() = voicePrintProfile != null
    /** Gate OPTIONAL by default (Boss default). */
    val gateOn: Boolean get() = prefs.getBoolean("voice_print_gate", false)

    fun setGate(on: Boolean) {
        // The gate only means something once a voice is enrolled; turning
        // it on without enrolment is a no-op the Settings screen explains.
        prefs.edit().putBoolean("voice_print_gate", on).apply()
    }

    /** Records one ~2.5 s sample and returns its feature vector, or null on failure. */
    suspend fun recordSample(): FloatArray? = withContext(Dispatchers.IO) {
        recordPcm()?.let { features(it) }
    }

    /** Enrols the Boss from three freshly recorded samples. Returns true when stored. */
    suspend fun enroll(onProgress: (Int) -> Unit = {}): Boolean = withContext(Dispatchers.IO) {
        val vecs = mutableListOf<FloatArray>()
        for (i in 1..3) {
            onProgress(i)
            val v = recordPcm()?.let { features(it) } ?: return@withContext false
            vecs.add(v)
        }
        val mean = FloatArray(22)
        for (v in vecs) for (i in v.indices) mean[i] += v[i] / vecs.size
        voicePrintProfile = VectorCodec.encode(VectorCodec.normalise(mean))
        true
    }

    /** One verification sample. Returns (matched, score 0..1). */
    suspend fun verify(): Pair<Boolean, Float> = withContext(Dispatchers.IO) {
        val stored = voicePrintProfile?.let { VectorCodec.decode(it) }
            ?: return@withContext false to 0f
        val v = recordPcm()?.let { features(it) } ?: return@withContext false to 0f
        val score = VectorCodec.cosine(v, stored)
        (score >= 0.80f) to score
    }

    fun clear() {
        voicePrintProfile = null
        setGate(false)
    }

    private fun recordPcm(seconds: Float = 2.5f): ShortArray? {
        val rate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return null
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 2
            )
        } catch (e: Exception) {
            return null
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return null
        }
        val total = (rate * seconds).toInt()
        val out = ShortArray(total)
        return try {
            rec.startRecording()
            var read = 0
            while (read < total) {
                val n = rec.read(out, read, total - read)
                if (n <= 0) break
                read += n
            }
            if (read >= rate) out.copyOf(read) else null
        } catch (e: Exception) {
            null
        } finally {
            runCatching { rec.stop() }
            rec.release()
        }
    }

    /** 22-dim vector: 8 log band energies + centroid + ZCR + RMS, mean + std per frame. */
    internal fun features(pcm: ShortArray): FloatArray {
        val frame = 512
        val hop = 256
        val frames = mutableListOf<FloatArray>()
        var start = 0
        while (start + frame <= pcm.size) {
            val re = FloatArray(frame)
            val im = FloatArray(frame)
            for (i in 0 until frame) {
                val w = (0.5f - 0.5f * cos(2 * PI * i / (frame - 1)).toFloat()) // Hann window
                re[i] = pcm[start + i] / 32768f * w
            }
            fft(re, im)
            val bands = FloatArray(8)
            for (b in 0 until 8) {
                var sum = 0f
                val from = 1 + b * 32
                val to = min(256, from + 32)
                for (k in from until to) sum += re[k] * re[k] + im[k] * im[k]
                bands[b] = ln(1f + sum)
            }
            var num = 0f
            var den = 0f
            for (k in 1..256) {
                val m = re[k] * re[k] + im[k] * im[k]
                num += k * m
                den += m
            }
            val centroid = if (den > 0) num / den / 256f else 0f
            var zcr = 0
            var rms = 0f
            for (i in 1 until frame) {
                if ((pcm[start + i] >= 0) != (pcm[start + i - 1] >= 0)) zcr++
                rms += pcm[start + i] * pcm[start + i]
            }
            rms = sqrt(rms / frame) / 32768f
            val f = FloatArray(11)
            bands.copyInto(f)
            f[8] = centroid
            f[9] = zcr.toFloat() / frame
            f[10] = rms
            frames.add(f)
            start += hop
        }
        if (frames.isEmpty()) return FloatArray(22)
        val dims = 11
        val out = FloatArray(dims * 2)
        for (d in 0 until dims) {
            var mean = 0f
            for (fr in frames) mean += fr[d]
            mean /= frames.size
            var sd = 0f
            for (fr in frames) sd += (fr[d] - mean) * (fr[d] - mean)
            sd = sqrt(sd / frames.size)
            out[d] = mean
            out[dims + d] = sd
        }
        return VectorCodec.normalise(out)
    }

    /** Iterative radix-2 FFT, in place. */
    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wr = cos(ang).toFloat()
            val wi = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var wR = 1f
                var wI = 0f
                for (k in 0 until len / 2) {
                    val uR = re[i + k]
                    val uI = im[i + k]
                    val vR = re[i + k + len / 2] * wR - im[i + k + len / 2] * wI
                    val vI = re[i + k + len / 2] * wI + im[i + k + len / 2] * wR
                    re[i + k] = uR + vR
                    im[i + k] = uI + vI
                    re[i + k + len / 2] = uR - vR
                    im[i + k + len / 2] = uI - vI
                    val nWR = wR * wr - wI * wi
                    wI = wR * wi + wI * wr
                    wR = nWR
                }
                i += len
            }
            len = len shl 1
        }
    }
}
