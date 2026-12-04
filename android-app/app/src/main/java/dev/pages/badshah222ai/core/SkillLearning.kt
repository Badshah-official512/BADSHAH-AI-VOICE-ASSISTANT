package dev.pages.badshah222ai.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * BADSHAH AI v7.9.0 — Wave 3 Team D (#17 App Seekhna / Skill Learning).
 * STAGED ONLY — never compiled on this VM (no Android toolchain here);
 * the approval-gated CI build is the first real compile.
 *
 * What this is: the on-device recorder + replayer for #17. The Boss
 * demonstrates a task ONCE in another app; this records each step as
 * {verb, anchor, text} and replays it next time.
 *
 * HARD RULES (standing user orders — do not weaken them):
 *  1. ANCHORS, NOT COORDINATES. A step is "tap the thing labelled X",
 *     "type T into the field labelled Y", "scroll down" — never tapXY.
 *     Coordinate taps existed in the removed automation service; this
 *     file NEVER uses them: app updates move pixels, labels survive longer.
 *  2. STEPS NEVER LEAVE THE DEVICE. Steps (anchors + typed text) live
 *     only in SharedPreferences ("ba_skills") on this phone. The server
 *     gets skill METADATA only (name/app/step-count) — see
 *     /api/skills. Nothing in this file has network access.
 *  3. VERIFY AFTER EVERY STEP. Before a tap/type step, the replayer
 *     checks the anchor is actually on screen (via readScreen text).
 *     Mismatch -> STOP at once and report where + why. Never replay
 *     blindly: an app update that moves a button must not cause taps
 *     on the wrong thing.
 *  4. FIRST REPLAY NEEDS THE BOSS'S "HAAN" per app/skill. replay()
 *     refuses unless the caller passes approved="yes" (which the web
 *     layer only sends after the server /api/skills/replay gate opened
 *     — skill status 'done'). The local approved flag is stored per
 *     skill after the first approved replay.
 *  5. NO new permission. Recording used to observe UI events the user
 *     enabled by turning the automation service ON by hand in Settings.
 *     v8.1.1: that service is removed, so recording has no live source;
 *     stored skills (SkillStore) and replay() remain for a future driver.
 *
 * How recording worked: while recording, the on-device automation
 * service forwarded UI events (click / text change / scroll) to
 * SkillRecorder.onEvent() (one-line hook — see BRIDGE-PATCH.md). The
 * recorder keeps only the LAST meaningful action per UI change burst
 * (debounce: same anchor within 800 ms is one step, not five).
 * Type steps record the FIELD's anchor + the final text, never
 * keystrokes and never passwords (password fields are skipped:
 * isPassword nodes are never recorded).
 *
 * This file is intentionally free of Android framework calls except
 * Context/SharedPreferences: SkillDriver is an interface so the replay
 * logic can be reasoned about (and unit-tested) without a device.
 * The production adapter (SkillServiceDriver) delegates to the
 * BadshahAccessibilityService methods tapText/typeText/scroll/
 * readScreen/goBack/goHome. v8.1.1 CI #236: restored — the M4(b)-kept
 * callers still construct it; the service itself stays undeclared in
 * the manifest, so it never runs and the callers return "off".
 */
object SkillLearning {

    const val PREFS = "ba_skills"
    const val MAX_STEPS = 50
    const val MAX_ANCHOR_CHARS = 120
    const val MAX_TEXT_CHARS = 1000

    /** Verbs the recorder/replayer understand. Nothing else is stored. */
    val VERBS = setOf("tap", "type", "scroll", "back", "home")

    data class SkillStep(val verb: String, val anchor: String?, val text: String?) {
        fun toJson(): JSONObject {
            val o = JSONObject()
            o.put("verb", verb)
            if (anchor != null) o.put("anchor", anchor)
            if (text != null) o.put("text", text)
            return o
        }
        companion object {
            fun fromJson(o: JSONObject): SkillStep? {
                val verb = o.optString("verb", "")
                if (verb !in VERBS) return null
                return SkillStep(
                    verb,
                    if (o.has("anchor")) o.optString("anchor", "").take(MAX_ANCHOR_CHARS) else null,
                    if (o.has("text")) o.optString("text", "").take(MAX_TEXT_CHARS) else null,
                )
            }
        }
    }

    /** Minimal driver: everything replay needs from the automation source. */
    interface SkillDriver {
        fun readScreen(): String
        fun tapText(anchor: String): String
        fun typeText(text: String): String
        fun scroll(dir: String): String
        fun goBack(): String
        fun goHome(): String
    }

    /**
     * v8.1.1 CI #236 restore: the M4(b)-kept callers (LiveToolExecutor,
     * DefaultAssistantScreenV9) still construct this driver, so the class
     * must exist for the build to compile. The service class stays present
     * but UNDECLARED in the manifest, so it never runs — [instance] is
     * null and the callers return "off". This adapter only exists so the
     * kept callers compile; it enables nothing.
     * Production adapter — delegates to the existing service methods.
     */
    class SkillServiceDriver(private val service: BadshahAccessibilityService) : SkillDriver {
        override fun readScreen(): String = service.readScreen()
        override fun tapText(anchor: String): String = service.tapText(anchor)
        override fun typeText(text: String): String = service.typeText(text)
        override fun scroll(dir: String): String = service.scroll(dir)
        override fun goBack(): String = service.goBack()
        override fun goHome(): String = service.goHome()
    }

    /** Recorder: collects steps while the Boss demonstrates. One instance per record session. */
    class SkillRecorder(val appPackage: String) {
        private val steps = ArrayList<SkillStep>()
        private var lastAnchor: String? = null
        private var lastAt: Long = 0L
        val stepCount: Int get() = steps.size

        /**
         * Called by the recorder hook while recording.
         * eventType: "click" | "text" | "scroll" | "back" | "home".
         * anchor: visible text of the tapped/focused node (null for scroll/back/home).
         * inputText: final text for a "type" step (null otherwise).
         * isPassword: true for password fields — NEVER recorded.
         * Returns true if a step was stored.
         */
        @Synchronized
        fun onEvent(eventType: String, anchor: String?, inputText: String?, isPassword: Boolean): Boolean {
            if (isPassword) return false
            val now = System.currentTimeMillis()
            val cleanAnchor = anchor?.trim()?.take(MAX_ANCHOR_CHARS)?.takeIf { it.isNotEmpty() }
            when (eventType) {
                "click" -> {
                    if (cleanAnchor == null) return false
                    // Debounce: same anchor twice within 800 ms = one tap, not two.
                    if (cleanAnchor == lastAnchor && now - lastAt < 800) return false
                    add(SkillStep("tap", cleanAnchor, null), now, cleanAnchor)
                }
                "text" -> {
                    val text = inputText?.take(MAX_TEXT_CHARS) ?: return false
                    if (text.isEmpty()) return false
                    // A later text event on the same field replaces the earlier draft.
                    val last = steps.lastOrNull()
                    if (last != null && last.verb == "type" && last.anchor == cleanAnchor) {
                        steps[steps.size - 1] = SkillStep("type", cleanAnchor, text)
                        lastAt = now
                    } else {
                        add(SkillStep("type", cleanAnchor, text), now, cleanAnchor)
                    }
                }
                "scroll" -> add(SkillStep("scroll", null, "down"), now, null)
                "back" -> add(SkillStep("back", null, null), now, null)
                "home" -> add(SkillStep("home", null, null), now, null)
                else -> return false
            }
            return true
        }

        private fun add(step: SkillStep, now: Long, anchor: String?) {
            if (steps.size >= MAX_STEPS) return
            steps.add(step)
            lastAnchor = anchor
            lastAt = now
        }

        fun toJson(): JSONObject {
            val o = JSONObject()
            o.put("app_package", appPackage)
            o.put("step_count", steps.size)
            val arr = JSONArray()
            steps.forEach { arr.put(it.toJson()) }
            o.put("steps", arr)
            return o
        }
    }

    /** On-device store. Keys: "skill:<serverId>" -> steps JSON; "approved:<serverId>" -> "yes". */
    class SkillStore(ctx: Context) {
        private val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        fun save(serverId: String, recorder: SkillRecorder) {
            prefs.edit().putString("skill:$serverId", recorder.toJson().toString()).apply()
        }

        /**
         * v9.0 Accessibility port (§9 item 3): save a recorder's JSON
         * verbatim. [SkillLearningRecorder.stop] returns the recorded
         * steps as a JSON string (the recorder itself is gone by then),
         * so the native record-stop path stores that string under the
         * same "skill:<id>" key [save] uses — [load] reads both shapes
         * identically. Steps stay on-device in SharedPreferences.
         * v8.1.1 CI #236 restore: the M4(b)-kept callers
         * (LiveToolExecutor, AutomationViewModelV9,
         * DefaultAssistantScreenV9) still call this.
         */
        fun saveJson(serverId: String, json: String) {
            prefs.edit().putString("skill:$serverId", json).apply()
        }

        fun load(serverId: String): List<SkillStep> {
            val raw = prefs.getString("skill:$serverId", null) ?: return emptyList()
            return try {
                val arr = JSONObject(raw).optJSONArray("steps") ?: return emptyList()
                (0 until arr.length()).mapNotNull { SkillStep.fromJson(arr.getJSONObject(it)) }
            } catch (e: Exception) { emptyList() }
        }

        fun delete(serverId: String) {
            prefs.edit().remove("skill:$serverId").remove("approved:$serverId").apply()
        }

        fun isApproved(serverId: String): Boolean = prefs.getString("approved:$serverId", null) == "yes"

        fun markApproved(serverId: String) {
            prefs.edit().putString("approved:$serverId", "yes").apply()
        }

        fun listIds(): List<String> =
            prefs.all.keys.filter { it.startsWith("skill:") }.map { it.removePrefix("skill:") }
    }

    data class ReplayResult(
        val ok: Boolean,
        val stepsDone: Int,
        val stepsTotal: Int,
        val stoppedAt: Int?,
        val reason: String,
    ) {
        fun toJson(): JSONObject {
            val o = JSONObject()
            o.put("ok", ok)
            o.put("steps_done", stepsDone)
            o.put("steps_total", stepsTotal)
            if (stoppedAt != null) o.put("stopped_at", stoppedAt)
            o.put("reason", reason)
            return o
        }
    }

    /**
     * Replay a stored skill. Verifies EVERY step's anchor is on screen
     * before acting (readScreen contains anchor). Mismatch -> stop at
     * once, report stepsDone/stoppedAt/reason. Returns "off" style
     * failures as ok=false, never throws.
     *
     * @param approved "yes" only when the Boss approved this skill's first
     *   replay (server gate /api/skills/replay returned ok). Without it,
     *   replay refuses with reason "need-approval".
     */
    fun replay(driver: SkillDriver, store: SkillStore, serverId: String, approved: String): ReplayResult {
        if (approved != "yes" && !store.isApproved(serverId)) {
            return ReplayResult(false, 0, 0, null, "need-approval: pehli replay ke liye Boss ki \"haan\" chahiye")
        }
        val steps = store.load(serverId)
        if (steps.isEmpty()) {
            return ReplayResult(false, 0, 0, null, "no-steps: is skill ke steps is phone par nahi mile (dobara record karo)")
        }
        var done = 0
        for ((i, step) in steps.withIndex()) {
            // Verify: the anchor must be visible RIGHT NOW (except scroll/back/home).
            if ((step.verb == "tap" || step.verb == "type") && step.anchor != null) {
                val screen = try { driver.readScreen() } catch (e: Exception) { "" }
                if (!screen.contains(step.anchor)) {
                    return ReplayResult(false, done, steps.size, i, "anchor-not-found: \"" + step.anchor.take(60) + "\" screen par nahi mila (app update se layout badal gaya ho sakta hai) — replay yahin ruk gaya, aage koi tap nahi hua")
                }
            }
            val res = try {
                when (step.verb) {
                    "tap" -> driver.tapText(step.anchor ?: "")
                    "type" -> driver.typeText(step.text ?: "")
                    "scroll" -> driver.scroll(step.text ?: "down")
                    "back" -> driver.goBack()
                    "home" -> driver.goHome()
                    else -> "fail"
                }
            } catch (e: Exception) { "fail" }
            if (res == "off" || res == "fail" || res.isEmpty()) {
                return ReplayResult(false, done, steps.size, i, "step-failed: step ${i + 1} (${step.verb}) nahi chala — replay ruk gaya")
            }
            done++
            try { Thread.sleep(450) } catch (e: Exception) { }
        }
        store.markApproved(serverId)
        return ReplayResult(true, done, steps.size, null, "ok: $done/${steps.size} steps poore hue")
    }
}

/* v7.9.0 Wave 3 Team D (#17) — session holder (BRIDGE-PATCH.md §2).
   Added at merge: SkillLearning.kt as shipped defines no recorder session
   holder. The bridge record start/stop entry points that called it are removed in v8.1.1. Steps stay
   on-device; the server only ever receives skill metadata via /api/skills. */
object SkillLearningRecorder {
    @Volatile var current: SkillLearning.SkillRecorder? = null
    fun start(appPackage: String) { current = SkillLearning.SkillRecorder(appPackage) }
    fun stop(ctx: android.content.Context): String {
        val rec = current ?: return "{}"
        current = null
        // serverId is assigned by /api/skills AFTER the web layer saves the
        // skill metadata; until then the recorder JSON is held in memory and
        // the web layer calls w3dSkillSaveLocal(serverId) below.
        SkillLearningRecorderPending.json = rec.toJson().toString()
        return rec.toJson().toString()
    }
}
object SkillLearningRecorderPending { @Volatile var json: String? = null }
