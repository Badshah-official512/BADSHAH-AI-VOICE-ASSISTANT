package dev.pages.badshah222ai.features.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assistant
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Help
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import dev.pages.badshah222ai.features.chat.ROUTE_SECRET_CHAT

/**
 * v9.0 Integration (Team A) — the "More" hub.
 *
 * The bottom nav (V9BottomNav: Chats · Calls · crown · Website · More)
 * needs somewhere to go for "More", and the 12 settings screens (A13–A24)
 * need one reachable entry point. This hub is that entry point — it is a
 * nav node, not a 25th screen (it is not in the 24-screen inventory).
 * Team D's V9BottomNav mapped More → A7 Feed until the settings nav
 * landed; the integration pass rewires it here.
 */
const val ROUTE_V9_MORE = "v9_more"

private data class MoreRow(
    val icon: ImageVector,
    val label: String,
    val sub: String,
    val route: String,
)

private val MORE_ROWS = listOf(
    MoreRow(Icons.Default.Person, "Profile", "Your photo, name and Premium", ROUTE_A13_PROFILE),
    MoreRow(Icons.Default.RecordVoiceOver, "Voice & Avatar", "Voice, voice-print lock, boss recognition", ROUTE_A14_VOICE_AVATAR),
    MoreRow(Icons.Default.Palette, "Appearance & Theme", "Dark Premium, font size, chat background", ROUTE_A15_APPEARANCE),
    MoreRow(Icons.Default.Language, "Language", "Interface and voice languages", ROUTE_A16_LANGUAGE),
    MoreRow(Icons.Default.Notifications, "Notifications", "Briefing, reminders, call summaries", ROUTE_A17_NOTIFICATIONS),
    MoreRow(Icons.Default.Lock, "App Lock & Security", "PIN, fingerprint, voice-print status", ROUTE_A18_APP_LOCK),
    // Secret Chat (Feature Gaps pass, 2026-12-03): password-gated private chat — not one of the 24 screens.
    MoreRow(Icons.Default.Lock, "Secret Chat", "Password-protected private chat — never saved", ROUTE_SECRET_CHAT),
    MoreRow(Icons.Default.Shield, "Data Controls", "Memory sync, export, forget everything", ROUTE_A19_DATA_CONTROLS),
    MoreRow(Icons.Default.CardGiftcard, "Referral", "Your code, redeem, rewards", ROUTE_A20_REFERRAL),
    MoreRow(Icons.Default.Assistant, "Default Assistant & Home Screen", "Assistant role, home shortcut, floating orb", ROUTE_A21_DEFAULT_ASSISTANT),
    MoreRow(Icons.Default.Storage, "Storage & Offline", "Offline mode, queued messages, cache", ROUTE_A22_STORAGE_OFFLINE),
    MoreRow(Icons.Default.Help, "Help & Report", "FAQ, tutorial, contact support", ROUTE_A23_HELP_REPORT),
    MoreRow(Icons.Default.Info, "About", "Version, creator, licences, socials", ROUTE_A24_ABOUT),
)

@Composable
fun V9MoreScreen(onNavigate: (String) -> Unit, onBack: () -> Unit) {
    V9SettingsScaffold("More", onBack) {
        item {
            V9SectionLabel("SETTINGS")
            V9Card {
                MORE_ROWS.forEach { row ->
                    V9Row(row.icon, row.label, row.sub, onClick = { onNavigate(row.route) })
                }
            }
        }
        item {
            V9NoteCard("Everything in BADSHAH AI — your profile, voice, privacy and data — lives on these twelve screens.")
        }
    }
}
