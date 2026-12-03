package dev.pages.badshah222ai.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import dev.pages.badshah222ai.data.phone.PhoneExecutor
import dev.pages.badshah222ai.data.phone.PhoneResult
import dev.pages.badshah222ai.data.voice.live.LiveTools
import dev.pages.badshah222ai.data.worker.WorkerApi
import dev.pages.badshah222ai.domain.PhoneAction
import java.util.concurrent.TimeUnit

/**
 * v9.0 Integration (Team A) — executes the 17 Live tools the model can
 * call during a voice call ([LiveTools.NAMES]).
 *
 * Runs on the background thread the Live client dispatches tool calls on
 * (see NativeLiveClient.dispatchToolCall) — never on the UI thread, and
 * never blocking the voice: every tool answers at once (agent_task is the
 * one honest exception, see below).
 *
 * Mapping (per Team B DEV-LOG §7 + APK-DESIGN §5):
 * - Accessibility actions (type_text, tap_on_screen, scroll_screen,
 *   press_back, go_home, open_recents, open_notifications, read_screen)
 *   → [BadshahAccessibilityService]. When the service is off the result
 *   says so plainly ("noaccessibility" in v8.0 words) — never silently
 *   doing nothing. read_screen redacts password / OTP / card shapes
 *   ([ScreenTextRedaction]) and answers [ScreenShareService.SECURE_BLOCKED_MESSAGE]
 *   while a FLAG_SECURE window is in front, never guessing.
 * - open_app / open_youtube / open_whatsapp / whatsapp_by_name /
 *   set_torch / volume_control → [PhoneExecutor] (official intents +
 *   system APIs, on-device only). WhatsApp opens as a DRAFT — the user
 *   presses Send himself (WhatsApp allows no auto-send).
 * - agent_task / agent_result → the REAL Agent Computer path (Fix pass,
 *   2026-12-03): POST /api/agent/task {goal} with the Firebase ID token
 *   creates a queued `agent_tasks` row and returns a job id; the runner
 *   polls GET /api/agent/queue (runner key, server-side) and picks up
 *   status='queued' rows. agent_result reads GET /api/agent/tasks and
 *   reports the job's status/result. See data/worker/WorkerApi.kt — route
 *   shapes verified against the staged Worker source AND the live site.
 *   These two are the one honest exception to "every tool answers at
 *   once": the HTTP calls block the tool thread (which is already a
 *   background thread) for a few seconds while the job is created/checked.
 * - end_call → the goodbye line; the client ends the call ~1.5 s after
 *   the toolResponse (NativeLiveClient).
 *
 * "bas" never ends a call by itself — only the end_call tool (or the user
 * tapping End) does. The "bas hogaya" Live-OFF switch lives in
 * VoiceCallViewModelV9, which sees the transcripts.
 */
class LiveToolExecutor(context: Context) {
    private val appCtx = context.applicationContext
    private val phone = PhoneExecutor(appCtx)

    /** Job id of the Agent Computer task started in this call (if any) —
     *  agent_result looks this job up. One call at a time per executor. */
    private var lastAgentTaskId: String? = null

    /** Plain Firebase ID token for the Worker (verifyFirebaseToken). Null when signed out. */
    private fun workerToken(): String? {
        val user = FirebaseAuth.getInstance().currentUser ?: return null
        return runCatching { Tasks.await(user.getIdToken(false), 10, TimeUnit.SECONDS).token }.getOrNull()
    }

    fun execute(name: String, args: Map<String, Any?>): Map<String, Any?> {
        val text = runCatching { run(name, args) }.getOrElse { "Error: ${it.message?.take(80) ?: "failed"}" }
        return LiveTools.resultText(text)
    }

    private fun run(name: String, args: Map<String, Any?>): String = when (name) {
        LiveTools.OPEN_APP -> {
            val app = str(args, "app")
            if (app.isBlank()) "Which app should I open?"
            else when (val r = phone.execute(PhoneAction.OpenApp(app))) {
                is PhoneResult.Done -> r.message
                is PhoneResult.Failed -> r.message
                is PhoneResult.NeedPermission -> r.why
                PhoneResult.LaunchContactPicker -> "Could not open the app."
            }
        }
        LiveTools.OPEN_YOUTUBE -> {
            val q = str(args, "query")
            val url = "https://www.youtube.com/results?search_query=" + Uri.encode(q)
            try {
                val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage("com.google.android.youtube")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                appCtx.startActivity(i)
                "Opening YouTube for $q."
            } catch (e: Exception) {
                try {
                    appCtx.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                    "Opening YouTube for $q in the browser."
                } catch (e2: Exception) {
                    "Could not open YouTube."
                }
            }
        }
        LiveTools.OPEN_WHATSAPP -> {
            val number = str(args, "number")
            val message = str(args, "message")
            if (number.isBlank()) {
                when (val r = phone.execute(PhoneAction.OpenWhatsApp)) {
                    is PhoneResult.Done -> r.message
                    is PhoneResult.Failed -> r.message
                    is PhoneResult.NeedPermission -> r.why
                    PhoneResult.LaunchContactPicker -> "Could not open WhatsApp."
                }
            } else {
                when (val r = phone.execute(PhoneAction.WhatsAppMessage(number, message))) {
                    is PhoneResult.Done -> r.message
                    is PhoneResult.Failed -> r.message
                    is PhoneResult.NeedPermission -> r.why
                    PhoneResult.LaunchContactPicker -> "Could not open WhatsApp."
                }
            }
        }
        LiveTools.SET_TORCH -> {
            val on = bool(args, "on")
            when (val r = phone.execute(PhoneAction.Flashlight(on))) {
                is PhoneResult.Done -> r.message
                is PhoneResult.Failed -> r.message
                is PhoneResult.NeedPermission -> r.why
                PhoneResult.LaunchContactPicker -> "Could not switch the flashlight."
            }
        }
        LiveTools.VOLUME_CONTROL -> {
            val dir = str(args, "direction").ifBlank { "up" }
            when (val r = phone.execute(PhoneAction.Volume(dir))) {
                is PhoneResult.Done -> r.message
                is PhoneResult.Failed -> r.message
                is PhoneResult.NeedPermission -> r.why
                PhoneResult.LaunchContactPicker -> "Could not change the volume."
            }
        }
        LiveTools.TYPE_TEXT -> a11y { it.typeText(str(args, "text")) }
        LiveTools.TAP_ON_SCREEN -> a11y { it.tapText(str(args, "text")) }
        LiveTools.SCROLL_SCREEN -> a11y { it.scroll(str(args, "direction").ifBlank { "down" }) }
        LiveTools.PRESS_BACK -> a11y { it.goBack() }
        LiveTools.GO_HOME -> a11y { it.goHome() }
        LiveTools.OPEN_RECENTS -> a11y { it.goRecents() }
        LiveTools.OPEN_NOTIFICATIONS -> a11y { it.openNotifications() }
        LiveTools.READ_SCREEN -> {
            if (ScreenShareService.secureBlocked.value) {
                ScreenShareService.SECURE_BLOCKED_MESSAGE
            } else {
                a11y { ScreenTextRedaction.redact(it.readScreen()) }
            }
        }
        LiveTools.AGENT_TASK -> {
            // Fix pass (2026-12-03): real submission — POST /api/agent/task.
            // Blocking HTTP is fine here: this runs on the Live client's
            // background tool thread, and the job itself runs on the
            // Agent Computer (1–3 min), not on this thread.
            val goal = str(args, "task")
            if (goal.isBlank()) {
                "What should the computer do? Tell me the task in your own words."
            } else {
                val token = workerToken()
                if (token == null) {
                    "Sign in first — the Agent Computer needs your account."
                } else runCatching {
                    val id = WorkerApi.createAgentTaskBlocking(token, goal)
                    lastAgentTaskId = id
                    "Started on the Agent Computer (job $id). It usually takes 1–3 minutes — ask me for the result and I will check."
                }.getOrElse { e ->
                    "The Agent Computer could not start that task: ${e.message?.take(160) ?: "unknown error"}"
                }
            }
        }
        LiveTools.AGENT_RESULT -> {
            val id = lastAgentTaskId
            if (id == null) {
                "No Agent Computer task was started in this call yet — give me a task first and I will start it."
            } else {
                val token = workerToken()
                if (token == null) {
                    "Sign in first — checking the task needs your account."
                } else runCatching {
                    val info = WorkerApi.agentTaskBlocking(token, id)
                    when {
                        info == null -> "I could not find that task any more (job $id)."
                        info.status == "done" ->
                            info.result?.take(1500)?.ifBlank { null }
                                ?: "The computer finished, but reported no result text."
                        info.status == "failed" ->
                            "The computer could not finish it: ${info.error?.take(300) ?: "unknown error"}"
                        else -> "Still working on it (status: ${info.status}). The computer usually takes 1–3 minutes — ask me again in a bit."
                    }
                }.getOrElse { e ->
                    "I could not check the task right now: ${e.message?.take(160) ?: "unknown error"}"
                }
            }
        }
        LiveTools.WHATSAPP_BY_NAME -> {
            val contact = str(args, "contact")
            val message = str(args, "message")
            if (contact.isBlank()) "Whose WhatsApp chat should I open?"
            else when (val r = phone.execute(PhoneAction.WhatsAppMessage(contact, message))) {
                is PhoneResult.Done -> r.message
                is PhoneResult.Failed -> r.message
                is PhoneResult.NeedPermission -> r.why
                PhoneResult.LaunchContactPicker -> "Could not open WhatsApp."
            }
        }
        LiveTools.END_CALL -> "Goodbye."
        else -> "unknown tool: $name"
    }

    /** Runs an Accessibility verb, or says plainly that the service is off. */
    private fun a11y(fn: (BadshahAccessibilityService) -> String): String {
        val s = BadshahAccessibilityService.instance
            ?: return "Accessibility Control is off — turn it on in Settings so I can work inside other apps."
        return when (val r = runCatching { fn(s) }.getOrElse { "fail" }) {
            "off" -> "Accessibility Control is off — turn it on in Settings so I can work inside other apps."
            "fail" -> "That did not work on this screen."
            "noinput" -> "There is no text field on this screen to type into."
            else -> r.ifBlank { "Done." }
        }
    }

    private fun str(args: Map<String, Any?>, key: String): String =
        (args[key] as? String)?.trim() ?: ""

    private fun bool(args: Map<String, Any?>, key: String): Boolean =
        args[key] as? Boolean ?: (args[key] as? String)?.equals("true", ignoreCase = true) ?: false
}
