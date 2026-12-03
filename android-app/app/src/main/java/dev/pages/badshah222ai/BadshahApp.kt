package dev.pages.badshah222ai

import android.app.Application
import android.app.NotificationManager
import dev.pages.badshah222ai.core.EnginePrefs
import dev.pages.badshah222ai.core.MemoryStore
import dev.pages.badshah222ai.core.ProactiveEngine
import dev.pages.badshah222ai.core.SecureStore
import dev.pages.badshah222ai.data.ai.AiRepository
import dev.pages.badshah222ai.data.auth.AuthRepository
import dev.pages.badshah222ai.data.ensureNotificationChannel
import dev.pages.badshah222ai.data.identity.VoicePrint
import dev.pages.badshah222ai.data.local.ChatStore
import dev.pages.badshah222ai.data.phone.PhoneExecutor
import dev.pages.badshah222ai.data.supabase.SupabaseApi
import dev.pages.badshah222ai.data.supabase.SupabaseMemorySync
import dev.pages.badshah222ai.data.voice.LiveSession
import dev.pages.badshah222ai.data.voice.SpeechInput
import dev.pages.badshah222ai.data.voice.TtsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Simple manual dependency container (keeps the project free of DI-plugin build risk). */
class Container(app: Application) {
    val store = SecureStore(app)
    val auth = AuthRepository(app.getString(R.string.default_web_client_id)) // generated from google-services.json
    val cloud = SupabaseApi { auth.supabaseToken() }
    val ai = AiRepository(store, cloud)
    val tts = TtsManager(app, store, cloud)
    val speech = SpeechInput(app)
    val live = LiveSession(app, store)
    val phone = PhoneExecutor(app)
    val chats = ChatStore(app)

    // ---- v9.0 engines (Integration, Team A) ----
    /** Engine settings (prefs file "badshah_engines"): awareness, memory,
     *  proactive, screen-watch, voice-print, tasks, special days. */
    val enginePrefs = EnginePrefs(app)
    /** Cloud half of MemoryStore: text memory rows to the user's own
     *  `public.memories` rows (app='badshah', owner-only RLS). */
    val memorySync = SupabaseMemorySync(cloud)
    /** The one long-term memory system (encrypted on-device + recall
     *  block + visual notes + pending queue + Supabase sync). The uid
     *  comes from Firebase Auth; null when signed out (on-device only). */
    val memoryStore = MemoryStore(app, enginePrefs, memorySync) { auth.current?.uid }
    /** Proactive safe actions: 6-hourly WorkManager checks + cold start. */
    val proactive = ProactiveEngine(app, enginePrefs)
    /** Voice-print enrolment + gate (on-device only, never leaves the phone). */
    val voicePrint = VoicePrint(app)
}

class BadshahApp : Application() {
    lateinit var container: Container
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    override fun onCreate() {
        super.onCreate()
        container = Container(this)
        // Fix-3 (2026-12-03, Boss order 15:49 "boyfriend girlfriend
        // chahiya na zarori ha"): boyfriend/girlfriend mode is BACK in
        // v9.0, so the Fix-2 start-up reset that forced personalityId to
        // "assistant" is REMOVED entirely (not worked around). A v8.0
        // upgrade carrying personality="girlfriend"/"boyfriend" KEEPS it,
        // and the A14 selector lets the user change it. An unknown stored
        // id still falls back to "assistant" via Personalities.fromId —
        // no reset is needed.
        ensureNotificationChannel(getSystemService(NotificationManager::class.java))
        container.tts.init()
        // v9.0 cold start (APK-DESIGN §5.4): schedule the 6-hourly
        // proactive checks, then run one check pass now. checkNow() does
        // its own IO on the calling thread, so it runs off the main thread.
        // Its items land in EnginePrefs.proactiveItemsJson (A1 greeting /
        // A11 briefing read them); nothing is shown here.
        ProactiveEngine.schedule(this)
        appScope.launch { runCatching { container.proactive.checkNow() } }
    }
}
