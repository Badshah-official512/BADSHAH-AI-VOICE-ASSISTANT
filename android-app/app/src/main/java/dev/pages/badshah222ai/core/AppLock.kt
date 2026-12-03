package dev.pages.badshah222ai.core

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.MessageDigest

/**
 * v9.0 Integration (Team A) — A18 App Lock enrolment: PIN + fingerprint.
 *
 * PIN: a 4–8 digit code, stored ONLY as a SHA-256 hex digest in the
 * encrypted SecureStore ([SecureStore.lockPinHash]) — the plain PIN is
 * never stored, never logged. Verification hashes the entered PIN and
 * compares digests in constant time.
 *
 * Fingerprint: Android's BiometricPrompt (BIOMETRIC_STRONG). "Enrolment"
 * here means: the device HAS a biometric enrolled AND the user passes one
 * BiometricPrompt challenge from this screen, after which the choice is
 * persisted ([V9Prefs.biometricEnrolled] lives in the settings prefs —
 * see V9SettingsPrefs). BiometricPrompt itself never hands the app a
 * fingerprint image or template; the system checks it and only returns
 * success / failure. If the device has no biometric enrolled, the prompt
 * cannot run and the screen says so honestly.
 *
 * The launch gate itself (asking for the lock when the app opens) lives
 * in AppNav ([V9LockScreen]) and uses [verifyPin] / [authenticate].
 * This file only enrols and verifies — it never decides policy.
 */
object AppLock {
    private const val MIN_PIN = 4
    private const val MAX_PIN = 8

    fun isPinValid(pin: String): Boolean =
        pin.length in MIN_PIN..MAX_PIN && pin.all { it.isDigit() }

    private fun sha256Hex(pin: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(pin.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /** Stores the PIN (as a hash). Returns false when the PIN is not 4–8 digits. */
    fun setPin(store: SecureStore, pin: String): Boolean {
        if (!isPinValid(pin)) return false
        store.lockPinHash = sha256Hex(pin)
        return true
    }

    /** True when a PIN is enrolled. */
    fun hasPin(store: SecureStore): Boolean = !store.lockPinHash.isNullOrBlank()

    /** Checks an entered PIN against the stored hash. False when no PIN is set. */
    fun verifyPin(store: SecureStore, pin: String): Boolean {
        val saved = store.lockPinHash ?: return false
        if (!isPinValid(pin)) return false
        val entered = sha256Hex(pin)
        // Constant-time comparison (same length, no early exit on mismatch).
        if (entered.length != saved.length) return false
        var diff = 0
        for (i in entered.indices) diff = diff or (entered[i].code xor saved[i].code)
        return diff == 0
    }

    /** Clears the enrolled PIN (e.g. when the user switches to fingerprint). */
    fun clearPin(store: SecureStore) {
        store.lockPinHash = null
    }

    /** Whether this device can run a strong-biometric prompt at all. */
    fun biometricAvailable(ctx: android.content.Context): Boolean {
        val mgr = BiometricManager.from(ctx)
        return mgr.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS
    }

    /** Human-readable reason when a biometric prompt cannot run. */
    fun biometricUnavailableReason(ctx: android.content.Context): String = when (
        BiometricManager.from(ctx).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
    ) {
        BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> "This phone has no fingerprint sensor."
        BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> "The fingerprint sensor is not available right now."
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> "No fingerprint is enrolled on this phone — add one in Android Settings first."
        BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED -> "The fingerprint sensor needs a security update first."
        else -> "Fingerprint unlock is not available on this phone."
    }

    /**
     * Runs one BiometricPrompt challenge. [onResult] gets (true, null) on
     * success, (false, reason) otherwise. Must be called with a
     * FragmentActivity (MainActivity is one).
     */
    fun authenticate(activity: FragmentActivity, title: String, onResult: (Boolean, String?) -> Unit) {
        if (!biometricAvailable(activity)) {
            onResult(false, biometricUnavailableReason(activity))
            return
        }
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onResult(true, null)
                }

                override fun onAuthenticationFailed() {
                    // A failed attempt (wrong finger) — the prompt stays open
                    // for another try; only report it, do not finish.
                    onResult(false, "That fingerprint did not match — try again.")
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onResult(false, errString.toString())
                }
            },
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle("BADSHAH AI")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .setNegativeButtonText("Cancel")
                .build(),
        )
    }
}
