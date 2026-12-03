package dev.pages.badshah222ai.data.local

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Status of one queued outbound message. QUEUED = waiting, SENDING = a flush is trying it now, FAILED = the last send attempt failed (kept, so the user can retry or delete it). */
enum class QueuedStatus { QUEUED, SENDING, FAILED }

data class QueuedMessage(
    val id: String,
    val text: String,
    val createdAtMs: Long,
    val status: QueuedStatus,
    val error: String? = null,
)

/**
 * A22 outbox — the REAL queued-message store (Feature Gaps pass, 2026-12-03).
 *
 * Before this, StorageOfflineScreenV9 showed a hard-coded 0 ("there is NO
 * outbox in the v8.0 code — never faked"). Now outbound chat messages sent
 * while Offline mode is ON are persisted here (one JSON file,
 * `outbox.json` in the app's private files dir, max 100 items, oldest
 * dropped first) and listed on A22 with their real status. Nothing is
 * invented: an empty list means nothing is queued.
 *
 * Sending itself lives in HomeViewModel.flushOutbox(), which replays each
 * queued message through the normal send path (same AI reply, same cloud
 * sync) and removes it on success. This store only persists + lists.
 */
class OutboxStore(private val context: Context) {
    private fun file(): File = File(context.filesDir, "outbox.json")

    companion object {
        const val MAX_ITEMS = 100
    }

    @Synchronized
    fun list(): List<QueuedMessage> = runCatching {
        val f = file()
        if (!f.exists()) return emptyList()
        val a = JSONArray(f.readText())
        (0 until a.length()).mapNotNull { i ->
            runCatching {
                val o = a.getJSONObject(i)
                QueuedMessage(
                    id = o.getString("id"),
                    text = o.getString("text"),
                    createdAtMs = o.getLong("createdAtMs"),
                    status = QueuedStatus.valueOf(o.optString("status", "QUEUED")),
                    error = o.optString("error").takeIf { it.isNotBlank() },
                )
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    /** Persist one outbound message. Returns the stored item. Oldest items are dropped past [MAX_ITEMS]. */
    @Synchronized
    fun enqueue(text: String): QueuedMessage {
        val item = QueuedMessage(
            id = "q_${System.currentTimeMillis()}_${(0..9999).random()}",
            text = text,
            createdAtMs = System.currentTimeMillis(),
            status = QueuedStatus.QUEUED,
        )
        val kept = (list() + item).takeLast(MAX_ITEMS)
        persist(kept)
        return item
    }

    @Synchronized
    fun remove(id: String) {
        persist(list().filter { it.id != id })
    }

    @Synchronized
    fun updateStatus(id: String, status: QueuedStatus, error: String? = null) {
        persist(list().map { if (it.id == id) it.copy(status = status, error = error) else it })
    }

    @Synchronized
    fun clear() {
        persist(emptyList())
    }

    private fun persist(items: List<QueuedMessage>) {
        runCatching {
            val a = JSONArray()
            items.forEach {
                a.put(
                    JSONObject()
                        .put("id", it.id)
                        .put("text", it.text)
                        .put("createdAtMs", it.createdAtMs)
                        .put("status", it.status.name)
                        .put("error", it.error ?: ""),
                )
            }
            file().writeText(a.toString())
        }
    }
}
