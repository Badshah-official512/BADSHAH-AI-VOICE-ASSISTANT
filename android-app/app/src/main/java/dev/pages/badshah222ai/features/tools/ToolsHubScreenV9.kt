package dev.pages.badshah222ai.features.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pages.badshah222ai.features.v9.V9
import dev.pages.badshah222ai.features.v9.V9BottomNav
import dev.pages.badshah222ai.features.v9.V9Card
import dev.pages.badshah222ai.features.v9.V9Chip
import dev.pages.badshah222ai.features.v9.V9EmptyState
import dev.pages.badshah222ai.features.v9.V9Routes
import dev.pages.badshah222ai.features.v9.V9SearchField
import dev.pages.badshah222ai.features.v9.V9SectionTitle
import dev.pages.badshah222ai.features.v9.V9TopBar

/**
 * A5 — Tools Hub. APK-DESIGN §3 A5.
 * Search, category chips, 2-col tool grid, most-used rail, detail sheet.
 * Pinterest ref: Web app IDEA
 * https://www.pinterest.com/ideas/web-app/955228872343/
 * + Software website design IDEA
 * https://www.pinterest.com/ideas/software-website-design/941003378512/
 */
const val ROUTE_A5_TOOLS = V9Routes.A5_TOOLS

@Composable
fun ToolsHubScreenV9(onNavigate: (String) -> Unit, onBack: () -> Unit) {
    val vm: ToolsHubViewModelV9 = viewModel()
    val query by vm.query.collectAsState()
    val category by vm.category.collectAsState()
    val opened by vm.opened.collectAsState()
    val shown = vm.filtered()
    val mostUsed = vm.mostUsed()

    Column(Modifier.fillMaxSize().background(V9.Bg0).statusBarsPadding().navigationBarsPadding()) {
        V9TopBar("Tools Hub", onBack)
        V9SearchField(query, { vm.query.value = it }, "Search tools", Modifier.padding(horizontal = 12.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            vm.categories.forEach { c -> V9Chip(category == c, c) { vm.category.value = c } }
        }
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
            item {
                V9SectionTitle("Most used")
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    mostUsed.forEach { tool ->
                        V9Card(
                            modifier = Modifier.size(width = 150.dp, height = 112.dp),
                            fillWidth = false,
                            onClick = { vm.recordUse(tool); vm.open(tool) },
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Default.AutoAwesome, null, tint = V9.Gold, modifier = Modifier.size(20.dp))
                                Text(tool.name, color = V9.Ink, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                Text(tool.use, color = V9.Mut, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                            }
                        }
                    }
                }
            }
            item { V9SectionTitle("All tools (${shown.size})") }
            item {
                if (shown.isEmpty()) {
                    V9EmptyState("No tools match your search.")
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        modifier = Modifier.fillMaxWidth().height(148.dp * (shown.size / 2 + 1)),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(shown) { tool ->
                            V9Card(
                                modifier = Modifier.size(width = 170.dp, height = 140.dp),
                                fillWidth = false,
                                onClick = { vm.recordUse(tool); vm.open(tool) },
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.Build, null, tint = V9.Red2, modifier = Modifier.size(20.dp))
                                        Text(
                                            if (tool.ready) "  Ready" else "  Soon",
                                            color = if (tool.ready) V9.Green else V9.Amber,
                                            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    Text(tool.name, color = V9.Ink, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                                    Text(tool.use, color = V9.Mut, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                }
                            }
                        }
                    }
                }
            }
        }
        V9BottomNav(V9Routes.A5_TOOLS, onNavigate)
    }

    opened?.let { tool ->
        AlertDialog(
            onDismissRequest = vm::close,
            title = { Text(tool.name, color = V9.Ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tool.detail, color = V9.Mut, style = MaterialTheme.typography.bodyMedium)
                    Text("Category: ${tool.category}", color = V9.Mut2, style = MaterialTheme.typography.bodySmall)
                    Text(
                        if (tool.ready) "Status: Ready in v9.0" else "Status: Arriving in a later phase",
                        color = if (tool.ready) V9.Green else V9.Amber,
                        style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold,
                    )
                }
            },
            confirmButton = {
                if (tool.route != null) {
                    TextButton({ vm.close(); onNavigate(tool.route) }) { Text("Try it", color = V9.Red2) }
                } else {
                    TextButton({ vm.close() }) { Text("OK", color = V9.Red2) }
                }
            },
            dismissButton = { TextButton({ vm.close() }) { Text("Close", color = V9.Mut) } },
            containerColor = V9.Panel,
        )
    }
}
