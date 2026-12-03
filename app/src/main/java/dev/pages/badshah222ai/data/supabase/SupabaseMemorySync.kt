package dev.pages.badshah222ai.data.supabase

import dev.pages.badshah222ai.core.MemorySync
import org.json.JSONObject

/**
 * v9.0 Integration (Team A) — the [MemorySync] implementation Team C's
 * MemoryStore was waiting for.
 *
 * Writes text memory rows ONLY (conversation / summary / fact / visual
 * text + facts JSON) to the signed-in user's OWN rows in `public.memories`
 * (`app='badshah'`, owner-only RLS). Contacts, screen text, camera frames,
 * voice-prints, face-prints, screen recordings and the Gemini key NEVER
 * pass through here (APK-DESIGN §7.6). No migration was needed: migration
 * 022 already extended `public.memories` (`kind` / `source` have no CHECK,
 * visual partial index exists) — see APK-DESIGN §9. Do NOT write a 034.
 *
 * The SupabaseApi methods used here ([SupabaseApi.syncMemory] /
 * [SupabaseApi.deleteMemories]) return false / swallow errors instead of
 * throwing, so a failed sync never crashes a call or a chat — the note
 * stays on-device in `visual_pending` and is retried later.
 */
class SupabaseMemorySync(private val api: SupabaseApi) : MemorySync {
    override suspend fun syncMemory(
        uid: String,
        kind: String,
        title: String,
        content: String,
        factsJson: JSONObject?,
        source: String,
        app: String,
    ): Boolean = api.syncMemory(uid, kind, title, content, factsJson, source, app)

    override suspend fun deleteMemories(uid: String) {
        api.deleteMemories(uid)
    }

    override suspend fun deleteOldMemories(uid: String, beforeIso: String) {
        api.deleteOldMemories(uid, beforeIso)
    }
}
