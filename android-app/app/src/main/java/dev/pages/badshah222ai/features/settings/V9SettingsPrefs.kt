package dev.pages.badshah222ai.features.settings

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.AndroidViewModel
import dev.pages.badshah222ai.core.ProactiveEngine
import dev.pages.badshah222ai.data.worker.WorkerApi
import dev.pages.badshah222ai.features.v9.formatAgo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// ---------------------------------------------------------------------------
// BADSHAH AI v9.0 — Settings persistence + engine wiring contracts (Team E).
//
// FINDING (recorded honestly): the v8.0 code on disk has NO working font-size
// setting and NO referral-code source — grep over the whole v8.0 tree finds
// neither "font scale" nor any referral/supabase referral method. The task
// brief's "reuse the v8.0 font-size mechanism" cannot be reused because it
// does not exist in this copy. So v9 introduces its own mechanism here:
// a dedicated "badshah_v9_settings" SharedPreferences file owned by the
// Settings screens. Chat/call screens apply V9Prefs.fontScale (wired in
// the integration pass — Team A, ChatScreenV9 + VoiceCallScreenV9).
//
// All v9-only settings live in this file. SecureStore (keys, voices) is
// READ-ONLY for Team E: we read its public getters, we never modify it.
// ---------------------------------------------------------------------------

class V9Prefs(app: Application) {
    private val prefs: SharedPreferences =
        app.getSharedPreferences("badshah_v9_settings", Context.MODE_PRIVATE)

    // ---- Appearance (A15) ----
    /** Chat/message text scale. Default 1.0. Range 0.85–1.30. NEW in v9. */
    var fontScale: Float
        get() = prefs.getFloat("font_scale", 1.0f)
        set(v) = prefs.edit().putFloat("font_scale", v.coerceIn(0.85f, 1.30f)).apply()
    /** full_poster | solid_dark — full-poster is the v9 default, NO blur. */
    var chatBackground: String
        get() = prefs.getString("chat_background", "full_poster") ?: "full_poster"
        set(v) = prefs.edit().putString("chat_background", v).apply()
    /** glass_sphere | solid_red */
    var orbStyle: String
        get() = prefs.getString("orb_style", "glass_sphere") ?: "glass_sphere"
        set(v) = prefs.edit().putString("orb_style", v).apply()
    /**
     * Dark mode (DESIGN-SYSTEM-V2 §1.2/§8 A15). Default OFF — light
     * neomorphic is the default theme; dark is the toggle option in
     * Appearance (A15) and the pin's top-right toggle. Dark values are
     * DERIVED, not pin-measured (O-1: Boss confirms against one dark mock).
     * [darkModeFlow] lets MainActivity re-theme live when A15 flips it.
     */
    var darkMode: Boolean
        get() = prefs.getBoolean("dark_mode", false)
        set(v) {
            prefs.edit().putBoolean("dark_mode", v).apply()
            _darkModeFlow.value = v
        }
    private val _darkModeFlow = MutableStateFlow(prefs.getBoolean("dark_mode", false))
    val darkModeFlow: StateFlow<Boolean> = _darkModeFlow
    /** light_neomorphic (default) | dark_neomorphic — derived from [darkMode]. */
    val theme: String get() = if (darkMode) "dark_neomorphic" else "light_neomorphic"

    // ---- Language (A16) ----
    /** Interface language tag. Only "en" is real; others are "Coming soon". */
    var interfaceLanguage: String
        get() = prefs.getString("interface_language", "en") ?: "en"
        set(v) = prefs.edit().putString("interface_language", v).apply()
    /** Voice languages the assistant may mix. Default: all three. */
    var voiceLanguages: Set<String>
        get() = prefs.getStringSet("voice_languages", setOf("ur", "ps", "en")) ?: setOf("ur", "ps", "en")
        set(v) = prefs.edit().putStringSet("voice_languages", v).apply()

    // ---- Notifications (A17) ----
    var notifyMorningBriefing: Boolean
        get() = prefs.getBoolean("notify_morning", true)
        set(v) = prefs.edit().putBoolean("notify_morning", v).apply()
    var notifyPromiseReminders: Boolean
        get() = prefs.getBoolean("notify_promises", true)
        set(v) = prefs.edit().putBoolean("notify_promises", v).apply()
    var notifyCallSummaries: Boolean
        get() = prefs.getBoolean("notify_calls", true)
        set(v) = prefs.edit().putBoolean("notify_calls", v).apply()
    var notifyNewFeatures: Boolean
        get() = prefs.getBoolean("notify_features", true)
        set(v) = prefs.edit().putBoolean("notify_features", v).apply()
    var notifyReferralRewards: Boolean
        get() = prefs.getBoolean("notify_referral", true)
        set(v) = prefs.edit().putBoolean("notify_referral", v).apply()
    var quietHoursEnabled: Boolean
        get() = prefs.getBoolean("quiet_hours", false)
        set(v) = prefs.edit().putBoolean("quiet_hours", v).apply()
    /** "22:00" / "07:00" (24h). */
    var quietHoursStart: String
        get() = prefs.getString("quiet_start", "22:00") ?: "22:00"
        set(v) = prefs.edit().putString("quiet_start", v).apply()
    var quietHoursEnd: String
        get() = prefs.getString("quiet_end", "07:00") ?: "07:00"
        set(v) = prefs.edit().putString("quiet_end", v).apply()

    // ---- App Lock & Security (A18) ----
    var appLockEnabled: Boolean
        get() = prefs.getBoolean("app_lock", false)
        set(v) = prefs.edit().putBoolean("app_lock", v).apply()
    /** none | pin | fingerprint — the method chosen; enrolment is wired in
     *  the integration pass (AppLock PIN store + BiometricPrompt, needs
     *  androidx.biometric — added in build.gradle.kts). */
    var lockMethod: String
        get() = prefs.getString("lock_method", "none") ?: "none"
        set(v) = prefs.edit().putString("lock_method", v).apply()
    /** True once a fingerprint has been enrolled through App Lock (A18).
     *  The AppNav lock gate requires this AND lockMethod == "fingerprint". */
    var biometricEnrolled: Boolean
        get() = prefs.getBoolean("biometric_enrolled", false)
        set(v) = prefs.edit().putBoolean("biometric_enrolled", v).apply()

    // ---- Voice & Avatar (A14) ----
    var voicePrintLockEnabled: Boolean
        get() = prefs.getBoolean("voiceprint_lock", false)
        set(v) = prefs.edit().putBoolean("voiceprint_lock", v).apply()
    /** live_start (default, APK-DESIGN §11) | app_enter | both — Boss Q5 pending. */
    var bossRecognition: String
        get() = prefs.getString("boss_recognition", "live_start") ?: "live_start"
        set(v) = prefs.edit().putString("boss_recognition", v).apply()

    // ---- Data Controls (A19) ----
    /** "Sync memories to my account". Default ON when signed in (APK-DESIGN §5.3). */
    var memorySync: Boolean
        get() = prefs.getBoolean("memory_sync", true)
        set(v) = prefs.edit().putBoolean("memory_sync", v).apply()

    // ---- Default Assistant (A21) + Proactive (APK-DESIGN §5.4) ----
    /** Proactive master switch. Default ON (APK-DESIGN §5.4). */
    var proactiveEnabled: Boolean
        get() = prefs.getBoolean("proactive_master", true)
        set(v) = prefs.edit().putBoolean("proactive_master", v).apply()
    var proactiveBattery: Boolean
        get() = prefs.getBoolean("proactive_battery", true)
        set(v) = prefs.edit().putBoolean("proactive_battery", v).apply()
    var proactiveStorage: Boolean
        get() = prefs.getBoolean("proactive_storage", true)
        set(v) = prefs.edit().putBoolean("proactive_storage", v).apply()
    var proactiveReminders: Boolean
        get() = prefs.getBoolean("proactive_reminders", true)
        set(v) = prefs.edit().putBoolean("proactive_reminders", v).apply()
    var proactiveSpecialDays: Boolean
        get() = prefs.getBoolean("proactive_special_days", true)
        set(v) = prefs.edit().putBoolean("proactive_special_days", v).apply()

    // ---- Storage & Offline (A22) ----
    var offlineMode: Boolean
        get() = prefs.getBoolean("offline_mode", true)
        set(v) = prefs.edit().putBoolean("offline_mode", v).apply()

    fun clearAll() = prefs.edit().clear().apply()
}

/** Small base so every Settings ViewModel gets V9Prefs the same way. */
open class V9SettingsViewModel(app: Application) : AndroidViewModel(app) {
    protected val prefs = V9Prefs(app)
    protected val appCtx: Context get() = getApplication<Application>().applicationContext
}

/** One proactive action BADSHAH AI took on her own (APK-DESIGN §5.4). */
data class ProactiveAction(
    val id: String,
    val title: String,
    val detail: String,
    val whenText: String,
    val canUndo: Boolean,
)

// ---------------------------------------------------------------------------
// Engine wiring contracts. Settings that depend on engines go through these
// small interfaces. The REAL implementations are wired in the integration
// pass (RealVoicePrintRepository, RealProactiveRepository,
// RealMemorySyncRepository below, WorkerReferralRepository). No stub ever
// pretends a feature works.
// ---------------------------------------------------------------------------

/** Voice-print enrolment + gate (APK-DESIGN §5.5). Voice-prints NEVER leave the phone. */
interface VoicePrintRepository {
    /** True once a voice-print is enrolled on this phone. */
    suspend fun isEnrolled(): Boolean
    /** Starts enrolment. Returns false when the engine is not present yet. */
    suspend fun startEnrolment(): Boolean
    /** Human-readable status for the UI, e.g. "Not enrolled" / "Enrolled". */
    suspend fun statusText(): String
}

/**
 * REAL voice-print repository (Integration, Team A), backed by Team C's
 * [dev.pages.badshah222ai.data.identity.VoicePrint] — the on-device
 * voice-print store (own EncryptedSharedPreferences file
 * "badshah_voiceprint"). Voice-prints NEVER leave the phone. Enrolment
 * records 3 samples; verification is cosine similarity ≥ 0.80 — a
 * convenience gate, NOT biometric-grade.
 */
class RealVoicePrintRepository(private val ctx: Context) : VoicePrintRepository {
    private fun vp() = dev.pages.badshah222ai.data.identity.VoicePrint(ctx)
    override suspend fun isEnrolled(): Boolean = vp().enrolled
    override suspend fun startEnrolment(): Boolean = vp().enroll {}
    override suspend fun statusText(): String = if (vp().enrolled) "Enrolled" else "Not enrolled"
}

/** Proactive engine history (APK-DESIGN §5.4). */
interface ProactiveRepository {
    suspend fun history(): List<ProactiveAction>
    /** Undo one action. Returns false when the engine is not present yet. */
    suspend fun undo(id: String): Boolean
}

/**
 * REAL proactive repository (Integration, Team A), backed by Team C's
 * [ProactiveEngine]. historyItems() returns (at, action, text) triples,
 * newest first — the id is the index from latest, which is exactly what
 * [ProactiveEngine.undo] takes. Only the night-brightness action is
 * undoable (cache clearing cannot be undone); anything else returns false
 * and the screen says so plainly.
 */
class RealProactiveRepository(private val engine: ProactiveEngine) : ProactiveRepository {
    override suspend fun history(): List<ProactiveAction> =
        engine.historyItems().mapIndexed { index, (at, action, text) ->
            ProactiveAction(
                id = index.toString(),
                title = action,
                detail = text,
                whenText = formatAgo(at),
                canUndo = action == "lower_brightness_night",
            )
        }

    override suspend fun undo(id: String): Boolean =
        id.toIntOrNull()?.let { engine.undo(it) } ?: false
}

/** Memory sync + "Forget everything" (APK-DESIGN §5.3, §7.6). */
interface MemorySyncRepository {
    /** Deletes the user's memory rows from Supabase. False when not wired yet. */
    suspend fun deleteAllRemoteMemories(): Boolean
    /** Loads the latest memory rows for export. Empty when not wired yet. */
    suspend fun exportMemoriesJson(): String?
}

/**
 * REAL memory-sync repository (Integration, Team A), backed by the app's
 * [dev.pages.badshah222ai.data.supabase.SupabaseApi] — the same API the
 * MemoryStore syncs through. deleteAllRemoteMemories deletes the signed-in
 * user's own `public.memories` rows (app='badshah', owner-only RLS);
 * exportMemoriesJson returns the latest 100 rows as JSON for the export.
 * Signed out → false / null, and the screen says so plainly.
 */
class RealMemorySyncRepository(private val api: dev.pages.badshah222ai.data.supabase.SupabaseApi) : MemorySyncRepository {
    private fun uid(): String? = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
    override suspend fun deleteAllRemoteMemories(): Boolean {
        val u = uid() ?: return false
        return runCatching { api.deleteMemories(u); true }.getOrDefault(false)
    }
    override suspend fun exportMemoriesJson(): String? = runCatching { api.listMemoriesJson() }.getOrNull()
}

/**
 * Referral (A20) — the code comes from the SIGNED-IN ACCOUNT ONLY, via the
 * live Cloudflare Worker (Fix pass, 2026-12-03). Migration 031 defines NO
 * RPC and its tables are service-role-only, so no SupabaseApi wiring is
 * possible — the Worker holds the service role and answers GET
 * /api/referral + POST /api/referral/attribute (see
 * data/worker/WorkerApi.kt for the verified route shapes). The screen
 * shows "—" + a sign-in prompt when signed out, and NEVER shows a sample
 * code as if it were real.
 */
data class ReferralLoad(
    val code: String?,
    val rewards: List<String>,
    val error: String?,
)

interface ReferralRepository {
    /** Loads the signed-in user's code + rewards. Null code + error explains why. */
    suspend fun load(): ReferralLoad
    /** Redeems a code. Returns (ok, message). */
    suspend fun redeem(code: String): Pair<Boolean, String>
}

/**
 * REAL referral repository (Fix pass, 2026-12-03), backed by the live
 * Worker routes. The token comes from AuthRepository.workerToken (a plain
 * Firebase ID token — the Worker verifies it; no Supabase claim needed).
 */
class WorkerReferralRepository(
    private val tokenProvider: suspend () -> String?,
) : ReferralRepository {
    override suspend fun load(): ReferralLoad {
        val token = tokenProvider()
            ?: return ReferralLoad(null, emptyList(), "Sign in to see your referral code.")
        return runCatching {
            val data = WorkerApi.referral(token)
            val rewards = buildList {
                if (data.joins > 0) {
                    add("${data.joins} friend${if (data.joins == 1) "" else "s"} joined with your code")
                }
                data.joinedNames.forEach { add("$it joined") }
            }
            ReferralLoad(data.code.ifBlank { null }, rewards, null)
        }.getOrElse { e ->
            ReferralLoad(null, emptyList(), e.message?.take(200) ?: "Referral is not available right now.")
        }
    }

    override suspend fun redeem(code: String): Pair<Boolean, String> {
        val token = tokenProvider()
            ?: return false to "Sign in first — redeeming a code needs your account."
        return runCatching { WorkerApi.attributeReferral(token, code) }
            .getOrElse { e -> false to (e.message?.take(200) ?: "That code could not be redeemed.") }
    }
}

/** Storage sizes (A22) — REAL implementation, reads the app's own dirs. */
class RealStorageRepository(private val ctx: Context) {
    data class Usage(
        val appBytes: Long,
        val chatsBytes: Long,
        val mediaBytes: Long,
        val cacheBytes: Long,
    ) {
        val totalBytes: Long get() = appBytes + chatsBytes + mediaBytes + cacheBytes
    }

    private fun dirSize(f: java.io.File?): Long {
        if (f == null || !f.exists()) return 0L
        if (f.isFile) return f.length()
        return f.listFiles()?.sumOf { dirSize(it) } ?: 0L
    }

    fun usage(): Usage {
        val cache = dirSize(ctx.cacheDir)
        val files = ctx.filesDir?.listFiles().orEmpty()
        var chats = 0L; var media = 0L; var other = 0L
        for (f in files) {
            val s = dirSize(f)
            when {
                f.name.startsWith("chat_") -> chats += s
                f.name.endsWith(".jpg") || f.name.endsWith(".jpeg") || f.name.endsWith(".png") ||
                    f.name.endsWith(".webp") || f.name.endsWith(".mp4") -> media += s
                else -> other += s
            }
        }
        return Usage(appBytes = other, chatsBytes = chats, mediaBytes = media, cacheBytes = cache)
    }

    fun clearCache(): Long {
        val before = dirSize(ctx.cacheDir)
        ctx.cacheDir?.deleteRecursively()
        return before
    }

    fun downloadedMedia(): List<java.io.File> {
        val out = mutableListOf<java.io.File>()
        fun scan(f: java.io.File?) {
            if (f == null || !f.exists()) return
            if (f.isFile) {
                val n = f.name.lowercase()
                if (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") ||
                    n.endsWith(".webp") || n.endsWith(".mp4")
                ) out += f
            } else f.listFiles()?.forEach { scan(it) }
        }
        scan(ctx.filesDir)
        return out.sortedByDescending { it.lastModified() }
    }
}

fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    bytes < 1024 * 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    else -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
}

/** Tiny StateFlow helper for one-shot UI messages. */
class UiMsg {
    private val _msg = MutableStateFlow<Pair<Boolean, String>?>(null)
    val msg: StateFlow<Pair<Boolean, String>?> = _msg
    fun ok(text: String) { _msg.value = true to text }
    fun err(text: String) { _msg.value = false to text }
    fun clear() { _msg.value = null }
}
