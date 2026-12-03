package dev.pages.badshah222ai.features.contacts

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Message
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pages.badshah222ai.features.v9.V9
import dev.pages.badshah222ai.features.v9.V9BottomNav
import dev.pages.badshah222ai.features.v9.V9Card
import dev.pages.badshah222ai.features.v9.V9EmptyState
import dev.pages.badshah222ai.features.v9.V9PrimaryButton
import dev.pages.badshah222ai.features.v9.V9Routes
import dev.pages.badshah222ai.features.v9.V9SearchField
import dev.pages.badshah222ai.features.v9.V9TopBar

/**
 * A10 — Contacts & People. APK-DESIGN §3 A10.
 * Search, contact rows, person detail, near-miss "Did you mean…?" card.
 * Contacts NEVER leave the phone (see the ViewModel).
 * Pinterest ref: Creating mobile app interfaces IDEA
 * https://www.pinterest.com/ideas/creating-mobile-app-interfaces/901962555821/
 * + Profile Settings UI pin https://www.pinterest.info/pin/900086675541396958/
 */
const val ROUTE_A10_CONTACTS = V9Routes.A10_CONTACTS

@Composable
fun ContactsScreenV9(onNavigate: (String) -> Unit, onBack: () -> Unit) {
    val vm: ContactsViewModelV9 = viewModel()
    val ctx = LocalContext.current
    val contacts by vm.contacts.collectAsState()
    val query by vm.query.collectAsState()
    val opened by vm.opened.collectAsState()
    val loading by vm.loading.collectAsState()

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) vm.load() else vm.permissionNeeded.value = true
    }
    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            vm.load()
        } else {
            permLauncher.launch(Manifest.permission.READ_CONTACTS)
        }
    }

    val shown = vm.filtered()
    val nearMiss = vm.nearMiss()

    Column(Modifier.fillMaxSize().background(V9.BgGradient).statusBarsPadding().navigationBarsPadding()) {
        V9TopBar("Contacts & People", onBack)
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            V9SearchField(query, { vm.query.value = it }, "Search people", Modifier.weight(1f))
            IconButton({
                // Add person: opens the system contacts editor (on-device).
                val intent = android.content.Intent(android.content.Intent.ACTION_INSERT).apply {
                    type = android.provider.ContactsContract.Contacts.CONTENT_TYPE
                }
                ctx.startActivity(intent)
            }) { Icon(Icons.Default.PersonAdd, "Add person", tint = V9.Blue) }
        }
        Text(
            "Contacts never leave this phone.",
            Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = V9.Mut2, style = MaterialTheme.typography.bodySmall,
        )
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
            if (loading) {
                item { V9EmptyState("Loading contacts…") }
            }
            nearMiss?.let { person ->
                item {
                    V9Card {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Did you mean…?", color = V9.Gold, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                            Text("${person.name} — ${person.number ?: "no number saved"}", color = V9.Ink, style = MaterialTheme.typography.bodyMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton({ vm.open(person) }) { Text("Yes, open", color = V9.Blue) }
                                TextButton({ vm.query.value = person.name }) { Text("Search this name", color = V9.Mut) }
                            }
                        }
                    }
                }
            }
            if (!loading && shown.isEmpty()) {
                item {
                    V9EmptyState(
                        if (contacts.isEmpty()) "No contacts found — allow contacts permission to see your people here."
                        else "No one matches your search.",
                    )
                }
            }
            items(shown) { person ->
                V9Card(onClick = { vm.open(person) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Person, null, tint = V9.Blue)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(person.name, color = V9.Ink, fontWeight = FontWeight.SemiBold)
                            Text(person.number ?: "No number saved", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton({ vm.dial(person) }) { Icon(Icons.Default.Call, "Call", tint = V9.Blue) }
                    }
                }
            }
        }
        V9BottomNav(V9Routes.A10_CONTACTS, onNavigate)
    }

    opened?.let { person ->
        val saved = remember(person.id) { vm.notesFor(person) }
        var notes by remember(person.id) { mutableStateOf(saved.notes) }
        var promises by remember(person.id) { mutableStateOf(saved.promises) }
        AlertDialog(
            onDismissRequest = vm::close,
            title = { Text(person.name, color = V9.Ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(person.number ?: "No number saved", color = V9.Mut, style = MaterialTheme.typography.bodyMedium)
                    Text("Notes", fontWeight = FontWeight.Bold, color = V9.Ink)
                    OutlinedTextField(
                        notes, { notes = it }, Modifier.fillMaxWidth(),
                        placeholder = { Text("First meeting, likes, dues…", color = V9.Mut2) },
                        colors = textFieldColors(),
                    )
                    Text("Promises", fontWeight = FontWeight.Bold, color = V9.Ink)
                    OutlinedTextField(
                        promises, { promises = it }, Modifier.fillMaxWidth(),
                        placeholder = { Text("What was promised?", color = V9.Mut2) },
                        colors = textFieldColors(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        V9PrimaryButton("Call", Modifier.weight(1f), onClick = { vm.dial(person) })
                        V9PrimaryButton("Message", Modifier.weight(1f), onClick = { vm.message(person) })
                    }
                }
            },
            confirmButton = {
                TextButton({
                    vm.saveNotes(person, PersonNotes(notes, promises))
                    vm.close()
                }) { Text("Save", color = V9.Blue) }
            },
            dismissButton = { TextButton({ vm.close() }) { Text("Close", color = V9.Mut) } },
            containerColor = V9.Panel,
        )
    }
}

@Composable
private fun textFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = V9.Panel, unfocusedContainerColor = V9.Panel,
    focusedBorderColor = V9.Line2, unfocusedBorderColor = V9.Line,
    focusedTextColor = V9.Ink, unfocusedTextColor = V9.Ink, cursorColor = V9.Blue,
)
