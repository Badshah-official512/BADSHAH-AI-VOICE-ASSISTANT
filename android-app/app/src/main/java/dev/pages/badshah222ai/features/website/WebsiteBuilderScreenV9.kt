package dev.pages.badshah222ai.features.website

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pages.badshah222ai.features.v9.V9
import dev.pages.badshah222ai.features.v9.V9BottomNav
import dev.pages.badshah222ai.features.v9.V9Card
import dev.pages.badshah222ai.features.v9.V9Chip
import dev.pages.badshah222ai.features.v9.V9EmptyState
import dev.pages.badshah222ai.features.v9.V9ErrorCard
import dev.pages.badshah222ai.features.v9.V9PrimaryButton
import dev.pages.badshah222ai.features.v9.V9Routes
import dev.pages.badshah222ai.features.v9.V9SectionTitle
import dev.pages.badshah222ai.features.v9.V9TopBar
import dev.pages.badshah222ai.ui.motion.agEntrance
import dev.pages.badshah222ai.ui.motion.agFloatSmall
import dev.pages.badshah222ai.features.v9.formatAgo

/**
 * A6 — Website Builder. APK-DESIGN §3 A6.
 * Prompt, template chips, code preview card, Preview full / Download ZIP /
 * Edit, my sites list. The preview is a FILE-based code preview (v9.0 is
 * native-only, no WebView) — file list + the first file's code text, NOT a
 * rendered mini-site. There is no Pages publish API — the button downloads
 * the ZIP, and says so (Fix pass, 2026-12-03; Wave 2, 2026-12-03: the old
 * `publish()` function is deleted and the screen says the ZIP must be
 * uploaded to a host by hand — same wording as website #16).
 * Pinterest ref: Software website design IDEA
 * https://www.pinterest.com/ideas/software-website-design/941003378512/
 * + Web app IDEA https://www.pinterest.com/ideas/web-app/955228872343/
 */
const val ROUTE_A6_WEBSITE = V9Routes.A6_WEBSITE

@Composable
fun WebsiteBuilderScreenV9(onNavigate: (String) -> Unit, onBack: () -> Unit) {
    val vm: WebsiteBuilderViewModelV9 = viewModel()
    val prompt by vm.prompt.collectAsState()
    val template by vm.template.collectAsState()
    val busy by vm.busy.collectAsState()
    val result by vm.result.collectAsState()
    val mySites by vm.mySites.collectAsState()
    val error by vm.error.collectAsState()
    val status by vm.status.collectAsState()
    val previewFull by vm.previewFull.collectAsState()

    Column(Modifier.fillMaxSize().background(V9.BgGradient).statusBarsPadding().navigationBarsPadding()) {
        V9TopBar("Website Builder", onBack)
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
            item {
                error?.let { V9ErrorCard(it, vm::dismissError) }
                status?.let {
                    Text(it, Modifier.fillMaxWidth().padding(vertical = 6.dp), color = V9.Green, style = MaterialTheme.typography.bodySmall)
                }
            }
            item {
                OutlinedTextField(
                    prompt, { vm.prompt.value = it }, Modifier.fillMaxWidth(),
                    placeholder = { Text("Describe the website… e.g. a shop for my clothes", color = V9.Mut2) },
                    minLines = 3, maxLines = 5, shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = V9.Panel, unfocusedContainerColor = V9.Panel,
                        focusedBorderColor = V9.Line2, unfocusedBorderColor = V9.Line,
                        focusedTextColor = V9.Ink, unfocusedTextColor = V9.Ink, cursorColor = V9.Blue,
                    ),
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    vm.templates.forEach { t -> V9Chip(template == t, t) { vm.template.value = t } }
                }
            }
            item {
                V9PrimaryButton(if (busy) "Building…" else "Build", enabled = !busy && prompt.isNotBlank(), onClick = { vm.build() })
            }
            item {
                if (busy) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = V9.Blue, trackColor = V9.Panel2)
                        Text("Building your website…", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                result?.let { site ->
                    // Antigravity (AG-A8): preview rises 24dp + fades in,
                    // then idle bob ±3dp, 3.0s once loaded.
                    V9Card(modifier = Modifier.agEntrance().agFloatSmall()) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            // Code preview card (file list + first file's code —
                            // no rendered mini-site; v9.0 is native-only, no WebView).
                            Column(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(V9.Bg1)
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Language, null, tint = V9.Blue)
                                    Text(" ${site.name}", color = V9.Ink, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleMedium)
                                }
                                Text("Template: ${site.template} · ${site.files.size} files", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                                site.files.forEach { (name, _) ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.Check, null, tint = V9.Green, modifier = Modifier.padding(end = 6.dp))
                                        Text(name, color = V9.Ink, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                val first = site.files.firstOrNull()?.second.orEmpty()
                                if (first.isNotBlank()) {
                                    Text(
                                        first.take(220),
                                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(V9.Panel).padding(10.dp),
                                        color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                androidx.compose.material3.OutlinedButton(
                                    { vm.previewFull.value = true },
                                    shape = RoundedCornerShape(20.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, V9.Line2),
                                    colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = V9.Ink),
                                ) { Text("Preview full") }
                                androidx.compose.material3.OutlinedButton(
                                    { vm.downloadZip() },
                                    shape = RoundedCornerShape(20.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, V9.Line2),
                                    colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = V9.Ink),
                                ) { Text("Download ZIP") }
                                androidx.compose.material3.OutlinedButton(
                                    { vm.prompt.value = site.prompt; vm.template.value = site.template },
                                    shape = RoundedCornerShape(20.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, V9.Line2),
                                    colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = V9.Ink),
                                ) { Text("Edit") }
                            }
                            // Honest note (same wording as website #16): the
                            // app never puts the site online — the ZIP must
                            // be uploaded to a host by hand.
                            Text(
                                "The app does not put your site online for you — download the ZIP and upload its files to your own host.",
                                color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
            item { V9SectionTitle("My sites") }
            if (mySites.isEmpty()) {
                item { V9EmptyState("No sites yet — your built websites will appear here.") }
            } else {
                items(mySites) { site ->
                    V9Card(onClick = { vm.selectSite(site) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Language, null, tint = V9.Blue)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(site.name, color = V9.Ink, fontWeight = FontWeight.SemiBold)
                                Text("${site.template} · ${site.files.size} files · ${formatAgo(site.atMs)}", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
        V9BottomNav(V9Routes.A6_WEBSITE, onNavigate)
    }

    if (previewFull) {
        val site = result
        AlertDialog(
            onDismissRequest = { vm.previewFull.value = false },
            title = { Text(site?.name ?: "Preview", color = V9.Ink) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        site?.files?.firstOrNull()?.second?.take(3000) ?: "Nothing to preview yet.",
                        color = V9.Ink, style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = { TextButton({ vm.previewFull.value = false }) { Text("Close", color = V9.Blue) } },
            containerColor = V9.Panel,
        )
    }
}
