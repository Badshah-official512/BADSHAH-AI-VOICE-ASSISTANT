package dev.pages.badshah222ai.ui.motion

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/**
 * Antigravity motion — Wave 2, BADSHAH AI v9.0 (final build).
 *
 * Single motion spec (apk/design/PINTEREST-AUDIT-ANTIGRAVITY.md §5),
 * implemented once here and reused by every screen. All motion is
 * transform/opacity only (graphicsLayer translate/scale/alpha) — never
 * blur, never a filter. No colours are changed by anything in this file.
 *
 * Spec values (native dp; web px mirrors these in assets/v9.css §24):
 * - Idle float (hero): ±6dp, 6.0s full sine cycle, ease-in-out (sine), infinite.
 *   (QA-FIX F11: the old "3.0s per leg" misdescribed the cycle — legMs
 *   3000 is the HALF-cycle; the full sine period is 2× legMs = 6.0s, one
 *   leg rest→peak is legMs/2 = 1.5s. No behaviour change, comments only.)
 * - Idle float (small/cards): ±3dp, 6.0s sine cycle, stagger 90–120ms.
 * - Slow drift (bg shapes / waveform cluster): ±4dp (bg circles ±8dp),
 *   6.0s per leg.
 * - Lift on touch/hover: translateY(−4dp) + shadow deepen, 200ms
 *   ease-out; small elements −2dp. (Shadow deepening is the caller's
 *   existing shadow; this helper only moves the element.)
 * - Press: scale 0.97, 100ms.
 * - Entrance: rise 24dp + fade, 600ms, cubic-bezier(.22,1,.36,1),
 *   stagger 80–90ms.
 * - Orb float (special case): ±4dp, 6.0s sine cycle — the orb already breathes
 *   (2.4s) and rotates, so it gets the smallest amplitude. The 6.0s
 *   float against the 2.4s breathe gives the 12s phase cycle.
 *
 * Orb harmony: do NOT apply agFloat() to VoiceOrb itself — the Earth
 * globe already breathes/rotates, and the floating bubble already bobs
 * in FloatingOrbService (native fallback) / OverlayBubble (Compose).
 * Orb call sites apply agOrbFloat() once each — on the orb itself, or on
 * the outer Box when the portrait floats with it (A2 Voice Call) — never
 * twice. (Wave 2, 2026-12-03: V9RedOrb, which used to apply it
 * internally, is deleted; every orb is the Earth globe now.)
 *
 * Reduced motion: every helper returns the receiver unchanged when the
 * system animator duration scale is 0 (Android "Remove animations").
 * Content is then fully visible and still — no element depends on an
 * animation to appear (agEntrance starts at alpha 0 only when motion
 * is enabled; when disabled the modifier is a no-op).
 */

/** True when antigravity motion may run (animator scale != 0). */
@Composable
fun agMotionEnabled(): Boolean {
    val ctx = LocalContext.current
    return remember(ctx) {
        try {
            Settings.Global.getFloat(
                ctx.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f,
            ) != 0f
        } catch (_: Exception) {
            true
        }
    }
}

private val AgEntranceEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/**
 * Idle float: sine bob of [amplitudeDp] around rest. One full sine cycle
 * takes 2× [legMs] (default 3000ms → 6.0s cycle); one leg (rest → peak)
 * is a quarter cycle, [legMs]/2 (1.5s). (QA-FIX F11: the old KDoc said
 * one leg takes [legMs] — wrong; the phase animates 0→1 over legMs*2
 * below, and sin() completes one period per phase unit.)
 * [delayMs] phases the bob so grids stay organic (stagger 90–120ms);
 * it is a phase offset, not a start delay, so staggered elements never
 * pause mid-cycle.
 */
@Composable
fun Modifier.agFloat(
    amplitudeDp: Float = 6f,
    legMs: Int = 3000,
    delayMs: Int = 0,
): Modifier {
    if (!agMotionEnabled()) return this
    val transition = rememberInfiniteTransition(label = "agFloat")
    val phase by transition.animateFloat(
        0f, 1f,
        infiniteRepeatable(
            tween((legMs * 2), easing = LinearEasing),
            RepeatMode.Restart,
        ),
        label = "agFloatPhase",
    )
    val density = LocalDensity.current
    val phaseOffset = ((delayMs % (legMs * 2)).toFloat() / (legMs * 2)) * (2f * PI.toFloat())
    val yDp = sin(phase * 2f * PI.toFloat() + phaseOffset) * amplitudeDp
    return this.graphicsLayer {
        translationY = with(density) { yDp.dp.toPx() }
    }
}

/** Small idle float for cards/tiles: ±3dp, 6.0s sine cycle, staggered. */
@Composable
fun Modifier.agFloatSmall(delayMs: Int = 0): Modifier = agFloat(amplitudeDp = 3f, legMs = 3000, delayMs = delayMs)

/** Orb float (special case): ±4dp, 6.0s sine cycle — apply once per orb, never twice. */
@Composable
fun Modifier.agOrbFloat(): Modifier = agFloat(amplitudeDp = 4f, legMs = 3000)

/**
 * Slow drift for background shapes / waveform cluster: horizontal by
 * default ([vertical] = true drifts vertically instead). ±[amplitudeDp]
 * (bg circles ±8dp), 6.0s per leg.
 */
@Composable
fun Modifier.agDrift(
    amplitudeDp: Float = 4f,
    legMs: Int = 6000,
    delayMs: Int = 0,
    vertical: Boolean = false,
): Modifier {
    if (!agMotionEnabled()) return this
    val transition = rememberInfiniteTransition(label = "agDrift")
    val phase by transition.animateFloat(
        0f, 1f,
        infiniteRepeatable(
            tween((legMs * 2), easing = LinearEasing),
            RepeatMode.Restart,
        ),
        label = "agDriftPhase",
    )
    val density = LocalDensity.current
    val phaseOffset = ((delayMs % (legMs * 2)).toFloat() / (legMs * 2)) * (2f * PI.toFloat())
    val dDp = sin(phase * 2f * PI.toFloat() + phaseOffset) * amplitudeDp
    return this.graphicsLayer {
        if (vertical) translationY = with(density) { dDp.dp.toPx() }
        else translationX = with(density) { dDp.dp.toPx() }
    }
}

/**
 * Lift on touch + press scale. While pressed: translateY(−[liftDp])
 * over 200ms ease-out and scale 0.97 over 100ms; on release both
 * settle back. The press detector never consumes the gesture, so it
 * composes with the element's own clickable().
 */
@Composable
fun Modifier.agLift(liftDp: Float = 4f): Modifier {
    if (!agMotionEnabled()) return this
    var pressed by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val liftPx = with(density) { liftDp.dp.toPx() }
    val ty by animateFloatAsState(
        if (pressed) -liftPx else 0f,
        tween(200, easing = FastOutSlowInEasing), label = "agLift",
    )
    val scale by animateFloatAsState(
        if (pressed) 0.97f else 1f,
        tween(100), label = "agPress",
    )
    return this
        .graphicsLayer { translationY = ty; scaleX = scale; scaleY = scale }
        .pointerInput(Unit) {
            detectTapGestures(
                onPress = {
                    pressed = true
                    tryAwaitRelease()
                    pressed = false
                },
            )
        }
}

/**
 * Entrance: rise 24dp + fade, 600ms, cubic-bezier(.22,1,.36,1),
 * starting after [delayMs] (stagger 80–90ms between siblings).
 * The element ends at rest (alpha 1, offset 0) and stays there.
 */
@Composable
fun Modifier.agEntrance(delayMs: Int = 0): Modifier {
    if (!agMotionEnabled()) return this
    val alpha = remember { Animatable(0f) }
    val offset = remember { Animatable(24f) }
    val density = LocalDensity.current
    LaunchedEffect(Unit) {
        delay(delayMs.toLong())
        launch { alpha.animateTo(1f, tween(600, easing = AgEntranceEasing)) }
        offset.animateTo(0f, tween(600, easing = AgEntranceEasing))
    }
    return this.graphicsLayer {
        this.alpha = alpha.value
        translationY = with(density) { offset.value.dp.toPx() }
    }
}
