package dev.pages.badshah222ai.features.automation

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pages.badshah222ai.BadshahApp
import dev.pages.badshah222ai.core.AutomationEngine
import dev.pages.badshah222ai.core.AutomationRegistry
import dev.pages.badshah222ai.core.AutomationRequest
import dev.pages.badshah222ai.core.AutomationResult
import dev.pages.badshah222ai.core.AwarenessMonitor
import dev.pages.badshah222ai.core.BadshahAccessibilityService
import dev.pages.badshah222ai.core.RunRecord
import dev.pages.badshah222ai.core.SkillLearning
import dev.pages.badshah222ai.core.SkillLearningRecorder
import dev.pages.badshah222ai.data.phone.PhoneResult
import dev.pages.badshah222ai.domain.PhoneAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * BADSHAH AI v9.0.1 — Automation screen ViewModel
 * (AUTOMATION-SYSTEM-DESIGN.md §8.3, §9).
 *
 * Owns: discovered apps + statuses, the run form, running/result
 * state, saved skills, run history, Accessibility status. Runs go
 * through [AutomationEngine] on Dispatchers.IO (the gate blocks).
 * Quick actions execute through the EXISTING paths (PhoneExecutor /
 * a11y service) — nothing is re-implemented here.
 */
enum class AppStatus { SUPPORTED, CUSTOM, NOT_SUPPORTED }

data class DiscoveredApp(
    val label: String,
    val pkg: String,
    val status: AppStatus,
    val reason: String,
    val appId: String?, // registry key when Supported, else null
)

data class SavedSkillInfo(
    val id: String,
    val steps: Int,
    val appPackage: String,
    val appLabel: String,
)

class AutomationViewModelV9(app: Application) : AndroidViewModel(app) {
    private val container = (app as BadshahApp).container
    private val phone = container.phone
    private val skillStore = SkillLearning.SkillStore(app)

    val a11yOn = MutableStateFlow(false)
    val apps = MutableStateFlow<List<DiscoveredApp>>(emptyList())
    val totalApps = MutableStateFlow(0)
    val missingNamedApps = MutableStateFlow<List<String>>(emptyList())
    val skills = MutableStateFlow<List<SavedSkillInfo>>(emptyList())
    val runs = MutableStateFlow<List<RunRecord>>(emptyList())
    val error = MutableStateFlow<String?>(null)
    // F10c: a probe SUCCESS ("Checked — labels found…") is not an error
    // and must not be shown in the red error card. It lives here.
    val probeOk = MutableStateFlow<String?>(null)

    // ---- run form (one form open at a time, §9.6) ----
    val expandedAppId = MutableStateFlow<String?>(null)
    val expandedActionId = MutableStateFlow<String?>(null)
    val formContact = MutableStateFlow("")
    val formMessage = MutableStateFlow("")
    val formText = MutableStateFlow("")
    val formQuery = MutableStateFlow("")
    val running = MutableStateFlow(false)
    val progress = MutableStateFlow<Pair<Int, Int>?>(null)
    val runResult = MutableStateFlow<AutomationResult?>(null)

    // ---- record flow (§6.2, §9.3) ----
    val recordAppPkg = MutableStateFlow("")
    val recordName = MutableStateFlow("")
    val recording = MutableStateFlow(false)
    val recordingAppLabel = MutableStateFlow("")

    // ---- official quick actions (§9.4) ----
    val quickContact = MutableStateFlow("")
    val quickMessage = MutableStateFlow("")
    val quickQuery = MutableStateFlow("")
    val alarmHour = MutableStateFlow("")
    val alarmMinute = MutableStateFlow("")
    val timerMinutes = MutableStateFlow("")
    val torchOn = MutableStateFlow(false)
    val quickAnswer = MutableStateFlow<String?>(null)
    val screenText = MutableStateFlow<String?>(null)

    // ---- search filter (§9.7) ----
    val appQuery = MutableStateFlow("")

    val mixSummary: String get() = AutomationRegistry.mixSummary()
    val mixCounts: Pair<Int, Int> get() = AutomationRegistry.launchCounts()

    init {
        refreshA11y()
        refreshApps()
        refreshSkills()
        refreshRuns()
    }

    fun refreshA11y() {
        val ctx = getApplication<Application>()
        a11yOn.value = BadshahAccessibilityService.isEnabled(ctx) ||
            BadshahAccessibilityService.instance != null
    }

    /** Discovery (§4.1): the exact launcher query PhoneExecutor.openByName already uses. */
    fun refreshApps() {
        viewModelScope.launch(Dispatchers.IO) {
            val ctx = getApplication<Application>()
            val pm = ctx.packageManager
            val discovered = pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0,
            ).map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
                .distinctBy { it.second }
            totalApps.value = discovered.size
            val registryByPkg = AutomationRegistry.APPS.flatMap { def ->
                def.packages.map { pkg -> pkg to def }
            }.toMap()
            val blocked = { pkg: String, label: String ->
                AutomationRegistry.isBankingBlocked(pkg, label, AwarenessMonitor.neverWatchPackages)
            }
            val list = ArrayList<DiscoveredApp>()
            // Registry apps first (registry order), then the rest alphabetically.
            for (def in AutomationRegistry.APPS) {
                val pkg = def.packages.firstOrNull { p -> discovered.any { it.second == p } } ?: continue
                val label = discovered.firstOrNull { it.second == pkg }?.first ?: def.label
                if (blocked(pkg, label)) {
                    list.add(DiscoveredApp(label, pkg, AppStatus.NOT_SUPPORTED, "Banking app — money actions are never automated", def.id))
                } else {
                    list.add(DiscoveredApp(label, pkg, AppStatus.SUPPORTED, "Built-in automations ready", def.id))
                }
            }
            val rest = discovered
                .filter { (label, pkg) -> pkg !in registryByPkg }
                .sortedBy { it.first.lowercase() }
                .map { (label, pkg) ->
                    val probe = AutomationEngine.cachedProbe(ctx, pkg)
                    when {
                        blocked(pkg, label) -> DiscoveredApp(label, pkg, AppStatus.NOT_SUPPORTED, "Banking app — money actions are never automated", null)
                        probe == "no" -> DiscoveredApp(label, pkg, AppStatus.NOT_SUPPORTED, "This app does not expose readable buttons or labels, so it cannot be driven safely", null)
                        probe == "ok" -> DiscoveredApp(label, pkg, AppStatus.CUSTOM, "Checked — labels found, recording should work", null)
                        else -> DiscoveredApp(label, pkg, AppStatus.CUSTOM, "No built-in — record your own automation", null)
                    }
                }
            list.addAll(rest)
            apps.value = list
            val installed = discovered.map { it.second }.toSet()
            missingNamedApps.value = AutomationRegistry.APPS
                .filter { def -> def.packages.none { it in installed } }
                .map { it.label }
        }
    }

    fun refreshSkills() {
        viewModelScope.launch(Dispatchers.IO) {
            val ctx = getApplication<Application>()
            val pm = ctx.packageManager
            val prefs = ctx.getSharedPreferences(SkillLearning.PREFS, android.content.Context.MODE_PRIVATE)
            skills.value = skillStore.listIds().sorted().map { id ->
                val raw = prefs.getString("skill:$id", null)
                var pkg = ""
                var steps = 0
                try {
                    val obj = JSONObject(raw ?: "{}")
                    pkg = obj.optString("app_package", "")
                    steps = obj.optJSONArray("steps")?.length() ?: skillStore.load(id).size
                } catch (e: Exception) {
                    steps = skillStore.load(id).size
                }
                val label = try {
                    if (pkg.isNotBlank()) pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() else pkg
                } catch (e: Exception) {
                    pkg
                }
                SavedSkillInfo(id, steps, pkg, label.ifBlank { "Unknown app" })
            }
        }
    }

    fun refreshRuns() {
        runs.value = AutomationEngine.runHistory()
    }

    // ---- run form ----

    fun expandAction(appId: String, actionId: String) {
        if (expandedAppId.value == appId && expandedActionId.value == actionId) {
            expandedAppId.value = null
            expandedActionId.value = null
        } else {
            expandedAppId.value = appId
            expandedActionId.value = actionId
            formContact.value = ""
            formMessage.value = ""
            formText.value = ""
            formQuery.value = ""
            runResult.value = null
        }
    }

    fun dismissResult() {
        runResult.value = null
    }

    fun dismissError() {
        error.value = null
    }

    fun dismissProbeOk() {
        probeOk.value = null
    }

    fun runExpandedAction() {
        val appId = expandedAppId.value ?: return
        val actionId = expandedActionId.value ?: return
        runAutomation(
            AutomationRequest(
                appId = appId,
                actionId = actionId,
                contact = formContact.value.trim(),
                message = formMessage.value,
                text = formText.value,
                query = formQuery.value.trim(),
                source = "screen",
            ),
        )
    }

    fun runAutomation(request: AutomationRequest) {
        if (running.value) return
        viewModelScope.launch(Dispatchers.IO) {
            running.value = true
            progress.value = null
            runResult.value = null
            error.value = null
            val result = AutomationEngine(getApplication(), null, phone).run(request) { done, total ->
                progress.value = done to total
            }
            running.value = false
            progress.value = result.stepsDone to result.stepsTotal
            runResult.value = result
            refreshRuns()
        }
    }

    fun replaySkill(name: String) {
        runAutomation(
            AutomationRequest(appId = "", actionId = "skill_replay", skillName = name, source = "screen"),
        )
    }

    fun deleteSkill(name: String) {
        skillStore.delete(name)
        refreshSkills()
    }

    // ---- record flow (§6.2) ----

    fun startRecording() {
        val pkg = recordAppPkg.value
        val name = cleanSkillName(recordName.value)
        if (name.isBlank()) {
            error.value = "Give the automation a short name first."
            return
        }
        if (pkg.isBlank()) {
            error.value = "Pick the app first."
            return
        }
        if (BadshahAccessibilityService.instance == null) {
            error.value = "Accessibility Control is off — turn it on in Settings → Default Assistant so I can watch the demonstration."
            return
        }
        if (SkillLearningRecorder.current != null) {
            error.value = "A recording is already running — stop it first."
            return
        }
        recordName.value = name
        SkillLearningRecorder.start(pkg)
        recording.value = true
        recordingAppLabel.value = apps.value.firstOrNull { it.pkg == pkg }?.label ?: pkg
    }

    fun stopRecording() {
        if (SkillLearningRecorder.current == null) {
            recording.value = false
            return
        }
        val json = SkillLearningRecorder.stop(getApplication())
        val steps = try { JSONObject(json).optInt("step_count", 0) } catch (e: Exception) { 0 }
        recording.value = false
        if (steps == 0) {
            error.value = "Nothing was recorded — demonstrate the task once and then stop the recording."
            return
        }
        skillStore.saveJson(recordName.value, json)
        recordName.value = ""
        refreshSkills()
    }

    fun cancelRecording() {
        SkillLearningRecorder.current = null
        recording.value = false
    }

    private fun cleanSkillName(raw: String): String {
        return raw.trim().take(60)
            .replace(Regex("[^A-Za-z0-9 _-]"), "")
            .replace(Regex("\\s+"), "_")
    }

    // ---- probe (§4.7) ----

    fun probeApp(pkg: String, label: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = AutomationEngine(getApplication(), null, phone).probeApp(pkg, label)
            // F10c: success → the neutral/success slot; failure → the red error card.
            if (result.readable) {
                probeOk.value = result.reason
                error.value = null
            } else {
                error.value = result.reason
                probeOk.value = null
            }
            refreshApps()
        }
    }

    // ---- official quick actions (§9.4 — existing paths only) ----

    private fun answer(r: PhoneResult) {
        quickAnswer.value = when (r) {
            is PhoneResult.Done -> r.message
            is PhoneResult.Failed -> r.message
            is PhoneResult.NeedPermission -> r.why
            PhoneResult.LaunchContactPicker -> "Pick a contact."
        }
    }

    fun quickOpenApp() {
        val name = quickQuery.value.trim()
        if (name.isBlank()) return
        answer(phone.execute(PhoneAction.OpenApp(name)))
    }

    fun quickOpenChrome() {
        answer(phone.execute(PhoneAction.OpenChrome))
    }

    fun quickWebSearch() {
        val q = quickQuery.value.trim()
        if (q.isBlank()) return
        answer(phone.execute(PhoneAction.WebSearch(q)))
    }

    fun quickCall() {
        val target = quickContact.value.trim()
        if (target.isBlank()) return
        answer(phone.execute(PhoneAction.Call(target)))
    }

    fun quickSmsDraft() {
        val target = quickContact.value.trim()
        if (target.isBlank()) return
        answer(phone.execute(PhoneAction.Sms(target, quickMessage.value)))
    }

    fun quickSetAlarm() {
        val h = alarmHour.value.toIntOrNull() ?: return
        val m = alarmMinute.value.toIntOrNull() ?: 0
        if (h !in 0..23 || m !in 0..59) {
            quickAnswer.value = "Alarm time must be a valid hour (0–23) and minute (0–59)."
            return
        }
        answer(phone.execute(PhoneAction.SetAlarm(h, m)))
    }

    fun quickStartTimer() {
        val mins = timerMinutes.value.toIntOrNull() ?: return
        if (mins < 1) return
        answer(phone.execute(PhoneAction.StartTimer(mins * 60)))
    }

    fun quickTorch() {
        val on = !torchOn.value
        val r = phone.execute(PhoneAction.Flashlight(on))
        if (r is PhoneResult.Done) torchOn.value = on
        answer(r)
    }

    fun quickVolume(dir: String) {
        answer(phone.execute(PhoneAction.Volume(dir)))
    }

    fun quickDeviceInfo(kind: String) {
        answer(phone.execute(PhoneAction.DeviceInfo(kind)))
    }

    fun quickReadScreen() {
        val service = BadshahAccessibilityService.instance
        screenText.value = if (service == null) {
            "Accessibility Control is off — turn it on in Settings → Default Assistant so I can read the screen."
        } else {
            service.readScreen().ifBlank { "The current screen shows no readable text." }
        }
    }

    fun quickBack() {
        BadshahAccessibilityService.instance?.goBack()
    }

    fun quickHome() {
        BadshahAccessibilityService.instance?.goHome()
    }

    fun quickRecents() {
        BadshahAccessibilityService.instance?.goRecents()
    }

    fun quickNotifications() {
        BadshahAccessibilityService.instance?.openNotifications()
    }

    fun dismissQuickAnswer() {
        quickAnswer.value = null
    }

    fun dismissScreenText() {
        screenText.value = null
    }
}
