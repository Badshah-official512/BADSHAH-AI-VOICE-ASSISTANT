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
 *
 * v9.0 Team C merge (APK-DESIGN §5.2 / §7):
 * - Consent is PER SESSION (§8): every MediaProjection session needs the
 *   system consent dialog ("Start now?" screen-cast prompt) — no one-time
 *   permanent grant, no API to skip it, no root/bypass. The UI must say so
 *   plainly; any design claiming silent always-on capture is forbidden.
 * - Three visible indicators (§7.7, all three, always): guardian dot on the
 *   orb (green = screen watch ON, in FloatingOrbService) + "Watching screen"
 *   pill in the hero (A12 screen) + this notification. One-tap stop (pill /
 *   orb / notification action below) — stopping never ends the Live call.
 * - Never-watch list (§7.3): [blockedApp] refuses to start while a listed
 *   app is in front; [AwarenessMonitor.shouldPauseNow] is also checked on
 *   every frame tick by the orb service, which stops the watch.
 * - FLAG_SECURE (§7.4): Android returns black frames for FLAG_SECURE
 *   windows itself (banking apps, password fields, DRM video). The
 *   assistant must say [SECURE_BLOCKED_MESSAGE] rather than guess what is
 *   on screen. Lock screen / incoming-call screen / system permission
 *   dialogs are never watched. [ScreenTextRedaction] redacts password /
 *   OTP / card-number text before any screen text is used.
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

        const val ACTION_STOP = "dev.pages.badshah222ai.STOP_SCREEN_SHARE"

        fun start(ctx: Context, resultCode: Int, data: Intent) {
            val i = Intent(ctx, ScreenShareService::class.java)
                .putExtra("code", resultCode).putExtra("data", data)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, ScreenShareService::class.java)) }

        /** §7.3: the never-watch list is ENFORCED — if the app in front
         *  right now is on the list, screen watch must not start.
         *  Returns the app label when blocked, null when it may start. */
        fun blockedApp(ctx: Context): String? {
            val never = EnginePrefs(ctx).screenWatchNever()
            if (never.isEmpty()) return null
            val current = AwarenessMonitor.current.value ?: return null
            return if (current.packageName in never) current.appLabel else null
        }
    }

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var thread: HandlerThread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // §7.7 one-tap stop from the notification action.
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        // §7.3: never start while a never-watch app is in front.
        blockedApp(this)?.let {
            blockedByNeverWatch.value = it
            stopSelf()
            return START_NOT_STICKY
        }
        blockedByNeverWatch.value = null
        startForegroundNotif()
        val code = intent?.getIntExtra("code", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra("data", Intent::class.java)
        } else {
            @Suppress("DEPRECATION") intent?.getParcelableExtra("data")
        }
        if (code != Activity.RESULT_OK || data == null) { stopSelf(); return START_NOT_STICKY }

        val mpm = getSystemService(MediaProjectionManager::class.java)
        val proj = try { mpm.getMediaProjection(code, data) } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
        projection = proj
        // Android 14+ requires a registered callback before createVirtualDisplay.
        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, null)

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
                    imageToBitmap(image, w, h)?.let { bmp ->
                        lastPost = now
                        // §7.4: a FLAG_SECURE window yields black frames from
                        // Android itself. Never guess at a black frame — the
                        // frame is still posted (so the UI can show the
                        // blocked message), but no text is ever read from it.
                        frame.value = bmp
                        // Integration (Team A): FLAG_SECURE detector. Sample
                        // a grid of pixels; if every sampled pixel is
                        // exactly opaque black, the share is blocked.
                        // HEURISTIC: a genuinely black screen (a dark video,
                        // a black wallpaper) can read as blocked for a
                        // frame — the flag clears itself on the next
                        // non-black frame, and the UI only ever says "I
                        // cannot see this screen", never guesses at content.
                        markSecureBlocked(isBlackFrame(bmp))
                        // Feed the frame into the Live session too, only
                        // while a call is live and only via the hook the
                        // Live team wires (see onScreenFrameJpeg). Small
                        // JPEG (~640 wide, quality 70, same as the
                        // Awareness camera frames).
                        if (liveCallActive) {
                            runCatching {
                                val hook = onScreenFrameJpeg ?: return@runCatching
                                val small = if (bmp.width > 640) Bitmap.createScaledBitmap(bmp, 640, (bmp.height.toLong() * 640 / bmp.width).toInt().coerceAtLeast(2), true) else bmp
                                val out = java.io.ByteArrayOutputStream()
                                if (small.compress(Bitmap.CompressFormat.JPEG, 70, out)) {
                                    hook(android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP))
                                }
                                if (small !== bmp) small.recycle()
                            }
                        }
                    }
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

    /**
     * FLAG_SECURE detector (§7.4, Integration Team A). Samples a 5×4 grid
     * of the frame; true only when every sampled pixel is exactly opaque
     * black (0xFF000000) — what Android itself produces for a
     * capture-blocked window. One non-black pixel clears it. A genuinely
     * black screen can false-positive for a frame; the flag clears on the
     * next non-black frame and the UI never guesses at content.
     */
    private fun isBlackFrame(bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return false
        val xs = intArrayOf(w / 6, w / 3, w / 2, 2 * w / 3, 5 * w / 6)
        val ys = intArrayOf(h / 5, 2 * h / 5, 3 * h / 5, 4 * h / 5)
        for (x in xs) for (y in ys) {
            if (bmp.getPixel(x.coerceIn(0, w - 1), y.coerceIn(0, h - 1)) != 0xFF000000.toInt()) return false
        }
        return true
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

    private fun startForegroundNotif() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel("screen_share", "Screen share", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // §7.7: one-tap stop straight from the notification. Stopping the
        // watch never ends the Live call.
        val stopIntent = Intent(this, ScreenShareService::class.java).setAction(ACTION_STOP)
        val stopPi = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif: Notification = NotificationCompat.Builder(this, "screen_share")
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("BADSHAH AI is watching your screen")
            .setContentText("Tap here to return to BADSHAH AI and stop watching instantly.")
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop watching", stopPi)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(43, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(43, notif)
        }
    }

    override fun onDestroy() {
        running.value = false
        frame.value = null
        secureBlocked.value = false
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
