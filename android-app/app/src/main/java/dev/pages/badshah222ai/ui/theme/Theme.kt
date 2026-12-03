package dev.pages.badshah222ai.ui.theme

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Legacy v8.0 colour names — still referenced by the v8.0 screens in the
// tree, so they stay for compile-compat. V9 screens do NOT use these; they
// use the Royal Red tokens in features/v9/V9Theme.kt (V9.Bg0 #060202,
// V9.Red #F3122E, V9.Red2 #FF2E45, V9.Gold #F6C445). Do not add new
// usages of the violet set.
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

// Royal Red (Fix pass, 2026-12-03 — QA M12): the app theme is reconciled
// to APK-DESIGN §1. The old scheme was violet primary on Ink #0C0918;
// the v9 scheme is red primary on Bg0 #060202, gold secondary, panel
// #1B1010 / panel2 #251616, ink #FBF5F1, muted #B39E97. This is what the
// AppNav root Surface (MaterialTheme.colorScheme.background) paints.
private val dark = darkColorScheme(
    primary = Color(0xFFF3122E), onPrimary = Color.White, secondary = Color(0xFFF6C445),
    background = Color(0xFF060202), onBackground = Color(0xFFFBF5F1),
    surface = Color(0xFF1B1010), onSurface = Color(0xFFFBF5F1),
    surfaceVariant = Color(0xFF251616), onSurfaceVariant = Color(0xFFB39E97),
    error = Bad, outline = Color(0xFF641919),
)

/** BADSHAH AI is a dark, Royal Red brand (APK-DESIGN §1). Applied at MainActivity setContent. */
@Composable
fun BadshahTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = dark, content = content)
}
