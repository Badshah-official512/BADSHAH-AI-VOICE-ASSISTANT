package dev.pages.badshah222ai.features.chat

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import dev.pages.badshah222ai.R
import dev.pages.badshah222ai.core.EnginePrefs
import dev.pages.badshah222ai.domain.ChatMessage
import dev.pages.badshah222ai.features.home.HomeViewModel
import dev.pages.badshah222ai.features.settings.V9Prefs
import dev.pages.badshah222ai.features.v9.AskBadshahPill
import dev.pages.badshah222ai.features.v9.V9
import dev.pages.badshah222ai.features.v9.V9BottomNav
import dev.pages.badshah222ai.features.v9.V9ErrorCard
import dev.pages.badshah222ai.features.v9.V9OrbState
import dev.pages.badshah222ai.features.v9.V9RedOrb
import dev.pages.badshah222ai.features.v9.V9Routes
import dev.pages.badshah222ai.ui.character.CharState

/**
 * A1 — AI Chat (app home). APK-DESIGN §3 A1.
 * The app opens here: no chats-list home, no loading screen.
 * Reuses the proven v8.0 [HomeViewModel] chat engine (messages / send /
 * listen / replay) and re-skins it in Royal Red. The "Ask BADSHAH AI"
 * pill is kept EXACTLY as approved (see V9Theme.AskBadshahPill).
 * Pinterest ref: F4 Futuristic Dark Mode UI
 * https://www.pinterest.com/pin/996280748848008202/
 * + Chat interface design IDEA
 * https://www.pinterest.com/ideas/chat-interface-design/931637008721/
 */
const val ROUTE_A1_CHAT = V9Routes.A1_CHAT

@Composable
fun ChatScreenV9(home: HomeViewModel, onNavigate: (String) -> Unit, onVoice: () -> Unit) {
    val ctx = LocalContext.current
    // A15 font-size setting (V9Prefs.fontScale, 0.85–1.30): message text
    // renders at this scale. Read once per composition.
    val fontScale = remember { V9Prefs(ctx.applicationContext as Application).fontScale }
    // Proactive items (Team C): the newest item is shown in the greeting
    // while the chat is empty (A1 greeting / A11 briefing read the same
    // store). Items are plain strings in EnginePrefs.proactiveItemsJson.
    val proactiveItem: String? = remember {
        runCatching {
            val arr = org.json.JSONArray(EnginePrefs(ctx).proactiveItemsJson)
            if (arr.length() > 0) arr.optString(0) else null
        }.getOrNull()
    }
    val clipboard = LocalClipboardManager.current
    val state by home.charState.collectAsState()
    val level by home.micLevel.collectAsState()
    val messages by home.messages.collectAsState()
    val error by home.error.collectAsState()
    val partial by home.partial.collectAsState()
    var text by remember { mutableStateOf("") }
    var composerFocused by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) { if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex) }

    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) home.startListening() else home.status.value = "Microphone permission denied. Open Permissions to enable it."
    }
    fun mic() {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) home.startListening()
        else micPerm.launch(Manifest.permission.RECORD_AUDIO)
    }

    Column(
        Modifier.fillMaxSize().background(V9.Bg0).statusBarsPadding().navigationBarsPadding().imePadding(),
    ) {
        // Top bar: ribbon-B avatar (Face Lock — BADSHAH's portrait), name, online dot, call button.
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(
                painterResource(R.drawable.badshah_portrait), "BADSHAH",
                Modifier.size(42.dp).clip(CircleShape), contentScale = ContentScale.Crop,
            )
            Column(Modifier.padding(start = 10.dp).weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("BADSHAH AI", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, color = V9.Ink)
                    Icon(Icons.Default.Star, "Premium", tint = V9.Gold, modifier = Modifier.size(16.dp).padding(start = 4.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(V9.Green))
                    Text(" Online", style = MaterialTheme.typography.bodySmall, color = V9.Mut)
                }
            }
            IconButton({ home.newChat() }) { Icon(Icons.Default.Add, "New chat", tint = V9.Ink) }
            IconButton(onVoice) { Icon(Icons.Default.Call, "Voice call", tint = V9.Red2) }
        }

        error?.let { e ->
            V9ErrorCard(e, home::dismissError)
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            state = listState, verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 10.dp),
        ) {
            if (messages.isEmpty()) {
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(top = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        V9RedOrb(
                            when (state) {
                                CharState.Listening -> V9OrbState.Listening
                                CharState.Speaking -> V9OrbState.Speaking
                                CharState.Thinking, CharState.Working -> V9OrbState.Thinking
                                else -> V9OrbState.Idle
                            },
                            level, Modifier.size(120.dp),
                        )
                        // Greeting bubble with crown.
                        Row(
                            Modifier.clip(RoundedCornerShape(16.dp)).background(V9.Panel)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.Star, "Crown", tint = V9.Gold, modifier = Modifier.size(18.dp))
                            Text(
                                " Good morning, Boss. I am ready — ask me anything, or tap the mic and speak.",
                                color = V9.Ink, style = MaterialTheme.typography.bodyMedium,
                                fontSize = (16 * fontScale).sp,
                            )
                        }
                        Text("Ask me anything, or tap the mic and speak.", color = V9.Mut, style = MaterialTheme.typography.bodyMedium, fontSize = (16 * fontScale).sp)
                        // Newest proactive item (A21), shown only while the
                        // chat is empty — something the engine noticed.
                        proactiveItem?.let {
                            Text(
                                it,
                                color = V9.Gold, style = MaterialTheme.typography.bodySmall,
                                fontSize = (13 * fontScale).sp,
                            )
                        }
                    }
                }
            }
            items(messages.takeLast(60)) { m -> V9MessageBubble(m, home, clipboard, fontScale) }
            if (partial.isNotBlank()) {
                item {
                    Text("You: $partial", color = V9.Red2, style = MaterialTheme.typography.bodyMedium, fontSize = (16 * fontScale).sp, modifier = Modifier.padding(start = 4.dp))
                }
            }
            if (state == CharState.Thinking || state == CharState.Working) {
                item { Text("BADSHAH AI is thinking…", color = V9.Mut, style = MaterialTheme.typography.bodyMedium, fontSize = (16 * fontScale).sp, modifier = Modifier.padding(start = 4.dp)) }
            }
        }

        // Screen-share affordance (APK-DESIGN §5.2): "let me look at your screen".
        // Wired (Integration, Team A): opens Screen Watch (A12), where the
        // user grants MediaProjection and starts the share.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                .clickable { onNavigate(V9Routes.A12_WATCH) },
            horizontalArrangement = Arrangement.Center,
        ) {
            Row(
                Modifier.clip(RoundedCornerShape(20.dp)).background(V9.Panel)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Visibility, null, tint = V9.Red2, modifier = Modifier.size(16.dp))
                Text(
                    " Let me look at your screen", color = V9.Mut,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }

        // "Ask BADSHAH AI" pill — kept exactly as approved.
        Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
            AskBadshahPill(
                level = level,
                onMic = { if (state == CharState.Listening) home.stopListening() else mic() },
                onKeyboard = { composerFocused = true },
                status = when (state) {
                    CharState.Listening -> "Listening…"
                    CharState.Speaking -> "Speaking…"
                    CharState.Thinking, CharState.Working -> "Thinking…"
                    else -> "Tap to talk"
                },
            )
        }

        // Composer: text field + mic + send.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                text, { text = it }, Modifier.weight(1f),
                placeholder = { Text("Message BADSHAH…", color = V9.Mut2) },
                maxLines = 4, shape = RoundedCornerShape(26.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = V9.Panel, unfocusedContainerColor = V9.Panel,
                    focusedBorderColor = V9.Line2, unfocusedBorderColor = V9.Line,
                    focusedTextColor = V9.Ink, unfocusedTextColor = V9.Ink, cursorColor = V9.Red2,
                ),
            )
            IconButton({ if (state == CharState.Listening) home.stopListening() else mic() }) {
                Icon(
                    if (state == CharState.Listening) Icons.Default.Stop else Icons.Default.Mic,
                    "Voice input", tint = if (state == CharState.Listening) V9.Green else V9.Red2,
                )
            }
            FilledIconButton(
                { if (text.isNotBlank()) { home.send(text); text = "" } },
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = V9.Red, contentColor = Color.White),
            ) { Icon(Icons.Default.Send, "Send") }
        }
        if (composerFocused) {
            // Keyboard-focus hint: the pill's keyboard button focuses the composer.
            LaunchedEffect(Unit) { composerFocused = false }
        }

        V9BottomNav(V9Routes.A1_CHAT, onNavigate)
    }
}

@Composable
private fun V9MessageBubble(m: ChatMessage, vm: HomeViewModel, clipboard: androidx.compose.ui.platform.ClipboardManager, fontScale: Float = 1.0f) {
    val mine = m.role == "user"
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top,
    ) {
        if (!mine) {
            Image(
                painterResource(R.drawable.badshah_portrait), "BADSHAH",
                Modifier.padding(end = 6.dp, top = 2.dp).size(26.dp).clip(CircleShape),
                contentScale = ContentScale.Crop,
            )
        }
        Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
            Box(
                Modifier.widthIn(max = 300.dp)
                    .then(
                        if (mine) Modifier.background(
                            Brush.horizontalGradient(listOf(V9.RedDeep, V9.Red)),
                            RoundedCornerShape(
                                topStart = 18.dp, topEnd = 18.dp,
                                bottomStart = if (mine) 18.dp else 4.dp, bottomEnd = if (mine) 4.dp else 18.dp,
                            ),
                        ) else Modifier.background(
                            V9.Panel,
                            RoundedCornerShape(
                                topStart = 18.dp, topEnd = 18.dp,
                                bottomStart = if (mine) 18.dp else 4.dp, bottomEnd = if (mine) 4.dp else 18.dp,
                            ),
                        ),
                    )
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            ) { Text(m.content, style = MaterialTheme.typography.bodyMedium, fontSize = (16 * fontScale).sp, color = Color.White) }
            if (!mine) {
                Row {
                    IconButton({ clipboard.setText(AnnotatedString(m.content)) }, Modifier.size(32.dp)) {
                        Icon(Icons.Default.ContentCopy, "Copy", Modifier.size(16.dp), tint = V9.Mut)
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(2.dp))
}
