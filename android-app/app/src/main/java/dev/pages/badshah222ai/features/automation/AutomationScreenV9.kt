package dev.pages.badshah222ai.features.automation

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import dev.pages.badshah222ai.core.AutomationActionDef
import dev.pages.badshah222ai.core.AutomationRegistry
import dev.pages.badshah222ai.features.settings.ROUTE_A21_DEFAULT_ASSISTANT
import dev.pages.badshah222ai.features.settings.V9BlueButton
import dev.pages.badshah222ai.features.settings.V9NoteCard
import dev.pages.badshah222ai.features.settings.V9StatusChip
import dev.pages.badshah222ai.features.v9.V9
import dev.pages.badshah222ai.features.v9.V9BottomNav
import dev.pages.badshah222ai.features.v9.V9Card
import dev.pages.badshah222ai.features.v9.V9EmptyState
import dev.pages.badshah222ai.features.v9.V9ErrorCard
import dev.pages.badshah222ai.features.v9.V9PrimaryButton
import dev.pages.badshah222ai.features.v9.V9Routes
import dev.pages.badshah222ai.features.v9.V9SearchField
import dev.pages.badshah222ai.features.v9.V9SectionTitle
import dev.pages.badshah222ai.features.v9.V9TopBar

/**
 * BADSHAH AI v9.0.1 — Automation screen (AUTOMATION-SYSTEM-DESIGN.md §9).
 * A Tools Hub tool screen (Artist pattern), NOT one of the 24 screens.
 * Single column, 360 dp, white/black/blue neomorphic, English-only, no blur.
 * Every automation row carries its Official / Unofficial (Accessibility)
 * badge; the mix summary is computed live from the registry (§9.2).
 */

// ---- local badges (§9.2) — NOT changes to the shared files ----

@Composable
fun OfficialBadge() {
    Box(
        Modifier.clip(RoundedCornerShape(999.dp)).background(V9.Blue)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) { Text("Official", color = androidx.compose.ui.graphics.Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
}

@Composable
fun UnofficialBadge() {
    Box(
        Modifier.clip(RoundedCornerShape(999.dp)).background(V9.Panel)
            .border(1.dp, V9.Line2, RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) { Text("Unofficial (Accessibility)", color = V9.Mut, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
}

@Composable
fun LabelBadge(official: Boolean) {
    if (official) OfficialBadge() else UnofficialBadge()
}

/** Blue Custom-status chip (the V9StatusChip pattern in blue, local to this screen). */
@Composable
fun CustomStatusChip() {
    Box(
        Modifier.clip(RoundedCornerShape(999.dp)).background(V9.Blue.copy(alpha = 0.15f))
            .border(1.dp, V9.Blue.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) { Text("Custom", color = V9.Blue, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
}

private fun verbFor(actionId: String): String = when (actionId) {
    "send_message", "send_dm" -> "Send message"
    "open_chat" -> "Open chat"
    "post_text" -> "Post"
    "search" -> "Search"
    "follow_page" -> "Follow"
    "follow_user" -> "Follow"
    "like_top_post" -> "Like"
    "like_video" -> "Like"
    "like_current_video" -> "Like"
    "subscribe_channel" -> "Subscribe"
    "search_and_play" -> "Search & play"
    "search_and_watch" -> "Search & watch"
    "open_site" -> "Open site"
    "search_web" -> "Search web"
    "read_page" -> "Read page"
    "tap_link" -> "Tap link"
    "scroll_page" -> "Scroll page"
    "fill_form" -> "Fill form"
    "submit_form" -> "Submit form"
    else -> "Run"
}

private fun needsContact(actionId: String): Boolean = actionId in listOf(
    "send_message", "send_dm", "open_chat", "follow_page", "follow_user", "subscribe_channel",
)

private fun needsMessage(actionId: String): Boolean = actionId in listOf("send_message", "send_dm")
// F9: fill_form (fields JSON) and post_text both ride on request.text;
// tap_link rides on request.text too, as the link text (single-line field).
private fun needsText(actionId: String): Boolean = actionId == "post_text" || actionId == "fill_form"
private fun needsLinkText(actionId: String): Boolean = actionId == "tap_link"
private fun needsQuery(actionId: String): Boolean = actionId in listOf(
    "search", "search_and_play", "search_and_watch", "search_web", "open_site",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutomationScreenV9(onNavigate: (String) -> Unit, onBack: () -> Unit) {
    val vm: AutomationViewModelV9 = viewModel()
    val ctx = LocalContext.current
    val a11yOn by vm.a11yOn.collectAsState()
    val apps by vm.apps.collectAsState()
    val totalApps by vm.totalApps.collectAsState()
    val missingNamed by vm.missingNamedApps.collectAsState()
    val skills by vm.skills.collectAsState()
    val runs by vm.runs.collectAsState()
    val error by vm.error.collectAsState()
    val probeOk by vm.probeOk.collectAsState()
    val expandedAppId by vm.expandedAppId.collectAsState()
    val expandedActionId by vm.expandedActionId.collectAsState()
    val formContact by vm.formContact.collectAsState()
    val formMessage by vm.formMessage.collectAsState()
    val formText by vm.formText.collectAsState()
    val formQuery by vm.formQuery.collectAsState()
    val running by vm.running.collectAsState()
    val progress by vm.progress.collectAsState()
    val runResult by vm.runResult.collectAsState()
    val recordAppPkg by vm.recordAppPkg.collectAsState()
    val recordName by vm.recordName.collectAsState()
    val recording by vm.recording.collectAsState()
    val recordingAppLabel by vm.recordingAppLabel.collectAsState()
    val quickContact by vm.quickContact.collectAsState()
    val quickMessage by vm.quickMessage.collectAsState()
    val quickQuery by vm.quickQuery.collectAsState()
    val alarmHour by vm.alarmHour.collectAsState()
    val alarmMinute by vm.alarmMinute.collectAsState()
    val timerMinutes by vm.timerMinutes.collectAsState()
    val torchOn by vm.torchOn.collectAsState()
    val quickAnswer by vm.quickAnswer.collectAsState()
    val screenText by vm.screenText.collectAsState()
    val appQuery by vm.appQuery.collectAsState()

    var deleteSkill by remember { mutableStateOf<String?>(null) }
    var pickerOpen by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val filteredApps = apps.filter { app ->
        appQuery.isBlank() || app.label.contains(appQuery, ignoreCase = true)
    }
    // The run form lives inside the app card (section 3). Business
    // buttons expand it there and scroll the card into view.
    // Item order above the app list: error, hero, mix, section title,
    // search field — so the first app card is item index 5.
    fun expandAndScroll(appId: String, actionId: String) {
        vm.expandAction(appId, actionId)
        val idx = filteredApps.indexOfFirst { it.appId == appId }
        if (idx >= 0) scope.launch { listState.animateScrollToItem(5 + idx) }
    }

    // F10b/d: jump to the "My automations" section (§9.3). Item indices:
    // 0 error/probe, 1 hero, 2 mix, 3 section title, 4 search, 5.. app
    // cards (or 1 empty-state item), then the missing-named line (if any),
    // then Business (1 item) — so My automations is one past Business.
    fun scrollToMyAutomations() {
        val appItems = if (filteredApps.isEmpty()) 1 else filteredApps.size
        val idx = 5 + appItems + (if (missingNamed.isNotEmpty()) 1 else 0) + 1
        scope.launch { listState.animateScrollToItem(idx) }
    }

    val recordApp = apps.firstOrNull { it.pkg == recordAppPkg }
    val recordBlocked = recordApp?.status == AppStatus.NOT_SUPPORTED &&
        (recordApp.reason.contains("Banking", ignoreCase = true))

    Column(Modifier.fillMaxSize().background(V9.BgGradient).statusBarsPadding().navigationBarsPadding()) {
        V9TopBar("Automation", onBack)
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 12.dp),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
            // F10c: probe success is a neutral/success card, never the red
            // error card. Same item slot as the error, so the scroll math
            // (first app card = item 5) is unchanged.
            item {
                error?.let { V9ErrorCard(it, vm::dismissError) }
                probeOk?.let { msg ->
                    V9Card {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            V9StatusChip("Checked", true)
                            Text(msg, color = V9.Ink, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            TextButton({ vm.dismissProbeOk() }) { Text("Dismiss", color = V9.Mut) }
                        }
                    }
                }
            }

            // 1. Hero card — what Automation is + Accessibility status.
            item {
                V9Card {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("What is Automation?", color = V9.Ink, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "BADSHAH AI does tasks inside your apps for you — WhatsApp, Facebook, YouTube, Chrome and every other app on this phone. You ask, you tap Confirm, it does the one task. Nothing is ever sent without your Confirm tap.",
                            color = V9.Mut, style = MaterialTheme.typography.bodyMedium,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            V9StatusChip(if (a11yOn) "On" else "Off", a11yOn)
                            Text(
                                if (a11yOn) "On — BADSHAH AI can work inside other apps"
                                else "Off — turn it on in system Settings",
                                color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        V9BlueButton("Open Accessibility Settings") {
                            ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                        TextButton({ onNavigate(ROUTE_A21_DEFAULT_ASSISTANT) }) {
                            Text("Go to Settings → Default Assistant", color = V9.Blue)
                        }
                    }
                }
            }

            // 2. Mix summary bar (§9.2) — computed live from the registry.
            item {
                V9Card {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(vm.mixSummary, color = V9.Ink, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "Unofficial means the assistant taps and types in the app for you — your own apps, your own accounts, on your own phone.",
                            color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            // 3. Supported apps (§9.7).
            item {
                V9SectionTitle("Apps on this phone")
                Text(
                    "${AutomationRegistry.APPS.size} apps with built-in automations · $totalApps apps on this phone",
                    color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                )
            }
            item { V9SearchField(appQuery, { vm.appQuery.value = it }, "Search apps") }
            if (filteredApps.isEmpty()) {
                item { V9EmptyState("No apps match your search.") }
            }
            items(filteredApps) { app ->
                V9Card {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(app.label, color = V9.Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Text(app.pkg, color = V9.Mut, fontSize = 12.sp)
                            }
                            when (app.status) {
                                AppStatus.SUPPORTED -> V9StatusChip("Supported", true)
                                AppStatus.CUSTOM -> CustomStatusChip()
                                AppStatus.NOT_SUPPORTED -> V9StatusChip("Not supported", false)
                            }
                        }
                        when (app.status) {
                            AppStatus.SUPPORTED -> {
                                Text("Built-in automations ready", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                                val def = app.appId?.let { AutomationRegistry.findApp(it) }
                                def?.actions?.forEach { action ->
                                    AutomationActionRow(
                                        action = action,
                                        expanded = expandedAppId == app.appId && expandedActionId == action.id,
                                        enabled = a11yOn,
                                        onExpand = { vm.expandAction(app.appId ?: "", action.id) },
                                    )
                                    if (expandedAppId == app.appId && expandedActionId == action.id) {
                                        RunForm(
                                            action = action,
                                            contact = formContact,
                                            onContact = { vm.formContact.value = it },
                                            message = formMessage,
                                            onMessage = { vm.formMessage.value = it },
                                            text = formText,
                                            onText = { vm.formText.value = it },
                                            query = formQuery,
                                            onQuery = { vm.formQuery.value = it },
                                            running = running,
                                            progress = progress,
                                            result = runResult,
                                            a11yOn = a11yOn,
                                            appLabel = app.label,
                                            onRun = vm::runExpandedAction,
                                            onDismissResult = vm::dismissResult,
                                        )
                                    }
                                }
                            }
                            AppStatus.CUSTOM -> {
                                Text(app.reason, color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton({
                                        vm.recordAppPkg.value = app.pkg
                                        vm.recordName.value = ""
                                        // F10b: pre-pick the app AND jump to §9.3.
                                        scrollToMyAutomations()
                                    }) { Text("Create your own automation", color = V9.Blue) }
                                    TextButton({ vm.probeApp(app.pkg, app.label) }) {
                                        Text("Check this app", color = V9.Blue)
                                    }
                                }
                            }
                            AppStatus.NOT_SUPPORTED -> {
                                Text(app.reason, color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                                if (app.reason.contains("readable buttons", ignoreCase = true)) {
                                    TextButton({ vm.probeApp(app.pkg, app.label) }) {
                                        Text("Check this app", color = V9.Blue)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (missingNamed.isNotEmpty()) {
                item {
                    missingNamed.forEach { name ->
                        Text("$name is not installed on this phone.", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            // 4. Business automations (§9.5, §7).
            item {
                V9SectionTitle("Business automations")
                V9Card {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Message a customer", color = V9.Ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text("One customer at a time — no broadcast, no bulk.", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            // F8: business rows carry the badge of the underlying action.
                            UnofficialBadge()
                            TextButton({ expandAndScroll("whatsapp", "send_message") }) { Text("WhatsApp", color = V9.Blue) }
                            TextButton({ expandAndScroll("messenger", "send_message") }) { Text("Messenger", color = V9.Blue) }
                            TextButton({ expandAndScroll("telegram", "send_message") }) { Text("Telegram", color = V9.Blue) }
                        }
                        Text("Post an offer", color = V9.Ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            UnofficialBadge()
                            TextButton({ expandAndScroll("facebook", "post_text") }) { Text("Post on Facebook", color = V9.Blue) }
                        }
                        Text(
                            "Posting to a Facebook Page and replying to comments are Custom only until the phone test proves their buttons — record one below.",
                            color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                        )
                        Text("Follow a supplier / competitor", color = V9.Ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            // F8: business rows carry the badge of the underlying action.
                            UnofficialBadge()
                            TextButton({ expandAndScroll("instagram", "follow_user") }) { Text("Instagram", color = V9.Blue) }
                            TextButton({ expandAndScroll("facebook", "follow_page") }) { Text("Facebook Page", color = V9.Blue) }
                        }
                        Text("Search / play business content", color = V9.Ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            UnofficialBadge()
                            TextButton({ expandAndScroll("youtube", "search_and_play") }) { Text("YouTube search & play", color = V9.Blue) }
                        }
                        Text("Open business site / fill order form", color = V9.Ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            // F8: opening a site in Chrome is Official (§2.2a).
                            OfficialBadge()
                            TextButton({ onNavigate(V9Routes.BROWSER) }) { Text("Open the Browser", color = V9.Blue) }
                        }
                        Text(
                            "Business messages and posts are still confirmed by you first — one customer at a time. Payments, bulk messages and fake reviews are never automated.",
                            color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                        )
                        Text("Not automated: payments, bulk messages, photo/video uploads, fake reviews.", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            // 5. My automations (§9.3).
            item {
                V9SectionTitle("My automations")
                V9Card {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Create your own automation", color = V9.Ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Box {
                            TextButton({ pickerOpen = true }) {
                                Text(recordApp?.label ?: "Pick an app", color = V9.Blue)
                            }
                            DropdownMenu(expanded = pickerOpen, onDismissRequest = { pickerOpen = false }) {
                                apps.forEach { app ->
                                    DropdownMenuItem(
                                        text = { Text(app.label) },
                                        onClick = {
                                            vm.recordAppPkg.value = app.pkg
                                            pickerOpen = false
                                        },
                                    )
                                }
                            }
                        }
                        OutlinedTextField(
                            recordName, { vm.recordName.value = it }, Modifier.fillMaxWidth(),
                            label = { Text("Automation name, e.g. open_supplier_page") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = V9.Panel, unfocusedContainerColor = V9.Panel,
                                focusedBorderColor = V9.Blue, unfocusedBorderColor = V9.Line,
                                focusedTextColor = V9.Ink, unfocusedTextColor = V9.Ink, cursorColor = V9.Blue,
                            ),
                        )
                        if (recordBlocked) {
                            V9NoteCard(
                                "This is a banking/payment app. You can record navigation only. Typing, sending, submitting or paying can never be recorded or replayed here.",
                                gold = true,
                            )
                        }
                        if (recording) {
                            Text(
                                "Recording — do the task ONCE in $recordingAppLabel, then come back and tap Stop & save. Password typing is never recorded.",
                                color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                            )
                            V9BlueButton("Stop & save") { vm.stopRecording() }
                            TextButton({ vm.cancelRecording() }) { Text("Cancel recording", color = V9.ErrorRed) }
                        } else {
                            V9PrimaryButton(
                                "Start recording",
                                enabled = recordAppPkg.isNotBlank() && recordName.isNotBlank() && a11yOn,
                                onClick = vm::startRecording,
                            )
                            if (!a11yOn) {
                                Text("Turn Accessibility on above before recording.", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (skills.isEmpty()) {
                            V9EmptyState("No automations yet — record your first one above. Show the task once in any app and replay it any time.")
                        } else {
                            skills.forEach { skill ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(skill.id, color = V9.Ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                        Text(
                                            "${skill.appLabel} · ${skill.steps} step${if (skill.steps == 1) "" else "s"}",
                                            color = V9.Mut, fontSize = 13.sp,
                                        )
                                        UnofficialBadge()
                                    }
                                    TextButton({ vm.replaySkill(skill.id) }, enabled = !running && a11yOn) {
                                        Text("Replay", color = V9.Blue)
                                    }
                                    TextButton({ deleteSkill = skill.id }) {
                                        Text("Delete", color = V9.ErrorRed)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 6. Official quick actions (§9.4, §2.2c).
            item {
                V9SectionTitle("Official quick actions")
                V9Card {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        QuickField(quickQuery, { vm.quickQuery.value = it }, "App name or search text")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            // F8: every quick-action row carries the "Official" badge (§9.2).
                            OfficialBadge()
                            TextButton({ vm.quickOpenApp() }) { Text("Open app", color = V9.Blue) }
                            TextButton({ vm.quickWebSearch() }) { Text("Search the web", color = V9.Blue) }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OfficialBadge()
                            TextButton({ vm.quickOpenChrome() }) { Text("Open Chrome", color = V9.Blue) }
                        }
                        QuickField(quickContact, { vm.quickContact.value = it }, "Contact name or number")
                        QuickField(quickMessage, { vm.quickMessage.value = it }, "Message (for SMS draft)")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OfficialBadge()
                            TextButton({ vm.quickCall() }) { Text("Call via dialer", color = V9.Blue) }
                            TextButton({ vm.quickSmsDraft() }) { Text("SMS draft", color = V9.Blue) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            QuickField(alarmHour, { vm.alarmHour.value = it }, "Hour (0–23)", Modifier.weight(1f))
                            QuickField(alarmMinute, { vm.alarmMinute.value = it }, "Minute (0–59)", Modifier.weight(1f))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OfficialBadge()
                            TextButton({ vm.quickSetAlarm() }) { Text("Set alarm", color = V9.Blue) }
                        }
                        QuickField(timerMinutes, { vm.timerMinutes.value = it }, "Timer minutes")
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OfficialBadge()
                            TextButton({ vm.quickStartTimer() }) { Text("Start timer", color = V9.Blue) }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OfficialBadge()
                            TextButton({ vm.quickTorch() }) { Text(if (torchOn) "Torch off" else "Torch on", color = V9.Blue) }
                            TextButton({ vm.quickVolume("up") }) { Text("Volume up", color = V9.Blue) }
                            TextButton({ vm.quickVolume("down") }) { Text("Volume down", color = V9.Blue) }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OfficialBadge()
                            TextButton({ vm.quickDeviceInfo("battery") }) { Text("Battery", color = V9.Blue) }
                            TextButton({ vm.quickDeviceInfo("storage") }) { Text("Storage", color = V9.Blue) }
                            TextButton({ vm.quickDeviceInfo("time") }) { Text("Time", color = V9.Blue) }
                            TextButton({ vm.quickDeviceInfo("date") }) { Text("Date", color = V9.Blue) }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OfficialBadge()
                            TextButton({ vm.quickReadScreen() }) { Text("Read screen", color = V9.Blue) }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OfficialBadge()
                            TextButton({ vm.quickBack() }) { Text("Back", color = V9.Blue) }
                            TextButton({ vm.quickHome() }) { Text("Home", color = V9.Blue) }
                            TextButton({ vm.quickRecents() }) { Text("Recents", color = V9.Blue) }
                            TextButton({ vm.quickNotifications() }) { Text("Notifications", color = V9.Blue) }
                        }
                        // F10d: record/list are jumps to §9.3, not plain text.
                        // FIX-2 Gap 3: both are Official system actions (§2.2c)
                        // inside the "Official quick actions" card, so this
                        // row group carries OfficialBadge() like the others.
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OfficialBadge()
                            TextButton({ scrollToMyAutomations() }) { Text("Record a custom automation", color = V9.Blue) }
                            TextButton({ scrollToMyAutomations() }) { Text("List saved automations", color = V9.Blue) }
                        }
                        Text(
                            "Check this app — on each app card above. Read & explain page — on the Browser screen.",
                            color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OfficialBadge()
                            TextButton({ onNavigate(ROUTE_A21_DEFAULT_ASSISTANT) }) { Text("View last actions", color = V9.Blue) }
                        }
                        quickAnswer?.let {
                            Text(it, color = V9.Ink, style = MaterialTheme.typography.bodyMedium)
                            TextButton({ vm.dismissQuickAnswer() }) { Text("Dismiss", color = V9.Mut) }
                        }
                        screenText?.let {
                            Text("Screen now:", color = V9.Ink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                            Text(it.take(1500), color = V9.Mut, style = MaterialTheme.typography.bodySmall)
                            TextButton({ vm.dismissScreenText() }) { Text("Dismiss", color = V9.Mut) }
                        }
                    }
                }
            }

            // 7. Recent runs (§4.8).
            item {
                V9SectionTitle("Recent runs")
                V9Card {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (runs.isEmpty()) {
                            V9EmptyState("No runs yet — your last 20 runs will appear here.")
                        } else {
                            runs.forEach { run ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            "${run.appId} · ${run.actionId}${if (run.contact.isNotBlank()) " · ${run.contact}" else ""}",
                                            color = V9.Ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                                        )
                                        Text(
                                            "${run.stepsDone}/${run.stepsTotal} steps${if (!run.ok) " — ${run.reason}" else ""}",
                                            color = V9.Mut, fontSize = 13.sp,
                                        )
                                    }
                                    V9StatusChip(if (run.ok) "Done" else "Stopped", run.ok)
                                }
                            }
                        }
                        Text(
                            "On this phone only — cleared when the app restarts.",
                            color = V9.Mut, style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton({ onNavigate(ROUTE_A21_DEFAULT_ASSISTANT) }) { Text("View last actions", color = V9.Blue) }
                    }
                }
            }

            // 8. Safety note.
            item {
                V9NoteCard(
                    "Automation never fills a password, OTP or card field, never pays, never logs in for you, and never does bulk likes, follows or posts. Every send, post, like, follow and subscribe asks you to tap Confirm first.",
                    gold = true,
                )
            }
        }
        V9BottomNav(V9Routes.AUTOMATION, onNavigate)
    }

    deleteSkill?.let { name ->
        AlertDialog(
            onDismissRequest = { deleteSkill = null },
            title = { Text("Delete \"$name\"?") },
            text = { Text("This deletes your saved automation. It cannot be undone.") },
            confirmButton = {
                TextButton({
                    vm.deleteSkill(name)
                    deleteSkill = null
                }) { Text("Delete", color = V9.ErrorRed) }
            },
            dismissButton = {
                TextButton({ deleteSkill = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun AutomationActionRow(
    action: AutomationActionDef,
    expanded: Boolean,
    enabled: Boolean,
    onExpand: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = enabled, onClick = onExpand)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(action.label, color = V9.Ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            LabelBadge(action.official)
        }
        Text(if (expanded) "Close" else "Run", color = if (enabled) V9.Blue else V9.Mut, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun RunForm(
    action: AutomationActionDef,
    contact: String,
    onContact: (String) -> Unit,
    message: String,
    onMessage: (String) -> Unit,
    text: String,
    onText: (String) -> Unit,
    query: String,
    onQuery: (String) -> Unit,
    running: Boolean,
    progress: Pair<Int, Int>?,
    result: dev.pages.badshah222ai.core.AutomationResult?,
    a11yOn: Boolean,
    appLabel: String,
    onRun: () -> Unit,
    onDismissResult: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (needsContact(action.id)) {
            OutlinedTextField(
                contact, onContact, Modifier.fillMaxWidth(),
                label = { Text("Contact, page or channel") }, singleLine = true,
                colors = v9FieldColors(),
            )
        }
        if (needsMessage(action.id)) {
            OutlinedTextField(
                message, onMessage, Modifier.fillMaxWidth(),
                label = { Text("Message") }, minLines = 2, maxLines = 5,
                supportingText = { Text("${message.length} / 4000", color = V9.Mut) },
                colors = v9FieldColors(),
            )
        }
        if (needsText(action.id)) {
            OutlinedTextField(
                text, onText, Modifier.fillMaxWidth(),
                label = { Text(if (action.id == "fill_form") "Form fields (JSON)" else "Post text") }, minLines = 2, maxLines = 5,
                supportingText = { Text("${text.length} / 4000", color = V9.Mut) },
                colors = v9FieldColors(),
            )
        }
        // F9: tap_link rides on request.text as the link text.
        if (needsLinkText(action.id)) {
            OutlinedTextField(
                text, onText, Modifier.fillMaxWidth(),
                label = { Text("Link text to tap") }, singleLine = true,
                supportingText = { Text("${text.length} / 4000", color = V9.Mut) },
                colors = v9FieldColors(),
            )
        }
        if (needsQuery(action.id)) {
            OutlinedTextField(
                query, onQuery, Modifier.fillMaxWidth(),
                label = { Text(if (action.id == "open_site") "Website or domain" else "Search text") },
                singleLine = true,
                colors = v9FieldColors(),
            )
        }
        V9PrimaryButton(
            if (running) "Running…" else verbFor(action.id),
            enabled = !running && a11yOn,
            onClick = onRun,
        )
        if (!a11yOn) {
            Text("Turn on Accessibility first.", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
        }
        // F10a: the Confirm explainer only applies to gated actions.
        if (action.gated) {
            Text(
                "A Confirm sheet will appear over $appLabel — nothing happens until you tap Confirm.",
                color = V9.Mut, fontSize = 12.sp,
            )
        }
        if (running && progress != null) {
            Text("Running step ${progress.first} of ${progress.second}…", color = V9.Mut, style = MaterialTheme.typography.bodySmall)
        }
        result?.let { r ->
            if (r.ok) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    V9StatusChip("Done", true)
                    Text(r.message, color = V9.Ink, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                }
            } else {
                V9ErrorCard(r.message, onDismissResult)
                TextButton(onDismissResult) { Text("Try again", color = V9.Blue) }
            }
        }
    }
}

@Composable
private fun QuickField(
    value: String,
    onValue: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value, onValue, modifier.fillMaxWidth(),
        label = { Text(label) }, singleLine = true,
        colors = v9FieldColors(),
    )
}

@Composable
private fun v9FieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = V9.Panel, unfocusedContainerColor = V9.Panel,
    focusedBorderColor = V9.Line2, unfocusedBorderColor = V9.Line,
    focusedTextColor = V9.Ink, unfocusedTextColor = V9.Ink, cursorColor = V9.Blue,
)
