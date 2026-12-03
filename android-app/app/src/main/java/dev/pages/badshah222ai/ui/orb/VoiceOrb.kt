package dev.pages.badshah222ai.ui.orb

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import dev.pages.badshah222ai.ui.character.CharState
import dev.pages.badshah222ai.ui.theme.Bad
import dev.pages.badshah222ai.ui.theme.OrbOrange

/**
 * The BADSHAH voice orb: a procedural Earth globe made of glowing dots
 * (EARTH-ORB-DESIGN.md, Pinterest pin 794252084316690804) — dotted
 * gold-white continent outlines, amber land fill, dim ocean speckle and a
 * molten ember rim, rotating eastward once per 32 s, Africa centred at
 * rest (the poster frame). Drawn entirely on Canvas; no video asset, no
 * blur — glow is layered solid dots + alpha only.
 *
 * It breathes (radius 0.97–1.03, period [pulseMs] from the 100-feeling
 * feed, 1200–2600 ms), swells with the live mic [level], and changes
 * colour with the assistant's state. The current feeling tints the
 * LIGHT — rim, halo and dots shift toward [feelingColor] (spec §4.2) —
 * while the continents' shape never changes.
 *
 * Signature: the original (state, level, lowPower, modifier, pulseMs)
 * parameters are unchanged, so every existing call site compiles as-is;
 * [feelingColor]/[energy] are optional — the overlay bubble/panel pass
 * the live feeling, ChatScreen leaves the default ember look.
 *
 * Low power (spec §3.4): rotation FREEZES at the poster phase, twinkle /
 * sparks / arc / ocean stop, breathe continues at reduced amplitude
 * (0.99–1.01, 2400 ms), rim at 0.7×.
 *
 * Sizes / LOD (spec §5.3): ≥64 dp full globe; 32–64 dp outline + fill +
 * rim (no ocean, arc or sparks); <32 dp (the 26 dp message avatar) rim +
 * ~120 front outline dots only.
 */
@Composable
fun VoiceOrb(
    state: CharState,
    level: Float,
    lowPower: Boolean,
    modifier: Modifier = Modifier,
    pulseMs: Long = 2200L,
    feelingColor: Color? = null,
    energy: Float = 0.5f,
) {
    val transition = rememberInfiniteTransition(label = "orb")
    // 32 s/rev eastward rotation; 360° ≡ 0° so the restart is seamless.
    val rotationDeg by transition.animateFloat(
        0f, 360f,
        infiniteRepeatable(tween(EarthGlobe.ROTATION_PERIOD_MS.toInt(), easing = LinearEasing)),
        label = "rotation",
    )
    val breathe by transition.animateFloat(
        0.97f, 1.03f,
        infiniteRepeatable(tween(pulseMs.toInt().coerceIn(800, 4000), easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breathe",
    )
    val breatheLow by transition.animateFloat(
        0.99f, 1.01f,
        infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breatheLow",
    )
    // Orbital-arc precession, 60 s; THINKING gold arc, 3 s linear.
    val arcPrecession by transition.animateFloat(
        0f, 360f,
        infiniteRepeatable(tween(EarthGlobe.ARC_PRECESSION_MS.toInt(), easing = LinearEasing)),
        label = "arcPrecession",
    )
    val thinkingRot by transition.animateFloat(
        0f, 360f,
        infiniteRepeatable(tween(3000, easing = LinearEasing)),
        label = "thinking",
    )
    val frame = remember { EarthGlobeFrame() }
    // One reused android Paint for the bucketed drawPoints calls.
    val dotPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeCap = android.graphics.Paint.Cap.ROUND
        }
    }
    val density = LocalDensity.current
    val lvl = level.coerceIn(0f, 1f)
    val en = energy.coerceIn(0f, 1f)
    // State colours drive the halo + arcs (spec §4.6); the feeling wins
    // for rim/dots/fill and for the halo colour when one is set.
    val stateColor = when (state) {
        CharState.Error -> Bad
        CharState.Speaking -> Color(0xFFFF2E45)
        CharState.Listening -> OrbOrange
        CharState.Thinking, CharState.Working -> Color(0xFFF6C445)
        CharState.Idle -> Color(0xFFFF2E45)
    }
    val haloColor = feelingColor ?: stateColor
    val haloAlpha = if (feelingColor != null) 0.25f + 0.35f * en else 0.32f
    val feelingArgb = feelingColor?.let {
        android.graphics.Color.rgb(
            (it.red * 255).toInt(), (it.green * 255).toInt(), (it.blue * 255).toInt(),
        )
    }
    Canvas(modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val sizeDp = size.minDimension / density.density
        val lod = EarthGlobe.lodForSizeDp(sizeDp)
        val pulse = (if (lowPower) breatheLow else breathe) * (1f + lvl * 0.10f)
        val r = size.minDimension / 2f * pulse
        val globeR = r * (1f + 0.05f * lvl) // mic level swells the globe
        val now = System.currentTimeMillis()
        val angleRad = if (lowPower) {
            EarthGlobe.angleRad(EarthGlobe.REST_CENTRE_LON_DEG) // frozen poster phase
        } else {
            EarthGlobe.angleRadFromRotation(rotationDeg)
        }
        // Twinkle (2.4 s per-dot cycle), 1 s flicker re-roll and sparks all
        // run off wall time inside the frame.
        val twinkleMs = now
        frame.compute(
            cx = cx, cy = cy, radius = globeR, angleRad = angleRad,
            timeMs = twinkleMs, level = lvl, energy = en,
            feelingArgb = feelingArgb, lowPower = lowPower, lod = lod,
        )

        // Outer halo (feeling colour exactly when set), 1.12 R.
        drawCircle(
            brush = Brush.radialGradient(
                listOf(haloColor.copy(alpha = haloAlpha), Color.Transparent),
                center = Offset(cx, cy), radius = globeR * EarthGlobe.HALO_R,
            ),
            radius = globeR * EarthGlobe.HALO_R, center = Offset(cx, cy),
        )

        // Faint orbital arc BEHIND the globe (full size only, never in
        // low power; barely visible by design — spec §2.6).
        if (lod == EarthGlobe.Lod.FULL && !lowPower) {
            rotate(arcPrecession, pivot = Offset(cx, cy)) {
                drawOval(
                    color = Color(0xFFFFE9C4).copy(alpha = 0.30f),
                    topLeft = Offset(cx - globeR * EarthGlobe.ARC_R, cy - globeR * EarthGlobe.ARC_R * 0.41f),
                    size = androidx.compose.ui.geometry.Size(
                        globeR * EarthGlobe.ARC_R * 2f, globeR * EarthGlobe.ARC_R * 0.82f,
                    ),
                    style = Stroke(width = (globeR * 0.008f).coerceAtLeast(1f)),
                )
            }
        }

        // The globe itself: bucketed drawPoints (glow pass, then core
        // pass) on the native canvas — no per-dot allocation.
        val native = drawContext.canvas.nativeCanvas
        for (b in 0 until EarthGlobeFrame.BUCKET_COUNT) {
            val count = frame.bucketCount[b]
            if (count == 0) continue
            val start = frame.bucketStart[b] * 2
            val floats = count * 2
            dotPaint.color = frame.bucketColor[b]
            // QA-FIX F4: glow halo = GLOW_FACTOR × core radius (was a
            // local 2.3× literal). Keep in sync with AgenticOrbView.
            dotPaint.strokeWidth = frame.bucketRadiusPx[b] * 2f * EarthGlobe.GLOW_FACTOR
            dotPaint.alpha = frame.bucketGlowAlpha[b]
            native.drawPoints(frame.xy, start, floats, dotPaint)
            dotPaint.strokeWidth = frame.bucketRadiusPx[b] * 2f
            dotPaint.alpha = frame.bucketCoreAlpha[b]
            native.drawPoints(frame.xy, start, floats, dotPaint)
        }

        // Continuous molten-edge ring at 0.935 R (spec §2.3).
        drawCircle(
            color = Color(frame.rimRingColor).copy(alpha = 0.5f),
            radius = globeR * EarthGlobe.RIM_RING_R,
            center = Offset(cx, cy),
            style = Stroke(width = (globeR * EarthGlobe.RIM_RING_WIDTH).coerceAtLeast(1f)),
        )

        // Stray sparks outside the globe (full size only).
        if (frame.sparkDrawCount > 0) {
            for (s in 0 until frame.sparkDrawCount) {
                dotPaint.color = EarthGlobe.OUTLINE
                dotPaint.alpha = frame.sparkAlpha[s]
                dotPaint.strokeWidth = frame.sparkRadiusPx[s] * 2f
                native.drawPoint(frame.sparkX[s], frame.sparkY[s], dotPaint)
            }
        }

        // THINKING: rotating gold arc just outside the globe (kept).
        if (state == CharState.Thinking || state == CharState.Working) {
            val arcRect = androidx.compose.ui.geometry.Rect(
                cx - globeR - 4f * density.density, cy - globeR - 4f * density.density,
                cx + globeR + 4f * density.density, cy + globeR + 4f * density.density,
            )
            drawArc(
                color = Color(EarthGlobe.THINKING_GOLD),
                startAngle = thinkingRot, sweepAngle = 120f, useCenter = false,
                topLeft = arcRect.topLeft, size = arcRect.size,
                style = Stroke(width = 2.5f * density.density),
            )
        }
    }
}
