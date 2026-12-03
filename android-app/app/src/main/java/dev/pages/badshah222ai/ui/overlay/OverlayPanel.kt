package dev.pages.badshah222ai.ui.overlay

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pages.badshah222ai.ui.character.CharState
import dev.pages.badshah222ai.ui.motion.agEntrance
import dev.pages.badshah222ai.ui.motion.agFloat
import dev.pages.badshah222ai.ui.motion.agOrbFloat
import dev.pages.badshah222ai.ui.orb.VoiceOrb

/**
 * Overlay panel (APK-DESIGN §4 / DESIGN-SYSTEM-V2 §6): 320x420dp, white
 * neomorphic [OverlayColors.Panel], [OverlayColors.Line2] border, blue glow.
 * Orb top, live transcript lines (newest first), mic + end buttons,
 * guardian dot. Collapses back to the bubble ([OverlayBubble]). The panel
 * never covers the full screen; the app underneath stays visible and
 * dimmed — see [OverlayScrim] (solid dark at 60% opacity, NOT blur).
 *
 * Talking UI: transcript lines under the orb, newest slides up (the list
 * is newest-first); user lines right-aligned in red-tinted bubbles, AI
 * lines left-aligned in panel bubbles. "Listening…" label with animated
 * dots. Orb states per §4 (idle / listening / speaking / thinking /
 * emotion glow) come from [OverlayUiState] via [VoiceOrb] + the emotion
 * glow ring.
 *
 * NO BLUR anywhere (§1 binding): no frosted glass, no blurred background
 * — depth from solid surfaces + 1px borders + glow only.
 */
@Composable
fun OverlayPanel(
    state: OverlayUiState,
    onMicClick: () -> Unit,
    onEndClick: () -> Unit,
    onCollapse: () -> Unit,
    onStopWatch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Antigravity (AG-A21): panel rises 24dp + fades in on expand.
    // Wave 2 (A4): was a FIXED 320x420dp panel — it filled / overflowed
    // <=320dp-wide phones and the fixed 420dp height could clip on short
    // screens. It is now 90% of the host width capped at 320dp, and at most
    // 85% of the host height capped at 560dp. Anchoring is unchanged:
    // OverlayHost.kt centres it in a fillMaxSize Box over the scrim.
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth(0.9f)
            .widthIn(max = 320.dp),
    ) {
        val panelHeight = (maxHeight * 0.85f).coerceAtMost(560.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(panelHeight)
                .agEntrance()
                .shadow(
                    elevation = 16.dp,
                    shape = RoundedCornerShape(20.dp),
                    ambientColor = OverlayColors.Blue.copy(alpha = 0.45f),
                    spotColor = OverlayColors.Blue.copy(alpha = 0.45f),
                )
                .background(OverlayColors.Panel, RoundedCornerShape(20.dp))
                .border(1.dp, OverlayColors.Line2, RoundedCornerShape(20.dp))
            .padding(16.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Orb top (+ guardian dot) + collapse handle.
            Box(contentAlignment = Alignment.Center) {
                // Team F (v9.0): the glow colour + strength follow the
                // current feeling when one is set (OrbEmotions), else the
                // Awareness emotion, else the BADSHAH red default.
                val glowColor = OrbEmotions.glowColor(state.feeling, state.emotion)
                val glowAlpha = OrbEmotions.glowAlpha(state.feeling, defaultAlpha = 0.35f)
                Canvas(modifier = Modifier.size(120.dp)) {
                    drawCircle(
                        brush = androidx.compose.ui.graphics.Brush.radialGradient(
                            listOf(glowColor.copy(alpha = glowAlpha), Color.Transparent),
                            center = center,
                            radius = size.minDimension / 2f,
                        ),
                        radius = size.minDimension / 2f,
                        center = center,
                    )
                }
                // Earth globe (v9.0): one style lookup drives the feeling's
                // pulse, rim/dot tint and energy (OrbEmotions §4.2);
                // null = ember default.
                val feelingStyle = state.feeling?.let { OrbEmotions.styleFor(it) }
                VoiceOrb(
                    state = state.charState,
                    level = state.level,
                    lowPower = state.lowPower,
                    // Antigravity (AG-A21): panel orb top bobs ±4dp, 3.0s
                    // (this VoiceOrb instance's single float).
                    modifier = Modifier.size(104.dp).agOrbFloat(),
                    // Fix pass (2026-12-03): pulse speed follows the current
                    // feeling (OrbEmotions, 1200–2600 ms); no feeling = 2200 ms.
                    pulseMs = feelingStyle?.pulseMs ?: 2200L,
                    feelingColor = feelingStyle?.color,
                    energy = feelingStyle?.energy ?: 0.5f,
                )
                // Guardian dot (§5.2): green = screen watch ON. Tap = stop.
                if (state.screenWatchOn) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(14.dp)
                            .clickable { onStopWatch() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(modifier = Modifier.size(14.dp)) {
                            drawCircle(color = OverlayColors.Green, radius = size.minDimension / 2f)
                            drawCircle(color = Color.White, radius = size.minDimension / 2f, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f))
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            if (state.screenWatchOn) {
                // "Watching screen" pill — one of the three mandatory
                // visible indicators (§7.7). Tap = one-tap stop.
                // Antigravity (AG-A23): "Watching" pill gentle bob ±2dp.
                Box(
                    modifier = Modifier
                        .agFloat(2f)
                        .background(OverlayColors.Green.copy(alpha = 0.16f), RoundedCornerShape(999.dp))
                        .border(1.dp, OverlayColors.Green.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
                        .clickable { onStopWatch() }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Watching screen — tap to stop",
                        color = OverlayColors.Green,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
            }
            ListeningLabel(listening = state.listening, charState = state.charState)
            Spacer(modifier = Modifier.height(8.dp))
            // Live transcript, newest first.
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                reverseLayout = true,
                verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Top),
            ) {
                items(state.transcript.sortedByDescending { it.atMs }) { line ->
                    TranscriptBubble(line = line)
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            // Mic + end buttons, collapse handle.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .background(OverlayColors.Blue, CircleShape)
                        .clickable { onMicClick() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text = "Mic", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.width(16.dp))
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .background(OverlayColors.Red2, CircleShape)
                        .clickable { onEndClick() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text = "End", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.width(16.dp))
                Box(
                    modifier = Modifier
                        // Wave 2 touch target: was 40dp, raised to the 44dp
                        // minimum (Mic / End are already 52dp).
                        .size(44.dp)
                        .background(OverlayColors.Panel2, CircleShape)
                        .border(1.dp, OverlayColors.Line2, CircleShape)
                        .clickable { onCollapse() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text = "⌄", color = OverlayColors.Ink, fontSize = 18.sp, textAlign = TextAlign.Center)
                }
            }
        }
    }
}
}

@Composable
private fun ListeningLabel(listening: Boolean, charState: CharState) {
    val transition = rememberInfiniteTransition(label = "dots")
    val dotAlpha by transition.animateFloat(
        0.2f, 1f,
        infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
        label = "dotAlpha",
    )
    val label = when {
        listening -> "Listening"
        charState == CharState.Speaking -> "Speaking"
        charState == CharState.Thinking || charState == CharState.Working -> "Thinking"
        else -> "BADSHAH AI"
    }
    Text(
        text = if (listening) "$label…" else label,
        color = OverlayColors.Mut.copy(alpha = if (listening) dotAlpha else 1f),
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
    )
}

@Composable
private fun TranscriptBubble(line: OverlayTranscriptLine) {
    val isUser = line.who == "user"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Box(
            modifier = Modifier
                .background(
                    if (isUser) OverlayColors.Blue.copy(alpha = 0.12f) else OverlayColors.Panel2,
                    RoundedCornerShape(12.dp),
                )
                .border(
                    1.dp,
                    if (isUser) OverlayColors.Blue.copy(alpha = 0.5f) else OverlayColors.Line2,
                    RoundedCornerShape(12.dp),
                )
                .padding(horizontal = 10.dp, vertical = 7.dp),
        ) {
            Text(
                text = line.text,
                color = OverlayColors.Ink,
                fontSize = 13.sp,
            )
        }
    }
}

/**
 * Dim behind the panel (§4): the app underneath stays visible, dimmed
 * with solid dark navy #0A1128 at 60% opacity — NOT blur. Tap the dim =
 * collapse. (Dark, not pastel: a pastel dim would not dim a light screen.)
 */
@Composable
fun OverlayScrim(onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0A1128).copy(alpha = 0.60f))
            .clickable { onDismiss() },
    )
}
