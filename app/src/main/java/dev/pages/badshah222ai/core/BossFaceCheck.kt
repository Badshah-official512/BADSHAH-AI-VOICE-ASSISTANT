package dev.pages.badshah222ai.core

import android.graphics.BitmapFactory
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.atomic.AtomicBoolean

/**
 * v9.0 Integration (Team A) — Boss recognition, presence check ONLY
 * (APK-DESIGN §5.5).
 *
 * Runs ML Kit face detection (bundled model, on-device) over one Awareness
 * camera JPEG and reports whether ANY face is in front of the camera.
 *
 * HONEST LIMIT (binding, APK-DESIGN §8): this is a PRESENCE check, not
 * identity. ML Kit face detection finds faces and landmarks — it CANNOT
 * tell whether the face is the Boss, a family member, or a stranger, and
 * it has no liveness check. True 1:1 face matching against an enrolled
 * Boss face-print is NOT feasible with ML Kit alone (it would need a face
 * embedding model, which is not in this build). So the result is NEVER
 * used to gate a call or unlock anything — it is reported (face seen /
 * no face seen) and logged, and the call continues either way. Face Lock
 * and voice-print stay convenience locks, not biometric-grade.
 *
 * Frames never leave the phone: the JPEG bytes are decoded, checked, and
 * dropped. The detector client is created once and reused; a check already
 * in flight skips the next frame (frames arrive every 2 s, detection is
 * far faster than that on a phone).
 */
object BossFaceCheck {
    private val detector by lazy {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
                .build(),
        )
    }

    private val busy = AtomicBoolean(false)

    /**
     * Checks one JPEG frame. [onResult] gets true when at least one face
     * is visible, false when no face is visible or the frame cannot be
     * read. Runs off the calling thread (ML Kit callbacks are async).
     */
    fun check(jpegBytes: ByteArray, onResult: (Boolean) -> Unit) {
        if (!busy.compareAndSet(false, true)) return // a check is already running — skip this frame
        try {
            val bmp = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
            if (bmp == null) {
                busy.set(false)
                onResult(false)
                return
            }
            detector.process(InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener { faces -> onResult(faces.isNotEmpty()) }
                .addOnFailureListener { e ->
                    Log.d("BadshahBossCheck", "face check failed: ${e.message}")
                    onResult(false)
                }
                .addOnCompleteListener { busy.set(false) }
        } catch (e: Exception) {
            busy.set(false)
            onResult(false)
        }
    }
}
