package dev.pages.badshah222ai.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class AwarenessInfo(
    val packageName: String,
    val appLabel: String,
    val sinceMs: Long,
    val history: List<Pair<String, Long>> = emptyList(),
)

/**
 * Awareness monitor (ported from the companion app's AwarenessMonitor
 * engine, 46 lines, adapted to BADSHAH AI). Tracks which app/window is in
 * front and for how long. Fed by [BadshahAccessibilityService] window-state
 * events (on-device only). Nothing leaves the phone.
 *
 * Privacy — APK-DESIGN §7.1 / §7.3 (binding): the monitor only records
 * while [enabled] is true, and screen watch PAUSES itself when the app in
 * front is on the "Never watch these apps" list. Default: monitor OFF
 * ([enabled] defaults to false — the companion default was ON; BADSHAH
 * defaults to OFF per the privacy rule). The never-watch list defaults to
 * banking/finance apps, auto-suggested by [suggestedNeverWatchPackages];
 * the user picks the final list on the Screen Watch screen (A12).
 *
 * The monitor never decides alone what is sensitive: [shouldPauseNow]
 * returns the app label when the current app is on the never-watch list,
 * and the caller (ScreenShareService / the A12 screen) stops the watch and
 * says so. See also §7.4 — FLAG_SECURE windows are black frames by
 * Android itself; the AI must say it cannot see the screen, never guess.
 */
object AwarenessMonitor {
    @Volatile var enabled = false

    private val _current = MutableStateFlow<AwarenessInfo?>(null)
    val current: StateFlow<AwarenessInfo?> = _current

    /** Set when the app in front is on the never-watch list: the label to
     *  show ("Paused — you are in <app>"). Null when watching may continue. */
    private val _pausedForNeverWatch = MutableStateFlow<String?>(null)
    val pausedForNeverWatch: StateFlow<String?> = _pausedForNeverWatch

    /** Packages the user chose never to watch (from [EnginePrefs]). */
    @Volatile var neverWatchPackages: Set<String> = emptySet()

    fun onWindow(packageName: String, appLabel: String) {
        if (!enabled) return
        val now = System.currentTimeMillis()
        val prev = _current.value
        if (prev?.packageName == packageName) return
        val hist = buildList {
            prev?.let { add(it.packageName to it.sinceMs) }
            addAll(prev?.history ?: emptyList())
        }.take(9)
        _current.value = AwarenessInfo(packageName, appLabel, now, hist)
        // §7.3: listed app in front -> watch pauses itself and says so.
        _pausedForNeverWatch.value =
            if (packageName in neverWatchPackages) appLabel else null
    }

    /** §7.3: the app label when watching must pause right now, else null. */
    fun shouldPauseNow(): String? {
        val cur = _current.value ?: return null
        return if (cur.packageName in neverWatchPackages) cur.appLabel else null
    }

    fun minutesOnCurrentApp(): Long {
        val c = _current.value ?: return 0
        return (System.currentTimeMillis() - c.sinceMs) / 60000
    }

    fun stop() {
        _current.value = null
        _pausedForNeverWatch.value = null
    }

    /**
     * Suggests banking/finance apps installed on this phone for the
     * "Never watch these apps" list (§7.3 default). Keyword scan over
     * installed app labels + package names — a SUGGESTION only; the user
     * picks the final list on A12. Never auto-adds anything silently.
     */
    fun suggestedNeverWatchPackages(ctx: Context): List<Pair<String, String>> {
        val keywords = listOf(
            "bank", "finance", "wallet", "pay", "easypaisa", "jazzcash",
            "sadapay", "nayapay", "keenu", "banking",
        )
        return try {
            val pm = ctx.packageManager
            val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            apps.filter { app ->
                (app.flags and ApplicationInfo.FLAG_SYSTEM) == 0 &&
                    keywords.any { k ->
                        app.packageName.lowercase().contains(k) ||
                            (pm.getApplicationLabel(app)?.toString()?.lowercase()?.contains(k) == true)
                    }
            }.map { app ->
                app.packageName to (pm.getApplicationLabel(app)?.toString() ?: app.packageName)
            }.sortedBy { it.second }
        } catch (e: Exception) {
            emptyList()
        }
    }
}
