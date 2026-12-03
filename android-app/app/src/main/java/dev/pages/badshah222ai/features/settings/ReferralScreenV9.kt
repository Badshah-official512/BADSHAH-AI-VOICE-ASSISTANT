package dev.pages.badshah222ai.features.settings

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Redeem
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.firebase.auth.FirebaseAuth
import dev.pages.badshah222ai.BadshahApp
import dev.pages.badshah222ai.ui.motion.agFloat
import dev.pages.badshah222ai.data.auth.AuthRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

// A20 — Settings: Referral (APK-DESIGN §3).
// WIRED (Fix pass, 2026-12-03): the screen reads the signed-in user's real
// code from the live Cloudflare Worker GET /api/referral and redeems via
// POST /api/referral/attribute (see data/worker/WorkerApi.kt — route shapes
// verified against the staged Worker source AND the live site, which answers
// its own 401 without a token). Migration 031 defines NO RPC and its tables
// are service-role-only, so no SupabaseApi wiring was ever possible — the
// Worker holds the service role. Signed out → "—" + sign-in prompt, never
// a sample code as if it were real.

const val ROUTE_A20_REFERRAL = "a20_referral"

class ReferralViewModelV9(app: Application) : V9SettingsViewModel(app) {
    private val authRepository: AuthRepository = (app as BadshahApp).container.auth
    private val repo: ReferralRepository =
        WorkerReferralRepository(tokenProvider = { authRepository.workerToken() })
    private val auth = FirebaseAuth.getInstance()

    private val _signedIn = MutableStateFlow(auth.currentUser != null)
    val signedIn: StateFlow<Boolean> = _signedIn
    private val _myCode = MutableStateFlow<String?>(null)
    val myCode: StateFlow<String?> = _myCode
    private val _rewards = MutableStateFlow<List<String>>(emptyList())
    val rewards: StateFlow<List<String>> = _rewards
    private val _loading = MutableStateFlow(true)
    val loading: StateFlow<Boolean> = _loading
    val msg = UiMsg()

    init {
        refresh()
    }

    fun refresh() = viewModelScope.launch {
        _loading.value = true
        _signedIn.value = auth.currentUser != null
        if (auth.currentUser == null) {
            _myCode.value = null
            _rewards.value = emptyList()
            _loading.value = false
            return@launch
        }
        // Fix pass (2026-12-03): the real code comes from the live Worker
        // GET /api/referral (WorkerReferralRepository). A null code here
        // means the route answered with an error — the message says why.
        val loaded = repo.load()
        _myCode.value = loaded.code
        _rewards.value = loaded.rewards
        _loading.value = false
        if (_myCode.value == null && loaded.error != null) {
            msg.err(loaded.error)
        }
    }

    fun redeem(code: String) = viewModelScope.launch {
        val clean = code.trim()
        if (clean.isEmpty()) {
            msg.err("Paste a referral code first.")
            return@launch
        }
        val (ok, text) = repo.redeem(clean)
        if (ok) {
            msg.ok(text)
            refresh()
        } else msg.err(text)
    }

    fun copyCode(ctx: Context) {
        val code = _myCode.value ?: return
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("BADSHAH AI referral code", code))
        msg.ok("Code copied.")
    }

    fun shareCode(ctx: Context) {
        val code = _myCode.value ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(
                Intent.EXTRA_TEXT,
                "Join BADSHAH AI with my referral code $code — your AI assistant that talks, creates and builds.",
            )
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(Intent.createChooser(intent, "Share your referral code").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

@Composable
fun ReferralScreenV9(onBack: () -> Unit, vm: ReferralViewModelV9 = viewModel()) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val signedIn by vm.signedIn.collectAsState()
    val code by vm.myCode.collectAsState()
    val rewards by vm.rewards.collectAsState()
    val loading by vm.loading.collectAsState()
    val msg by vm.msg.msg.collectAsState()
    var redeemDraft by remember { mutableStateOf("") }

    V9SettingsScaffold("Referral", onBack) {
        item {
            // Your-code card, gold border, big Baloo 2 code.
            // Antigravity (AG-A17): code card is the screen's hero —
            // slow bob ±4dp, 3.0s.
            Column(
                Modifier
                    .fillMaxWidth()
                    .agFloat(4f)
                    .clip(RoundedCornerShape(20.dp))
                    .border(1.dp, V9Gold2, RoundedCornerShape(20.dp))
                    .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("YOUR REFERRAL CODE", color = V9Mut, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(
                    when {
                        loading -> "…"
                        !signedIn -> "—"
                        code.isNullOrBlank() -> "—"
                        else -> code!!
                    },
                    color = if (code.isNullOrBlank()) V9Mut2 else V9Gold,
                    fontFamily = V9DisplayFamily,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 32.sp,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                when {
                    !signedIn -> Text(
                        "Sign in to see your referral code.",
                        color = V9Mut, fontSize = 13.sp,
                    )
                    code.isNullOrBlank() && !loading -> Text(
                        "Your code could not be loaded. The reason is shown below; reopen this screen to retry.",
                        color = V9Mut, fontSize = 13.sp,
                    )
                    else -> Text("Share it — friends join with your code.", color = V9Mut, fontSize = 13.sp)
                }
                Row(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                    V9OutlineButton("Copy", Modifier.weight(1f).padding(end = 6.dp), enabled = !code.isNullOrBlank(), onClick = { vm.copyCode(ctx) })
                    V9OutlineButton("Share", Modifier.weight(1f).padding(start = 6.dp), enabled = !code.isNullOrBlank(), onClick = { vm.shareCode(ctx) })
                }
                // Copy/Share are disabled until a REAL code exists — they
                // never copy or share a sample or a "—" placeholder.
            }
        }
        item {
            V9SectionLabel("REDEEM A CODE")
            V9Card {
                OutlinedTextField(
                    redeemDraft, { redeemDraft = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Friend's referral code") },
                    leadingIcon = { androidx.compose.material3.Icon(Icons.Default.Redeem, null, tint = V9Blue) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = V9Ink, unfocusedTextColor = V9Ink,
                        focusedBorderColor = V9Blue, unfocusedBorderColor = V9Line2,
                        focusedLabelColor = V9Mut, unfocusedLabelColor = V9Mut,
                    ),
                )
                V9BlueButton("Redeem") { vm.redeem(redeemDraft) }
                msg?.let {
                    Text(it.second, color = if (it.first) V9Green else V9Amber, fontSize = 13.sp)
                }
            }
        }
        item {
            V9SectionLabel("YOUR REWARDS")
            V9Card {
                if (rewards.isEmpty()) {
                    V9Row(Icons.Default.CardGiftcard, "Rewards", "—  No rewards yet")
                    Text(
                        "Rewards earned on your account appear here. Nothing is shown until the account really has one.",
                        color = V9Mut, fontSize = 13.sp,
                    )
                } else {
                    rewards.forEach { r ->
                        V9Row(Icons.Default.CardGiftcard, r, null)
                    }
                }
            }
        }
        item {
            V9SectionLabel("HOW IT WORKS")
            V9Card {
                listOf(
                    "1" to "Share your code — send it to a friend from this screen.",
                    "2" to "Your friend signs up and enters your code on this same screen.",
                    "3" to "You both get the reward — it appears under Your Rewards above.",
                ).forEach { (n, text) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            n, color = V9Gold, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp,
                            modifier = Modifier.padding(end = 12.dp),
                        )
                        Text(text, color = V9Ink, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}
