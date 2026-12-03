package dev.pages.badshah222ai.features.screen

import android.app.Activity
import android.media.projection.MediaProjectionManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pages.badshah222ai.core.AwarenessCamera
import dev.pages.badshah222ai.core.ScreenShareService
import dev.pages.badshah222ai.features.v9.V9
import dev.pages.badshah222ai.features.v9.V9BottomNav
import dev.pages.badshah222ai.features.v9.V9Card
import dev.pages.badshah222ai.features.v9.V9EmptyState
import dev.pages.badshah222ai.features.v9.V9ErrorCard
import dev.pages.badshah222ai.features.v9.V9PrimaryButton
import dev.pages.badshah222ai.features.v9.V9Routes
import dev.pages.badshah222ai.features.v9.V9SectionTitle
import dev.pages.badshah222ai.features.v9.V9TopBar
import dev.pages.badshah222ai.ui.motion.agFloat

/**
 * A12 — Screen Watch / Awareness. APK-DESIGN §3 A12 + §5.1/§5.2/§7.
 * Toggle default OFF, camera view card with front/rear switch + red corner
 * brackets, "What I see" caption, seen-items list, "Rasta dikhao" guide
 * button + "Open navigation", "Never watch these apps" list, privacy note
 * stating the rule plainly. This is the primary surface for the privacy
 * rule — the copy here states it plainly.
 * Pinterest ref: Voice assistant IDEA
 * https://id.pinterest.com/ideas/voice-assistant/947434901435/
 */
const val ROUTE_A12_WATCH = V9Routes.A12_WATCH

@Composable
fun ScreenWatchScreenV9(onNavigate: (String) -> Unit, onBack: () -> Unit) {
    val vm: ScreenWatchViewModelV9 = viewModel()
    val ctx = LocalContext.current
    val awarenessOn by vm.awarenessOn.collectAsState()
    val cameraFront by vm.cameraFront.collectAsState()
    val watchOn by vm.watchOn.collectAsState()
    val caption by vm.caption.collectAsState()
    val busy by vm.busy.collectAsState()
    val error by vm.error.collectAsState()
    val status by vm.status.collectAsState()
    val seenItems by vm.seenItems.collectAsState()
    val neverWatch by vm.neverWatch.collectAsState()
    val destination by vm.destination.collectAsState()
    val frame by ScreenShareService.frame.collectAsState()
    val sharing by ScreenShareService.running.collectAsState()
    val visionState by AwarenessCamera.visionState.collectAsState()
    val visionError by AwarenessCamera.visionError.collectAsState()
    var newNeverWatch by remember { mutableStateOf("") }
    val activity = ctx as? Activity

    // Wired (Integration, Team A): the Awareness switch starts/stops the
    // real camera engine. Frames are observed for state here (and by the
    // boss-recognition hook during a Live call); they are sent to the Live
    // client only while a call is live. Turning Awareness OFF stops the
    // camera everywhere, including a running call's camera card — the
    // privacy rule (§7.2) outranks the call. Fix pass (2026-12-03): the
    // camera card below shows the LIVE preview (AwarenessCamera Preview
    // use case via attachPreview), not just state text.
    LaunchedEffect(awarenessOn) {
        if (awarenessOn) {
            activity?.let { AwarenessCamera.start(it) { _ -> } }
        } else {
            AwarenessCamera.stop()
        }
    }

    val mpm = remember { ctx.getSystemService(MediaProjectionManager::class.java) }
    val shareLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            ScreenShareService.start(ctx, res.resultCode, res.data!!)
            vm.onShareStarted()
        }
    }

    Column(Modifier.fillMaxSize().background(V9.BgGradient).statusBarsPadding().navigationBarsPadding()) {
        V9TopBar("Screen Watch", onBack)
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
                // Awareness toggle (ON/OFF, red when on). Default OFF.
                V9Card {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (awarenessOn) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                            null, tint = if (awarenessOn) V9.Blue else V9.Mut,
                        )
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text("Awareness camera", color = V9.Ink, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (!awarenessOn) "Off — no camera frames at all"
                                else when (visionState) {
                                    "seeing" -> "Seeing · ${if (cameraFront) "front" else "rear"} camera"
                                    "starting" -> "Camera is starting…"
                                    "failed" -> visionError ?: "Camera could not start."
                                    else -> "Camera is off."
                                },
                                color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Switch(
                            awarenessOn, { vm.setAwareness(!awarenessOn) },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = V9.Blue, uncheckedTrackColor = V9.Panel2),
                        )
                    }
                }
            }
            item {
                // Camera view card: LIVE preview with red corner brackets
                // + front/rear switch (Fix pass, 2026-12-03 — APK-DESIGN
                // §3 A12). The PreviewView attaches to AwarenessCamera,
                // which binds a CameraX Preview use case next to the
                // analysis use case — same camera, same frames, now visible.
                // Frames are analysed on this phone only. When Awareness is
                // off (or starting/failed) the card shows the state text.
                // Antigravity (AG-A11): camera card slow bob ±3dp, 3.0s
                // while watching (still when off).
                Column(
                    Modifier.fillMaxWidth()
                        .agFloat(if (awarenessOn) 3f else 0f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(V9.Panel)
                        .border(1.dp, V9.Line, RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Camera view", color = V9.Ink, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        IconButton({ vm.switchCamera() }) { Icon(Icons.Default.Cameraswitch, "Switch camera", tint = V9.Blue) }
                        Text(if (cameraFront) "Front" else "Rear", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                    }
                    Box(
                        Modifier.fillMaxWidth().height(200.dp)
                            .clip(RoundedCornerShape(12.dp)).background(V9.Bg1),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (awarenessOn) {
                            AndroidView(
                                factory = { ctx ->
                                    PreviewView(ctx).also { AwarenessCamera.attachPreview(it) }
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                            DisposableEffect(Unit) {
                                onDispose { AwarenessCamera.attachPreview(null) }
                            }
                        }
                        // Red corner brackets (the watch frame).
                        CornerBrackets(Modifier.fillMaxSize())
                        if (!awarenessOn || visionState != "seeing") {
                            Text(
                                if (!awarenessOn) "Camera is off.\nTurn Awareness on to see."
                                else when (visionState) {
                                    "starting" -> "Camera is starting…"
                                    "failed" -> visionError ?: "Camera could not start."
                                    else -> "Camera is off."
                                },
                                color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                    }
                    caption?.let {
                        Text("What I see: $it", color = V9.Ink, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            item {
                // Screen Watch master switch + live frame.
                V9Card {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Visibility, null, tint = V9.Blue)
                            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                Text("Screen Watch", color = V9.Ink, fontWeight = FontWeight.SemiBold)
                                Text(
                                    if (sharing) "Watching screen — one-tap stop below. Stopping never ends a Live call."
                                    else "Only watches when you start it. Android asks for permission every session.",
                                    color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            if (sharing) {
                                androidx.compose.material3.Button(
                                    { vm.setWatchOn(false) },
                                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = V9.Red, contentColor = Color.White),
                                    shape = RoundedCornerShape(20.dp),
                                ) { Text("Stop") }
                            } else {
                                androidx.compose.material3.Button(
                                    { shareLauncher.launch(mpm.createScreenCaptureIntent()) },
                                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = V9.Blue, contentColor = Color.White),
                                    shape = RoundedCornerShape(20.dp),
                                ) { Text("Start") }
                            }
                        }
                        val f = frame
                        if (f != null) {
                            Image(
                                f.asImageBitmap(), "Shared screen",
                                Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(12.dp)),
                                contentScale = ContentScale.Fit,
                            )
                        }
                        if (sharing) {
                            V9PrimaryButton(
                                if (busy) "Looking…" else "What do you see?",
                                enabled = !busy,
                                onClick = { vm.whatDoYouSee() },
                            )
                        }
                        if (!watchOn) {
                            Text(
                                "Android does not grant silent always-on screen capture. Every session shows the system \"Start now?\" dialog — you tap once, then it sees.",
                                color = V9.Mut2, style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
            item { V9SectionTitle("Seen items") }
            if (seenItems.isEmpty()) {
                item { V9EmptyState("Nothing seen yet — start Screen Watch and ask \"What do you see?\".") }
            } else {
                itemsIndexed(seenItems) { index, itemText ->
                    // Antigravity (AG-A12): seen items settle with a ±2dp
                    // bob, staggered 90ms.
                    V9Card(modifier = Modifier.agFloat(2f, delayMs = index * 90)) {
                        Text(itemText, color = V9.Ink, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            item { V9SectionTitle("Guide me") }
            item {
                V9Card {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Tell BADSHAH AI where you are and where you want to go — it guides you by landmarks it sees. For turn-by-turn directions it opens Google Maps.",
                            color = V9.Mut, style = MaterialTheme.typography.bodyMedium,
                        )
                        OutlinedTextField(
                            destination, { vm.destination.value = it }, Modifier.fillMaxWidth(),
                            placeholder = { Text("Destination — e.g. Swabi University", color = V9.Mut2) },
                            singleLine = true, shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = V9.Panel, unfocusedContainerColor = V9.Panel,
                                focusedBorderColor = V9.Line2, unfocusedBorderColor = V9.Line,
                                focusedTextColor = V9.Ink, unfocusedTextColor = V9.Ink, cursorColor = V9.Blue,
                            ),
                        )
                        V9PrimaryButton("Rasta dikhao — Open navigation") { vm.openNavigation() }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Navigation, null, tint = V9.Blue, modifier = Modifier.size(18.dp))
                            Text(" Opens Google Maps navigation. The call keeps talking while Maps runs in front.", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            item { V9SectionTitle("Never watch these apps") }
            item {
                Text(
                    "When one of these apps is in front, Screen Watch pauses itself and says so. Banking and finance apps are suggested by default.",
                    color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                )
            }
            items(neverWatch) { appName ->
                V9Card {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(appName, Modifier.weight(1f), color = V9.Ink, style = MaterialTheme.typography.bodyMedium)
                        IconButton({ vm.removeNeverWatch(appName) }) { Icon(Icons.Default.Delete, "Remove", tint = V9.Red) }
                    }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        newNeverWatch, { newNeverWatch = it }, Modifier.weight(1f),
                        placeholder = { Text("Add an app…", color = V9.Mut2) },
                        singleLine = true, shape = RoundedCornerShape(20.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = V9.Panel, unfocusedContainerColor = V9.Panel,
                            focusedBorderColor = V9.Line2, unfocusedBorderColor = V9.Line,
                            focusedTextColor = V9.Ink, unfocusedTextColor = V9.Ink, cursorColor = V9.Blue,
                        ),
                    )
                    IconButton({ if (newNeverWatch.isNotBlank()) { vm.addNeverWatch(newNeverWatch); newNeverWatch = "" } }) {
                        Icon(Icons.Default.Add, "Add", tint = V9.Blue)
                    }
                }
            }
            item {
                // Privacy note — states the rule plainly (APK-DESIGN §7).
                V9Card {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Privacy — plain and simple", color = V9.Ink, fontWeight = FontWeight.Bold)
                        Text(
                            "BADSHAH AI only sees what you allow. Not every screen everywhere — only the places the phone owner gives permission for. " +
                                "Awareness camera and Screen Watch are both OFF until you turn them on. " +
                                "Banking apps, password fields and locked screens are never watched — the AI says \"I cannot see this screen\" instead of guessing. " +
                                "Contacts, screen text, camera frames, voice-prints and recordings never leave this phone. " +
                                "Only text memory rows sync, to your own account, behind the Memory sync switch. " +
                                "Stop any time with one tap — on this screen, on the orb, or from the notification.",
                            color = V9.Mut, style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
        V9BottomNav(V9Routes.A12_WATCH, onNavigate)
    }
}

/** Red corner brackets drawn around the camera frame (Canvas, no blur). */
@Composable
private fun CornerBrackets(modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier) {
        val len = 42f
        val w = 5f
        val c = V9.Blue
        val pad = 10f
        // Top-left
        drawLine(c, androidx.compose.ui.geometry.Offset(pad, pad + len), androidx.compose.ui.geometry.Offset(pad, pad), strokeWidth = w)
        drawLine(c, androidx.compose.ui.geometry.Offset(pad, pad), androidx.compose.ui.geometry.Offset(pad + len, pad), strokeWidth = w)
        // Top-right
        drawLine(c, androidx.compose.ui.geometry.Offset(size.width - pad - len, pad), androidx.compose.ui.geometry.Offset(size.width - pad, pad), strokeWidth = w)
        drawLine(c, androidx.compose.ui.geometry.Offset(size.width - pad, pad), androidx.compose.ui.geometry.Offset(size.width - pad, pad + len), strokeWidth = w)
        // Bottom-left
        drawLine(c, androidx.compose.ui.geometry.Offset(pad, size.height - pad - len), androidx.compose.ui.geometry.Offset(pad, size.height - pad), strokeWidth = w)
        drawLine(c, androidx.compose.ui.geometry.Offset(pad, size.height - pad), androidx.compose.ui.geometry.Offset(pad + len, size.height - pad), strokeWidth = w)
        // Bottom-right
        drawLine(c, androidx.compose.ui.geometry.Offset(size.width - pad, size.height - pad - len), androidx.compose.ui.geometry.Offset(size.width - pad, size.height - pad), strokeWidth = w)
        drawLine(c, androidx.compose.ui.geometry.Offset(size.width - pad - len, size.height - pad), androidx.compose.ui.geometry.Offset(size.width - pad, size.height - pad), strokeWidth = w)
    }
}
