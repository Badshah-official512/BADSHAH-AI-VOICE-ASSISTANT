package dev.pages.badshah222ai.features.settings

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pages.badshah222ai.R
import dev.pages.badshah222ai.ui.motion.agFloatSmall
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// A15 — Settings: Appearance & Theme (DESIGN-SYSTEM-V2 §8).
// Light neomorphic is the DEFAULT theme; dark mode (§1.2) is the toggle
// option — the pin's top-right crescent toggle, here as a switch. Dark values
// are DERIVED, not pin-measured (O-1: Boss confirms against one dark mock).
// Font size: NEW v9 mechanism (V9Prefs.fontScale, 0.85–1.30). The v8.0 code
// on disk has NO font-size setting to reuse — this is the mechanism, and
// chat/call screens apply V9Prefs.fontScale (wired in the integration pass
// — Team A, ChatScreenV9 + VoiceCallScreenV9). The slider below previews
// live at the chosen size.

const val ROUTE_A15_APPEARANCE = "a15_appearance"

class AppearanceViewModelV9(app: Application) : V9SettingsViewModel(app) {
    private val _fontScale = MutableStateFlow(prefs.fontScale)
    val fontScale: StateFlow<Float> = _fontScale
    private val _darkMode = MutableStateFlow(prefs.darkMode)
    val darkMode: StateFlow<Boolean> = _darkMode

    fun setDarkMode(v: Boolean) {
        prefs.darkMode = v
        _darkMode.value = prefs.darkMode
    }

    fun setFontScale(v: Float) {
        prefs.fontScale = v
        _fontScale.value = prefs.fontScale
    }
    // Wave 2 (2026-12-03): NO chat-background / orb-style state here any
    // more. Both pickers were dead controls — prefs.chatBackground and
    // prefs.orbStyle were written here but read nowhere, so tapping an
    // option changed nothing on screen. The stored prefs stay in
    // V9SettingsPrefs (Data Controls exports them) until a build wires
    // them for real; the sections below state the fixed v9.0 reality.
}

@Composable
fun AppearanceScreenV9(onBack: () -> Unit, vm: AppearanceViewModelV9 = viewModel()) {
    val scale by vm.fontScale.collectAsState()
    val darkMode by vm.darkMode.collectAsState()

    V9SettingsScaffold("Appearance & Theme", onBack) {
        item {
            V9SectionLabel("THEME")
            // Antigravity (AG-A15): theme preview gentle bob ±3dp, 3.0s.
            V9Card(modifier = Modifier.agFloatSmall()) {
                // Theme preview card: mini chat in light neomorphic — white
                // AI bubble, blue user bubble, pastel background.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(V9BgGradient)
                        .border(1.dp, V9Line2, RoundedCornerShape(16.dp))
                        .padding(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Fix pass (2026-12-03): the real ribbon-B logo
                        // (ic_launcher_fg), not a text "B" — APK-DESIGN §2.
                        androidx.compose.foundation.Image(
                            painterResource(R.drawable.ic_launcher_fg),
                            "BADSHAH AI logo",
                            Modifier.size(28.dp).clip(CircleShape),
                            contentScale = ContentScale.Crop,
                        )
                        Text(
                            " BADSHAH AI", color = V9Ink,
                            fontFamily = V9DisplayFamily, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp,
                        )
                    }
                    Box(
                        Modifier
                            .padding(top = 10.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(V9Panel)
                            .border(1.dp, V9Line, RoundedCornerShape(12.dp))
                            .padding(10.dp),
                    ) {
                        Text("Hello Boss, how can I help today?", color = V9Ink, fontSize = 14.sp)
                    }
                    Box(
                        Modifier
                            .padding(top = 8.dp)
                            .align(Alignment.End)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Brush.horizontalGradient(listOf(V9BlueDeep, V9Blue)))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text("Make me a poster", color = androidx.compose.ui.graphics.Color.White, fontSize = 14.sp)
                    }
                }
                // Light neomorphic is the default; dark mode is the toggle.
                V9Row(Icons.Default.LightMode, "Light Neomorphic", "White, black and blue — the BADSHAH AI look") {
                    if (!darkMode) Icon(Icons.Default.Check, "Selected", tint = V9Blue)
                }
                V9ToggleRow(
                    Icons.Default.DarkMode, "Dark Mode",
                    "Dark navy surfaces, same blue accents — the pin's crescent toggle",
                    darkMode, vm::setDarkMode,
                )
            }
        }
        item {
            V9SectionLabel("FONT SIZE")
            V9Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("A-", color = V9Mut, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Slider(
                        value = scale,
                        onValueChange = vm::setFontScale,
                        valueRange = 0.85f..1.30f,
                        steps = 8,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = V9Blue, activeTrackColor = V9Blue,
                            inactiveTrackColor = V9Panel2,
                        ),
                    )
                    Text("A+", color = V9Mut, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
                // Live preview at the chosen size — no blur, solid panel.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(V9Panel2)
                        .padding(12.dp),
                ) {
                    Text(
                        "Preview: BADSHAH AI answers in this size. Slide to make chat text smaller or bigger — it applies everywhere in the app.",
                        color = V9Ink,
                        fontSize = (14 * scale).sp,
                    )
                }
                Text(
                    "Saved: ${(scale * 100).toInt()}%. Chat and call screens use this size.",
                    color = V9Mut, fontSize = 13.sp,
                )
            }
        }
        item {
            V9SectionLabel("CHAT BACKGROUND")
            V9Card {
                Text("Full poster, no blur — the chat background is a solid full poster, never a blurred image.", color = V9Mut, fontSize = 13.sp)
                // Wave 2 (2026-12-03): the background picker was a dead
                // control — the choice was saved but read nowhere, so
                // tapping "Solid dark" changed nothing. No second
                // background exists in this build; the row below states
                // the fixed v9.0 background honestly instead.
                V9Row(Icons.Default.Check, "Full poster", "The chat background in v9.0 — fixed in this build") {
                    Text("Current", color = V9Blue, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        item {
            V9SectionLabel("ORB STYLE")
            V9Card {
                // Wave 2 (2026-12-03): the orb-style picker was a dead
                // control — the choice was saved but read nowhere — and
                // its "Solid ember orb" option named the red sphere
                // V9RedOrb, now deleted. The orb in v9.0 is the Earth
                // globe on every screen; there is no style to choose.
                V9Row(Icons.Default.Public, "Earth globe", "Dotted Earth, ember rim — the v9 orb on every screen") {
                    Text("Current", color = V9Blue, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                V9NoteCard("The orb is the Earth globe — a dotted Earth with an ember rim. Its glow is layered dots + alpha, never blur.")
            }
        }
    }
}
