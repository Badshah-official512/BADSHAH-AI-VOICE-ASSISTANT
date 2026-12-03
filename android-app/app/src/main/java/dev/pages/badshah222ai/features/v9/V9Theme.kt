package dev.pages.badshah222ai.features.v9

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pages.badshah222ai.R
import kotlin.math.sin

/**
 * BADSHAH AI v9.0 shared design tokens + components (Team D).
 *
 * Source: APK-DESIGN.md §1 (Royal Red design system). NO BLUR anywhere:
 * depth comes from layered solid surfaces + 1px borders + glow shadows
 * only. English-only UI text. Face Lock: BADSHAH's face is always
 * [R.drawable.badshah_portrait], never user-changeable.
 *
 * Typography (Integration, Team A): Baloo 2 (display) + Inter (body) now
 * live in res/font (Google Fonts, variable TTFs). [V9DisplayFamily] /
 * [V9BodyFamily] are the swap points Team D left — screens use them
 * through V9TopBar / AskBadshahPill and the settings scaffold.
 */

// ---- Royal Red tokens (APK-DESIGN §1) ----
object V9 {
    val Bg0 = Color(0xFF060202)
    val Bg1 = Color(0xFF0D0606)
    val Panel = Color(0xFF1B1010)
    val Panel2 = Color(0xFF251616)
    val Line = Color(0xFFFF4040).copy(alpha = 0.22f)
    val Line2 = Color(0xFFFF4040).copy(alpha = 0.38f)
    val Red = Color(0xFFF3122E)
    val Red2 = Color(0xFFFF2E45)
    val RedDeep = Color(0xFFA8001B)
    val Gold = Color(0xFFF6C445)
    val Gold2 = Color(0xFFC9962A)
    val GoldSoft = Color(0xFFFFE08A)
    val Ink = Color(0xFFFBF5F1)
    val Mut = Color(0xFFB39E97)
    val Mut2 = Color(0xFF8A7871)
    val Green = Color(0xFF22C55E)
    val Amber = Color(0xFFF59E0B)

    /** Primary-button gradient: 135deg #FF2E45 -> #C40020 55% -> #8F0016. */
    val RedGradient = Brush.linearGradient(
        listOf(Color(0xFFFF2E45), Color(0xFFC40020), Color(0xFF8F0016))
    )
    val RedGradientHorizontal = Brush.horizontalGradient(
        listOf(Color(0xFFFF2E45), Color(0xFFC40020), Color(0xFF8F0016))
    )
}

/** Route constants for the 12 Team D screens (A1–A12). */
object V9Routes {
    const val A1_CHAT = "a1_chat"
    const val A2_CALL = "a2_call"
    const val A3_IMAGE = "a3_image"
    const val A4_VIDEO = "a4_video"
    const val A5_TOOLS = "a5_tools"
    const val A6_WEBSITE = "a6_website"
    const val A7_FEED = "a7_feed"
    const val A8_HISTORY = "a8_history"
    const val A9_MEMORY = "a9_memory"
    const val A10_CONTACTS = "a10_contacts"
    const val A11_BRIEFING = "a11_briefing"
    const val A12_WATCH = "a12_watch"
    /** Artist — perfect / realistic image creator (Boss definition
     *  2026-12-03 15:50 PKT). A Tools Hub tool screen, NOT one of the
     *  24 screens — it is a separate tool from A3 "Make An Image". */
    const val ARTIST = "artist_image"
    /** The "More" settings hub (Integration, Team A) — a nav node, not a 25th screen. */
    const val MORE = "v9_more"
}

/** Display face: Baloo 2 (APK-DESIGN §1). Body face: Inter. Variable TTFs
 *  from res/font — one Font entry covers all weights. */
val V9DisplayFamily: FontFamily = FontFamily(Font(R.font.baloo2))
val V9BodyFamily: FontFamily = FontFamily(Font(R.font.inter))

// ---- Shared components ----

@Composable
fun V9TopBar(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = V9.Ink) }
        }
        Text(
            title, Modifier.weight(1f).padding(start = if (onBack == null) 8.dp else 0.dp),
            style = MaterialTheme.typography.titleLarge, fontFamily = V9DisplayFamily, fontWeight = FontWeight.ExtraBold, color = V9.Ink,
        )
        actions()
    }
}

@Composable
fun V9Card(modifier: Modifier = Modifier, fillWidth: Boolean = true, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    var base = modifier
        .clip(RoundedCornerShape(16.dp))
        .background(V9.Panel)
        .border(1.dp, V9.Line, RoundedCornerShape(16.dp))
        .padding(14.dp)
    if (fillWidth) base = base.fillMaxWidth()
    if (onClick != null) {
        Box(base.clickable { onClick() }) { content() }
    } else {
        Box(base) { content() }
    }
}

@Composable
fun V9SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier.padding(top = 16.dp, bottom = 8.dp),
        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = V9.Ink,
    )
}

@Composable
fun V9Chip(selected: Boolean, label: String, onClick: () -> Unit) {
    FilterChip(
        selected, onClick, { Text(label) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = V9.Red, selectedLabelColor = Color.White,
            containerColor = V9.Panel, labelColor = V9.Mut,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true, selected = selected,
            borderColor = if (selected) V9.Red2 else V9.Line,
            selectedBorderColor = V9.Red2, disabledBorderColor = V9.Line,
            borderWidth = 1.dp, selectedBorderWidth = 1.dp,
        ),
    )
}

@Composable
fun V9PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick, modifier.height(52.dp),
        enabled = enabled, shape = RoundedCornerShape(26.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = Color.White, disabledContainerColor = V9.Panel2),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().height(52.dp)
                .then(if (enabled) Modifier.background(V9.RedGradientHorizontal, RoundedCornerShape(26.dp)) else Modifier.background(V9.Panel2, RoundedCornerShape(26.dp))),
            contentAlignment = Alignment.Center,
        ) { Text(text, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
    }
}

@Composable
fun V9SearchField(query: String, onQuery: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    OutlinedTextField(
        query, onQuery, modifier.fillMaxWidth(),
        placeholder = { Text(placeholder, color = V9.Mut2) },
        leadingIcon = { Icon(Icons.Default.Chat, null, tint = V9.Mut2) },
        singleLine = true, shape = RoundedCornerShape(24.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = V9.Panel, unfocusedContainerColor = V9.Panel,
            focusedBorderColor = V9.Line2, unfocusedBorderColor = V9.Line,
            focusedTextColor = V9.Ink, unfocusedTextColor = V9.Ink, cursorColor = V9.Red2,
        ),
    )
}

@Composable
fun V9EmptyState(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = V9.Mut, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun V9ErrorCard(message: String, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(V9.Red.copy(alpha = 0.15f))
            .border(1.dp, V9.Red.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message, Modifier.weight(1f), color = V9.Ink, style = MaterialTheme.typography.bodySmall)
        Text(
            "Dismiss", Modifier.clickable { onDismiss() }.padding(start = 8.dp),
            color = V9.Red2, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall,
        )
    }
}

/**
 * Bottom nav for Main screens (APK-DESIGN §1/§3 A1):
 * Chats · Calls · crown · Website · More.
 * Crown (gold star) opens the Tools Hub (A5); More opens the settings hub
 * (v9_more — Integration rewired it from Team D's temporary A7 Feed
 * mapping, now that the settings nav exists).
 */
@Composable
fun V9BottomNav(current: String, onNavigate: (String) -> Unit, modifier: Modifier = Modifier) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(V9.Panel2)
            .border(1.dp, V9.Line, RoundedCornerShape(28.dp))
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        V9NavItem(Modifier.weight(1f), Icons.Default.Chat, "Chats", current == V9Routes.A1_CHAT) { onNavigate(V9Routes.A1_CHAT) }
        V9NavItem(Modifier.weight(1f), Icons.Default.Call, "Calls", current == V9Routes.A2_CALL) { onNavigate(V9Routes.A2_CALL) }
        Column(
            Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable { onNavigate(V9Routes.A5_TOOLS) }.padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Default.Star, "Tools", tint = V9.Gold, modifier = Modifier.size(24.dp))
            Text("Tools", style = MaterialTheme.typography.labelSmall, color = V9.Gold, fontWeight = FontWeight.Bold)
        }
        V9NavItem(Modifier.weight(1f), Icons.Default.Language, "Website", current == V9Routes.A6_WEBSITE) { onNavigate(V9Routes.A6_WEBSITE) }
        V9NavItem(Modifier.weight(1f), Icons.Default.MoreHoriz, "More", current == V9Routes.MORE) { onNavigate(V9Routes.MORE) }
    }
}

@Composable
private fun V9NavItem(modifier: Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).clickable { onClick() }.padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, label, tint = if (selected) V9.Red2 else V9.Mut, modifier = Modifier.size(22.dp))
        Text(
            label, style = MaterialTheme.typography.labelSmall,
            color = if (selected) V9.Red2 else V9.Mut,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
    }
}

/**
 * "Ask BADSHAH AI" pill — copied EXACTLY from the approved v7.9 PillBarView
 * (core/FloatingOrbService.kt, "bilkol perfect" verdict — do not redesign):
 * 312dp wide, 68dp high, bg #EE1A0508, red border 1.8dp (#EBFF2E45),
 * breathing red glow, left 46dp portrait avatar with red ring, title
 * "Ask BADSHAH AI" (white bold 14.5sp) + status "Tap to talk"
 * (#DCFFB7C5, 11.5sp), 5-bar red waveform, right keyboard button (dark
 * #1A0609 + red outline) + mic button (deep red #C40020 fill + red ring).
 * Compose port keeps every measurement, colour and label identical.
 */
@Composable
fun AskBadshahPill(
    level: Float,
    onMic: () -> Unit,
    onKeyboard: () -> Unit,
    modifier: Modifier = Modifier,
    status: String = "Tap to talk",
) {
    val transition = rememberInfiniteTransition(label = "pill")
    val pulse by transition.animateFloat(
        0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Reverse), label = "pulse",
    )
    val tick by transition.animateFloat(
        0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "tick",
    )
    Box(
        modifier
            .widthIn(max = 312.dp)
            .height(68.dp)
            .shadow((6 + pulse * 6).dp, RoundedCornerShape(34.dp), ambientColor = V9.Red.copy(alpha = 0.55f), spotColor = V9.Red)
            .clip(RoundedCornerShape(34.dp))
            .background(Color(0xEE1A0508))
            .border(1.8.dp, Color(0xEBFF2E45), RoundedCornerShape(34.dp))
            .clickable { onKeyboard() }
            .padding(start = 9.dp, end = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Left: portrait avatar, 46dp, red ring (Face Lock — BADSHAH's photo).
            Image(
                painterResource(R.drawable.badshah_portrait), "BADSHAH",
                Modifier.size(46.dp).clip(CircleShape).border(2.dp, Color(0xE6FF2E45), CircleShape),
                contentScale = ContentScale.Crop,
            )
            Column(Modifier.padding(start = 8.dp).weight(1f)) {
                Text("Ask BADSHAH AI", color = Color.White, fontFamily = V9DisplayFamily, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, maxLines = 1)
                Text(status, color = Color(0xDCFFB7C5), fontSize = 11.5.sp, maxLines = 1)
            }
            // Waveform: 5 small vertical red bars, driven by voice level + shimmer.
            Row(
                Modifier.padding(end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(3.4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (i in 0 until 5) {
                    val ph = tick * 2 * Math.PI + i * 0.9
                    val h = (4.5f + 11f * level.coerceIn(0f, 1f) * (0.55f + 0.45f * sin(ph).toFloat()) + 2.5f * sin(ph).toFloat())
                        .coerceIn(4f, 20f)
                    Box(Modifier.size(3.2.dp, h.dp).clip(RoundedCornerShape(2.dp)).background(V9.Red2))
                }
            }
            // Keyboard button (dark + red outline), then mic button (deep red fill).
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(Color(0xFF1A0609))
                    .border(1.4.dp, Color(0xDCFF2E45), CircleShape).clickable { onKeyboard() },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Default.Keyboard, "Type", tint = Color.White, modifier = Modifier.size(18.dp)) }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(Color(0xFFC40020))
                    .border(1.2.dp, Color(0xE6FF2E45), CircleShape).clickable { onMic() },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Default.Mic, "Speak", tint = Color.White, modifier = Modifier.size(18.dp)) }
        }
    }
}

/** The v9.0 red orb (APK-DESIGN §4): radial-gradient sphere + glow, never blur. */
@Composable
fun V9RedOrb(state: V9OrbState, level: Float, modifier: Modifier = Modifier, lowPower: Boolean = false) {
    val transition = rememberInfiniteTransition(label = "v9orb")
    val breathe by transition.animateFloat(
        0.97f, 1.03f,
        infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breathe",
    )
    val spin by transition.animateFloat(
        0f, 360f, infiniteRepeatable(tween(8000, easing = LinearEasing), RepeatMode.Restart), label = "spin",
    )
    val pulse = (if (lowPower) 1f else breathe) * (1f + level.coerceIn(0f, 1f) * 0.10f)
    val ringAlpha = if (state == V9OrbState.Listening) 0.55f else 0.25f
    Canvas(modifier) {
        val cx = size.width / 2f; val cy = size.height / 2f
        val r = size.minDimension / 2f * pulse
        // Outer glow (radial gradient, not blur).
        drawCircle(
            brush = Brush.radialGradient(listOf(V9.Red2.copy(alpha = 0.55f), Color.Transparent), center = Offset(cx, cy), radius = r * 1.35f),
            radius = r * 1.35f, center = Offset(cx, cy),
        )
        // Sphere: centre #FF2E45 30% -> mid #F3122E -> edge #060202.
        drawCircle(
            brush = Brush.radialGradient(
                listOf(V9.Red2, V9.Red, V9.Bg0),
                center = Offset(cx, cy), radius = r,
            ),
            radius = r, center = Offset(cx, cy),
        )
        // Inner top-left highlight (a gradient stop, NOT blur).
        drawCircle(
            brush = Brush.radialGradient(
                listOf(Color.White.copy(alpha = 0.40f), Color.Transparent),
                center = Offset(cx - r * 0.25f, cy - r * 0.28f), radius = r * 0.55f,
            ),
            radius = r * 0.55f, center = Offset(cx, cy),
        )
        // Thin gold rim on the lower arc only.
        drawArc(
            color = V9.Gold.copy(alpha = 0.5f), startAngle = 30f, sweepAngle = 120f, useCenter = false,
            topLeft = Offset(cx - r, cy - r), size = androidx.compose.ui.geometry.Size(r * 2f, r * 2f),
            style = Stroke(width = r * 0.03f),
        )
        // Listening rings: 2 concentric rings expanding (approximated by pulsing strokes).
        if (state == V9OrbState.Listening) {
            val ringR = r * (1.08f + 0.08f * sin(spin * Math.PI / 180.0).toFloat())
            drawCircle(color = V9.Red2.copy(alpha = ringAlpha), radius = ringR, center = Offset(cx, cy), style = Stroke(width = 3f))
            drawCircle(color = V9.Gold.copy(alpha = ringAlpha * 0.7f), radius = ringR * 1.12f, center = Offset(cx, cy), style = Stroke(width = 2f))
        }
        // Thinking: rotating gold arc.
        if (state == V9OrbState.Thinking) {
            drawArc(
                color = V9.Gold, startAngle = spin, sweepAngle = 110f, useCenter = false,
                topLeft = Offset(cx - r * 1.08f, cy - r * 1.08f),
                size = androidx.compose.ui.geometry.Size(r * 2.16f, r * 2.16f), style = Stroke(width = 4f),
            )
        }
    }
}

enum class V9OrbState { Idle, Listening, Speaking, Thinking, Error }

/**
 * Call waves v2 (APK-DESIGN §4): 5 bars each side of the centre, solid red
 * #FF2E45 with glow, heights animate 0.4s ease-in-out infinite alternate.
 */
@Composable
fun V9Waveform(level: Float, speaking: Boolean, modifier: Modifier = Modifier, barWidth: Dp = 5.dp) {
    val transition = rememberInfiniteTransition(label = "wave")
    val phase by transition.animateFloat(
        0f, 1f, infiniteRepeatable(tween(400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "phase",
    )
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0 until 10) {
            val wave = if (speaking) kotlin.math.abs(sin((phase * Math.PI + i * 0.7))).toFloat() else 0.25f
            val h = (8f + level.coerceIn(0f, 1f) * 26f * wave + 6f * wave).coerceIn(8f, 44f)
            Box(
                Modifier.size(barWidth, h.dp)
                    .shadow(4.dp, RoundedCornerShape(3.dp), ambientColor = V9.Red2)
                    .clip(RoundedCornerShape(3.dp)).background(V9.Red2),
            )
        }
    }
}

fun formatDuration(totalSeconds: Long): String {
    val m = totalSeconds / 60; val s = totalSeconds % 60
    return "%02d:%02d".format(m, s)
}

fun formatAgo(epochMs: Long): String {
    val mins = (System.currentTimeMillis() - epochMs) / 60000
    return when {
        mins < 1 -> "Just now"
        mins < 60 -> "$mins min ago"
        mins < 1440 -> "${mins / 60} hr ago"
        else -> "${mins / 1440} days ago"
    }
}
