package dev.pages.badshah222ai.features.settings

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContactSupport
import androidx.compose.material.icons.filled.Help
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.QuestionAnswer
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.firebase.auth.FirebaseAuth
import dev.pages.badshah222ai.BadshahApp
import dev.pages.badshah222ai.BuildConfig
import dev.pages.badshah222ai.data.supabase.CloudException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

// A23 — Settings: Help & Report (APK-DESIGN §3).
// Report-an-Issue sends a REAL support ticket through the same cloud call
// the v8.0 Help screen uses (Supabase support_tickets) — no new backend.
// Version comes from BuildConfig. Updates come ONLY as a new APK, never
// from the website — the "Check for updates" button opens the official
// download page instead of pretending an in-app update exists.

const val ROUTE_A23_HELP_REPORT = "a23_help_report"
const val V9_DOWNLOAD_URL = "https://badshah222-ai.pages.dev/"

private val V9_FAQ = listOf(
    "Do I need an API key?" to "Yes. BADSHAH AI has no shared key. Add your own free Gemini key in Settings — it is needed for the Live voice call. Chat can also run on the built-in engine.",
    "Where is my API key stored?" to "Only on your phone, encrypted with Android Keystore. It is never uploaded, and nobody at BADSHAH AI can see it.",
    "Why does the mic not work?" to "Allow the Microphone permission in system Settings, and make sure Google speech services are installed. Some languages need internet for recognition.",
    "Is my chat private?" to "Chats are saved on your phone and, when cloud sync is on, in your own protected account area. Support only ever sees counts, never message text.",
    "Will the assistant call or text without asking?" to "No. Calls open the dialer and messages open the composer pre-filled — you always press the final button, and the app asks you to confirm first.",
    "How do I update the app?" to "Updates come only as a new APK from the official download page — never from inside the app, and never from the website acting on the installed app.",
    "What is the floating orb?" to "The red orb floats over other apps. Tap it to talk, long-press to hide it. It needs the \"Draw over other apps\" permission (Settings > Default Assistant).",
    "Why does Play Protect warn about the app?" to "Sideloaded builds can trigger Play Protect. The fix is the Play Store release — v9.0 is built native for exactly that.",
)

private const val V9_TUTORIAL =
    "1) Sign in with your account.\n" +
        "2) Open AI Chat — the app opens straight into chat.\n" +
        "3) Tap the orb or Voice Call to talk live (needs your Gemini key).\n" +
        "4) Ask for an image, a video, or a website — by voice or by typing.\n" +
        "5) Settings holds everything else: voice, theme, language, locks, data."

class HelpReportViewModelV9(app: Application) : V9SettingsViewModel(app) {
    private val container = (app as BadshahApp).container
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    val msg = UiMsg()

    /** REAL ticket send — same cloud call as the v8.0 Help screen. */
    fun submitReport(topic: String, message: String, done: () -> Unit) = viewModelScope.launch {
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (uid == null) {
            msg.err("Sign in first — reports are filed on your account.")
            return@launch
        }
        if (topic.isBlank() || message.isBlank()) {
            msg.err("Fill in the topic and the message first.")
            return@launch
        }
        _busy.value = true
        try {
            container.cloud.createTicket(uid, topic.trim(), "general", message.trim())
            msg.ok("Report sent. Support will reply here and by email.")
            done()
        } catch (e: CloudException) {
            msg.err("Could not send: ${e.message}")
        } finally {
            _busy.value = false
        }
    }

    fun copyDiagnostics(ctx: Context) {
        val user = FirebaseAuth.getInstance().currentUser
        val status = readPermissionStatus(ctx)
        val info = buildString {
            append("BADSHAH AI diagnostics\n")
            append("Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n")
            append("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
            append("Device: ${Build.MANUFACTURER} ${Build.MODEL}\n")
            append("Signed in: ${user != null}\n")
            append("Overlay granted: ${status.overlayGranted}\n")
            append("Accessibility on: ${status.accessibilityOn}\n")
            append("Default assistant: ${status.isDefaultAssistant}\n")
            append("Floating orb running: ${dev.pages.badshah222ai.core.FloatingOrbService.running}\n")
        }
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("BADSHAH AI diagnostics", info))
        msg.ok("Debug info copied — paste it into your report.")
    }
}

@Composable
fun HelpReportScreenV9(onBack: () -> Unit, vm: HelpReportViewModelV9 = viewModel()) {
    val ctx = LocalContext.current
    val busy by vm.busy.collectAsState()
    val msg by vm.msg.msg.collectAsState()
    var query by remember { mutableStateOf("") }
    var topic by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var tutorialOpen by remember { mutableStateOf(false) }
    var openFaq by remember { mutableStateOf<String?>(null) }

    val filteredFaq = remember(query) {
        if (query.isBlank()) V9_FAQ
        else V9_FAQ.filter {
            it.first.contains(query, ignoreCase = true) || it.second.contains(query, ignoreCase = true)
        }
    }

    V9SettingsScaffold("Help & Report", onBack) {
        item {
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Search help") },
                leadingIcon = { androidx.compose.material3.Icon(Icons.Default.Search, null, tint = V9Blue) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = V9Ink, unfocusedTextColor = V9Ink,
                    focusedBorderColor = V9Blue, unfocusedBorderColor = V9Line2,
                    focusedLabelColor = V9Mut, unfocusedLabelColor = V9Mut,
                ),
            )
        }
        item {
            V9SectionLabel("HELP")
            V9Card {
                V9Row(Icons.Default.QuestionAnswer, "FAQ", null) {
                    Text("${filteredFaq.size} answers", color = V9Mut, fontSize = 13.sp)
                }
                filteredFaq.forEach { (q, a) ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { openFaq = if (openFaq == q) null else q }
                            .padding(vertical = 4.dp),
                    ) {
                        Text(q, color = V9Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        if (openFaq == q) {
                            Text(a, color = V9Mut, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
                if (filteredFaq.isEmpty()) {
                    Text("No answers match \"$query\". Try different words, or send a report below.", color = V9Mut, fontSize = 14.sp)
                }
            }
        }
        item {
            V9Card {
                V9Row(Icons.Default.PlayCircle, "Tutorial", "Get started in 5 steps", onClick = { tutorialOpen = !tutorialOpen }) {
                    Text(if (tutorialOpen) "Hide" else "Show", color = V9Gold, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                if (tutorialOpen) {
                    Text(V9_TUTORIAL, color = V9Mut, fontSize = 14.sp)
                }
                V9Row(
                    Icons.Default.ContactSupport, "Contact Support",
                    "WhatsApp — fastest reply",
                    onClick = {
                        ctx.startActivity(
                            Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://wa.me/923251787969"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    },
                )
            }
        }
        item {
            V9SectionLabel("REPORT AN ISSUE")
            V9Card {
                OutlinedTextField(
                    topic, { topic = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Topic") },
                    leadingIcon = { androidx.compose.material3.Icon(Icons.Default.BugReport, null, tint = V9Blue) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = V9Ink, unfocusedTextColor = V9Ink,
                        focusedBorderColor = V9Blue, unfocusedBorderColor = V9Line2,
                        focusedLabelColor = V9Mut, unfocusedLabelColor = V9Mut,
                    ),
                )
                OutlinedTextField(
                    body, { body = it }, Modifier.fillMaxWidth(), minLines = 3,
                    label = { Text("What happened?") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = V9Ink, unfocusedTextColor = V9Ink,
                        focusedBorderColor = V9Blue, unfocusedBorderColor = V9Line2,
                        focusedLabelColor = V9Mut, unfocusedLabelColor = V9Mut,
                    ),
                )
                V9BlueButton("Send report", enabled = !busy, onClick = { vm.submitReport(topic, body) { topic = ""; body = "" } })
                msg?.let {
                    Text(it.second, color = if (it.first) V9Green else V9Red2, fontSize = 13.sp)
                }
            }
        }
        item {
            V9SectionLabel("APP VERSION")
            V9Card {
                V9Row(
                    Icons.Default.Info, "BADSHAH AI",
                    "Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                )
                Text(
                    "Updates come only as a new APK — never from the website. The button below opens the official download page.",
                    color = V9Mut, fontSize = 13.sp,
                )
                V9OutlineButton("Check for updates") {
                    ctx.startActivity(
                        Intent(Intent.ACTION_VIEW, android.net.Uri.parse(V9_DOWNLOAD_URL))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
                V9Row(Icons.Default.Help, "Diagnostics", "Copy debug info for a report", onClick = { vm.copyDiagnostics(ctx) })
            }
        }
    }
}
