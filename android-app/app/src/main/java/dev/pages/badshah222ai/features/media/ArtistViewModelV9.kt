package dev.pages.badshah222ai.features.media

import android.app.Application
import android.app.WallpaperManager
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Environment
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pages.badshah222ai.BadshahApp
import dev.pages.badshah222ai.domain.AiException
import dev.pages.badshah222ai.domain.Provider
import dev.pages.badshah222ai.data.ai.ImageGenerationService
import dev.pages.badshah222ai.data.ai.http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * Artist style presets. Each preset maps to a concrete prompt suffix that
 * is appended to the user's plain prompt by [buildEnhancedPrompt] — the
 * mapping lives here in code (and in FIX-LOG-2.md §Artist), not hidden
 * in a prompt string. No preset changes the backend: every style goes
 * through the same ImageGenerationService chain (FtFusion → Pollinations).
 */
enum class ArtistStyle(val label: String, val suffix: String) {
    REALISTIC(
        "Realistic",
        "ultra realistic, natural light, real photograph, sharp details, true to life, highly detailed",
    ),
    PHOTOREALISTIC(
        "Photorealistic",
        "photorealistic, 85mm lens, f/1.8, shallow depth of field, studio lighting, 8k detail, natural skin texture",
    ),
    PORTRAIT(
        "Portrait",
        "professional portrait photograph, 85mm portrait lens, soft studio lighting, sharp focus on face, blurred background, natural skin texture",
    ),
    LANDSCAPE(
        "Landscape",
        "landscape photograph, golden hour light, wide angle, dramatic sky, rich detail, natural colours",
    ),
    PRODUCT(
        "Product",
        "professional product photograph, studio lighting, clean background, sharp details, commercial quality",
    ),
}

/**
 * Turns a plain user prompt into a photorealistic prompt for [style].
 * Deterministic, on-device string composition — no network call, no model
 * call. The result is shown to the user in an editable field before
 * generating; the user may edit it freely.
 */
fun buildEnhancedPrompt(plain: String, style: ArtistStyle): String {
    return "${plain.trim()}, ${style.suffix}"
}

/**
 * Artist — perfect + realistic image creator. Boss definition 2026-12-03
 * 15:50 PKT: "Artist matlab perfect image creator our realistic image
 * creator". A SEPARATE Tools Hub tool — A3 "Make An Image" does NOT count
 * as Artist. A3 stays the general image generator (Poster / Thumbnail /
 * Logo / Photo styles); Artist is the quality/realism specialist
 * (Realistic / Photorealistic / Portrait / Landscape / Product).
 *
 * Flow: plain prompt → Enhance (visible, editable enhanced prompt) →
 * Generate via the shared ImageGenerationService (same FtFusion →
 * Pollinations chain as A3 — no fake generation, no placeholder images;
 * a backend failure shows the real error). Result: image + Download /
 * Share / Generate again / Wallpaper. "Use as chat background" is NOT
 * offered — it does not exist in A3 either, and the brief forbids
 * building a new background feature for it.
 */
class ArtistViewModelV9(app: Application) : AndroidViewModel(app) {
    private val container = (app as BadshahApp).container

    /** The user's plain prompt, as typed or spoken. */
    val prompt = MutableStateFlow("")

    /** The enhanced (photorealistic) prompt — visible and editable on screen. */
    val enhancedPrompt = MutableStateFlow("")

    /** True once the user has typed in the enhanced field; their edit wins
     *  over automatic re-derivation until they tap Enhance again. */
    val enhancedEdited = MutableStateFlow(false)

    val style = MutableStateFlow(ArtistStyle.PHOTOREALISTIC)
    val busy = MutableStateFlow(false)
    val result = MutableStateFlow<GeneratedImage?>(null)
    val recent = MutableStateFlow<List<GeneratedImage>>(emptyList())
    val error = MutableStateFlow<String?>(null)
    val status = MutableStateFlow<String?>(null)
    val listening = MutableStateFlow(false)

    val styles = ArtistStyle.values().toList()

    /** Rebuilds the enhanced prompt from the plain prompt + current style.
     *  Always runs on an explicit Enhance tap, even after a manual edit. */
    fun enhance() {
        val raw = prompt.value.trim()
        if (raw.isEmpty()) return
        enhancedPrompt.value = buildEnhancedPrompt(raw, style.value)
        enhancedEdited.value = false
    }

    /** Picks a style. Re-derives the enhancement unless the user has
     *  hand-edited the enhanced prompt (their edit wins until Enhance). */
    fun selectStyle(s: ArtistStyle) {
        style.value = s
        if (!enhancedEdited.value && prompt.value.isNotBlank()) {
            enhancedPrompt.value = buildEnhancedPrompt(prompt.value.trim(), s)
        }
    }

    fun generate() {
        val raw = prompt.value.trim()
        if (raw.isEmpty() || busy.value) return
        viewModelScope.launch {
            busy.value = true; error.value = null; status.value = null
            try {
                // Generation always uses an enhanced prompt: the visible
                // edited one if present, otherwise auto-enhance now.
                val fullPrompt = if (enhancedPrompt.value.isNotBlank()) enhancedPrompt.value.trim()
                    else buildEnhancedPrompt(raw, style.value)
                val url = ImageGenerationService.generateImageUrl(fullPrompt, container.store.imageModel, container.store.apiKey(Provider.FUSION).orEmpty())
                val img = GeneratedImage(url, fullPrompt, style.value.label)
                result.value = img
                recent.value = (listOf(img) + recent.value).take(12)
                status.value = "Your realistic image is ready."
            } catch (e: AiException) {
                error.value = e.userMessage
            } catch (e: Exception) {
                error.value = "Image could not be made. Please try again."
            } finally {
                busy.value = false
            }
        }
    }

    /** "Generate again" — same as A3 Variations: a fresh call (new seed on
     *  the Pollinations fallback, fresh render on FtFusion). */
    fun generateAgain() {
        generate()
    }

    /** Voice prompt: fills the plain prompt field from speech (same
     *  v8.0 SpeechInput path as A3). */
    fun startVoicePrompt() {
        viewModelScope.launch {
            listening.value = true
            container.speech.start(
                container.store.language,
                { partial -> prompt.value = partial },
                { final -> prompt.value = final; listening.value = false },
                { err -> error.value = err; listening.value = false },
            )
        }
    }

    fun stopVoicePrompt() {
        container.speech.stop()
        listening.value = false
    }

    fun selectRecent(img: GeneratedImage) {
        result.value = img
        // Restore the stored (enhanced) prompt as the editable enhanced
        // prompt. The plain prompt is not stored separately, so the
        // enhanced text stands on its own here.
        enhancedPrompt.value = img.prompt
        enhancedEdited.value = true
        style.value = ArtistStyle.values().firstOrNull { it.label == img.style }
            ?: ArtistStyle.PHOTOREALISTIC
    }

    /** Downloads the current image into the phone's Downloads folder
     *  (mirrors A3 — same device action, same folder). */
    fun download() {
        val img = result.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val bmp = loadBitmap(img.url) ?: throw IllegalStateException("Could not load image")
                val name = "badshah-artist-${System.currentTimeMillis()}.jpg"
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/BADSHAH AI")
                }
                val uri = getApplication<Application>().contentResolver
                    .insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Could not save image")
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
                }
                withContext(Dispatchers.Main) { status.value = "Saved to Pictures / BADSHAH AI: $name" }
            }.onFailure { e ->
                withContext(Dispatchers.Main) { error.value = "Download failed: ${e.message?.take(80) ?: "unknown"}" }
            }
        }
    }

    /** Shares the image URL with any app (real ACTION_SEND, mirrors A3). */
    fun share() {
        val img = result.value ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Image made with BADSHAH AI Artist — \"${img.prompt}\": ${img.url}")
        }
        getApplication<Application>().startActivity(
            Intent.createChooser(intent, "Share image").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Sets the image as the phone wallpaper (real WallpaperManager,
     *  mirrors A3). "Use as chat background" is NOT offered — it does not
     *  exist in A3 and no new background feature was built for Artist. */
    fun setWallpaper() {
        val img = result.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val bmp = loadBitmap(img.url) ?: throw IllegalStateException("Could not load image")
                WallpaperManager.getInstance(getApplication()).setBitmap(bmp)
                withContext(Dispatchers.Main) { status.value = "Wallpaper set." }
            }.onFailure { e ->
                withContext(Dispatchers.Main) { error.value = "Wallpaper failed: ${e.message?.take(80) ?: "unknown"}" }
            }
        }
    }

    private fun loadBitmap(url: String): Bitmap? {
        return runCatching {
            val req = Request.Builder().url(url).build()
            http.newCall(req).execute().use { r -> r.body?.byteStream()?.let { BitmapFactory.decodeStream(it) } }
        }.getOrNull()
    }

    fun dismissError() { error.value = null }
    fun dismissStatus() { status.value = null }

    override fun onCleared() {
        container.speech.stop()
        super.onCleared()
    }
}
