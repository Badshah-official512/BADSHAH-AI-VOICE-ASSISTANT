package dev.pages.badshah222ai.features.auth

import android.app.Activity
import android.app.Application
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import dev.pages.badshah222ai.BadshahApp
import dev.pages.badshah222ai.R
import dev.pages.badshah222ai.features.settings.V9Prefs
import dev.pages.badshah222ai.features.v9.V9
import dev.pages.badshah222ai.features.v9.V9BodyFamily
import dev.pages.badshah222ai.features.v9.V9DisplayFamily
import dev.pages.badshah222ai.ui.motion.agDrift
import dev.pages.badshah222ai.ui.motion.agFloat
import dev.pages.badshah222ai.ui.motion.agLift
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Session state shared by the whole app: who is signed in, whether cloud sync works, blocked / maintenance flags. */
class SessionViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as BadshahApp).container
    val auth = c.auth
    private val _user = MutableStateFlow<FirebaseUser?>(auth.current); val user: StateFlow<FirebaseUser?> = _user
    private val _loading = MutableStateFlow(false); val loading: StateFlow<Boolean> = _loading
    private val _error = MutableStateFlow<String?>(null); val error: StateFlow<String?> = _error
    private val _info = MutableStateFlow<String?>(null); val info: StateFlow<String?> = _info
    private val _blocked = MutableStateFlow(false); val blocked: StateFlow<Boolean> = _blocked
    private val _cloudReady = MutableStateFlow(false); val cloudReady: StateFlow<Boolean> = _cloudReady
    private val _maintenance = MutableStateFlow<String?>(null); val maintenance: StateFlow<String?> = _maintenance
    private val _announcements = MutableStateFlow<List<Pair<String, String>>>(emptyList()); val announcements: StateFlow<List<Pair<String, String>>> = _announcements

    init {
        viewModelScope.launch { auth.userFlow.collect { u -> _user.value = u; if (u != null) bootstrap(false) else { _blocked.value = false; _cloudReady.value = false } } }
    }

    /** After sign-in: stamp token claim, register the profile, record the login. Never blocks local use if it fails. */
    fun bootstrap(isNew: Boolean) = viewModelScope.launch {
        val u = auth.current ?: return@launch
        _maintenance.value = c.cloud.maintenanceMessage()
        val token = auth.supabaseToken()
        _cloudReady.value = token != null
        if (token == null) return@launch
        runCatching {
            _blocked.value = c.cloud.touchProfile(u.email, u.displayName, u.photoUrl?.toString())
            c.cloud.recordLogin(auth.providerId(), if (isNew) "register" else "login")
            _announcements.value = c.cloud.announcements()
        }
    }

    private fun friendly(e: Throwable): String = when {
        e is FirebaseNetworkException -> "No internet connection."
        e is FirebaseAuthException -> when (e.errorCode) {
            "ERROR_INVALID_CREDENTIAL", "ERROR_WRONG_PASSWORD", "ERROR_USER_NOT_FOUND", "ERROR_INVALID_LOGIN_CREDENTIALS" -> "Wrong email or password."
            "ERROR_EMAIL_ALREADY_IN_USE" -> "This email already has an account. Sign in instead."
            "ERROR_WEAK_PASSWORD" -> "Choose a stronger password (at least 6 characters)."
            "ERROR_INVALID_EMAIL" -> "That email address does not look right."
            "ERROR_USER_DISABLED" -> "This account has been disabled."
            "ERROR_TOO_MANY_REQUESTS" -> "Too many attempts. Wait a few minutes and try again."
            else -> "Sign-in failed (${e.errorCode})."
        }
        e is GetCredentialCancellationException -> "Google sign-in was cancelled."
        e is NoCredentialException -> "No Google account found on this phone. Add one in Settings > Accounts."
        e is GetCredentialException -> "Google sign-in failed. Make sure Google Play services is up to date."
        else -> "Something went wrong. Please try again."
    }

    private fun run(block: suspend () -> Unit) { viewModelScope.launch { _loading.value = true; _error.value = null; try { block() } catch (e: Exception) { _error.value = friendly(e) } finally { _loading.value = false } } }
    fun signIn(email: String, pw: String) = run { auth.signInEmail(email, pw) }
    fun register(email: String, pw: String) = run { auth.registerEmail(email, pw); bootstrap(true) }
    fun google(activity: Activity) = run { val (_, isNew) = auth.signInGoogle(activity); bootstrap(isNew) }
    fun reset(email: String) = run { if (email.isBlank()) throw IllegalArgumentException(); auth.sendPasswordReset(email); _info.value = "Password reset email sent (if the account exists)." }
    fun signOut() { c.tts.stop(); auth.signOut() }
    fun clearMessages() { _error.value = null; _info.value = null }
}

// ============================================================================
// Login screen — neomorphic White / Black / Blue (LOGIN-DESIGN.md, 2026-12-03).
// DESIGN ONLY: only composable layout, colours, shapes, icons and static
// strings change here. SessionViewModel + AuthRepository are untouched.
// QA-FIX F7 (2026-12-03): colours come from the SHARED V9 tokens
// (features/v9/V9Theme.kt — the same tokens every screen reads) and the
// dark-mode toggle writes the SHARED V9Prefs.darkMode store (the same
// store MainActivity collects into BadshahTheme and the A15 Appearance
// toggle writes). The old local LoginPalette + "badshah_auth" /
// "login_dark_mode" prefs are DELETED: toggling dark here flips the whole
// app theme, and toggling it in Settings flips this screen too — one
// store, one set of tokens, no second source of truth.
// NO BLUR anywhere. English-only UI. The "Ask BADSHAH AI" pill is not here.
// ============================================================================

/**
 * Login palette, backed 1:1 by the shared V9 tokens — same property names
 * as the old local LoginPalette, so every use site below is unchanged.
 * All values are getters over V9's state-backed vars, so this screen
 * re-composes when BadshahTheme flips the mode. One deliberate
 * approximation: the decorative circles used LoginLight.circleFill
 * #D8E4FA, for which V9 has no token — they now use V9.Panel2 (#EDF2FC
 * light, #141D33 dark = the old dark value exactly). Circles only; every
 * other value is the exact V2 token (light §1.1 / dark §1.2).
 */
private object LoginV9 {
    val bgTop: Color get() = V9.Bg0
    val bgBottom: Color get() = V9.Bg1
    val surface: Color get() = V9.Panel
    val surfaceSoft: Color get() = V9.Panel2
    val ink: Color get() = V9.Ink
    val muted: Color get() = V9.Mut
    val placeholder: Color get() = V9.Mut2
    val line: Color get() = V9.Line
    val circleFill: Color get() = V9.Panel2
    val raisedShadow: Color get() = V9.ShadowDark
    val raisedHighlight: Color get() = V9.ShadowLight
    val blue: Color get() = V9.Blue
    val blueBright: Color get() = V9.BlueBright
    val blueDeep: Color get() = V9.BlueDeep
    val link: Color get() = V9.LinkBlue
    val checkbox: Color get() = V9.CheckboxBlue
    val error: Color get() = V9.ErrorRed
    val success: Color get() = V9.Green
    val buttonGlow: Color get() = V9.Blue.copy(alpha = 0.45f)
    val focusRing: Color get() = V9.Blue.copy(alpha = 0.18f)
    val errorRing: Color get() = V9.ErrorRed.copy(alpha = 0.15f)
    val arrowCircle: Color get() = Color.White.copy(alpha = 0.22f)
    /** Pin gradient: linear-gradient(135deg,#3090FC,#1D5DDF 55%,#1343A7). */
    val blueGradient: Brush get() = V9.BlueGradient
    val bgGradient: Brush get() = V9.BgGradient
}

@Composable
fun AuthScreen(vm: SessionViewModel, activity: Activity) {
    val ctx = LocalContext.current
    // QA-FIX F7: the SHARED dark-mode store (V9Prefs.darkMode, file
    // "badshah_v9_settings") — the same store MainActivity collects into
    // BadshahTheme and A15 writes. Writing it here re-themes the whole
    // app (MainActivity → BadshahTheme → V9.applyMode → V9 tokens);
    // flipping it in Settings re-themes this screen the same way.
    val v9prefs = remember { V9Prefs(ctx.applicationContext as Application) }
    val darkMode by v9prefs.darkModeFlow.collectAsState()
    val p = LoginV9
    var register by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var pwVisible by remember { mutableStateOf(false) }
    // O-2 (LOGIN-DESIGN.md): the box renders checked, as in the pin, and
    // toggles visually. Firebase Auth persists the session on the device by
    // default, so a checked box matches today's behaviour and needs NO logic
    // change. An unchecked box has NO "forget on close" behaviour in this
    // build — the box must not be presented as doing something it does not.
    var rememberMe by rememberSaveable { mutableStateOf(true) }
    val loading by vm.loading.collectAsState()
    val error by vm.error.collectAsState()
    val info by vm.info.collectAsState()
    val canSubmit = !loading && email.isNotBlank() && pw.length >= 6
    fun submit() {
        vm.clearMessages()
        if (register) vm.register(email, pw) else vm.signIn(email, pw)
    }

    Box(Modifier.fillMaxSize().background(p.bgGradient)) {
        // Soft decorative circles (pin): flat solid fills behind content.
        // Antigravity (AG-A22): slow drift ±8dp, 6.0s, phased.
        Box(Modifier.offset(x = (-110).dp, y = (-110).dp).size(280.dp).clip(CircleShape).background(p.circleFill).agDrift(8f))
        Box(Modifier.align(Alignment.BottomEnd).offset(x = 110.dp, y = 110.dp).size(280.dp).clip(CircleShape).background(p.circleFill).agDrift(8f, delayMs = 2000))
        Box(Modifier.align(Alignment.CenterEnd).offset(x = 140.dp, y = (-40).dp).size(120.dp).clip(CircleShape).background(p.circleFill).agDrift(8f, delayMs = 4000))

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 1. Dark-mode toggle, top-right (44x44 touch target).
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
                Box(
                    Modifier
                        .size(44.dp)
                        .shadow(4.dp, RoundedCornerShape(14.dp), ambientColor = p.raisedShadow, spotColor = p.raisedHighlight)
                        .clip(RoundedCornerShape(14.dp))
                        .background(p.surface)
                        .clickable {
                            // QA-FIX F7: writes the SHARED store — the
                            // whole app (not just this screen) flips.
                            v9prefs.darkMode = !darkMode
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (darkMode) Icons.Default.LightMode else Icons.Default.DarkMode,
                        if (darkMode) "Switch to light mode" else "Switch to dark mode",
                        tint = p.ink, modifier = Modifier.size(20.dp),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // 2. Logo tile (96dp): white raised surface, ribbon-B inside.
            // The logo file keeps its own black field — do NOT strip it.
            // Antigravity (AG-A22/P2): logo tile slow float ±6dp, 3.0s.
            Box(
                Modifier
                    .size(96.dp)
                    .agFloat(6f)
                    .shadow(8.dp, RoundedCornerShape(28.dp), ambientColor = p.raisedShadow, spotColor = p.raisedHighlight)
                    .clip(RoundedCornerShape(28.dp))
                    .background(p.surface),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painterResource(R.drawable.ic_launcher_fg), "BADSHAH AI logo",
                    Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)),
                    contentScale = ContentScale.Crop,
                )
            }

            // 3-4. Headings.
            Spacer(Modifier.height(20.dp))
            Text(
                "Welcome Back",
                fontFamily = V9DisplayFamily, fontWeight = FontWeight.ExtraBold,
                fontSize = 30.sp, color = p.ink, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Sign in to continue",
                fontFamily = V9BodyFamily, fontWeight = FontWeight.Normal,
                fontSize = 14.sp, letterSpacing = 2.52.sp, color = p.muted,
                textAlign = TextAlign.Center,
            )

            // 5-6. Pill inputs.
            Spacer(Modifier.height(28.dp))
            LoginPillField(
                value = email,
                onValueChange = { email = it },
                placeholder = "Email",
                leadingIcon = Icons.Default.Person,
                leadingDescription = "Email",
                isError = error != null && email.isBlank(),
                enabled = !loading,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                palette = p,
            )
            Spacer(Modifier.height(12.dp))
            LoginPillField(
                value = pw,
                onValueChange = { pw = it },
                placeholder = "Password",
                leadingIcon = Icons.Default.Lock,
                leadingDescription = "Password",
                isError = error != null,
                enabled = !loading,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (canSubmit) submit() }),
                visualTransformation = if (pwVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailing = {
                    IconButton(
                        onClick = { pwVisible = !pwVisible },
                        enabled = !loading,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(
                            if (pwVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                            if (pwVisible) "Hide password" else "Show password",
                            tint = p.muted, modifier = Modifier.size(20.dp),
                        )
                    }
                },
                palette = p,
            )

            // 7. Error / info line — reserved 18dp so the layout never jumps.
            Box(Modifier.fillMaxWidth().heightIn(min = 18.dp).padding(top = 8.dp)) {
                when {
                    error != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Error, "Error", tint = p.error, modifier = Modifier.size(16.dp))
                        Text(error!!, color = p.ink, fontSize = 13.5.sp, modifier = Modifier.padding(start = 6.dp))
                    }
                    info != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CheckCircle, "Done", tint = p.success, modifier = Modifier.size(16.dp))
                        Text(info!!, color = p.ink, fontSize = 13.5.sp, modifier = Modifier.padding(start = 6.dp))
                    }
                }
            }

            // 8. Remember Me + Forgot Password? (Forgot is sign-in mode only,
            // as before — the reset flow has no register-mode meaning.)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                    ) { rememberMe = !rememberMe },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(22.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (rememberMe) p.checkbox else p.surface)
                            .border(1.dp, if (rememberMe) p.checkbox else p.line, RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (rememberMe) Icon(Icons.Default.Check, "Remember me", tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                    Text(
                        "Remember Me", color = p.ink, fontFamily = V9BodyFamily,
                        fontWeight = FontWeight.Medium, fontSize = 15.sp,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                if (!register) {
                    Text(
                        "Forgot Password?",
                        color = p.link, fontFamily = V9BodyFamily,
                        fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                        modifier = Modifier.clickable(
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() },
                        ) { vm.clearMessages(); vm.reset(email) },
                    )
                }
            }

            // 9. Login button — wide pill, blue gradient, arrow circle.
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = { submit() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .agLift()
                    .then(
                        if (canSubmit) Modifier.shadow(
                            12.dp, RoundedCornerShape(50),
                            ambientColor = p.buttonGlow, spotColor = p.buttonGlow,
                        ) else Modifier,
                    ),
                enabled = canSubmit,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    contentColor = Color.White,
                    disabledContentColor = p.placeholder,
                ),
                contentPadding = PaddingValues(0.dp),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .then(
                            if (canSubmit) Modifier.background(p.blueGradient, RoundedCornerShape(50))
                            else Modifier.background(p.surfaceSoft, RoundedCornerShape(50))
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (register) "Create account" else "Login",
                        fontFamily = V9BodyFamily, fontWeight = FontWeight.Bold, fontSize = 17.sp,
                        color = if (canSubmit) Color.White else p.placeholder,
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(end = 8.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (loading) {
                            CircularProgressIndicator(
                                Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp,
                            )
                        } else if (canSubmit) {
                            Box(
                                Modifier.size(36.dp).clip(CircleShape).background(p.arrowCircle),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, "Continue", tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }

            // 10. OR CONTINUE WITH divider.
            Spacer(Modifier.height(24.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(1.dp).background(p.line))
                Text(
                    "OR CONTINUE WITH",
                    color = p.muted, fontFamily = V9BodyFamily, fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp, letterSpacing = 2.64.sp,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                Box(Modifier.weight(1f).height(1.dp).background(p.line))
            }

            // 11. Google tile — Google ONLY (Discord/Facebook are not
            // configured; showing them would be fake UI).
            Spacer(Modifier.height(20.dp))
            Box(
                Modifier
                    .size(72.dp)
                    .agLift(2f)
                    .shadow(6.dp, RoundedCornerShape(24.dp), ambientColor = p.raisedShadow, spotColor = p.raisedHighlight)
                    .clip(RoundedCornerShape(24.dp))
                    .background(p.surface)
                    .clickable(enabled = !loading) { vm.clearMessages(); vm.google(activity) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_google_g), "Continue with Google",
                    modifier = Modifier.size(32.dp), tint = Color.Unspecified,
                )
            }

            // 12. Sign-up link (small, below the social row).
            Spacer(Modifier.height(20.dp))
            Row(
                Modifier.clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                ) { register = !register; vm.clearMessages() },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (register) "Already have an account? " else "Don't have an account? ",
                    color = p.muted, fontFamily = V9BodyFamily, fontSize = 15.sp,
                )
                Text(
                    if (register) "Sign in" else "Create an account",
                    color = p.link, fontFamily = V9BodyFamily,
                    fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                )
            }

            // 13. Footer line + the kept keys note.
            Spacer(Modifier.height(28.dp))
            Text(
                "DREAM • CREATE • ACHIEVE",
                color = p.muted, fontFamily = V9BodyFamily, fontWeight = FontWeight.Normal,
                fontSize = 12.sp, letterSpacing = 2.16.sp, textAlign = TextAlign.Center,
            )
            Text(
                "Your AI keys stay on this phone, encrypted. BADSHAH AI has no shared key.",
                color = p.placeholder, fontFamily = V9BodyFamily,
                fontSize = 12.sp, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp, bottom = 24.dp),
            )
        }
    }
}

/** Pill input (§3.1): 52dp high, radius 999px, white surface, 20dp leading
 *  icon, placeholder in --wb-placeholder, blue focus ring, red error ring.
 *  The focus ring is the border colour + a soft shadow (OutlinedTextField
 *  cannot draw the spec's 3px outer ring directly). */
@Composable
private fun LoginPillField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    leadingIcon: ImageVector,
    leadingDescription: String,
    isError: Boolean,
    enabled: Boolean,
    keyboardOptions: KeyboardOptions,
    palette: LoginV9,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailing: @Composable (() -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .shadow(
                if (focused) 6.dp else 4.dp,
                RoundedCornerShape(50),
                ambientColor = palette.raisedShadow,
                spotColor = palette.raisedHighlight,
            )
            .onFocusChanged { focused = it.isFocused },
        placeholder = {
            Text(placeholder, color = palette.placeholder, fontFamily = V9BodyFamily, fontSize = 16.sp)
        },
        leadingIcon = {
            Icon(leadingIcon, leadingDescription, tint = if (isError) palette.error else palette.ink, modifier = Modifier.size(20.dp))
        },
        trailingIcon = trailing,
        singleLine = true,
        enabled = enabled,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        shape = RoundedCornerShape(50),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = palette.surface,
            unfocusedContainerColor = palette.surface,
            disabledContainerColor = palette.surfaceSoft,
            focusedBorderColor = if (isError) palette.error else palette.blue,
            unfocusedBorderColor = palette.line,
            errorBorderColor = palette.error,
            disabledBorderColor = palette.line,
            focusedTextColor = palette.ink,
            unfocusedTextColor = palette.ink,
            disabledTextColor = palette.placeholder,
            cursorColor = palette.blue,
            focusedLeadingIconColor = palette.ink,
            unfocusedLeadingIconColor = palette.ink,
            focusedTrailingIconColor = palette.muted,
            unfocusedTrailingIconColor = palette.muted,
            focusedPlaceholderColor = palette.placeholder,
            unfocusedPlaceholderColor = palette.placeholder,
        ),
    )
}
