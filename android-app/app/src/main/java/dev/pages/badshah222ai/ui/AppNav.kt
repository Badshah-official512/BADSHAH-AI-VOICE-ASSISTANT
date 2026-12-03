package dev.pages.badshah222ai.ui

import android.app.Activity
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.pages.badshah222ai.BadshahApp
import dev.pages.badshah222ai.MainActivity
import dev.pages.badshah222ai.core.AppLock
import dev.pages.badshah222ai.features.auth.AuthScreen
import dev.pages.badshah222ai.features.auth.SessionViewModel
import dev.pages.badshah222ai.features.automation.AutomationScreenV9
import dev.pages.badshah222ai.features.browser.BrowserScreenV9
import dev.pages.badshah222ai.features.briefing.DailyBriefingScreenV9
import dev.pages.badshah222ai.features.call.VoiceCallScreenV9
import dev.pages.badshah222ai.features.chat.ChatScreenV9
import dev.pages.badshah222ai.features.chat.ROUTE_SECRET_CHAT
import dev.pages.badshah222ai.features.chat.SecretChatScreenV9
import dev.pages.badshah222ai.features.contacts.ContactsScreenV9
import dev.pages.badshah222ai.features.feed.FeedScreenV9
import dev.pages.badshah222ai.features.history.CallHistoryScreenV9
import dev.pages.badshah222ai.features.home.HomeViewModel
import dev.pages.badshah222ai.features.media.ArtistScreenV9
import dev.pages.badshah222ai.features.media.ImageGenScreenV9
import dev.pages.badshah222ai.features.media.VideoGenScreenV9
import dev.pages.badshah222ai.features.memory.MemoryScreenV9
import dev.pages.badshah222ai.features.screen.ScreenWatchScreenV9
import dev.pages.badshah222ai.features.settings.AboutScreenV9
import dev.pages.badshah222ai.features.settings.AppLockScreenV9
import dev.pages.badshah222ai.features.settings.AppearanceScreenV9
import dev.pages.badshah222ai.features.settings.DataControlsScreenV9
import dev.pages.badshah222ai.features.settings.DefaultAssistantScreenV9
import dev.pages.badshah222ai.features.settings.HelpReportScreenV9
import dev.pages.badshah222ai.features.settings.LanguageScreenV9
import dev.pages.badshah222ai.features.settings.NotificationsScreenV9
import dev.pages.badshah222ai.features.settings.ProfileScreenV9
import dev.pages.badshah222ai.features.settings.ReferralScreenV9
import dev.pages.badshah222ai.features.settings.ROUTE_A13_PROFILE
import dev.pages.badshah222ai.features.settings.ROUTE_A14_VOICE_AVATAR
import dev.pages.badshah222ai.features.settings.ROUTE_A15_APPEARANCE
import dev.pages.badshah222ai.features.settings.ROUTE_A16_LANGUAGE
import dev.pages.badshah222ai.features.settings.ROUTE_A17_NOTIFICATIONS
import dev.pages.badshah222ai.features.settings.ROUTE_A18_APP_LOCK
import dev.pages.badshah222ai.features.settings.ROUTE_A19_DATA_CONTROLS
import dev.pages.badshah222ai.features.settings.ROUTE_A20_REFERRAL
import dev.pages.badshah222ai.features.settings.ROUTE_A21_DEFAULT_ASSISTANT
import dev.pages.badshah222ai.features.settings.ROUTE_A22_STORAGE_OFFLINE
import dev.pages.badshah222ai.features.settings.ROUTE_A23_HELP_REPORT
import dev.pages.badshah222ai.features.settings.ROUTE_A24_ABOUT
import dev.pages.badshah222ai.features.settings.ROUTE_V9_MORE
import dev.pages.badshah222ai.features.settings.StorageOfflineScreenV9
import dev.pages.badshah222ai.features.settings.V9LockScreen
import dev.pages.badshah222ai.features.settings.V9MoreScreen
import dev.pages.badshah222ai.features.settings.V9Prefs
import dev.pages.badshah222ai.features.settings.VoiceAvatarScreenV9
import dev.pages.badshah222ai.features.tools.ToolsHubScreenV9
import dev.pages.badshah222ai.features.v9.V9Routes
import dev.pages.badshah222ai.features.website.WebsiteBuilderScreenV9
import dev.pages.badshah222ai.ui.theme.Bad
import dev.pages.badshah222ai.ui.theme.Mute

/**
 * v9.0 Integration (Team A) — the v9.0 nav graph: all 24 screens
 * (A1–A12 Team D + A13–A24 Team E) + the "More" settings hub (v9_more).
 *
 * - The app opens directly into A1 AI Chat after first login (sign-in
 *   persistence, no chats-list home, no loading screen — APK-DESIGN §1).
 * - The v8.0 destinations (home / chat / voice / quick / browser /
 *   screen / secret / settings / help / about / history / permissions)
 *   are GONE from this graph. The v8.0 screen files are left in the tree
 *   but UNREFERENCED — dead code for the Fix pass to remove
 *   (DEV-LOG-INTEGRATION.md). The v8.0 HomeViewModel survives because
 *   A1 ChatScreenV9 is built on it (chat/send/listen/replay).
 * - Deep links: MainActivity.EXTRA_START_ROUTE ("v9_start_route") opens
 *   any V9 route; `badshahai://assistant` opens A21 Default Assistant.
 * - "Meri screen dekho" asked in chat/voice opens A12 Screen Watch.
 *   The old chat "Browser kholo" request has NO v9 destination (there
 *   is no v9 browser screen — A6 Website Builder is file-based, no
 *   WebView), so its effect is dropped rather than faked.
 * - App Lock gate (A18): when App Lock is ON with an enrolled method,
 *   the lock screen shows first and the nav graph only appears after a
 *   successful unlock (once per AppNav lifetime).
 */
@Composable
fun AppNav(activity: Activity) {
    val session: SessionViewModel = viewModel()
    val user by session.user.collectAsState(); val blocked by session.blocked.collectAsState()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when {
            user == null -> AuthScreen(session, activity)
            blocked -> Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Account blocked", style = MaterialTheme.typography.headlineSmall, color = Bad)
                Text("This account has been blocked by the BADSHAH AI team. If you think this is a mistake, contact support through the WhatsApp link on the About page.", textAlign = TextAlign.Center, color = Mute, modifier = Modifier.padding(16.dp))
                Button({ session.signOut() }) { Text("Sign out") }
            }
            else -> SignedInNav(activity, session)
        }
    }
}

/** Every route the v9.0 nav graph knows (24 screens + the More hub +
 *  the Artist tool screen — Artist is a tool, not a 25th screen — plus
 *  the v9.0.1 Automation + Browser tool screens). */
private val ALL_V9_ROUTES: Set<String> = setOf(
    V9Routes.A1_CHAT, V9Routes.A2_CALL, V9Routes.A3_IMAGE, V9Routes.A4_VIDEO,
    V9Routes.A5_TOOLS, V9Routes.A6_WEBSITE, V9Routes.A7_FEED, V9Routes.A8_HISTORY,
    V9Routes.A9_MEMORY, V9Routes.A10_CONTACTS, V9Routes.A11_BRIEFING, V9Routes.A12_WATCH,
    V9Routes.ARTIST, V9Routes.AUTOMATION, V9Routes.BROWSER,
    ROUTE_A13_PROFILE, ROUTE_A14_VOICE_AVATAR, ROUTE_A15_APPEARANCE, ROUTE_A16_LANGUAGE,
    ROUTE_A17_NOTIFICATIONS, ROUTE_A18_APP_LOCK, ROUTE_A19_DATA_CONTROLS, ROUTE_A20_REFERRAL,
    ROUTE_A21_DEFAULT_ASSISTANT, ROUTE_A22_STORAGE_OFFLINE, ROUTE_A23_HELP_REPORT,
    ROUTE_A24_ABOUT, ROUTE_V9_MORE, ROUTE_SECRET_CHAT,
)

/** Resolves the launch intent to a start destination (default A1 AI Chat). */
private fun resolveStartRoute(activity: Activity): String {
    val extra = activity.intent?.getStringExtra(MainActivity.EXTRA_START_ROUTE)
    if (!extra.isNullOrBlank() && extra in ALL_V9_ROUTES) return extra
    val intent = activity.intent
    if (intent?.action == Intent.ACTION_VIEW && intent.data?.scheme == "badshahai") {
        if (intent.data?.host == "assistant") return ROUTE_A21_DEFAULT_ASSISTANT
    }
    return V9Routes.A1_CHAT
}

@Composable
private fun SignedInNav(activity: Activity, session: SessionViewModel) {
    val nav = rememberNavController()
    // ViewModels are created here (nav-graph scope) so chat state survives navigation.
    val home: HomeViewModel = viewModel()
    val startRoute = remember { resolveStartRoute(activity) }

    // ---- A18 App Lock gate ----
    val app = activity.application as BadshahApp
    val prefs = remember { V9Prefs(activity.application) }
    val lockArmed = remember {
        prefs.appLockEnabled && when (prefs.lockMethod) {
            "pin" -> AppLock.hasPin(app.container.store)
            "fingerprint" -> prefs.biometricEnrolled
            else -> false
        }
    }
    var unlocked by remember { mutableStateOf(!lockArmed) }
    if (!unlocked) {
        V9LockScreen(
            method = prefs.lockMethod,
            onUnlocked = { unlocked = true },
            onSignOut = { session.signOut() },
        )
        return
    }

    // "Meri screen dekho" asked in chat/voice: open Screen Watch (A12).
    val pendingScreen by home.pendingScreen.collectAsState()
    LaunchedEffect(pendingScreen) { if (pendingScreen) { nav.navigate(V9Routes.A12_WATCH); home.pendingScreen.value = false } }

    // v9.0.1 (§10.8): "browser kholo" asked in chat/voice opens the
    // Browser screen — mirrors the pendingScreen pattern above.
    val pendingBrowser by home.pendingBrowserQuery.collectAsState()
    LaunchedEffect(pendingBrowser) { if (pendingBrowser != null) { nav.navigate(V9Routes.BROWSER); home.pendingBrowserQuery.value = null } }

    fun go(route: String) {
        nav.navigate(route) { launchSingleTop = true }
    }
    fun back() { nav.popBackStack() }

    NavHost(nav, startDestination = startRoute, modifier = Modifier.fillMaxSize()) {
        composable(V9Routes.A1_CHAT) { ChatScreenV9(home, ::go) { go(V9Routes.A2_CALL) } }
        composable(V9Routes.A2_CALL) { VoiceCallScreenV9(::go, ::back) }
        composable(V9Routes.A3_IMAGE) { ImageGenScreenV9(::go, ::back) }
        composable(V9Routes.ARTIST) { ArtistScreenV9(::go, ::back) }
        composable(V9Routes.AUTOMATION) { AutomationScreenV9(::go, ::back) }
        composable(V9Routes.BROWSER) { BrowserScreenV9(::go, ::back, initialQuery = home.pendingBrowserQuery.value ?: "") }
        composable(V9Routes.A4_VIDEO) { VideoGenScreenV9(::go, ::back) }
        composable(V9Routes.A5_TOOLS) { ToolsHubScreenV9(::go, ::back) }
        composable(V9Routes.A6_WEBSITE) { WebsiteBuilderScreenV9(::go, ::back) }
        composable(V9Routes.A7_FEED) { FeedScreenV9(session, ::go, ::back) }
        composable(V9Routes.A8_HISTORY) { CallHistoryScreenV9(::go, ::back) }
        composable(V9Routes.A9_MEMORY) { MemoryScreenV9(::go, ::back) }
        composable(V9Routes.A10_CONTACTS) { ContactsScreenV9(::go, ::back) }
        composable(V9Routes.A11_BRIEFING) { DailyBriefingScreenV9(::go, ::back) }
        composable(V9Routes.A12_WATCH) { ScreenWatchScreenV9(::go, ::back) }
        composable(ROUTE_A13_PROFILE) { ProfileScreenV9(::back) }
        composable(ROUTE_A14_VOICE_AVATAR) { VoiceAvatarScreenV9(::back) }
        composable(ROUTE_A15_APPEARANCE) { AppearanceScreenV9(::back) }
        composable(ROUTE_A16_LANGUAGE) { LanguageScreenV9(::back) }
        composable(ROUTE_A17_NOTIFICATIONS) { NotificationsScreenV9(::back) }
        composable(ROUTE_A18_APP_LOCK) { AppLockScreenV9(::back) }
        composable(ROUTE_A19_DATA_CONTROLS) { DataControlsScreenV9(::back) }
        composable(ROUTE_A20_REFERRAL) { ReferralScreenV9(::back) }
        composable(ROUTE_A21_DEFAULT_ASSISTANT) { DefaultAssistantScreenV9(::back, onNavigate = ::go) }
        composable(ROUTE_A22_STORAGE_OFFLINE) { StorageOfflineScreenV9(::back, homeVm = home) }
        composable(ROUTE_A23_HELP_REPORT) { HelpReportScreenV9(::back) }
        composable(ROUTE_A24_ABOUT) { AboutScreenV9(::back) }
        composable(ROUTE_V9_MORE) { V9MoreScreen(::go, ::back) }
        // Secret Chat (Feature Gaps pass, 2026-12-03): password-gated via
        // Supabase migration 034; messages are in-memory only, never saved.
        composable(ROUTE_SECRET_CHAT) { SecretChatScreenV9(::back) }
    }
}
