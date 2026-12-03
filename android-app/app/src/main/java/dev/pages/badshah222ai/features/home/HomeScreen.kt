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
import dev.pages.badshah222ai.data.local.OutboxStore
import dev.pages.badshah222ai.data.local.QueuedStatus
import dev.pages.badshah222ai.data.phone.PhoneResult
import dev.pages.badshah222ai.data.ai.*
import dev.pages.badshah222ai.domain.*
import dev.pages.badshah222ai.features.settings.V9Prefs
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

    // ---- A22 outbox (Feature Gaps pass, 2026-12-03) ----
    // Messages sent while Offline mode is ON are persisted in OutboxStore
    // (on-device JSON, never invented) and replayed through the normal
    // send path when the app is back online. Phone actions (calls, SMS,
    // …) are never queued — only plain chat text is.
    private val outboxStore = OutboxStore(getApplication())
    private val v9prefs = V9Prefs(getApplication())
    val outbox = MutableStateFlow(outboxStore.list())
    fun refreshOutbox() { outbox.value = outboxStore.list() }
    fun deleteQueued(id: String) { outboxStore.remove(id); refreshOutbox() }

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
        // Outbox: replay anything queued while offline (no-op when Offline mode is still on).
        viewModelScope.launch { flushOutbox() }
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
        val action = CommandParser.parse(t)
        // Offline mode ON + plain chat (no phone action): queue it for
        // real in the outbox instead of pretending it was sent. The
        // message is NOT added to the visible chat until it actually sends.
        if (action == null && v9prefs.offlineMode) {
            outboxStore.enqueue(t)
            refreshOutbox()
            status.value = "Offline mode is on — your message is saved in the outbox (Settings → Storage & Offline) and will send when you are back online."
            return
        }
        add(ChatMessage("user", t))
        if (action != null) { handleAction(action); return }
        // QA-FIX F8: the outbox used to flush only at startup + the manual
        // A22 tap, so queued messages sat unsent after coming back online
        // until either happened. A live send while online now replays the
        // outbox FIRST (oldest first, stop-on-first-failure, FAILED marked
        // — the same semantics as flushOutbox), then sends this message.
        // One coroutine, sequential: no race with the flush's busy check.
        // (Visible-chat order note: this message is added above before the
        // flushed older ones, as in today's manual-flush path.)
        // sendOnce throws so the flush can mark failures — a live send
        // swallows it here (the error is already shown via error/status).
        viewModelScope.launch {
            flushOutboxNow()
            runCatching { sendOnce(t) }
        }
    }

    /**
     * Replay the outbox, oldest first, through the normal send path (same
     * AI reply, same cloud sync). Each item enters the visible chat only
     * when it is actually sent, and is removed from the store on success.
     * On the first failure the item is marked FAILED and the flush stops
     * — the rest stay queued for the next attempt. No-op while Offline
     * mode is ON. [onDone] runs on completion (A22 refreshes its list).
     */
    fun flushOutbox(onDone: () -> Unit = {}) {
        viewModelScope.launch { flushOutboxNow(); onDone() }
    }

    /**
     * Suspending core of [flushOutbox] (QA-FIX F8): the same replay, split
     * out so [send] can run it sequentially before a live send instead of
     * racing it in a second coroutine. Failure semantics UNCHANGED: no-op
     * while Offline mode is ON; on the first failure the item is marked
     * FAILED and the flush stops — the rest stay queued for the next
     * attempt.
     */
    private suspend fun flushOutboxNow() {
        if (v9prefs.offlineMode) return
        val pending = outboxStore.list().filter { it.status == QueuedStatus.QUEUED || it.status == QueuedStatus.FAILED }
        for (item in pending) {
            if (busy.value) break // a live send is running; the next send() flushes again
            outboxStore.updateStatus(item.id, QueuedStatus.SENDING)
            refreshOutbox()
            try {
                add(ChatMessage("user", item.text))
                sendOnce(item.text)
                outboxStore.remove(item.id)
            } catch (e: Exception) {
                outboxStore.updateStatus(item.id, QueuedStatus.FAILED, (e.message ?: "Send failed").take(120))
                break
            }
            refreshOutbox()
        }
        refreshOutbox()
    }

    /** One chat turn against the AI (user message already added by the caller). Suspends; throws on failure. */
    private suspend fun sendOnce(t: String) {
        busy.value = true; status.value = "Thinking..."
        try {
            if (isImageRequest(t)) { generateImage(t); return }
            val emo = c.store.emotionId?.let { Emotions.fromId(it) } ?: Emotions.detect(t)
            emotion.value = emo
            val reply = c.ai.chat(messages.value, emo.style)
            add(ChatMessage("assistant", reply.text)); status.value = "Speaking..."
            syncToCloud(t, reply)
            busy.value = false
            speak(reply.text)
        } catch (e: AiException) { error.value = e.userMessage; status.value = e.userMessage; throw e }
        catch (e: Exception) { error.value = "Something went wrong. Please try again."; status.value = error.value!!; throw e }
        finally { busy.value = false }
    }

    // Fix pass (2026-12-03): v9.0 has NO in-app browser and no v9 browser
    // screen — the dead BrowserScreen.kt (real WebView) was deleted with
    // the other dead v8.0 files, and its pendingBrowser state went with
    // it. A "browser kholo" request is answered honestly below instead of
    // pretending a browser opened.
    /** Set when the user asks to share their screen; AppNav navigates to the Screen Share screen. */
    val pendingScreen = MutableStateFlow(false)

    /**
     * v9.0.1 Automation System (§10.8): the v8 `pendingBrowser` state,
     * restored in the new shape. Set when the user asks for the Browser
     * (blank query); AppNav navigates to the Browser screen and clears
     * it. A non-empty query goes straight to Chrome via runAutomation
     * instead — it never sets this state.
     */
    val pendingBrowserQuery = MutableStateFlow<String?>(null)

    private fun handleAction(a: PhoneAction) {
        if (a is PhoneAction.OpenScreen) {
            pendingScreen.value = true
            reply("Screen share khol raha hoon, Boss. Wahan Start dabana — Android tumse permission mangega.")
            return
        }
        if (a is PhoneAction.OpenBrowser) {
            // v9.0.1 (§10.8): the Browser tool exists again — blank query
            // opens the Browser screen; a query goes straight to the
            // user's Chrome through the AutomationEngine (§10.5).
            if (a.query.isBlank()) {
                pendingBrowserQuery.value = ""
                reply("Browser khol raha hoon, Boss.")
            } else {
                val q = a.query.trim()
                val isDomain = !q.contains(" ") && q.contains(".")
                runAutomation(
                    PhoneAction.Automate(
                        "chrome",
                        if (isDomain) "open_site" else "search_web",
                        query = q,
                    ),
                )
            }
            return
        }
        if (a.needsConfirmation) { pending.value = a; status.value = "Please confirm."; return }
        runAction(a)
    }
    fun confirm() {
        val a = pending.value ?: return
        pending.value = null
        // v9.0.1 (§8.2): Automate runs through the AutomationEngine on
        // Dispatchers.IO — never through PhoneExecutor (it has no
        // Automate branch). The chat dialog is the readable first yes;
        // the Confirm sheet over the target app is the binding one.
        if (a is PhoneAction.Automate) runAutomation(a) else runAction(a)
    }
    fun cancelPending() { pending.value = null; reply("Cancelled. Nothing was sent.") }

    /**
     * v9.0.1 Automation System (§8.2): run ONE automation through the
     * engine on Dispatchers.IO (the gate blocks — never Main). `working`
     * stays on for the WHOLE run (not the fixed 900 ms `runAction`
     * delay), then the plain-language result is replied.
     */
    fun runAutomation(a: PhoneAction.Automate) {
        lastAction = a
        working.value = true
        status.value = "Working on it in ${a.app.ifBlank { "the app" }}..."
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val result = dev.pages.badshah222ai.core.AutomationEngine(
                getApplication(),
                null,
                c.phone,
            ).run(
                dev.pages.badshah222ai.core.AutomationRequest(
                    appId = a.app,
                    actionId = a.action,
                    contact = a.contact,
                    message = a.message,
                    text = a.text,
                    query = a.query,
                    skillName = a.skillName,
                    source = "chat",
                ),
            )
            working.value = false
            reply(result.message)
        }
    }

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
    fun retryLastAction() {
        val a = lastAction ?: return
        if (a is PhoneAction.Automate) runAutomation(a) else runAction(a)
    }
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
                // v9.0.1 (§8.2): the chat dialog is the readable first
                // yes; the Confirm sheet over the target app is binding.
                is PhoneAction.Automate -> "BADSHAH AI will do this itself in ${a.app.ifBlank { "the app" }} — ${a.action}${if (a.contact.isNotBlank()) " for ${a.contact}" else ""}${if (a.message.isNotBlank()) ": \"${a.message.take(200)}\"" else if (a.text.isNotBlank()) ": \"${a.text.take(200)}\"" else if (a.query.isNotBlank()) ": \"${a.query.take(200)}\"" else ""}.\n\nAfter you say yes here, a Confirm sheet appears over ${a.app.ifBlank { "the app" }} and nothing happens until you tap Confirm there."
                else -> "Continue?" }) },
            confirmButton = { TextButton(vm::confirm) { Text("Yes, continue") } }, dismissButton = { TextButton(vm::cancelPending) { Text("Cancel") } })
    }
}
