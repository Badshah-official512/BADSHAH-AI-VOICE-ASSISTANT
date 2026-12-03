package dev.pages.badshah222ai.features.website

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pages.badshah222ai.BadshahApp
import dev.pages.badshah222ai.domain.AiException
import dev.pages.badshah222ai.domain.ChatMessage
import dev.pages.badshah222ai.features.chat.extractCodeFiles
import dev.pages.badshah222ai.features.chat.saveCodeZip
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * A6 — Website Builder ViewModel. APK-DESIGN §3 A6.
 * Prompt -> the chat brain writes a full website (HTML/CSS/JS files, via
 * the v8.0 code-file extraction + ZIP download). The preview card shows the
 * generated files and a text preview of the first file — v9.0 is fully
 * native (no WebView), so a live rendered preview is not possible here.
 *
 * No Pages-publish API exists (Fix pass, 2026-12-03): the "Download ZIP"
 * button downloads the complete site as a ZIP in Downloads, and the status
 * says exactly that. Never claim a site is live until a publish call
 * returns a real URL — no such call exists in this build.
 */
data class BuiltSite(
    val name: String,
    val prompt: String,
    val template: String,
    val files: List<Pair<String, String>>,
    val atMs: Long = System.currentTimeMillis(),
)

class WebsiteBuilderViewModelV9(app: Application) : AndroidViewModel(app) {
    private val container = (app as BadshahApp).container

    val prompt = MutableStateFlow("")
    val template = MutableStateFlow("Shop")
    val busy = MutableStateFlow(false)
    val result = MutableStateFlow<BuiltSite?>(null)
    val mySites = MutableStateFlow<List<BuiltSite>>(emptyList())
    val error = MutableStateFlow<String?>(null)
    val status = MutableStateFlow<String?>(null)
    val previewFull = MutableStateFlow(false)

    val templates = listOf("Shop", "Portfolio", "Business", "Blog", "Landing Page")

    fun build() {
        val raw = prompt.value.trim()
        if (raw.isEmpty() || busy.value) return
        viewModelScope.launch {
            busy.value = true; error.value = null; status.value = null
            try {
                val instruction = "Build a complete, single-purpose website for this request: \"$raw\". " +
                    "Template style: ${template.value}. Reply with ONLY fenced code blocks, one per file, " +
                    "starting with index.html, then style.css, then script.js if needed. " +
                    "Name each file in the fence label (```html index.html). Make it complete and ready to open: " +
                    "real sections, real text, responsive, dark premium design with red and gold accents."
                val reply = container.ai.chat(
                    listOf(ChatMessage("user", instruction)),
                    "Speak warmly and heartily, like a close friend who is genuinely glad to talk.",
                )
                val files = extractCodeFiles(reply.text)
                if (files.isEmpty()) {
                    error.value = "The website came back without code files. Please try a clearer prompt."
                    return@launch
                }
                val site = BuiltSite(
                    name = siteName(raw),
                    prompt = raw,
                    template = template.value,
                    files = files,
                )
                result.value = site
                mySites.value = (listOf(site) + mySites.value).take(10)
                status.value = "Website built — ${files.size} files ready."
            } catch (e: AiException) {
                error.value = e.userMessage
            } catch (e: Exception) {
                error.value = "Website could not be built. Please try again."
            } finally {
                busy.value = false
            }
        }
    }

    private fun siteName(raw: String): String {
        val clean = raw.replace(Regex("[^A-Za-z0-9 ]"), "").trim()
        val words = clean.split(" ").filter { it.isNotBlank() }.take(3)
        return if (words.isEmpty()) "My Website" else words.joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
    }

    fun selectSite(site: BuiltSite) {
        result.value = site
        prompt.value = site.prompt
        template.value = site.template
    }

    /** Downloads the site as a ZIP in Downloads (v8.0 saveCodeZip, proven). */
    fun downloadZip() {
        val site = result.value ?: return
        status.value = saveCodeZip(getApplication(), site.files)
    }

    /**
     * Downloads the site as a ZIP in Downloads (v8.0 saveCodeZip, proven).
     * Called "publish" in the screen's history — the button is now honestly
     * labelled "Download ZIP" (Fix pass, 2026-12-03): there is no Pages
     * publish API, so this does NOT publish anything live.
     */
    fun publish() {
        val site = result.value ?: return
        downloadZip()
        status.value = "ZIP downloaded to Downloads — the complete site (${site.files.size} files). " +
            "Upload it to Cloudflare Pages (or any host) to publish it live; one-tap publishing is not available in this build."
    }

    fun dismissError() { error.value = null }
}
