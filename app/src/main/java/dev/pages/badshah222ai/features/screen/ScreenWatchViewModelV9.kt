package dev.pages.badshah222ai.features.screen

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.util.Base64
import androidx.camera.core.CameraSelector
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pages.badshah222ai.BadshahApp
import dev.pages.badshah222ai.core.AwarenessCamera
import dev.pages.badshah222ai.core.AwarenessMonitor
import dev.pages.badshah222ai.core.EnginePrefs
import dev.pages.badshah222ai.core.ScreenShareService
import dev.pages.badshah222ai.domain.AiException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

/**
 * A12 — Screen Watch / Awareness ViewModel. APK-DESIGN §3 A12 + §5.1/§5.2/§7.
 *
 * INTEGRATION (Team A): the Awareness camera is Team C's
 * [AwarenessCamera] engine (CameraX ImageAnalysis, no preview — the card
 * shows real visionState/visionError text); the "Never watch" list is
 * honoured by [AwarenessMonitor] (auto-pause when a listed app is in
 * front) via the package names persisted in [EnginePrefs]; the
 * FLAG_SECURE black-frame detector ([ScreenShareService.secureBlocked])
 * gates "What I see" before any Vision call; visual notes save through
 * [dev.pages.badshah222ai.core.MemoryStore] (source "screen").
 * The two switches still default OFF (privacy rule §7).
 *  - Awareness camera: [AwarenessCamera] — frames are observed for state
 *    and (during a Live call) sent to the client; nothing is captured
 *    while the switch is off, and AwarenessCamera.start() itself refuses
 *    when EnginePrefs.awarenessEnabled is false.
 *  - Screen Watch: REAL — the v8.0 [ScreenShareService]
 *    (MediaProjection). Every session needs Android's own consent dialog
 *    ("Start now?") — there is no silent always-on capture, and this
 *    screen says so plainly. Stopping never ends a Live call.
 * "What I see": the current shared frame is described by Gemini Vision
 * (real) and saved as a TEXT visual note in Memory (A9) — the frame
 * itself is never saved or synced. "Rasta dikhao": landmark guidance
 * from what the camera/screen shows; turn-by-turn opens Google Maps.
 * "Never watch these apps": on-device list (banking/finance suggested by
 * default). Auto-pause when a listed app is in front is
 * [AwarenessMonitor] — the list below is resolved to package names and
 * synced into it on init and on every change.
 */
class ScreenWatchViewModelV9(app: Application) : AndroidViewModel(app) {
    private val container = (app as BadshahApp).container

    val awarenessOn = MutableStateFlow(false)
    val cameraFront = MutableStateFlow(true)
    val watchOn = MutableStateFlow(false)
    val caption = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    val status = MutableStateFlow<String?>(null)
    val seenItems = MutableStateFlow<List<String>>(emptyList())
    val neverWatch = MutableStateFlow<List<String>>(emptyList())
    val destination = MutableStateFlow("")

    private val enginePrefs = EnginePrefs(getApplication())

    init {
        val prefs = getApplication<Application>().getSharedPreferences("v9_watch", Context.MODE_PRIVATE)
        awarenessOn.value = prefs.getBoolean("awareness_on", false)
        cameraFront.value = prefs.getBoolean("camera_front", true)
        val raw = prefs.getString("never_watch", "") ?: ""
        neverWatch.value = if (raw.isBlank()) {
            listOf("Banking apps", "Payment apps", "Password managers")
        } else {
            raw.split("\n").filter { it.isNotBlank() }
        }
        // Sync the engine's never-watch package set (AwarenessMonitor
        // auto-pauses when a listed app is in front). First run: seed it
        // from the installed banking/finance apps Team C suggests — the
        // category labels above are display-only, the packages are what
        // the monitor actually checks.
        if (enginePrefs.screenWatchNever().isEmpty()) {
            val suggested = AwarenessMonitor.suggestedNeverWatchPackages(getApplication())
            if (suggested.isNotEmpty()) enginePrefs.setScreenWatchNever(suggested.map { it.first }.toSet())
        }
        AwarenessMonitor.neverWatchPackages = enginePrefs.screenWatchNever()
        // Seed the camera lens from the saved front/rear choice so the
        // first start uses the lens the user picked.
        AwarenessCamera.lensFacing =
            if (cameraFront.value) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
    }

    private fun prefs() = getApplication<Application>().getSharedPreferences("v9_watch", Context.MODE_PRIVATE)

    fun setAwareness(on: Boolean) {
        awarenessOn.value = on
        prefs().edit().putBoolean("awareness_on", on).apply()
        // Dual-write: AwarenessCamera.start() gates on EnginePrefs.
        enginePrefs.awarenessEnabled = on
        if (!on) caption.value = null
    }

    fun switchCamera() {
        cameraFront.value = !cameraFront.value
        prefs().edit().putBoolean("camera_front", cameraFront.value).apply()
        // AwarenessCamera.switchCamera() only rebinds while running (it
        // returns false when never started), so flip the lens directly
        // when the camera is not running — the next start uses it.
        if (!AwarenessCamera.switchCamera()) {
            AwarenessCamera.lensFacing =
                if (cameraFront.value) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
        }
    }

    fun setWatchOn(on: Boolean) {
        watchOn.value = on
        if (!on) {
            getApplication<Application>().let { ScreenShareService.stop(it) }
            status.value = "Screen watch stopped."
        }
    }

    /** Called when the MediaProjection consent flow has started sharing. */
    fun onShareStarted() {
        watchOn.value = true
        status.value = "Watching screen — tap Stop any time. The system dialog appears every session."
    }

    /** Asks Gemini Vision what the current shared frame shows (real). */
    fun whatDoYouSee() {
        // FLAG_SECURE detector first: a black frame means the app blocked
        // capture — say so plainly, never guess, never call Vision, never
        // save a note about a screen we could not see.
        if (ScreenShareService.secureBlocked.value) {
            caption.value = ScreenShareService.SECURE_BLOCKED_MESSAGE
            status.value = "This app blocks screen capture, so there is nothing to describe."
            return
        }
        val frame: Bitmap? = ScreenShareService.frame.value
        if (frame == null) {
            error.value = "No screen frame yet — start Screen Watch first (Android will ask for permission)."
            return
        }
        if (busy.value) return
        viewModelScope.launch {
            busy.value = true
            try {
                val scaled = if (frame.width > 900) {
                    Bitmap.createScaledBitmap(frame, 900, (frame.height.toLong() * 900 / frame.width).toInt(), true)
                } else frame
                val baos = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 68, baos)
                val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                val reply = container.ai.vision(
                    "Describe in one short English sentence what is on this phone screen — app name and what is happening. If it is a login, password, OTP or payment screen, say only: I cannot see this screen.",
                    b64,
                )
                caption.value = reply.text
                seenItems.value = (listOf(reply.text) + seenItems.value).take(10)
                // Visual note: TEXT only, saved to Memory (A9) via
                // MemoryStore (source "screen"). Frames never leave the
                // phone; the note syncs as a kind='visual' text row only
                // when the memory-sync switch is on.
                container.memoryStore.addVisualNote("Saw on screen: ${reply.text.take(200)}", source = "screen")
                status.value = "Saved as a visual note in Memory."
            } catch (e: AiException) {
                error.value = e.userMessage
            } catch (e: Exception) {
                error.value = "Could not read the screen: ${e.message?.take(80) ?: "unknown"}"
            } finally {
                busy.value = false
            }
        }
    }

    /**
     * Resolves a display name the user typed to installed package names:
     * an exact package name is used as-is, otherwise every installed app
     * whose label contains the typed text (case-insensitive). Category
     * labels ("Banking apps") match nothing — the banking/finance
     * packages they stand for were seeded from
     * AwarenessMonitor.suggestedNeverWatchPackages on first run.
     */
    private fun resolvePackages(name: String): List<String> {
        val clean = name.trim()
        if (clean.isEmpty()) return emptyList()
        val pm = getApplication<Application>().packageManager
        return try {
            if (clean.contains(".")) {
                pm.getApplicationInfo(clean, 0)
                listOf(clean)
            } else {
                pm.getInstalledApplications(PackageManager.GET_META_DATA)
                    .filter { app ->
                        (pm.getApplicationLabel(app)?.toString()?.contains(clean, ignoreCase = true) == true)
                    }.map { it.packageName }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun syncNeverWatchPackages() {
        AwarenessMonitor.neverWatchPackages = enginePrefs.screenWatchNever()
    }

    fun addNeverWatch(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val list = (neverWatch.value + clean).distinct()
        neverWatch.value = list
        prefs().edit().putString("never_watch", list.joinToString("\n")).apply()
        val pkgs = resolvePackages(clean)
        if (pkgs.isNotEmpty()) {
            enginePrefs.setScreenWatchNever(enginePrefs.screenWatchNever() + pkgs)
            syncNeverWatchPackages()
            status.value = "Added $clean — ${pkgs.size} app${if (pkgs.size > 1) "s" else ""} will pause Awareness and Screen Watch."
        }
    }

    fun removeNeverWatch(name: String) {
        val list = neverWatch.value - name
        neverWatch.value = list
        prefs().edit().putString("never_watch", list.joinToString("\n")).apply()
        val pkgs = resolvePackages(name)
        if (pkgs.isNotEmpty()) {
            enginePrefs.setScreenWatchNever(enginePrefs.screenWatchNever() - pkgs.toSet())
            syncNeverWatchPackages()
        }
    }

    /**
     * "Rasta dikhao": landmark guidance comes from the live call / chat
     * (camera vision + what he tells it). This button opens Google Maps
     * turn-by-turn navigation to the typed destination — the honest
     * supported alternative (APK-DESIGN §5.1: no live turn-by-turn GPS).
     */
    fun openNavigation() {
        val dest = destination.value.trim()
        if (dest.isEmpty()) {
            error.value = "Type a destination first — for example Swabi University."
            return
        }
        val uri = Uri.parse("https://www.google.com/maps/dir/?api=1&destination=${Uri.encode(dest)}")
        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        getApplication<Application>().startActivity(intent)
        status.value = "Opening Google Maps navigation to $dest. The call keeps talking while Maps runs in front."
    }

    fun dismissError() { error.value = null }
}
