package dev.pages.badshah222ai.features.settings

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pages.badshah222ai.R
import dev.pages.badshah222ai.data.UPDATES_CHANNEL
import dev.pages.badshah222ai.data.ensureNotificationChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// A17 — Settings: Notifications (APK-DESIGN §3, §5.4).
// Proactive notifications: max 3 per day, per-type toggles below.
// "Test notification" posts a REAL local notification on the existing
// updates channel — or says plainly that the system permission is off.

const val ROUTE_A17_NOTIFICATIONS = "a17_notifications"

class NotificationsViewModelV9(app: Application) : V9SettingsViewModel(app) {
    private val _morning = MutableStateFlow(prefs.notifyMorningBriefing)
    val morning: StateFlow<Boolean> = _morning
    private val _promises = MutableStateFlow(prefs.notifyPromiseReminders)
    val promises: StateFlow<Boolean> = _promises
    private val _calls = MutableStateFlow(prefs.notifyCallSummaries)
    val calls: StateFlow<Boolean> = _calls
    private val _features = MutableStateFlow(prefs.notifyNewFeatures)
    val features: StateFlow<Boolean> = _features
    private val _rewards = MutableStateFlow(prefs.notifyReferralRewards)
    val rewards: StateFlow<Boolean> = _rewards
    private val _quiet = MutableStateFlow(prefs.quietHoursEnabled)
    val quiet: StateFlow<Boolean> = _quiet
    private val _quietStart = MutableStateFlow(prefs.quietHoursStart)
    val quietStart: StateFlow<String> = _quietStart
    private val _quietEnd = MutableStateFlow(prefs.quietHoursEnd)
    val quietEnd: StateFlow<String> = _quietEnd
    private val _proBattery = MutableStateFlow(prefs.proactiveBattery)
    val proBattery: StateFlow<Boolean> = _proBattery
    private val _proStorage = MutableStateFlow(prefs.proactiveStorage)
    val proStorage: StateFlow<Boolean> = _proStorage
    private val _proReminders = MutableStateFlow(prefs.proactiveReminders)
    val proReminders: StateFlow<Boolean> = _proReminders
    private val _proSpecialDays = MutableStateFlow(prefs.proactiveSpecialDays)
    val proSpecialDays: StateFlow<Boolean> = _proSpecialDays
    val msg = UiMsg()

    fun setMorning(v: Boolean) { prefs.notifyMorningBriefing = v; _morning.value = v }
    fun setPromises(v: Boolean) { prefs.notifyPromiseReminders = v; _promises.value = v }
    fun setCalls(v: Boolean) { prefs.notifyCallSummaries = v; _calls.value = v }
    fun setFeatures(v: Boolean) { prefs.notifyNewFeatures = v; _features.value = v }
    fun setRewards(v: Boolean) { prefs.notifyReferralRewards = v; _rewards.value = v }
    fun setQuiet(v: Boolean) { prefs.quietHoursEnabled = v; _quiet.value = v }
    fun setQuietStart(h: Int, m: Int) {
        prefs.quietHoursStart = "%02d:%02d".format(h, m); _quietStart.value = prefs.quietHoursStart
    }
    fun setQuietEnd(h: Int, m: Int) {
        prefs.quietHoursEnd = "%02d:%02d".format(h, m); _quietEnd.value = prefs.quietHoursEnd
    }
    fun setProBattery(v: Boolean) { prefs.proactiveBattery = v; _proBattery.value = v }
    fun setProStorage(v: Boolean) { prefs.proactiveStorage = v; _proStorage.value = v }
    fun setProReminders(v: Boolean) { prefs.proactiveReminders = v; _proReminders.value = v }
    fun setProSpecialDays(v: Boolean) { prefs.proactiveSpecialDays = v; _proSpecialDays.value = v }

    fun testNotification(ctx: android.content.Context) {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            msg.err("Notifications are off for BADSHAH AI in system Settings — turn them on there, then test again.")
            return
        }
        ensureNotificationChannel(ctx.getSystemService(NotificationManager::class.java))
        val n = NotificationCompat.Builder(ctx, UPDATES_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_badshah)
            .setContentTitle("BADSHAH AI")
            .setContentText("Test notification — notifications are working.")
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(ctx).notify(9001, n)
        msg.ok("Test notification sent — check your notification shade.")
    }
}

private fun parseTime(t: String): Pair<Int, Int> {
    val parts = t.split(":")
    return (parts.getOrNull(0)?.toIntOrNull() ?: 22) to (parts.getOrNull(1)?.toIntOrNull() ?: 0)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreenV9(onBack: () -> Unit, vm: NotificationsViewModelV9 = viewModel()) {
    val ctx = LocalContext.current
    val morning by vm.morning.collectAsState()
    val promises by vm.promises.collectAsState()
    val calls by vm.calls.collectAsState()
    val features by vm.features.collectAsState()
    val rewards by vm.rewards.collectAsState()
    val quiet by vm.quiet.collectAsState()
    val quietStart by vm.quietStart.collectAsState()
    val quietEnd by vm.quietEnd.collectAsState()
    val proBattery by vm.proBattery.collectAsState()
    val proStorage by vm.proStorage.collectAsState()
    val proReminders by vm.proReminders.collectAsState()
    val proSpecialDays by vm.proSpecialDays.collectAsState()
    val msg by vm.msg.msg.collectAsState()
    var pickStart by remember { mutableStateOf(false) }
    var pickEnd by remember { mutableStateOf(false) }

    if (pickStart) {
        val (h, m) = parseTime(quietStart)
        val state: TimePickerState = rememberTimePickerState(h, m, true)
        AlertDialog(
            onDismissRequest = { pickStart = false },
            title = { Text("Quiet hours start", color = V9Ink) },
            text = { TimePicker(state) },
            confirmButton = {
                TextButton({
                    vm.setQuietStart(state.hour, state.minute); pickStart = false
                }) { Text("Save", color = V9Blue, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton({ pickStart = false }) { Text("Cancel", color = V9Mut) } },
            containerColor = V9Panel,
        )
    }
    if (pickEnd) {
        val (h, m) = parseTime(quietEnd)
        val state: TimePickerState = rememberTimePickerState(h, m, true)
        AlertDialog(
            onDismissRequest = { pickEnd = false },
            title = { Text("Quiet hours end", color = V9Ink) },
            text = { TimePicker(state) },
            confirmButton = {
                TextButton({
                    vm.setQuietEnd(state.hour, state.minute); pickEnd = false
                }) { Text("Save", color = V9Blue, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton({ pickEnd = false }) { Text("Cancel", color = V9Mut) } },
            containerColor = V9Panel,
        )
    }

    V9SettingsScaffold("Notifications", onBack) {
        item {
            V9SectionLabel("NOTIFY ME ABOUT")
            V9Card {
                V9ToggleRow(Icons.Default.WbSunny, "Morning briefing", "Your day, weather and tasks at wake-up", morning, vm::setMorning)
                V9ToggleRow(Icons.Default.Schedule, "Promise reminders", "Things BADSHAH AI promised to remind you about", promises, vm::setPromises)
                V9ToggleRow(Icons.Default.Call, "Call summaries", "A short summary after each voice call", calls, vm::setCalls)
                V9ToggleRow(Icons.Default.NewReleases, "New features", "New BADSHAH AI releases and tools", features, vm::setFeatures)
                V9ToggleRow(Icons.Default.CardGiftcard, "Referral rewards", "When a friend joins with your code", rewards, vm::setRewards)
            }
        }
        item {
            // Proactive notifications (APK-DESIGN §5.4): max 3 per day, max 1 per type per day.
            V9SectionLabel("PROACTIVE — MAX 3 PER DAY")
            V9Card {
                V9ToggleRow(Icons.Default.BatteryAlert, "Battery alerts", "Battery below 20% — suggest Battery Saver", proBattery, vm::setProBattery)
                V9ToggleRow(Icons.Default.Notifications, "Storage alerts", "Less than 1 GB free — offer to clear cache", proStorage, vm::setProStorage)
                V9ToggleRow(Icons.Default.Schedule, "Reminder alerts", "A reminder is due within 1 hour", proReminders, vm::setProReminders)
                V9ToggleRow(Icons.Default.WbSunny, "Special days", "A special day is tomorrow", proSpecialDays, vm::setProSpecialDays)
                V9NoteCard("Proactive checks run on a schedule and on app start. At most 1 alert per type per day, and never more than 3 notifications in a day.")
            }
        }
        item {
            V9SectionLabel("QUIET HOURS")
            V9Card {
                V9ToggleRow(Icons.Default.Schedule, "Quiet hours", "No notifications between the times below", quiet, vm::setQuiet)
                V9Row(Icons.Default.Schedule, "Starts", quietStart, onClick = { pickStart = true })
                V9Row(Icons.Default.Schedule, "Ends", quietEnd, onClick = { pickEnd = true })
            }
        }
        item {
            V9Card {
                V9BlueButton("Test notification") { vm.testNotification(ctx) }
                msg?.let {
                    Text(it.second, color = if (it.first) V9Green else V9Amber, fontSize = 13.sp)
                    if (!it.first) {
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton({
                                ctx.startActivity(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                        .setData(Uri.parse("package:" + ctx.packageName))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }) { Text("Open system Settings", color = V9Blue, fontWeight = FontWeight.Bold) }
                        }
                    }
                }
            }
        }
    }
}
