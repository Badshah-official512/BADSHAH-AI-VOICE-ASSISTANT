package dev.pages.badshah222ai.ui.overlay

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.pages.badshah222ai.domain.Feeling
import dev.pages.badshah222ai.ui.character.CharState
import dev.pages.badshah222ai.ui.motion.agFloat
import dev.pages.badshah222ai.ui.orb.VoiceOrb
import kotlin.math.roundToInt

/**
 * Overlay UI (APK-DESIGN §4) — the floating/talking assistant. Royal Red
 * tokens from §1. NO BLUR anywhere: depth comes from layered solid
 * surfaces + 1px borders + glow (radial gradients / shadows only). The app
 * underneath the panel stays visible and dimmed (solid #0A1128 at 60%
 * opacity — NOT blur). The overlay is the BADSHAH ember orb.
 *
 * The orb itself is [VoiceOrb] (ui/orb) as the base; this package adds the
 * §4 orb states (idle / listening / speaking / thinking / emotion glow),
 * the 64dp draggable bubble, the 320x420dp panel, and the guardian dot.
 * Panel colours are White / Black / Blue (DESIGN-SYSTEM-V2 §6): white
 * neomorphic panel, blue Mic / user bubbles; the orb inside stays ember.
 */
internal object OverlayColors {
    val Bg0 = Color(0xFFE8EEFA)
    val Panel = Color(0xFFFFFFFF)
    val Panel2 = Color(0xFFEDF2FC)
    val Line2 = Color(0xFFD8E0F2)
    val Blue = Color(0xFF1D5DDF)
    val Red = Color(0xFFF3122E)
    val Red2 = Color(0xFFFF2E45)
    val Gold = Color(0xFFF6C445)
    val Ink = Color(0xFF0A1128)
    val Mut = Color(0xFF414C68)
    val Green = Color(0xFF22C55E)
    val Amber = Color(0xFFF59E0B)
}

/** Emotion detected by Awareness (§5.1) — glow colour + energy only.
 *  Never a face, never text on the orb. */
enum class OverlayEmotion(val glow: Color) {
    HAPPY(Color(0xFFFFD34D)),
    SAD(Color(0xFF5AA2FF)),
    ANGRY(Color(0xFFFF2E45)),
    AFFECTIONATE(Color(0xFFFF7AB8)),
    NONE(Color(0xFFF3122E)),
}

/** One live transcript line under the orb, newest first in the panel. */
data class OverlayTranscriptLine(
    val who: String, // "user" | "ai"
    val text: String,
    val atMs: Long = System.currentTimeMillis(),
)

/** Shared overlay UI state, owned by the integration team / A2 screen. */
data class OverlayUiState(
    val charState: CharState = CharState.Idle,
    val emotion: OverlayEmotion = OverlayEmotion.NONE,
    /**
     * Team F (v9.0): the assistant's current feeling from the 100-feeling
     * range (NativeLiveClient.currentFeeling). When set it wins over
     * [emotion] for the glow colour + energy — see [OrbEmotions]. Null =
     * no feeling yet (old behaviour: [emotion] or the red default).
     * The host fills this in; the default null keeps every existing
     * construction site compiling unchanged.
     */
    val feeling: Feeling? = null,
    val level: Float = 0f, // mic / speech level 0..1
    val lowPower: Boolean = false,
    val listening: Boolean = false,
    val screenWatchOn: Boolean = false,
    val transcript: List<OverlayTranscriptLine> = emptyList(),
    val expanded: Boolean = false,
)

/**
 * Floating bubble (APK-DESIGN §4): 64dp orb, fixed bottom-right,
 * draggable; tap expands to the overlay panel ([OverlayPanel]). The orb
 * states: idle (pulse), listening (voice ring), speaking (waveform bars
 * via [level]), thinking (gold arc), emotion (glow colour from
 * [OverlayEmotion]). Guardian dot (§5.2): a green dot on the orb means
 * screen watch is ON.
 *
 * The bubble never records or listens by itself — it is only a shortcut
 * the user can dismiss: long-press removes it (same rule as the native
 * orb/bar — the service stops, the call keeps going; reopen it from
 * Settings → Default Assistant (A21)). A tap expands, drag moves.
 */
@Composable
fun OverlayBubble(
    state: OverlayUiState,
    onExpand: () -> Unit,
    onStopWatch: () -> Unit,
    modifier: Modifier = Modifier,
    onDismiss: () -> Unit = {},
) {
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    // Antigravity (AG-A20/P7): idle bob ±6dp, 3.0s while idle over
    // other apps. Drag offset still applies on top (offset + float
    // compose); tap expands the panel with its rise+fade (OverlayPanel).
    Box(
        modifier = modifier
            .size(64.dp)
            .agFloat(6f)
            .offset { IntOffset(dragOffset.x.roundToInt(), dragOffset.y.roundToInt()) }
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    dragOffset += dragAmount
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onExpand() },
                    // Fix pass (2026-12-03): long-press dismisses the
                    // bubble — the host stops the service (call unaffected).
                    // QA-FIX F12 (2026-12-03): this uses Compose's DEFAULT
                    // long-press timeout, NOT the service's explicit 600 ms
                    // — detectTapGestures takes no timeout parameter; the
                    // timeout comes from ViewConfiguration (500 ms stock
                    // Android), so the bubble dismisses ~100 ms earlier
                    // than the native orb/bar long-press (600 ms, explicit
                    // in FloatingOrbService). There is no clean per-call
                    // way to pass 600 ms here — reimplementing the tap /
                    // long-press / drag arbitration by hand would risk
                    // changing tap/drag behaviour, so the difference is
                    // documented, not hacked around. Same gesture, same
                    // outcome (bubble dismissed, call unaffected); only
                    // the hold time differs by ~100 ms.
                    onLongPress = { onDismiss() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        // Emotion glow ring around the orb (radial gradient, NOT blur).
        // Team F (v9.0): the glow colour + strength follow the current
        // feeling when one is set (OrbEmotions), else the Awareness
        // emotion, else the BADSHAH red default.
        val glowColor = OrbEmotions.glowColor(state.feeling, state.emotion)
        val glowAlpha = OrbEmotions.glowAlpha(state.feeling, defaultAlpha = 0.45f)
        Canvas(modifier = Modifier.size(64.dp)) {
            drawCircle(
                brush = androidx.compose.ui.graphics.Brush.radialGradient(
                    listOf(glowColor.copy(alpha = glowAlpha), Color.Transparent),
                    center = Offset(size.width / 2f, size.height / 2f),
                    radius = size.minDimension / 2f,
                ),
                radius = size.minDimension / 2f,
                center = Offset(size.width / 2f, size.height / 2f),
            )
        }
        // Earth globe (v9.0): one style lookup drives the feeling's pulse,
        // rim/dot tint and energy (OrbEmotions §4.2); null = ember default.
        val feelingStyle = state.feeling?.let { OrbEmotions.styleFor(it) }
        VoiceOrb(
            state = state.charState,
            level = state.level,
            lowPower = state.lowPower,
            modifier = Modifier.size(56.dp),
            // Fix pass (2026-12-03): pulse speed follows the current
            // feeling (OrbEmotions, 1200–2600 ms); no feeling = 2200 ms.
            pulseMs = feelingStyle?.pulseMs ?: 2200L,
            feelingColor = feelingStyle?.color,
            energy = feelingStyle?.energy ?: 0.5f,
        )
        // Guardian dot (§5.2 / §7.7): green = screen watch ON. Tap the dot
        // = one-tap stop of the watch (the call keeps going).
        if (state.screenWatchOn) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(12.dp)
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { onStopWatch() })
                    },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(12.dp)) {
                    drawCircle(color = OverlayColors.Green, radius = size.minDimension / 2f)
                    drawCircle(color = Color.White, radius = size.minDimension / 2f, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f))
                }
            }
        }
    }
}
