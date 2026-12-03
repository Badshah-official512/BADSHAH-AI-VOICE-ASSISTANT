package dev.pages.badshah222ai.core

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import dev.pages.badshah222ai.MainActivity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * v9.0 Accessibility port (§9 items 1 + 3) — the NATIVE confirm sheet gate.
 *
 * Boss order (2026-12-03 20:24 PKT, binding): the final APK must have the
 * SAME v8.0 Accessibility service, EVERYTHING. In v8.0 the `confirmed ==
 * "yes"` for form-fill / form-submit / press-send came from the website's
 * confirm sheet. v9.0 has no website and no JS bridge, so this gate is
 * its native replacement — and the ONLY source of "yes" in the app:
 *
 *  - [LiveToolExecutor] NEVER passes a model-supplied `confirmed` value
 *    to the service. The new Live tools declare NO `confirmed` parameter
 *    at all, so the model cannot smuggle "yes" in. The executor calls
 *    [A11yConfirmGate.request]; only a real tap on [confirm] reaches
 *    the service as `confirmed = "yes"`.
 *  - The sheet is shown where the user can actually see it: as a
 *    TYPE_APPLICATION_OVERLAY bottom sheet over the other app when the
 *    user is outside BADSHAH AI ([A11yConfirmOverlay], needs "Draw over
 *    other apps"), or as an in-app [AlertDialog] on the call screen /
 *    A21 when BADSHAH AI is in the foreground (both render
 *    [A11yConfirmGate.pending] — see
 *    features/settings/A11yConfirmDialog.kt).
 *  - The overlay window is FLAG_NOT_FOCUSABLE: the target app keeps
 *    focus (and stays the AccessibilityService's active window), the
 *    sheet only covers the bottom of the screen, and touches outside
 *    the card fall through to the app below.
 *  - One pending confirmation at a time; a second request while one is
 *    waiting answers BUSY. Cancel, dismiss, timeout (120 s) and
 *    "no surface can show the sheet" all mean NOT confirmed — the
 *    service is never called, and the tool result tells the model to
 *    ask the user again instead of retrying silently.
 *  - The summary/detail shown on the sheet are redacted a second time
 *    here ([ScreenTextRedaction]) — the sheet shows field LABELS and
 *    redacted values, never a password / OTP / card value. The Live
 *    tool result never echoes field values back to the model either.
 *
 * GATE DECISION STILL OPEN — Boss's word needed (see
 * ACCESSIBILITY-PORT.md): this file IMPLEMENTS the native-tap gate as
 * briefed, but the "confirmed==yes" source was an open decision in
 * ACCESSIBILITY-VERIFY.md §9.1. If Boss instead wants spoken "haan"
 * in the call to count, this gate must be changed — nothing else in
 * the port assumes a tap except this object and its two renderers.
 */
data class PendingA11yConfirm(
    val id: Long,
    val verb: String,
    val title: String,
    val summary: String,
    val detail: String,
)

/** Outcome of a [A11yConfirmGate.request] call. Only CONFIRMED runs the action. */
enum class GateDecision {
    CONFIRMED,
    CANCELLED,
    TIMED_OUT,
    UNAVAILABLE,
    BUSY,
    SERVICE_OFF,
    SECURE_BLOCKED,
}

object A11yConfirmGate {
    private val idSeq = AtomicLong(1L)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _pending = MutableStateFlow<PendingA11yConfirm?>(null)

    /** The confirmation currently waiting for a tap, or null. Rendered by the overlay + in-app dialog. */
    val pending: StateFlow<PendingA11yConfirm?> = _pending

    @Volatile
    private var latch: CountDownLatch? = null

    @Volatile
    private var decision: Boolean = false

    /**
     * QA-FIX F9: set by [confirm]/[cancel] the moment the user taps,
     * whether or not the latch is armed yet (see [request]). Lets the
     * request re-check after arming the latch, so a tap that lands in
     * the tiny window between "pending set" and "latch assigned" is
     * never lost. Reset at the start of every [request], before the
     * compareAndSet. (Named tapArrived, not "answered": request() already
     * has a LOCAL val answered = l.await(...) below, and shadowing it
     * would be a landmine.)
     */
    @Volatile
    private var tapArrived: Boolean = false

    /**
     * Show the confirm sheet and BLOCK the calling (background tool)
     * thread until the user taps Confirm / Cancel, or [timeoutMs]
     * passes. Never call from the main thread. Returns CONFIRMED only
     * on a real Confirm tap for this exact request id.
     */
    fun request(
        ctx: Context,
        verb: String,
        title: String,
        summary: String,
        detail: String = "",
        timeoutMs: Long = 120_000L,
    ): GateDecision {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // Never block the UI thread waiting for a tap on that same UI.
            return GateDecision.UNAVAILABLE
        }
        val id = idSeq.getAndIncrement()
        val item = PendingA11yConfirm(
            id = id,
            verb = verb,
            title = title,
            summary = ScreenTextRedaction.redact(summary),
            detail = ScreenTextRedaction.redact(detail),
        )
        // One at a time: a second request must not overwrite the sheet
        // the user is already looking at.
        // QA-FIX F9 (2026-12-03): the latch used to be assigned BEFORE
        // the compareAndSet, so a BUSY second request overwrote the live
        // latch and then nulled it — a Confirm tap afterwards could never
        // wake the FIRST request (120 s wait). The latch is now assigned
        // ONLY after compareAndSet succeeds, so a BUSY path can never
        // touch the live latch. The fast-tap window this re-opens (a tap
        // landing between "pending set" and "latch assigned") is closed
        // by [tapArrived]: confirm()/cancel() set it, and this request
        // re-checks it right after arming the latch and counts down.
        val l = CountDownLatch(1)
        decision = false
        tapArrived = false
        if (!_pending.compareAndSet(null, item)) {
            return GateDecision.BUSY
        }
        latch = l
        if (tapArrived) l.countDown()
        val overlayPermitted = try {
            Settings.canDrawOverlays(ctx)
        } catch (e: Exception) {
            false
        }
        val inForeground = MainActivity.appInForeground
        if (!overlayPermitted && !inForeground) {
            // No surface can show the sheet: the user is in another app
            // and the overlay permission is off, so the in-app dialog is
            // invisible too. Fail fast instead of hanging the tool call
            // for two minutes waiting for a tap that cannot happen.
            _pending.value = null
            latch = null
            return GateDecision.UNAVAILABLE
        }
        if (!inForeground && overlayPermitted) {
            A11yConfirmOverlay.show(ctx.applicationContext)
        }
        val answered = try {
            l.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: Exception) {
            false
        } finally {
            latch = null
            _pending.value = null
            mainHandler.post { A11yConfirmOverlay.hide() }
        }
        return when {
            answered && decision -> GateDecision.CONFIRMED
            answered -> GateDecision.CANCELLED
            else -> GateDecision.TIMED_OUT
        }
    }

    /** The user tapped Confirm on the sheet for [id]. */
    fun confirm(id: Long) {
        if (_pending.value?.id != id) return
        decision = true
        tapArrived = true // F9: never lose a tap that lands before the latch is armed
        latch?.countDown()
    }

    /** The user tapped Cancel / dismissed the sheet for [id]. */
    fun cancel(id: Long) {
        if (_pending.value?.id != id) return
        decision = false
        tapArrived = true // F9: same as confirm — the tap must wake the waiter
        latch?.countDown()
    }
}

/**
 * The over-other-apps renderer for the confirm sheet. A standalone
 * WindowManager overlay (NOT part of [FloatingOrbService] — that file
 * is owned by another agent; this window is added/removed only while
 * a confirmation is pending, and only when the app is in the
 * background). Lifecycle pattern copied from FloatingOrbService's
 * Compose overlay: a Service/Activity is not the owner here, so the
 * ComposeView gets its own LifecycleRegistry (CREATED → RESUMED on
 * show, DESTROYED on hide).
 */
object A11yConfirmOverlay {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var view: ComposeView? = null
    private var lifecycle: LifecycleRegistry? = null

    fun show(ctx: Context) {
        mainHandler.post {
            if (view != null) return@post
            try {
                val appCtx = ctx.applicationContext
                val windowManager = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val owner = object : LifecycleOwner {
                    val registry = LifecycleRegistry(this)
                    override val lifecycle: Lifecycle get() = registry
                }
                lifecycle = owner.registry
                val cv = ComposeView(appCtx)
                cv.setViewTreeLifecycleOwner(owner)
                cv.setContent { A11yConfirmSheetContent() }
                val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                }
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    // NOT_FOCUSABLE: the target app keeps focus and stays
                    // the a11y active window; the sheet never steals it.
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT,
                ).apply { gravity = Gravity.BOTTOM }
                windowManager.addView(cv, params)
                wm = windowManager
                view = cv
                lifecycle?.currentState = Lifecycle.State.RESUMED
            } catch (e: Exception) {
                // Overlay failed (permission revoked mid-call, OEM quirk):
                // the in-app dialog is the fallback surface; the gate
                // still times out safely instead of confirming blindly.
                view = null
                lifecycle = null
                wm = null
            }
        }
    }

    fun hide() {
        mainHandler.post {
            try {
                lifecycle?.currentState = Lifecycle.State.DESTROYED
            } catch (e: Exception) {
            }
            view?.let { runCatching { wm?.removeView(it) } }
            view = null
            lifecycle = null
            wm = null
        }
    }
}

// White / Black / Blue (DESIGN-SYSTEM-V2 §1.1): white sheet, blue Confirm.
private val A11ySheetBg = Color(0xFFFFFFFF)
private val A11ySheetLine = Color(0xFFD8E0F2)
private val A11ySheetInk = Color(0xFF0A1128)
private val A11ySheetMut = Color(0xFF414C68)
private val A11ySheetBlue = Color(0xFF1D5DDF)

/** Bottom-sheet card rendered in the overlay window over the other app. */
@Composable
private fun A11yConfirmSheetContent() {
    val pending by A11yConfirmGate.pending.collectAsState()
    val p = pending ?: return
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 12.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(A11ySheetBg)
                .border(1.dp, A11ySheetLine, RoundedCornerShape(20.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("BADSHAH AI — Confirm", color = A11ySheetMut, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(p.title, color = A11ySheetInk, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(p.summary, color = A11ySheetInk, fontSize = 14.sp)
            if (p.detail.isNotBlank()) {
                Text(p.detail, color = A11ySheetMut, fontSize = 13.sp)
            }
            Text(
                "Nothing happens until you tap Confirm. Cancel stops it.",
                color = A11ySheetMut,
                fontSize = 12.sp,
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(A11ySheetBlue)
                        .clickable { A11yConfirmGate.confirm(p.id) }
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Confirm", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(999.dp))
                        .border(1.dp, A11ySheetLine, RoundedCornerShape(999.dp))
                        .clickable { A11yConfirmGate.cancel(p.id) }
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Cancel", color = A11ySheetInk, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
