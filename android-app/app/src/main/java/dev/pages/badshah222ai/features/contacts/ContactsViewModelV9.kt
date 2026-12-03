package dev.pages.badshah222ai.features.contacts

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * A10 — Contacts & People ViewModel. APK-DESIGN §3 A10 + §7.6.
 *
 * PRIVACY (binding): contacts NEVER leave the phone. This file makes no
 * network call at all — it reads the on-device contacts provider and keeps
 * per-person notes/promises in on-device SharedPreferences only.
 * Near-miss ("Did you mean…?"): when a search has no exact match, the
 * closest name by prefix/edit distance is offered — computed on-device.
 */
data class V9Person(
    val id: String,
    val name: String,
    val number: String?,
    val photoUri: String? = null,
)

data class PersonNotes(val notes: String = "", val promises: String = "")

class ContactsViewModelV9(app: Application) : AndroidViewModel(app) {
    val contacts = MutableStateFlow<List<V9Person>>(emptyList())
    val query = MutableStateFlow("")
    val opened = MutableStateFlow<V9Person?>(null)
    val loading = MutableStateFlow(false)
    val permissionNeeded = MutableStateFlow(false)

    fun load() {
        viewModelScope.launch(Dispatchers.IO) {
            loading.value = true
            val list = runCatching { readContacts() }.getOrDefault(emptyList())
            withContext(Dispatchers.Main) {
                contacts.value = list
                loading.value = false
            }
        }
    }

    private fun readContacts(): List<V9Person> {
        val ctx = getApplication<Application>()
        val out = ArrayList<V9Person>()
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.PHOTO_URI,
        )
        ctx.contentResolver.query(
            uri, projection, null, null,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC",
        )?.use { c ->
            val idIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
            val nameIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            val photoIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.PHOTO_URI)
            val seen = HashSet<String>()
            while (c.moveToNext()) {
                val id = c.getString(idIdx) ?: continue
                if (!seen.add(id)) continue // one row per person (first number)
                val name = c.getString(nameIdx) ?: continue
                out.add(V9Person(id, name, c.getString(numIdx), c.getString(photoIdx)))
            }
        }
        return out
    }

    fun filtered(): List<V9Person> {
        val q = query.value.trim()
        if (q.isBlank()) return contacts.value
        return contacts.value.filter { it.name.contains(q, ignoreCase = true) || (it.number?.contains(q) == true) }
    }

    /** Closest match when there is no exact hit (prefix first, then edit distance). */
    fun nearMiss(): V9Person? {
        val q = query.value.trim()
        if (q.length < 2) return null
        if (filtered().isNotEmpty()) return null
        val lower = q.lowercase()
        val prefix = contacts.value.firstOrNull { it.name.lowercase().startsWith(lower) }
        if (prefix != null) return prefix
        return contacts.value.minByOrNull { editDistance(it.name.lowercase(), lower) }
            ?.takeIf { editDistance(it.name.lowercase(), lower) <= 3 }
    }

    private fun editDistance(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            d[i][j] = minOf(
                d[i - 1][j] + 1, d[i][j - 1] + 1,
                d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1,
            )
        }
        return d[a.length][b.length]
    }

    fun open(person: V9Person) { opened.value = person }
    fun close() { opened.value = null }

    fun notesFor(person: V9Person): PersonNotes {
        val raw = getApplication<Application>()
            .getSharedPreferences("v9_person_notes", Context.MODE_PRIVATE)
            .getString("person_${person.id}", null) ?: return PersonNotes()
        return runCatching {
            val o = JSONObject(raw)
            PersonNotes(o.optString("notes"), o.optString("promises"))
        }.getOrDefault(PersonNotes())
    }

    fun saveNotes(person: V9Person, notes: PersonNotes) {
        val json = JSONObject().put("notes", notes.notes).put("promises", notes.promises).toString()
        getApplication<Application>()
            .getSharedPreferences("v9_person_notes", Context.MODE_PRIVATE)
            .edit().putString("person_${person.id}", json).apply()
    }

    /** Opens the dialer with the number filled in — the user presses call. */
    fun dial(person: V9Person) {
        val number = person.number ?: return
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(number)}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        getApplication<Application>().startActivity(intent)
    }

    /** Opens the SMS composer with the number filled in — the user presses send. */
    fun message(person: V9Person) {
        val number = person.number ?: return
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(number)}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        getApplication<Application>().startActivity(intent)
    }
}
