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
 * A3 — Image Generation ViewModel. APK-DESIGN §3 A3.
 * Generation uses the SAME proven chain as the v8.0 chat image flow
 * (HomeViewModel.generateImage): FtFusion fusion-uni / fusion-astra, then
 * the free Pollinations image URL as the always-answers fallback.
 * Style chips append a style hint to the prompt. Download / Share /
 * Variations / Wallpaper are all real device actions.
 */
data class GeneratedImage(val url: String, val prompt: String, val style: String, val atMs: Long = System.currentTimeMillis())

class ImageGenViewModelV9(app: Application) : AndroidViewModel(app) {
    private val container = (app as BadshahApp).container

    val prompt = MutableStateFlow("")
    val style = MutableStateFlow("Poster")
    val busy = MutableStateFlow(false)
    val result = MutableStateFlow<GeneratedImage?>(null)
    val recent = MutableStateFlow<List<GeneratedImage>>(emptyList())
    val error = MutableStateFlow<String?>(null)
    val status = MutableStateFlow<String?>(null)
    val listening = MutableStateFlow(false)

    val styles = listOf("Poster", "Thumbnail", "Logo", "Photo")

    fun generate() {
        val raw = prompt.value.trim()
        if (raw.isEmpty() || busy.value) return
        viewModelScope.launch {
            busy.value = true; error.value = null; status.value = null
            try {
                val fullPrompt = "$raw, ${style.value.lowercase()} style, high quality, detailed"
                val url = generateImageUrl(fullPrompt)
                val img = GeneratedImage(url, raw, style.value)
                result.value = img
                recent.value = (listOf(img) + recent.value).take(12)
                status.value = "Image is ready."
            } catch (e: AiException) {
                error.value = e.userMessage
            } catch (e: Exception) {
                error.value = "Image could not be made. Please try again."
            } finally {
                busy.value = false
            }
        }
    }

    /**
     * Same chain as HomeViewModel.generateImage (v8.0, proven) — now via
     * the shared ImageGenerationService (Artist build, 2026-12-03), the
     * single image-generation service for A3 and Artist. Behaviour is
     * identical: chosen FtFusion model, then the other fusion model, then
     * the free Pollinations URL as the always-answers fallback.
     */
    private suspend fun generateImageUrl(prompt: String): String {
        return ImageGenerationService.generateImageUrl(prompt, container.store.imageModel, container.store.apiKey(Provider.FUSION).orEmpty())
    }

    /** Voice prompt: fills the prompt field from speech (v8.0 SpeechInput). */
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
        prompt.value = img.prompt
        style.value = img.style
    }

    fun variations() {
        // A new seed makes Pollinations / FtFusion return a fresh image.
        if (prompt.value.isBlank()) return
        prompt.value = prompt.value.trim()
        generate()
    }

    /** Downloads the current image into the phone's Downloads folder. */
    fun download() {
        val img = result.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val bmp = loadBitmap(img.url) ?: throw IllegalStateException("Could not load image")
                val name = "badshah-image-${System.currentTimeMillis()}.jpg"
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

    /** Shares the image URL with any app (real ACTION_SEND). */
    fun share() {
        val img = result.value ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Image made with BADSHAH AI — \"${img.prompt}\": ${img.url}")
        }
        getApplication<Application>().startActivity(
            Intent.createChooser(intent, "Share image").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Sets the image as the phone wallpaper (real WallpaperManager). */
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
