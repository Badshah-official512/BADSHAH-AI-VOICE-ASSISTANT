package dev.pages.badshah222ai.features.history

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * A8 — Call History ViewModel + on-device call log. APK-DESIGN §3 A8 + §5.3.
 *
 * The log lives ONLY on this phone (SharedPreferences, never synced):
 * A2 writes one record when a voice call ends (duration, summary snippet,
 * full transcript). No record is ever invented — before the first v9.0
 * call ends, the list is honestly empty. Notes are stored per call, also
 * on-device only. Structured conversation summaries (what was talked about,
 * what was promised, mood) come from the stored transcript.
 */
data class CallRecord(
    val id: Long,
    val startedAtMs: Long,
    val durationSeconds: Long,
    val summary: String,
    val transcript: String,
    val note: String = "",
)

object CallLogStore {
    private const val PREFS = "v9_call_log"
    private const val KEY = "calls_json"
    private const val MAX_RECORDS = 100

    fun record(context: Context, durationSeconds: Long, summary: String, transcript: String) {
        val list = load(context).toMutableList()
        list.add(
            0, CallRecord(
                id = System.currentTimeMillis(),
                startedAtMs = System.currentTimeMillis() - durationSeconds * 1000,
                durationSeconds = durationSeconds,
                summary = summary.ifBlank { "Voice call" },
                transcript = transcript,
            ),
        )
        save(context, list.take(MAX_RECORDS))
    }

    fun load(context: Context): List<CallRecord> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                CallRecord(
                    id = o.optLong("id"),
                    startedAtMs = o.optLong("startedAtMs"),
                    durationSeconds = o.optLong("durationSeconds"),
                    summary = o.optString("summary"),
                    transcript = o.optString("transcript"),
                    note = o.optString("note"),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun saveNote(context: Context, id: Long, note: String) {
        save(context, load(context).map { if (it.id == id) it.copy(note = note) else it })
    }

    fun delete(context: Context, id: Long) {
        save(context, load(context).filter { it.id != id })
    }

    private fun save(context: Context, list: List<CallRecord>) {
        val arr = JSONArray()
        list.forEach { r ->
            arr.put(
                JSONObject()
                    .put("id", r.id).put("startedAtMs", r.startedAtMs)
                    .put("durationSeconds", r.durationSeconds).put("summary", r.summary)
                    .put("transcript", r.transcript).put("note", r.note),
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }
}

class CallHistoryViewModelV9(app: Application) : AndroidViewModel(app) {
    val calls = MutableStateFlow<List<CallRecord>>(emptyList())
    val opened = MutableStateFlow<CallRecord?>(null)
    val error = MutableStateFlow<String?>(null)

    init { refresh() }

    fun refresh() {
        calls.value = CallLogStore.load(getApplication())
    }

    fun open(call: CallRecord) { opened.value = call }
    fun close() { opened.value = null }

    fun saveNote(call: CallRecord, note: String) = viewModelScope.launch {
        CallLogStore.saveNote(getApplication(), call.id, note)
        opened.value = call.copy(note = note)
        refresh()
    }

    fun delete(call: CallRecord) = viewModelScope.launch {
        CallLogStore.delete(getApplication(), call.id)
        opened.value = null
        refresh()
    }
}
