package dev.pages.badshah222ai.ui.theme

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import dev.pages.badshah222ai.features.settings.applyV9SettingsMode
import dev.pages.badshah222ai.features.v9.V9

// Legacy v8.0 colour names — still referenced by the v8.0 screens in the
// tree, so they stay for compile-compat. V9 screens do NOT use these; they
// use the White / Black / Blue tokens in features/v9/V9Theme.kt (V9.Bg0
// #E8EEFA, V9.Blue #1D5DDF, V9.Gold #F6C445). Do not add new usages of the
// violet set.
val Gold = Color(0xFFF5B942)
val GoldLight = Color(0xFFFFDF8A)
val Violet = Color(0xFF8B5CF6)
val VioletDeep = Color(0xFF6D28D9)
val VioletSoft = Color(0xFFB79CFF)
val CyanAcc = Color(0xFF22D3EE)
val OrbOrange = Color(0xFFFF9E4F)
val Ink = Color(0xFF0C0918)
val Panel = Color(0xFF171130)
val Panel2 = Color(0xFF211947)
val Mute = Color(0xFF9A93B8)
val Ok = Color(0xFF35D49A)
val Bad = Color(0xFFFF5D6C)
val Blue = Color(0xFF5AA2FF)

// White / Black / Blue (DESIGN-SYSTEM-V2 §1.1 light, §1.2 dark — 2026-12-03).
// Light neomorphic is the DEFAULT theme; dark is the toggle option (A15).
// The dark values are DERIVED, not pin-measured — Boss confirms against one
// dark mock (open item O-1). This is what the AppNav root Surface
// (MaterialTheme.colorScheme.background) paints.
private val light = lightColorScheme(
    primary = Color(0xFF1D5DDF), onPrimary = Color.White, secondary = Color(0xFFF6C445),
    background = Color(0xFFE8EEFA), onBackground = Color(0xFF0A1128),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF0A1128),
    surfaceVariant = Color(0xFFEDF2FC), onSurfaceVariant = Color(0xFF414C68),
    error = Color(0xFFF3122E), outline = Color(0xFFD8E0F2),
)

private val dark = darkColorScheme(
    primary = Color(0xFF1D5DDF), onPrimary = Color.White, secondary = Color(0xFFF6C445),
    background = Color(0xFF0A1128), onBackground = Color(0xFFF4F7FE),
    surface = Color(0xFF1B2745), onSurface = Color(0xFFF4F7FE),
    surfaceVariant = Color(0xFF141D33), onSurfaceVariant = Color(0xFFA6B2CC),
    error = Bad, outline = Color(0xFFFFFFFF).copy(alpha = 0.10f),
)

/**
 * BADSHAH AI v9.0 theme (DESIGN-SYSTEM-V2): light neomorphic by default,
 * dark navy when the A15 dark-mode toggle is on. Applied at MainActivity
 * setContent. Flipping [darkTheme] also switches the state-backed V9 /
 * Settings tokens so the 24 screens re-theme with it.
 */
@Composable
fun BadshahTheme(darkTheme: Boolean = false, content: @Composable () -> Unit) {
    LaunchedEffect(darkTheme) {
        V9.applyMode(darkTheme)
        applyV9SettingsMode(darkTheme)
    }
    MaterialTheme(colorScheme = if (darkTheme) dark else light, content = content)
}
