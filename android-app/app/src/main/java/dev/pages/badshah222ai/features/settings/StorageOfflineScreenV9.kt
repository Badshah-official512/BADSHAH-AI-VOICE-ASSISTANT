package dev.pages.badshah222ai.features.settings

import android.app.Activity
import android.app.Application
import android.media.projection.MediaProjectionManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pages.badshah222ai.core.EnginePrefs
import dev.pages.badshah222ai.core.ScreenRecordService
import dev.pages.badshah222ai.core.ScreenRecordings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// A22 — Settings: Storage & Offline (APK-DESIGN §3, §5.6).
// Storage bar + media list are REAL (read from the app's own dirs).
// Offline mode: the app opens offline and messages queue — the queue count
// below is honest: there is NO outbox in the v8.0 code (Integration,
// Team A, verified 2026-12-03), so the count is 0 with the queue
// explained. It is never faked with an invented number; the outbox itself
// is a Fix-pass item (chat team).

const val ROUTE_A22_STORAGE_OFFLINE = "a22_storage_offline"

class StorageOfflineViewModelV9(app: Application) : V9SettingsViewModel(app) {
    private val storageRepo = RealStorageRepository(appCtx)

    private val _offline = MutableStateFlow(prefs.offlineMode)
    val offline: StateFlow<Boolean> = _offline
    private val _usage = MutableStateFlow(storageRepo.usage())
    val usage: StateFlow<RealStorageRepository.Usage> = _usage
    private val _media = MutableStateFlow(storageRepo.downloadedMedia())
    val media: StateFlow<List<java.io.File>> = _media
    // Queued-message outbox (chat team, Fix pass): no outbox exists in
    // v8.0 (Integration, Team A, verified 2026-12-03), so the count is
    // honestly 0 — never an invented number.
    private val _queuedCount = MutableStateFlow(0)
    val queuedCount: StateFlow<Int> = _queuedCount

    // ---- Screen recording (Fix pass, 2026-12-03 — QA G11) ----
    // ScreenRecordService existed with NO UI entry point anywhere. The
    // toggle below wires the previously dead EnginePrefs flag
    // (screenRecordingEnabled, default OFF) to a real Start/Stop on this
    // screen; recordings are MP4s in Movies/BADSHAH, on-device only,
    // never synced. Every session shows Android's own MediaProjection
    // consent dialog — no silent capture, ever.
    private val enginePrefs = EnginePrefs(appCtx)
    private val _recordingOn = MutableStateFlow(enginePrefs.screenRecordingEnabled)
    val recordingOn: StateFlow<Boolean> = _recordingOn
    /** Live recording state from the service (true while recording). */
    val recording: StateFlow<Boolean> = ScreenRecordService.recording
    private val _recordings = MutableStateFlow<List<java.io.File>>(emptyList())
    val recordings: StateFlow<List<java.io.File>> = _recordings

    fun setRecordingOn(v: Boolean) {
        enginePrefs.screenRecordingEnabled = v
        _recordingOn.value = v
        if (!v) {
            ScreenRecordService.stop(appCtx)
            refreshRecordings()
        }
    }

    fun refreshRecordings() {
        _recordings.value = ScreenRecordings.list(appCtx)
    }

    fun deleteRecording(f: java.io.File) {
        ScreenRecordings.delete(f)
        refreshRecordings()
    }
    val msg = UiMsg()

    fun setOffline(v: Boolean) {
        prefs.offlineMode = v
        _offline.value = v
    }

    fun refresh() {
        _usage.value = storageRepo.usage()
        _media.value = storageRepo.downloadedMedia()
        refreshRecordings()
    }

    fun clearCache() = viewModelScope.launch {
        val freed = withContext(Dispatchers.IO) { storageRepo.clearCache() }
        refresh()
        msg.ok("Cache cleared — ${formatBytes(freed)} freed.")
    }
}

@Composable
fun StorageOfflineScreenV9(onBack: () -> Unit, vm: StorageOfflineViewModelV9 = viewModel()) {
    val ctx = LocalContext.current
    val offline by vm.offline.collectAsState()
    val usage by vm.usage.collectAsState()
    val media by vm.media.collectAsState()
    val queued by vm.queuedCount.collectAsState()
    val recordingOn by vm.recordingOn.collectAsState()
    val recording by vm.recording.collectAsState()
    val recordings by vm.recordings.collectAsState()
    val msg by vm.msg.msg.collectAsState()
    var confirmClear by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.refreshRecordings() }

    // MediaProjection consent launcher (Fix pass, 2026-12-03): Android
    // shows the system "Start now?" dialog every session; only an OK
    // result starts the recording.
    val mpm = remember { ctx.getSystemService(MediaProjectionManager::class.java) }
    val recordLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            ScreenRecordService.start(ctx, res.resultCode, res.data!!)
            vm.refreshRecordings()
        }
    }

    if (confirmClear) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear cache?", color = V9Ink) },
            text = { Text("This deletes ${formatBytes(usage.cacheBytes)} of cached files. Your chats and downloads stay.", color = V9Mut) },
            confirmButton = {
                androidx.compose.material3.TextButton({
                    confirmClear = false; vm.clearCache()
                }) { Text("Clear cache", color = V9Red2, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton({ confirmClear = false }) { Text("Cancel", color = V9Mut) }
            },
            containerColor = V9Panel,
        )
    }

    V9SettingsScaffold("Storage & Offline", onBack) {
        item {
            V9SectionLabel("STORAGE")
            V9Card {
                // Segmented bar: App (gold) · Chats (red) · Media (red2) · Cache (muted).
                // Weights are the real byte counts, so the segments are honest.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(12.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(V9Panel2),
                ) {
                    if (usage.appBytes > 0) androidx.compose.foundation.layout.Box(
                        Modifier.weight(usage.appBytes.toFloat()).height(12.dp).background(V9Gold),
                    )
                    if (usage.chatsBytes > 0) androidx.compose.foundation.layout.Box(
                        Modifier.weight(usage.chatsBytes.toFloat()).height(12.dp).background(V9Red),
                    )
                    if (usage.mediaBytes > 0) androidx.compose.foundation.layout.Box(
                        Modifier.weight(usage.mediaBytes.toFloat()).height(12.dp).background(V9Red2),
                    )
                    if (usage.cacheBytes > 0) androidx.compose.foundation.layout.Box(
                        Modifier.weight(usage.cacheBytes.toFloat()).height(12.dp).background(V9Mut2),
                    )
                    if (usage.totalBytes == 0L) androidx.compose.foundation.layout.Box(
                        Modifier.weight(1f).height(12.dp).background(V9Panel2),
                    )
                }
                Column(Modifier.fillMaxWidth()) {
                    listOf(
                        "App" to usage.appBytes,
                        "Chats" to usage.chatsBytes,
                        "Media" to usage.mediaBytes,
                        "Cache" to usage.cacheBytes,
                    ).forEach { (label, bytes) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(label, color = V9Ink, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Text(formatBytes(bytes), color = V9Mut, fontSize = 14.sp)
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Total", color = V9Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text(formatBytes(usage.totalBytes), color = V9Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
                V9RedButton("Clear cache") { confirmClear = true }
                msg?.let {
                    Text(it.second, color = if (it.first) V9Green else V9Amber, fontSize = 13.sp)
                }
            }
        }
        item {
            V9SectionLabel("OFFLINE")
            V9Card {
                V9ToggleRow(
                    Icons.Default.CloudOff, "Offline mode",
                    "Open offline — messages you send queue and go out when you are back online",
                    offline, vm::setOffline,
                )
                V9Row(Icons.Default.Storage, "Queued messages", "$queued message(s) waiting to send")
                if (queued == 0) {
                    V9NoteCard("Nothing is queued right now. The message queue itself is still being built (Fix pass, chat team) — this count will show real queued messages once it lands, never an invented number.")
                }
            }
        }
        item {
            V9SectionLabel("SCREEN RECORDING")
            V9Card {
                V9ToggleRow(
                    Icons.Default.Videocam, "Screen recording",
                    "Record the screen to a video on this phone. Android asks for permission every session.",
                    recordingOn, vm::setRecordingOn,
                )
                if (recording) {
                    Text(
                        "Recording… tap Stop to finish. The notification also stops it.",
                        color = V9Red2, fontSize = 13.sp,
                    )
                    V9RedButton("Stop recording") {
                        ScreenRecordService.stop(ctx)
                        vm.refreshRecordings()
                    }
                } else {
                    V9RedButton(
                        "Start recording",
                        enabled = recordingOn,
                        onClick = { recordLauncher.launch(mpm.createScreenCaptureIntent()) },
                    )
                    if (!recordingOn) {
                        Text("Turn screen recording on first.", color = V9Mut, fontSize = 13.sp)
                    }
                }
                if (recordings.isEmpty()) {
                    Text(
                        "No recordings yet. Recordings stay on this phone and never sync (APK-DESIGN §5.6).",
                        color = V9Mut, fontSize = 13.sp,
                    )
                } else {
                    recordings.take(20).forEach { f ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(f.name, color = V9Ink, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Text(formatBytes(f.length()), color = V9Mut, fontSize = 14.sp)
                            IconButton({ vm.deleteRecording(f) }) {
                                Icon(Icons.Default.Delete, "Delete recording", tint = V9Red2)
                            }
                        }
                    }
                    if (recordings.size > 20) {
                        Text("…and ${recordings.size - 20} more", color = V9Mut, fontSize = 13.sp)
                    }
                }
            }
        }
        item {
            V9SectionLabel("DOWNLOADED MEDIA")
            V9Card {
                if (media.isEmpty()) {
                    V9Row(Icons.Default.Folder, "No downloads yet", "Images and videos you download appear here")
                    Text(
                        "Screen recordings are listed in the Screen Recording section above — they stay on this phone and never sync (APK-DESIGN §5.6).",
                        color = V9Mut, fontSize = 13.sp,
                    )
                } else {
                    media.take(20).forEach { f ->
                        V9Row(Icons.Default.Description, f.name, formatBytes(f.length()))
                    }
                    if (media.size > 20) {
                        Text("…and ${media.size - 20} more", color = V9Mut, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}
