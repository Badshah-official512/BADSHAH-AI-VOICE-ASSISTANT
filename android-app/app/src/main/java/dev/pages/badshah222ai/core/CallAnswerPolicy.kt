package dev.pages.badshah222ai.core

import android.content.Context
import org.json.JSONObject

/**
 * v7.9.0 Wave 2 Team A — #3 Call Answer policy hook (NATIVE side only).
 *
 * - Voice: HAMMESHA assistant ki awaaz (Live engine ki female voice,
 *   Aoede default). Boss ki apni awaaz mein jawab (#2 voice clone) Wave 3
 *   hai — clone provider abhi hai hi nahi, is liye yahan `voice` kabhi
 *   "clone" nahi hota. Koi bhi caller ko "tumhari awaaz" ka wada nahi.
 * - Policy decision pure function hai (decide): voiceprint enrolled hai?
 *   caller pehchana hua hai (on-device contacts/people)? policy kya kehti
 *   hai? — is se Live engine ko "answer karo / na karo" ka faisla milta
 *   hai. Asal GSM call uthana native dialer ka kaam hai; ye hook sirf
 *   policy + summary ka record tay karta hai (server route /api/call/answer
 *   faisla dobara check karta hai — client ka faisla akela kaafi nahi).
 * - Policy storage: sirf is phone ki SharedPreferences (ba_w2_callpolicy).
 *   Server par policy store nahi hoti — summary + intent server par jate
 *   hain (call_summaries table, migration 023).
 */
object CallAnswerPolicy {
    const val PREFS = "ba_w2_callpolicy"

    data class Policy(
        val enabled: Boolean = false,
        /** "known" = sirf pehchane hue callers; "anyone" = koi bhi caller. */
        val who: String = "known",
        /** Summary call ke baad save karni hai? */
        val saveSummary: Boolean = true,
        /** Busy auto-reply (#69) bhi on hai? */
        val busyReply: Boolean = false
    )

    data class Decision(val allowed: Boolean, val voice: String, val reason: String)

    fun load(ctx: Context): Policy {
        return try {
            val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            Policy(
                enabled = p.getBoolean("enabled", false),
                who = p.getString("who", "known") ?: "known",
                saveSummary = p.getBoolean("save_summary", true),
                busyReply = p.getBoolean("busy_reply", false)
            )
        } catch (e: Exception) { Policy() }
    }

    fun save(ctx: Context, json: String): String {
        return try {
            val o = JSONObject(json)
            val who = o.optString("who", "known")
            if (who != "known" && who != "anyone") return "fail"
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean("enabled", o.optBoolean("enabled", false))
                .putString("who", who)
                .putBoolean("save_summary", o.optBoolean("save_summary", true))
                .putBoolean("busy_reply", o.optBoolean("busy_reply", false))
                .apply()
            "ok"
        } catch (e: Exception) { "fail" }
    }

    fun toJson(p: Policy): String {
        return try {
            JSONObject()
                .put("enabled", p.enabled)
                .put("who", p.who)
                .put("save_summary", p.saveSummary)
                .put("busy_reply", p.busyReply)
                .put("voice", "assistant")
                .put("clone_available", false)
                .toString()
        } catch (e: Exception) { "{}" }
    }

    /**
     * Faisla: answer kare ya nahi.
     * - Policy off -> deny ("policy-off").
     * - Voiceprint enrolled NAHI -> deny ("no-voiceprint"): sirf Boss ki
     *   pehchan ke baad hi us ki taraf se jawab banta hai (#3 depends on #1).
     * - who=known aur caller unknown -> deny ("unknown-caller").
     * - Baqi -> allow, voice hamesha "assistant".
     */
    fun decide(policy: Policy, voiceprintEnrolled: Boolean, callerKnown: Boolean): Decision {
        if (!policy.enabled) return Decision(false, "assistant", "policy-off")
        if (!voiceprintEnrolled) return Decision(false, "assistant", "no-voiceprint")
        if (policy.who == "known" && !callerKnown) return Decision(false, "assistant", "unknown-caller")
        return Decision(true, "assistant", "allowed")
    }

    fun decideJson(policy: Policy, voiceprintEnrolled: Boolean, callerKnown: Boolean): String {
        return try {
            val d = decide(policy, voiceprintEnrolled, callerKnown)
            JSONObject()
                .put("allowed", d.allowed)
                .put("voice", d.voice)
                .put("reason", d.reason)
                .put("clone_available", false)
                .toString()
        } catch (e: Exception) { "{\"allowed\":false,\"voice\":\"assistant\",\"reason\":\"fail\",\"clone_available\":false}" }
    }
}
