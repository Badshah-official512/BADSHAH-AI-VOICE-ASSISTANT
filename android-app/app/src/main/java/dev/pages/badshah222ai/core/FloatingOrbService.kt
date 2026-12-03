package dev.pages.badshah222ai.core

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import dev.pages.badshah222ai.MainActivity
import dev.pages.badshah222ai.R
import dev.pages.badshah222ai.domain.Feeling
import dev.pages.badshah222ai.ui.character.CharState
import dev.pages.badshah222ai.ui.overlay.OverlayEmotion
import dev.pages.badshah222ai.ui.overlay.OverlayHostContent
import dev.pages.badshah222ai.ui.overlay.OverlayTranscriptLine
import dev.pages.badshah222ai.ui.overlay.OverlayUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Arrays
import java.util.Random
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The floating bubble (Boss-approved RED DOTS SPHERE, v7.9.0, 2026-11-29):
 * a small glowing red particle globe that floats over other apps once the
 * user grants the overlay permission. Tap = open the app straight into the
 * voice call; drag = move it; long-press = remove it. It never records or
 * listens by itself — it is only a shortcut the user can dismiss.
 *
 * v7.9: purana purple/teal orb + pill hata kar RED DOTS SPHERE laga diya —
 * MYRA-style green dots globe, red mein dobara banaya gaya (reference:
 * ~/workspace/v79-stage/work/splash-red/build_red_sphere.py, Fibonacci
 * sphere + jitter + twinkle). ORB form ab procedural Canvas globe hai
 * (rotate + twinkle + voice-reactive); BAR form (minimized-call form) ka
 * avatar zone sphere PNG dikhata hai; EdgeGlow sirf red hai.
 *
 * Lifecycle (unchanged): service WebView JS bridge se chalta hai —
 * micTakeover() (call start) par FloatingOrbService.start(), micRelease()
 * (call end) par FloatingOrbService.stop(). Call khud CallService /
 * WebView mein rehti hai, is service mein nahi.
 *
 * v9.0 Integration (Team A): the service ALSO hosts the Compose overlay
 * (ui/overlay OverlayBubble collapsed / OverlayPanel expanded) in a
 * WindowManager ComposeView — the primary floating UI over other apps
 * while the app is in the background. The native orb/bar/dot stay as the
 * fallback when the Compose host fails to attach (overlayHostActive).
 * The A2 ViewModel feeds the overlay (orb state, mic level, final
 * transcript lines, End-button hook); the guardian dot + one-tap stop
 * work in both the native dot and the Compose panel's dot/pill.
 */
class FloatingOrbService : Service() {
    companion object {
        @Volatile var running = false
        fun start(ctx: Context) { ctx.startService(Intent(ctx, FloatingOrbService::class.java)) }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, FloatingOrbService::class.java)) }

        // ---- v7.9.0 native-round (2026-11-30): floating FORM preference ----
        // Boss order: home screen par red-dots ORB (circle) dikhe, pill nahi.
        // Prefs file "ba_floating" (ba_* naming), key "form", values "orb"/"bar",
        // default "orb". Service onCreate() mein parhta hai; bridge likhta hai.
        // Live form sirf switchForm() (taps) aur setFormFromSettings() (Settings
        // toggle) badalta hai — applyVisibility() preference DOBARA NAHI parhta
        // (warna 600ms loop pill-avatar tap BAR->ORB ko wapas clobber kar dega).
        const val PREFS_FILE = "ba_floating"
        const val KEY_FORM = "form"
        @Volatile private var instance: FloatingOrbService? = null

        /** Settings toggle se live form badlo — service restart nahi chahiye. */
        @JvmStatic
        fun setFormFromSettings(next: Form) {
            val svc = instance ?: return
            // Bridge JS thread se call karta hai; views sirf main thread par.
            Handler(Looper.getMainLooper()).post {
                svc.form = next
                svc.applyVisibility()
            }
        }

        // ---- v7.9 VOICE LEVEL — live feed WIRED (BRIDGE-ROUND, 2026-11-30) ----
        // Call engine WebView (Gemini Live) mein hai; us ki VAD/amplitude
        // native code mein kahin nahi aati (is staged tree mein koi
        // AudioRecord / RMS / VAD level nahi hai). Is liye yahan
        // injection point banaya gaya hai: koi bhi caller
        // reportVoiceLevel(0f..1f) bhej sakta hai, aur orb + bar ki
        // waveform isi field se react karte hain.
        // WIRED 2026-11-30 (bridge round): BadshahBridge mein
        //   @JavascriptInterface fun reportVoiceLevel(level: Float) {
        //       FloatingOrbService.reportVoiceLevel(level)
        //   }
        // (MainActivity.kt:531–534) aur web side se JS (app.html:5229)
        // live amplitude ~8x/s bhejta hai. Jab reports ruk jayen
        // (>1.5 s) to neeche FALLBACK breathing pulse chalta hai.
        // NOTE: ElevenLabs mode mein speaking level synthetic hai
        // (0.5 + random*0.3 jab elAudio chalta hai) — mic real hai.
        @Volatile private var voiceLevel = 0f
        @Volatile private var lastVoiceReportAt = 0L
        /** Koi report na aaye to is waqt ke baad FALLBACK breathing shuru. */
        private const val VOICE_STALE_AFTER_MS = 1500L
        /** Live feed ke rukne par level is grace ke baad dheere dheere giray. */
        private const val VOICE_DECAY_GRACE_MS = 250L
        /** Decay time-constant (ms) — slow decay, taake awaz achanak band na ho. */
        private const val VOICE_DECAY_TAU_MS = 600.0

        /**
         * Voice loudness feed karo, 0f (khamosh) .. 1f (zor se). Fast attack /
         * slow decay: zor ki report foran asar karti hai, halki report purani
         * level ko dheere dheere neeche lati hai. Kisi bhi thread se safe hai.
         */
        @JvmStatic
        fun reportVoiceLevel(level: Float) {
            val v = level.coerceIn(0f, 1f)
            voiceLevel = if (v >= voiceLevel) v else voiceLevel * 0.85f + v * 0.15f
            lastVoiceReportAt = System.currentTimeMillis()
            // Overlay waveform level (Integration, Team A): the A2
            // ViewModel feeds this from the native Live client's level —
            // the old WebView bridge feed is gone.
            _overlayState.value = _overlayState.value.copy(level = voiceLevel)
        }

        /** Aakhri 1.5s mein koi live report aayi ho to true. */
        fun isVoiceLive(now: Long = System.currentTimeMillis()): Boolean =
            now - lastVoiceReportAt <= VOICE_STALE_AFTER_MS

        /**
         * Is frame ke liye effective voice level (0..1). Live feed ho to
         * smoothed level (rukne par pehle 250ms grace, phir slow decay);
         * feed 1.5s se khamosh ho to FALLBACK — halki breathing pulse
         * (0.16..0.44), taake globe "mara hua" na lage. FALLBACK ka matlab
         * hai live awaz nahi aa rahi; yeh jaan-boojh kar labelled hai.
         */
        fun voiceLevelNow(now: Long = System.currentTimeMillis()): Float {
            val elapsed = now - lastVoiceReportAt
            if (elapsed > VOICE_STALE_AFTER_MS) {
                // FALLBACK: koi live level nahi — sirf halki saans (breathing)
                val ph = (now % 2400L) / 2400.0 * 2 * Math.PI
                return (0.30f + 0.14f * sin(ph).toFloat()).coerceIn(0f, 1f)
            }
            if (elapsed <= VOICE_DECAY_GRACE_MS) return voiceLevel
            val decay = Math.exp(-(elapsed - VOICE_DECAY_GRACE_MS) / VOICE_DECAY_TAU_MS)
            return (voiceLevel * decay).toFloat().coerceIn(0f, 1f)
        }

        /** Service dobara start ho to purani call ka level leak na ho. */
        private fun resetVoiceLevel() {
            voiceLevel = 0f
            lastVoiceReportAt = 0L
        }

        // ---- v9.0 Team C: orb states + guardian dot (APK-DESIGN §4, §5.2) ----
        // Orb states per §4: idle / listening / speaking / thinking / emotion.
        // EMOTION carries a glow colour set from the Awareness emotion
        // detection (sadness / anger / happiness / affection). Never a face,
        // never text on the orb. The Live team / A2 screen drives this with
        // setOrbState(); the orb view reads it on its 600ms loop.
        enum class OrbState { IDLE, LISTENING, SPEAKING, THINKING, EMOTION }
        @Volatile var orbState: OrbState = OrbState.IDLE
        /** Emotion glow colour (ARGB) when orbState == EMOTION, else null. */
        @Volatile var emotionColor: Int? = null

        @JvmStatic
        fun setOrbState(state: OrbState, emotionArgb: Int? = null) {
            orbState = state
            emotionColor = if (state == OrbState.EMOTION) emotionArgb else null
            val svc = instance
            if (svc != null) {
                Handler(Looper.getMainLooper()).post {
                    svc.orb?.apply {
                        this.orbState = state
                        this.emotionColor = emotionArgb
                    }
                }
            }
            // Overlay state feed (Integration, Team A): the Compose
            // bubble/panel read the same state. EMOTION maps the ARGB
            // onto the closest OverlayEmotion glow; any other state keeps
            // the last emotion. `feeling` is NOT touched here — it is fed
            // separately by setFeeling (Fix pass), so a state change never
            // clears the current feeling.
            val cur = _overlayState.value
            val mappedEmotion = if (state == OrbState.EMOTION) {
                OverlayEmotion.entries.firstOrNull { it.glow.toArgb() == emotionArgb }
                    ?: OverlayEmotion.NONE
            } else cur.emotion
            _overlayState.value = cur.copy(
                charState = when (state) {
                    OrbState.IDLE -> CharState.Idle
                    OrbState.LISTENING -> CharState.Listening
                    OrbState.SPEAKING -> CharState.Speaking
                    OrbState.THINKING -> CharState.Thinking
                    OrbState.EMOTION -> cur.charState
                },
                emotion = mappedEmotion,
                listening = state == OrbState.LISTENING,
            )
        }

        // ---- v9.0 Integration (Team A): Compose overlay state ----
        // The shared OverlayUiState the WindowManager ComposeView reads
        // (ui/overlay OverlayBubble/OverlayPanel). Fed by the A2 ViewModel
        // during a call (orb state, mic level, final transcript lines,
        // feeling via setFeeling — Fix pass) and by applyVisibility
        // (screenWatchOn). Without a feeling the glow falls back to the
        // Awareness emotion / red default, as the composables handle.
        private val _overlayState = MutableStateFlow(OverlayUiState())
        val overlayState: StateFlow<OverlayUiState> = _overlayState

        /** True when the Compose overlay host attached (see onCreate). */
        @Volatile var overlayHostActive = false
            private set

        /** The Compose overlay is the primary floating UI in v9.0. */
        private const val USE_COMPOSE_OVERLAY = true

        /** End-button hook: set by the A2 ViewModel while a call is live
         *  (→ VoiceCallViewModelV9.endCall()); null when no call is live,
         *  in which case the panel's End button opens the app instead. */
        @Volatile var onEndCallRequested: (() -> Unit)? = null

        /** Appends one final transcript line to the overlay panel (max 20,
         *  newest last in the flow; the panel sorts newest-first). Called
         *  by the A2 ViewModel for final turns only. */
        @JvmStatic
        fun pushTranscript(role: String, text: String) {
            val clean = text.trim()
            if (clean.isEmpty()) return
            val cur = _overlayState.value
            val last = cur.transcript.lastOrNull()
            if (last?.who == role && last.text == clean) return
            _overlayState.value = cur.copy(
                transcript = (cur.transcript + OverlayTranscriptLine(role, clean)).takeLast(20),
            )
        }

        /** Collapse / expand the overlay panel (bubble tap / scrim / handle). */
        @JvmStatic
        fun setOverlayExpanded(expanded: Boolean) {
            _overlayState.value = _overlayState.value.copy(expanded = expanded)
        }

        /**
         * Team F feeling feed (Fix pass, 2026-12-03): the A2 ViewModel maps
         * NativeLiveClient.currentFeeling here on every turn end; the
         * bubble/panel glow follows the feeling (OrbEmotions) instead of
         * falling back to the Awareness emotion / red default. Null clears
         * it (call ended). Replaces the old "feeling stays null (Team F
         * owns it)" note — the feed is now wired.
         */
        @JvmStatic
        fun setFeeling(feeling: Feeling?) {
            _overlayState.value = _overlayState.value.copy(feeling = feeling)
        }

        /**
         * One-tap stop (§7.7): stops screen watch AND the Awareness camera
         * instantly. Stopping never ends the Live call — the call runs in
         * CallService / the Live client, not in these services. Called from
         * the "Watching screen" pill, the orb guardian dot, and the
         * screen-watch notification.
         */
        @JvmStatic
        fun stopWatch(ctx: Context) {
            runCatching { ScreenShareService.stop(ctx) }
            runCatching { AwarenessCamera.stop() }
            setOrbState(OrbState.IDLE)
        }
    }

    private var wm: WindowManager? = null
    private var orb: AgenticOrbView? = null
    private var bar: PillBarView? = null
    private var glow: EdgeGlowView? = null
    // v9.0 Integration (Team A): Compose overlay host (§4) — the
    // ComposeView + its LifecycleOwner (a Service has none). See onCreate.
    private var overlayView: ComposeView? = null
    private var overlayLifecycle: LifecycleRegistry? = null
    // v9.0 Team C (§5.2 / §7.7): guardian dot — a green dot on the orb means
    // screen watch is ON. One of the three mandatory visible indicators
    // (guardian dot + "Watching screen" pill + notification). Tap the dot =
    // one-tap stop of the watch (call continues). BADSHAH keeps its red orb;
    // the companion app's dot field is NOT ported.
    private var guardianDot: View? = null

    // v7.8: do forms — circular ORB (red particle globe) aur horizontal
    // pill BAR (ref-2, minimized-call form). v7.9.0 native-round: minimize par
    // form AB BAR par force NAHI hota (line 139 hata di) — form wahi rehta hai
    // jo hai; default ORB hai (prefs "ba_floating", key "form"). Bar ke avatar
    // hisse par tap karne se wapas ORB form aa jata hai (sirf live form,
    // preference nahi badalti). Sirf ek form ek waqt mein dikhta hai.
    // Public (not private) so the bridge in MainActivity (same module) can pass
    // it to setFormFromSettings(); a public @JvmStatic fn taking a private type
    // would be an exposure error under explicit-API checks.
    enum class Form { ORB, BAR }
    @Volatile private var form = Form.ORB
    @Volatile private var wasForeground = true

    private fun applyVisibility() {
        // v7.2: app khud saamne ho to floating element chhupao — sirf doosri apps ke upar dikhao
        // v7.9.0 native-round: minimize par form force NAHI hota (purani line 139
        // "if (wasForeground && !fg) form = Form.BAR" HATA DI GAYI) — home screen
        // par wahi form dikhta hai jo stored/live hai (default ORB). applyVisibility
        // preference dobara nahi parhta, taake pill-avatar tap clobber na ho.
        val fg = MainActivity.appInForeground
        wasForeground = fg
        // v9.0 Integration (Team A): the Compose overlay is the primary
        // floating UI when its host attached; the native orb/bar/dot show
        // only as its fallback (overlayHostActive false). The edge glow
        // stays in both cases — it has no Compose equivalent.
        val showOverlay = !fg && overlayHostActive
        overlayView?.visibility = if (showOverlay) View.VISIBLE else View.GONE
        orb?.visibility = if (!fg && form == Form.ORB && !overlayHostActive) View.VISIBLE else View.GONE
        bar?.visibility = if (!fg && form == Form.BAR && !overlayHostActive) View.VISIBLE else View.GONE
        glow?.visibility = if (fg) View.GONE else View.VISIBLE
        // v9.0 Team C (§5.2): guardian dot visible only while screen watch
        // is actually running and the app is not in front. It is driven by
        // ScreenShareService.running (the service itself), never by a
        // stored preference — a stuck ON is a fail. (Hidden when the
        // Compose overlay is active — the bubble/panel carry their own
        // guardian dots then.)
        guardianDot?.visibility = if (!fg && ScreenShareService.running.value && !overlayHostActive) View.VISIBLE else View.GONE
        // Overlay state feed: screen-watch flag (guardian dot + pill) and
        // collapse the panel when the app comes back to the front.
        _overlayState.value = _overlayState.value.copy(
            screenWatchOn = ScreenShareService.running.value,
            expanded = if (fg) false else _overlayState.value.expanded,
        )
        // v9.0 Team C (§4): push the current orb state into the view.
        orb?.apply {
            orbState = Companion.orbState
            emotionColor = Companion.emotionColor
        }
        // v9.0 Team C (§7.3): never-watch pause — if the app in front is on
        // the never-watch list, stop the watch and say so via the dot going
        // away. The A12 screen shows the pause message.
        if (ScreenShareService.running.value && AwarenessMonitor.shouldPauseNow() != null) {
            stopWatch(this)
        }
    }

    private fun switchForm(next: Form) {
        form = next
        applyVisibility()
    }

    private fun openApp() {
        val i = Intent(this, MainActivity::class.java)
            .putExtra("EXTRA_WAKE", "1")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        startActivity(i)
    }

    private val visHandler = Handler(Looper.getMainLooper())
    private val visLoop = object : Runnable {
        override fun run() {
            applyVisibility()
            visHandler.postDelayed(this, 600)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        resetVoiceLevel()
        // v7.9.0 native-round: stored form parho (default "orb" = red-dots circle).
        form = if (getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
                .getString(KEY_FORM, "orb") == "bar") Form.BAR else Form.ORB
        instance = this
        wm = getSystemService(WindowManager::class.java)
        // v7.9: ORB 76dp se 96dp — globe chhoti size par parha nahi jata tha.
        // Drag / tap / long-press handlers wahi purane hain.
        val sizePx = (96 * resources.displayMetrics.density).toInt()
        // v7.9: R.drawable.orb_character AB HATAYA GAYA — staged res tree mein
        // woh drawable maujood hi nahi tha (res mein sirf ic_launcher_fg.png
        // aur red_dots_sphere.png hain), is liye purana code hamesha null bitmap
        // par dark disc dikhata tha. Orb ko ab kisi bitmap ki zaroorat nahi
        // (procedural globe hai); sphere PNG sirf BAR ke avatar ke liye hai.
        // 1080px asset ko inSampleSize=4 se 270px par decode karo — 46dp
        // avatar ke liye kaafi tez (sharp) hai aur ~0.3MB leta hai, poora
        // 4.6MB bitmap rakhne ke bajaye (phone halka rakho).
        val sphereBmp = runCatching {
            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
            BitmapFactory.decodeResource(resources, R.drawable.red_dots_sphere, opts)
        }.getOrNull()
        val iv = AgenticOrbView(this).apply { contentDescription = "BADSHAH AI" }
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            sizePx, sizePx, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; x = 0; y = (54 * resources.displayMetrics.density).toInt() }

        var downX = 0; var downY = 0; var startX = 0; var startY = 0; var downAt = 0L
        iv.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX.toInt(); downY = e.rawY.toInt(); startX = params.x; startY = params.y; downAt = System.currentTimeMillis(); true }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (e.rawX.toInt() - downX); params.y = startY + (e.rawY.toInt() - downY)
                    runCatching { wm?.updateViewLayout(v, params) }; true
                }
                MotionEvent.ACTION_UP -> {
                    val moved = Math.abs(e.rawX.toInt() - downX) + Math.abs(e.rawY.toInt() - downY)
                    if (moved < 12) {
                        if (System.currentTimeMillis() - downAt > 600) {
                            stopSelf() // long-press removes the orb — CALL KHATAM NAHI HOTI (neeche note)
                        } else {
                            openApp()
                        }
                    }
                    true
                }
                else -> false
            }
        }
        orb = iv
        runCatching { wm?.addView(iv, params) }

        // v7.8 (ref-2): horizontal pill bar — minimized-call form. Same drag /
        // tap-to-restore / long-press-remove behaviour as the orb; tap on the
        // left avatar zone collapses the bar back to the circular orb form.
        // NOTE: is service ko call ka state maloom nahi hota (CallService koi
        // static flag nahi deta aur naya IPC nahi banaya gaya), is liye bar ki
        // status line "Tap to talk" rehti hai.
        // LONG-PRESS NOTE (verified): stopSelf() sirf is FloatingOrbService ko
        // band karta hai — overlay hat jata hai. Call CallService (alag
        // foreground service) + MainActivity ke WebView / Gemini Live socket
        // mein chalti hai, jinhein stopSelf() chhoota hi nahi; is liye
        // long-press se bubble gayab hota hai, call nahi kat-ti. Wapas aane
        // ke liye app icon ya CallService ki notification se app kholo.
        val density = resources.displayMetrics.density
        val barW = minOf((312 * density).toInt(), resources.displayMetrics.widthPixels - (24 * density).toInt())
        val barH = (68 * density).toInt()
        val bv = PillBarView(this, sphereBmp).apply { contentDescription = "Ask BADSHAH AI" }
        val barParams = WindowManager.LayoutParams(
            barW, barH, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; x = 0; y = (54 * density).toInt() }
        var bDownX = 0; var bDownY = 0; var bStartX = 0; var bStartY = 0; var bDownAt = 0L
        bv.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { bDownX = e.rawX.toInt(); bDownY = e.rawY.toInt(); bStartX = barParams.x; bStartY = barParams.y; bDownAt = System.currentTimeMillis(); true }
                MotionEvent.ACTION_MOVE -> {
                    barParams.x = bStartX + (e.rawX.toInt() - bDownX); barParams.y = bStartY + (e.rawY.toInt() - bDownY)
                    runCatching { wm?.updateViewLayout(v, barParams) }; true
                }
                MotionEvent.ACTION_UP -> {
                    val moved = Math.abs(e.rawX.toInt() - bDownX) + Math.abs(e.rawY.toInt() - bDownY)
                    if (moved < 12) {
                        if (System.currentTimeMillis() - bDownAt > 600) {
                            stopSelf() // long-press removes the bar (orb wala hi rule — call nahi kat-ti)
                        } else if (e.x < 64 * density) {
                            switchForm(Form.ORB) // avatar zone tap = chhota orb form
                        } else {
                            openApp() // baqi har tap = app restore / call par wapas
                        }
                    }
                    true
                }
                else -> false
            }
        }
        bv.visibility = View.GONE
        bar = bv
        runCatching { wm?.addView(bv, barParams) }
        // v7.9: red edge glow — call ke doran poori screen ke kinaron par
        // roshni, app background mein ho tab bhi rehti hai (service sirf
        // call ke doran chalti hai). Sirf red shades, koi blue/green/purple nahi.
        val gv = EdgeGlowView(this)
        val gParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        glow = gv
        runCatching { wm?.addView(gv, gParams) }
        // v9.0 Team C (§5.2 / §7.7): guardian dot — green 14dp dot, top-right
        // of the orb, shown only while screen watch runs. Tap = one-tap stop
        // of the watch (the call keeps going). Green #22C55E per §1.
        val gDot = View(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(Color.rgb(34, 197, 94))
                setStroke((2 * density).toInt(), Color.WHITE)
            }
            contentDescription = "Screen watch is on — tap to stop watching"
            visibility = View.GONE
        }
        guardianDot = gDot
        val gdParams = WindowManager.LayoutParams(
            (14 * density).toInt(), (14 * density).toInt(), type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; x = (34 * density).toInt(); y = (54 * density).toInt() }
        gDot.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_UP) {
                stopWatch(this)
                true
            } else true
        }
        runCatching { wm?.addView(gDot, gdParams) }
        // v9.0 Integration (Team A): Compose overlay host (§4) —
        // OverlayBubble (collapsed) / OverlayPanel (expanded) in a
        // WindowManager ComposeView, the primary floating UI over other
        // apps. A Service is NOT a LifecycleOwner, so the view gets its
        // own LifecycleRegistry (CREATED → RESUMED here, DESTROYED in
        // onDestroy). Touches outside the bubble/panel are returned
        // unconsumed by Compose and fall through to the app below. If
        // anything here throws, overlayHostActive stays false and the
        // native orb/bar/dot above keep working as the fallback.
        if (USE_COMPOSE_OVERLAY) {
            try {
                val owner = object : LifecycleOwner {
                    val registry = LifecycleRegistry(this)
                    override val lifecycle: Lifecycle get() = registry
                }
                overlayLifecycle = owner.registry
                val cv = ComposeView(this)
                cv.setViewTreeLifecycleOwner(owner)
                cv.setContent {
                    val state by overlayState.collectAsState()
                    OverlayHostContent(
                        state = state,
                        onExpand = { setOverlayExpanded(true) },
                        onCollapse = { setOverlayExpanded(false) },
                        onMicClick = { openApp() },
                        onEndClick = { onEndCallRequested?.invoke() ?: openApp() },
                        onStopWatch = { stopWatch(this@FloatingOrbService) },
                        // Fix pass (2026-12-03): long-press dismisses the
                        // Compose bubble, same as the native orb/bar —
                        // stopSelf() removes the overlay only; a live call
                        // keeps going (the native long-press rule).
                        onDismiss = { stopSelf() },
                    )
                }
                val oParams = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT,
                )
                wm?.addView(cv, oParams)
                overlayView = cv
                overlayLifecycle?.currentState = Lifecycle.State.RESUMED
                overlayHostActive = true
            } catch (e: Exception) {
                overlayHostActive = false
            }
        }
        running = true
        visHandler.post(visLoop)
    }

    override fun onDestroy() {
        visHandler.removeCallbacks(visLoop)
        glow?.stopAnim()
        orb?.stopAnim()
        bar?.stopAnim()
        overlayLifecycle?.currentState = Lifecycle.State.DESTROYED
        overlayView?.let { runCatching { wm?.removeView(it) } }
        overlayView = null
        overlayLifecycle = null
        overlayHostActive = false
        glow?.let { runCatching { wm?.removeView(it) } }
        orb?.let { runCatching { wm?.removeView(it) } }
        bar?.let { runCatching { wm?.removeView(it) } }
        guardianDot?.let { runCatching { wm?.removeView(it) } }
        glow = null
        bar = null
        orb = null; guardianDot = null; running = false
        instance = null
        resetVoiceLevel()
        super.onDestroy()
    }
}

/**
 * v7.9 pill bar (red theme): horizontal floating bar with a red neon glow
 * border — left mein sphere PNG (circle-cropped) avatar, "Ask BADSHAH AI" +
 * status line "Tap to talk", aik animated RED waveform (orb wali hi voice
 * level se chalta hai — FloatingOrbService.voiceLevelNow), aur right par do
 * round buttons (mic = deep red fill, keyboard = dark red + red outline;
 * glyphs canvas strokes se). Status line "Tap to talk" hi rehti hai: is
 * service ko call ka state maloom nahi hota (see service note).
 * Drawn on the same 40 ms tick style as the orb; no behaviour lives here —
 * drag / tap / long-press are handled by the service's touch listener.
 */
class PillBarView(ctx: Context, private val sphereBmp: Bitmap?) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val sd = ctx.resources.displayMetrics.scaledDensity
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.argb(238, 26, 5, 8) }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.8f * d; color = Color.argb(235, 255, 46, 69)
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f * d; color = Color.argb(230, 255, 46, 69)
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 14.5f * sd; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 255, 183, 197); textSize = 11.5f * sd
    }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = Color.rgb(255, 46, 69); strokeWidth = 3.2f * d
    }
    private val micFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.rgb(196, 0, 32) }
    private val micRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.2f * d; color = Color.argb(230, 255, 46, 69)
    }
    private val kbFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.argb(255, 26, 6, 9) }
    private val kbStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.4f * d; color = Color.argb(220, 255, 46, 69)
    }
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = Color.WHITE; strokeWidth = 1.7f * d
    }
    private val glyphFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.WHITE }
    private val rect = RectF()
    private val clip = Path()
    private var animOn = false
    private val tick = object : Runnable {
        override fun run() { invalidate(); if (animOn) handler.postDelayed(this, 40) }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); animOn = true; handler.post(tick) }
    override fun onDetachedFromWindow() { stopAnim(); super.onDetachedFromWindow() }
    fun stopAnim() { animOn = false; handler.removeCallbacks(tick) }

    private fun drawMicGlyph(canvas: Canvas, cx: Float, cy: Float) {
        // mic body
        rect.set(cx - 3.4f * d, cy - 8f * d, cx + 3.4f * d, cy + 1.5f * d)
        canvas.drawRoundRect(rect, 3.4f * d, 3.4f * d, glyphFill)
        // cradle arc + stem + base
        rect.set(cx - 6.4f * d, cy - 5.5f * d, cx + 6.4f * d, cy + 7.5f * d)
        canvas.drawArc(rect, 20f, 140f, false, glyphPaint)
        canvas.drawLine(cx, cy + 7.5f * d, cx, cy + 10.5f * d, glyphPaint)
        canvas.drawLine(cx - 4.5f * d, cy + 10.5f * d, cx + 4.5f * d, cy + 10.5f * d, glyphPaint)
    }

    private fun drawKeyboardGlyph(canvas: Canvas, cx: Float, cy: Float) {
        rect.set(cx - 9.5f * d, cy - 6.5f * d, cx + 9.5f * d, cy + 6.5f * d)
        canvas.drawRoundRect(rect, 2.5f * d, 2.5f * d, glyphPaint)
        // key dots: top row of 4, bottom row of 3 + spacebar
        for (i in 0..3) canvas.drawCircle(cx + (i - 1.5f) * 4.4f * d, cy - 2.8f * d, 0.9f * d, glyphFill)
        for (i in 0..2) canvas.drawCircle(cx + (i - 1f) * 4.4f * d, cy + 0.8f * d, 0.9f * d, glyphFill)
        rect.set(cx - 4.6f * d, cy + 3.4f * d, cx + 4.6f * d, cy + 4.6f * d)
        canvas.drawRoundRect(rect, 1.2f * d, 1.2f * d, glyphFill)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cy = h / 2f
        val now = System.currentTimeMillis()
        val pulse = (sin((now % 2400) / 2400.0 * 2 * Math.PI).toFloat() + 1f) / 2f // 0..1 breathing
        // Orb wali hi voice level — live ho to asal awaz, warna FALLBACK breathing
        val level = FloatingOrbService.voiceLevelNow(now)
        val radius = h / 2f - 2f * d

        // red neon glow (breathing) + body + border
        rect.set(3f * d, 3f * d, w - 3f * d, h - 3f * d)
        glowPaint.color = Color.argb((40 + pulse * 50).toInt(), 243, 18, 46); glowPaint.strokeWidth = 7f * d
        canvas.drawRoundRect(rect, radius, radius, glowPaint)
        canvas.drawRoundRect(rect, radius, radius, bgPaint)
        canvas.drawRoundRect(rect, radius, radius, borderPaint)

        // left: round sphere PNG (centre-cut) — bitmap na mile to dark red disc
        val avCx = 32f * d; val avR = 23f * d
        val bmp = sphereBmp
        if (bmp != null) {
            clip.reset(); clip.addCircle(avCx, cy, avR, Path.Direction.CW)
            canvas.save(); canvas.clipPath(clip)
            val scale = maxOf((avR * 2) / bmp.width, (avR * 2) / bmp.height)
            val dw = bmp.width * scale; val dh = bmp.height * scale
            canvas.drawBitmap(bmp, avCx - dw / 2f, cy - dh / 2f, null)
            canvas.restore()
        } else {
            canvas.drawCircle(avCx, cy, avR, kbFill)
        }
        canvas.drawCircle(avCx, cy, avR + 0.8f * d, ringPaint)

        // text column
        val textX = 63f * d
        canvas.drawText("Ask BADSHAH AI", textX, cy - 3.5f * d, titlePaint)
        canvas.drawText("Tap to talk", textX, cy + 13.5f * d, statusPaint)

        // right: two round buttons (keyboard, then mic nearest the edge)
        val btnR = 17f * d
        val micCx = w - 25f * d
        val kbCx = micCx - 2 * btnR - 8f * d
        canvas.drawCircle(kbCx, cy, btnR, kbFill)
        canvas.drawCircle(kbCx, cy, btnR, kbStroke)
        drawKeyboardGlyph(canvas, kbCx, cy)
        canvas.drawCircle(micCx, cy, btnR, micFill)
        canvas.drawCircle(micCx, cy, btnR, micRing)
        drawMicGlyph(canvas, micCx, cy)

        // waveform: 5 small vertical bars between text and buttons.
        // Height = voice level se chalti hai (live awaz par unchi/neeche,
        // FALLBACK mein halki breathing) + halki sine shimmer.
        val waveCx = kbCx - btnR - 16f * d
        for (i in 0..4) {
            val ph = (now % 900) / 900.0 * 2 * Math.PI + i * 0.9
            val bh = (4.5f + 11f * level * (0.55f + 0.45f * sin(ph).toFloat()) + 2.5f * sin(ph).toFloat()) * d
            val x = waveCx + (i - 2) * 6.4f * d
            canvas.drawLine(x, cy - bh / 2f, x, cy + bh / 2f, wavePaint)
        }
    }
}

/**
 * v7.9 RED DOTS SPHERE (Boss-approved, 2026-11-29): purana purple neon
 * ring + gold arch + teal/purple orbits HATAYE GAYE. Ab ORB form aik
 * procedural red particle globe hai — reference render
 * (build_red_sphere.py) ki tarah Fibonacci sphere, magar phone halka
 * rakhne ke liye sirf ~300 points (reference ke 950 nahi), 40ms tick
 * (~25fps, pehle jaisa), points aik dafa precompute, Paint reuse, onDraw
 * mein koi allocation nahi (sort ke liye pehle se bana LongArray).
 *
 * Kaise banta hai (per frame):
 *  - Y-axis rotation, 10s mein aik poora chakkar (GIF ~2.6s mein ghoomta
 *    hai — woh 96dp bubble par chakkar kha jata, is liye slow rakha);
 *    0.42 rad X-tilt taake globe 3D lage (reference jaisa).
 *  - Har dot ki depth (z) se size + alpha: saamne wale bade/chamakdar,
 *    peeche wale chhote/madham; white-hot core saamne, deep red peeche.
 *  - Twinkle: har dot ka apna phase, ~2.4s cycle (reference ke PHASE jaisa).
 *  - Voice-reactive: FloatingOrbService.voiceLevelNow() se globe halka
 *    phoolta hai aur dots bade/chamakdar hote hain; khamoshi par chhote/
 *    madham. Live feed na ho to FALLBACK breathing (report mein dekho).
 *  - Globe ke neeche 9 chhoti red droplets girti hain (reference ki red
 *    rain ka ishara — poori rain field 96dp mein nahi sama sakti).
 *  - Gold arch HATA DIYA GAYA: sunehri arch laal dots ke upar atakti thi
 *    aur globe se takrati thi — coordinator ke faisle ke mutabiq clash
 *    par drop karna tha, is liye koi gold nahi rakha.
 */
class AgenticOrbView(ctx: Context) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density

    // v9.0 Team C (§4): orb state + emotion glow colour, driven by
    // FloatingOrbService.setOrbState(). EMOTION tints the halo with the
    // detected emotion's colour; THINKING draws a rotating gold arc.
    @Volatile var orbState: FloatingOrbService.Companion.OrbState = FloatingOrbService.Companion.OrbState.IDLE
    @Volatile var emotionColor: Int? = null

    // Palette — Royal Red theme. Sirf red + white-hot cores; koi purple,
    // blue, teal ya green nahi. Gold bhi nahi (arch wali wajah, upar dekho).
    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL; color = Color.argb(150, 10, 2, 3)
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.5f * d; color = Color.argb(170, 255, 46, 69)
    }
    // v9.0 Team C (§4): rotating gold arc for the THINKING state.
    private val thinkingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.5f * d; strokeCap = Paint.Cap.ROUND; color = Color.rgb(246, 196, 69)
    }
    private val rainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = 1.6f * d
    }
    private val rainDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    // ---- Precomputed sphere (aik dafa, onDraw mein dobara nahi banta) ----
    private val pointCount = 300
    private val px0 = FloatArray(pointCount)
    private val py0 = FloatArray(pointCount)
    private val pz0 = FloatArray(pointCount)
    private val twinklePhase = FloatArray(pointCount)
    // Per-frame working arrays (reuse — allocation nahi)
    private val rotX = FloatArray(pointCount)
    private val rotY = FloatArray(pointCount)
    private val depthArr = FloatArray(pointCount)
    private val sortKeys = LongArray(pointCount)
    // Rain droplets (9 streaks, deterministic — seed 222, reference jaisa)
    private val rainCount = 9
    private val rainXFrac = FloatArray(rainCount) // globe radius ka fraction (-0.8..0.8)
    private val rainSpeed = FloatArray(rainCount) // cycle ms
    private val rainPhase = FloatArray(rainCount) // 0..1 offset
    private val rainLen = FloatArray(rainCount) // dp mein lambai

    private val startAt = System.currentTimeMillis()
    private var animOn = false
    private val tick = object : Runnable {
        override fun run() { invalidate(); if (animOn) handler.postDelayed(this, 40) }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); animOn = true; handler.post(tick) }
    override fun onDetachedFromWindow() { stopAnim(); super.onDetachedFromWindow() }
    fun stopAnim() { animOn = false; handler.removeCallbacks(tick) }

    init {
        // Fibonacci sphere (golden angle) + halki jitter, taake regular
        // grid na lage — wahi math jo build_red_sphere.py mein hai.
        val rnd = Random(222L)
        val goldenAngle = Math.PI * (3.0 - Math.sqrt(5.0))
        for (i in 0 until pointCount) {
            val y = 1.0 - (i.toDouble() / (pointCount - 1)) * 2.0
            val r = Math.sqrt(maxOf(0.0, 1.0 - y * y))
            val th = goldenAngle * i
            var x = cos(th) * r + rnd.nextGaussian() * 0.03
            var yy = y + rnd.nextGaussian() * 0.03
            var z = sin(th) * r + rnd.nextGaussian() * 0.03
            val len = Math.sqrt(x * x + yy * yy + z * z)
            px0[i] = (x / len).toFloat()
            py0[i] = (yy / len).toFloat()
            pz0[i] = (z / len).toFloat()
            twinklePhase[i] = (rnd.nextFloat() * 2 * Math.PI).toFloat()
        }
        for (i in 0 until rainCount) {
            rainXFrac[i] = (rnd.nextFloat() * 1.6f - 0.8f)
            rainSpeed[i] = 1400f + rnd.nextFloat() * 800f
            rainPhase[i] = rnd.nextFloat()
            rainLen[i] = (3.5f + (i % 3) * 1.5f) * d
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h * 0.47f // globe halka upar, taake neeche rain ki jagah bache
        val now = System.currentTimeMillis()
        val elapsed = now - startAt
        val pulse = (sin((now % 2400) / 2400.0 * 2 * Math.PI).toFloat() + 1f) / 2f // 0..1 breathing
        val level = FloatingOrbService.voiceLevelNow(now) // live awaz, ya FALLBACK breathing

        val baseR = min(w, h) * 0.40f
        val globeR = baseR * (1f + 0.05f * level) // awaz par globe halka phoolta hai

        // Dark disc (kisi bhi wallpaper par dots parhe jayein) + breathing red halo
        canvas.drawCircle(cx, cy, globeR + 4f * d, discPaint)
        // v9.0 Team C (§4 EMOTION): the halo takes the emotion colour when
        // set; otherwise the usual red. Never a face, never text on the orb.
        val emo = emotionColor
        if (emo != null) {
            haloPaint.color = Color.argb((26 + (pulse * 20 + level * 55).toInt()).coerceIn(0, 255), Color.red(emo), Color.green(emo), Color.blue(emo))
        } else {
            haloPaint.color = Color.argb((26 + (pulse * 20 + level * 55).toInt()).coerceIn(0, 255), 243, 18, 46)
        }
        canvas.drawCircle(cx, cy, globeR * 1.12f, haloPaint)

        // Rotation: Y-axis, 10s per revolution; 0.42 rad X-tilt (reference jaisa)
        val angle = (elapsed % 10000L) / 10000.0 * 2 * Math.PI
        val ca = cos(angle); val sa = sin(angle)
        val tilt = 0.42; val ct = cos(tilt); val st = sin(tilt)
        val twBase = (now % 2400L) / 2400.0 * 2 * Math.PI
        val dotScale = 1f + 0.45f * level
        for (i in 0 until pointCount) {
            val x = px0[i].toDouble(); val y = py0[i].toDouble(); val z = pz0[i].toDouble()
            val xr = x * ca + z * sa
            val zr = -x * sa + z * ca
            val yr = y * ct - zr * st
            val zr2 = y * st + zr * ct
            val depth = ((zr2 + 1.0) / 2.0).toFloat() // 0 peeche .. 1 saamne
            rotX[i] = (cx + xr * globeR).toFloat()
            rotY[i] = (cy - yr * globeR).toFloat()
            depthArr[i] = depth
            // Back-to-front order: pehle se bana LongArray sort karo
            // (depth key upar 32 bits, index neeche — koi allocation nahi)
            sortKeys[i] = ((depth * 1_000_000f).toLong() shl 32) or (i.toLong() and 0xffffffffL)
        }
        Arrays.sort(sortKeys)

        for (k in sortKeys) {
            val i = (k and 0xffffffffL).toInt()
            val depth = depthArr[i]
            val twk = 0.55f + 0.45f * sin(twBase + twinklePhase[i]).toFloat()
            val radius = (0.9f + depth * 2.0f) * d * 0.55f * dotScale
            if (radius < 0.4f * d) continue
            // Soft red glow (sirf saamne wale dots par zyada) + hot core
            val glowAlpha = ((26 + 70 * depth) * twk * (0.6f + 0.4f * level)).toInt().coerceIn(0, 255)
            glowPaint.color = Color.rgb(243, 18, 46)
            glowPaint.alpha = glowAlpha
            canvas.drawCircle(rotX[i], rotY[i], radius * 2.3f, glowPaint)
            val coreAlpha = ((70 + 170 * depth) * twk * (0.65f + 0.35f * level)).toInt().coerceIn(0, 255)
            corePaint.color = when {
                depth > 0.72f -> Color.rgb(255, 242, 244) // white-hot core (reference jaisa)
                depth > 0.4f -> Color.rgb(255, 46, 69) // bright red
                else -> Color.rgb(196, 0, 32) // deep red, peeche
            }
            corePaint.alpha = coreAlpha
            canvas.drawCircle(rotX[i], rotY[i], radius, corePaint)
        }

        // Thin bright-red ring — globe ki edge busy wallpaper par bhi nazar aaye
        canvas.drawCircle(cx, cy, globeR + 1.5f * d, ringPaint)

        // v9.0 Team C (§4 THINKING): slow 2.4s pulse is the breathing above;
        // the rotating gold arc (3s linear) marks the thinking state.
        if (orbState == FloatingOrbService.Companion.OrbState.THINKING) {
            val rot = ((now - startAt) % 3000L) / 3000f * 360f
            val arcRect = RectF(cx - globeR - 4f * d, cy - globeR - 4f * d, cx + globeR + 4f * d, cy + globeR + 4f * d)
            canvas.drawArc(arcRect, rot, 120f, false, thinkingPaint)
        }

        // Red rain: globe ke neeche girti chhoti droplets (reference ka ishara)
        val rainTop = cy + globeR + 2f * d
        val rainRange = h - rainTop - 2f * d
        if (rainRange > 4f * d) {
            for (i in 0 until rainCount) {
                val frac = ((elapsed % rainSpeed[i].toLong()) / rainSpeed[i] + rainPhase[i]) % 1f
                val rx = cx + rainXFrac[i] * globeR
                val ry = rainTop + frac * rainRange
                val fade = 1f - frac * 0.7f
                val alpha = ((90 + (i % 4) * 30) * fade).toInt().coerceIn(0, 255)
                rainPaint.color = Color.rgb(255, 46, 69)
                rainPaint.alpha = alpha
                canvas.drawLine(rx, ry, rx, ry + rainLen[i], rainPaint)
                rainDotPaint.color = Color.rgb(255, 120, 130)
                rainDotPaint.alpha = alpha
                canvas.drawCircle(rx, ry + rainLen[i], 1.1f * d, rainDotPaint)
            }
        }
    }
}

/**
 * Screen ke kinaron par "energy border" — v7.9 mein SIRF RED: halki red
 * base roshni ke upar do chamakti dum-daar dharaein (comets) mukhalif
 * simton mein safar karti hain — aik bright-red -> deep-red, dusri
 * red-pink -> bright-red. Purana blue/green/purple colors array aur
 * purple/blue + green comets HATAYE GAYE. Structure + 50ms tick wahi hai.
 */
class EdgeGlowView(ctx: Context) : View(ctx) {
    private val density = ctx.resources.displayMetrics.density
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rect = RectF()
    private val colors = intArrayOf(
        Color.rgb(255, 46, 69), Color.rgb(196, 0, 32),
        Color.rgb(255, 120, 130), Color.rgb(140, 4, 20),
    )
    private var startAt = System.currentTimeMillis()
    private val tick = object : Runnable {
        override fun run() { invalidate(); if (animOn) handler.postDelayed(this, 50) }
    }
    private var animOn = false
    init { alpha = 0.95f }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); animOn = true; handler.post(tick) }
    override fun onDetachedFromWindow() { stopAnim(); super.onDetachedFromWindow() }
    fun stopAnim() { animOn = false; handler.removeCallbacks(tick) }

    private fun lerpColor(c1: Int, c2: Int, f: Float): Int = Color.rgb(
        (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * f).toInt(),
        (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * f).toInt(),
        (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * f).toInt(),
    )

    /** Rounded-rect perimeter par distance d (px) par point (x, y) deta hai. */
    private fun pointAt(dTotal: Float, x0: Float, y0: Float, x1: Float, y1: Float, r: Float): FloatArray {
        val wt = (x1 - x0) - 2 * r
        val ht = (y1 - y0) - 2 * r
        val arc = (Math.PI * r / 2).toFloat()
        var d = dTotal
        if (d < wt) return floatArrayOf(x0 + r + d, y0)
        d -= wt
        if (d < arc) { val a = -Math.PI / 2 + (d / arc) * (Math.PI / 2); return floatArrayOf(x1 - r + (r * cos(a)).toFloat(), y0 + r + (r * sin(a)).toFloat()) }
        d -= arc
        if (d < ht) return floatArrayOf(x1, y0 + r + d)
        d -= ht
        if (d < arc) { val a = 0.0 + (d / arc) * (Math.PI / 2); return floatArrayOf(x1 - r + (r * cos(a)).toFloat(), y1 - r + (r * sin(a)).toFloat()) }
        d -= arc
        if (d < wt) return floatArrayOf(x1 - r - d, y1)
        d -= wt
        if (d < arc) { val a = Math.PI / 2 + (d / arc) * (Math.PI / 2); return floatArrayOf(x0 + r + (r * cos(a)).toFloat(), y1 - r + (r * sin(a)).toFloat()) }
        d -= arc
        if (d < ht) return floatArrayOf(x0, y1 - r - d)
        d -= ht
        val a = Math.PI + (d / arc) * (Math.PI / 2)
        return floatArrayOf(x0 + r + (r * cos(a)).toFloat(), y0 + r + (r * sin(a)).toFloat())
    }

    private fun drawComet(canvas: Canvas, head: Float, perim: Float, inset: Float, r: Float, colA: Int, colB: Int) {
        val trail = 26
        val stepPx = 9f * density
        for (i in trail - 1 downTo 0) {
            val f = i / trail.toFloat() // 0 = head, 1 = tail
            var dd = (head - i * stepPx) % perim; if (dd < 0) dd += perim
            val p = pointAt(dd, inset, inset, width - inset, height - inset, r)
            dotPaint.color = lerpColor(colA, colB, f)
            dotPaint.alpha = ((1f - f) * 235).toInt()
            val rad = (3.6f - f * 2.3f) * density
            canvas.drawCircle(p[0], p[1], rad, dotPaint)
        }
        dotPaint.alpha = 255
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = System.currentTimeMillis()
        val t = ((now - startAt) % 4800) / 4800f
        val seg = (t * colors.size).toInt() % colors.size
        val frac = (t * colors.size) - (t * colors.size).toInt()
        val baseCol = lerpColor(colors[seg], colors[(seg + 1) % colors.size], frac)
        val inset = 2.2f * density
        val r = 26f * density
        rect.set(inset, inset, width - inset, height - inset)

        // soft outer glow
        glowPaint.color = baseCol; glowPaint.alpha = 26; glowPaint.strokeWidth = 8f * density
        canvas.drawRoundRect(rect, r, r, glowPaint)
        // faint full border (purani pehchan, halki)
        basePaint.color = baseCol; basePaint.alpha = 64; basePaint.strokeWidth = 2.2f * density
        canvas.drawRoundRect(rect, r, r, basePaint)

        // two energy comets, opposite directions — dono RED
        val wt = (width - 2 * inset) - 2 * r
        val ht = (height - 2 * inset) - 2 * r
        val perim = 2 * wt + 2 * ht + 2 * Math.PI.toFloat() * r
        if (perim <= 0) return
        val headA = ((now - startAt) % 9000) / 9000f * perim
        drawComet(canvas, headA, perim, inset, r, Color.rgb(255, 46, 69), Color.rgb(196, 0, 32))
        val headB = (headA + perim / 2f) % perim
        drawComet(canvas, headB, perim, inset, r, Color.rgb(255, 120, 130), Color.rgb(243, 18, 46))
    }
}
