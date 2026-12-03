package dev.pages.badshah222ai.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke

// DESIGN-SYSTEM-V2 §1.3: the rainbow is RETIRED — not compatible with
// white/black/blue. `rememberRgbColor` (full-rainbow hue rotation) is DELETED:
// it had ZERO call sites anywhere in the staged tree (verified 2026-12-03),
// so nothing depends on it. The red / green / violet washes in AmbientLights
// are deleted with it. What remains is a blue-only breathing wash (royal blue
// + navy + white radial washes at <=20% alpha, same 3.4s pulse) and
// TapLightBurst, which now defaults to royal blue.

/**
 * A soft BLUE-ONLY light wash across a whole screen surface, breathing
 * slowly. Draw this behind a screen's content (inside a Box) for the
 * ambient lighting. Royal blue + navy + white only — no red, no green,
 * no violet, no hue rotation.
 */
@Composable
fun AmbientLights(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "ambient")
    val pulse by transition.animateFloat(
        0.55f, 1f,
        infiniteRepeatable(tween(3400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse",
    )
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(Brush.radialGradient(listOf(Color(0xFF2563EB).copy(alpha = 0.20f * pulse), Color.Transparent), center = Offset(w * 0.08f, h * 0.05f), radius = w * 0.75f))
        drawRect(Brush.radialGradient(listOf(Color(0xFF1343A7).copy(alpha = 0.18f * pulse), Color.Transparent), center = Offset(w * 0.95f, h * 0.30f), radius = w * 0.70f))
        drawRect(Brush.radialGradient(listOf(Color(0xFFFFFFFF).copy(alpha = 0.16f * pulse), Color.Transparent), center = Offset(w * 0.15f, h * 0.95f), radius = w * 0.80f))
        drawRect(Brush.radialGradient(listOf(Color(0xFF3090FC).copy(alpha = 0.15f * pulse), Color.Transparent), center = Offset(w * 0.90f, h * 0.92f), radius = w * 0.65f))
    }
}

/**
 * One expanding ring of light, fired every time [trigger] changes — the "touch it and
 * it lights up" burst for the hero portrait and the call-screen orb.
 * Defaults to royal blue #1D5DDF (DESIGN-SYSTEM-V2 §1.3).
 */
@Composable
fun TapLightBurst(trigger: Int, color: Color = Color(0xFF1D5DDF), modifier: Modifier = Modifier) {
    val progress = remember { Animatable(1f) }
    LaunchedEffect(trigger) {
        if (trigger > 0) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(650, easing = FastOutSlowInEasing))
        }
    }
    if (progress.value < 1f) {
        Canvas(modifier) {
            val p = progress.value
            val r = (size.minDimension / 2f) * (0.35f + p * 0.85f)
            drawCircle(color.copy(alpha = (1f - p) * 0.8f), radius = r, style = Stroke(width = 3f + (1f - p) * 9f))
            drawCircle(color.copy(alpha = (1f - p) * 0.22f), radius = r * 0.8f)
        }
    }
}
