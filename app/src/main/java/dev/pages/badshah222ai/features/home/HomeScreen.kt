package dev.pages.badshah222ai.features.home

// Fix-2 (2026-12-03, N2): the dead v8.0 HomeScreen composable + its helpers
// (HeroPortrait, QuickCard, Banner, stateLabel) were deleted from this file —
// zero callers; AppNav A1 uses ChatScreenV9. The LIVE HomeViewModel stays
// here (ChatScreenV9 + ChatScreen use it), as does ActionDialogs. The v8.0
// girl-face switch is gone with them (APK-DESIGN §5).

import android.app.Application
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pages.badshah222ai.BadshahApp
import dev.pages.badshah222ai.data.phone.PhoneResult
import dev.pages.badshah222ai.data.ai.*
import dev.pages.badshah222ai.domain.*
import dev.pages.badshah222ai.ui.character.CharState
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as BadshahApp).container
    private val uid get() = c.auth.current?.uid.orEmpty()

    val messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    val partial = MutableStateFlow("")
    val status = MutableStateFlow("Tap the orb and speak, or type below.")
    val pending = MutableStateFlow<PhoneAction?>(null)        // waiting for user confirmation (calls / messages)
    val needPermission = MutableStateFlow<Pair<String, String>?>(null)
    val pickContact = MutableStateFlow(false)
    val working = MutableStateFlow(false)
    val emotion = MutableStateFlow(Emotions.fromId("warm"))
    val lowPower get() = c.store.lowPower
    // Fix-2 (2026-12-03, N2): the v8.0 girl-face switch lived here and is
    // deleted with the dead HomeScreen/VoiceScreen composables (APK-DESIGN §5).
    val assistantName: String get() = c.store.assistantName
    val avatarChoice: String get() = c.store.avatarChoice
    val listening = c.speech.listening; val micLevel = c.speech.level; val speaking = c.tts.speaking

    // ---- Gemini Live (real human voice) ----
    val live = c.live
    val liveFallback = MutableStateFlow<String?>(null)
    fun liveAvailable(): Boolean = c.store.liveEnabled && c.store.apiKey(Provider.GEMINI) != null
    fun startLiveSession() {
        liveFallback.value = null
        viewModelScope.launch {
            if (c.store.liveModel == null) c.ai.detectLiveModel()
            val emo = c.store.emotionId?.let { Emotions.fromId(it) } ?: emotion.value
            c.live.start(c.ai.systemPrompt(emo.style))
        }
    }
    fun stopLiveSession() = c.live.stop()
    private var convoId: String? = null
    private var lastAction: PhoneAction? = null

    val charState: StateFlow<CharState> = combine(listening, speaking, busy, working, error) { l, s, b, w, e ->
        when { e != null -> CharState.Error; l -> CharState.Listening; b -> CharState.Thinking; w -> CharState.Working; s -> CharState.Speaking; else -> CharState.Idle }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), CharState.Idle)

    init {
        // Owner's order: FT Fusion is the pre-connected default brain — no Test & Save step.
        // One-time switch; his Gemini/Groq keys stay saved for whoever wants them.
        if (!c.store.fusionDefaultApplied) {
            if (c.store.model(Provider.FUSION) == null) c.store.setModel(Provider.FUSION, "fusion-flex")
            c.store.provider = Provider.FUSION
            c.store.fusionDefaultApplied = true
        }
        if (uid.isNotEmpty()) messages.value = c.chats.load(uid)
        c.live.onTurn = { u, a ->
            if (c.store.emotionId == null && u.isNotEmpty()) emotion.value = Emotions.detect(u)
            if (u.isNotEmpty()) add(ChatMessage("user", u))
            if (a.isNotEmpty()) {
                add(ChatMessage("assistant", a))
                if (uid.isNotEmpty()) viewModelScope.launch {
                    runCatching {
                        val id = convoId ?: c.cloud.createConversation(uid, u, "gemini", c.store.liveModel ?: "live").also { convoId = it }
                        c.cloud.addMessage(uid, id, "user", u, null, null)
                        c.cloud.addMessage(uid, id, "assistant", a, "gemini", c.store.liveModel ?: "live")
                    }
                }
            }
        }
        c.live.onUnavailable = { reason -> liveFallback.value = reason; c.store.lastLiveError = reason }
    }

    fun startListening() {
        error.value = null; c.tts.stop(); partial.value = ""; status.value = "Listening..."
        c.speech.start(c.store.language, { partial.value = it }, { partial.value = ""; send(it) }, { error.value = it; status.value = it })
    }
    fun stopListening() = c.speech.stop()
    fun dismissError() { error.value = null }

    fun send(text: String) {
        val t = text.trim(); if (t.isEmpty() || busy.value) return
        error.value = null
        add(ChatMessage("user", t))
        val action = CommandParser.parse(t)
        if (action != null) { handleAction(action); return }
        viewModelScope.launch {
            busy.value = true; status.value = "Thinking..."
            try {
                if (isImageRequest(t)) { generateImage(t); return@launch }
                val emo = c.store.emotionId?.let { Emotions.fromId(it) } ?: Emotions.detect(t)
                emotion.value = emo
                val reply = c.ai.chat(messages.value, emo.style)
                add(ChatMessage("assistant", reply.text)); status.value = "Speaking..."
                syncToCloud(t, reply)
                busy.value = false
                speak(reply.text)
            } catch (e: AiException) { error.value = e.userMessage; status.value = e.userMessage }
            catch (e: Exception) { error.value = "Something went wrong. Please try again."; status.value = error.value!! }
            finally { busy.value = false }
        }
    }

    // Fix pass (2026-12-03): v9.0 has NO in-app browser and no v9 browser
    // screen — the dead BrowserScreen.kt (real WebView) was deleted with
    // the other dead v8.0 files, and its pendingBrowser state went with
    // it. A "browser kholo" request is answered honestly below instead of
    // pretending a browser opened.
    /** Set when the user asks to share their screen; AppNav navigates to the Screen Share screen. */
    val pendingScreen = MutableStateFlow(false)

    private fun handleAction(a: PhoneAction) {
        if (a is PhoneAction.OpenScreen) {
            pendingScreen.value = true
            reply("Screen share khol raha hoon, Boss. Wahan Start dabana — Android tumse permission mangega.")
            return
        }
        if (a is PhoneAction.OpenBrowser) {
            // Fix pass (2026-12-03): no in-app browser in v9.0 (the dead
            // WebView BrowserScreen was deleted). Say so plainly instead
            // of the old "khol raha hoon" reply, which opened nothing.
            reply("Boss, is version mein app ke andar browser nahi hai. Main web search kar sakta hoon, ya Website Builder mein aap ke liye website bana sakta hoon.")
            return
        }
        if (a.needsConfirmation) { pending.value = a; status.value = "Please confirm."; return }
        runAction(a)
    }
    fun confirm() { val a = pending.value ?: return; pending.value = null; runAction(a) }
    fun cancelPending() { pending.value = null; reply("Cancelled. Nothing was sent.") }

    private fun runAction(a: PhoneAction) {
        lastAction = a; working.value = true
        when (val r = c.phone.execute(a)) {
            is PhoneResult.Done -> reply(r.message)
            is PhoneResult.Failed -> { error.value = r.message; add(ChatMessage("assistant", r.message)); status.value = r.message }
            is PhoneResult.NeedPermission -> { needPermission.value = r.permission to r.why; reply(r.why) }
            PhoneResult.LaunchContactPicker -> { pickContact.value = true; status.value = "Pick a contact." }
        }
        viewModelScope.launch { kotlinx.coroutines.delay(900); working.value = false }
    }
    fun retryLastAction() { lastAction?.let { runAction(it) } }
    fun contactPicked(name: String) = reply("Selected contact: $name. Say \"call $name\" or \"send WhatsApp to $name saying ...\".")

    private fun reply(text: String) { add(ChatMessage("assistant", text)); status.value = text; viewModelScope.launch { speak(text) } }
    // ---- image generation (FT Fusion: fusion-uni / fusion-astra) ----
    private fun isImageRequest(t: String): Boolean {
        val l = t.lowercase()
        return listOf("image banao", "image bana", "tasveer banao", "tasveer bana", "photo banao", "pic banao",
            "generate image", "create image", "make an image", "make image", "draw me", "logo banao",
            "poster banao", "wallpaper banao", "image generate", "tasveer bana do", "image bana do").any { l.contains(it) }
    }

    private fun deliverImage(url: String) {
        add(ChatMessage("assistant", "image_url:$url"))
        status.value = "Image tayyar hai, Boss."
        viewModelScope.launch { speak("Image tayyar hai, Boss.") }
    }

    private fun deliverImageFile(path: String) {
        add(ChatMessage("assistant", "image_file:$path"))
        status.value = "Image tayyar hai, Boss."
        viewModelScope.launch { speak("Image tayyar hai, Boss.") }
    }

    /** Hugging Face step of the image chain (only when the user saved a free HF token). True when an image was delivered. */
    private suspend fun tryHuggingFace(prompt: String): Boolean {
        val token = c.store.hfToken() ?: return false
        return try {
            val bytes = HuggingFace.image(token, c.store.hfModel, prompt)
            val dir = java.io.File(getApplication<android.app.Application>().cacheDir, "images").apply { mkdirs() }
            val f = java.io.File(dir, "hf_${System.currentTimeMillis()}.jpg")
            f.writeBytes(bytes)
            deliverImageFile(f.absolutePath)
            true
        } catch (e: Exception) { false }
    }

    private suspend fun generateImage(prompt: String) {
        status.value = "Image ban raha hai…"
        val chosen = c.store.imageModel
        if (chosen == "pollinations") { deliverImage(Pollinations.imageUrl(prompt)); return }
        if (chosen == "huggingface") {
            if (tryHuggingFace(prompt)) return
            // HF failed (or no token yet) — fall through to the FT chain, then free.
            try { deliverImage(FtFusion.image("fusion-uni", prompt)); return } catch (e: AiException) { /* next */ }
            try { deliverImage(FtFusion.image("fusion-astra", prompt)); return } catch (e: AiException) { /* next */ }
            deliverImage(Pollinations.imageUrl(prompt)); return
        }
        val second = if (chosen == "fusion-uni") "fusion-astra" else "fusion-uni"
        try { deliverImage(FtFusion.image(chosen, prompt)); return } catch (e: AiException) { /* try the other FT model */ }
        try { deliverImage(FtFusion.image(second, prompt)); return } catch (e: AiException) { /* next step */ }
        if (tryHuggingFace(prompt)) return
        // Everything else failed → the free Pollinations image always answers.
        deliverImage(Pollinations.imageUrl(prompt))
    }

    // ---- classic voice-call loop: listen → reply → listen again, until the Boss ends the call ----
    val inCall = MutableStateFlow(false)
    val callMuted = MutableStateFlow(false)
    fun beginCall() { inCall.value = true; callMuted.value = false; c.tts.setCallVolume(true) }
    fun endCall() { inCall.value = false; c.tts.setCallVolume(false); stopListening(); stopSpeaking() }
    fun setCallMuted(m: Boolean) { callMuted.value = m; if (m) stopListening() else if (inCall.value) startListening() }

    private suspend fun speak(text: String) {
        if (!c.store.speakReplies) return
        c.tts.speak(text, onDone = {
            // In a call, the moment the reply finishes the mic opens again — the conversation never goes dead.
            if (inCall.value && !callMuted.value) viewModelScope.launch {
                kotlinx.coroutines.delay(250)
                if (inCall.value && !callMuted.value) startListening()
            }
        })?.let { warn -> status.value = warn }
    }
    /** Speak one message aloud on demand (the speaker button on a chat bubble). */
    fun replay(text: String) { c.tts.stop(); viewModelScope.launch { c.tts.speak(text) } }
    private fun add(m: ChatMessage) { messages.value = messages.value + m; if (uid.isNotEmpty()) c.chats.save(uid, messages.value) }

    /** Chat attachment (MYRA-style): the user sends a photo, Gemini Vision describes it in chat. */
    fun askPhoto(jpeg: ByteArray) {
        add(ChatMessage("user", "📷 Maine ek photo bheji hai — is mein kya hai?"))
        viewModelScope.launch {
            busy.value = true
            try {
                val b64 = android.util.Base64.encodeToString(jpeg, android.util.Base64.NO_WRAP)
                val r = c.ai.vision("User ne ye photo bheji hai. Is mein jo kuch hai tafseel se batao — cheezein, log, mahaul — aur agar koi text hai to wo bhi parh kar batao.", b64)
                reply(r.text)
            } catch (e: AiException) { reply(e.userMessage) }
            catch (e: Exception) { reply("Photo parhne mein masla aya, Boss.") }
            finally { busy.value = false }
        }
    }

    private suspend fun syncToCloud(userText: String, r: AiReply) {
        if (uid.isEmpty()) return
        runCatching {
            val id = convoId ?: c.cloud.createConversation(uid, userText, r.provider.id, r.model).also { convoId = it }
            c.cloud.addMessage(uid, id, "user", userText, null, null)
            c.cloud.addMessage(uid, id, "assistant", r.text, r.provider.id, r.model)
        } // best effort: local history is always kept even when cloud sync is unavailable
    }
    fun newChat() { convoId = null; messages.value = emptyList(); if (uid.isNotEmpty()) c.chats.clear(uid); c.tts.stop() }
    fun stopSpeaking() = c.tts.stop()
    override fun onCleared() { c.speech.stop() }
}

/**
 * Everything a phone action can pop up: the confirmation dialog for calls/messages,
 * the contacts-permission request and the contact picker. Include this once in any
 * screen that can trigger actions (Home, Chat, Voice, Quick actions).
 */
@Composable
fun ActionDialogs(vm: HomeViewModel) {
    val ctx = LocalContext.current
    val pending by vm.pending.collectAsState(); val needPerm by vm.needPermission.collectAsState(); val pick by vm.pickContact.collectAsState()
    val contactsPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) vm.retryLastAction() else vm.status.value = "Without contacts access, say the phone number instead." }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri ->
        vm.pickContact.value = false
        if (uri != null) ctx.contentResolver.query(uri, arrayOf(android.provider.ContactsContract.Contacts.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) vm.contactPicked(it.getString(0)) }
    }
    LaunchedEffect(pick) { if (pick) picker.launch(null) }
    LaunchedEffect(needPerm) { needPerm?.let { vm.needPermission.value = null; contactsPerm.launch(it.first) } }
    pending?.let { a ->
        AlertDialog(onDismissRequest = vm::cancelPending, title = { Text("Confirm") },
            text = { Text(when (a) { is PhoneAction.Call -> "Open the dialer for ${a.target}? You still press the call button."
                is PhoneAction.Sms -> "Prepare this SMS to ${a.target}?\n\n\"${a.message}\"\n\nYou press send yourself."
                is PhoneAction.WhatsAppMessage -> "Prepare this WhatsApp message to ${a.target}?\n\n\"${a.message}\"\n\nYou press send yourself."
                else -> "Continue?" }) },
            confirmButton = { TextButton(vm::confirm) { Text("Yes, continue") } }, dismissButton = { TextButton(vm::cancelPending) { Text("Cancel") } })
    }
}
