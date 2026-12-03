package dev.pages.badshah222ai.features.briefing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pages.badshah222ai.features.v9.V9
import dev.pages.badshah222ai.features.v9.V9BottomNav
import dev.pages.badshah222ai.features.v9.V9Card
import dev.pages.badshah222ai.features.v9.V9EmptyState
import dev.pages.badshah222ai.features.v9.V9OrbState
import dev.pages.badshah222ai.features.v9.V9PrimaryButton
import dev.pages.badshah222ai.features.v9.V9RedOrb
import dev.pages.badshah222ai.features.v9.V9Routes
import dev.pages.badshah222ai.features.v9.V9SectionTitle
import dev.pages.badshah222ai.features.v9.V9TopBar

/**
 * A11 — Daily Briefing. APK-DESIGN §3 A11.
 * "Good morning, Boss", date + weather card, today list, money strip,
 * gold quote card, Listen button (reads it aloud, red).
 * Pinterest ref: Dashboard dark theme IDEA
 * https://www.pinterest.com/ideas/dashboard-dark-theme/929651995227/
 * + F4 https://www.pinterest.com/pin/996280748848008202/
 */
const val ROUTE_A11_BRIEFING = V9Routes.A11_BRIEFING

@Composable
fun DailyBriefingScreenV9(onNavigate: (String) -> Unit, onBack: () -> Unit) {
    val vm: DailyBriefingViewModelV9 = viewModel()
    val weather by vm.weather.collectAsState()
    val today by vm.todayItems.collectAsState()
    val greeting by vm.greeting.collectAsState()
    val quote by vm.quote.collectAsState()
    val speaking by vm.speaking.collectAsState()
    var newItem by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize().background(V9.Bg0).statusBarsPadding().navigationBarsPadding()) {
        V9TopBar(greeting, onBack)
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
            item {
                Text(vm.dateLine, color = V9.Mut, style = MaterialTheme.typography.bodyMedium)
            }
            item {
                // Date + weather card (orb glow).
                V9Card {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        V9RedOrb(V9OrbState.Idle, 0.2f, Modifier.size(64.dp))
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text("Swabi, Pakistan", color = V9.Ink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                            val tempC = weather.tempC
                            if (tempC != null) {
                                Text("${tempC.toInt()}°C · ${weather.condition}", color = V9.Ink, style = MaterialTheme.typography.bodyLarge)
                            } else {
                                Text(weather.condition, color = V9.Mut, style = MaterialTheme.typography.bodyMedium)
                            }
                            weather.error?.let { Text(it, color = V9.Amber, style = MaterialTheme.typography.bodySmall) }
                        }
                        Icon(Icons.Default.WbSunny, "Weather", tint = V9.Gold, modifier = Modifier.size(28.dp))
                    }
                }
            }
            item { V9SectionTitle("Today") }
            if (today.isEmpty()) {
                item { V9EmptyState("Nothing planned yet — add your first item below.") }
            } else {
                itemsIndexed(today) { index, itemText ->
                    V9Card {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.CheckCircle, null, tint = V9.Red2)
                            Text(itemText, Modifier.weight(1f).padding(start = 10.dp), color = V9.Ink, style = MaterialTheme.typography.bodyMedium)
                            IconButton({ vm.removeToday(index) }) { Icon(Icons.Default.Delete, "Remove", tint = V9.Red) }
                        }
                    }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        newItem, { newItem = it }, Modifier.weight(1f),
                        placeholder = { Text("Add something for today…", color = V9.Mut2) },
                        singleLine = true, shape = RoundedCornerShape(24.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = V9.Panel, unfocusedContainerColor = V9.Panel,
                            focusedBorderColor = V9.Line2, unfocusedBorderColor = V9.Line,
                            focusedTextColor = V9.Ink, unfocusedTextColor = V9.Ink, cursorColor = V9.Red2,
                        ),
                    )
                    IconButton({ if (newItem.isNotBlank()) { vm.addToday(newItem); newItem = "" } }) {
                        Icon(Icons.Default.Add, "Add", tint = V9.Red2)
                    }
                }
            }
            item { V9SectionTitle("Money") }
            item {
                // Money strip: no account is connected, so no amounts are shown.
                V9Card {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Money", color = V9.Ink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "No bank or wallet is connected, so there are no amounts to show. Connect one in Settings to see your money here.",
                            color = V9.Mut, style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            item { V9SectionTitle("One good thought") }
            item {
                // Gold quote card.
                Column(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(V9.Gold.copy(alpha = 0.12f))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Default.Star, null, tint = V9.Gold)
                    Text("\"$quote\"", color = V9.GoldSoft, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                }
            }
            item {
                V9PrimaryButton(
                    if (speaking) "Stop" else "Listen",
                    onClick = { if (speaking) vm.stopListening() else vm.listen() },
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (speaking) Icons.Default.Stop else Icons.Default.VolumeUp,
                        null, tint = V9.Red2, modifier = Modifier.size(18.dp),
                    )
                    Text(
                        if (speaking) " Reading the briefing aloud…" else " Reads the whole briefing aloud",
                        color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        V9BottomNav(V9Routes.A11_BRIEFING, onNavigate)
    }
}
