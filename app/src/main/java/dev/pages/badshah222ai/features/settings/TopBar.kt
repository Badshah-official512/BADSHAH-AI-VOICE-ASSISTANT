package dev.pages.badshah222ai.features.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable

/**
 * Shared top bar for the v8.0 screens that are still in the tree
 * (ChatHistory, Help, Quick Actions, Permissions, Screen Share).
 *
 * Fix pass (2026-12-03): extracted VERBATIM from the deleted v8.0
 * SettingsScreen.kt — it was the only definition, and deleting that dead
 * file without moving it would have broken compilation of the five live
 * users above. Same package, same signature, same behaviour.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun TopBar(title: String, onBack: () -> Unit) {
    TopAppBar(title = { Text(title) }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent))
}
