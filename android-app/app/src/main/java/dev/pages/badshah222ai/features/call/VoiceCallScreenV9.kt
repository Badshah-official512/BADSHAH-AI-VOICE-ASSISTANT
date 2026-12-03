package dev.pages.badshah222ai.features.call

import android.Manifest
import android.app.Activity
import android.app.Application
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pages.badshah222ai.R
import dev.pages.badshah222ai.features.settings.A11yConfirmDialog
import dev.pages.badshah222ai.features.settings.V9Prefs
import dev.pages.badshah222ai.features.v9.V9
import dev.pages.badshah222ai.features.v9.V9BottomNav
import dev.pages.badshah222ai.features.v9.V9Card
import dev.pages.badshah222ai.features.v9.V9ErrorCard
import dev.pages.badshah222ai.features.v9.V9Routes
import dev.pages.badshah222ai.features.v9.V9Waveform
import dev.pages.badshah222ai.ui.character.CharState
import dev.pages.badshah222ai.ui.motion.agFloat
import dev.pages.badshah222ai.ui.orb.VoiceOrb
import dev.pages.badshah222ai.ui.overlay.OrbEmotions
import dev.pages.badshah222ai.features.v9.formatDuration

/**
 * A2 — Voice Call (signature screen). APK-DESIGN §3 A2 + §4 (orb states).
 * Big orb centre with voice ring + 5-bars-a-side waveform (solid blue
 * V9.Blue #1D5DDF + glow), timer, live transcript, mic/speaker/end controls.
 * Pinterest ref: F3 AI Call Assistant
 * https://www.pinterest.com/pin/930204498042474816/
 * + Voice app IDEA https://in.pinterest.com/ideas/voice-app/897795448932/
 *
 * Voice engine: the native [VoiceCallViewModelV9] + NativeLiveClient
 * (Integration, Team A). Start runs a real Live call when the user's own
 * Gemini key is in Settings; without it the screen says so plainly.
 */
const val ROUTE_A2_CALL = V9Routes.A2_CALL

@Composable
fun VoiceCallScreenV9(onNavigate: (String) -> Unit, onBack: () -> Unit) {
    val vm: VoiceCallViewModelV9 = viewModel()
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    // The ViewModel needs the Activity to bind the Awareness camera.
    LaunchedEffect(Unit) { activity?.let { vm.attachCameraActivity(it) } }
    // Keep the screen on ONLY while a voice call is active (v8.0 A4 rule,
    // moved here from the old WebView shell — the native client owns audio).
    val inCall by vm.inCall.collectAsState()
    DisposableEffect(inCall) {
        if (inCall) activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    // A15 font-size setting (V9Prefs.fontScale, 0.85–1.30): message text
    // renders at this scale. Read once per composition.
    val fontScale = remember { V9Prefs(ctx.applicationContext as Application).fontScale }
    val state by vm.liveState.collectAsState()
    val level by vm.micLevel.collectAsState()
    // QA-FIX F10: the orb takes the live 100-feeling feed
    // (vm.currentFeeling, picked per turn end by the Live client) —
    // colour + energy + pulseMs together via OrbEmotions.styleFor.
    val feeling by vm.currentFeeling.collectAsState()
    val callOrbStyle = OrbEmotions.styleFor(feeling)
    val transcript by vm.transcript.collectAsState()
    val error by vm.error.collectAsState()
    val muted by vm.muted.collectAsState()
    val speakerOn by vm.speakerOn.collectAsState()
    val seconds by vm.callSeconds.collectAsState()
    val cameraOn by vm.cameraOn.collectAsState()
    val cameraFront by vm.cameraFront.collectAsState()
    val visionState by vm.visionState.collectAsState()
    val visionError by vm.visionError.collectAsState()
    val bossNote by vm.bossCheckNote.collectAsState()
    var text by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    LaunchedEffect(transcript.size) { if (transcript.isNotEmpty()) listState.animateScrollToItem(transcript.lastIndex) }

    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) vm.startCall()
    }
    // Accessibility port: the native confirm sheet for
    // form-fill / submit / send / skill replay, while the call screen
    // is in the foreground. (Over other apps the overlay sheet renders
    // the same pending item instead.)
    A11yConfirmDialog()
    fun begin() {
        if (vm.hasMicPermission()) vm.startCall() else micPerm.launch(Manifest.permission.RECORD_AUDIO)
    }

    val orbState = when (state) {
        V9LiveState.Listening -> CharState.Listening
        V9LiveState.Speaking -> CharState.Speaking
        V9LiveState.Thinking, V9LiveState.Connecting -> CharState.Thinking
        V9LiveState.Error -> CharState.Error
        else -> CharState.Idle
    }
    val statusText = when {
        !inCall && state == V9LiveState.Idle -> "Ready to call"
        state == V9LiveState.Connecting -> "Connecting…"
        state == V9LiveState.Listening -> "BADSHAH AI is listening…"
        state == V9LiveState.Thinking -> "BADSHAH AI is thinking…"
        state == V9LiveState.Speaking -> "BADSHAH AI is speaking…"
        state == V9LiveState.Connected -> "Connected"
        state == V9LiveState.Error -> "Live voice stopped"
        else -> "Ready to call"
    }

    Column(
        Modifier.fillMaxSize().background(V9.BgGradient).statusBarsPadding().navigationBarsPadding(),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "BADSHAH AI", Modifier.weight(1f).padding(start = 8.dp),
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = V9.Ink,
            )
            IconButton(onBack) { Icon(Icons.Default.KeyboardArrowDown, "Minimize", tint = V9.Ink) }
        }

        error?.let { e -> V9ErrorCard(e, vm::dismissError) }

        Spacer(Modifier.weight(0.6f))
        // Antigravity (AG-A3/P1): orb + locked portrait float together
        // ±4dp, 3.0s — the float is on the Box (agFloat above), so the
        // orb itself gets no second float (one float only).
        // Wave 2 (2026-12-03): Earth globe — V9RedOrb deleted.
        Box(Modifier.fillMaxWidth().agFloat(4f), contentAlignment = Alignment.Center) {
            // QA-FIX F10/F13: the orb takes the live feeling style
            // (callOrbStyle above) and the REAL low-power source
            // (vm.lowPower = SecureStore.lowPower, the same store the
            // floating orb reads — spec §3.4 freeze). The old
            // lowPower=false hardcode never took the freeze.
            VoiceOrb(
                orbState, level, vm.lowPower, Modifier.size(240.dp),
                pulseMs = callOrbStyle.pulseMs,
                feelingColor = callOrbStyle.color,
                energy = callOrbStyle.energy,
            )
            // Locked call portrait (Face Lock) inside the orb.
            Image(
                painterResource(R.drawable.badshah_portrait), "BADSHAH",
                Modifier.size(110.dp).clip(CircleShape), contentScale = ContentScale.Crop,
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            if (inCall) formatDuration(seconds) else statusText,
            Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = V9.Ink,
        )
        if (inCall) {
            Text(statusText, Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = V9.Mut, style = MaterialTheme.typography.bodyMedium)
        }
        // Call waves v2: 5 bars a side, solid blue V9.Blue (#1D5DDF) + glow.
        // (QA-FIX F11: the old comment said solid red #FF2E45 — the bars
        // are V9Waveform, which draws V9.Blue; comment corrected, no
        // behaviour change.)
        if (state == V9LiveState.Speaking || state == V9LiveState.Listening) {
            Box(Modifier.fillMaxWidth().padding(top = 14.dp), contentAlignment = Alignment.Center) {
                V9Waveform(level, speaking = state == V9LiveState.Speaking)
            }
        }

        // Live transcript panel (newest slides up).
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            state = listState, verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(vertical = 6.dp),
        ) {
            if (transcript.isEmpty()) {
                item {
                    Text(
                        if (inCall) "Listening…" else "Tap Start call, then speak. Say \"bas hogaya\" when you are done — it ends the call and turns Live off.",
                        Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                        color = V9.Mut, style = MaterialTheme.typography.bodyMedium,
                        fontSize = (16 * fontScale).sp,
                    )
                }
            }
            items(transcript) { line ->
                val mine = line.role == "user"
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                    Text(
                        (if (mine) "You: " else if (line.role == "system") "" else "BADSHAH: ") + line.text,
                        Modifier.clip(RoundedCornerShape(14.dp))
                            .background(if (mine) V9.Blue.copy(alpha = 0.12f) else V9.Panel)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        color = V9.Ink, style = MaterialTheme.typography.bodyMedium,
                        fontSize = (16 * fontScale).sp,
                    )
                }
            }
        }

        // In-call Awareness camera (APK-DESIGN §5.1): OFF by default.
        V9Card(Modifier.padding(horizontal = 12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (cameraOn) Icons.Default.Videocam else Icons.Default.VideocamOff, null, tint = V9.Blue, modifier = Modifier.size(20.dp))
                    Text(
                        " Awareness camera — " + if (cameraOn) "Seeing · ${if (cameraFront) "front" else "rear"} camera" else "Off",
                        Modifier.weight(1f), color = V9.Ink, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                    )
                    Switch(
                        cameraOn, { vm.toggleCamera() },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = V9.Blue, uncheckedTrackColor = V9.Panel2),
                    )
                }
                if (cameraOn) {
                    Text(
                        // Wired (Integration, Team A): the AwarenessCamera engine
                        // streams frames to the Live call only while Awareness
                        // is ON and a call is live. visionState comes from the
                        // camera itself, not the stored preference.
                        when (visionState) {
                            "seeing" -> "Seeing · ${if (cameraFront) "front" else "rear"} camera — frames go to the Live call only while Awareness is on."
                            "starting" -> "Camera is starting…"
                            "failed" -> visionError ?: "Camera could not start."
                            else -> "Camera is off."
                        },
                        color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledIconButton(
                            { vm.switchCamera() },
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = V9.Panel2, contentColor = V9.Ink),
                        ) { Icon(Icons.Default.Cameraswitch, "Switch camera") }
                        Text(
                            if (cameraFront) "Front camera" else "Rear camera",
                            color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    }
                } else {
                    Text("Camera is off. Turn it on only when you want BADSHAH AI to see you or the world around you.", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                }
                // Boss-recognition presence check (§5.5): reported, never gating.
                bossNote?.let {
                    Text(it, color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // Text fallback + controls row.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                text, { text = it }, Modifier.weight(1f),
                placeholder = { Text("Type instead of speaking…", color = V9.Mut2) },
                singleLine = true, shape = RoundedCornerShape(24.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = V9.Panel, unfocusedContainerColor = V9.Panel,
                    focusedBorderColor = V9.Line2, unfocusedBorderColor = V9.Line,
                    focusedTextColor = V9.Ink, unfocusedTextColor = V9.Ink, cursorColor = V9.Blue,
                ),
            )
            FilledIconButton(
                { if (text.isNotBlank()) { vm.sendText(text); text = "" } },
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = V9.Blue, contentColor = Color.White),
            ) { Icon(Icons.Default.Send, "Send") }
        }
        Row(
            Modifier.fillMaxWidth().padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Top,
        ) {
            V9CallControl(if (muted) Icons.Default.MicOff else Icons.Default.Mic, if (muted) "Unmute" else "Mute", V9.Panel2) { vm.toggleMute() }
            if (!inCall) {
                V9CallControl(Icons.Default.CallEnd, "Start call", V9.Blue, big = true) { begin() }
            } else {
                V9CallControl(Icons.Default.CallEnd, "End", V9.Red, big = true) { vm.endCall(); onBack() }
            }
            V9CallControl(
                if (speakerOn) Icons.Default.VolumeUp else Icons.Default.VolumeOff,
                if (speakerOn) "Speaker on" else "Speaker off", V9.Panel2,
            ) { vm.toggleSpeaker() }
        }
        Text(
            "Say \"bas hogaya\" to end the call and turn Live off.",
            Modifier.fillMaxWidth().padding(bottom = 4.dp), textAlign = TextAlign.Center,
            color = V9.Mut2, style = MaterialTheme.typography.bodySmall,
        )
        V9BottomNav(V9Routes.A2_CALL, onNavigate)
    }
}

@Composable
private fun V9CallControl(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, bg: Color, big: Boolean = false, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FilledIconButton(
            onClick, Modifier.size(if (big) 72.dp else 60.dp),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = bg, contentColor = Color.White),
            shape = CircleShape,
        ) { Icon(icon, label, Modifier.size(if (big) 30.dp else 24.dp)) }
        Text(label, style = MaterialTheme.typography.bodySmall, color = V9.Mut)
    }
}
