package dev.pages.badshah222ai.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import dev.pages.badshah222ai.core.AutomationEngine
import dev.pages.badshah222ai.core.AutomationRequest
import dev.pages.badshah222ai.data.phone.PhoneExecutor
import dev.pages.badshah222ai.data.phone.PhoneResult
import dev.pages.badshah222ai.data.voice.live.LiveTools
import dev.pages.badshah222ai.data.worker.WorkerApi
import dev.pages.badshah222ai.domain.PhoneAction
import org.json.JSONArray
import org.json.JSONObject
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
 * v9.0 Accessibility port (2026-12-03, ACCESSIBILITY-PORT.md) — 8 more
 * host tools restoring the v8.0 website verbs that had no caller in
 * native v9.0: form_fill / submit_form / press_send (mutating form
 * verbs), last_actions (read-only audit log), skill_record_start /
 * skill_record_stop / skill_list / skill_replay. The four mutating
 * verbs run ONLY after the user taps Confirm on the native confirm
 * sheet ([A11yConfirmGate]) — the tools declare NO `confirmed`
 * parameter, the model can never pass "yes", and the executor passes
 * "yes" to the service only after a real tap. Cancel / timeout /
 * no-sheet-surface all mean NOT confirmed: nothing runs, and the
 * result tells the model to ask the user again. Sensitive fields
 * (password / OTP / card / CVV / PIN labels) are refused BEFORE the
 * gate — they are never filled, and field values are never echoed
 * back in a tool result (only labels + counts). Mutating verbs also
 * refuse while a FLAG_SECURE window is in front, like read_screen.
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
        // ---- v9.0 Accessibility port: form verbs + audit log + skills ----
        LiveTools.FORM_FILL -> formFill(str(args, "fields"))
        LiveTools.SUBMIT_FORM -> gatedSubmitOrSend(
            verb = "form-submit",
            title = "Submit this form?",
            summary = "BADSHAH AI will tap the Submit / Save / Send button on the current screen.",
        ) { it.submitForm("yes") }
        LiveTools.PRESS_SEND -> gatedSubmitOrSend(
            verb = "press-send",
            title = "Send this message?",
            summary = "BADSHAH AI will tap the Send button on the current screen.",
        ) { it.pressSend("yes") }
        LiveTools.LAST_ACTIONS -> {
            val raw = a11y { ScreenTextRedaction.redact(it.lastActionsJson()) }
            if (raw == "[]") {
                "No Accessibility actions yet on this phone — form fills, submits and sends will appear here."
            } else raw
        }
        LiveTools.SKILL_RECORD_START -> skillRecordStart(str(args, "skill_name"), str(args, "app"))
        LiveTools.SKILL_RECORD_STOP -> skillRecordStop(str(args, "skill_name"))
        LiveTools.SKILL_LIST -> skillList()
        LiveTools.SKILL_REPLAY -> skillReplay(str(args, "skill_name"))
        // ---- v9.0.1 Automation System: the engine owns the single gate
        // (D2) and the anchor verification; this branch only builds the
        // request and returns the plain-language result. Runs on the
        // Live client's background tool thread — the gate blocks there.
        LiveTools.AUTOMATE -> {
            val request = AutomationRequest(
                appId = str(args, "app"),
                actionId = str(args, "action"),
                contact = str(args, "contact"),
                message = str(args, "message"),
                text = str(args, "text"),
                query = str(args, "query"),
                skillName = str(args, "skill_name"),
                source = "live",
            )
            if (request.appId.isBlank() || request.actionId.isBlank()) {
                "Which app and what action? Tell me the app and the one task, e.g. WhatsApp, send a message to Ali."
            } else {
                AutomationEngine(appCtx, null, phone).run(request).message
            }
        }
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

    // ---- v9.0 Accessibility port helpers ----
    //
    // Gate contract (the safe-method gate): a mutating Accessibility verb
    // runs only when [A11yConfirmGate.request] returns CONFIRMED — i.e.
    // the user tapped Confirm on the native sheet (overlay over the
    // other app, or the in-app dialog). Every other outcome is a plain
    // refusal that tells the model to ask the user again; nothing is
    // retried silently and the service is never called.

    /** Plain-language refusal for each gate outcome (told to the model, so it asks the user again). */
    private fun gateRefusal(decision: GateDecision, verb: String): String = when (decision) {
        GateDecision.CANCELLED -> "You cancelled that — nothing was $verb. Tell the user it is cancelled."
        GateDecision.TIMED_OUT -> "You did not tap Confirm, so nothing was $verb. Ask the user to confirm it on screen when they are ready."
        GateDecision.UNAVAILABLE -> "I could not show the Confirm sheet — open BADSHAH AI so the sheet is visible, or allow \"Draw over other apps\" in Settings, then ask the user again."
        GateDecision.BUSY -> "Another confirmation is already waiting on screen — ask the user to answer that one first."
        GateDecision.SERVICE_OFF -> "Accessibility Control is off — turn it on in Settings so I can work inside other apps."
        GateDecision.SECURE_BLOCKED -> "That screen is protected (lock screen, call screen or a permission dialog is in front) — I cannot act on it right now."
        GateDecision.CONFIRMED -> "Confirmed." // unreachable: callers handle CONFIRMED before this
    }

    /**
     * Pre-flight for a gated verb: service must be live, no FLAG_SECURE
     * window in front, then the native confirm sheet. Returns CONFIRMED
     * only on a real Confirm tap.
     */
    private fun confirmOrRefuse(verb: String, title: String, summary: String, detail: String = ""): GateDecision {
        if (BadshahAccessibilityService.instance == null) return GateDecision.SERVICE_OFF
        if (ScreenShareService.secureBlocked.value) return GateDecision.SECURE_BLOCKED
        return A11yConfirmGate.request(appCtx, verb, title, summary, detail)
    }

    /** Labels of a form_fill `fields` JSON string, or null when it is not a 1–30 field array. */
    private fun formLabels(fieldsJson: String): List<String>? {
        return try {
            val arr = JSONArray(fieldsJson)
            if (arr.length() == 0 || arr.length() > 30) return null
            val labels = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val label = arr.getJSONObject(i).optString("label", "").trim()
                if (label.isEmpty()) return null
                labels.add(label)
            }
            labels
        } catch (e: Exception) {
            null
        }
    }

    /** "label: redacted-value" lines for the confirm sheet — values are redacted, never shown raw. */
    private fun formSheetDetail(fieldsJson: String): String {
        return try {
            val arr = JSONArray(fieldsJson)
            val lines = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val label = o.optString("label", "").trim()
                val value = ScreenTextRedaction.redact(o.optString("value", "")).take(40)
                if (label.isNotEmpty()) lines.add("$label: $value")
            }
            lines.joinToString("\n")
        } catch (e: Exception) {
            ""
        }
    }

    /** form_fill: validate → refuse sensitive fields → confirm sheet → service with "yes" only after a tap. */
    private fun formFill(fieldsJson: String): String {
        val labels = formLabels(fieldsJson)
            ?: return "I could not read the fields — send them as a JSON list like [{\"label\":\"Name\",\"value\":\"Zain\"}], at most 30 fields."
        // Sensitive fields are refused BEFORE the gate: no sheet, no
        // service call, and the values never reach the service at all.
        val sensitive = labels.firstOrNull { ScreenTextRedaction.isSensitiveField(it) }
        if (sensitive != null) {
            return "I will not fill the \"$sensitive\" field — password, OTP and card fields are never filled. Ask the user to type that one themselves."
        }
        return when (val d = confirmOrRefuse(
            verb = "form-fill",
            title = "Fill ${labels.size} field${if (labels.size == 1) "" else "s"}?",
            summary = "Fill these fields on the current screen: ${labels.joinToString(", ")}.",
            detail = formSheetDetail(fieldsJson),
        )) {
            GateDecision.CONFIRMED -> {
                when (val r = a11y { it.formFill(fieldsJson, "yes") }) {
                    // a11y() already maps off/fail/noinput; form results need their own words.
                    else -> when {
                        r.startsWith("ok:") -> "Filled ${r.removePrefix("ok:")} field${if (r.removePrefix("ok:") == "1") "" else "s"}."
                        r.startsWith("partial:") -> {
                            val p = r.removePrefix("partial:")
                            "Filled $p fields — the rest had no matching label on screen. Tell the user which fields were missed so they can fill them by hand."
                        }
                        r == "need-confirm" -> "The fill was not confirmed — nothing was filled."
                        else -> r
                    }
                }
            }
            else -> gateRefusal(d, "filled")
        }
    }

    /** submit_form / press_send: confirm sheet → service with "yes" only after a tap. */
    private fun gatedSubmitOrSend(
        verb: String,
        title: String,
        summary: String,
        action: (BadshahAccessibilityService) -> String,
    ): String {
        return when (val d = confirmOrRefuse(verb = verb, title = title, summary = summary)) {
            GateDecision.CONFIRMED -> {
                when (val r = a11y(action)) {
                    "notfound" -> if (verb == "form-submit") {
                        "I could not find a Submit, Save or Send button on this screen."
                    } else {
                        "I could not find a Send button on this screen."
                    }
                    "ok" -> if (verb == "form-submit") "Submitted." else "Sent."
                    else -> r
                }
            }
            else -> gateRefusal(d, if (verb == "form-submit") "submitted" else "sent")
        }
    }

    /** Skill names are SharedPreferences keys ("skill:<name>") — keep them short and safe. */
    private fun cleanSkillName(raw: String): String {
        val cleaned = raw.trim().take(60)
            .replace(Regex("[^A-Za-z0-9 _-]"), "")
            .replace(Regex("\\s+"), "_")
        return cleaned
    }

    private fun skillRecordStart(rawName: String, app: String): String {
        val name = cleanSkillName(rawName)
        if (name.isBlank()) return "Give the skill a short name first, e.g. \"open_jazzcash_balance\"."
        if (BadshahAccessibilityService.instance == null) {
            return "Accessibility Control is off — turn it on in Settings so I can watch the demonstration."
        }
        if (SkillLearningRecorder.current != null) {
            return "A skill recording is already running — stop it with skill_record_stop first."
        }
        SkillLearningRecorder.start(app.ifBlank { name })
        return "Recording skill \"$name\" — demonstrate it once in ${app.ifBlank { "the app" }} now (tap, type, scroll). Say \"stop recording\" when you are done; password typing is never stored."
    }

    private fun skillRecordStop(rawName: String): String {
        val name = cleanSkillName(rawName)
        if (name.isBlank()) return "Which skill name should I save this recording under?"
        if (SkillLearningRecorder.current == null) {
            return "No skill recording is running — start one with skill_record_start first."
        }
        val json = SkillLearningRecorder.stop(appCtx)
        val steps = try {
            JSONObject(json).optInt("step_count", 0)
        } catch (e: Exception) {
            0
        }
        if (steps == 0) {
            return "Nothing was recorded — demonstrate the task once (tap, type or scroll in the other app) and then stop the recording."
        }
        SkillLearning.SkillStore(appCtx).saveJson(name, json)
        return "Saved skill \"$name\" — $steps steps, on this phone only. Replay it with skill_replay when you need it."
    }

    private fun skillList(): String {
        val store = SkillLearning.SkillStore(appCtx)
        val ids = store.listIds().sorted()
        if (ids.isEmpty()) return "No skills saved on this phone yet — record one with skill_record_start."
        return ids.joinToString("\n") { id ->
            val steps = store.load(id).size
            val approved = if (store.isApproved(id)) ", approved" else ""
            "- $id ($steps step${if (steps == 1) "" else "s"}$approved)"
        }
    }

    /** skill_replay: confirm sheet → [SkillLearning.replay] with approved="yes" only after a tap. */
    private fun skillReplay(rawName: String): String {
        val name = cleanSkillName(rawName)
        if (name.isBlank()) return "Which saved skill should I replay? Ask for skill_list if you are not sure."
        val service = BadshahAccessibilityService.instance
            ?: return "Accessibility Control is off — turn it on in Settings so I can replay the skill."
        val store = SkillLearning.SkillStore(appCtx)
        val steps = store.load(name)
        if (steps.isEmpty()) {
            return "I could not find a saved skill called \"$name\" on this phone — check skill_list for the exact name."
        }
        val detail = ScreenTextRedaction.redact(
            steps.joinToString(" · ") { step ->
                when (step.verb) {
                    "tap" -> "tap \"${step.anchor ?: ""}\""
                    "type" -> "type into \"${step.anchor ?: ""}\""
                    "scroll" -> "scroll"
                    "back" -> "back"
                    "home" -> "home"
                    else -> step.verb
                }
            },
        ).take(300)
        return when (val d = confirmOrRefuse(
            verb = "skill-replay",
            title = "Replay skill \"$name\"?",
            summary = "Replay \"$name\" — ${steps.size} step${if (steps.size == 1) "" else "s"}: ${steps.joinToString(", ") { it.verb }}.",
            detail = detail,
        )) {
            GateDecision.CONFIRMED -> {
                val res = SkillLearning.replay(
                    SkillLearning.SkillServiceDriver(service),
                    store,
                    name,
                    "yes",
                )
                if (res.ok) {
                    "Skill \"$name\" done — ${res.stepsDone}/${res.stepsTotal} steps."
                } else {
                    ScreenTextRedaction.redact(
                        "Skill \"$name\" stopped after ${res.stepsDone}/${res.stepsTotal} steps: ${res.reason}",
                    )
                }
            }
            else -> gateRefusal(d, "replayed")
        }
    }

    private fun str(args: Map<String, Any?>, key: String): String =
        (args[key] as? String)?.trim() ?: ""

    private fun bool(args: Map<String, Any?>, key: String): Boolean =
        args[key] as? Boolean ?: (args[key] as? String)?.equals("true", ignoreCase = true) ?: false
}
