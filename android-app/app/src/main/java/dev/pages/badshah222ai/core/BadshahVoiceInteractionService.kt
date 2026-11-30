package dev.pages.badshah222ai.core

import android.service.voice.VoiceInteractionService

// v7.9.0 native-round (2026-11-30): minimal VoiceInteractionService so the app
// is ELIGIBLE for the assistant role (RoleManager). Without this declaration
// the system has nothing to grant the role to, so "Set as Default Assistant"
// could never succeed. No assist session UI in this round — the role grant
// does not depend on session UI. No VoiceInteractionSessionService in this
// round (out of scope).
// FIX 2026-11-30 (CI #195 failed: "'onNewSession' overrides nothing"):
// onNewSession(Bundle) belongs to VoiceInteractionSessionService, NOT to
// VoiceInteractionService — the override was removed, along with the
// BadshahVoiceInteractionSession class that only it used. onReady/onShutdown
// are the VoiceInteractionService lifecycle callbacks and stay.
// Phone-test-only: the system role dialog + actual role grant.
class BadshahVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() { super.onReady() }
    override fun onShutdown() { super.onShutdown() }
}
