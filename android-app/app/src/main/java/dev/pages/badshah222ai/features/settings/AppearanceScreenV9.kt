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
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pages.badshah222ai.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// A15 — Settings: Appearance & Theme (APK-DESIGN §3).
// Dark Premium is the ONLY theme — no light mode, no invented themes.
// Font size: NEW v9 mechanism (V9Prefs.fontScale, 0.85–1.30). The v8.0 code
// on disk has NO font-size setting to reuse — this is the mechanism, and
// chat/call screens apply V9Prefs.fontScale (wired in the integration pass
// — Team A, ChatScreenV9 + VoiceCallScreenV9). The slider below previews
// live at the chosen size.

const val ROUTE_A15_APPEARANCE = "a15_appearance"

class AppearanceViewModelV9(app: Application) : V9SettingsViewModel(app) {
    private val _fontScale = MutableStateFlow(prefs.fontScale)
    val fontScale: StateFlow<Float> = _fontScale
    private val _chatBg = MutableStateFlow(prefs.chatBackground)
    val chatBackground: StateFlow<String> = _chatBg
    private val _orbStyle = MutableStateFlow(prefs.orbStyle)
    val orbStyle: StateFlow<String> = _orbStyle

    fun setFontScale(v: Float) {
        prefs.fontScale = v
        _fontScale.value = prefs.fontScale
    }

    fun setChatBackground(v: String) {
        prefs.chatBackground = v
        _chatBg.value = v
    }

    fun setOrbStyle(v: String) {
        prefs.orbStyle = v
        _orbStyle.value = v
    }
}

@Composable
fun AppearanceScreenV9(onBack: () -> Unit, vm: AppearanceViewModelV9 = viewModel()) {
    val scale by vm.fontScale.collectAsState()
    val chatBg by vm.chatBackground.collectAsState()
    val orb by vm.orbStyle.collectAsState()

    V9SettingsScaffold("Appearance & Theme", onBack) {
        item {
            V9SectionLabel("THEME")
            V9Card {
                // Theme preview card: mini chat in Royal Red.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(V9Bg1)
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
                            .padding(10.dp),
                    ) {
                        Text("Hello Boss, how can I help today?", color = V9Ink, fontSize = 14.sp)
                    }
                    Box(
                        Modifier
                            .padding(top = 8.dp)
                            .align(Alignment.End)
                            .clip(RoundedCornerShape(12.dp))
                            .background(V9Red)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text("Make me a poster", color = androidx.compose.ui.graphics.Color.White, fontSize = 14.sp)
                    }
                }
                V9Row(Icons.Default.Palette, "Dark Premium", "The BADSHAH AI look — red, black and gold") {
                    Icon(Icons.Default.Check, "Selected", tint = V9Gold)
                }
                V9Row(Icons.Default.Lock, "More themes", "Coming soon — Dark Premium is the only theme in v9.0") {
                    Text("Locked", color = V9Mut2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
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
                            thumbColor = V9Red2, activeTrackColor = V9Red,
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
                    "Saved: ${(scale * 100).toInt()}%. Chat and call screens use this size once they read the v9 setting.",
                    color = V9Mut, fontSize = 13.sp,
                )
            }
        }
        item {
            V9SectionLabel("CHAT BACKGROUND")
            V9Card {
                Text("Full poster, no blur — the chat background is a solid full poster, never a blurred image.", color = V9Mut, fontSize = 13.sp)
                listOf(
                    "full_poster" to "Full poster (default)",
                    "solid_dark" to "Solid dark",
                ).forEach { (value, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = chatBg == value,
                            onClick = { vm.setChatBackground(value) },
                            colors = RadioButtonDefaults.colors(selectedColor = V9Gold, unselectedColor = V9Mut2),
                        )
                        Text(label, color = V9Ink, fontSize = 15.sp)
                    }
                }
            }
        }
        item {
            V9SectionLabel("ORB STYLE")
            V9Card {
                V9Row(Icons.Default.Palette, "Glass sphere", "Siri-style glass sphere — the v9 orb") {
                    RadioButton(
                        selected = orb == "glass_sphere",
                        onClick = { vm.setOrbStyle("glass_sphere") },
                        colors = RadioButtonDefaults.colors(selectedColor = V9Gold, unselectedColor = V9Mut2),
                    )
                }
                V9Row(Icons.Default.Circle, "Solid red orb", "Plain red orb, no glass look") {
                    RadioButton(
                        selected = orb == "solid_red",
                        onClick = { vm.setOrbStyle("solid_red") },
                        colors = RadioButtonDefaults.colors(selectedColor = V9Gold, unselectedColor = V9Mut2),
                    )
                }
                V9NoteCard("The orb is a radial-gradient sphere with a glow — never blur. Its glass look is a gradient + highlight, not frosted glass.")
            }
        }
    }
}
