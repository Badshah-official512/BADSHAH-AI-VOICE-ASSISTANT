package dev.pages.badshah222ai.features.settings

import android.app.Application
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.firebase.auth.FirebaseAuth
import dev.pages.badshah222ai.BadshahApp
import dev.pages.badshah222ai.core.EnginePrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// A19 — Settings: Data Controls (APK-DESIGN §3, §5.3, §7.6).
// Memory sync: only memory ROWS (text) sync, to the user's OWN rows under
// owner-only RLS, behind this switch (default ON when signed in).
// "Forget everything" deletes on-device data NOW and attempts the Supabase
// delete through MemoryStore + the sync repository (wired in the
// integration pass) — the result is reported honestly, never assumed.
// Privacy Policy: https://badshah222-ai.pages.dev/legal/privacy.html
// (the website build output carries legal/privacy.html).

const val ROUTE_A19_DATA_CONTROLS = "a19_data_controls"
const val V9_PRIVACY_URL = "https://badshah222-ai.pages.dev/legal/privacy.html"

class DataControlsViewModelV9(app: Application) : V9SettingsViewModel(app) {
    private val container = (app as BadshahApp).container
    private val enginePrefs = EnginePrefs(app)
    // Wired (Integration, Team A): real Supabase memory rows via SupabaseApi.
    private val memorySyncRepo: MemorySyncRepository = RealMemorySyncRepository(container.cloud)
    private val storageRepo = RealStorageRepository(appCtx)

    private val _memorySync = MutableStateFlow(prefs.memorySync)
    val memorySync: StateFlow<Boolean> = _memorySync
    private val _usage = MutableStateFlow(storageRepo.usage())
    val usage: StateFlow<RealStorageRepository.Usage> = _usage
    val msg = UiMsg()

    fun refreshUsage() {
        _usage.value = storageRepo.usage()
    }

    fun setMemorySync(on: Boolean) {
        prefs.memorySync = on
        // Dual-write: MemoryStore reads EnginePrefs.memorySync.
        enginePrefs.memorySync = on
        _memorySync.value = on
    }

    /** REAL export: on-device chats + v9 settings as JSON, PLUS the
     *  signed-in account's Supabase memory rows ("account_memories",
     *  latest 100) when they load. Shared as text. */
    fun exportMyData(ctx: android.content.Context) = viewModelScope.launch {
        val json = withContext(Dispatchers.IO) { buildLocalExportJson(includeChats = true) }
        val remote = runCatching { memorySyncRepo.exportMemoriesJson() }.getOrNull()
        val root = runCatching { JSONObject(json) }.getOrNull()
        if (root != null && remote != null) {
            root.put("account_memories", runCatching { JSONArray(remote) }.getOrDefault(JSONArray()))
        }
        shareText(ctx, "BADSHAH AI — my data export", root?.toString(2) ?: json)
        msg.ok(
            if (remote != null) "Export shared. It holds your on-device chats and settings, plus your account's memory rows from Supabase."
            else "Export shared. It holds your on-device chats and settings. Your Supabase memory rows could not be loaded — sign in and try again.",
        )
    }

    /** REAL local chat-history download: on-device chats as JSON, shared as text. */
    fun downloadChatHistory(ctx: android.content.Context) = viewModelScope.launch {
        val json = withContext(Dispatchers.IO) { buildLocalExportJson(includeChats = true, chatsOnly = true) }
        shareText(ctx, "BADSHAH AI — chat history", json)
        msg.ok("Chat history shared as JSON.")
    }

    private fun buildLocalExportJson(includeChats: Boolean, chatsOnly: Boolean = false): String {
        val root = JSONObject()
        root.put("app", "BADSHAH AI")
        root.put("exported_at", System.currentTimeMillis())
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        root.put("user_id", uid ?: JSONObject.NULL)
        if (includeChats && uid != null) {
            val msgs = container.chats.load(uid)
            val arr = JSONArray()
            msgs.forEach { m ->
                arr.put(JSONObject().put("role", m.role).put("content", m.content).put("time", m.timeMs))
            }
            root.put("chats", arr)
        }
        if (!chatsOnly) {
            val s = JSONObject()
            s.put("font_scale", prefs.fontScale)
            s.put("chat_background", prefs.chatBackground)
            s.put("orb_style", prefs.orbStyle)
            s.put("interface_language", prefs.interfaceLanguage)
            s.put("voice_languages", JSONArray(prefs.voiceLanguages))
            s.put("memory_sync", prefs.memorySync)
            s.put("offline_mode", prefs.offlineMode)
            root.put("settings", s)
        }
        return root.toString(2)
    }

    private fun shareText(ctx: android.content.Context, title: String, text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, text)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(Intent.createChooser(intent, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Two-step "Forget everything": deletes on-device data now (chats,
     *  MemoryStore encrypted file + its Supabase rows attempt) and the
     *  Supabase delete through the sync repository, reported honestly. */
    fun forgetEverything() = viewModelScope.launch {
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        withContext(Dispatchers.IO) {
            if (uid != null) container.chats.clear(uid)
            prefs.clearAll()
        }
        // MemoryStore.forgetEverything() wipes the encrypted on-device
        // store and attempts the remote delete itself (fire-and-forget);
        // the repository call below is the awaited one the message reports.
        container.memoryStore.forgetEverything()
        val remoteOk = runCatching { memorySyncRepo.deleteAllRemoteMemories() }.getOrDefault(false)
        _memorySync.value = prefs.memorySync
        refreshUsage()
        if (remoteOk) {
            msg.ok("Everything is deleted — on this phone and in your account.")
        } else {
            msg.err("On-device data is deleted. Your account rows in Supabase could not be deleted — check you are signed in and try again, or ask support.")
        }
    }
}

@Composable
fun DataControlsScreenV9(onBack: () -> Unit, vm: DataControlsViewModelV9 = viewModel()) {
    val ctx = LocalContext.current
    val sync by vm.memorySync.collectAsState()
    val usage by vm.usage.collectAsState()
    val msg by vm.msg.msg.collectAsState()
    var forgetOpen by remember { mutableStateOf(false) }

    if (forgetOpen) {
        AlertDialog(
            onDismissRequest = { forgetOpen = false },
            title = { Text("Forget everything?", color = V9Ink) },
            text = {
                Text(
                    "This deletes your chats, memories and settings on this phone. Your Supabase account rows are deleted too once the remote delete is wired — right now only the on-device delete is certain. This cannot be undone.",
                    color = V9Mut,
                )
            },
            confirmButton = {
                TextButton({ forgetOpen = false; vm.forgetEverything() }) {
                    Text("Delete everything", color = V9Red2, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = { TextButton({ forgetOpen = false }) { Text("Cancel", color = V9Mut) } },
            containerColor = V9Panel,
        )
    }

    V9SettingsScaffold("Data Controls", onBack) {
        item {
            V9SectionLabel("STORAGE")
            V9Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("On this phone: ", color = V9Mut, fontSize = 13.sp)
                    Text(formatBytes(usage.totalBytes), color = V9Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                // Storage usage bar (real sizes from the app's own dirs).
                val max = maxOf(usage.totalBytes, 1L)
                Column(Modifier.fillMaxWidth()) {
                    androidx.compose.foundation.layout.Box(
                        Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(V9Panel2),
                    ) {
                        androidx.compose.foundation.layout.Box(
                            Modifier
                                .fillMaxWidth((usage.chatsBytes + usage.mediaBytes).toFloat() / max.toFloat())
                                .height(10.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(V9BlueGradient),
                        )
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Text("Chats ${formatBytes(usage.chatsBytes)}", color = V9Mut, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text("Media ${formatBytes(usage.mediaBytes)}", color = V9Mut, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text("Cache ${formatBytes(usage.cacheBytes)}", color = V9Mut, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        item {
            V9SectionLabel("MEMORY SYNC")
            V9Card {
                V9ToggleRow(
                    Icons.Default.Sync, "Sync memories to my account",
                    "Only text memory rows sync, to your own account rows",
                    sync, vm::setMemorySync,
                )
                Text("Retention: 90 days. Older memories are removed automatically.", color = V9Mut, fontSize = 13.sp)
                Text(
                    "What never leaves this phone: contacts, screen text, camera frames, voice-prints, face-prints, screen recordings, your Gemini key.",
                    color = V9Mut, fontSize = 13.sp,
                )
            }
        }
        item {
            V9SectionLabel("YOUR DATA")
            V9Card {
                V9Row(Icons.Default.CloudUpload, "Export my data", "On-device chats + settings as JSON", onClick = { vm.exportMyData(ctx) })
                V9Row(Icons.Default.Download, "Download chat history", "Your on-device chats as JSON", onClick = { vm.downloadChatHistory(ctx) })
                V9RedButton("Forget everything") { forgetOpen = true }
                msg?.let {
                    Text(it.second, color = if (it.first) V9Green else V9Amber, fontSize = 13.sp)
                }
            }
        }
        item {
            V9SectionLabel("PRIVACY")
            V9Card {
                V9Row(
                    Icons.Default.PrivacyTip, "Privacy Policy",
                    "How BADSHAH AI handles your data",
                    onClick = {
                        ctx.startActivity(
                            Intent(Intent.ACTION_VIEW, android.net.Uri.parse(V9_PRIVACY_URL))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    },
                )
                V9NoteCard("Memory saving and screen reading are permission-scoped only — only where you give permission, never everywhere. Awareness camera runs only when you turn it ON.")
            }
        }
    }
}
