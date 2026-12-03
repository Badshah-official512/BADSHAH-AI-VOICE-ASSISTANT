package dev.pages.badshah222ai.core

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.PixelFormat
import android.graphics.Shader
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
import dev.pages.badshah222ai.ui.orb.EarthGlobe
import dev.pages.badshah222ai.ui.orb.EarthGlobeFrame
import dev.pages.badshah222ai.ui.overlay.OverlayEmotion
import dev.pages.badshah222ai.ui.overlay.OverlayHostContent
import dev.pages.badshah222ai.ui.overlay.OverlayTranscriptLine
import dev.pages.badshah222ai.ui.overlay.OverlayUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The floating bubble (Earth-globe orb, v9.0, 2026-12-03 — EARTH-ORB-DESIGN.md):
 * a small glowing Earth made of dots that floats over other apps once the
 * user grants the overlay permission. Tap = open the app straight into the
 * voice call; drag = move it; long-press = remove it. It never records or
 * listens by itself — it is only a shortcut the user can dismiss.
 *
 * v9.0: the v7.9 red dots sphere is replaced by the Earth globe (dotted
 * gold-white continents + ember rim, 32 s/rev, Africa centred at rest).
 * The orb is a procedural Canvas globe (rotate + twinkle + voice-reactive);
 * BAR form (minimized-call form) ka avatar zone Earth-globe render
 * dikhata hai (earth_globe_avatar.png — poster-phase static render of
 * the same EarthGlobeData point cloud, QA-FIX F5; the red-sphere PNG is
 * no longer used for the avatar); EdgeGlow sirf red hai.
 *
 * Levitation (Boss antigravity order, §3.5): the bubble window bobs ±3 dp
 * on a 6 s cycle (see onCreate) — the globe inside does not bob.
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
    // Earth globe (§3.4): the low-power setting, read lazily once (building
    // SecureStore every 600 ms would be wasteful — EncryptedSharedPreferences).
    private val store by lazy { SecureStore(this) }
    // Earth globe (§3.5 levitation): bob runnable + last applied bob offset.
    private var bobRunnable: Runnable? = null
    private var lastBobPx = 0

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
            // Earth globe (§3.4): low-power freeze, from the same setting
            // the chat/orb screens read (SecureStore.lowPower).
            lowPower = store.lowPower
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
        // (procedural globe hai); the Earth-globe avatar PNG is only for
        // the BAR avatar (QA-FIX F5, 2026-12-03 — the red-sphere PNG is no
        // longer used for the avatar; red_dots_sphere.png is NOT deleted
        // from res in this pass, it is simply no longer referenced here).
        // v9.0 correction (EARTH-ORB-DESIGN.md §7.10): orb_character.png AB
        // res/drawable-nodpi/ mein MAUJOOD hai — lekin Kotlin mein kahin bhi
        // referenced nahi, is liye yeh note ab sirf tareekh hai; orb phir
        // bhi procedural hai, bitmap se nahi banta.
        // 1024px asset ko inSampleSize=4 se 256px par decode karo — 46dp
        // avatar ke liye kaafi tez (sharp) hai aur ~0.3MB leta hai, poora
        // bitmap rakhne ke bajaye (phone halka rakho).
        val earthAvatarBmp = runCatching {
            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
            BitmapFactory.decodeResource(resources, R.drawable.earth_globe_avatar, opts)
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
        val bv = PillBarView(this, earthAvatarBmp).apply { contentDescription = "Ask BADSHAH AI" }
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
        // v9.0 Earth globe (§3.5 levitation / antigravity, Boss order):
        // the whole bubble window bobs ±3 dp on a 6 s ease-in-out, on top
        // of wherever the window is — drag-safe, because only the delta
        // (newBob − lastBob) is ever applied. The guardian dot rides the
        // same delta so it stays glued to the orb. When the orb is hidden
        // the phase is still tracked (lastBobPx updated) so it never jumps
        // when it comes back. 100 ms tick: smooth enough for a ±3 dp bob.
        bobRunnable = object : Runnable {
            override fun run() {
                val t = System.currentTimeMillis()
                val newBob = (sin(t / EarthGlobe.BOB_PERIOD_MS.toDouble() * 2 * Math.PI) *
                    EarthGlobe.BOB_DP * density).toInt()
                val delta = newBob - lastBobPx
                lastBobPx = newBob
                if (delta != 0 && orb?.visibility == View.VISIBLE) {
                    params.y += delta
                    gdParams.y += delta
                    runCatching { wm?.updateViewLayout(iv, params) }
                    runCatching { wm?.updateViewLayout(gDot, gdParams) }
                }
                visHandler.postDelayed(this, 100)
            }
        }
        visHandler.post(bobRunnable!!)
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
        bobRunnable?.let { visHandler.removeCallbacks(it) }
        bobRunnable = null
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
 * v7.9 pill bar (BLUE theme — Boss order 2026-12-03, pill/rings blue):
 * horizontal floating bar with a blue neon glow border — left mein
 * Earth-globe avatar (circle-cropped static poster-phase render,
 * earth_globe_avatar.png — QA-FIX F5; NOT the red sphere), "Ask BADSHAH AI" +
 * status line "Tap to talk", aik animated BLUE waveform (orb wali hi voice
 * level se chalta hai — FloatingOrbService.voiceLevelNow), aur right par do
 * round buttons (mic = blue gradient fill, keyboard = dark navy + blue
 * outline; glyphs canvas strokes se). Status line "Tap to talk" hi rehti
 * hai: is service ko call ka state maloom nahi hota (see service note).
 * Drawn on the same 40 ms tick style as the orb; no behaviour lives here —
 * drag / tap / long-press are handled by the service's touch listener.
 */
class PillBarView(ctx: Context, private val avatarBmp: Bitmap?) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val sd = ctx.resources.displayMetrics.scaledDensity
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.argb(238, 5, 10, 26) }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.8f * d; color = Color.argb(235, 29, 93, 223)
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f * d; color = Color.argb(230, 29, 93, 223)
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 14.5f * sd; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 197, 183, 255); textSize = 11.5f * sd
    }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = Color.rgb(29, 93, 223); strokeWidth = 3.2f * d
    }
    // Mic button: blue gradient (#3090FC -> #1D5DDF 55% -> #1343A7) via a
    // LinearGradient shader (set in onDraw, cached per position — see below).
    // Base colour is royal blue, used if the shader is ever unset.
    private val micFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.rgb(29, 93, 223) }
    private var micShaderKey = ""
    private val micRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.2f * d; color = Color.argb(230, 29, 93, 223)
    }
    private val kbFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.argb(255, 6, 9, 26) }
    private val kbStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.4f * d; color = Color.argb(220, 29, 93, 223)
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

        // blue neon glow (breathing) + body + border
        rect.set(3f * d, 3f * d, w - 3f * d, h - 3f * d)
        glowPaint.color = Color.argb((40 + pulse * 50).toInt(), 29, 93, 223); glowPaint.strokeWidth = 7f * d
        canvas.drawRoundRect(rect, radius, radius, glowPaint)
        canvas.drawRoundRect(rect, radius, radius, bgPaint)
        canvas.drawRoundRect(rect, radius, radius, borderPaint)

        // left: round Earth-globe avatar (centre-cut) — bitmap na mile to dark navy disc
        val avCx = 32f * d; val avR = 23f * d
        val bmp = avatarBmp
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
        // Mic fill: blue gradient, cached per position (cheap — no per-frame alloc).
        val micKey = "${micCx.toInt()}|${cy.toInt()}|${btnR.toInt()}"
        if (micKey != micShaderKey) {
            micShaderKey = micKey
            micFill.shader = LinearGradient(
                micCx - btnR, cy - btnR, micCx + btnR, cy + btnR,
                intArrayOf(Color.rgb(48, 144, 252), Color.rgb(29, 93, 223), Color.rgb(19, 67, 167)),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
            )
        }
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
 * v9.0 EARTH-GLOBE ORB (EARTH-ORB-DESIGN.md, 2026-12-03 — replaces the
 * v7.9 red dots sphere): a procedural Earth made of glowing dots on
 * black — gold-white continent outlines, amber land fill, dim ocean
 * speckle, molten ember rim — rotating eastward once per 32 s, Africa
 * centred at rest (the poster frame). Reference: Pinterest pin
 * 794252084316690804. The point cloud is shared with the website
 * (ui/orb/EarthGlobeData.kt = assets/earth-orb-points.json); the
 * projection/bucket math is shared with VoiceOrb (ui/orb/EarthGlobe.kt).
 *
 * Kept from the old globe: 40 ms tick (~25 fps), precomputed points, no
 * per-frame allocation (reused bucket arrays), per-point twinkle (2.4 s),
 * voice-level swell, 0.42 rad X-tilt, THINKING gold arc, EMOTION halo.
 * Dropped (not in the pin): the 9 red rain droplets, the uniform red dot
 * field, the thin bright-red edge ring (replaced by the ember rim band +
 * 0.935 R ring stroke). The orb needs no bitmap (the Earth-globe avatar
 * PNG is only the PillBar avatar — see below).
 *
 * Low power (spec §3.4): rotation FREEZES at the poster phase, twinkle /
 * sparks / arc / ocean stop, tick drops to 250 ms, rim at 0.7×. The
 * service pushes SecureStore.lowPower into [lowPower] every 600 ms.
 * Levitation bob (§3.5, Boss antigravity order): the service bobs the
 * whole bubble window ±3 dp on a 6 s cycle — see onCreate.
 */
class AgenticOrbView(ctx: Context) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density

    // v9.0 Team C (§4): orb state + emotion glow colour, driven by
    // FloatingOrbService.setOrbState(). EMOTION tints the halo with the
    // detected emotion's colour; THINKING draws a rotating gold arc.
    // The feeling's ARGB arrives here via setOrbState(EMOTION, argb);
    // its energy does NOT (the contract carries colour only), so the
    // globe uses the default energy 0.5 — the Compose overlay path
    // (bubble/panel) has the full feeling and is the primary UI.
    @Volatile var orbState: FloatingOrbService.Companion.OrbState = FloatingOrbService.Companion.OrbState.IDLE
    @Volatile var emotionColor: Int? = null
    /** Low-power freeze, pushed by the service from SecureStore.lowPower. */
    @Volatile var lowPower = false

    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL; color = Color.argb(150, 10, 2, 3)
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    // v9.0 Team C (§4): rotating gold arc for the THINKING state.
    private val thinkingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.5f * d; strokeCap = Paint.Cap.ROUND; color = Color.rgb(246, 196, 69)
    }
    // Faint orbital arc (spec §2.6): barely visible by design.
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.argb(77, 255, 233, 196)
    }
    private val arcRect = RectF()

    // One reusable frame: projection + bucketing (no per-frame allocation).
    private val frame = EarthGlobeFrame()

    private val startAt = System.currentTimeMillis()
    private var animOn = false
    private val tick = object : Runnable {
        override fun run() {
            invalidate()
            // Low power: the globe is frozen, so the tick drops to 250 ms
            // (halo breathe only) — spec §3.4.
            if (animOn) handler.postDelayed(this, if (lowPower) 250 else 40)
        }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); animOn = true; handler.post(tick) }
    override fun onDetachedFromWindow() { stopAnim(); super.onDetachedFromWindow() }
    fun stopAnim() { animOn = false; handler.removeCallbacks(tick) }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h * 0.5f // centred now that the rain is gone (spec §5.1)
        val now = System.currentTimeMillis()
        val elapsed = now - startAt
        val pulse = (sin((now % 2400) / 2400.0 * 2 * Math.PI).toFloat() + 1f) / 2f // 0..1 breathing
        val level = FloatingOrbService.voiceLevelNow(now) // live awaz, ya FALLBACK breathing
        val sizeDp = min(w, h) / d
        val lod = EarthGlobe.lodForSizeDp(sizeDp)

        val baseR = min(w, h) * 0.40f
        // Breathe 0.97–1.03 (0.99–1.01 in low power) + voice swell.
        val breathe = if (lowPower) 0.99f + 0.02f * pulse else 0.97f + 0.06f * pulse
        val globeR = baseR * (1f + 0.05f * level) * breathe

        // Dark disc (kisi bhi wallpaper par dots parhe jayein) + breathing halo.
        canvas.drawCircle(cx, cy, globeR + 4f * d, discPaint)
        // v9.0 Team C (§4 EMOTION): the halo takes the emotion colour when
        // set; otherwise the usual red. Never a face, never text on the orb.
        val emo = emotionColor
        val haloAlpha = (26 + (pulse * 20 + level * 55).toInt()).coerceIn(0, 255)
        if (emo != null) {
            haloPaint.color = Color.argb(haloAlpha, Color.red(emo), Color.green(emo), Color.blue(emo))
        } else {
            haloPaint.color = Color.argb(haloAlpha, 243, 18, 46)
        }
        canvas.drawCircle(cx, cy, globeR * EarthGlobe.HALO_R, haloPaint)

        // Rotation: 32 s/rev eastward, Africa centred at rest; FROZEN in
        // low power (spec §3.4). The feeling colour arrives only via
        // EMOTION (see the field note above); energy defaults to 0.5.
        val angleRad = if (lowPower) {
            EarthGlobe.angleRad(EarthGlobe.REST_CENTRE_LON_DEG)
        } else {
            EarthGlobe.angleRad(EarthGlobe.centreLonDeg(elapsed))
        }
        val feelingArgb = if (orbState == FloatingOrbService.Companion.OrbState.EMOTION) emo else null
        frame.compute(
            cx = cx, cy = cy, radius = globeR, angleRad = angleRad,
            timeMs = now, level = level, energy = 0.5f,
            feelingArgb = feelingArgb, lowPower = lowPower, lod = lod,
        )

        // Faint orbital arc BEHIND the globe (full size only, never in low
        // power; 60 s precession — spec §2.6).
        if (lod == EarthGlobe.Lod.FULL && !lowPower) {
            val prec = ((elapsed % EarthGlobe.ARC_PRECESSION_MS) / EarthGlobe.ARC_PRECESSION_MS.toFloat()) * 360f
            arcRect.set(
                cx - globeR * EarthGlobe.ARC_R, cy - globeR * EarthGlobe.ARC_R * 0.41f,
                cx + globeR * EarthGlobe.ARC_R, cy + globeR * EarthGlobe.ARC_R * 0.41f,
            )
            arcPaint.strokeWidth = (globeR * 0.008f).coerceAtLeast(1f)
            canvas.save()
            canvas.rotate(prec, cx, cy)
            canvas.drawOval(arcRect, arcPaint)
            canvas.restore()
        }

        // The globe: bucketed drawPoints (glow pass, then core pass).
        for (b in 0 until EarthGlobeFrame.BUCKET_COUNT) {
            val count = frame.bucketCount[b]
            if (count == 0) continue
            val start = frame.bucketStart[b] * 2
            val floats = count * 2
            dotPaint.color = frame.bucketColor[b]
            // QA-FIX F4: glow halo = GLOW_FACTOR × core radius (was a
            // local 2.3× literal). Keep in sync with VoiceOrb.
            dotPaint.strokeWidth = frame.bucketRadiusPx[b] * 2f * EarthGlobe.GLOW_FACTOR
            dotPaint.alpha = frame.bucketGlowAlpha[b]
            canvas.drawPoints(frame.xy, start, floats, dotPaint)
            dotPaint.strokeWidth = frame.bucketRadiusPx[b] * 2f
            dotPaint.alpha = frame.bucketCoreAlpha[b]
            canvas.drawPoints(frame.xy, start, floats, dotPaint)
        }

        // Continuous molten-edge ring at 0.935 R (spec §2.3).
        ringPaint.color = frame.rimRingColor
        ringPaint.alpha = 128
        ringPaint.strokeWidth = (globeR * EarthGlobe.RIM_RING_WIDTH).coerceAtLeast(1f)
        canvas.drawCircle(cx, cy, globeR * EarthGlobe.RIM_RING_R, ringPaint)

        // Stray sparks outside the globe (full size only).
        for (s in 0 until frame.sparkDrawCount) {
            dotPaint.color = EarthGlobe.OUTLINE
            dotPaint.alpha = frame.sparkAlpha[s]
            dotPaint.strokeWidth = frame.sparkRadiusPx[s] * 2f
            canvas.drawPoint(frame.sparkX[s], frame.sparkY[s], dotPaint)
        }

        // v9.0 Team C (§4 THINKING): slow 2.4s pulse is the breathing above;
        // the rotating gold arc (3s linear) marks the thinking state.
        if (orbState == FloatingOrbService.Companion.OrbState.THINKING) {
            val rot = ((now - startAt) % 3000L) / 3000f * 360f
            val arcRect2 = RectF(cx - globeR - 4f * d, cy - globeR - 4f * d, cx + globeR + 4f * d, cy + globeR + 4f * d)
            canvas.drawArc(arcRect2, rot, 120f, false, thinkingPaint)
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
