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
import androidx.compose.material.icons.filled.Error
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import dev.pages.badshah222ai.ui.motion.agDrift
import dev.pages.badshah222ai.ui.motion.agLift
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
 * Source: DESIGN-SYSTEM-V2-WHITE-BLUE.md §1–§2 (White / Black / Blue,
 * neomorphic). Supersedes the Royal Red system (APK-DESIGN §1) as the MAIN
 * palette. NO BLUR anywhere: depth comes from layered solid surfaces +
 * 1px borders + neomorphic shadows only. English-only UI text. Face Lock:
 * BADSHAH's face is always [R.drawable.badshah_portrait], never
 * user-changeable.
 *
 * Tokens are state-backed so the A15 dark-mode toggle re-themes every
 * screen that reads them; [V9.applyMode] is called by BadshahTheme.
 * Light mode (§1.1) is the DEFAULT. Dark mode (§1.2) is a DERIVED
 * inversion, NOT measured from the pin — Boss confirms against one dark
 * mock (open item O-1). "Red" names below are ERROR / DESTRUCTIVE aliases
 * only (§5): primary actions use Blue. Never use V9.Red for a primary.
 *
 * Typography (Integration, Team A): Baloo 2 (display) + Inter (body) now
 * live in res/font (Google Fonts, variable TTFs). [V9DisplayFamily] /
 * [V9BodyFamily] are the swap points Team D left — screens use them
 * through V9TopBar / AskBadshahPill and the settings scaffold.
 */

// ---- White / Black / Blue tokens (DESIGN-SYSTEM-V2 §1) ----
// Light-mode values are the initial values (light is the DEFAULT).
// Blue / gold / green / amber are IDENTICAL in both modes.
object V9 {
    var Bg0 by mutableStateOf(Color(0xFFE8EEFA))
    var Bg1 by mutableStateOf(Color(0xFFDBE4F5))
    var BgGradient by mutableStateOf(
        Brush.verticalGradient(listOf(Color(0xFFE8EEFA), Color(0xFFDBE4F5)))
    )
    var Panel by mutableStateOf(Color(0xFFFFFFFF))
    var Panel2 by mutableStateOf(Color(0xFFEDF2FC))
    var Line by mutableStateOf(Color(0xFFD8E0F2))
    var Line2 by mutableStateOf(Color(0xFFB9C6E8))
    var Ink by mutableStateOf(Color(0xFF0A1128))
    var Mut by mutableStateOf(Color(0xFF414C68))
    var Mut2 by mutableStateOf(Color(0xFF55617A))
    // Neomorphic shadow colours (§2): dark drop rgba(163,177,198,.55),
    // light highlight rgba(255,255,255,.95).
    var ShadowDark by mutableStateOf(Color(0x8CA3B1C6))
    var ShadowLight by mutableStateOf(Color(0xF2FFFFFF))

    val Blue = Color(0xFF1D5DDF)
    val BlueBright = Color(0xFF3090FC)
    val BlueDeep = Color(0xFF1343A7)
    val LinkBlue = Color(0xFF3162E3)
    val CheckboxBlue = Color(0xFF2B6CFD)

    /** Primary-button gradient: 135deg #3090FC -> #1D5DDF 55% -> #1343A7. */
    val BlueGradient = Brush.linearGradient(
        listOf(Color(0xFF3090FC), Color(0xFF1D5DDF), Color(0xFF1343A7))
    )
    val BlueGradientHorizontal = Brush.horizontalGradient(
        listOf(Color(0xFF3090FC), Color(0xFF1D5DDF), Color(0xFF1343A7))
    )

    // Error / destructive ONLY (§5). Same values in both modes.
    val ErrorRed = Color(0xFFF3122E)
    val Red = ErrorRed
    val Red2 = Color(0xFFFF2E45)
    val RedDeep = Color(0xFFA8001B)
    val RedGradient = Brush.linearGradient(
        listOf(Color(0xFFFF2E45), Color(0xFFC40020), Color(0xFF8F0016))
    )
    val RedGradientHorizontal = Brush.horizontalGradient(
        listOf(Color(0xFFFF2E45), Color(0xFFC40020), Color(0xFF8F0016))
    )

    // Gold — Premium / brand / logo ONLY (§5). Unchanged values.
    val Gold = Color(0xFFF6C445)
    val Gold2 = Color(0xFFC9962A)
    val GoldSoft = Color(0xFFFFE08A)
    val Green = Color(0xFF22C55E)
    val Amber = Color(0xFFF59E0B)

    /**
     * Switch the state-backed tokens between light (§1.1) and dark (§1.2).
     * Dark values are DERIVED, not pin-measured — Boss confirms against one
     * dark mock (O-1); if he rejects a value, only the dark branch changes.
     * Called by BadshahTheme (LaunchedEffect on the dark-mode toggle).
     */
    fun applyMode(dark: Boolean) {
        if (dark) {
            Bg0 = Color(0xFF0A1128)
            Bg1 = Color(0xFF141D33)
            BgGradient = Brush.verticalGradient(listOf(Color(0xFF0A1128), Color(0xFF141D33)))
            Panel = Color(0xFF1B2745)
            Panel2 = Color(0xFF141D33)
            Line = Color(0xFFFFFFFF).copy(alpha = 0.10f)
            Line2 = Color(0xFFFFFFFF).copy(alpha = 0.18f)
            Ink = Color(0xFFF4F7FE)
            Mut = Color(0xFFA6B2CC)
            Mut2 = Color(0xFFA6B2CC)
            ShadowDark = Color(0x73000000) // rgba(0,0,0,.45)
            ShadowLight = Color(0x14FFFFFF) // rgba(255,255,255,.08)
        } else {
            Bg0 = Color(0xFFE8EEFA)
            Bg1 = Color(0xFFDBE4F5)
            BgGradient = Brush.verticalGradient(listOf(Color(0xFFE8EEFA), Color(0xFFDBE4F5)))
            Panel = Color(0xFFFFFFFF)
            Panel2 = Color(0xFFEDF2FC)
            Line = Color(0xFFD8E0F2)
            Line2 = Color(0xFFB9C6E8)
            Ink = Color(0xFF0A1128)
            Mut = Color(0xFF414C68)
            Mut2 = Color(0xFF55617A)
            ShadowDark = Color(0x8CA3B1C6)
            ShadowLight = Color(0xF2FFFFFF)
        }
    }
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
    /** Automation System (v9.0.1) — a Tools Hub tool screen, NOT one of
     *  the 24 screens. */
    const val AUTOMATION = "automation"
    /** Browser (v9.0.1) — a native tool screen that manages browsing
     *  through the user's Chrome; it does not render pages itself. */
    const val BROWSER = "browser"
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
    // White raised neomorphic card (§2): 8dp drop shadow + white highlight.
    var base = modifier
        .shadow(8.dp, RoundedCornerShape(16.dp), spotColor = V9.ShadowDark, ambientColor = V9.ShadowLight)
        .clip(RoundedCornerShape(16.dp))
        .background(V9.Panel)
        .border(1.dp, V9.Line, RoundedCornerShape(16.dp))
        .padding(14.dp)
    if (fillWidth) base = base.fillMaxWidth()
    if (onClick != null) {
        // Antigravity (AG §5): tappable cards lift −4dp on touch.
        Box(base.agLift().clickable { onClick() }) { content() }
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
            selectedContainerColor = V9.Blue, selectedLabelColor = Color.White,
            containerColor = V9.Panel, labelColor = V9.Mut,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true, selected = selected,
            borderColor = if (selected) V9.Blue else V9.Line,
            selectedBorderColor = V9.Blue, disabledBorderColor = V9.Line,
            borderWidth = 1.dp, selectedBorderWidth = 1.dp,
        ),
    )
}

@Composable
fun V9PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick, modifier.height(52.dp).agLift(),
        enabled = enabled, shape = RoundedCornerShape(26.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = Color.White, disabledContainerColor = V9.Panel2),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().height(52.dp)
                .then(if (enabled) Modifier.background(V9.BlueGradientHorizontal, RoundedCornerShape(26.dp)) else Modifier.background(V9.Panel2, RoundedCornerShape(26.dp))),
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
            focusedTextColor = V9.Ink, unfocusedTextColor = V9.Ink, cursorColor = V9.Blue,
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
    // White card, red icon, navy text (§9) — error text itself stays navy.
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(V9.Panel)
            .border(1.dp, V9.ErrorRed.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Error, "Error", tint = V9.ErrorRed, modifier = Modifier.size(20.dp))
        Text(message, Modifier.weight(1f).padding(start = 8.dp), color = V9.Ink, style = MaterialTheme.typography.bodySmall)
        Text(
            "Dismiss", Modifier.clickable { onDismiss() }.padding(start = 8.dp),
            color = V9.ErrorRed, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall,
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
        Icon(icon, label, tint = if (selected) V9.Blue else V9.Mut, modifier = Modifier.size(22.dp))
        Text(
            label, style = MaterialTheme.typography.labelSmall,
            color = if (selected) V9.Blue else V9.Mut,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
    }
}

/**
 * "Ask BADSHAH AI" pill — copied EXACTLY from the approved v7.9 PillBarView
 * (core/FloatingOrbService.kt, "bilkol perfect" verdict — do not redesign):
 * 312dp wide, 68dp high, bg #EE050A1A, blue border 1.8dp (#EB1D5DDF),
 * breathing blue glow, left 46dp portrait avatar with blue ring, title
 * "Ask BADSHAH AI" (white bold 14.5sp) + status "Tap to talk"
 * (#DCC5B7FF, 11.5sp), 5-bar blue waveform, right keyboard button (dark
 * #06091A + blue outline) + mic button (blue gradient fill + blue ring).
 * Compose port keeps every measurement and label identical. Colours:
 * Boss order 2026-12-03 (pill/rings blue) — red → blue, design untouched.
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
            .shadow((6 + pulse * 6).dp, RoundedCornerShape(34.dp), ambientColor = V9.Blue.copy(alpha = 0.55f), spotColor = V9.Blue)
            .clip(RoundedCornerShape(34.dp))
            .background(Color(0xEE050A1A))
            .border(1.8.dp, Color(0xEB1D5DDF), RoundedCornerShape(34.dp))
            .clickable { onKeyboard() }
            .padding(start = 9.dp, end = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Left: portrait avatar, 46dp, blue ring (Face Lock — BADSHAH's photo).
            Image(
                painterResource(R.drawable.badshah_portrait), "BADSHAH",
                Modifier.size(46.dp).clip(CircleShape).border(2.dp, Color(0xE61D5DDF), CircleShape),
                contentScale = ContentScale.Crop,
            )
            Column(Modifier.padding(start = 8.dp).weight(1f)) {
                Text("Ask BADSHAH AI", color = Color.White, fontFamily = V9DisplayFamily, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, maxLines = 1)
                Text(status, color = Color(0xDCC5B7FF), fontSize = 11.5.sp, maxLines = 1)
            }
            // Waveform: 5 small vertical blue bars, driven by voice level + shimmer.
            Row(
                Modifier.padding(end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(3.4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (i in 0 until 5) {
                    val ph = tick * 2 * Math.PI + i * 0.9
                    val h = (4.5f + 11f * level.coerceIn(0f, 1f) * (0.55f + 0.45f * sin(ph).toFloat()) + 2.5f * sin(ph).toFloat())
                        .coerceIn(4f, 20f)
                    Box(Modifier.size(3.2.dp, h.dp).clip(RoundedCornerShape(2.dp)).background(V9.Blue))
                }
            }
            // Keyboard button (dark + blue outline), then mic button (blue gradient fill).
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(Color(0xFF06091A))
                    .border(1.4.dp, Color(0xDC1D5DDF), CircleShape).clickable { onKeyboard() },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Default.Keyboard, "Type", tint = Color.White, modifier = Modifier.size(18.dp)) }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(V9.BlueGradient)
                    .border(1.2.dp, Color(0xE61D5DDF), CircleShape).clickable { onMic() },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Default.Mic, "Speak", tint = Color.White, modifier = Modifier.size(18.dp)) }
        }
    }
}

/**
 * Call waves v2 (APK-DESIGN §4 / DESIGN-SYSTEM-V2 §6): 5 bars each side of
 * the centre, solid royal blue #1D5DDF with blue glow — the bars are call-UI
 * chrome, not the orb itself, so they follow the white/black/blue palette.
 * Heights animate 0.4s ease-in-out infinite alternate.
 */
@Composable
fun V9Waveform(level: Float, speaking: Boolean, modifier: Modifier = Modifier, barWidth: Dp = 5.dp) {
    val transition = rememberInfiniteTransition(label = "wave")
    val phase by transition.animateFloat(
        0f, 1f, infiniteRepeatable(tween(400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "phase",
    )
    // Antigravity (AG-A4 §5): the whole waveform cluster drifts ±3dp
    // vertically, 6.0s, so the bar cluster itself floats.
    Row(modifier.agDrift(amplitudeDp = 3f, vertical = true), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0 until 10) {
            val wave = if (speaking) kotlin.math.abs(sin((phase * Math.PI + i * 0.7))).toFloat() else 0.25f
            val h = (8f + level.coerceIn(0f, 1f) * 26f * wave + 6f * wave).coerceIn(8f, 44f)
            Box(
                Modifier.size(barWidth, h.dp)
                    .shadow(4.dp, RoundedCornerShape(3.dp), ambientColor = V9.Blue)
                    .clip(RoundedCornerShape(3.dp)).background(V9.Blue),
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
