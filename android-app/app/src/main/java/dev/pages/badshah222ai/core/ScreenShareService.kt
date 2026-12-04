package dev.pages.badshah222ai.core

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dev.pages.badshah222ai.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Screen sharing, the honest Android way: the user taps Start, Android shows its
 * own consent dialog (MediaProjection), and only then frames are captured into
 * [frame] for the vision model. A persistent notification is visible the whole
 * time, and Stop (button, notification, or the system) ends capture instantly.
 * Nothing is captured or uploaded without that consent, ever.
 */
class ScreenShareService : Service() {
    companion object {
        val frame = MutableStateFlow<Bitmap?>(null)
        val running = MutableStateFlow(false)
        @Volatile private var lastPost = 0L

        /** §7.4: what the assistant says when a screen cannot be seen. */
        const val SECURE_BLOCKED_MESSAGE = "I cannot see this screen — the app has blocked screen capture."
        /** §7.4: true while the app in front is FLAG_SECURE (set by the
         *  A12/accessibility wiring when it detects a secure window). */
        val secureBlocked = MutableStateFlow(false)
        fun markSecureBlocked(blocked: Boolean) { secureBlocked.value = blocked }
        /** §7.3: the app label that blocked the last start attempt, if any. */
        val blockedByNeverWatch = MutableStateFlow<String?>(null)

        /**
         * §5.2 frame hook for the native Live client (Team: Live client).
         * Set by the Live team; receives a small Base64 JPEG (~640 wide,
         * quality 70) at most once per ~1.2 s, ONLY while a call is live.
         * The camera feed pauses while sharing, so the two sources never
         * collide in one video stream. Null = frames stay in [frame] only.
         * This replaces the companion app's direct call-engine reference —
         * BADSHAH has no such holder, and this service must not depend on
         * the Live team's internals.
         */
        @Volatile var onScreenFrameJpeg: ((String) -> Unit)? = null
        /** Set by the Live team: true only while a Live call is active. */
        @Volatile var liveCallActive: Boolean = false

        fun start(ctx: Context, resultCode: Int, data: Intent) {
            val i = Intent(ctx, ScreenShareService::class.java)
                .putExtra("code", resultCode).putExtra("data", data)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, ScreenShareService::class.java)) }
    }

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var thread: HandlerThread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val code = intent?.getIntExtra("code", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra("data", Intent::class.java)
        } else {
            @Suppress("DEPRECATION") intent?.getParcelableExtra("data")
        }
        // v8.1.2 Issue 2 V3: validate the projection token FIRST — a stale
        // or denied token must stop cleanly, never reach startForeground.
        if (code != Activity.RESULT_OK || data == null) { stopSelf(); return START_NOT_STICKY }

        val mpm = getSystemService(MediaProjectionManager::class.java)
        val proj = try { mpm.getMediaProjection(code, data) } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
        projection = proj
        // Android 14+ requires a registered callback before createVirtualDisplay.
        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, null)

        // v8.1.2 Issue 2 V3: the media-projection startForeground can throw
        // on a dead token — never let it kill the process.
        if (!startForegroundNotif()) { stopSelf(); return START_NOT_STICKY }

        val metrics = resources.displayMetrics
        val w = minOf(metrics.widthPixels, 1080)
        val h = (metrics.heightPixels.toLong() * w / metrics.widthPixels).toInt().coerceAtLeast(2)
        thread = HandlerThread("screen-share").apply { start() }
        val handler = Handler(thread!!.looper)

        val r = ImageReader.newInstance(w, h, android.graphics.PixelFormat.RGBA_8888, 2)
        reader = r
        r.setOnImageAvailableListener({ ir ->
            val now = System.currentTimeMillis()
            val image = ir.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                if (now - lastPost >= 1200) {
                    imageToBitmap(image, w, h)?.let { lastPost = now; frame.value = it }
                }
            } catch (e: Exception) { /* a dropped frame is fine */ } finally { image.close() }
        }, handler)

        display = proj.createVirtualDisplay(
            "badshah-screen", w, h, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, handler,
        )
        running.value = true
        return START_STICKY
    }

    private fun imageToBitmap(image: android.media.Image, w: Int, h: Int): Bitmap? {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * w
        val padded = Bitmap.createBitmap(w + rowPadding / pixelStride, h, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(buffer)
        val cropped = Bitmap.createBitmap(padded, 0, 0, w, h)
        if (cropped !== padded) padded.recycle()
        return cropped
    }

    private fun startForegroundNotif(): Boolean {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel("screen_share", "Screen share", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif: Notification = NotificationCompat.Builder(this, "screen_share")
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("BADSHAH AI — screen share chal raha hai")
            .setContentText("Tumhari screen sirf tumhare sawal par AI ko bheji jati hai. Band karne ke liye app mein Stop dabao.")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        // v8.1.2 Issue 2 V3: false = the foreground start itself failed
        // (dead token) — the caller stops the service cleanly.
        return try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(43, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else {
                startForeground(43, notif)
            }
            true
        } catch (e: Exception) { false }
    }

    override fun onDestroy() {
        running.value = false
        frame.value = null
        runCatching { display?.release() }; display = null
        runCatching { reader?.close() }; reader = null
        runCatching { projection?.stop() }; projection = null
        runCatching { thread?.quitSafely() }; thread = null
        super.onDestroy()
    }
}

/**
 * §7.4 redaction — the AI never reads a password field, OTP, or card
 * number. [redact] strips secret shapes from any screen text before it is
 * used or stored; [isSensitiveField] flags a field label that must never
 * be read at all.
 *
 * WIRING NOTE (open item, see DEV-LOG.md): this helper lives here so the
 * screen-reading path can use it, but the call site is
 * BadshahAccessibilityService.readScreen — a file outside Team C's
 * ownership. The integration team wires `redact(readScreen())` there and
 * skips `isPassword` nodes entirely (the service already sees
 * `node.isPassword`; it must never include those nodes' text).
 */
object ScreenTextRedaction {
    private val otpPattern = Regex("(?i)\\b(otp|one[- ]?time (passcode|password|code))\\b[^\\n]{0,40}")
    private val cardPattern = Regex("\\b(?:\\d[ -]?){13,19}\\b")
    private val passwordWord = Regex("(?i)password|passcode|pin\\s*(code|number)?\\s*[:=]")

    /** Returns true when a field label must never be read (password / OTP / card). */
    fun isSensitiveField(label: String): Boolean {
        val low = label.lowercase()
        return low.contains("password") || low.contains("passcode") ||
            low.contains("otp") || low.contains("one-time") ||
            low.contains("card number") || low.contains("cvv") ||
            low.contains("card pin") || low.contains("account number") ||
            // F6 (QA fix — the ONE shared-code change in this pass): a
            // bare "PIN" label is sensitive too. Word-boundary match, so
            // "shipping" / "shopping" / "mapping" do NOT match — only a
            // standalone PIN word ("PIN", "Enter PIN", "PIN code").
            Regex("\\bpin\\b").containsMatchIn(low)
    }

    /** Replaces secret shapes with "[hidden]" — never the real value. */
    fun redact(text: String): String {
        var out = text
        out = otpPattern.replace(out, "[hidden]")
        out = cardPattern.replace(out, "[hidden]")
        out = passwordWord.replace(out, "[hidden]")
        return out
    }
}
