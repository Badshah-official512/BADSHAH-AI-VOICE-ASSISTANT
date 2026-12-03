package dev.pages.badshah222ai.features.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pages.badshah222ai.features.v9.V9
import dev.pages.badshah222ai.features.v9.V9BottomNav
import dev.pages.badshah222ai.features.v9.V9Card
import dev.pages.badshah222ai.features.v9.V9EmptyState
import dev.pages.badshah222ai.features.v9.V9ErrorCard
import dev.pages.badshah222ai.features.v9.V9PrimaryButton
import dev.pages.badshah222ai.features.v9.V9Routes
import dev.pages.badshah222ai.features.v9.V9SectionTitle
import dev.pages.badshah222ai.features.v9.V9TopBar

/**
 * BADSHAH AI v9.0.1 — Browser screen (AUTOMATION-SYSTEM-DESIGN.md §10.2,
 * recommended option (b)): a native manager that browses through the
 * user's own Chrome via the AutomationEngine. NO WebView — pages open
 * in Chrome on the phone; this screen manages browsing, it does not
 * render pages itself. Single column, 360 dp, white/black/blue,
 * English-only, no blur.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrowserScreenV9(
    onNavigate: (String) -> Unit,
    onBack: () -> Unit,
    initialQuery: String = "",
) {
    val vm: BrowserViewModelV9 = viewModel()
    val query by vm.query.collectAsState()
    val currentSite by vm.currentSite.collectAsState()
    val recent by vm.recent.collectAsState()
    val bookmarks by vm.bookmarks.collectAsState()
    val summary by vm.summary.collectAsState()
    val busy by vm.busy.collectAsState()
    val error by vm.error.collectAsState()

    LaunchedEffect(initialQuery) {
        if (initialQuery.isNotBlank()) vm.query.value = initialQuery
    }

    Column(Modifier.fillMaxSize().background(V9.BgGradient).statusBarsPadding().navigationBarsPadding()) {
        V9TopBar("Browser", onBack)
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
            item { error?.let { V9ErrorCard(it, vm::dismissError) } }
            item {
                Text(
                    "Pages open in your Chrome — this screen manages browsing.",
                    color = V9.Mut, style = MaterialTheme.typography.bodyMedium,
                )
            }
            item {
                OutlinedTextField(
                    query, { vm.query.value = it }, Modifier.fillMaxWidth(),
                    placeholder = { Text("Search or type a website…", color = V9.Mut2) },
                    singleLine = true, shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = V9.Panel, unfocusedContainerColor = V9.Panel,
                        focusedBorderColor = V9.Line2, unfocusedBorderColor = V9.Line,
                        focusedTextColor = V9.Ink, unfocusedTextColor = V9.Ink, cursorColor = V9.Blue,
                    ),
                )
            }
            item {
                V9PrimaryButton(
                    if (busy) "Opening in Chrome…" else "Go",
                    enabled = !busy && query.isNotBlank() && vm.chromeInstalled,
                    onClick = vm::go,
                )
                if (!vm.chromeInstalled) {
                    Text(
                        "Chrome is not installed on this phone.",
                        color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({ vm.openQuickSite("https://www.google.com") }, enabled = vm.chromeInstalled) {
                        Text("Google", color = V9.Blue)
                    }
                    TextButton({ vm.openQuickSite("https://www.youtube.com") }, enabled = vm.chromeInstalled) {
                        Text("YouTube", color = V9.Blue)
                    }
                }
            }
            item {
                V9Card {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Read & explain this page", color = V9.Ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            "Reads the page open in Chrome and explains it in simple English.",
                            color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                        )
                        V9PrimaryButton(
                            if (busy) "Reading…" else "Read & explain this page",
                            enabled = !busy && vm.chromeInstalled && vm.a11yOn,
                            onClick = vm::readAndExplain,
                        )
                        if (!vm.a11yOn) {
                            Text(
                                "Turn on Accessibility in Settings → Default Assistant to read Chrome pages.",
                                color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        summary?.let {
                            Text(it, color = V9.Ink, style = MaterialTheme.typography.bodyMedium)
                            TextButton({ vm.dismissSummary() }) { Text("Dismiss", color = V9.Mut) }
                        }
                    }
                }
            }
            item {
                V9Card {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Open in Chrome", color = V9.Ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            currentSite ?: "No page open yet — search above.",
                            color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                { currentSite?.let { vm.openSite(it) } },
                                enabled = currentSite != null && vm.chromeInstalled,
                            ) { Text("Open in Chrome", color = V9.Blue) }
                            TextButton(
                                { vm.backInChrome() },
                                enabled = currentSite != null && vm.a11yOn,
                            ) { Text("Back", color = V9.Blue) }
                            TextButton(
                                { vm.reload() },
                                enabled = currentSite != null && vm.chromeInstalled,
                            ) { Text("Reload", color = V9.Blue) }
                            TextButton(
                                { vm.bookmarkCurrent() },
                                enabled = currentSite != null,
                            ) { Text("Bookmark", color = V9.Blue) }
                        }
                    }
                }
            }
            item { V9SectionTitle("Recent sites") }
            if (recent.isEmpty()) {
                item { V9EmptyState("No recent sites yet — search above and they will appear here.") }
            }
            items(recent) { entry ->
                V9Card {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(
                            Modifier.weight(1f).clickable { vm.openRecent(entry) },
                        ) {
                            Text(entry.title, color = V9.Ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text(entry.url, color = V9.Mut, fontSize = 13.sp)
                        }
                        TextButton({ vm.bookmarkRecent(entry) }) { Text("Bookmark", color = V9.Blue) }
                    }
                }
            }
            item { V9SectionTitle("Bookmarks") }
            if (bookmarks.isEmpty()) {
                item { V9EmptyState("No bookmarks yet.") }
            }
            items(bookmarks) { entry ->
                V9Card {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(
                            Modifier.weight(1f).clickable { vm.openRecent(entry) },
                        ) {
                            Text(entry.title, color = V9.Ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text(entry.url, color = V9.Mut, fontSize = 13.sp)
                        }
                        TextButton({ vm.deleteBookmark(entry) }) { Text("Delete", color = V9.ErrorRed) }
                    }
                }
            }
        }
        V9BottomNav(V9Routes.BROWSER, onNavigate)
    }
}
