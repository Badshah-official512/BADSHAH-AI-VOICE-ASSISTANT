package dev.pages.badshah222ai.features.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.shadow
import dev.pages.badshah222ai.R
import dev.pages.badshah222ai.ui.motion.agLift

// ---------------------------------------------------------------------------
// BADSHAH AI v9.0 — Settings shared UI (Team E, A13–A24).
//
// Design tokens are DESIGN-SYSTEM-V2-WHITE-BLUE.md §1 (White / Black / Blue,
// neomorphic), superseding APK-DESIGN.md §1 (Royal Red) as the MAIN palette.
// Theme.kt is READ-ONLY and still carries the v8.0 violet palette, so v9
// Settings define their own tokens here and NEVER import the v8.0 violet
// colours. Tokens are state-backed (same mechanism as features/v9 V9):
// [applyV9SettingsMode] is called by BadshahTheme when the A15 dark-mode
// toggle flips. Light mode (§1.1) is the DEFAULT; dark mode (§1.2) is a
// DERIVED inversion — Boss confirms against one dark mock (O-1).
// NO BLUR anywhere: depth comes from solid panels + 1px borders + shadows.
// English-only UI text — not one Urdu word in any UI string.
// Typography (Integration, Team A): Baloo 2 + Inter now live in res/font
// (downloaded from Google Fonts, variable TTFs) — headings use Baloo 2,
// body uses Inter.
// ---------------------------------------------------------------------------

var V9Bg0 by mutableStateOf(Color(0xFFE8EEFA))
var V9Bg1 by mutableStateOf(Color(0xFFDBE4F5))
var V9BgGradient by mutableStateOf(
    Brush.verticalGradient(listOf(Color(0xFFE8EEFA), Color(0xFFDBE4F5)))
)
var V9Panel by mutableStateOf(Color(0xFFFFFFFF))
var V9Panel2 by mutableStateOf(Color(0xFFEDF2FC))
var V9Line by mutableStateOf(Color(0xFFD8E0F2))
var V9Line2 by mutableStateOf(Color(0xFFB9C6E8))
var V9Ink by mutableStateOf(Color(0xFF0A1128))
var V9Mut by mutableStateOf(Color(0xFF414C68))
var V9Mut2 by mutableStateOf(Color(0xFF55617A))
var V9ShadowDark by mutableStateOf(Color(0x8CA3B1C6))
var V9ShadowLight by mutableStateOf(Color(0xF2FFFFFF))

val V9Blue = Color(0xFF1D5DDF)
val V9BlueBright = Color(0xFF3090FC)
val V9BlueDeep = Color(0xFF1343A7)

// Error / destructive ONLY (§5). Same values in both modes.
val V9ErrorRed = Color(0xFFF3122E)
val V9Red = V9ErrorRed
val V9Red2 = Color(0xFFFF2E45)
val V9RedDeep = Color(0xFFA8001B)

val V9Gold = Color(0xFFF6C445)
val V9Gold2 = Color(0xFFC9962A)
val V9GoldSoft = Color(0xFFFFE08A)
val V9Green = Color(0xFF22C55E)
val V9Amber = Color(0xFFF59E0B)

/** Primary-button gradient, DESIGN-SYSTEM-V2 §1.1: 135deg #3090FC -> #1D5DDF 55% -> #1343A7. */
val V9BlueGradient = Brush.linearGradient(
    listOf(Color(0xFF3090FC), Color(0xFF1D5DDF), Color(0xFF1343A7))
)

/** Destructive gradient — Log out all / Forget everything ONLY (§5). */
val V9RedGradient = Brush.linearGradient(
    listOf(Color(0xFFFF2E45), Color(0xFFC40020), Color(0xFF8F0016))
)

/** Switch the state-backed Settings tokens between light (§1.1) and dark (§1.2). */
fun applyV9SettingsMode(dark: Boolean) {
    if (dark) {
        V9Bg0 = Color(0xFF0A1128)
        V9Bg1 = Color(0xFF141D33)
        V9BgGradient = Brush.verticalGradient(listOf(Color(0xFF0A1128), Color(0xFF141D33)))
        V9Panel = Color(0xFF1B2745)
        V9Panel2 = Color(0xFF141D33)
        V9Line = Color(0xFFFFFFFF).copy(alpha = 0.10f)
        V9Line2 = Color(0xFFFFFFFF).copy(alpha = 0.18f)
        V9Ink = Color(0xFFF4F7FE)
        V9Mut = Color(0xFFA6B2CC)
        V9Mut2 = Color(0xFFA6B2CC)
        V9ShadowDark = Color(0x73000000)
        V9ShadowLight = Color(0x14FFFFFF)
    } else {
        V9Bg0 = Color(0xFFE8EEFA)
        V9Bg1 = Color(0xFFDBE4F5)
        V9BgGradient = Brush.verticalGradient(listOf(Color(0xFFE8EEFA), Color(0xFFDBE4F5)))
        V9Panel = Color(0xFFFFFFFF)
        V9Panel2 = Color(0xFFEDF2FC)
        V9Line = Color(0xFFD8E0F2)
        V9Line2 = Color(0xFFB9C6E8)
        V9Ink = Color(0xFF0A1128)
        V9Mut = Color(0xFF414C68)
        V9Mut2 = Color(0xFF55617A)
        V9ShadowDark = Color(0x8CA3B1C6)
        V9ShadowLight = Color(0xF2FFFFFF)
    }
}

/** Display face: Baloo 2 (ExtraBold headings, APK-DESIGN §1). Variable
 *  font from res/font — one Font entry covers all weights. */
val V9DisplayFamily: FontFamily = FontFamily(Font(R.font.baloo2))

/** Body face: Inter (400/600/700, APK-DESIGN §1). */
val V9BodyFamily: FontFamily = FontFamily(Font(R.font.inter))

const val V9_FOOTER = "BADSHAH AI — Dream • Create • Achieve"

/** Shared Settings pattern (APK-DESIGN §3): back chevron + Baloo 2 title, grouped
 *  white neomorphic cards of rows, blue primary action where the screen has one, footer. */
@Composable
fun V9SettingsScaffold(
    title: String,
    onBack: () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(V9BgGradient)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = V9Ink) }
            Text(
                title,
                color = V9Ink,
                fontFamily = V9DisplayFamily,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 22.sp,
            )
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            content()
            item { V9Footer() }
        }
    }
}

@Composable
fun V9Footer() {
    Text(
        V9_FOOTER,
        Modifier.fillMaxWidth().padding(top = 8.dp),
        textAlign = TextAlign.Center,
        color = V9Mut2,
        fontSize = 12.sp,
    )
}

@Composable
fun V9SectionLabel(text: String) {
    Text(
        text,
        color = V9Mut,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 4.dp, top = 4.dp),
    )
}

@Composable
fun V9Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier.then(
            Modifier.fillMaxWidth()
                .shadow(8.dp, RoundedCornerShape(20.dp), spotColor = V9ShadowDark, ambientColor = V9ShadowLight)
        ),
        colors = CardDefaults.cardColors(containerColor = V9Panel),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .border(1.dp, V9Line, RoundedCornerShape(20.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

/** One settings row: icon chip + label (+ optional sub-label) + trailing slot. */
@Composable
fun V9Row(
    icon: ImageVector,
    label: String,
    sub: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(V9Panel2)
                .border(1.dp, V9Line2, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = V9Blue, modifier = Modifier.size(20.dp)) }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(label, color = V9Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            sub?.let { Text(it, color = V9Mut, fontSize = 13.sp) }
        }
        trailing?.invoke() ?: Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            null,
            tint = V9Mut2,
        )
    }
}

@Composable
fun V9ToggleRow(
    icon: ImageVector,
    label: String,
    sub: String? = null,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
) {
    V9Row(icon, label, sub, onClick = { onChecked(!checked) }) {
        Switch(
            checked = checked,
            onCheckedChange = onChecked,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = V9Blue,
                uncheckedThumbColor = V9Mut,
                uncheckedTrackColor = V9Panel2,
                uncheckedBorderColor = V9Line2,
            ),
        )
    }
}

@Composable
fun V9BlueButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    // Gradient pill: a clipped Box, not a Material Button, so the 135deg blue
    // gradient (DESIGN-SYSTEM-V2 §1.1) fills the whole pill edge-to-edge.
    // Antigravity (§5): primary pill lifts −4dp on touch.
    Box(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .agLift()
            .clip(RoundedCornerShape(999.dp))
            .background(if (enabled) V9BlueGradient else Brush.linearGradient(listOf(V9Panel2, V9Panel2)))
            .then(if (enabled) Modifier.clickable { onClick() } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) Color.White else V9Mut2, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

/** Destructive pill — Log out all / Forget everything / Stop recording ONLY
 *  (§5). Solid error red, white text. Never use for a primary action. */
@Composable
fun V9RedButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(if (enabled) V9RedGradient else Brush.linearGradient(listOf(V9Panel2, V9Panel2)))
            .then(if (enabled) Modifier.clickable { onClick() } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) Color.White else V9Mut2, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

@Composable
fun V9OutlineButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = RoundedCornerShape(999.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = V9Ink),
    ) { Text(text, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun V9NoteCard(text: String, gold: Boolean = false) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = if (gold) V9GoldSoft.copy(alpha = 0.30f) else V9Panel),
        shape = RoundedCornerShape(16.dp),
    ) {
        Text(
            text,
            Modifier
                .fillMaxWidth()
                .border(1.dp, if (gold) V9Gold2.copy(alpha = 0.6f) else V9Line, RoundedCornerShape(16.dp))
                .padding(14.dp),
            color = if (gold) V9Gold2 else V9Mut,
            fontSize = 13.sp,
        )
    }
}

@Composable
fun V9StatusChip(text: String, ok: Boolean) {
    Box(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (ok) V9Green.copy(alpha = 0.15f) else V9Amber.copy(alpha = 0.15f))
            .border(1.dp, if (ok) V9Green.copy(alpha = 0.5f) else V9Amber.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(text, color = if (ok) V9Green else V9Amber, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}
