package dev.pages.badshah222ai.features.chat

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pages.badshah222ai.BadshahApp
import dev.pages.badshah222ai.domain.AiException
import dev.pages.badshah222ai.domain.ChatMessage
import dev.pages.badshah222ai.features.settings.UiMsg
import dev.pages.badshah222ai.features.settings.V9Bg0
import dev.pages.badshah222ai.features.settings.V9BgGradient
import dev.pages.badshah222ai.features.settings.V9Card
import dev.pages.badshah222ai.features.settings.V9Ink
import dev.pages.badshah222ai.features.settings.V9Mut
import dev.pages.badshah222ai.features.settings.V9NoteCard
import dev.pages.badshah222ai.features.settings.V9Panel
import dev.pages.badshah222ai.features.settings.V9BlueButton
import dev.pages.badshah222ai.features.settings.V9BlueGradient
import dev.pages.badshah222ai.features.settings.V9SectionLabel
import dev.pages.badshah222ai.features.settings.V9SettingsScaffold
import dev.pages.badshah222ai.features.v9.V9TopBar
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

// Secret Chat (Feature Gaps pass, 2026-12-03).
//
// Backend (already live, per brief — migration 034 RUN + password set
// 2026-12-03 16:12 PKT; NOT re-run, NOT changed here): the password lives
// ONLY in Supabase (private.secret_chat_credentials, bcrypt) and is
// verified by the `verify_secret_chat_password` RPC via
// SupabaseApi.verifySecretChatPassword(). The password is never stored on
// this phone and never appears in code. A wrong password and a not-yet-set
// password both return false, so the screen cannot tell them apart — it
// says so instead of guessing.
//
// Privacy contract of THIS screen (shown in the UI, not just here):
// messages live ONLY in memory while the chat is unlocked. They are NEVER
// written to ChatStore, NEVER synced to the cloud conversations/messages
// tables, and NEVER appear in Chat History. Locking (or going back) wipes
// them. AiRepository.chat() still records anonymous usage counts
// (provider/model/token counts only, no message text) like every chat.

const val ROUTE_SECRET_CHAT = "secret_chat"

class SecretChatViewModelV9(app: Application) : AndroidViewModel(app) {
    private val container = (app as BadshahApp).container

    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked
    private val _verifying = MutableStateFlow(false)
    val verifying: StateFlow<Boolean> = _verifying
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    val msg = UiMsg()

    /** Check the entered password against Supabase. Never stores it. */
    fun unlock(password: String) {
        if (password.isBlank()) {
            msg.err("Enter the Secret Chat password.")
            return
        }
        if (_verifying.value) return
        viewModelScope.launch {
            _verifying.value = true
            val ok = runCatching { container.cloud.verifySecretChatPassword(password) }.getOrDefault(false)
            _verifying.value = false
            if (ok) {
                _unlocked.value = true
                msg.clear()
            } else {
                msg.err("Wrong password — or the Secret Chat password has not been set yet. The chat stays locked.")
            }
        }
    }

    /** Lock now: wipes the in-memory messages immediately. */
    fun lock() {
        _unlocked.value = false
        _messages.value = emptyList()
        _busy.value = false
        msg.clear()
    }

    /** Send one turn. Messages stay in memory only — never saved, never synced. */
    fun send(text: String) {
        val t = text.trim()
        if (t.isEmpty() || _busy.value || !_unlocked.value) return
        viewModelScope.launch {
            _busy.value = true
            _messages.value = _messages.value + ChatMessage("user", t)
            try {
                val reply = container.ai.chat(_messages.value)
                _messages.value = _messages.value + ChatMessage("assistant", reply.text)
            } catch (e: AiException) {
                _messages.value = _messages.value + ChatMessage("assistant", e.userMessage)
            } catch (e: Exception) {
                _messages.value = _messages.value + ChatMessage("assistant", "Something went wrong. Please try again.")
            } finally {
                _busy.value = false
            }
        }
    }
}

@Composable
fun SecretChatScreenV9(onBack: () -> Unit, vm: SecretChatViewModelV9 = viewModel()) {
    val unlocked by vm.unlocked.collectAsState()
    if (!unlocked) {
        SecretChatLockScreen(onBack, vm)
        return
    }
    SecretChatConversation(onBack, vm)
}

@Composable
private fun SecretChatLockScreen(onBack: () -> Unit, vm: SecretChatViewModelV9) {
    val verifying by vm.verifying.collectAsState()
    val msg by vm.msg.msg.collectAsState()
    var password by remember { mutableStateOf("") }

    // Back from the lock screen never unlocks anything — there is nothing to wipe yet.
    V9SettingsScaffold("Secret Chat", onBack) {
        item {
            V9SectionLabel("PASSWORD PROTECTED")
            V9Card {
                Text(
                    "Secret Chat is locked with a password. Enter it to open a private chat.",
                    color = V9Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                )
                OutlinedTextField(
                    password, { password = it },
                    label = { Text("Secret Chat password") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = V9Ink, unfocusedTextColor = V9Ink,
                        focusedBorderColor = V9Ink, unfocusedBorderColor = V9Mut,
                        cursorColor = V9Ink,
                    ),
                )
                V9BlueButton(if (verifying) "Checking…" else "Unlock Secret Chat", enabled = !verifying) {
                    vm.unlock(password)
                    password = ""
                }
                msg?.let {
                    Text(it.second, color = if (it.first) V9Ink else Color(0xFFF59E0B), fontSize = 13.sp)
                }
            }
        }
        item {
            V9NoteCard(
                "The password is checked in Supabase — it is never stored on this phone and never appears in the app. " +
                    "If the password was never set, unlocking stays unavailable.",
            )
        }
        item {
            V9NoteCard(
                "Private by design: messages in Secret Chat are kept in memory only. They are never saved to chat history, " +
                    "never synced to the cloud, and are wiped the moment you lock the chat or go back.",
            )
        }
    }
}

@Composable
private fun SecretChatConversation(onBack: () -> Unit, vm: SecretChatViewModelV9) {
    val messages by vm.messages.collectAsState()
    val busy by vm.busy.collectAsState()
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    Column(
        Modifier
            .fillMaxSize()
            .background(V9BgGradient)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        V9TopBar("Secret Chat", onBack = { vm.lock(); onBack() }) {
            IconButton({ vm.lock() }) {
                Icon(Icons.Default.Lock, "Lock Secret Chat", tint = V9Ink)
            }
        }
        Text(
            "Private chat — messages are kept in memory only and wiped when you lock or leave. They never appear in Chat History.",
            color = V9Mut, fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        LazyColumn(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (messages.isEmpty()) {
                item {
                    Text(
                        "Unlocked. Say anything — this conversation exists only here, only now.",
                        color = V9Mut, fontSize = 14.sp,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                }
            }
            items(messages) { m ->
                val isUser = m.role == "user"
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .then(if (isUser) Modifier.background(V9BlueGradient) else Modifier.background(V9Panel))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Text(m.content, color = if (isUser) Color.White else V9Ink, fontSize = 15.sp)
                    }
                }
            }
            if (busy) {
                item { Text("Thinking…", color = V9Mut, fontSize = 13.sp) }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                input, { input = it },
                placeholder = { Text("Message privately…") },
                singleLine = true,
                modifier = Modifier.weight(1f),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = V9Ink, unfocusedTextColor = V9Ink,
                    focusedBorderColor = V9Mut, unfocusedBorderColor = V9Mut,
                    cursorColor = V9Ink,
                ),
            )
            FilledIconButton(
                {
                    vm.send(input)
                    input = ""
                },
                enabled = !busy && input.isNotBlank(),
                modifier = Modifier.padding(start = 8.dp),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = V9Panel),
            ) {
                Icon(Icons.Default.Send, "Send", tint = V9Ink)
            }
        }
    }
}
