package dev.pages.badshah222ai.features.settings

import android.app.Activity
import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.firebase.auth.FirebaseAuth
import dev.pages.badshah222ai.BadshahApp
import dev.pages.badshah222ai.core.AppLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

// A18 — Settings: App Lock & Security (APK-DESIGN §3, §5.5).
// Face Lock / voice-print are CONVENIENCE locks, NOT biometric-grade
// (APK-DESIGN §8 — documented here in code and shown in the UI).
// PIN + fingerprint enrolment are wired in the integration pass (AppLock
// PIN store + BiometricPrompt, androidx.biometric in build.gradle.kts):
// choosing a method saves it, and the enrolment itself runs here — the
// screen shows the real enrolled / pending state, never "setup pending"
// as a permanent label.

const val ROUTE_A18_APP_LOCK = "a18_app_lock"

class AppLockViewModelV9(app: Application) : V9SettingsViewModel(app) {
    private val container = (app as BadshahApp).container
    // Wired (Integration, Team A): real on-device voice-print store.
    private val voicePrint: VoicePrintRepository = RealVoicePrintRepository(appCtx)
    private val auth = FirebaseAuth.getInstance()

    private val _lockEnabled = MutableStateFlow(prefs.appLockEnabled)
    val lockEnabled: StateFlow<Boolean> = _lockEnabled
    private val _lockMethod = MutableStateFlow(prefs.lockMethod)
    val lockMethod: StateFlow<String> = _lockMethod
    private val _pinSet = MutableStateFlow(AppLock.hasPin(container.store))
    val pinSet: StateFlow<Boolean> = _pinSet
    private val _fingerprintEnrolled = MutableStateFlow(prefs.biometricEnrolled)
    val fingerprintEnrolled: StateFlow<Boolean> = _fingerprintEnrolled
    private val _voicePrintStatus = MutableStateFlow("Not enrolled")
    val voicePrintStatus: StateFlow<String> = _voicePrintStatus
    private val _email = MutableStateFlow(auth.currentUser?.email ?: "")
    val email: StateFlow<String> = _email
    val msg = UiMsg()

    // ---- Active sessions (Feature Gaps pass, 2026-12-03) ----
    // What this phone CAN know: this device's session, recorded locally
    // (ActiveSessionStore) + Firebase metadata. Firebase Auth has NO
    // client API to list other devices or revoke their tokens — that is
    // Admin-SDK-only (revokeRefreshTokens) behind a Cloud Function that
    // does not exist yet. No other-device list is shown, ever, rather
    // than an invented one; the screen states the missing server piece.
    private val sessionStore = ActiveSessionStore(appCtx)
    private val _sessions = MutableStateFlow<List<ActiveSession>>(emptyList())
    val sessions: StateFlow<List<ActiveSession>> = _sessions

    init {
        viewModelScope.launch { _voicePrintStatus.value = voicePrint.statusText() }
        refreshSessions()
    }

    fun refreshSessions() {
        sessionStore.recordThisDevice()
        _sessions.value = listOfNotNull(sessionStore.currentSession(auth))
        _email.value = auth.currentUser?.email ?: ""
    }

    /** Sign out THIS device (real). Other devices cannot be force-signed-out from this phone yet. */
    fun signOutThisDevice() {
        auth.signOut()
        refreshSessions()
        msg.ok("Signed out on this device.")
    }

    /** Two-step "Log out all": signs this device out now. Server-side
     *  revocation of other devices' sessions needs a Cloud Function
     *  (Firebase Admin revokeRefreshTokens) — that server piece does not
     *  exist yet, so other devices are NOT force-signed-out by this tap.
     *  The confirm dialog says so plainly. */
    fun logOutAll() {
        auth.signOut()
        refreshSessions()
        msg.ok("Signed out on this device. Other devices cannot be force-signed-out from this phone yet — that needs the server revocation (Cloud Function) which is not built yet.")
    }

    fun setLockEnabled(on: Boolean) {
        prefs.appLockEnabled = on
        _lockEnabled.value = on
        if (on && prefs.lockMethod == "none") {
            msg.err("Pick a lock method below (PIN or Fingerprint) — the lock needs a method to work.")
        }
    }

    /** Choosing a method is saved; the enrolment itself runs from the screen. */
    fun setLockMethod(method: String) {
        prefs.lockMethod = method
        _lockMethod.value = method
        if (method == "pin" && !_pinSet.value) {
            msg.err("PIN chosen — tap \"Set PIN\" below to choose your PIN.")
        } else if (method == "fingerprint" && !_fingerprintEnrolled.value) {
            msg.err("Fingerprint chosen — tap \"Enrol\" below and place your finger on the sensor.")
        }
    }

    /** PIN setup: 4–8 digits, entered twice. Stored as a SHA-256 hash only. */
    fun setPin(pin: String, confirm: String) {
        if (pin != confirm) {
            msg.err("The two PINs do not match — try again.")
            return
        }
        if (!AppLock.isPinValid(pin)) {
            msg.err("PIN must be 4–8 digits.")
            return
        }
        if (!AppLock.setPin(container.store, pin)) {
            msg.err("PIN could not be saved — try again.")
            return
        }
        prefs.lockMethod = "pin"
        _lockMethod.value = "pin"
        _pinSet.value = true
        msg.ok("PIN set. App Lock will ask for it every time the app opens.")
    }

    /**
     * Fingerprint enrolment: one BiometricPrompt challenge. On success the
     * method + enrolled flag persist, so the AppNav lock gate accepts a
     * fingerprint. On failure the human-readable reason is shown — the
     * prompt needs a resumed FragmentActivity, so the screen passes its
     * own Activity (explicit tap, never auto-prompted).
     */
    fun enrolFingerprint(activity: Activity) {
        val frag = activity as? FragmentActivity
        if (frag == null) {
            msg.err("Fingerprint enrolment needs the app's main screen — try again from Settings.")
            return
        }
        AppLock.authenticate(frag, "Enrol fingerprint") { ok, reason ->
            if (ok) {
                prefs.lockMethod = "fingerprint"
                prefs.biometricEnrolled = true
                _lockMethod.value = "fingerprint"
                _fingerprintEnrolled.value = true
                msg.ok("Fingerprint enrolled. App Lock will ask for it every time the app opens.")
            } else {
                msg.err(reason ?: "Fingerprint enrolment failed.")
            }
        }
    }

    /** Voice-print enrolment (3 samples, on-device only). */
    fun startVoicePrintEnrolment() = viewModelScope.launch {
        val ok = runCatching { voicePrint.startEnrolment() }.getOrDefault(false)
        _voicePrintStatus.value = voicePrint.statusText()
        if (ok) msg.ok("Voice-print enrolled — it never leaves this phone.")
        else msg.err("Voice-print enrolment could not start — try again.")
    }

}

@Composable
fun AppLockScreenV9(onBack: () -> Unit, vm: AppLockViewModelV9 = viewModel()) {
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    val lockOn by vm.lockEnabled.collectAsState()
    val method by vm.lockMethod.collectAsState()
    val pinSet by vm.pinSet.collectAsState()
    val fingerprintEnrolled by vm.fingerprintEnrolled.collectAsState()
    val vpStatus by vm.voicePrintStatus.collectAsState()
    val sessions by vm.sessions.collectAsState()
    val msg by vm.msg.msg.collectAsState()
    var logOutOpen by remember { mutableStateOf(false) }
    var pinDialogOpen by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }
    var pinConfirm by remember { mutableStateOf("") }

    if (pinDialogOpen) {
        AlertDialog(
            onDismissRequest = { pinDialogOpen = false; pin = ""; pinConfirm = "" },
            title = { Text("Set your PIN", color = V9Ink) },
            text = {
                Column {
                    Text("4–8 digits. It is stored as a hash on this phone only — never as the digits themselves.", color = V9Mut, fontSize = 13.sp)
                    OutlinedTextField(
                        pin, { if (it.length <= 8 && it.all { c -> c.isDigit() }) pin = it },
                        label = { Text("PIN") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        pinConfirm, { if (it.length <= 8 && it.all { c -> c.isDigit() }) pinConfirm = it },
                        label = { Text("Confirm PIN") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton({
                    vm.setPin(pin, pinConfirm)
                    pinDialogOpen = false; pin = ""; pinConfirm = ""
                }) { Text("Save PIN", color = V9Blue, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton({ pinDialogOpen = false; pin = ""; pinConfirm = "" }) { Text("Cancel", color = V9Mut) } },
            containerColor = V9Panel,
        )
    }

    if (logOutOpen) {
        AlertDialog(
            onDismissRequest = { logOutOpen = false },
            title = { Text("Log out everywhere?", color = V9Ink) },
            text = {
                Text(
                    "This signs you out on this device now. Other devices cannot be force-signed-out from this phone yet — that needs a server change (a Cloud Function calling Firebase Admin revokeRefreshTokens) which is not built yet.",
                    color = V9Mut,
                )
            },
            confirmButton = {
                TextButton({ logOutOpen = false; vm.logOutAll() }) {
                    Text("Log out all", color = V9Red2, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = { TextButton({ logOutOpen = false }) { Text("Cancel", color = V9Mut) } },
            containerColor = V9Panel,
        )
    }

    V9SettingsScaffold("App Lock & Security", onBack) {
        item {
            V9SectionLabel("APP LOCK")
            V9Card {
                V9ToggleRow(
                    Icons.Default.Lock, "App Lock",
                    "Ask for your lock method every time the app opens",
                    lockOn, vm::setLockEnabled,
                )
                Text("Lock method", color = V9Ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                listOf("pin" to "PIN", "fingerprint" to "Fingerprint").forEach { (value, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = method == value,
                            onClick = { vm.setLockMethod(value) },
                            colors = RadioButtonDefaults.colors(selectedColor = V9Gold, unselectedColor = V9Mut2),
                        )
                        Text(label, color = V9Ink, fontSize = 15.sp)
                        if (method == value) {
                            // Real enrolled / pending state — never a permanent
                            // "setup pending" label.
                            if (value == "pin") {
                                if (pinSet) Text("  —  PIN set", color = V9Green, fontSize = 13.sp)
                                else Text("  —  not set", color = V9Amber, fontSize = 13.sp)
                            } else {
                                if (fingerprintEnrolled) Text("  —  enrolled", color = V9Green, fontSize = 13.sp)
                                else Text("  —  not enrolled", color = V9Amber, fontSize = 13.sp)
                            }
                        }
                    }
                }
                if (method == "pin") {
                    V9OutlineButton(if (pinSet) "Change PIN" else "Set PIN") { pinDialogOpen = true }
                }
                if (method == "fingerprint" && !fingerprintEnrolled) {
                    V9OutlineButton("Enrol fingerprint") { activity?.let { vm.enrolFingerprint(it) } }
                }
                msg?.let {
                    Text(it.second, color = if (it.first) V9Green else V9Amber, fontSize = 13.sp)
                }
            }
        }
        item {
            V9SectionLabel("VOICE-PRINT & FACE LOCK")
            V9Card {
                V9Row(
                    Icons.Default.Fingerprint, "Voice-print lock",
                    "Status: $vpStatus — tap to ${if (vpStatus == "Enrolled") "re-enrol" else "enrol"}",
                    onClick = { vm.startVoicePrintEnrolment() },
                )
                V9Row(
                    Icons.Default.Face, "Face Lock",
                    "On — BADSHAH's face in chat and calls is locked and never changes",
                ) { V9StatusChip("On", true) }
                V9NoteCard("Face Lock and voice-print are convenience locks — they stop a casual look at your phone, they are NOT biometric-grade security. A PIN or fingerprint is the real lock.")
            }
        }
        item {
            V9SectionLabel("ACTIVE SESSIONS")
            V9Card {
                if (sessions.isEmpty()) {
                    Text(
                        "Not signed in — no active session on this device.",
                        color = V9Mut, fontSize = 13.sp,
                    )
                } else {
                    sessions.forEach { s ->
                        V9Row(
                            Icons.Default.PhoneAndroid, s.deviceLabel,
                            "${s.email.ifBlank { "signed in" }} · ${s.provider}\nSigned in ${formatSessionTime(s.signedInSinceMs)} · Last active ${formatSessionTime(s.lastActiveMs)}",
                        ) { V9StatusChip("Current device", true) }
                    }
                    V9OutlineButton("Sign out this device") { vm.signOutThisDevice() }
                }
                Text(
                    "Other devices: this phone cannot list them yet. Listing other devices and force-signing them out needs a server session API — a Cloud Function calling Firebase Admin revokeRefreshTokens — which does not exist yet. No other-device list is shown here rather than an invented one.",
                    color = V9Mut, fontSize = 13.sp,
                )
                V9RedButton("Log out all") { logOutOpen = true }
                msg?.let {
                    Text(it.second, color = if (it.first) V9Green else V9Amber, fontSize = 13.sp)
                }
            }
        }
        item {
            V9SectionLabel("SECURITY TIPS")
            V9Card {
                Column(Modifier.padding(start = 4.dp)) {
                    Text("• Your Gemini key never leaves this phone.", color = V9Mut, fontSize = 13.sp)
                    Text("• Never share your referral code as a password — it is not one.", color = V9Mut, fontSize = 13.sp)
                    Text("• BADSHAH AI will never ask for your password in a chat.", color = V9Mut, fontSize = 13.sp)
                    Text("• Turn App Lock on if anyone else picks up your phone.", color = V9Mut, fontSize = 13.sp)
                }
                V9Row(Icons.Default.Shield, "Security", "Convenience locks + a real PIN/fingerprint lock", onClick = null)
            }
        }
    }
}
