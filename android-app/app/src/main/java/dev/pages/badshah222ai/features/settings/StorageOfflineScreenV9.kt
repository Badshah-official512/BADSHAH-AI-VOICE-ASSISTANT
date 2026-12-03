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
import dev.pages.badshah222ai.data.local.OutboxStore
import dev.pages.badshah222ai.data.local.QueuedMessage
import dev.pages.badshah222ai.data.local.QueuedStatus
import dev.pages.badshah222ai.features.home.HomeViewModel
import dev.pages.badshah222ai.features.v9.formatAgo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// A22 — Settings: Storage & Offline (APK-DESIGN §3, §5.6).
// Storage bar + media list are REAL (read from the app's own dirs).
// Offline mode: the app opens offline and messages queue — the queue
// below is now the REAL outbox (OutboxStore, Feature Gaps pass
// 2026-12-03): messages sent while Offline mode is ON are persisted
// on-device and listed here with their real status. Nothing is ever
// faked with an invented number.

const val ROUTE_A22_STORAGE_OFFLINE = "a22_storage_offline"

class StorageOfflineViewModelV9(app: Application) : V9SettingsViewModel(app) {
    private val storageRepo = RealStorageRepository(appCtx)

    private val _offline = MutableStateFlow(prefs.offlineMode)
    val offline: StateFlow<Boolean> = _offline
    private val _usage = MutableStateFlow(storageRepo.usage())
    val usage: StateFlow<RealStorageRepository.Usage> = _usage
    private val _media = MutableStateFlow(storageRepo.downloadedMedia())
    val media: StateFlow<List<java.io.File>> = _media
    // Queued-message outbox (Feature Gaps pass, 2026-12-03): the REAL
    // persisted queue — OutboxStore, written by HomeViewModel.send()
    // while Offline mode is ON and replayed by flushOutbox(). The count
    // is the number of items actually stored, never an invented number.
    private val outboxStore = OutboxStore(appCtx)
    private val _outbox = MutableStateFlow(outboxStore.list())
    val outbox: StateFlow<List<QueuedMessage>> = _outbox
    private val _queuedCount = MutableStateFlow(0)
    val queuedCount: StateFlow<Int> = _queuedCount

    init { refreshOutbox() }

    fun refreshOutbox() {
        _outbox.value = outboxStore.list()
        _queuedCount.value = _outbox.value.count { it.status == QueuedStatus.QUEUED || it.status == QueuedStatus.FAILED }
    }

    /** Delete one queued message (it will never send). */
    fun deleteQueued(id: String) {
        outboxStore.remove(id)
        refreshOutbox()
    }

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
        // QA-FIX F8: the flush itself lives at the toggle call site below
        // (this ViewModel has no HomeViewModel to call flushOutbox on):
        // flipping Offline mode OFF replays the outbox right away.
    }

    fun refresh() {
        _usage.value = storageRepo.usage()
        _media.value = storageRepo.downloadedMedia()
        refreshRecordings()
        refreshOutbox()
    }

    fun clearCache() = viewModelScope.launch {
        val freed = withContext(Dispatchers.IO) { storageRepo.clearCache() }
        refresh()
        msg.ok("Cache cleared — ${formatBytes(freed)} freed.")
    }
}

@Composable
fun StorageOfflineScreenV9(
    onBack: () -> Unit,
    vm: StorageOfflineViewModelV9 = viewModel(),
    /** The shared chat ViewModel (AppNav) — needed for "Send queued now", which replays the outbox through the real send path. Null when the screen is shown without it; sending then happens on the next chat send instead. */
    homeVm: HomeViewModel? = null,
) {
    val ctx = LocalContext.current
    val offline by vm.offline.collectAsState()
    val usage by vm.usage.collectAsState()
    val media by vm.media.collectAsState()
    val queued by vm.queuedCount.collectAsState()
    val outboxItems by vm.outbox.collectAsState()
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
                }) { Text("Clear cache", color = V9Blue, fontWeight = FontWeight.Bold) }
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
                        Modifier.weight(usage.appBytes.toFloat()).height(12.dp).background(V9BlueDeep),
                    )
                    if (usage.chatsBytes > 0) androidx.compose.foundation.layout.Box(
                        Modifier.weight(usage.chatsBytes.toFloat()).height(12.dp).background(V9Blue),
                    )
                    if (usage.mediaBytes > 0) androidx.compose.foundation.layout.Box(
                        Modifier.weight(usage.mediaBytes.toFloat()).height(12.dp).background(V9BlueBright),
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
                V9BlueButton("Clear cache") { confirmClear = true }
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
                    offline,
                    { v ->
                        vm.setOffline(v)
                        // QA-FIX F8: flipping Offline mode OFF replays the
                        // outbox right away (was: only startup + manual
                        // "Send queued now"). No HomeViewModel here (null)
                        // → the next chat send flushes instead
                        // (HomeViewModel.send, F8).
                        if (!v) homeVm?.flushOutbox { vm.refreshOutbox() }
                    },
                )
                V9Row(Icons.Default.Storage, "Queued messages", "$queued message(s) waiting to send")
                if (outboxItems.isEmpty()) {
                    V9NoteCard("Nothing is queued right now. Messages you send while Offline mode is on are saved here on this phone and sent when you are back online — this list shows the real stored queue, never an invented number.")
                } else {
                    outboxItems.take(20).forEach { item ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(item.text, color = V9Ink, fontSize = 14.sp, maxLines = 2)
                                Text(
                                    "${when (item.status) {
                                        QueuedStatus.QUEUED -> "Queued"
                                        QueuedStatus.SENDING -> "Sending…"
                                        QueuedStatus.FAILED -> "Failed — ${item.error ?: "send failed"}"
                                    }} · ${formatAgo(item.createdAtMs)}",
                                    color = if (item.status == QueuedStatus.FAILED) V9Amber else V9Mut, fontSize = 13.sp,
                                )
                            }
                            IconButton({ vm.deleteQueued(item.id) }) {
                                Icon(Icons.Default.Delete, "Delete queued message", tint = V9Red2)
                            }
                        }
                    }
                    if (outboxItems.size > 20) {
                        Text("…and ${outboxItems.size - 20} more", color = V9Mut, fontSize = 13.sp)
                    }
                    V9BlueButton(
                        "Send queued now",
                        enabled = !offline && queued > 0,
                        onClick = {
                            if (homeVm == null) {
                                vm.msg.err("Open Chat to send queued messages — they also send automatically on your next message.")
                            } else {
                                homeVm.flushOutbox { vm.refreshOutbox() }
                            }
                        },
                    )
                    if (offline) {
                        Text("Turn Offline mode off first — queued messages only send when you are back online.", color = V9Mut, fontSize = 13.sp)
                    }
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
                        color = V9Blue, fontSize = 13.sp,
                    )
                    V9RedButton("Stop recording") {
                        ScreenRecordService.stop(ctx)
                        vm.refreshRecordings()
                    }
                } else {
                    V9BlueButton(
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
