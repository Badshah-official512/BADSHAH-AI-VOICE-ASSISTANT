package dev.pages.badshah222ai.features.settings

import android.app.Application
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// A16 — Settings: Language (APK-DESIGN §3).
// Interface language: English ONLY is real — every other language is shown
// as "Coming soon", never as a working option. Voice languages (Urdu ·
// Pashto · English) are all genuinely selectable and may be mixed.

const val ROUTE_A16_LANGUAGE = "a16_language"

class LanguageViewModelV9(app: Application) : V9SettingsViewModel(app) {
    private val _interfaceLanguage = MutableStateFlow(prefs.interfaceLanguage)
    val interfaceLanguage: StateFlow<String> = _interfaceLanguage
    private val _voiceLanguages = MutableStateFlow(prefs.voiceLanguages)
    val voiceLanguages: StateFlow<Set<String>> = _voiceLanguages

    fun toggleVoiceLanguage(tag: String) {
        val cur = _voiceLanguages.value.toMutableSet()
        if (cur.contains(tag)) cur.remove(tag) else cur.add(tag)
        if (cur.isEmpty()) return // at least one voice language must stay on
        prefs.voiceLanguages = cur
        _voiceLanguages.value = cur
    }
}

@Composable
fun LanguageScreenV9(onBack: () -> Unit, vm: LanguageViewModelV9 = viewModel()) {
    val iface by vm.interfaceLanguage.collectAsState()
    val voiceLangs by vm.voiceLanguages.collectAsState()

    V9SettingsScaffold("Language", onBack) {
        item {
            V9SectionLabel("INTERFACE LANGUAGE")
            V9Card {
                Text(
                    "The app interface is English. Other languages are coming soon — they are not selectable yet.",
                    color = V9Mut, fontSize = 13.sp,
                )
                listOf(
                    Triple("en", "English", null as String?),
                    Triple("ur", "Urdu", "Coming soon"),
                    Triple("ps", "Pashto", "Coming soon"),
                ).forEach { (tag, label, status) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = iface == tag,
                            onClick = { /* only English is selectable */ },
                            enabled = tag == "en",
                            colors = RadioButtonDefaults.colors(
                                selectedColor = V9Gold, unselectedColor = V9Mut2,
                                disabledSelectedColor = V9Gold, disabledUnselectedColor = V9Mut2,
                            ),
                        )
                        Text(label, color = V9Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        if (status != null) {
                            Text("  —  $status", color = V9Mut2, fontSize = 13.sp)
                        }
                        if (iface == tag) {
                            Icon(Icons.Default.Check, "Selected", tint = V9Gold, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
        }
        item {
            V9SectionLabel("VOICE LANGUAGES")
            V9Card {
                Text(
                    "Languages BADSHAH AI may speak and listen in. Pick one, two, or all three.",
                    color = V9Mut, fontSize = 13.sp,
                )
                Row {
                    listOf("ur" to "Urdu", "ps" to "Pashto", "en" to "English").forEach { (tag, label) ->
                        FilterChip(
                            selected = voiceLangs.contains(tag),
                            onClick = { vm.toggleVoiceLanguage(tag) },
                            label = { Text(label, fontWeight = FontWeight.SemiBold) },
                            leadingIcon = if (voiceLangs.contains(tag)) {
                                { Icon(Icons.Default.Check, null, tint = V9Gold) }
                            } else null,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = V9Blue,
                                selectedLabelColor = androidx.compose.ui.graphics.Color.White,
                                containerColor = V9Panel2,
                                labelColor = V9Ink,
                            ),
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                }
                V9NoteCard(
                    "Voice can mix all three in one sentence — say a sentence half in Urdu and half in English, and BADSHAH AI follows it.",
                    gold = true,
                )
            }
        }
        item {
            V9Card {
                V9Row(Icons.Default.Language, "Interface", "English — the only interface language in v9.0")
                V9Row(
                    Icons.Default.RecordVoiceOver, "Voice",
                    "Urdu · Pashto · English — ${voiceLangs.size} selected",
                )
            }
        }
    }
}
