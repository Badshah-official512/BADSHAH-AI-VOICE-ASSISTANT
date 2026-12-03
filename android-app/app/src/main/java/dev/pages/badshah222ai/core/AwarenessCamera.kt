package dev.pages.badshah222ai.core

import android.app.Activity
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.util.Base64
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/**
 * Awareness camera (ported from the companion app's AwarenessCamera engine,
 * 180 lines, adapted to BADSHAH AI). CameraX front camera, JPEG every 2 s
 * -> [onCameraFrame] -> the Live client. Front/rear switch included.
 *
 * Privacy — APK-DESIGN §7.2 (binding): Awareness ONLY when the user turns it
 * ON. Default OFF ([EnginePrefs.awarenessEnabled] defaults to false).
 * [start] refuses to run while the preference is OFF and reports "failed"
 * with a plain-words reason. When OFF: no camera frames at all. Frames go
 * to the Live client ONLY while a call is live and Awareness is ON. Frames
 * are never recorded, never stored, never sent anywhere else.
 *
 * Privacy — APK-DESIGN §7.7: one-tap stop — [stop] ends the camera
 * immediately and the state goes back to "off".
 *
 * Boss recognition — APK-DESIGN §5.5: the front camera can check whether
 * the person in front is the Boss. The check itself lives with the
 * integration team (face-print module, needs the ML Kit dependency — see
 * DEV-LOG.md); this engine only exposes the hook: when
 * [bossCheckHook] is set, every JPEG frame's bytes are also handed to it.
 * Boss default: the check runs on Live start.
 *
 * Truthful state (a stuck ON is a fail): OFF (camera stopped) ->
 * STARTING (spinner, <= 3 s) -> SEEING (camera streaming) -> FAILED (back
 * to OFF + the reason in plain words). The state comes from the camera
 * itself, not from the stored preference.
 *
 * BUILD NOTE: CameraX dependencies (camera-camera2, camera-lifecycle,
 * camera-view 1.3.4) ARE in app/build.gradle.kts (added by Team A) — this
 * file compiles. The old "deps not added yet" note was stale.
 */
object AwarenessCamera {

    /** "off" | "starting" | "seeing" | "failed" */
    private val _visionState = MutableStateFlow("off")
    val visionState: StateFlow<String> = _visionState

    private val _visionError = MutableStateFlow<String?>(null)
    val visionError: StateFlow<String?> = _visionError

    /** Front or rear lens. Default front (the user). Switch with [switchCamera]. */
    @Volatile var lensFacing: Int = CameraSelector.LENS_FACING_FRONT

    /** Boss-recognition hook (§5.5). Set by the integration team; receives
     *  the JPEG bytes of each frame. Null = no boss check runs. */
    @Volatile var bossCheckHook: ((ByteArray) -> Unit)? = null

    /** Boss default: run the boss check on Live start. */
    @Volatile var checkBossOnLiveStart: Boolean = true

    private val executor = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null
    private var preview: Preview? = null
    @Volatile private var running = false
    @Volatile private var lastSentAt = 0L
    private var onFrame: ((String) -> Unit)? = null
    private var boundActivity: Activity? = null

    /**
     * Live preview surface (Fix pass, 2026-12-03 — A12 camera card,
     * APK-DESIGN §3 A12). The A12 screen creates a PreviewView and attaches
     * it here; the next bind includes the Preview use case so the user sees
     * what the camera sees. Detach with null (the screen does this on
     * dispose). Attaching a preview NEVER starts the camera by itself —
     * §7.2 still applies: start() refuses while Awareness is OFF, and the
     * preview shows nothing until start() runs.
     */
    @Volatile private var previewView: PreviewView? = null

    fun attachPreview(view: PreviewView?) {
        previewView = view
        val pv = preview
        if (view != null && pv != null) {
            pv.setSurfaceProvider(view.surfaceProvider)
            // The view arrived after start() bound analysis-only: rebind
            // through bind(), which unbinds our old use cases first and
            // binds analysis + preview together.
            val activity = boundActivity
            if (running && activity is LifecycleOwner) {
                runCatching { bind(activity, activity) }
            }
        }
    }

    /**
     * Starts the camera. §7.2: returns immediately (state "failed") when
     * Awareness is OFF in settings — the caller shows the reason and the
     * toggle that turns it on. [onFrame] receives a Base64 JPEG (~640x480,
     * quality 70) at most once every 2 seconds.
     */
    fun start(activity: Activity, onFrame: (String) -> Unit) {
        if (running) return
        if (!EnginePrefs(activity).awarenessEnabled) {
            _visionState.value = "failed"
            _visionError.value = "Awareness is off — turn it on in Screen Watch."
            return
        }
        this.onFrame = onFrame
        boundActivity = activity
        _visionState.value = "starting"
        _visionError.value = null
        val owner = activity as? LifecycleOwner ?: run {
            _visionState.value = "failed"
            _visionError.value = "Camera could not start."
            return
        }
        try {
            val future = ProcessCameraProvider.getInstance(activity)
            future.addListener({
                try {
                    bind(activity, owner)
                } catch (e: Exception) {
                    Log.d("BadshahAwareness", "camera bind failed: ${e.message}")
                    _visionState.value = "failed"
                    _visionError.value = "Camera is busy"
                    running = false
                }
            }, ContextCompat.getMainExecutor(activity))
        } catch (e: Exception) {
            _visionState.value = "failed"
            _visionError.value = "Camera could not start."
            running = false
        }
    }

    private fun bind(activity: Activity, owner: LifecycleOwner) {
        val p = ProcessCameraProvider.getInstance(activity).get()
        provider = p
        // Unbind ONLY our own previously bound use cases. unbindAll()
        // would also kill a Camera View preview open elsewhere.
        val prevAnalysis = analysis
        val prevPreview = preview
        val analysis = ImageAnalysis.Builder()
            .setTargetResolution(Size(640, 480))
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        this.analysis = analysis
        analysis.setAnalyzer(executor) { image -> onImage(image) }
        prevAnalysis?.let { runCatching { p.unbind(it) } }
        // Live preview (Fix pass, 2026-12-03 — A12): bound alongside the
        // analysis use case when a screen attached a PreviewView, so the
        // user sees what the camera sees. No view attached → analysis-only,
        // exactly as before.
        val preview = Preview.Builder().build()
        this.preview = preview
        val view = previewView
        if (view != null) preview.setSurfaceProvider(view.surfaceProvider)
        prevPreview?.let { runCatching { p.unbind(it) } }
        val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
        val useCases: Array<UseCase> =
            if (view != null) arrayOf(preview, analysis) else arrayOf(analysis)
        p.bindToLifecycle(owner, selector, *useCases)
        running = true
        _visionState.value = "seeing"
    }

    /**
     * Switches front/rear camera while running (A12 camera card switch).
     * Rebinds on the same activity; no-op when the camera is not running.
     * Returns false when the requested lens is not available.
     */
    fun switchCamera(): Boolean {
        val activity = boundActivity ?: return false
        if (!running) {
            lensFacing = if (lensFacing == CameraSelector.LENS_FACING_FRONT) {
                CameraSelector.LENS_FACING_BACK
            } else {
                CameraSelector.LENS_FACING_FRONT
            }
            return true
        }
        val next = if (lensFacing == CameraSelector.LENS_FACING_FRONT) {
            CameraSelector.LENS_FACING_BACK
        } else {
            CameraSelector.LENS_FACING_FRONT
        }
        return try {
            val owner = activity as? LifecycleOwner ?: return false
            val p = provider ?: return false
            analysis?.let { runCatching { p.unbind(it) } }
            preview?.let { runCatching { p.unbind(it) } }
            val analysis = ImageAnalysis.Builder()
                .setTargetResolution(Size(640, 480))
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            this.analysis = analysis
            analysis.setAnalyzer(executor) { image -> onImage(image) }
            // Keep the live preview across the lens switch (Fix pass).
            val preview = Preview.Builder().build()
            this.preview = preview
            val view = previewView
            if (view != null) preview.setSurfaceProvider(view.surfaceProvider)
            val useCases: Array<UseCase> =
                if (view != null) arrayOf(preview, analysis) else arrayOf(analysis)
            p.bindToLifecycle(owner, CameraSelector.Builder().requireLensFacing(next).build(), *useCases)
            lensFacing = next
            true
        } catch (e: Exception) {
            Log.d("BadshahAwareness", "camera switch failed: ${e.message}")
            false
        }
    }

    private fun onImage(image: ImageProxy) {
        try {
            val now = System.currentTimeMillis()
            if (now - lastSentAt < 2000) return
            val jpeg = yuvToJpeg(image) ?: return
            lastSentAt = now
            _visionState.value = "seeing"
            onFrame?.invoke(Base64.encodeToString(jpeg, Base64.NO_WRAP))
            // §5.5 boss-recognition hook: same JPEG bytes, on-device only.
            // The hook never sends the frame anywhere. Honest limit (Fix
            // pass, 2026-12-03): the check itself (BossFaceCheck) is
            // PRESENCE-only — ML Kit face detection cannot do 1:1 matching
            // and there is NO enrolled Boss face-print to compare against.
            // The old comment claiming a face-print comparison was wrong.
            runCatching { bossCheckHook?.invoke(jpeg) }
        } catch (e: Exception) {
            Log.d("BadshahAwareness", "frame failed: ${e.message}")
        } finally {
            image.close()
        }
    }

    /** One-tap stop (§7.7). Unbinds only our own analysis + preview use cases. */
    fun stop() {
        running = false
        onFrame = null
        boundActivity = null
        try { analysis?.let { provider?.unbind(it) } } catch (e: Exception) { }
        try { preview?.let { provider?.unbind(it) } } catch (e: Exception) { }
        analysis = null
        preview = null
        provider = null
        _visionState.value = "off"
        _visionError.value = null
    }

    /** YUV_420_888 -> NV21 -> JPEG bytes (small, ~640x480, quality 70). */
    private fun yuvToJpeg(image: ImageProxy): ByteArray? {
        return try {
            val w = image.width
            val h = image.height
            val yPlane = image.planes[0]
            val uPlane = image.planes[1]
            val vPlane = image.planes[2]
            val ySize = yPlane.buffer.remaining()
            val uvSize = uPlane.buffer.remaining() + vPlane.buffer.remaining()
            val nv21 = ByteArray(ySize + uvSize)
            // Y plane (respect row stride).
            val yBuf = yPlane.buffer
            val yRowStride = yPlane.rowStride
            if (yRowStride == w) {
                yBuf.get(nv21, 0, ySize)
            } else {
                var dst = 0
                val row = ByteArray(w)
                for (r in 0 until h) {
                    yBuf.position(r * yRowStride)
                    yBuf.get(row, 0, w)
                    row.copyInto(nv21, dst)
                    dst += w
                }
            }
            // Interleaved VU (NV21): V first, then U, respecting pixel stride.
            // The V plane has its OWN row/pixel stride — YUV_420_888 does not
            // guarantee it shares the U plane's. Using the U strides for V
            // garbles frames on some devices.
            val uBuf = uPlane.buffer
            val vBuf = vPlane.buffer
            var dst = w * h // Y was copied compacted (w*h bytes), not ySize
            val uvH = h / 2
            val uvW = w / 2
            for (r in 0 until uvH) {
                for (c in 0 until uvW) {
                    val vIndex = r * vPlane.rowStride + c * vPlane.pixelStride
                    val uIndex = r * uPlane.rowStride + c * uPlane.pixelStride
                    if (dst >= nv21.size) break
                    if (vIndex < vBuf.limit()) nv21[dst++] = vBuf.get(vIndex)
                    if (dst >= nv21.size) break
                    if (uIndex < uBuf.limit()) nv21[dst++] = uBuf.get(uIndex)
                }
            }
            val yuv = YuvImage(nv21, ImageFormat.NV21, w, h, null)
            val out = ByteArrayOutputStream()
            if (!yuv.compressToJpeg(Rect(0, 0, w, h), 70, out)) return null
            out.toByteArray()
        } catch (e: Exception) {
            Log.d("BadshahAwareness", "yuv->jpeg failed: ${e.message}")
            null
        }
    }
}
