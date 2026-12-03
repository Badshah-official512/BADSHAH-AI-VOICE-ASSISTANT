package dev.pages.badshah222ai.features.memory

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import dev.pages.badshah222ai.BadshahApp
import dev.pages.badshah222ai.core.EnginePrefs
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * A9 — Memory ViewModel. APK-DESIGN §3 A9 + §5.3.
 *
 * INTEGRATION (Team A): Team C's [MemoryStore] is now the primary source
 * for facts, pending facts and visual notes (encrypted on-device store +
 * buildRecallBlock + Supabase sync to public.memories via MemorySync).
 * [LocalMemoryRepository] is kept ONLY for the legacy local kinds
 * (Person / Promise / Mood + manually added low-confidence facts, which
 * the store has no manual-pending API for) — those items never sync.
 *
 * Mapping (id → store key is kept in [storeFactKeys]/[storeVisualTexts]
 * so approve/reject/delete route to the right store call):
 * - store fact → Fact item, approved = confidence == "high",
 *   superseded carried from the store (old facts are KEPT, not deleted).
 * - store pending fact → Fact item, approved = false (the approval queue).
 * - store visual note → Photo item, title "Seen", TEXT only — frames
 *   never leave the phone, never sync as images (visual notes sync as
 *   kind='visual' text rows when the sync switch is on).
 * - visual notes have no timestamp in the store's public API, so the
 *   screen shows order-preserving relative times (newest "Just now",
 *   then 1 min apart) — a display approximation, not a stored date.
 *
 * Sync switch: [setSyncWanted] dual-writes EnginePrefs.memorySync (the
 * switch MemoryStore actually reads) and the local v9_memory pref.
 * Forget-everything lives in A19 (DataControlsScreenV9) and calls
 * MemoryStore.forgetEverything() — on-device wipe + remote delete.
 */
enum class MemoryKind { Person, Promise, Photo, Mood, Fact }

data class MemoryItem(
    val id: Long,
    val kind: MemoryKind,
    val title: String,
    val detail: String,
    val atMs: Long,
    val approved: Boolean = true, // false = waiting in the pending queue
    val superseded: Boolean = false, // old fact replaced by a newer one (kept, not deleted)
)

interface MemoryRepository {
    fun load(context: Context): List<MemoryItem>
    fun save(context: Context, items: List<MemoryItem>)
}

/** Local on-device implementation (SharedPreferences JSON) — legacy kinds only. */
class LocalMemoryRepository : MemoryRepository {
    override fun load(context: Context): List<MemoryItem> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                MemoryItem(
                    id = o.optLong("id"),
                    kind = runCatching { MemoryKind.valueOf(o.optString("kind")) }.getOrDefault(MemoryKind.Fact),
                    title = o.optString("title"),
                    detail = o.optString("detail"),
                    atMs = o.optLong("atMs"),
                    approved = o.optBoolean("approved", true),
                    superseded = o.optBoolean("superseded", false),
                )
            }
        }.getOrDefault(emptyList())
    }

    override fun save(context: Context, items: List<MemoryItem>) {
        val arr = JSONArray()
        items.forEach { m ->
            arr.put(
                JSONObject()
                    .put("id", m.id).put("kind", m.kind.name).put("title", m.title)
                    .put("detail", m.detail).put("atMs", m.atMs)
                    .put("approved", m.approved).put("superseded", m.superseded),
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    companion object {
        const val PREFS = "v9_memory"
        const val KEY = "memories_json"
    }
}

class MemoryViewModelV9(app: Application) : AndroidViewModel(app) {
    private val container = (app as BadshahApp).container
    private val store = container.memoryStore
    private val enginePrefs = EnginePrefs(app)
    private val repo: MemoryRepository = LocalMemoryRepository()

    val items = MutableStateFlow<List<MemoryItem>>(emptyList())
    val query = MutableStateFlow("")
    val syncWanted = MutableStateFlow(true)
    val error = MutableStateFlow<String?>(null)

    /** id → store fact key (facts + pending) / id → visual note text. */
    private var storeFactKeys = mapOf<Long, String>()
    private var storeVisualTexts = mapOf<Long, String>()

    init { refresh() }

    private fun ctx(): Context = getApplication()

    fun refresh() {
        val now = System.currentTimeMillis()
        val factKeys = mutableMapOf<Long, String>()
        val visualTexts = mutableMapOf<Long, String>()
        val merged = ArrayList<MemoryItem>()
        // Legacy local items (Person / Promise / Mood / local Fact / local Photo).
        merged += repo.load(ctx())
        // Store facts (high confidence) + pending facts (low confidence queue).
        for (fact in store.facts()) {
            val id = ("fact:${fact.key}").hashCode().toLong()
            factKeys[id] = fact.key
            merged += MemoryItem(
                id, MemoryKind.Fact, fact.key, fact.value,
                if (fact.updatedAt > 0) fact.updatedAt else now,
                approved = fact.confidence == "high", superseded = fact.superseded,
            )
        }
        for (fact in store.pendingFacts()) {
            val id = ("fact:${fact.key}").hashCode().toLong()
            factKeys[id] = fact.key
            merged += MemoryItem(
                id, MemoryKind.Fact, fact.key, fact.value,
                if (fact.updatedAt > 0) fact.updatedAt else now, approved = false,
            )
        }
        // Store visual notes (newest first). No timestamp in the public API:
        // order-preserving relative times (see the file header).
        store.visualNotes().forEachIndexed { index, text ->
            val id = ("visual:$text").hashCode().toLong()
            visualTexts[id] = text
            merged += MemoryItem(id, MemoryKind.Photo, "Seen", text, now - index * 60_000L)
        }
        storeFactKeys = factKeys
        storeVisualTexts = visualTexts
        items.value = merged.sortedByDescending { it.atMs }
        syncWanted.value = enginePrefs.memorySync
    }

    private fun persistLocal(list: List<MemoryItem>) {
        repo.save(ctx(), list)
        refresh()
    }

    /** Visual notes cap 20 on-device (APK-DESIGN §5.3) — enforced inside MemoryStore. */
    fun addVisualNote(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        store.addVisualNote(clean)
        refresh()
    }

    fun addMemory(kind: MemoryKind, title: String, detail: String, lowConfidence: Boolean = false) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        if (kind == MemoryKind.Fact && !lowConfidence) {
            // The store parses "X is Y" / "X: Y" into key/value itself.
            store.saveManualFact(if (detail.isBlank()) clean else "$clean: ${detail.trim()}")
            refresh()
            return
        }
        // Low-confidence facts have no manual-pending API in the store, so
        // they wait in the LOCAL pending queue (never auto-synced).
        var list = items.value.toMutableList()
        if (kind == MemoryKind.Fact) {
            list = list.map { if (it.kind == MemoryKind.Fact && it.title.equals(clean, ignoreCase = true)) it.copy(superseded = true) else it }.toMutableList()
        }
        list.add(MemoryItem(System.currentTimeMillis(), kind, clean, detail.trim(), System.currentTimeMillis(), approved = !lowConfidence))
        persistLocal(list.filter { it.id !in storeFactKeys && it.id !in storeVisualTexts })
    }

    fun approve(id: Long) {
        val key = storeFactKeys[id]
        if (key != null) {
            store.approvePending(key)
            refresh()
            return
        }
        persistLocal(items.value.filter { it.id !in storeFactKeys && it.id !in storeVisualTexts }
            .map { if (it.id == id) it.copy(approved = true) else it })
    }

    fun reject(id: Long) {
        // Rejecting a pending fact drops it from the store (same as delete).
        delete(id)
    }

    fun delete(id: Long) {
        val key = storeFactKeys[id]
        if (key != null) {
            store.deleteFact(key)
            refresh()
            return
        }
        val text = storeVisualTexts[id]
        if (text != null) {
            store.deleteVisualNote(text)
            refresh()
            return
        }
        persistLocal(items.value.filter { it.id != id && it.id !in storeFactKeys && it.id !in storeVisualTexts })
    }

    fun setSyncWanted(wanted: Boolean) {
        syncWanted.value = wanted
        // Dual-write: MemoryStore reads EnginePrefs; the local pref keeps
        // the pre-integration value for anything still reading it.
        enginePrefs.memorySync = wanted
        ctx().getSharedPreferences("v9_memory", Context.MODE_PRIVATE).edit().putBoolean("sync_wanted", wanted).apply()
    }

    fun visualNotes(): List<MemoryItem> = items.value.filter { it.kind == MemoryKind.Photo }
    fun pending(): List<MemoryItem> = items.value.filter { !it.approved }
    fun approved(): List<MemoryItem> = items.value.filter { it.approved }

    fun dismissError() { error.value = null }
}
