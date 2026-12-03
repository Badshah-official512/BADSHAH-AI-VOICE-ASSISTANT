package dev.pages.badshah222ai.features.settings

import android.content.Context
import android.os.Build
import com.google.firebase.auth.FirebaseAuth
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A18 — Active sessions (Feature Gaps pass, 2026-12-03).
 *
 * Honest scope, stated in the UI as well as here: Firebase Auth on the
 * client has NO API to list other devices' sessions and NO API to revoke
 * another device's refresh tokens — that is Admin-SDK-only
 * (`revokeRefreshTokens`), i.e. a Cloud Function / server endpoint that
 * does not exist yet. So this store records and shows what the phone CAN
 * truthfully know — THIS device's session — and never invents other
 * devices. The "other devices" section of the screen says exactly what
 * server support is still missing instead of showing a fake list.
 */
data class ActiveSession(
    val deviceLabel: String,
    val email: String,
    val provider: String,
    /** When this account first signed in on this device (Firebase metadata, else first record). Null when unknown. */
    val signedInSinceMs: Long?,
    /** Last activity seen for this device's session. */
    val lastActiveMs: Long,
    val isCurrent: Boolean = true,
)

class ActiveSessionStore(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("badshah_sessions", Context.MODE_PRIVATE)

    /** Record this device's session (first-seen kept, last-seen updated). Call when the session screen opens. */
    fun recordThisDevice() {
        val now = System.currentTimeMillis()
        prefs.edit().apply {
            if (!prefs.contains("first_seen")) putLong("first_seen", now)
            putLong("last_seen", now)
        }.apply()
    }

    /** The current device's session, or null when signed out. */
    fun currentSession(auth: FirebaseAuth): ActiveSession? {
        val user = auth.currentUser ?: return null
        val meta = user.metadata
        val firstSeen = prefs.getLong("first_seen", 0L).takeIf { it > 0 }
        val lastSeen = prefs.getLong("last_seen", 0L).takeIf { it > 0 }
        val providerId = user.providerData.firstOrNull { it.providerId != "firebase" }?.providerId ?: ""
        return ActiveSession(
            deviceLabel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            email = user.email ?: "",
            provider = providerLabel(providerId),
            signedInSinceMs = meta?.creationTimestamp?.takeIf { it > 0 } ?: firstSeen,
            lastActiveMs = maxOf(meta?.lastSignInTimestamp ?: 0L, lastSeen ?: 0L, firstSeen ?: 0L)
                .takeIf { it > 0 } ?: System.currentTimeMillis(),
            isCurrent = true,
        )
    }

    private fun providerLabel(providerId: String): String = when (providerId) {
        "google.com" -> "Google"
        "password" -> "Email & password"
        "phone" -> "Phone"
        "" -> "BADSHAH AI account"
        else -> providerId
    }
}

fun formatSessionTime(epochMs: Long?): String {
    if (epochMs == null || epochMs <= 0L) return "Unknown"
    return SimpleDateFormat("d MMM yyyy, HH:mm", Locale.ENGLISH).format(Date(epochMs))
}
