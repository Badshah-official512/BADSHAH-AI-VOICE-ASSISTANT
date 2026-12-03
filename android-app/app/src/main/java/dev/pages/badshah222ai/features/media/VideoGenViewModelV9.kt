package dev.pages.badshah222ai.features.media

import android.app.Application
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * A4 — Video Generation ViewModel. APK-DESIGN §3 A4.
 *
 * Backend contract (verified from the staged Worker source
 * ~/workspace/v90-stage/apis/tier1/staged-worker/_worker.js, handleVideo):
 *   POST https://badshah222-ai.pages.dev/api/video  {"prompt": "..."}
 *     -> {"name": "agn:…"/"nov:…"/"agt:…", "done": false, "provider": "agnes"|"novai"}
 *        or {"done": true, "url": "<mp4>"}
 *   GET  https://badshah222-ai.pages.dev/api/video?name=<token>
 *     -> {"done": false} while rendering, {"done": true, "url": "<mp4>"} when ready,
 *        or {"error": "..."} on failure.
 * Poll every 30s, up to 15 minutes (the worker's own poll guidance).
 * No auth header is needed for this route (the worker's misuse gate only
 * blocks listed accounts; unauthenticated calls pass it).
 * Duration/style: the worker reads only `prompt` on POST, so NOTHING else
 * in the request body can change the result. Wave 2 (2026-12-03) acts on
 * that honestly, after reading handleVideo in the staged Worker:
 *   - Duration: REMOVED from the UI. Agnes hardcodes `seconds: '5'` and
 *     the NovAI / Pollinations paths send no duration at all — no duration
 *     choice could ever take effect, so the chips are gone and the screen
 *     states the fixed ~5 s length. `duration` below is only the fixed
 *     "5s" label shown on results / recent rows.
 *   - Style: the chips stay, but they are NOT a separate request field any
 *     more (the worker ignored it). The chosen style is folded into the
 *     prompt text itself (see effectivePrompt), which the worker forwards
 *     verbatim to the provider — so the style genuinely shapes the video.
 * NOTE: MEMORY.md records /api/video completion as NOT proven live; the
 * first live generation must be verified in QA.
 */
data class GeneratedVideo(
    val url: String,
    val prompt: String,
    val style: String,
    val durationLabel: String,
    val atMs: Long = System.currentTimeMillis(),
)

class VideoGenViewModelV9(app: Application) : AndroidViewModel(app) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    val prompt = MutableStateFlow("")
    val style = MutableStateFlow("Short")
    /** Fixed label only — the provider fixes the length at ~5 s (see the
     *  KDoc above). There is no duration control and nothing sends a
     *  duration any more; this is just the label on results / recent rows. */
    val duration = MutableStateFlow("5s")
    val busy = MutableStateFlow(false)
    val progressNote = MutableStateFlow<String?>(null)
    val result = MutableStateFlow<GeneratedVideo?>(null)
    val recent = MutableStateFlow<List<GeneratedVideo>>(emptyList())
    val error = MutableStateFlow<String?>(null)
    val status = MutableStateFlow<String?>(null)

    val styles = listOf("Ad", "Short", "Story")

    /** Folds the style chip into the prompt text sent to the provider.
     *  The worker forwards `prompt` verbatim, so this is the only way a
     *  style choice can reach the video. "Short" is the default shape
     *  (a ~5 s vertical clip) and adds no words. The user's typed prompt
     *  is kept untouched in [GeneratedVideo.prompt] / the result card. */
    private fun effectivePrompt(raw: String): String = when (style.value) {
        "Ad" -> "Advertisement-style video: $raw"
        "Story" -> "Story-style video with a beginning, middle and end: $raw"
        else -> raw
    }

    companion object {
        const val WORKER_BASE = "https://badshah222-ai.pages.dev"
        const val POLL_EVERY_MS = 30_000L
        const val MAX_POLLS = 30
    }

    fun generate() {
        val raw = prompt.value.trim()
        if (raw.isEmpty() || busy.value) return
        viewModelScope.launch {
            busy.value = true; error.value = null; status.value = null; result.value = null
            progressNote.value = "Starting video…"
            try {
                val start = postVideo(effectivePrompt(raw))
                val url = pollVideo(start)
                val video = GeneratedVideo(url, raw, style.value, duration.value)
                result.value = video
                recent.value = (listOf(video) + recent.value).take(10)
                status.value = "Video is ready."
                progressNote.value = null
            } catch (e: Exception) {
                error.value = e.message?.take(200) ?: "Video could not be made. Please try again."
                progressNote.value = null
            } finally {
                busy.value = false
            }
        }
    }

    /** POST /api/video — sends ONLY the prompt (style already folded in).
     *  No duration/style fields: the worker ignores them, so sending them
     *  would imply they do something. Returns the job token or a URL. */
    private suspend fun postVideo(promptText: String): String = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("prompt", promptText)
            .toString()
            .toRequestBody("application/json".toMediaType())
        val req = Request.Builder().url("$WORKER_BASE/api/video").post(body).build()
        http.newCall(req).execute().use { res ->
            val text = res.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull()
            if (json?.optBoolean("done") == true) {
                return@withContext json.optString("url").ifBlank { throw IllegalStateException("Video finished but no URL came back.") }
            }
            val name = json?.optString("name").orEmpty()
            if (name.isNotBlank()) return@withContext "TOKEN:$name"
            val err = json?.optString("error").orEmpty()
            throw IllegalStateException(if (err.isNotBlank()) err else "Video did not start (HTTP ${res.code}). Please try again later.")
        }
    }

    /** Polls GET /api/video?name=<token> until done (30s x 30 = 15 min max). */
    private suspend fun pollVideo(start: String): String {
        if (!start.startsWith("TOKEN:")) return start
        val token = start.removePrefix("TOKEN:")
        repeat(MAX_POLLS) { poll ->
            progressNote.value = "Rendering video… (${poll + 1}/$MAX_POLLS checks, about 30s apart)"
            delay(POLL_EVERY_MS)
            val done = withContext(Dispatchers.IO) {
                val req = Request.Builder()
                    .url("$WORKER_BASE/api/video?name=${Uri.encode(token)}")
                    .get().build()
                http.newCall(req).execute().use { res ->
                    val text = res.body?.string().orEmpty()
                    val json = runCatching { JSONObject(text) }.getOrNull()
                    val err = json?.optString("error").orEmpty()
                    if (err.isNotBlank()) throw IllegalStateException(err)
                    if (json?.optBoolean("done") == true) json.optString("url") else null
                }
            }
            if (!done.isNullOrBlank()) return done
        }
        throw IllegalStateException("Video is still rendering after 15 minutes. Check back later — it may finish in the background.")
    }

    fun selectRecent(video: GeneratedVideo) {
        result.value = video
        prompt.value = video.prompt
        style.value = video.style
        duration.value = video.durationLabel
    }

    /** Downloads the finished MP4 with the system DownloadManager. */
    fun download() {
        val video = result.value ?: return
        runCatching {
            val req = DownloadManager.Request(Uri.parse(video.url))
                .setTitle("BADSHAH AI video")
                .setDescription(video.prompt.take(80))
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "badshah-video-${System.currentTimeMillis()}.mp4")
                .setAllowedOverMetered(true)
            val dm = getApplication<Application>().getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(req)
            status.value = "Download started — check Downloads."
        }.onFailure { e -> error.value = "Download failed: ${e.message?.take(80) ?: "unknown"}" }
    }

    /** Shares the video URL with any app (real ACTION_SEND). */
    fun share() {
        val video = result.value ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Video made with BADSHAH AI — \"${video.prompt}\": ${video.url}")
        }
        getApplication<Application>().startActivity(
            Intent.createChooser(intent, "Share video").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Extracts the first frame as a thumbnail image and saves it to Pictures. */
    fun saveThumbnail() {
        val video = result.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val retriever = MediaMetadataRetriever()
                retriever.setDataSource(video.url, HashMap())
                val frame: Bitmap? = retriever.getFrameAtTime(0)
                retriever.release()
                val bmp = frame ?: throw IllegalStateException("Could not read a video frame.")
                val name = "badshah-video-thumb-${System.currentTimeMillis()}.jpg"
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/BADSHAH AI")
                }
                val resolver = getApplication<Application>().contentResolver
                val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Could not save thumbnail.")
                resolver.openOutputStream(uri)?.use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 90, out) }
                withContext(Dispatchers.Main) { status.value = "Thumbnail saved to Pictures / BADSHAH AI." }
            }.onFailure { e ->
                withContext(Dispatchers.Main) { error.value = "Thumbnail failed: ${e.message?.take(80) ?: "unknown"}" }
            }
        }
    }

    fun dismissError() { error.value = null }
}
