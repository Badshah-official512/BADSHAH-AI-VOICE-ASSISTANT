package dev.pages.badshah222ai.data.ai

import dev.pages.badshah222ai.domain.AiException
import dev.pages.badshah222ai.domain.AiReply
import dev.pages.badshah222ai.domain.ChatMessage
import dev.pages.badshah222ai.domain.Provider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * FT Fusion — the owner's own AI gateway (built by the FT team).
 * The key is NEVER built in: every call takes the user's own stored FT key
 * (Settings → Connections, SecureStore key_fusion) or fails honestly with
 * no_key. FT chat in the web app uses the pooled key via the Worker instead
 * (v8.1.2 Issue 7) — this native path is only for a user-saved key:
 *  - 10 text models for chat and coding (FIXED 2026-12-05: the two invalid models
 *    (max/flex) are gone — removed; fusion-vortex added)
 *  - fusion-uni / fusion-astra for image generation (returns a hosted image URL)
 * The gateway answers JSON: {status:"success", ...} or {status:"error", error:"..."}.
 * Server errors are surfaced honestly to the user — never faked into a reply.
 */
object FtFusion {
    private const val BASE = "https://ft-fusion.shehryarteam8876.workers.dev/ft/api"

    val TEXT_MODELS = listOf(
        "fusion-pulse", "fusion-spark", "fusion-lexus", "fusion-synth", "fusion-vortex",
        "fusion-void", "fusion-reaper", "fusion-dread", "fusion-shadow", "fusion-abyss",
    )
    val IMAGE_MODELS = listOf("fusion-uni", "fusion-astra")

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build()

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private suspend fun call(model: String, q: String, apiKey: String): JSONObject = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) throw AiException("no_key", "no key", "FT Fusion key nahi hai — Settings → Connections mein apni FT Fusion key save karo, Boss.")
        val url = "$BASE?key=${enc(apiKey)}&model=${enc(model)}&q=${enc(q)}"
        val res = client.newCall(Request.Builder().url(url).build()).execute()
        val body = res.body?.string().orEmpty()
        val json = runCatching { JSONObject(body) }.getOrNull()
            ?: throw AiException("fusion_bad_response", "bad response", "FT Fusion ne ajeeb jawab diya. Dobara try karo.")
        if (json.optString("status") != "success") {
            val err = json.optString("error").ifBlank { "FT Fusion server error" }
            throw AiException("fusion_error", err, "FT Fusion: $err")
        }
        json
    }

    /** One text/coding completion. [prompt] is the fully composed conversation text. */
    suspend fun chat(model: String, prompt: String, apiKey: String): String {
        val json = call(model, prompt, apiKey)
        val reply = sequenceOf("response", "reply", "text", "answer", "message", "output")
            .map { json.optString(it) }.firstOrNull { it.isNotBlank() }
            ?: json.optJSONObject("data")?.let { d -> sequenceOf("response", "reply", "text", "answer").map { d.optString(it) }.firstOrNull { it.isNotBlank() } }
            ?: throw AiException("fusion_empty", "empty reply", "FT Fusion ne khaali jawab diya. Dobara try karo.")
        return reply
    }

    /** Generates an image and returns its hosted URL (valid for about an hour). */
    suspend fun image(model: String, prompt: String, apiKey: String): String {
        val json = call(model, prompt, apiKey)
        val url = json.optJSONObject("image")?.optString("image_url").orEmpty()
        if (url.isBlank()) throw AiException("fusion_no_image", "no image", "Image nahi ban saka. Dobara try karo.")
        return url
    }
}

/** AiClient adapter so FT Fusion sits next to Gemini/Groq in provider switching. */
class FtFusionClient : AiClient {
    override val provider = Provider.FUSION
    override suspend fun listModels(apiKey: String): List<String> = FtFusion.TEXT_MODELS
    override suspend fun chat(apiKey: String, model: String, system: String, history: List<ChatMessage>): AiReply {
        val t0 = System.currentTimeMillis()
        val sb = StringBuilder(system)
        sb.append("\n\nConversation so far:\n")
        history.takeLast(12).forEach { m -> sb.append(if (m.role == "user") "User: " else "Assistant: ").append(m.content).append('\n') }
        sb.append("\nReply as the Assistant to the last User message. If files/code were requested, follow the file-block format exactly.")
        val text = FtFusion.chat(model, sb.toString().take(9000), apiKey)
        return AiReply(text, Provider.FUSION, model, 0, 0, System.currentTimeMillis() - t0)
    }
}

/**
 * Pollinations.ai — free services that need NO key (verified live 2026-11-16):
 *  - image generation: the URL itself renders the picture
 *  - one free text model (openai-fast), used as the automatic chat fallback when the
 *    FT Fusion gateway is having a bad moment, so the assistant keeps answering.
 */
object Pollinations {
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).build()

    fun imageUrl(prompt: String): String {
        val enc = URLEncoder.encode(prompt.take(300), "UTF-8").replace("+", "%20")
        val seed = (System.currentTimeMillis() % 100000).toString()
        return "https://image.pollinations.ai/prompt/$enc?width=1024&height=1024&nologo=true&seed=$seed"
    }

    suspend fun chat(prompt: String): String = withContext(Dispatchers.IO) {
        val enc = URLEncoder.encode(prompt.take(6000), "UTF-8").replace("+", "%20")
        val req = Request.Builder().url("https://text.pollinations.ai/$enc?model=openai-fast").build()
        http.newCall(req).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful || body.isBlank()) throw AiException("backup_down", "HTTP ${res.code}", "Backup service bhi jawab nahi de raha, Boss. Thodi dair baad try karo.")
            body.trim()
        }
    }
}
