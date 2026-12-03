package dev.pages.badshah222ai.features.media

import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.viewinterop.AndroidView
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
import dev.pages.badshah222ai.features.v9.formatAgo

/**
 * A4 — Video Generation. APK-DESIGN §3 A4.
 * Prompt + style chips, 16:9 player card (real Android VideoView
 * with play / progress / mute via MediaController), actions, recent list.
 *
 * A4 PIN (picked before build from the two IDEA collections named in §3 A4
 * — video-call-interface-design + creating-mobile-app-interfaces):
 * "Video Player App Design Ideas" — Pin by Simone Rosignoli on Master UI
 * https://www.pinterest.com/pin/8162843070768675/
 * (verified live 2026-12-03: the pin page loads with that exact title.
 * No dedicated AI-video-generator pin exists; this is the closest real
 * video-UI pin in those collections. Layout language taken from it: a
 * 16:9 player card with centre play button, progress bar and mute.)
 *
 * Wave 2 (2026-12-03): the Duration chips are GONE. They were cosmetic —
 * the Worker hardcodes ~5 s (Agnes `seconds: '5'`, NovAI/Pollinations send
 * no duration at all), so no duration choice could ever take effect. The
 * screen now says the fixed length honestly instead of offering a control
 * that does nothing. Style chips stay: the style is folded into the prompt
 * text sent to the provider (VideoGenViewModelV9), so it shapes the video.
 */
const val ROUTE_A4_VIDEO = V9Routes.A4_VIDEO

@Composable
fun VideoGenScreenV9(onNavigate: (String) -> Unit, onBack: () -> Unit) {
    val vm: VideoGenViewModelV9 = viewModel()
    val prompt by vm.prompt.collectAsState()
    val style by vm.style.collectAsState()
    val busy by vm.busy.collectAsState()
    val progressNote by vm.progressNote.collectAsState()
    val result by vm.result.collectAsState()
    val recent by vm.recent.collectAsState()
    val error by vm.error.collectAsState()
    val status by vm.status.collectAsState()
    var muted by remember { mutableStateOf(false) }
    val playerHolder = remember { mutableStateOf<android.media.MediaPlayer?>(null) }

    Column(Modifier.fillMaxSize().background(V9.BgGradient).statusBarsPadding().navigationBarsPadding()) {
        V9TopBar("Video Generation", onBack)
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
                    placeholder = { Text("Describe the video…", color = V9.Mut2) },
                    minLines = 3, maxLines = 5, shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = V9.Panel, unfocusedContainerColor = V9.Panel,
                        focusedBorderColor = V9.Line2, unfocusedBorderColor = V9.Line,
                        focusedTextColor = V9.Ink, unfocusedTextColor = V9.Ink, cursorColor = V9.Blue,
                    ),
                )
            }
            item {
                Text("Style", color = V9.Mut, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    vm.styles.forEach { s -> V9Chip(style == s, s) { vm.style.value = s } }
                }
                Text(
                    "Style shapes the words sent to the provider. Videos are about 5 seconds long — the provider sets the length, and there is no length setting in this build.",
                    color = V9.Mut2, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp),
                )
            }
            item {
                V9PrimaryButton(if (busy) "Making video…" else "Generate", enabled = !busy && prompt.isNotBlank(), onClick = { vm.generate() })
            }
            item {
                if (busy) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = V9.Blue, trackColor = V9.Panel2)
                        Text(progressNote ?: "Working…", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                        Text("Video rendering takes a few minutes. You can leave this screen — the result waits here.", color = V9.Mut2, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                result?.let { video ->
                    V9Card {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            // 16:9 player card: real VideoView + MediaController (play, progress, mute).
                            Box(
                                Modifier.fillMaxWidth().height(200.dp)
                                    .clip(RoundedCornerShape(12.dp)).background(V9.Panel2),
                            ) {
                                AndroidView(
                                    factory = { context ->
                                        VideoView(context).apply {
                                            setVideoURI(Uri.parse(video.url))
                                            setMediaController(MediaController(context).also { setMediaController(it) })
                                            setOnPreparedListener { mp ->
                                                playerHolder.value = mp
                                                mp.isLooping = true
                                                mp.setVolume(if (muted) 0f else 1f, if (muted) 0f else 1f)
                                            }
                                        }
                                    },
                                    update = { view ->
                                        if (view.tag != video.url) {
                                            view.tag = video.url
                                            view.setVideoURI(Uri.parse(video.url))
                                        }
                                        playerHolder.value?.setVolume(if (muted) 0f else 1f, if (muted) 0f else 1f)
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Movie, null, tint = V9.Blue, modifier = Modifier.size(18.dp))
                                Text(
                                    " ${video.style} · ${video.durationLabel} · ${formatAgo(video.atMs)}",
                                    color = V9.Mut, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
                                )
                                androidx.compose.material3.TextButton({ muted = !muted }) {
                                    Text(if (muted) "Unmute" else "Mute", color = V9.Blue)
                                }
                            }
                            Text("\"${video.prompt}\"", color = V9.Ink, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                V9ActionButton(Icons.Default.Download, "Download") { vm.download() }
                                V9ActionButton(Icons.Default.Share, "Share") { vm.share() }
                                V9ActionButton(Icons.Default.Image, "Thumbnail") { vm.saveThumbnail() }
                            }
                        }
                    }
                } ?: run {
                    if (!busy) {
                        Box(
                            Modifier.fillMaxWidth().height(200.dp)
                                .clip(RoundedCornerShape(16.dp)).background(V9.Panel),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.PlayArrow, null, tint = V9.Blue, modifier = Modifier.size(40.dp))
                                Text("Your video will play here", color = V9.Mut, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
            item { V9SectionTitle("Recent") }
            if (recent.isEmpty()) {
                item { V9EmptyState("No videos yet — your creations will appear here.") }
            } else {
                items(recent) { video ->
                    V9Card(onClick = { vm.selectRecent(video) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Movie, "Video", tint = V9.Blue)
                            Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(video.prompt, color = V9.Ink, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text("${video.style} · ${video.durationLabel} · ${formatAgo(video.atMs)}", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                            }
                            Icon(Icons.Default.PlayArrow, "Play", tint = V9.Blue)
                        }
                    }
                }
            }
        }
        V9BottomNav(V9Routes.A4_VIDEO, onNavigate)
    }
}
