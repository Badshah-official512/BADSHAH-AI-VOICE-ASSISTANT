package dev.pages.badshah222ai.features.browser

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pages.badshah222ai.BadshahApp
import dev.pages.badshah222ai.core.AutomationEngine
import dev.pages.badshah222ai.core.AutomationRegistry
import dev.pages.badshah222ai.core.AutomationRequest
import dev.pages.badshah222ai.core.BadshahAccessibilityService
import dev.pages.badshah222ai.domain.AiException
import dev.pages.badshah222ai.domain.ChatMessage
import dev.pages.badshah222ai.domain.PhoneAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * BADSHAH AI v9.0.1 — Browser ViewModel (AUTOMATION-SYSTEM-DESIGN.md §10.2).
 *
 * A native manager that browses through the user's own Chrome via the
 * AutomationEngine — NO WebView. History/bookmarks live on-device only
 * (SharedPreferences "browser_history"), never synced, never uploaded.
 * A history entry is a URL + title + time — no page content is stored.
 */
data class BrowserEntry(val url: String, val title: String, val at: Long)

class BrowserViewModelV9(app: Application) : AndroidViewModel(app) {
    private val container = (app as BadshahApp).container
    private val phone = container.phone

    val query = MutableStateFlow("")
    val currentSite = MutableStateFlow<String?>(null)
    val recent = MutableStateFlow<List<BrowserEntry>>(emptyList())
    val bookmarks = MutableStateFlow<List<BrowserEntry>>(emptyList())
    val summary = MutableStateFlow<String?>(null)
    val pageText = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)

    val chromeInstalled: Boolean
        get() = getApplication<Application>().packageManager
            .getLaunchIntentForPackage("com.android.chrome") != null

    val a11yOn: Boolean
        get() = BadshahAccessibilityService.isEnabled(getApplication()) ||
            BadshahAccessibilityService.instance != null

    private val prefs get() = getApplication<Application>()
        .getSharedPreferences("browser_history", Context.MODE_PRIVATE)

    init {
        loadStores()
    }

    private fun loadStores() {
        recent.value = readEntries("history")
        bookmarks.value = readEntries("bookmarks")
    }

    private fun readEntries(key: String): List<BrowserEntry> {
        return try {
            val arr = JSONArray(prefs.getString(key, "[]") ?: "[]")
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                BrowserEntry(o.optString("url", ""), o.optString("title", ""), o.optLong("at", 0))
            }.filter { it.url.isNotBlank() }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun writeEntries(key: String, entries: List<BrowserEntry>) {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(JSONObject().put("url", e.url).put("title", e.title).put("at", e.at))
        }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    private fun addToHistory(url: String) {
        val entry = BrowserEntry(url, url.removePrefix("https://").removePrefix("http://").removePrefix("www."), System.currentTimeMillis())
        val updated = (listOf(entry) + recent.value.filter { it.url != url }).take(20)
        recent.value = updated
        writeEntries("history", updated)
    }

    fun dismissError() {
        error.value = null
    }

    fun dismissSummary() {
        summary.value = null
        pageText.value = null
    }

    /** Go: a domain/URL opens the site, anything else searches the web — both in Chrome (§10.5). */
    fun go() {
        val input = query.value.trim()
        if (input.isBlank()) return
        val isSite = !input.contains(" ") && (input.contains(".") || input.startsWith("http"))
        openInChrome(input, if (isSite) "open_site" else "search_web")
    }

    fun openSite(url: String) {
        openInChrome(url, "open_site")
    }

    fun openQuickSite(url: String) {
        query.value = url
        openInChrome(url, "open_site")
    }

    fun searchWeb(q: String) {
        query.value = q
        openInChrome(q, "search_web")
    }

    private fun openInChrome(input: String, action: String) {
        if (busy.value) return
        if (!chromeInstalled) {
            error.value = "Chrome is not installed on this phone."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            busy.value = true
            error.value = null
            val result = AutomationEngine(getApplication(), null, phone).run(
                AutomationRequest(appId = "chrome", actionId = action, query = input, source = "browser"),
            )
            busy.value = false
            if (result.ok) {
                val url = AutomationRegistry.toChromeUrl(input)
                currentSite.value = url
                addToHistory(url)
            } else {
                error.value = result.message
            }
        }
    }

    /** Reload the current site in Chrome (re-run open_site with the same URL). */
    fun reload() {
        val url = currentSite.value ?: return
        openInChrome(url, "open_site")
    }

    /**
     * Back in Chrome (the engine's Back step = goBack()). F2: Chrome is
     * brought to the foreground FIRST (via the existing OpenChrome
     * path), then Back is pressed — acting on the accessibility
     * service while another app is foreground would press Back in the
     * wrong window.
     */
    fun backInChrome() {
        viewModelScope.launch(Dispatchers.IO) {
            phone.execute(PhoneAction.OpenChrome)
            try { Thread.sleep(800) } catch (e: Exception) { }
            BadshahAccessibilityService.instance?.goBack()
        }
    }

    /**
     * "Read & explain this page": read the current Chrome page via
     * read_page, then summarise it with the existing AI chat path
     * (the v8 BrowserViewModel.summarize pattern).
     */
    fun readAndExplain() {
        if (busy.value) return
        viewModelScope.launch(Dispatchers.IO) {
            busy.value = true
            error.value = null
            summary.value = null
            pageText.value = null
            val read = AutomationEngine(getApplication(), null, phone).run(
                AutomationRequest(appId = "chrome", actionId = "read_page", source = "browser"),
            )
            if (!read.ok) {
                busy.value = false
                error.value = read.message
                return@launch
            }
            pageText.value = read.message
            try {
                val reply = container.ai.chat(
                    listOf(
                        ChatMessage(
                            "user",
                            "Explain this web page in simple English, in a few short lines. " +
                                "Say what the page is about and the key points only:\n${read.message.take(1500)}",
                        ),
                    ),
                )
                summary.value = reply.text
            } catch (e: AiException) {
                error.value = e.userMessage
            } catch (e: Exception) {
                error.value = "The page was read, but the explanation failed. Please try again."
            } finally {
                busy.value = false
            }
        }
    }

    fun bookmarkCurrent() {
        val url = currentSite.value ?: return
        if (bookmarks.value.any { it.url == url }) return
        val entry = BrowserEntry(url, url.removePrefix("https://").removePrefix("http://").removePrefix("www."), System.currentTimeMillis())
        val updated = (listOf(entry) + bookmarks.value).take(50)
        bookmarks.value = updated
        writeEntries("bookmarks", updated)
    }

    fun bookmarkRecent(entry: BrowserEntry) {
        if (bookmarks.value.any { it.url == entry.url }) return
        val updated = (listOf(entry) + bookmarks.value).take(50)
        bookmarks.value = updated
        writeEntries("bookmarks", updated)
    }

    fun deleteBookmark(entry: BrowserEntry) {
        val updated = bookmarks.value.filter { it.url != entry.url }
        bookmarks.value = updated
        writeEntries("bookmarks", updated)
    }

    fun openRecent(entry: BrowserEntry) {
        query.value = entry.url
        openInChrome(entry.url, "open_site")
    }
}
