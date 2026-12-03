package dev.pages.badshah222ai.features.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import dev.pages.badshah222ai.BadshahApp
import dev.pages.badshah222ai.core.AppLock

/**
 * v9.0 Integration (Team A) — the App Lock gate (A18).
 *
 * Shown by AppNav before the nav graph whenever App Lock is ON with an
 * enrolled method (PIN set, or fingerprint enrolled). The user unlocks
 * once per AppNav lifetime; the app does not ask again until it is
 * relaunched. "Sign out" is always available so a user who cannot unlock
 * is never trapped on this screen.
 *
 * PIN: checked against the SHA-256 digest in SecureStore (AppLock) — the
 * plain PIN is never compared or stored. Fingerprint: one BiometricPrompt
 * challenge (BIOMETRIC_STRONG); the system checks the print and only
 * returns success / failure. Neither method is biometric-grade identity
 * on its own — the PIN is the real lock, the fingerprint is a convenience
 * unlock (APK-DESIGN §8). The prompt is started by an explicit tap, not
 * automatically (BiometricPrompt needs a resumed activity).
 */
@Composable
fun V9LockScreen(method: String, onUnlocked: () -> Unit, onSignOut: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as BadshahApp
    val store = app.container.store
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    // Wave 2 (A3): verticalScroll + imePadding, same as AuthScreen
    // (AuthScreen.kt:240-243). Without them the PIN field / Unlock button
    // could sit under the keyboard on short phones. The scroll lives on an
    // INNER Column so the outer Column keeps Arrangement.Center — putting
    // verticalScroll on the outer Column would give it infinite height
    // constraints and lose the vertical centring on tall phones.
    Column(
        Modifier
            .fillMaxSize()
            .background(V9BgGradient)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
        Text("BADSHAH AI", color = V9Ink, fontFamily = V9DisplayFamily, fontWeight = FontWeight.ExtraBold, fontSize = 28.sp)
        Text(
            "Locked — unlock to continue",
            color = V9Mut, fontSize = 14.sp,
            modifier = Modifier.padding(top = 8.dp),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        when (method) {
            "pin" -> {
                OutlinedTextField(
                    pin, { pin = it.filter { c -> c.isDigit() }.take(8) },
                    Modifier.fillMaxWidth(),
                    placeholder = { Text("Enter your PIN", color = V9Mut2) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = V9Panel, unfocusedContainerColor = V9Panel,
                        focusedBorderColor = V9Line2, unfocusedBorderColor = V9Line,
                        focusedTextColor = V9Ink, unfocusedTextColor = V9Ink, cursorColor = V9Blue,
                    ),
                )
                Spacer(Modifier.height(12.dp))
                V9BlueButton("Unlock") {
                    if (AppLock.verifyPin(store, pin)) onUnlocked()
                    else error = "Wrong PIN — try again."
                }
            }
            "fingerprint" -> {
                V9BlueButton("Unlock with fingerprint") {
                    val activity = ctx as? FragmentActivity
                    if (activity == null) {
                        error = "Fingerprint unlock needs the app activity — try the PIN instead."
                    } else {
                        AppLock.authenticate(activity, "Unlock BADSHAH AI") { ok, reason ->
                            if (ok) onUnlocked() else error = reason ?: "Fingerprint did not match."
                        }
                    }
                }
            }
            else -> {
                Text(
                    "App Lock is on but no lock method is enrolled. Turn the lock off in Settings, or sign out.",
                    color = V9Amber, fontSize = 14.sp, textAlign = TextAlign.Center,
                )
            }
        }
        error?.let {
            Text(it, color = V9Amber, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp), textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(20.dp))
        V9OutlineButton("Sign out") { onSignOut() }
        }
    }
}
