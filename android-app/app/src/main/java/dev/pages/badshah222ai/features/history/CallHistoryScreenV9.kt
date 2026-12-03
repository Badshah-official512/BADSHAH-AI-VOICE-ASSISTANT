package dev.pages.badshah222ai.features.history

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pages.badshah222ai.features.v9.V9
import dev.pages.badshah222ai.features.v9.V9BottomNav
import dev.pages.badshah222ai.features.v9.V9Card
import dev.pages.badshah222ai.features.v9.V9EmptyState
import dev.pages.badshah222ai.features.v9.V9PrimaryButton
import dev.pages.badshah222ai.features.v9.V9Routes
import dev.pages.badshah222ai.features.v9.V9SearchField
import dev.pages.badshah222ai.features.v9.V9TopBar
import dev.pages.badshah222ai.features.v9.formatAgo
import dev.pages.badshah222ai.features.v9.formatDuration
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A8 — Call History. APK-DESIGN §3 A8.
 * Past calls with notes/summaries (who promised what, next step).
 * Rows come from the on-device call log written by A2 — never invented.
 * Pinterest ref: Call UI IDEA
 * https://uk.pinterest.com/ideas/call-ui/931794285926/
 * + F3 https://www.pinterest.com/pin/930204498042474816/
 */
const val ROUTE_A8_HISTORY = V9Routes.A8_HISTORY

@Composable
fun CallHistoryScreenV9(onNavigate: (String) -> Unit, onBack: () -> Unit) {
    val vm: CallHistoryViewModelV9 = viewModel()
    val calls by vm.calls.collectAsState()
    val opened by vm.opened.collectAsState()
    var query by remember { mutableStateOf("") }
    val shown = if (query.isBlank()) calls else calls.filter {
        it.summary.contains(query, ignoreCase = true) || it.transcript.contains(query, ignoreCase = true)
    }

    Column(Modifier.fillMaxSize().background(V9.BgGradient).statusBarsPadding().navigationBarsPadding()) {
        V9TopBar("Call History", onBack)
        V9SearchField(query, { query = it }, "Search calls", Modifier.padding(horizontal = 12.dp))
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (shown.isEmpty()) {
                item {
                    V9EmptyState(
                        if (calls.isEmpty()) "No calls yet — your voice calls will appear here after your first call."
                        else "No calls match your search.",
                    )
                }
            }
            items(shown) { call ->
                V9Card(onClick = { vm.open(call) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Call, "Call", tint = V9.Blue)
                        Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Voice call", fontWeight = FontWeight.SemiBold, color = V9.Ink)
                            Text(
                                "${formatDuration(call.durationSeconds)} · ${formatAgo(call.startedAtMs)}",
                                style = MaterialTheme.typography.bodySmall, color = V9.Mut,
                            )
                            Text(call.summary, style = MaterialTheme.typography.bodySmall, color = V9.Mut, maxLines = 2)
                            if (call.note.isNotBlank()) {
                                Text("Note: ${call.note}", style = MaterialTheme.typography.bodySmall, color = V9.Gold, maxLines = 1)
                            }
                        }
                        // Fix pass (2026-12-03): this opens the call detail
                        // dialog (transcript + notes) — it plays NO audio, so
                        // the old "Play summary" label + PlayArrow icon were
                        // a mislabel. Article icon + honest description.
                        IconButton({ vm.open(call) }) { Icon(Icons.Default.Article, "Open call details", tint = V9.Blue) }
                    }
                }
            }
        }
        V9BottomNav(V9Routes.A8_HISTORY, onNavigate)
    }

    opened?.let { call ->
        var note by remember(call.id) { mutableStateOf(call.note) }
        val dateFmt = remember { SimpleDateFormat("EEE, d MMM yyyy · HH:mm", Locale.ENGLISH) }
        AlertDialog(
            onDismissRequest = vm::close,
            title = { Text("Voice call · ${dateFmt.format(Date(call.startedAtMs))}", color = V9.Ink) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Duration: ${formatDuration(call.durationSeconds)}", color = V9.Mut, style = MaterialTheme.typography.bodyMedium)
                    Text("Summary", fontWeight = FontWeight.Bold, color = V9.Ink)
                    Text(call.summary, color = V9.Ink, style = MaterialTheme.typography.bodyMedium)
                    if (call.transcript.isNotBlank()) {
                        Text("Transcript", fontWeight = FontWeight.Bold, color = V9.Ink)
                        Text(call.transcript, color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                    }
                    Text("Your note", fontWeight = FontWeight.Bold, color = V9.Ink)
                    OutlinedTextField(
                        note, { note = it }, Modifier.fillMaxWidth(),
                        placeholder = { Text("What was promised? Next step?", color = V9.Mut2) },
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = V9.Panel, unfocusedContainerColor = V9.Panel,
                            focusedBorderColor = V9.Line2, unfocusedBorderColor = V9.Line,
                            focusedTextColor = V9.Ink, unfocusedTextColor = V9.Ink, cursorColor = V9.Blue,
                        ),
                    )
                    V9PrimaryButton("Call again") { vm.close(); onNavigate(V9Routes.A2_CALL) }
                }
            },
            confirmButton = {
                TextButton({ vm.saveNote(call, note) }) { Text("Save note", color = V9.Blue) }
            },
            dismissButton = {
                Row {
                    IconButton({ vm.delete(call) }) { Icon(Icons.Default.Delete, "Delete call", tint = V9.Red) }
                    TextButton({ vm.close() }) { Text("Close", color = V9.Mut) }
                }
            },
            containerColor = V9.Panel,
        )
    }
}
