package dev.pages.badshah222ai.features.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.TipsAndUpdates
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.pages.badshah222ai.BuildConfig
import dev.pages.badshah222ai.features.auth.SessionViewModel
import dev.pages.badshah222ai.features.v9.V9
import dev.pages.badshah222ai.features.v9.V9BottomNav
import dev.pages.badshah222ai.features.v9.V9Card
import dev.pages.badshah222ai.features.v9.V9Chip
import dev.pages.badshah222ai.features.v9.V9EmptyState
import dev.pages.badshah222ai.features.v9.V9Routes
import dev.pages.badshah222ai.features.v9.V9SectionTitle
import dev.pages.badshah222ai.features.v9.V9TopBar
import dev.pages.badshah222ai.ui.motion.agFloatSmall

/**
 * A7 — Feed & Updates. APK-DESIGN §3 A7.
 * Featured update, filter chips, vertical card feed, announcement card.
 * Content is REAL, from the account: admin announcements + maintenance
 * messages (SessionViewModel, loaded from Supabase at sign-in) and the
 * installed app version (BuildConfig). Nothing is invented: when there
 * are no announcements, the feed honestly says so. Pull-to-refresh
 * re-runs the session bootstrap.
 * Pinterest ref: Pinterest's own feed (masonry/card feed),
 * https://www.webdesignhot.com/design.md/pinterest/
 */
const val ROUTE_A7_FEED = V9Routes.A7_FEED

@Composable
fun FeedScreenV9(session: SessionViewModel, onNavigate: (String) -> Unit, onBack: () -> Unit) {
    val announcements by session.announcements.collectAsState()
    val maintenance by session.maintenance.collectAsState()
    var filter by remember { mutableStateOf("All") }
    val filters = listOf("All", "Releases", "Videos", "Tips")

    // Announcements are (title, body) pairs from the admin. Releases are
    // the ones whose title mentions a version/release; the rest are tips.
    // "Videos" has no source yet — the chip shows the honest empty state.
    val shown = announcements.filter { (title, _) ->
        when (filter) {
            "Releases" -> title.contains("release", ignoreCase = true) || title.contains("version", ignoreCase = true) || title.contains("v9", ignoreCase = true) || title.contains("v8", ignoreCase = true)
            "Tips" -> !(title.contains("release", ignoreCase = true) || title.contains("version", ignoreCase = true))
            "Videos" -> false
            else -> true
        }
    }

    Column(Modifier.fillMaxSize().background(V9.BgGradient).statusBarsPadding().navigationBarsPadding()) {
        V9TopBar("Feed & Updates", onBack)
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
            item {
                // Featured update — Antigravity (AG-A9): gentle bob ±3dp, 3.0s.
                V9Card(modifier = Modifier.agFloatSmall()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.NewReleases, null, tint = V9.Gold)
                            Text(" Featured", color = V9.Gold, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                        }
                        if (announcements.isNotEmpty()) {
                            val (title, body) = announcements.first()
                            Text(title, color = V9.Ink, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleMedium)
                            Text(body, color = V9.Mut, style = MaterialTheme.typography.bodyMedium)
                        } else {
                            Text("BADSHAH AI v${BuildConfig.VERSION_NAME}", color = V9.Ink, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleMedium)
                            Text("You are on the latest installed version. New announcements from the team will appear here.", color = V9.Mut, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            item {
                maintenance?.let {
                    V9Card {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Campaign, null, tint = V9.Blue)
                            Text(" $it", Modifier.padding(start = 8.dp), color = V9.Ink, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    filters.forEach { f -> V9Chip(filter == f, f) { filter = f } }
                }
            }
            item { V9SectionTitle("Latest") }
            if (shown.isEmpty()) {
                item {
                    V9EmptyState(
                        when (filter) {
                            "Videos" -> "No video updates yet — new videos from the channel will appear here."
                            "Releases" -> "No release notes yet."
                            else -> "Nothing here yet — announcements from the BADSHAH AI team will appear here."
                        },
                    )
                }
            } else {
                items(shown) { (title, body) ->
                    V9Card {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (title.contains("video", ignoreCase = true)) Icons.Default.PlayArrow else Icons.Default.TipsAndUpdates,
                                    null, tint = V9.Blue,
                                )
                                Text(" $title", color = V9.Ink, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                            }
                            Text(body, color = V9.Mut, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            item {
                V9Card {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("BADSHAH AI — Dream • Create • Achieve", color = V9.Gold, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                        Text("App version ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE}). Updates come only as a new APK, never from the website.", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                        Text("Pull down in Chat to refresh — or sign out and back in to reload announcements.", color = V9.Mut2, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        V9BottomNav(V9Routes.A7_FEED, onNavigate)
    }
}
