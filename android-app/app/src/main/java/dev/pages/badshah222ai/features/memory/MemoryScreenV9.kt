package dev.pages.badshah222ai.features.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pages.badshah222ai.features.v9.V9
import dev.pages.badshah222ai.features.v9.V9BottomNav
import dev.pages.badshah222ai.features.v9.V9Card
import dev.pages.badshah222ai.features.v9.V9EmptyState
import dev.pages.badshah222ai.features.v9.V9Routes
import dev.pages.badshah222ai.features.v9.V9SearchField
import dev.pages.badshah222ai.features.v9.V9SectionTitle
import dev.pages.badshah222ai.features.v9.V9TopBar
import dev.pages.badshah222ai.features.v9.formatAgo

/**
 * A9 — Memory (the personal brain). APK-DESIGN §3 A9 + §5.3.
 * Search, memory cards, "What I have seen" (visual notes, delete per
 * note), timeline, pending-approval queue, add button. "Forget everything"
 * lives in A19 Data Controls, not here.
 * Pinterest ref: Chat interface design IDEA
 * https://www.pinterest.com/ideas/chat-interface-design/931637008721/
 */
const val ROUTE_A9_MEMORY = V9Routes.A9_MEMORY

@Composable
fun MemoryScreenV9(onNavigate: (String) -> Unit, onBack: () -> Unit) {
    val vm: MemoryViewModelV9 = viewModel()
    val items by vm.items.collectAsState()
    val query by vm.query.collectAsState()
    val syncWanted by vm.syncWanted.collectAsState()
    var showAdd by remember { mutableStateOf(false) }
    var showVisualNote by remember { mutableStateOf(false) }

    val q = query.trim()
    val filtered = if (q.isBlank()) items else items.filter {
        it.title.contains(q, ignoreCase = true) || it.detail.contains(q, ignoreCase = true)
    }
    val pending = vm.pending()
    val visuals = vm.visualNotes()
    val approved = filtered.filter { it.approved }

    Column(Modifier.fillMaxSize().background(V9.BgGradient).statusBarsPadding().navigationBarsPadding()) {
        V9TopBar("Memory", onBack)
        V9SearchField(query, { vm.query.value = it }, "Search memories", Modifier.padding(horizontal = 12.dp))
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
            item {
                // Sync switch (APK-DESIGN §5.3): MemoryStore IS the live
                // engine and sync IS wired — the switch controls it.
                V9Card {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Sync memories to my account", color = V9.Ink, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (syncWanted) "On — memories sync to your account. Only memory rows (text) ever sync, to your own rows."
                                else "Off — memories stay on this phone only.",
                                color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Switch(
                            syncWanted, { vm.setSyncWanted(!syncWanted) },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = V9.Blue, uncheckedTrackColor = V9.Panel2),
                        )
                    }
                }
            }
            if (pending.isNotEmpty()) {
                item { V9SectionTitle("Waiting for your approval (${pending.size})") }
                item {
                    Text(
                        "Low-confidence facts wait here. They are never used or synced until you approve them.",
                        color = V9.Amber, style = MaterialTheme.typography.bodySmall,
                    )
                }
                items(pending) { m ->
                    V9Card {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(m.title, color = V9.Ink, fontWeight = FontWeight.SemiBold)
                                Text(m.detail, color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                            }
                            IconButton({ vm.approve(m.id) }) { Icon(Icons.Default.Check, "Approve", tint = V9.Green) }
                            IconButton({ vm.reject(m.id) }) { Icon(Icons.Default.Close, "Reject", tint = V9.Red) }
                        }
                    }
                }
            }
            item { V9SectionTitle("What I have seen (${visuals.size}/20)") }
            item {
                Text(
                    "Visual notes are TEXT descriptions only — the camera frame itself is never saved or synced.",
                    color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                )
            }
            if (visuals.isEmpty()) {
                item { V9EmptyState("Nothing seen yet — ask BADSHAH AI \"what do you see?\" while Screen Watch is on.") }
            } else {
                items(visuals) { m ->
                    V9Card {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Image, null, tint = V9.Blue)
                            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                Text(m.detail, color = V9.Ink, style = MaterialTheme.typography.bodyMedium)
                                Text(formatAgo(m.atMs), color = V9.Mut2, style = MaterialTheme.typography.bodySmall)
                            }
                            IconButton({ vm.delete(m.id) }) { Icon(Icons.Default.Delete, "Delete this note", tint = V9.Red) }
                        }
                    }
                }
            }
            item {
                androidx.compose.material3.OutlinedButton(
                    { showVisualNote = true },
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, V9.Line2),
                    colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = V9.Ink),
                ) { Text("Add a visual note") }
            }
            item { V9SectionTitle("Timeline") }
            if (approved.isEmpty()) {
                item { V9EmptyState("No memories yet — everything BADSHAH AI learns about you will appear here.") }
            } else {
                items(approved) { m -> MemoryCard(m, onDelete = { vm.delete(m.id) }) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.End) {
            FloatingActionButton(
                { showAdd = true },
                containerColor = V9.Blue, contentColor = Color.White,
            ) { Icon(Icons.Default.Add, "Add memory") }
        }
        V9BottomNav(V9Routes.A9_MEMORY, onNavigate)
    }

    if (showAdd) {
        var title by remember { mutableStateOf("") }
        var detail by remember { mutableStateOf("") }
        var kind by remember { mutableStateOf(MemoryKind.Fact) }
        var lowConfidence by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Add memory", color = V9.Ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Wave 2 (A2): the 4 kind buttons shared one Row with no
                    // weight, so they squeezed at 360dp. weight(1f) each +
                    // maxLines(1) keeps Person / Promise / Mood / Fact on one
                    // even row at any phone width.
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(MemoryKind.Person, MemoryKind.Promise, MemoryKind.Mood, MemoryKind.Fact).forEach { k ->
                            TextButton({ kind = k }, Modifier.weight(1f)) {
                                Text(k.name, maxLines = 1, color = if (kind == k) V9.Blue else V9.Mut, fontWeight = if (kind == k) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }
                    OutlinedTextField(
                        title, { title = it }, Modifier.fillMaxWidth(),
                        label = { Text("Title", color = V9.Mut) }, singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = V9.Panel, unfocusedContainerColor = V9.Panel,
                            focusedBorderColor = V9.Line2, unfocusedBorderColor = V9.Line,
                            focusedTextColor = V9.Ink, unfocusedTextColor = V9.Ink, cursorColor = V9.Blue,
                        ),
                    )
                    OutlinedTextField(
                        detail, { detail = it }, Modifier.fillMaxWidth(),
                        label = { Text("Detail", color = V9.Mut) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = V9.Panel, unfocusedContainerColor = V9.Panel,
                            focusedBorderColor = V9.Line2, unfocusedBorderColor = V9.Line,
                            focusedTextColor = V9.Ink, unfocusedTextColor = V9.Ink, cursorColor = V9.Blue,
                        ),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(
                            lowConfidence, { lowConfidence = !lowConfidence },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = V9.Amber, uncheckedTrackColor = V9.Panel2),
                        )
                        Text(" Not sure about this — hold for approval", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton({
                    vm.addMemory(kind, title, detail, lowConfidence)
                    showAdd = false
                }) { Text("Save", color = V9.Blue) }
            },
            dismissButton = { TextButton({ showAdd = false }) { Text("Cancel", color = V9.Mut) } },
            containerColor = V9.Panel,
        )
    }

    if (showVisualNote) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showVisualNote = false },
            title = { Text("Add a visual note", color = V9.Ink) },
            text = {
                OutlinedTextField(
                    text, { text = it }, Modifier.fillMaxWidth(),
                    label = { Text("What was seen? (text only)", color = V9.Mut) },
                    placeholder = { Text("Saw: a red car on Main Bazaar road, 3:40 pm", color = V9.Mut2) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = V9.Panel, unfocusedContainerColor = V9.Panel,
                        focusedBorderColor = V9.Line2, unfocusedBorderColor = V9.Line,
                        focusedTextColor = V9.Ink, unfocusedTextColor = V9.Ink, cursorColor = V9.Blue,
                    ),
                )
            },
            confirmButton = {
                TextButton({
                    vm.addVisualNote(text)
                    showVisualNote = false
                }) { Text("Save note", color = V9.Blue) }
            },
            dismissButton = { TextButton({ showVisualNote = false }) { Text("Cancel", color = V9.Mut) } },
            containerColor = V9.Panel,
        )
    }
}

@Composable
private fun MemoryCard(m: MemoryItem, onDelete: () -> Unit) {
    V9Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                when (m.kind) {
                    MemoryKind.Person -> Icons.Default.Person
                    MemoryKind.Promise -> Icons.Default.Star
                    MemoryKind.Photo -> Icons.Default.Image
                    MemoryKind.Mood -> Icons.Default.Favorite
                    MemoryKind.Fact -> Icons.Default.Check
                },
                null, tint = V9.Blue,
            )
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(m.title, color = V9.Ink, fontWeight = FontWeight.SemiBold)
                    if (m.superseded) {
                        Text("  · superseded", color = V9.Mut2, style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (m.detail.isNotBlank()) Text(m.detail, color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                Text("${m.kind.name} · ${formatAgo(m.atMs)}", color = V9.Mut2, style = MaterialTheme.typography.bodySmall)
            }
            IconButton(onDelete) { Icon(Icons.Default.Delete, "Delete", tint = V9.Red) }
        }
    }
}
