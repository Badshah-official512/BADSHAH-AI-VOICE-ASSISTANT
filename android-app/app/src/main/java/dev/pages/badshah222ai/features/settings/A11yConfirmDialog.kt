package dev.pages.badshah222ai.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pages.badshah222ai.core.A11yConfirmGate

/**
 * v9.0 Accessibility port (§9 items 1 + 3) — the IN-APP renderer of the
 * native confirm sheet gate ([A11yConfirmGate]).
 *
 * Render this once on any screen that can be in the foreground while a
 * gated Live tool runs: the A2 call screen ([VoiceCallScreenV9]) and
 * A21 ([DefaultAssistantScreenV9], for skill replay from Settings).
 * When BADSHAH AI is in the background the over-other-apps overlay
 * ([A11yConfirmGate] → A11yConfirmOverlay) renders the same pending
 * item instead — the two renderers never show at once, because the
 * gate only opens the overlay when the app is NOT in the foreground.
 *
 * The dialog is non-cancellable by back-press/dismiss: dismissing it
 * counts as Cancel (nothing runs), never as Confirm.
 */
@Composable
fun A11yConfirmDialog() {
    val pending by A11yConfirmGate.pending.collectAsState()
    val p = pending ?: return
    AlertDialog(
        onDismissRequest = { A11yConfirmGate.cancel(p.id) },
        title = { Text(p.title, color = V9Ink, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(p.summary, color = V9Ink, fontSize = 14.sp)
                if (p.detail.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(p.detail, color = V9Mut, fontSize = 13.sp)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Nothing happens until you tap Confirm. Cancel stops it.",
                    color = V9Mut,
                    fontSize = 12.sp,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { A11yConfirmGate.confirm(p.id) }) {
                Text("Confirm", color = V9Blue, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = { A11yConfirmGate.cancel(p.id) }) {
                Text("Cancel", color = V9Mut, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
        },
        containerColor = V9Panel,
        titleContentColor = V9Ink,
        textContentColor = V9Ink,
    )
}
