package dev.pages.badshah222ai.data.ai

import dev.pages.badshah222ai.core.SecureStore
import dev.pages.badshah222ai.data.supabase.SupabaseApi
import dev.pages.badshah222ai.domain.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** Provider switching + per-user keys + usage reporting. There is NO shared developer key anywhere. */
class AiRepository(private val store: SecureStore, private val cloud: SupabaseApi) {
    // v8.1.2 P9: the native FT Fusion provider is REMOVED from the client
    // map — chat goes through the web app (/api/chat, Issue 7). The
    // FtFusionClient class itself stays (SecretChatScreen + the HomeScreen
    // image chain still import it — deleting it would break the build).
    private val clients = mapOf(Provider.GEMINI to GeminiClient(), Provider.GROQ to GroqClient(), Provider.OPENROUTER to OpenRouterClient())
    private fun client(p: Provider) = clients.getValue(p)

    fun isConfigured(p: Provider) = store.apiKey(p) != null && store.model(p) != null

    /** Tests the key with a real request and returns the models it may use. */
    suspend fun testConnection(p: Provider, key: String): List<String> {
        // v8.1.2 P9: FT Fusion can no longer be tested natively — its chat
        // runs in the web app now. A stored FUSION provider from an older
        // install hits this guard instead of a dead ping.
        if (p == Provider.FUSION) throw AiException("fusion_removed", "removed", "FT Fusion chat now runs in the web app — pick Gemini, Groq or OpenRouter here.")
        require(key.isNotBlank()) { "empty key" }
        val models = client(p).listModels(key.trim())
        if (models.isEmpty()) throw AiException("no_models", "no models", "The key works but no chat models are available on this account.")
        return models
    }

    /**
     * Checks the ONE Live model this app uses — Gemini 3.8 Live (owner's rule,
     * 2026-11-17: no other Live model is picked or shown). Returns
     * "gemini-3.8-live" when the user's Gemini key offers it, else null —
     * the app then uses the classic voice mode.
     */
    suspend fun detectLiveModel(): String? {
        val key = store.apiKey(Provider.GEMINI) ?: return null
        val gemini = clients.getValue(Provider.GEMINI) as GeminiClient
        val live = runCatching { gemini.listLiveModels(key) }.getOrDefault(emptyList())
        val has = live.any { it == "gemini-3.8-live" }
        store.liveCandidates = live.joinToString(",")
        store.liveModel = if (has) "gemini-3.8-live" else null
        return if (has) "gemini-3.8-live" else null
    }

    /** The composed system instruction for the current personality + brain + emotion + identity settings. */
    fun systemPrompt(emotionStyle: String): String = SystemPrompt.build(
        Personalities.fromId(store.personalityId).prompt,
        Brains.fromId(store.brainId).prompt,
        emotionStyle,
        store.language,
        store.assistantName,
        store.responseStyle,
    )

    suspend fun chat(
        history: List<ChatMessage>,
        emotionStyle: String = "Speak warmly and heartily, like a close friend who is genuinely glad to talk.",
    ): AiReply {
        val p = store.provider
        // v8.1.2 P9: a stored FUSION provider from an older install can no
        // longer chat natively — FT Fusion chat runs in the web app now.
        if (p == Provider.FUSION) throw AiException("no_key", "no key", "FT Fusion chat now runs in the web app — pick Gemini, Groq or OpenRouter in Settings to start chatting.")
        val key = store.apiKey(p) ?: throw AiException("no_key", "no key", "Add your ${p.label} API key in Settings to start chatting.")
        val model = store.model(p) ?: throw AiException("no_model", "no model", "Test your ${p.label} connection and choose a model in Settings.")
        return try {
            val reply = client(p).chat(key, model, systemPrompt(emotionStyle), history.takeLast(20))
            cloud.recordUsage(p.id, model, "chat", true, reply.inputTokens, reply.outputTokens, reply.latencyMs.toInt(), null)
            reply
        } catch (e: AiException) {
            cloud.recordUsage(p.id, model, "chat", false, 0, 0, null, e.code)
            throw e
        }
    }

    /**
     * Image understanding (screen share, photos) via the user's own Gemini key —
     * the same key Live voice needs. Direct HTTP to the official Gemini endpoint.
     */
    suspend fun vision(prompt: String, imageBase64: String, mimeType: String = "image/jpeg"): AiReply {
        val key = store.apiKey(Provider.GEMINI) ?: throw AiException(
            "no_key", "no gemini key",
            "Screen samajhne ke liye pehle Settings → Connections mein apni Google Gemini API key lagao, Boss — yehi key Live voice ke liye bhi chahiye hoti hai.",
        )
        val model = store.model(Provider.GEMINI)?.takeIf { it.contains("flash") || it.contains("pro") } ?: "gemini-2.5-flash"
        val t0 = System.currentTimeMillis()
        val payload = JSONObject()
            .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text",
                systemPrompt("Speak warmly and heartily, like a close friend who is genuinely glad to talk.")))))
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray()
                .put(JSONObject().put("text", prompt))
                .put(JSONObject().put("inline_data", JSONObject().put("mime_type", mimeType).put("data", imageBase64))))))
        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .header("x-goog-api-key", key).header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val text = withContext(Dispatchers.IO) {
            http.newCall(req).execute().use { res ->
                val bodyStr = res.body?.string().orEmpty()
                if (!res.isSuccessful) throw AiException("vision_${res.code}", bodyStr.take(160), "Gemini vision ne jawab nahi diya (HTTP ${res.code}). Key check karo ya thodi dair baad try karo, Boss.")
                val parts = JSONObject(bodyStr).optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")
                val sb = StringBuilder()
                if (parts != null) for (i in 0 until parts.length()) sb.append(parts.optJSONObject(i)?.optString("text") ?: "")
                sb.toString()
            }
        }
        if (text.isBlank()) throw AiException("vision_empty", "empty", "Screen parh li, lekin Gemini ne kuch bataya nahi. Dobara try karo, Boss.")
        cloud.recordUsage("gemini", model, "vision", true, 0, 0, (System.currentTimeMillis() - t0).toInt(), null)
        return AiReply(text.trim(), Provider.GEMINI, model, 0, 0, System.currentTimeMillis() - t0)
    }
}
