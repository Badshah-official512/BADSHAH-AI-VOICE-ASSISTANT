package dev.pages.badshah222ai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import dev.pages.badshah222ai.core.AgentService
import dev.pages.badshah222ai.core.FloatingOrbService
import dev.pages.badshah222ai.core.RoutineScheduler
import dev.pages.badshah222ai.features.settings.V9Prefs
import dev.pages.badshah222ai.ui.AppNav
import dev.pages.badshah222ai.ui.theme.BadshahTheme

/**
 * BADSHAH AI v9.0 — the app shell is FULLY NATIVE now (Integration, Team A).
 *
 * v8.0 was a WebView shell around https://badshah222-ai.pages.dev/app.html
 * (BadshahBridge + the web Live engine). v9.0 removes that entirely:
 * there is NO WebView in this file any more, and the call engine is the
 * native [dev.pages.badshah222ai.data.voice.live.NativeLiveClient]. The
 * A6 Website Builder preview is file-based, not a WebView (Team D), so
 * nothing in v9.0 needs one. The v8.0 web screens are left in the tree
 * but UNREFERENCED by nav — dead code for the Fix pass to remove
 * (DEV-LOG-INTEGRATION.md).
 *
 * What this shell still owns:
 * - Full-bleed edge-to-edge + the Compose nav host ([AppNav]): after the
 *   first login the app opens directly into A1 AI Chat (sign-in
 *   persistence lives in the SessionViewModel; no chats-list home, no
 *   loading screen — Boss orders, APK-DESIGN §1).
 * - [AgentService] start (background agent).
 * - The floating orb on cold start, per the A21 choice: the orb runs
 *   only when the user turned it on in A21 ("badshah_orb"/"orb_enabled")
 *   AND Android granted "Draw over other apps". It is never started
 *   silently for a user who never asked for it.
 * - Routine-intent capture (a routine notification/alarm can open the
 *   app with a routine id/name). v9.0 has no routine screen yet, so the
 *   id/name are captured and held for the Fix pass to surface — the
 *   capture itself is kept so the intent is not lost.
 * - Deep links: AppNav resolves the launch intent — `badshahai://assistant`
 *   opens A21 Default Assistant, an intent extra "v9_start_route" opens
 *   any V9 route, anything else opens A1.
 */
class MainActivity : ComponentActivity() {

    companion object {
        @Volatile var appInForeground = false
        // v7.9.0 Wave 2 Team A (#18/#48): routine notification/alarm se app khula ho
        // to routine id/name yahan pakde jate hain (v9.0 mein in ko dikhane
        // wali screen abhi nahi hai — Fix pass; capture barkarar hai).
        @Volatile var pendingRoutineId: String? = null
        @Volatile var pendingRoutineName: String? = null

        /** Intent extra: open a specific V9 route on launch (e.g. "a21_default_assistant"). */
        const val EXTRA_START_ROUTE = "v9_start_route"
    }

    /** Routine intent extras pakdo (onCreate + onNewIntent — singleTop). */
    private fun captureRoutineIntent(intent: Intent?) {
        try {
            val id = intent?.getStringExtra(RoutineScheduler.EXTRA_ROUTINE_ID)
            if (!id.isNullOrBlank()) {
                pendingRoutineId = id
                pendingRoutineName = intent.getStringExtra(RoutineScheduler.EXTRA_ROUTINE_NAME) ?: ""
            }
        } catch (e: Exception) { }
    }

    override fun onResume() { super.onResume(); appInForeground = true }

    override fun onPause() { appInForeground = false; super.onPause() }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureRoutineIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        captureRoutineIntent(intent)
        AgentService.start(this)

        // Floating orb on cold start — only when the user turned it on in
        // A21 and Android granted the overlay permission (see class doc).
        // The A21 toggle persists "orb_enabled" in "badshah_orb"; the
        // service itself does not persist an enabled flag.
        try {
            val orbOn = getSharedPreferences("badshah_orb", Context.MODE_PRIVATE)
                .getBoolean("orb_enabled", false)
            if (orbOn && Settings.canDrawOverlays(this)) FloatingOrbService.start(this)
        } catch (e: Exception) { }

        // Fix pass (2026-12-03 — QA M12): the nav host runs inside
        // BadshahTheme (DESIGN-SYSTEM-V2 White / Black / Blue, §1). Before
        // this the theme was defined but never applied, so
        // MaterialTheme.colorScheme fell back to the default Material 3
        // scheme (violet primary, light background) on the AppNav root
        // Surface. The A15 dark-mode toggle (V9Prefs.darkMode, default OFF
        // — light neomorphic is the default) re-themes live via the flow.
        setContent {
            val prefs = remember { V9Prefs(application) }
            val dark by prefs.darkModeFlow.collectAsState()
            BadshahTheme(darkTheme = dark) { AppNav(this) }
        }
    }
}
