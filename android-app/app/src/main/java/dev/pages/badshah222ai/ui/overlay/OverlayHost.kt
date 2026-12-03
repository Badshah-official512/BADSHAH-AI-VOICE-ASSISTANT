package dev.pages.badshah222ai.ui.overlay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Overlay host content (Integration, Team A) — the composable
 * [FloatingOrbService] shows in its WindowManager ComposeView, over other
 * apps, while the app is in the background.
 *
 * Collapsed: the 64dp draggable [OverlayBubble] (bottom-right; tap
 * expands). Expanded: [OverlayScrim] (solid bg0 at 60% — NOT blur; tap
 * the dim to collapse) + the centred [OverlayPanel] (live transcript,
 * Mic / End / collapse, guardian dot + "Watching screen" pill).
 *
 * The host owns no state: everything comes from
 * FloatingOrbService.overlayState (a MutableStateFlow the A2 ViewModel
 * feeds during a call). Touches outside the bubble/panel are returned
 * unconsumed, so they fall through to the app below — the overlay never
 * blocks the phone. Long-press on the bubble dismisses it (onDismiss →
 * the service stops; the call keeps going — same rule as the native orb).
 *
 * Team F (v9.0): the bubble/panel glow follows the current feeling when
 * one is set ([OrbEmotions]); the host reads it from
 * OverlayUiState.feeling, which the A2 ViewModel feeds from the Live
 * client's currentFeeling (Fix pass) — no fallback to red while a call
 * is live.
 */
@Composable
fun OverlayHostContent(
    state: OverlayUiState,
    onExpand: () -> Unit,
    onCollapse: () -> Unit,
    onMicClick: () -> Unit,
    onEndClick: () -> Unit,
    onStopWatch: () -> Unit,
    onDismiss: () -> Unit = {},
) {
    Box(Modifier.fillMaxSize()) {
        if (state.expanded) {
            OverlayScrim(onDismiss = onCollapse)
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                OverlayPanel(
                    state = state,
                    onMicClick = onMicClick,
                    onEndClick = onEndClick,
                    onCollapse = onCollapse,
                    onStopWatch = onStopWatch,
                )
            }
        } else {
            OverlayBubble(
                state = state,
                onExpand = onExpand,
                onStopWatch = onStopWatch,
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                onDismiss = onDismiss,
            )
        }
    }
}
