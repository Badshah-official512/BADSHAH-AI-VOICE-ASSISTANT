package dev.pages.badshah222ai.core

import android.content.Context
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession

// v7.9.0 native-round (2026-11-30): minimal VoiceInteractionService so the app
// is ELIGIBLE for the assistant role (RoleManager). Without this declaration
// the system has nothing to grant the role to, so "Set as Default Assistant"
// could never succeed. No assist session UI in this round — onNewSession
// returns a session that shows nothing; the role grant does not depend on
// session UI. No VoiceInteractionSessionService in this round (out of scope).
// Phone-test-only: the system role dialog + actual role grant.
class BadshahVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() { super.onReady() }
    override fun onShutdown() { super.onShutdown() }
    override fun onNewSession(args: Bundle): VoiceInteractionSession {
        return BadshahVoiceInteractionSession(this)
    }
}

class BadshahVoiceInteractionSession(context: Context) : VoiceInteractionSession(context)
