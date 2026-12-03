package dev.pages.badshah222ai.data.worker

import dev.pages.badshah222ai.data.ai.http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Cloudflare Worker client (Fix pass, 2026-12-03) — the app's calls to the
 * live Worker at https://badshah222-ai.pages.dev.
 *
 * Routes verified against the staged Worker source
 * (~/workspace/v90-stage/apis/tier1/staged-worker/_worker.js) AND against
 * the live site (unauthenticated calls return the worker's own 401, which
 * proves the routes exist live):
 * - GET  /api/referral — Firebase Bearer token. 200:
 *   {ok:true, code, link, joins:<total>, joined:[{name, joined_at}]}
 *   401 LOGIN_REQUIRED / BAD_TOKEN, 503 REFERRAL_NOT_READY.
 * - POST /api/referral/attribute {code} — Firebase Bearer token. 200:
 *   {ok:true} | {ok:true, already:true} | {ok:true, referred_by:{name}}
 *   400 INVALID_CODE / SELF_REFERRAL, 404 CODE_NOT_FOUND, 403 BLOCKED.
 * - POST /api/agent/task {goal} — Firebase Bearer token. 200:
 *   {ok:true, id}. The Agent Computer runner polls GET /api/agent/queue
 *   (runner key, server-side only) for status='queued' rows, so a created
 *   task is picked up without any app-side polling.
 * - GET  /api/agent/tasks — Firebase Bearer token. 200:
 *   {tasks:[{id, goal, status, result, error, created_at}]} (latest 10).
 *
 * Auth is the Firebase ID token (verifyFirebaseToken on the worker) — NOT
 * the Supabase role-stamped token; see [dev.pages.badshah222ai.data.auth.AuthRepository.workerToken].
 * Every call throws [WorkerException] with the worker's own error text on
 * failure, so callers show the server's words instead of inventing their own.
 * No sample data is ever returned: a missing code is null, never a fake.
 */
class WorkerException(message: String) : Exception(message)

data class ReferralData(
    val code: String,
    val link: String,
    val joins: Int,
    val joinedNames: List<String>,
)

data class AgentTaskInfo(
    val id: String,
    val goal: String,
    val status: String, // "queued" | "running" | "done" | "failed"
    val result: String?,
    val error: String?,
)

object WorkerApi {
    const val WORKER_BASE = "https://badshah222-ai.pages.dev"
    private val jsonMedia = "application/json".toMediaType()

    // ---- synchronous core (OkHttp execute). Suspend wrappers below run it
    // on Dispatchers.IO; the Live tool executor calls it directly because
    // it already runs on a background thread (see LiveToolExecutor). ----

    private fun callBlocking(
        token: String,
        method: String,
        path: String,
        bodyJson: String? = null,
    ): JSONObject {
        val builder = Request.Builder().url("$WORKER_BASE$path")
            .header("Authorization", "Bearer $token")
        if (method == "GET") builder.get()
        else builder.method(method, (bodyJson ?: "{}").toRequestBody(jsonMedia))
        http.newCall(builder.build()).execute().use { res ->
            val text = res.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull() ?: JSONObject()
            // NOTE: not every route returns an "ok" field — /api/agent/tasks
            // returns {tasks:[...]} only. So a missing "ok" is NOT an error;
            // only an explicit ok:false (or a non-2xx status) fails.
            if (!res.isSuccessful || (json.has("ok") && !json.optBoolean("ok"))) {
                throw WorkerException(
                    json.optString("error").ifBlank { "Server error (HTTP ${res.code}). Please try again." },
                )
            }
            return json
        }
    }

    private fun referralFrom(json: JSONObject): ReferralData {
        val joined = json.optJSONArray("joined")
        val names = ArrayList<String>()
        if (joined != null) {
            for (i in 0 until joined.length()) {
                joined.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }?.let { names.add(it) }
            }
        }
        return ReferralData(
            code = json.optString("code"),
            link = json.optString("link"),
            joins = json.optInt("joins", names.size),
            joinedNames = names,
        )
    }

    // ---- referral (A20) ----

    fun referralBlocking(token: String): ReferralData =
        referralFrom(callBlocking(token, "GET", "/api/referral"))

    suspend fun referral(token: String): ReferralData =
        withContext(Dispatchers.IO) { referralBlocking(token) }

    /**
     * Records a join via a code. Returns (ok, message): ok is true for a
     * fresh attribution AND for an already-attributed account (the worker
     * answers {ok:true, already:true} then — the join stands, it is not
     * an error).
     */
    fun attributeReferralBlocking(token: String, code: String): Pair<Boolean, String> {
        val body = JSONObject().put("code", code.trim().uppercase()).toString()
        val json = callBlocking(token, "POST", "/api/referral/attribute", body)
        if (json.optBoolean("already")) return true to "This code was already used on your account."
        val name = json.optJSONObject("referred_by")?.optString("name").orEmpty()
        return true to if (name.isNotBlank()) "Code accepted — you joined through $name."
        else "Code accepted."
    }

    suspend fun attributeReferral(token: String, code: String): Pair<Boolean, String> =
        withContext(Dispatchers.IO) { attributeReferralBlocking(token, code) }

    // ---- Agent Computer (Live tools agent_task / agent_result) ----

    /** Creates an Agent Computer task. Returns the job id. */
    fun createAgentTaskBlocking(token: String, goal: String): String {
        val body = JSONObject().put("goal", goal.trim()).toString()
        val json = callBlocking(token, "POST", "/api/agent/task", body)
        val id = json.optString("id").ifBlank { json.optString("task_id") }
        if (id.isBlank()) throw WorkerException("The Agent Computer took the task but gave no job id.")
        return id
    }

    /** Latest tasks (newest first, max 10 on the server). Null when the list cannot be read. */
    fun agentTasksBlocking(token: String): List<AgentTaskInfo> {
        val json = callBlocking(token, "GET", "/api/agent/tasks")
        val arr = json.optJSONArray("tasks") ?: return emptyList()
        val out = ArrayList<AgentTaskInfo>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                AgentTaskInfo(
                    id = o.optString("id"),
                    goal = o.optString("goal"),
                    status = o.optString("status"),
                    result = o.optString("result").ifBlank { null },
                    error = o.optString("error").ifBlank { null },
                ),
            )
        }
        return out
    }

    fun agentTaskBlocking(token: String, id: String): AgentTaskInfo? =
        agentTasksBlocking(token).firstOrNull { it.id == id }
}
