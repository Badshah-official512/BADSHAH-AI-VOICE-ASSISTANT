package dev.pages.badshah222ai.features.settings

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pages.badshah222ai.BadshahApp
import dev.pages.badshah222ai.ui.motion.agLift
import dev.pages.badshah222ai.data.voice.live.VoiceCatalog
import dev.pages.badshah222ai.data.voice.live.VoicePreviewPlayer
import dev.pages.badshah222ai.domain.Personalities
import dev.pages.badshah222ai.domain.Personality
import dev.pages.badshah222ai.domain.Provider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

// A14 — Settings: Voice & Avatar (APK-DESIGN §3, §5.5).
// BADSHAH keeps its own voice set — 30 verified Gemini Live voices
// (14 female + 16 male), Charon default. Both girl and boy voices are
// offered; the voice never changes on its own — it changes only when the
// user picks it here or asks the assistant to in a call ("awaz badlo" /
// "girl voice" / "boy voice", Boss order 2026-12-03 14:31).
//
// Fix-3 (2026-12-03, Boss order 15:49): personality mode selector here
// (Assistant / Boyfriend / Girlfriend) — BADSHAH's OWN v8.0 Personalities
// restored, persists to SecureStore.personalityId, drives chat + calls.
// NOT RANI's persona (APK-DESIGN §5).
//
// VERIFIED COUNT (Team F, 2026-12-03): names + style words from Google's
// Live API voice list, genders from Google's Chirp 3: HD gender table —
// data/voice/live/VoiceCatalog.kt is the single source of truth. The
// brief's "29" was off by one against Google's docs (30, not 29); the
// old 12-voice list in domain/LiveVoices.kt is a subset of the catalog
// and is NOT read by this screen any more.

const val ROUTE_A14_VOICE_AVATAR = "a14_voice_avatar"

class VoiceAvatarViewModelV9(app: Application) : V9SettingsViewModel(app) {
    private val store = (app as BadshahApp).container.store
    // Wired (Integration, Team A): real on-device voice-print store.
    private val voicePrint: VoicePrintRepository = RealVoicePrintRepository(appCtx)

    private val _liveVoice = MutableStateFlow(store.liveVoiceName)
    val liveVoice: StateFlow<String> = _liveVoice
    private val _liveEnabled = MutableStateFlow(store.liveEnabled)
    val liveEnabled: StateFlow<Boolean> = _liveEnabled
    private val _voicePrintStatus = MutableStateFlow("Not enrolled")
    val voicePrintStatus: StateFlow<String> = _voicePrintStatus
    private val _voicePrintLock = MutableStateFlow(prefs.voicePrintLockEnabled)
    val voicePrintLock: StateFlow<Boolean> = _voicePrintLock
    private val _bossRecognition = MutableStateFlow(prefs.bossRecognition)
    val bossRecognition: StateFlow<String> = _bossRecognition
    val msg = UiMsg()

    // ---- "Try voice" preview (Feature Gaps pass, 2026-12-03) ----
    // REAL playback through the Gemini Live engine (VoicePreviewPlayer):
    // a short Live session in the tapped voice speaks one greeting and
    // stops. NOT Android TTS — that would play a different voice while
    // labelled as the Gemini voice. Needs the user's own Gemini key
    // (BYOK) and microphone permission (the Live client starts the mic,
    // like a call). Without a key the preview honestly refuses.
    private val previewPlayer = VoicePreviewPlayer(appCtx)
    private val _previewingName = MutableStateFlow<String?>(null)
    val previewingName: StateFlow<String?> = _previewingName

    override fun onCleared() {
        previewPlayer.stop()
        super.onCleared()
    }

    init {
        viewModelScope.launch {
            _voicePrintStatus.value = voicePrint.statusText()
            _voicePrintLock.value = prefs.voicePrintLockEnabled && voicePrint.isEnrolled()
        }
    }

    fun selectVoice(name: String) {
        store.liveVoiceName = name
        _liveVoice.value = name
    }

    // Fix-3 (2026-12-03, Boss order 15:49 "boyfriend girlfriend chahiya
    // na zarori ha"): personality mode selector. The three speak modes
    // Boss ordered back — Assistant / Boyfriend / Girlfriend — restored
    // from BADSHAH's OWN v8.0 Personalities (NOT RANI's persona).
    // Persists to SecureStore.personalityId; AiRepository.systemPrompt()
    // reads it, so chat AND live calls speak in the picked mode. The
    // other four v8.0 entries (teacher/father/brother/husband) stay
    // defined but have no selector — a stored one still speaks (fromId
    // resolves it) until the user picks a mode here; the selector shows
    // no radio selected in that case, never silently resets it.
    private val _personality = MutableStateFlow(store.personalityId)
    val personality: StateFlow<String> = _personality
    val personalityModes: List<Personality> =
        Personalities.all.filter { it.id == "assistant" || it.id == "boyfriend" || it.id == "girlfriend" }

    fun selectPersonality(id: String) {
        if (personalityModes.none { it.id == id }) return // never persist an id the selector cannot show
        store.personalityId = id
        _personality.value = id
    }

    /**
     * The "bas hogaya" Live-OFF switch target: saying "bas hogaya" on a
     * call sets this to false (VoiceCallViewModelV9); the user turns Live
     * back on here. A2 refuses to start a call while this is off.
     */
    fun setLiveEnabled(on: Boolean) {
        store.liveEnabled = on
        _liveEnabled.value = on
    }

    /**
     * "Try voice" — plays a real preview greeting in [name] through a
     * short Gemini Live session. Tapping the same voice again stops it.
     * No key → honest refusal (no TTS stand-in). Failures report the
     * real reason (key, permission, network, model refusal, timeout).
     */
    fun tryVoice(name: String) {
        if (_previewingName.value == name) {
            stopPreview()
            return
        }
        previewPlayer.stop()
        val key = store.apiKey(Provider.GEMINI)
        if (key.isNullOrBlank()) {
            msg.err("Voice preview needs your Gemini API key — it plays through Gemini Live, so add your key in Settings first. Selected voice is still saved: $name.")
            return
        }
        _previewingName.value = name
        msg.clear()
        previewPlayer.preview(key, name) { result ->
            viewModelScope.launch {
                _previewingName.value = null
                when (result) {
                    is VoicePreviewPlayer.PreviewResult.Done ->
                        msg.ok("Preview played in $name — that is the real Gemini Live voice.")
                    is VoicePreviewPlayer.PreviewResult.Failed ->
                        msg.err("Voice preview did not play: ${result.reason}")
                }
            }
        }
    }

    fun stopPreview() {
        previewPlayer.stop()
        _previewingName.value = null
    }

    fun setVoicePrintLock(on: Boolean) {
        if (on) {
            viewModelScope.launch {
                if (!voicePrint.isEnrolled()) {
                    msg.err("Enrol your voice first — the lock only works with an enrolled voice-print.")
                    _voicePrintLock.value = false
                    return@launch
                }
                prefs.voicePrintLockEnabled = true
                _voicePrintLock.value = true
            }
        } else {
            prefs.voicePrintLockEnabled = false
            _voicePrintLock.value = false
        }
    }

    fun enrolVoice() = viewModelScope.launch {
        val ok = runCatching { voicePrint.startEnrolment() }.getOrDefault(false)
        if (ok) {
            _voicePrintStatus.value = voicePrint.statusText()
            msg.ok("Voice enrolled — it never leaves this phone.")
        } else {
            msg.err("Voice-print enrolment could not start — try again.")
        }
    }

    fun setBossRecognition(mode: String) {
        prefs.bossRecognition = mode
        _bossRecognition.value = mode
    }
}

@Composable
fun VoiceAvatarScreenV9(onBack: () -> Unit, vm: VoiceAvatarViewModelV9 = viewModel()) {
    val selected by vm.liveVoice.collectAsState()
    val personality by vm.personality.collectAsState()
    val liveEnabled by vm.liveEnabled.collectAsState()
    val vpStatus by vm.voicePrintStatus.collectAsState()
    val vpLock by vm.voicePrintLock.collectAsState()
    val bossMode by vm.bossRecognition.collectAsState()
    val previewing by vm.previewingName.collectAsState()
    val msg by vm.msg.msg.collectAsState()
    // Team F (v9.0): Male / Female / All filter for the 30-voice list.
    var voiceFilter by remember { mutableStateOf("All") }

    V9SettingsScaffold("Voice & Avatar", onBack) {
        item {
            V9Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.RecordVoiceOver, null, tint = V9Blue,
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(V9Panel2)
                            .border(1.dp, V9Line2, CircleShape)
                            .padding(12.dp),
                    )
                    Column(Modifier.padding(start = 12.dp)) {
                        Text("BADSHAH AI voice", color = V9Ink, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            "Current voice: $selected",
                            color = V9Gold, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        )
                        Text("Gemini Live — real human voices", color = V9Mut, fontSize = 13.sp)
                    }
                }
                msg?.let {
                    Text(it.second, color = if (it.first) V9Green else V9Amber, fontSize = 13.sp)
                }
            }
        }
        item {
            V9SectionLabel("VOICE — 30 GEMINI LIVE VOICES (CHARON DEFAULT)")
            V9Card {
                Text(
                    "Pick the voice BADSHAH AI speaks with on calls. Charon is the BADSHAH default. " +
                        "In a call you can also change it by speaking: \"girl voice mein bolo\" or \"boy voice mein bolo\".",
                    color = V9Mut, fontSize = 13.sp,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 10.dp),
                ) {
                    VoiceFilterChip("All (30)", voiceFilter == "All") { voiceFilter = "All" }
                    VoiceFilterChip("Female (14)", voiceFilter == "Female") { voiceFilter = "Female" }
                    VoiceFilterChip("Male (16)", voiceFilter == "Male") { voiceFilter = "Male" }
                }
                val shownVoices = when (voiceFilter) {
                    "Female" -> VoiceCatalog.female
                    "Male" -> VoiceCatalog.male
                    else -> VoiceCatalog.all
                }
                shownVoices.forEach { v ->
                    // Antigravity (AG-A14): voice rows lift-on-touch −2dp.
                    Row(
                        Modifier.fillMaxWidth().agLift(2f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selected == v.name,
                            onClick = { vm.selectVoice(v.name) },
                            colors = RadioButtonDefaults.colors(
                                selectedColor = V9Gold, unselectedColor = V9Mut2,
                            ),
                        )
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(v.name, color = V9Ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                if (selected == v.name) {
                                    Text("  ✓", color = V9Gold, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                }
                            }
                            Text(
                                "${if (v.isFemale) "Female" else "Male"} · ${v.toneHint} — ${v.description}",
                                color = V9Mut, fontSize = 13.sp,
                            )
                        }
                        IconButton({ vm.tryVoice(v.name) }) {
                            if (previewing == v.name) {
                                Icon(Icons.Default.Stop, "Stop preview of ${v.name}", tint = V9Blue)
                            } else {
                                Icon(Icons.Default.PlayArrow, "Try voice ${v.name}", tint = V9Blue)
                            }
                        }
                    }
                    if (previewing != null) {
                        Text("Playing preview in $previewing… tap the stop button to end it.", color = V9Gold, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                V9NoteCard("Preview plays a short greeting in the selected voice through a real Gemini Live session. It needs your Gemini API key and microphone permission — the session listens while it plays, like a call, and stops by itself after the greeting.")
            }
        }
        item {
            V9SectionLabel("PERSONALITY — WHO BADSHAH SPEAKS AS")
            V9Card {
                Text(
                    "Pick how BADSHAH AI talks with you — as your everyday assistant, your boyfriend, or your girlfriend. " +
                        "Chat and live calls both speak in the mode you pick.",
                    color = V9Mut, fontSize = 13.sp,
                )
                vm.personalityModes.forEach { p ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = personality == p.id,
                            onClick = { vm.selectPersonality(p.id) },
                            colors = RadioButtonDefaults.colors(
                                selectedColor = V9Gold, unselectedColor = V9Mut2,
                            ),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(p.label, color = V9Ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text(p.tagline, color = V9Mut, fontSize = 13.sp)
                        }
                    }
                }
                V9NoteCard("Your choice is saved on this phone and applies to chat and live calls. Boyfriend/girlfriend is how BADSHAH talks with you — it is still BADSHAH AI, not a different app.")
            }
        }
        item {
            V9SectionLabel("LIVE VOICE")
            V9Card {
                V9ToggleRow(
                    Icons.Default.RecordVoiceOver, "Live voice calls",
                    "Turn Live on to start voice calls (A2)",
                    liveEnabled, vm::setLiveEnabled,
                )
                V9NoteCard("Saying \"bas hogaya\" on a call turns Live off — turn it back on here. Saying just \"bas\" never ends a call by itself.")
            }
        }
        item {
            V9SectionLabel("VOICE-PRINT LOCK")
            V9Card {
                V9ToggleRow(
                    Icons.Default.Fingerprint, "Voice-print lock",
                    "Only your enrolled voice unlocks the assistant",
                    vpLock, vm::setVoicePrintLock,
                )
                V9Row(Icons.Default.Mic, "Voice-print status", vpStatus)
                V9BlueButton("Enrol my voice", onClick = vm::enrolVoice)
                V9NoteCard("Voice-prints never leave this phone. Face Lock and voice-print are convenience locks, not biometric-grade.")
            }
        }
        item {
            V9SectionLabel("BOSS RECOGNITION — FRONT CAMERA FACE CHECK")
            V9Card {
                Text(
                    "When should the front camera check that it is really you (the Boss)?",
                    color = V9Mut, fontSize = 13.sp,
                )
                listOf(
                    "live_start" to "On Live start (default)",
                    "app_enter" to "On app enter",
                    "both" to "Both — app enter and Live start",
                ).forEach { (mode, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = bossMode == mode,
                            onClick = { vm.setBossRecognition(mode) },
                            colors = RadioButtonDefaults.colors(
                                selectedColor = V9Gold, unselectedColor = V9Mut2,
                            ),
                        )
                        Text(label, color = V9Ink, fontSize = 15.sp)
                    }
                }
                V9NoteCard("Default is Live start (APK-DESIGN §11). Boss decision Q5 is still open — if he picks another option, this setting follows it. Camera only runs when Awareness is ON.")
            }
        }
        item {
            V9SectionLabel("CALL VOICE")
            V9Card {
                V9Row(
                    Icons.Default.Face, "Call portrait",
                    "Locked to BADSHAH's face — Face Lock. It never changes.",
                )
                V9NoteCard("On a voice call you hear the voice picked above. All Gemini voices are girls' and boys' voices from Google's Live set — pick either; the voice only changes when you ask it to.")
            }
        }
    }
}

/** Team F (v9.0): Male / Female / All filter chip for the voice list. */
@Composable
private fun VoiceFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .background(
                if (selected) V9Blue else V9Panel2,
                RoundedCornerShape(999.dp),
            )
            .border(1.dp, if (selected) V9Blue else V9Line2, RoundedCornerShape(999.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) androidx.compose.ui.graphics.Color.White else V9Ink,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}
