package dev.pages.badshah222ai.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.pages.badshah222ai.data.phone.PhoneExecutor
import dev.pages.badshah222ai.data.phone.PhoneResult
import dev.pages.badshah222ai.domain.PhoneAction
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray

/**
 * BADSHAH AI v9.0.1 — Automation System engine
 * (AUTOMATION-SYSTEM-DESIGN.md §4).
 *
 * One engine, three doors (Live `automate` tool, chat
 * PhoneAction.Automate, the Automation screen). Runs ONLY on a
 * background thread — the Confirm gate blocks (D2), never on Main.
 *
 * Binding rules enforced here, not just in comments:
 * - Confirm gate before EVERY mutating run, once per run (D2).
 * - Anchor verified via readScreen BEFORE every tap/type step
 *   (max 3 scrolls to find it); stop at first mismatch — never
 *   guess-tap, never tapXY/swipe (D4/D5, §2.7).
 * - Sensitive fields refused BEFORE the gate; values never echoed
 *   in results (labels/counts only, D9).
 * - FLAG_SECURE pre-flight; service-off → plain message.
 * - Banking/payment mutating actions refused.
 * - ONE requested action per run; no loops; bulk declined (§2.5).
 * - One run at a time (D10); 60 s non-gate timeout (D11).
 */

// Request — one requested action. Params carry only what the action needs.
data class AutomationRequest(
    val appId: String,            // registry key, e.g. "whatsapp", or "" for skill_replay
    val actionId: String,         // e.g. "send_message"; "skill_replay" for custom automations
    val contact: String = "",     // person / page / channel name, or digits
    val message: String = "",     // message / post / comment text (max 4000, D12)
    val text: String = "",        // generic typed text (post body; form fields JSON for fill_form)
    val query: String = "",       // search text (max 200)
    val skillName: String = "",   // for actionId == "skill_replay"
    val source: String,           // "live" | "chat" | "screen" | "browser" — audit only
)

// Result — plain language; labels/counts only, never the message body.
data class AutomationResult(
    val ok: Boolean,
    val stepsDone: Int,
    val stepsTotal: Int,
    val stoppedAt: Int?,          // step index where it stopped, null when ok
    val reason: String,           // machine-readable short code + human words
    val message: String,          // user-facing sentence
)

data class RunRecord(
    val at: Long,
    val appId: String,
    val actionId: String,
    val contact: String,          // name only — never the message body
    val ok: Boolean,
    val stepsDone: Int,
    val stepsTotal: Int,
    val reason: String,
)

data class ProbeResult(val readable: Boolean, val reason: String)

class AutomationEngine(
    private val ctx: Context,
    private val driver: AutomationDriver? = null,
    private val phone: PhoneExecutor = PhoneExecutor(ctx),
) {
    companion object {
        const val MAX_MESSAGE_CHARS = 4000
        const val MAX_QUERY_CHARS = 200
        const val MAX_CONTACT_CHARS = 100
        const val STEP_SETTLE_MS = 450L
        const val RUN_TIMEOUT_MS = 60_000L
        const val MAX_SCROLL_SEARCH = 3
        const val PROBE_PREFS = "automation_probe"

        private val runLock = AtomicBoolean(false)
        private val history = ArrayDeque<RunRecord>()

        /** Last 20 runs, newest first. On-device only; clears on restart (§4.8). */
        fun runHistory(): List<RunRecord> = synchronized(history) { history.toList() }

        private fun record(rec: RunRecord) {
            synchronized(history) {
                history.addFirst(rec)
                while (history.size > 20) history.removeLast()
            }
        }

        /** Cached probe verdict for a package ("ok" / "no"), or null when never probed. */
        fun cachedProbe(ctx: Context, pkg: String): String? =
            ctx.getSharedPreferences(PROBE_PREFS, Context.MODE_PRIVATE).getString(pkg, null)
    }

    private val skillStore get() = SkillLearning.SkillStore(ctx)

    /** The driver for this run: the injected (test) driver, else the live service adapter. */
    private fun activeDriver(): AutomationDriver? =
        driver ?: BadshahAccessibilityService.instance?.let { ServiceAutomationDriver(ctx, it) }

    fun run(request: AutomationRequest, onProgress: (Int, Int) -> Unit = { _, _ -> }): AutomationResult {
        // F1: a contact-only like/subscribe names its target via the query
        // too — the YouTube steps verify/tap {query}, so a blank query
        // would fail at a blank anchor. Normalise BEFORE validation.
        // FIX-2 Gap 1: the mirror case — a query-only subscribe names its
        // target via the contact too. The subscribe steps tap {contact},
        // the gate title reads "Subscribe to {contact} …" and the result
        // reads "Subscribed to {contact}", so a blank contact left the
        // gate title blank and the run dying at a blank anchor. Setting
        // contact = query here fixes all three in one place; like_video
        // needs no mirror — every one of its steps already uses {query}.
        val effective = when {
            request.actionId in listOf("like_video", "subscribe_channel") &&
                request.query.isBlank() && request.contact.isNotBlank() ->
                request.copy(query = request.contact)
            request.actionId == "subscribe_channel" &&
                request.contact.isBlank() && request.query.isNotBlank() ->
                request.copy(contact = request.query)
            else -> request
        }
        // 1. Validate request (caps, D12; required params, F1) — before
        // the lock, nothing launches.
        if (effective.message.length > MAX_MESSAGE_CHARS) {
            return AutomationResult(false, 0, 0, null, "too-long", "That message is too long — keep it under 4,000 characters.")
        }
        // F4: D12 caps every user-supplied text param — text too, not
        // just message/query/contact.
        if (effective.text.length > MAX_MESSAGE_CHARS) {
            return AutomationResult(false, 0, 0, null, "too-long", "That text is too long — keep it under 4,000 characters.")
        }
        if (effective.query.length > MAX_QUERY_CHARS) {
            return AutomationResult(false, 0, 0, null, "too-long", "That search is too long — keep it under 200 characters.")
        }
        if (effective.contact.length > MAX_CONTACT_CHARS) {
            return AutomationResult(false, 0, 0, null, "too-long", "That name is too long — keep it under 100 characters.")
        }
        if (effective.actionId == "skill_replay" && effective.skillName.isBlank()) {
            return AutomationResult(false, 0, 0, null, "no-skill-name", "Which saved automation should I replay? Check the list for the exact name.")
        }
        // F1: required params — refused here, before the gate and before
        // the lock, so a blank contact can never reach disambiguation
        // (whose LIKE "%%" would match the first alphabetical contact)
        // or a blank VerifyScreen anchor (which used to pass vacuously).
        missingParam(effective)?.let { return it }
        // F11: unknown app/action is §4.4 step-1 validation — before the lock.
        val knownApp = if (effective.actionId == "skill_replay") null
            else AutomationRegistry.findApp(effective.appId)
        val knownAction = if (effective.actionId == "skill_replay") null
            else AutomationRegistry.findAction(effective.appId, effective.actionId)
        if (effective.actionId != "skill_replay" && knownApp == null) {
            return AutomationResult(false, 0, 0, null, "unknown-app",
                "I do not know how to do that yet — try one of the automations on the Automation screen.")
        }
        if (effective.actionId != "skill_replay" && knownAction == null) {
            return AutomationResult(false, 0, 0, null, "unknown-action",
                "I do not know how to do that yet — try one of the automations on the Automation screen.")
        }
        // Anti-bot line (§2.5): bulk requests are declined, single-action version offered.
        // F4: bulk is judged on the action intent (contact/query/action)
        // only — never on the message/post body.
        if (effective.actionId != "skill_replay" &&
            AutomationRegistry.isBulkRequest(effective.contact, effective.query, effective.actionId)
        ) {
            return AutomationResult(false, 0, 0, null, "bulk-refused",
                "I do not do bulk likes/follows/posts — tell me the one post or person and I will do that one, with your confirmation.")
        }
        // 2. Run lock (D10).
        if (!runLock.compareAndSet(false, true)) {
            return AutomationResult(false, 0, 0, null, "busy", "An automation is already running — wait for it to finish.")
        }
        try {
            // knownApp/knownAction are non-null here: skill_replay takes
            // the other branch, and anything else passed the F11 checks.
            return if (effective.actionId == "skill_replay") runSkillReplay(effective, onProgress)
                else runBuiltIn(effective, knownApp!!, knownAction!!, onProgress)
        } finally {
            runLock.set(false)
        }
    }

    /**
     * F1 — required params (§4.4 step 1). Returns the refusal when a
     * required param is blank, else null. Plain failure-matrix wording:
     * it says what is missing. Runs before the lock and before the gate.
     */
    private fun missingParam(request: AutomationRequest): AutomationResult? {
        val a = request.actionId
        if (a == "skill_replay") return null
        if (a in listOf("send_message", "send_dm", "open_chat", "follow_page", "follow_user") && request.contact.isBlank()) {
            return AutomationResult(false, 0, 0, null, "missing-contact",
                "I need a name or number for that — tell me who, then ask again.")
        }
        if (a in listOf("send_message", "send_dm") && request.message.isBlank()) {
            return AutomationResult(false, 0, 0, null, "missing-message",
                "I need the message text for that — tell me what to send.")
        }
        if (a == "post_text" && request.text.isBlank() && request.message.isBlank()) {
            return AutomationResult(false, 0, 0, null, "missing-text",
                "I need the text to post — tell me what to post.")
        }
        if (a in listOf("search", "search_and_play", "search_and_watch", "search_web", "open_site") && request.query.isBlank()) {
            return AutomationResult(false, 0, 0, null, "missing-query",
                "I need something to search for or open — tell me the search text or website.")
        }
        if (a in listOf("like_video", "subscribe_channel") && request.query.isBlank() && request.contact.isBlank()) {
            return AutomationResult(false, 0, 0, null, "missing-target",
                "I need the video or channel name for that — tell me which one.")
        }
        if (a == "fill_form" && request.text.isBlank()) {
            return AutomationResult(false, 0, 0, null, "missing-fields",
                "I need the form fields — send them as a JSON list like [{\"label\":\"Name\",\"value\":\"Zain\"}], at most 30 fields.")
        }
        if (a == "tap_link" && request.text.isBlank()) {
            return AutomationResult(false, 0, 0, null, "missing-link",
                "I need the link text to tap — tell me which link.")
        }
        return null
    }

    // ---- built-in actions (§5, §10.3) ----

    // F11: app/action were already validated in run() (§4.4 step 1,
    // before the lock) and are passed in — no re-validation here.
    private fun runBuiltIn(
        request: AutomationRequest,
        app: AutomationAppDef,
        action: AutomationActionDef,
        onProgress: (Int, Int) -> Unit,
    ): AutomationResult {
        // 3. Blocked-package rule (§4.6): banking/payment + mutating → refuse.
        val targetPkg = app.packages.firstOrNull().orEmpty()
        if (action.mutating && AutomationRegistry.isBankingBlocked(targetPkg, app.label, AwarenessMonitor.neverWatchPackages)) {
            return AutomationResult(false, 0, action.steps.size, null, "banking-blocked",
                "That is a banking/payment app — money actions are never automated. Open the app and do it yourself.")
        }
        // 4. Service live.
        val drv = activeDriver()
        if (BadshahAccessibilityService.instance == null || drv == null) {
            return AutomationResult(false, 0, action.steps.size, null, "service-off",
                "Accessibility Control is off — turn it on in Settings → Default Assistant so I can work inside other apps.")
        }
        // 5. FLAG_SECURE.
        if (ScreenShareService.secureBlocked.value) {
            return AutomationResult(false, 0, action.steps.size, null, "secure-blocked",
                "That screen is protected (lock screen, call screen or a permission dialog is in front) — I cannot act on it right now.")
        }
        // 6. Installed-check.
        val installedPkg = app.packages.firstOrNull { pkg ->
            ctx.packageManager.getLaunchIntentForPackage(pkg) != null
        }
        if (installedPkg == null) {
            val msg = if (request.appId == "chrome") "Chrome is not installed on this phone."
                else "That app is not installed on this phone."
            return AutomationResult(false, 0, action.steps.size, null, "not-installed", msg)
        }
        // 7. Sensitive-field refusal BEFORE the gate (form_fill only).
        if (request.actionId == "fill_form") {
            val labels = formLabels(request.text)
                ?: return AutomationResult(false, 0, action.steps.size, null, "bad-fields",
                    "I could not read the fields — send them as a JSON list like [{\"label\":\"Name\",\"value\":\"Zain\"}], at most 30 fields.")
            val sensitive = labels.firstOrNull { ScreenTextRedaction.isSensitiveField(it) }
            if (sensitive != null) {
                return AutomationResult(false, 0, action.steps.size, null, "sensitive-field",
                    "I will not fill the \"$sensitive\" field — password, OTP and card fields are never filled. Type that one yourself.")
            }
        }
        // F3: the payment-label check used to run HERE, at pre-flight —
        // before the app was opened — so readScreen() returned BADSHAH
        // AI's (or the home) screen, never the Chrome checkout page. It
        // now runs inside the SubmitForm step, after Chrome is
        // foreground (see runStep). Nothing is checked here.
        // 8. Contact disambiguation (phone-contact actions only — Instagram
        // usernames, YouTube channels and Facebook pages are typed as-is).
        var resolvedTarget = request.contact
        if (request.contact.isNotBlank() &&
            request.appId in listOf("whatsapp", "whatsapp_business", "messenger", "telegram") &&
            request.actionId in listOf("send_message", "open_chat")
        ) {
            val digits = request.contact.filter { it.isDigit() || it == '+' }
            if (digits.length >= 5 && digits == request.contact.filterNot { it == ' ' || it == '-' }) {
                resolvedTarget = digits
            } else {
                val matches = runCatching { phone.findContactMatches(request.contact) }.getOrDefault(emptyList())
                when {
                    matches.isEmpty() -> return AutomationResult(false, 0, action.steps.size, null, "contact-not-found",
                        "I could not find \"${request.contact}\" in your contacts.")
                    matches.size > 1 -> {
                        val names = matches.take(5).joinToString(", ") { it.first }
                        return AutomationResult(false, 0, action.steps.size, null, "contact-ambiguous",
                            "I found more than one ${request.contact} — which one? $names")
                    }
                    else -> resolvedTarget = matches[0].second.filter { it.isDigit() || it == '+' }
                }
            }
        }
        // 9. The single gate (D2) — only when the run contains a mutating step.
        if (action.gated) {
            val preview = ScreenTextRedaction.redact(
                request.message.ifBlank { request.text.ifBlank { request.query } },
            ).take(200)
            val title = when (request.actionId) {
                "send_message", "send_dm" -> "Send message to ${request.contact} on ${app.label}?"
                "post_text" -> "Post on ${app.label}?"
                "follow_page" -> "Follow ${request.contact} on ${app.label}?"
                "follow_user" -> "Follow ${request.contact} on ${app.label}?"
                "like_top_post" -> "Like the top post on ${app.label}?"
                "like_video" -> "Like this video on ${app.label}?"
                "like_current_video" -> "Like this video on ${app.label}?"
                "subscribe_channel" -> "Subscribe to ${request.contact} on ${app.label}?"
                "fill_form" -> "Fill this form in ${app.label}?"
                "submit_form" -> "Submit this form in ${app.label}?"
                else -> "${action.label} in ${app.label}?"
            }
            val summary = "BADSHAH AI will ${action.label.lowercase()} in ${app.label}."
            val decision = A11yConfirmGate.request(ctx, request.actionId, title, summary, preview)
            if (decision != GateDecision.CONFIRMED) {
                val msg = gateRefusal(decision, pastVerb(request.actionId))
                val res = AutomationResult(false, 0, action.steps.size, null, "gate-${decision.name.lowercase()}", msg)
                record(RunRecord(System.currentTimeMillis(), request.appId, request.actionId, request.contact, false, 0, action.steps.size, res.reason))
                return res
            }
        }
        // Execute the steps.
        val result = executeSteps(request, app, action, drv, resolvedTarget, installedPkg, onProgress)
        record(RunRecord(System.currentTimeMillis(), request.appId, request.actionId, request.contact, result.ok, result.stepsDone, result.stepsTotal, result.reason))
        return result
    }

    private fun executeSteps(
        request: AutomationRequest,
        app: AutomationAppDef,
        action: AutomationActionDef,
        drv: AutomationDriver,
        resolvedTarget: String,
        installedPkg: String,
        onProgress: (Int, Int) -> Unit,
    ): AutomationResult {
        val total = action.steps.size
        val startedAt = System.currentTimeMillis()
        var lastPageText = ""
        var done = 0
        for ((i, step) in action.steps.withIndex()) {
            if (System.currentTimeMillis() - startedAt > RUN_TIMEOUT_MS) {
                return AutomationResult(false, done, total, i, "timeout",
                    "That took too long — I stopped after $done of $total steps. Try again when the app is responding.")
            }
            val stop = runStep(request, app, step, drv, resolvedTarget, installedPkg) { lastPageText = it }
            if (stop != null) {
                // Chrome search Go-submission failure (§10.3 row 25) and
                // omnibox-missing failure (row 24) get their exact wording.
                val message = when {
                    request.actionId == "search_web" && step is AutomationStep.TapText && step.anchor == "{query}" ->
                        "Your search is typed in Chrome — tap Go on the keyboard to run it."
                    request.actionId == "search_web" && step is AutomationStep.TapText && step.anchor == "Search or type URL" ->
                        "I could not find the address bar in Chrome — Chrome's layout may have changed. Nothing was typed."
                    else -> stop
                }
                return AutomationResult(false, done, total, i, "stopped", message)
            }
            done++
            runCatching { onProgress(done, total) }
            if (i < total - 1) {
                try { Thread.sleep(STEP_SETTLE_MS) } catch (e: Exception) { }
            }
            if (BadshahAccessibilityService.instance == null && driver == null) {
                return AutomationResult(false, done, total, i, "service-died",
                    "Accessibility Control turned off during that task — turn it back on in Settings and try again.")
            }
        }
        val message = resolvePlaceholders(action.result, request, lastPageText)
        return AutomationResult(true, done, total, null, "ok", message)
    }

    /**
     * Runs one step. Returns null on success, or the user-facing stop
     * message (§11) when the run must stop at this step.
     */
    private fun runStep(
        request: AutomationRequest,
        app: AutomationAppDef,
        step: AutomationStep,
        drv: AutomationDriver,
        resolvedTarget: String,
        installedPkg: String,
        onPageRead: (String) -> Unit,
    ): String? {
        when (step) {
            is AutomationStep.OpenApp -> {
                if (!drv.openApp(step.pkg)) return "That app is not installed on this phone."
            }
            is AutomationStep.OpenWhatsAppDraft -> {
                val target = resolvedTarget.ifBlank { request.contact }
                // F1: never open a draft to a blank target — findContactNumber("")
                // would match the first alphabetical contact via LIKE "%%".
                if (target.isBlank()) {
                    return "I need a name or number for that — tell me who to message on WhatsApp."
                }
                val r = phone.execute(PhoneAction.WhatsAppMessage(target, request.message))
                if (r !is PhoneResult.Done) {
                    return if (r is PhoneResult.Failed) r.message
                        else "Could not open WhatsApp."
                }
            }
            is AutomationStep.OpenYouTubeResults -> {
                val url = "https://www.youtube.com/results?search_query=" +
                    android.net.Uri.encode(request.query.ifBlank { request.contact })
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                        .setPackage("com.google.android.youtube")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(intent)
                } catch (e: Exception) {
                    return "Could not open YouTube."
                }
            }
            is AutomationStep.OpenChromeUrl -> {
                val url = AutomationRegistry.toChromeUrl(request.query)
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                        .setPackage("com.android.chrome")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(intent)
                } catch (e: Exception) {
                    return "Chrome is not installed on this phone."
                }
            }
            is AutomationStep.VerifyScreen -> {
                val texts = step.texts.map { resolvePlaceholders(it, request, "") }
                // F1: a blank anchor must never pass vacuously
                // ("".contains("") is true) — it is a missing param.
                if (texts.any { it.isBlank() }) {
                    return "I stopped — a required name or search text was missing, so I could not check the screen. Nothing after that point was done."
                }
                val missing = texts.firstOrNull { !findAnchor(drv, it) }
                if (missing != null) {
                    return anchorMissingMessage(missing, request)
                }
            }
            is AutomationStep.VerifyScreenAbsent -> {
                // F1: a blank anchor must never match vacuously — skip it.
                if (step.text.isNotBlank()) {
                    val screen = runCatching { drv.readScreen() }.getOrDefault("")
                    if (screen.lowercase().contains(step.text.lowercase())) {
                        return resolvePlaceholders(step.message, request, "")
                    }
                }
            }
            is AutomationStep.TapText -> {
                val tapped = tapWithAlternates(drv, step.anchor, step.alternates, request)
                    ?: return anchorMissingMessage(resolvePlaceholders(step.anchor, request, ""), request)
                if (tapped != "ok") return stepFailedMessage(step.anchor, request)
            }
            is AutomationStep.TapGated -> {
                val tapped = tapWithAlternates(drv, step.anchor, step.alternates, request)
                    ?: return anchorMissingMessage(resolvePlaceholders(step.anchor, request, ""), request)
                if (tapped != "ok") return stepFailedMessage(step.anchor, request)
            }
            is AutomationStep.TypeText -> {
                val text = textForKind(step.kind, request)
                if (step.fieldAnchor != null && !findAnchor(drv, resolvePlaceholders(step.fieldAnchor, request, ""))) {
                    return anchorMissingMessage(resolvePlaceholders(step.fieldAnchor, request, ""), request)
                }
                val r = runCatching { drv.typeText(text) }.getOrElse { "fail" }
                if (r == "noinput") return "There is no text field on this screen to type into."
                if (r != "ok") return "That did not work on this screen."
            }
            is AutomationStep.FormFill -> {
                val r = runCatching { drv.formFill(request.text, "yes") }.getOrElse { "fail" }
                when {
                    r.startsWith("ok:") -> { /* filled */ }
                    r.startsWith("partial:") -> {
                        val p = r.removePrefix("partial:")
                        return "Filled $p fields — the rest had no matching label on screen."
                    }
                    r == "need-confirm" -> return "The fill was not confirmed — nothing was filled."
                    else -> return "That did not work on this screen."
                }
            }
            is AutomationStep.PressSend -> {
                val r = runCatching { drv.pressSend("yes") }.getOrElse { "fail" }
                if (r == "notfound") return "I could not find a Send button on this screen."
                if (r != "ok") return "That did not work on this screen."
            }
            is AutomationStep.SubmitForm -> {
                // F3: payment-label check (§10.6) runs HERE — Chrome is
                // foreground by now (F2 prepends OpenApp), so readScreen()
                // is the form page, not BADSHAH AI's screen. A payment
                // submit must never pass because the wrong screen was read.
                val screen = runCatching { drv.readScreen() }.getOrDefault("")
                val pay = AutomationRegistry.PAYMENT_LABELS.firstOrNull { screen.lowercase().contains(it) }
                if (pay != null) {
                    return "I will not complete a payment — please pay yourself in Chrome."
                }
                val r = runCatching { drv.submitForm("yes") }.getOrElse { "fail" }
                if (r == "notfound") return "I could not find a Submit, Save or Send button on this screen."
                if (r != "ok") return "That did not work on this screen."
            }
            is AutomationStep.ReadPage -> {
                val screen = runCatching { drv.readScreen() }.getOrDefault("")
                // F5: the result is the REDACTED text (§10.3) — OTP / card
                // shapes in visible text must not flow unredacted into
                // the Live tool result or the Browser "read & explain" prompt.
                onPageRead(ScreenTextRedaction.redact(screen))
                if (screen.isBlank()) {
                    return "This site does not expose readable content, so I cannot drive it. Open it in Chrome and do it by hand."
                }
            }
            is AutomationStep.Scroll -> {
                runCatching { drv.scroll(step.dir) }
            }
            is AutomationStep.Back -> {
                runCatching { drv.goBack() }
            }
            is AutomationStep.Home -> {
                runCatching { drv.goHome() }
            }
            is AutomationStep.Wait -> {
                try { Thread.sleep(step.ms.coerceAtMost(2000)) } catch (e: Exception) { }
            }
        }
        return null
    }

    /** Anchor search (D5): current screen, then up to 3 scroll-downs re-reading after each. */
    private fun findAnchor(drv: AutomationDriver, anchor: String): Boolean {
        // F1: a blank anchor must never pass vacuously ("".contains("") is true).
        if (anchor.isBlank()) return false
        val q = anchor.lowercase()
        repeat(MAX_SCROLL_SEARCH + 1) { attempt ->
            val screen = runCatching { drv.readScreen() }.getOrDefault("")
            if (screen.lowercase().contains(q)) return true
            if (attempt < MAX_SCROLL_SEARCH) {
                runCatching { drv.scroll("down") }
                try { Thread.sleep(STEP_SETTLE_MS) } catch (e: Exception) { }
            }
        }
        return false
    }

    /** Tap the anchor or the first matching alternate (each anchor-verified first). */
    private fun tapWithAlternates(
        drv: AutomationDriver,
        anchor: String,
        alternates: List<String>,
        request: AutomationRequest,
    ): String? {
        val candidates = listOf(anchor) + alternates
        for (candidate in candidates) {
            val resolved = resolvePlaceholders(candidate, request, "")
            // F1: skip blank anchors — a blank anchor must never tap vacuously.
            if (resolved.isBlank()) continue
            if (findAnchor(drv, resolved)) {
                return runCatching { drv.tapText(resolved) }.getOrElse { "fail" }
            }
        }
        return null
    }

    private fun anchorMissingMessage(anchor: String, request: AutomationRequest): String {
        // F1: a blank anchor is a missing param, not a layout change.
        if (anchor.isBlank()) {
            return "I stopped — a required name or search text was missing, so I could not check the screen. Nothing after that point was done."
        }
        return if (request.appId == "whatsapp" && request.actionId == "open_chat") {
            "That number does not seem to be on WhatsApp — check the number and try again."
        } else {
            "I stopped — I could not find \"$anchor\" on screen. The app may have updated its layout. Nothing after that point was done."
        }
    }

    private fun stepFailedMessage(anchor: String, request: AutomationRequest): String =
        "I stopped — I could not tap \"$anchor\" on screen. Nothing after that point was done."

    // ---- custom automations / skill replay (§6) ----

    private fun runSkillReplay(request: AutomationRequest, onProgress: (Int, Int) -> Unit): AutomationResult {
        val name = request.skillName.trim()
        val service = BadshahAccessibilityService.instance
        val drv = activeDriver()
        if (service == null || drv == null) {
            return AutomationResult(false, 0, 0, null, "service-off",
                "Accessibility Control is off — turn it on in Settings → Default Assistant so I can work inside other apps.")
        }
        if (ScreenShareService.secureBlocked.value) {
            return AutomationResult(false, 0, 0, null, "secure-blocked",
                "That screen is protected (lock screen, call screen or a permission dialog is in front) — I cannot act on it right now.")
        }
        val raw = ctx.getSharedPreferences(SkillLearning.PREFS, Context.MODE_PRIVATE)
            .getString("skill:$name", null)
            ?: return AutomationResult(false, 0, 0, null, "skill-not-found",
                "I could not find a saved automation called \"$name\" on this phone — check the list for the exact name.")
        val (appPackage, steps) = parseSkill(raw)
        if (steps.isEmpty()) {
            return AutomationResult(false, 0, 0, null, "no-steps",
                "Nothing was recorded — demonstrate the task once and then stop the recording.")
        }
        // §6.4 validation BEFORE the gate.
        val sensitiveType = steps.firstOrNull { it.verb == "type" && it.anchor != null && ScreenTextRedaction.isSensitiveField(it.anchor) }
        if (sensitiveType != null) {
            return AutomationResult(false, 0, steps.size, null, "sensitive-type",
                "This automation tries to type into a password / OTP / card field — that is never replayed. Type that field yourself.")
        }
        val blocked = AutomationRegistry.isBankingBlocked(appPackage, "", AwarenessMonitor.neverWatchPackages)
        if (blocked && steps.any { it.verb == "type" }) {
            return AutomationResult(false, 0, steps.size, null, "banking-type",
                "This automation types into a banking app — that is never replayed. Navigation steps only.")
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
        val decision = A11yConfirmGate.request(
            ctx, "skill-replay",
            "Replay \"$name\"?",
            "Replay \"$name\" — ${steps.size} step${if (steps.size == 1) "" else "s"} in ${appPackage.ifBlank { "the app" }}.",
            detail,
        )
        if (decision != GateDecision.CONFIRMED) {
            val msg = gateRefusal(decision, "replayed")
            val res = AutomationResult(false, 0, steps.size, null, "gate-${decision.name.lowercase()}", msg)
            record(RunRecord(System.currentTimeMillis(), request.appId, request.actionId, request.contact, false, 0, steps.size, res.reason))
            return res
        }
        val skillDriver = if (drv is SkillLearning.SkillDriver) drv else AutomationDriverSkillAdapter(drv)
        val res = SkillLearning.replay(skillDriver, skillStore, name, "yes")
        runCatching { onProgress(res.stepsDone, res.stepsTotal) }
        val result = if (res.ok) {
            AutomationResult(true, res.stepsDone, res.stepsTotal, null, "ok", "Done — ${res.stepsDone}/${res.stepsTotal} steps.")
        } else {
            AutomationResult(false, res.stepsDone, res.stepsTotal, res.stoppedAt, "replay-stopped",
                ScreenTextRedaction.redact("Stopped after ${res.stepsDone}/${res.stepsTotal} steps: ${res.reason}"))
        }
        record(RunRecord(System.currentTimeMillis(), request.appId, request.actionId, request.contact, result.ok, result.stepsDone, result.stepsTotal, result.reason))
        return result
    }

    private fun parseSkill(raw: String): Pair<String, List<SkillLearning.SkillStep>> {
        return try {
            val obj = org.json.JSONObject(raw)
            val pkg = obj.optString("app_package", "")
            val arr = obj.optJSONArray("steps") ?: JSONArray()
            val steps = (0 until arr.length()).mapNotNull { SkillLearning.SkillStep.fromJson(arr.getJSONObject(it)) }
            pkg to steps
        } catch (e: Exception) {
            "" to emptyList()
        }
    }

    // ---- probe (§4.7) — opens + reads ONCE; never taps, never types ----

    /**
     * Probe an app: open it, wait, read the screen once. The verdict is
     * cached in SharedPreferences "automation_probe" (package → "ok"/"no").
     * Call only from a background thread, on the user's visible tap.
     */
    fun probeApp(pkg: String, label: String): ProbeResult {
        val drv = activeDriver()
        if (BadshahAccessibilityService.instance == null || drv == null) {
            return ProbeResult(false, "Accessibility Control is off — turn it on in Settings → Default Assistant so I can work inside other apps.")
        }
        if (!drv.openApp(pkg)) {
            return ProbeResult(false, "That app is not installed on this phone.")
        }
        try { Thread.sleep(1500) } catch (e: Exception) { }
        val screen = runCatching { drv.readScreen() }.getOrDefault("")
        val verdict = screen.isNotBlank() && screen.trim().lowercase() != label.lowercase()
        val reason = if (verdict) "Checked — labels found, recording should work."
            else "This app does not expose readable buttons or labels, so it cannot be driven safely."
        ctx.getSharedPreferences(PROBE_PREFS, Context.MODE_PRIVATE)
            .edit().putString(pkg, if (verdict) "ok" else "no").apply()
        return ProbeResult(verdict, reason)
    }

    // ---- helpers ----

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

    private fun textForKind(kind: TextKind, request: AutomationRequest): String = when (kind) {
        TextKind.MESSAGE -> request.message
        TextKind.TEXT -> request.text
        TextKind.TEXT_OR_MESSAGE -> request.text.ifBlank { request.message }
        TextKind.QUERY -> request.query
        TextKind.CONTACT -> request.contact
    }

    private fun resolvePlaceholders(template: String, request: AutomationRequest, page: String): String {
        return template
            .replace("{contact}", request.contact)
            .replace("{contactOrQuery}", request.contact.ifBlank { request.query })
            .replace("{query}", request.query)
            .replace("{text}", request.text)
            .replace("{skillName}", request.skillName)
            .replace("{host}", AutomationRegistry.hostWords(request.query))
            .replace("{page}", page)
    }

    private fun pastVerb(actionId: String): String = when (actionId) {
        "send_message", "send_dm" -> "sent"
        "post_text" -> "posted"
        "follow_page", "follow_user" -> "followed"
        "like_top_post", "like_video", "like_current_video" -> "liked"
        "subscribe_channel" -> "subscribed"
        "fill_form" -> "filled"
        "submit_form" -> "submitted"
        "skill_replay" -> "replayed"
        else -> "done"
    }

    /** Plain-language refusal for each gate outcome (mirrors LiveToolExecutor.gateRefusal). */
    private fun gateRefusal(decision: GateDecision, verb: String): String = when (decision) {
        GateDecision.CANCELLED -> "You cancelled that — nothing was $verb. Tell the user it is cancelled."
        GateDecision.TIMED_OUT -> "You did not tap Confirm, so nothing was $verb. Ask the user to confirm it on screen when they are ready."
        GateDecision.UNAVAILABLE -> "I could not show the Confirm sheet — open BADSHAH AI so the sheet is visible, or allow \"Draw over other apps\" in Settings, then ask the user again."
        GateDecision.BUSY -> "Another confirmation is already waiting on screen — ask the user to answer that one first."
        GateDecision.SERVICE_OFF -> "Accessibility Control is off — turn it on in Settings so I can work inside other apps."
        GateDecision.SECURE_BLOCKED -> "That screen is protected (lock screen, call screen or a permission dialog is in front) — I cannot act on it right now."
        GateDecision.CONFIRMED -> "Confirmed." // unreachable: callers handle CONFIRMED before this
    }
}
