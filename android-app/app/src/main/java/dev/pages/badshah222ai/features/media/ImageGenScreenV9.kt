package dev.pages.badshah222ai.features.media

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pages.badshah222ai.data.ai.http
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
import dev.pages.badshah222ai.ui.motion.agEntrance
import dev.pages.badshah222ai.ui.motion.agFloatSmall
import dev.pages.badshah222ai.ui.motion.agOrbFloat
import dev.pages.badshah222ai.ui.orb.VoiceOrb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A3 — Image Generation. APK-DESIGN §3 A3.
 * Prompt + mic, style chips, result card, Download / Share / Variations /
 * Wallpaper, recent grid. Generation: FtFusion -> Pollinations (v8.0 chain).
 * Pinterest ref: Creating mobile app interfaces IDEA
 * https://www.pinterest.com/ideas/creating-mobile-app-interfaces/901962555821/
 * + Design mobile app IDEA
 * https://www.pinterest.com/ideas/design-mobile-app/895875066556/
 */
const val ROUTE_A3_IMAGE = V9Routes.A3_IMAGE

@Composable
fun ImageGenScreenV9(onNavigate: (String) -> Unit, onBack: () -> Unit) {
    val vm: ImageGenViewModelV9 = viewModel()
    val prompt by vm.prompt.collectAsState()
    val style by vm.style.collectAsState()
    val busy by vm.busy.collectAsState()
    val result by vm.result.collectAsState()
    val recent by vm.recent.collectAsState()
    val error by vm.error.collectAsState()
    val status by vm.status.collectAsState()
    val listening by vm.listening.collectAsState()

    Column(Modifier.fillMaxSize().background(V9.BgGradient).statusBarsPadding().navigationBarsPadding()) {
        V9TopBar("Image Generation", onBack)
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
                // Prompt field (big, with mic).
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    vm.styles.forEach { s -> V9Chip(style == s, s) { vm.style.value = s } }
                }
            }
            item {
                V9PrimaryButton(if (busy) "Making image…" else "Generate", enabled = !busy && prompt.isNotBlank(), onClick = { vm.generate() })
            }
            item {
                if (busy) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        // Wave 2 (2026-12-03): Earth globe replaces the red
                        // V9RedOrb (deleted); lowPower=false as before — no
                        // low-power source on this screen.
                        // QA-FIX F10: no feeling source exists on this
                        // screen — no emotion/feeling state in this screen
                        // or its ViewModel (image generation has no live
                        // conversation to read a feeling from) — so the
                        // orb keeps the default ember look (pulseMs
                        // 2200 ms, energy 0.5). No feeling is invented
                        // here; wire one if a feeling feed is ever added
                        // to this flow.
                        VoiceOrb(CharState.Thinking, 0.4f, false, Modifier.size(72.dp).agOrbFloat())
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp), color = V9.Blue, trackColor = V9.Panel2)
                        Text("Making your image…", Modifier.padding(top = 8.dp), color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                result?.let { img ->
                    // Antigravity (AG-A5): on generate-success the card
                    // rises 24dp + fades in, then settles into ±3dp bob.
                    V9Card(modifier = Modifier.agEntrance().agFloatSmall()) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            V9UrlImage(img.url, Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(12.dp)))
                            Text("\"${img.prompt}\"", color = V9.Ink, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text("Style: ${img.style}", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                V9ActionButton(Icons.Default.Download, "Download") { vm.download() }
                                V9ActionButton(Icons.Default.Share, "Share") { vm.share() }
                                V9ActionButton(Icons.Default.Refresh, "Variations") { vm.variations() }
                                V9ActionButton(Icons.Default.Wallpaper, "Wallpaper") { vm.setWallpaper() }
                            }
                        }
                    }
                }
            }
            item { V9SectionTitle("Recent") }
            item {
                if (recent.isEmpty()) {
                    V9EmptyState("No images yet — your creations will appear here.")
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        modifier = Modifier.fillMaxWidth().height(260.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(recent) { img ->
                            Box(
                                Modifier.clip(RoundedCornerShape(12.dp)).background(V9.Panel),
                            ) {
                                V9UrlImage(img.url, Modifier.fillMaxWidth().height(120.dp))
                            }
                        }
                    }
                }
            }
        }
        V9BottomNav(V9Routes.A3_IMAGE, onNavigate)
    }
}

@Composable
fun V9ActionButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick, shape = RoundedCornerShape(20.dp),
        colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = V9.Ink),
        border = androidx.compose.foundation.BorderStroke(1.dp, V9.Line2),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Icon(icon, label, tint = V9.Blue, modifier = Modifier.size(16.dp))
        Text(label, Modifier.padding(start = 4.dp), style = MaterialTheme.typography.bodySmall)
    }
}

/** Loads a remote image with the shared HTTP client (same pattern as v8.0 ChatScreen). */
@Composable
fun V9UrlImage(url: String, modifier: Modifier = Modifier) {
    val bmp by produceState<android.graphics.Bitmap?>(null, url) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val req = okhttp3.Request.Builder().url(url).build()
                http.newCall(req).execute().use { r -> r.body?.byteStream()?.let { android.graphics.BitmapFactory.decodeStream(it) } }
            }.getOrNull()
        }
    }
    if (bmp != null) Image(bmp!!.asImageBitmap(), "Generated image", modifier, contentScale = ContentScale.Crop)
    else Box(modifier.background(V9.Panel2), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = V9.Blue)
    }
}
