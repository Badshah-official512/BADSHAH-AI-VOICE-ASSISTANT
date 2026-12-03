package dev.pages.badshah222ai.features.media

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import dev.pages.badshah222ai.ui.character.CharState
import dev.pages.badshah222ai.ui.motion.agOrbFloat
import dev.pages.badshah222ai.ui.orb.VoiceOrb

/**
 * Artist — perfect + realistic image creator. Boss definition 2026-12-03
 * 15:50 PKT: "Artist matlab perfect image creator our realistic image
 * creator". A SEPARATE Tools Hub tool — A3 "Make An Image" does NOT count
 * as Artist.
 *
 * Flow: plain prompt (+ mic) → style chips (Realistic / Photorealistic /
 * Portrait / Landscape / Product) → "Enhance prompt" shows the
 * photorealistic prompt in an editable field (edit before generating) →
 * Generate → result card (image + prompt + Download / Share /
 * Generate again / Wallpaper) → Recent grid. Generation: the shared
 * ImageGenerationService (same FtFusion → Pollinations chain as A3).
 * "Use as chat background" is NOT offered — it does not exist in A3 and
 * no new background feature was built for Artist.
 *
 * Design: APK-DESIGN §1 (Royal Red, Baloo 2 + Inter, NO BLUR,
 * English-only UI). Layout language follows A3 (same screen family).
 */
const val ROUTE_ARTIST = V9Routes.ARTIST

@Composable
fun ArtistScreenV9(onNavigate: (String) -> Unit, onBack: () -> Unit) {
    val vm: ArtistViewModelV9 = viewModel()
    val prompt by vm.prompt.collectAsState()
    val enhancedPrompt by vm.enhancedPrompt.collectAsState()
    val style by vm.style.collectAsState()
    val busy by vm.busy.collectAsState()
    val result by vm.result.collectAsState()
    val recent by vm.recent.collectAsState()
    val error by vm.error.collectAsState()
    val status by vm.status.collectAsState()
    val listening by vm.listening.collectAsState()

    Column(Modifier.fillMaxSize().background(V9.BgGradient).statusBarsPadding().navigationBarsPadding()) {
        V9TopBar("Artist", onBack)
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
                // Plain prompt field (big, with mic) — the user's own words.
                androidx.compose.material3.OutlinedTextField(
                    prompt, { vm.prompt.value = it }, Modifier.fillMaxWidth(),
                    placeholder = { androidx.compose.material3.Text("Describe the image…", color = V9.Mut2) },
                    trailingIcon = {
                        IconButton({ if (listening) vm.stopVoicePrompt() else vm.startVoicePrompt() }) {
                            Icon(
                                if (listening) Icons.Default.Stop else Icons.Default.Mic,
                                "Speak the prompt", tint = if (listening) V9.Green else V9.Blue,
                            )
                        }
                    },
                    minLines = 3, maxLines = 5, shape = RoundedCornerShape(16.dp),
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = V9.Panel, unfocusedContainerColor = V9.Panel,
                        focusedBorderColor = V9.Line2, unfocusedBorderColor = V9.Line,
                        focusedTextColor = V9.Ink, unfocusedTextColor = V9.Ink, cursorColor = V9.Blue,
                    ),
                )
            }
            item {
                // Style picker: five presets, each a concrete prompt suffix.
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    vm.styles.forEach { s -> V9Chip(style == s, s.label) { vm.selectStyle(s) } }
                }
            }
            item {
                // Prompt enhancement: turns the plain prompt into a
                // photorealistic prompt and shows it below for editing.
                OutlinedButton(
                    { vm.enhance() },
                    Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
                    enabled = !busy && prompt.isNotBlank(),
                    colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = V9.Ink),
                    border = androidx.compose.foundation.BorderStroke(1.dp, V9.Line2),
                ) {
                    Icon(Icons.Default.AutoAwesome, "Enhance prompt", tint = V9.Gold, modifier = Modifier.size(18.dp))
                    Text("Enhance prompt for realism", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                }
            }
            item {
                // Enhanced prompt — visible and editable before generating.
                androidx.compose.material3.OutlinedTextField(
                    enhancedPrompt,
                    { vm.enhancedPrompt.value = it; vm.enhancedEdited.value = true },
                    Modifier.fillMaxWidth(),
                    placeholder = { androidx.compose.material3.Text("Tap “Enhance prompt” to build the realistic prompt…", color = V9.Mut2) },
                    minLines = 3, maxLines = 5, shape = RoundedCornerShape(16.dp),
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = V9.Panel, unfocusedContainerColor = V9.Panel,
                        focusedBorderColor = V9.Gold, unfocusedBorderColor = V9.Line,
                        focusedTextColor = V9.Ink, unfocusedTextColor = V9.Ink, cursorColor = V9.Blue,
                    ),
                )
                Text(
                    "This is the prompt Artist sends — edit it before generating.",
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                )
            }
            item {
                V9PrimaryButton(if (busy) "Making realistic image…" else "Create realistic image", enabled = !busy && prompt.isNotBlank(), onClick = { vm.generate() })
            }
            item {
                if (busy) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        // Wave 2 (2026-12-03): Earth globe replaces the red
                        // V9RedOrb (deleted); lowPower=false as before — no
                        // low-power source on this screen.
                        // QA-FIX F10: no feeling source exists on this
                        // screen — no emotion/feeling state in this screen
                        // or its ViewModel (Artist has no live conversation
                        // to read a feeling from) — so the orb keeps the
                        // default ember look (pulseMs 2200 ms, energy
                        // 0.5). No feeling is invented here; wire one if a
                        // feeling feed is ever added to this flow.
                        VoiceOrb(CharState.Thinking, 0.4f, false, Modifier.size(72.dp).agOrbFloat())
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp), color = V9.Blue, trackColor = V9.Panel2)
                        Text("Making your realistic image…", Modifier.padding(top = 8.dp), color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                result?.let { img ->
                    V9Card {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            V9UrlImage(img.url, Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(12.dp)))
                            Text("\"${img.prompt}\"", color = V9.Ink, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text("Style: ${img.style}", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                V9ActionButton(Icons.Default.Download, "Download") { vm.download() }
                                V9ActionButton(Icons.Default.Share, "Share") { vm.share() }
                                V9ActionButton(Icons.Default.Refresh, "Generate again") { vm.generateAgain() }
                                V9ActionButton(Icons.Default.Wallpaper, "Wallpaper") { vm.setWallpaper() }
                            }
                        }
                    }
                }
            }
            item { V9SectionTitle("Recent") }
            item {
                if (recent.isEmpty()) {
                    V9EmptyState("No Artist images yet — your realistic creations will appear here.")
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        modifier = Modifier.fillMaxWidth().height(260.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(recent) { img ->
                            Box(
                                Modifier.clip(RoundedCornerShape(12.dp)).background(V9.Panel)
                                    .clickable { vm.selectRecent(img) },
                            ) {
                                V9UrlImage(img.url, Modifier.fillMaxWidth().height(120.dp))
                            }
                        }
                    }
                }
            }
        }
        V9BottomNav(V9Routes.ARTIST, onNavigate)
    }
}
