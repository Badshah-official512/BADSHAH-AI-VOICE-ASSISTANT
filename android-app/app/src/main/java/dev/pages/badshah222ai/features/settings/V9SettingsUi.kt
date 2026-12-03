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
import dev.pages.badshah222ai.R

// ---------------------------------------------------------------------------
// BADSHAH AI v9.0 — Settings shared UI (Team E, A13–A24).
//
// Design tokens are APK-DESIGN.md §1 (Royal Red) verbatim. Theme.kt is
// READ-ONLY and still carries the v8.0 violet palette, so v9 Settings define
// their own tokens here and NEVER import the v8.0 violet colours.
// NO BLUR anywhere: depth comes from solid panels + 1px borders + glow only.
// English-only UI text — not one Urdu word in any UI string.
// Typography (Integration, Team A): Baloo 2 + Inter now live in res/font
// (downloaded from Google Fonts, variable TTFs) — headings use Baloo 2,
// body uses Inter.
// ---------------------------------------------------------------------------

val V9Bg0 = Color(0xFF060202)
val V9Bg1 = Color(0xFF0D0606)
val V9Panel = Color(0xFF1B1010)
val V9Panel2 = Color(0xFF251616)
val V9Line = Color(0xFFFF4040).copy(alpha = 0.22f)
val V9Line2 = Color(0xFFFF4040).copy(alpha = 0.38f)
val V9Red = Color(0xFFF3122E)
val V9Red2 = Color(0xFFFF2E45)
val V9RedDeep = Color(0xFFA8001B)
val V9Gold = Color(0xFFF6C445)
val V9Gold2 = Color(0xFFC9962A)
val V9GoldSoft = Color(0xFFFFE08A)
val V9Ink = Color(0xFFFBF5F1)
val V9Mut = Color(0xFFB39E97)
val V9Mut2 = Color(0xFF8A7871)
val V9Green = Color(0xFF22C55E)
val V9Amber = Color(0xFFF59E0B)

/** Primary-button gradient, APK-DESIGN §1: 135deg #FF2E45 -> #C40020 55% -> #8F0016. */
val V9RedGradient = Brush.linearGradient(
    listOf(Color(0xFFFF2E45), Color(0xFFC40020), Color(0xFF8F0016))
)

/** Display face: Baloo 2 (ExtraBold headings, APK-DESIGN §1). Variable
 *  font from res/font — one Font entry covers all weights. */
val V9DisplayFamily: FontFamily = FontFamily(Font(R.font.baloo2))

/** Body face: Inter (400/600/700, APK-DESIGN §1). */
val V9BodyFamily: FontFamily = FontFamily(Font(R.font.inter))

const val V9_FOOTER = "BADSHAH AI — Dream • Create • Achieve"

/** Shared Settings pattern (APK-DESIGN §3): back chevron + Baloo 2 title, grouped
 *  --panel cards of rows, red primary action where the screen has one, footer. */
@Composable
fun V9SettingsScaffold(
    title: String,
    onBack: () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(V9Bg0)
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
fun V9Card(content: @Composable ColumnScope.() -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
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
        ) { Icon(icon, null, tint = V9Red2, modifier = Modifier.size(20.dp)) }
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
                checkedTrackColor = V9Red,
                uncheckedThumbColor = V9Mut,
                uncheckedTrackColor = V9Panel2,
                uncheckedBorderColor = V9Line2,
            ),
        )
    }
}

@Composable
fun V9RedButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    // Gradient pill: a clipped Box, not a Material Button, so the 135deg red
    // gradient (APK-DESIGN §1) fills the whole pill edge-to-edge.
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
fun V9OutlineButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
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
        colors = CardDefaults.cardColors(containerColor = if (gold) Color(0xFF241A08) else V9Panel),
        shape = RoundedCornerShape(16.dp),
    ) {
        Text(
            text,
            Modifier
                .fillMaxWidth()
                .border(1.dp, if (gold) V9Gold2.copy(alpha = 0.6f) else V9Line, RoundedCornerShape(16.dp))
                .padding(14.dp),
            color = if (gold) V9GoldSoft else V9Mut,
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
