package dev.pages.badshah222ai.features.settings

import android.app.Application
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.graphics.drawable.IconCompat
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Accessibility
import androidx.compose.material.icons.filled.Assistant
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.sp
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pages.badshah222ai.BadshahApp
import dev.pages.badshah222ai.core.BadshahAccessibilityService
import dev.pages.badshah222ai.core.EnginePrefs
import dev.pages.badshah222ai.core.FloatingOrbService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

// A21 — Settings: Default Assistant & Home Screen (APK-DESIGN §3, §5.2, §5.4).
// HONESTY (binding): if a feature cannot be built, its row is REMOVED, not
// faked. Everything on this screen is real (RoleManager assistant role,
// pinned shortcut, overlay toggle, permission checks, proactive toggles +
// history/undo wired to ProactiveEngine in the integration pass).
// Accessibility note states plainly what is lost without it: without
// Accessibility the app can still open other apps by Intent and still float
// over the screen — only working INSIDE other apps (typing, tapping,
// reading their screens) is lost (Boss-verified answer, 2026-12-02).

const val ROUTE_A21_DEFAULT_ASSISTANT = "a21_default_assistant"

class DefaultAssistantViewModelV9(app: Application) : V9SettingsViewModel(app) {
    private val container = (app as BadshahApp).container
    private val enginePrefs = EnginePrefs(app)
    // Wired (Integration, Team A): real ProactiveEngine history + undo.
    private val proactiveRepo: ProactiveRepository = RealProactiveRepository(container.proactive)

    private val _proactiveMaster = MutableStateFlow(prefs.proactiveEnabled)
    val proactiveMaster: StateFlow<Boolean> = _proactiveMaster
    private val _proBattery = MutableStateFlow(prefs.proactiveBattery)
    val proBattery: StateFlow<Boolean> = _proBattery
    private val _proStorage = MutableStateFlow(prefs.proactiveStorage)
    val proStorage: StateFlow<Boolean> = _proStorage
    private val _proReminders = MutableStateFlow(prefs.proactiveReminders)
    val proReminders: StateFlow<Boolean> = _proReminders
    private val _proSpecialDays = MutableStateFlow(prefs.proactiveSpecialDays)
    val proSpecialDays: StateFlow<Boolean> = _proSpecialDays
    private val _history = MutableStateFlow<List<ProactiveAction>>(emptyList())
    val history: StateFlow<List<ProactiveAction>> = _history
    val msg = UiMsg()

    init {
        viewModelScope.launch {
            _history.value = proactiveRepo.history()
        }
    }

    // Dual-write: ProactiveEngine reads EnginePrefs; V9Prefs holds the
    // Settings-screen value. Both are updated so the engine and the
    // screen never disagree.
    fun setProactiveMaster(v: Boolean) { prefs.proactiveEnabled = v; enginePrefs.proactiveEnabled = v; _proactiveMaster.value = v }
    fun setProBattery(v: Boolean) { prefs.proactiveBattery = v; enginePrefs.proactiveBattery = v; _proBattery.value = v }
    fun setProStorage(v: Boolean) { prefs.proactiveStorage = v; enginePrefs.proactiveStorage = v; _proStorage.value = v }
    fun setProReminders(v: Boolean) { prefs.proactiveReminders = v; enginePrefs.proactiveReminders = v; _proReminders.value = v }
    fun setProSpecialDays(v: Boolean) { prefs.proactiveSpecialDays = v; enginePrefs.proactiveSpecialDays = v; _proSpecialDays.value = v }

    fun undoAction(id: String) = viewModelScope.launch {
        val ok = proactiveRepo.undo(id)
        if (ok) {
            _history.value = proactiveRepo.history()
            msg.ok("Undone.")
        } else {
            msg.err("That action cannot be undone — only the night-brightness dimming can be restored.")
        }
    }
}

/** Real permission checks — no invented statuses. */
data class V9PermissionStatus(
    val overlayGranted: Boolean,
    val accessibilityOn: Boolean,
    val isDefaultAssistant: Boolean,
)

fun readPermissionStatus(ctx: Context): V9PermissionStatus {
    val overlay = Settings.canDrawOverlays(ctx)
    val enabledServices = Settings.Secure.getString(
        ctx.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
    ) ?: ""
    val accessibility = enabledServices.contains(BadshahAccessibilityService::class.java.name)
    var assistant = false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val rm = ctx.getSystemService(RoleManager::class.java)
        assistant = rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT) &&
            rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)
    }
    return V9PermissionStatus(overlay, accessibility, assistant)
}

@Composable
fun DefaultAssistantScreenV9(onBack: () -> Unit, vm: DefaultAssistantViewModelV9 = viewModel()) {
    val ctx = LocalContext.current
    val master by vm.proactiveMaster.collectAsState()
    val proBattery by vm.proBattery.collectAsState()
    val proStorage by vm.proStorage.collectAsState()
    val proReminders by vm.proReminders.collectAsState()
    val proSpecialDays by vm.proSpecialDays.collectAsState()
    val history by vm.history.collectAsState()
    val msg by vm.msg.msg.collectAsState()

    var orbOn by remember {
        // Persisted orb choice (Integration, Team A): MainActivity's cold
        // start reads the same "badshah_orb"/"orb_enabled" pref, so the
        // orb the user left on comes back after a restart.
        mutableStateOf(
            ctx.getSharedPreferences("badshah_orb", Context.MODE_PRIVATE)
                .getBoolean("orb_enabled", FloatingOrbService.running),
        )
    }
    var status by remember { mutableStateOf(readPermissionStatus(ctx)) }

    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { status = readPermissionStatus(ctx) }
    val overlayLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        status = readPermissionStatus(ctx)
        orbOn = FloatingOrbService.running
    }

    fun requestAssistantRole() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            vm.msg.err("Default Assistant needs Android 10 or newer.")
            return
        }
        val rm = ctx.getSystemService(RoleManager::class.java) ?: return
        if (!rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
            vm.msg.err("This phone does not offer the Assistant role.")
            return
        }
        roleLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT))
    }

    fun addToHomeScreen() {
        val shortcut = ShortcutInfoCompat.Builder(ctx, "badshah_ai_chat")
            .setShortLabel("BADSHAH AI")
            .setLongLabel("BADSHAH AI — Ask anything")
            .setIcon(IconCompat.createWithResource(ctx, dev.pages.badshah222ai.R.drawable.ic_launcher_fg))
            .setIntent(
                Intent(Intent.ACTION_MAIN).setPackage(ctx.packageName)
                    .addCategory(Intent.CATEGORY_LAUNCHER),
            )
            .build()
        if (ShortcutManagerCompat.isRequestPinShortcutSupported(ctx)) {
            ShortcutManagerCompat.requestPinShortcut(ctx, shortcut, null)
        } else {
            vm.msg.err("This launcher does not support pinned shortcuts. Long-press the BADSHAH AI app icon and drag it to your home screen instead.")
        }
    }

    fun toggleOrb(on: Boolean) {
        // Persist the choice — MainActivity's cold start reads it.
        ctx.getSharedPreferences("badshah_orb", Context.MODE_PRIVATE)
            .edit().putBoolean("orb_enabled", on).apply()
        if (on) {
            if (Settings.canDrawOverlays(ctx)) {
                FloatingOrbService.start(ctx)
                orbOn = true
            } else {
                overlayLauncher.launch(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:" + ctx.packageName),
                    ),
                )
                vm.msg.err("Allow \"Draw over other apps\" first — Android asks once, then the orb can float.")
            }
        } else {
            FloatingOrbService.stop(ctx)
            orbOn = false
        }
        status = readPermissionStatus(ctx)
    }

    V9SettingsScaffold("Default Assistant & Home Screen", onBack) {
        item {
            V9SectionLabel("ASSISTANT")
            V9Card {
                V9Row(
                    Icons.Default.Assistant, "Set as Default Assistant",
                    if (status.isDefaultAssistant) "BADSHAH AI is your default assistant" else "Long-press home to talk to BADSHAH AI",
                ) { V9StatusChip(if (status.isDefaultAssistant) "Set" else "Not set", status.isDefaultAssistant) }
                V9RedButton(
                    if (status.isDefaultAssistant) "Default assistant is set" else "Set as Default Assistant",
                    enabled = !status.isDefaultAssistant,
                    onClick = ::requestAssistantRole,
                )
                V9Row(Icons.Default.Home, "Add to Home Screen", "Pin a BADSHAH AI shortcut on your home screen") {
                    V9OutlineButton("Add", onClick = ::addToHomeScreen)
                }
                msg?.let {
                    Text(it.second, color = if (it.first) V9Green else V9Amber, fontSize = 13.sp)
                }
            }
        }
        item {
            V9SectionLabel("FLOATING ORB")
            V9Card {
                V9ToggleRow(
                    Icons.Default.Visibility, "Floating orb",
                    "Draw over other apps — the red orb floats on top of other apps",
                    orbOn, ::toggleOrb,
                )
                V9NoteCard("The orb is 64dp, draggable, bottom-right. Tap it to talk; long-press to hide it.")
            }
        }
        item {
            V9SectionLabel("ACCESSIBILITY — SCREEN READING")
            V9Card {
                V9Row(
                    Icons.Default.Accessibility, "Accessibility service",
                    if (status.accessibilityOn) "On — BADSHAH AI can read and work inside other apps" else "Off — turn it on in system Settings",
                ) { V9StatusChip(if (status.accessibilityOn) "On" else "Off", status.accessibilityOn) }
                V9NoteCard(
                    "Without Accessibility, BADSHAH AI can still open other apps for you and still float over your screen — only working INSIDE other apps is lost: typing, tapping and reading their screens. " +
                        "Android never grants silent screen capture: every screen-watch session still asks you once with the system dialog.",
                )
                V9OutlineButton("Open Accessibility Settings") {
                    ctx.startActivity(
                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
        }
        item {
            // Proactive settings (APK-DESIGN §5.4): master default ON + per-type toggles + history with undo.
            V9SectionLabel("PROACTIVE — WHAT SHE DOES ON HER OWN")
            V9Card {
                V9ToggleRow(
                    Icons.Default.BatteryAlert, "Proactive actions",
                    "Let BADSHAH AI act herself on safe things (default ON)",
                    master, vm::setProactiveMaster,
                )
                V9ToggleRow(Icons.Default.BatteryAlert, "Battery below 20%", "Suggest Battery Saver (suggest-only — apps cannot turn it on)", proBattery, vm::setProBattery)
                V9ToggleRow(Icons.Default.Notifications, "Storage below 1 GB", "Offer to clear BADSHAH AI's own cache", proStorage, vm::setProStorage)
                V9ToggleRow(Icons.Default.Schedule, "Reminders due in 1 hour", "Remind you in chat and with a notification", proReminders, vm::setProReminders)
                V9ToggleRow(Icons.Default.WbSunny, "Special day tomorrow", "Mention it in the morning greeting", proSpecialDays, vm::setProSpecialDays)
                Text(
                    "She only ever acts ALONE on three safe things: clear her own cache, set a reminder, lower brightness at night. Everything else — delete, send, pay, share, passwords — always asks you first.",
                    color = V9Mut, fontSize = 13.sp,
                )
            }
        }
        item {
            V9SectionLabel("WHAT BADSHAH AI DID ON HER OWN")
            V9Card {
                if (history.isEmpty()) {
                    V9Row(Icons.Default.History, "No actions yet", "Actions she takes herself will appear here, with Undo")
                } else {
                    history.forEach { a ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                                Text(a.title, color = V9Ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                Text("${a.detail} — ${a.whenText}", color = V9Mut, fontSize = 13.sp)
                            }
                            if (a.canUndo) {
                                V9OutlineButton("Undo") { vm.undoAction(a.id) }
                            }
                        }
                    }
                }
            }
        }
        item {
            V9SectionLabel("PERMISSIONS STATUS")
            V9Card {
                V9Row(Icons.Default.Visibility, "Draw over other apps", if (status.overlayGranted) "Granted" else "Not granted") {
                    V9StatusChip(if (status.overlayGranted) "Granted" else "Off", status.overlayGranted)
                }
                V9Row(Icons.Default.Accessibility, "Accessibility", if (status.accessibilityOn) "Enabled" else "Disabled") {
                    V9StatusChip(if (status.accessibilityOn) "Enabled" else "Off", status.accessibilityOn)
                }
                V9Row(Icons.Default.Assistant, "Default assistant", if (status.isDefaultAssistant) "BADSHAH AI" else "Not set") {
                    V9StatusChip(if (status.isDefaultAssistant) "Set" else "Not set", status.isDefaultAssistant)
                }
                V9Row(Icons.Default.CheckCircle, "Floating orb service", if (orbOn) "Running" else "Stopped") {
                    V9StatusChip(if (orbOn) "Running" else "Off", orbOn)
                }
            }
        }
    }
}
