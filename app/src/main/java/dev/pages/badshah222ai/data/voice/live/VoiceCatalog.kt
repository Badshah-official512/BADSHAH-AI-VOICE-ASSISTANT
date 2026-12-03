package dev.pages.badshah222ai.data.voice.live

/**
 * Team F — Voices & Feelings (BADSHAH AI v9.0, Phase 3 Dev, 2026-12-03).
 *
 * The verified Gemini Live prebuilt voice catalog for BADSHAH AI.
 *
 * VERIFICATION (2026-12-03, checked against Google's own docs):
 * - Names + style words: Google's Live API voice list
 *   (ai.google.dev — "Gemini Live API supports the following 30 voice
 *   options"; same 30 names on cloud.google.com/vertex-ai Live API
 *   "Configure language and voice" and Firebase AI Logic Live API docs).
 * - Genders: Google Cloud Text-to-Speech "Chirp 3: HD voices" page
 *   (docs.cloud.google.com/text-to-speech/docs/chirp3-hd) — the SAME 30
 *   voice identities with an official Name | Gender table. The Live API
 *   uses these Chirp 3 voices for speech output, so the genders carry
 *   over. No gender here is guessed from a name.
 *
 * THE 29-vs-VERIFIED RESOLUTION (recorded honestly, see
 * DEV-LOG-VOICES-FEELINGS.md §1): the design brief says "29 Gemini
 * voices" and `domain/LiveVoices.kt` on disk lists 12 (6 male + 6
 * female). Google's docs list THIRTY prebuilt voices — 14 female +
 * 16 male. Boss's "29" is off by one against the docs; NO name has
 * been invented to reach any count. This catalog holds exactly the
 * 30 Google-documented names. If Google adds/removes a voice, update
 * this file from the docs — never from memory.
 *
 * Rules:
 * - Default voice is Charon (male) — BADSHAH's identity. "Aoede" is
 *   one verified FEMALE voice name in this list ONLY; it is never a
 *   default and never a persona reference (APK-PLAN §3.5).
 * - `VoiceInfo` here is the LIVE catalog entry. It is deliberately a
 *   nested type (`VoiceCatalog.VoiceInfo`) because `domain.VoiceInfo`
 *   already exists for the Android TTS engine (a different thing).
 */
object VoiceCatalog {

    enum class VoiceGender { FEMALE, MALE }

    /**
     * One Gemini Live prebuilt voice.
     *
     * @param name Google's exact prebuilt voice name (voiceName).
     * @param gender [VoiceGender.FEMALE] or [VoiceGender.MALE] — from
     *   Google's Chirp 3: HD gender table, recorded for EVERY voice so
     *   the assistant can pick the right gender on a spoken request.
     * @param toneHint Google's own one-word style descriptor
     *   ("Informative", "Breezy", …) from the Live API voice list.
     * @param description one-line English description for the UI.
     */
    data class VoiceInfo(
        val name: String,
        val gender: VoiceGender,
        val toneHint: String,
        val description: String,
    ) {
        val isFemale: Boolean get() = gender == VoiceGender.FEMALE
        val isMale: Boolean get() = gender == VoiceGender.MALE
        /** "Charon — Informative · Male" — the Settings row line. */
        val label: String get() = "$name — $toneHint · ${if (isFemale) "Female" else "Male"}"
    }

    /** BADSHAH's default voice (male). Never changes unless the user asks. */
    const val DEFAULT_VOICE = "Charon"

    /**
     * The voice picked for a gender-only spoken request ("girl voice mein
     * bolo" / "boy voice mein bolo"). This is a RESOLUTION pick, NOT the
     * app default — the app default stays Charon. Female pick is Aoede
     * (Google's best-known female voice, "Breezy"); male pick is Charon.
     */
    const val FEMALE_PICK = "Aoede"
    const val MALE_PICK = "Charon"

    // ---- female voices (14, alphabetical) — genders per Google Chirp 3: HD ----
    val female: List<VoiceInfo> = listOf(
        VoiceInfo("Achernar", VoiceGender.FEMALE, "Soft", "Soft, gentle female voice — calm and easy to listen to."),
        VoiceInfo("Aoede", VoiceGender.FEMALE, "Breezy", "Breezy, sweet female voice — light and friendly."),
        VoiceInfo("Autonoe", VoiceGender.FEMALE, "Bright", "Bright, clear female voice — cheerful and open."),
        VoiceInfo("Callirrhoe", VoiceGender.FEMALE, "Easy-going", "Easy-going, soft female voice — relaxed and natural."),
        VoiceInfo("Despina", VoiceGender.FEMALE, "Smooth", "Smooth, even female voice — polished and steady."),
        VoiceInfo("Erinome", VoiceGender.FEMALE, "Clear", "Clear, crisp female voice — easy to follow."),
        VoiceInfo("Gacrux", VoiceGender.FEMALE, "Mature", "Mature, composed female voice — calm authority."),
        VoiceInfo("Kore", VoiceGender.FEMALE, "Firm", "Firm, confident female voice — sure and direct."),
        VoiceInfo("Laomedeia", VoiceGender.FEMALE, "Upbeat", "Upbeat, lively female voice — full of energy."),
        VoiceInfo("Leda", VoiceGender.FEMALE, "Youthful", "Youthful, lovely female voice — fresh and warm."),
        VoiceInfo("Pulcherrima", VoiceGender.FEMALE, "Forward", "Forward, assured female voice — speaks her mind."),
        VoiceInfo("Sulafat", VoiceGender.FEMALE, "Warm", "Warm, gentle female voice — kind and caring."),
        VoiceInfo("Vindemiatrix", VoiceGender.FEMALE, "Gentle", "Gentle, soft female voice — quiet and kind."),
        VoiceInfo("Zephyr", VoiceGender.FEMALE, "Bright", "Bright, fresh female voice — light and lively."),
    )

    // ---- male voices (16, alphabetical) — genders per Google Chirp 3: HD ----
    val male: List<VoiceInfo> = listOf(
        VoiceInfo("Achird", VoiceGender.MALE, "Friendly", "Friendly, warm male voice — approachable and easy."),
        VoiceInfo("Algenib", VoiceGender.MALE, "Gravelly", "Gravelly, rough-edged male voice — deep character."),
        VoiceInfo("Algieba", VoiceGender.MALE, "Smooth", "Smooth, deep male voice — calm and polished."),
        VoiceInfo("Alnilam", VoiceGender.MALE, "Firm", "Firm, steady male voice — clear and sure."),
        VoiceInfo("Charon", VoiceGender.MALE, "Informative", "Clear, steady male voice — the BADSHAH default."),
        VoiceInfo("Enceladus", VoiceGender.MALE, "Breathy", "Breathy, soft male voice — quiet and close."),
        VoiceInfo("Fenrir", VoiceGender.MALE, "Excitable", "Excitable, lively male voice — full of energy."),
        VoiceInfo("Iapetus", VoiceGender.MALE, "Clear", "Clear, even male voice — plain and easy to follow."),
        VoiceInfo("Orus", VoiceGender.MALE, "Firm", "Firm, strong male voice — solid and direct."),
        VoiceInfo("Puck", VoiceGender.MALE, "Upbeat", "Upbeat, cheerful male voice — bright and quick."),
        VoiceInfo("Rasalgethi", VoiceGender.MALE, "Informative", "Informative, measured male voice — calm and clear."),
        VoiceInfo("Sadachbia", VoiceGender.MALE, "Lively", "Lively, animated male voice — quick and bright."),
        VoiceInfo("Sadaltager", VoiceGender.MALE, "Knowledgeable", "Knowledgeable, thoughtful male voice — wise and calm."),
        VoiceInfo("Schedar", VoiceGender.MALE, "Even", "Even, balanced male voice — steady all the way."),
        VoiceInfo("Umbriel", VoiceGender.MALE, "Easy-going", "Easy-going, relaxed male voice — natural and calm."),
        VoiceInfo("Zubenelgenubi", VoiceGender.MALE, "Casual", "Casual, laid-back male voice — friendly and loose."),
    )

    /** All 30 verified voices, alphabetical by name. */
    val all: List<VoiceInfo> = (female + male).sortedBy { it.name }

    /** Voices of one gender, alphabetical. */
    fun forGender(gender: VoiceGender): List<VoiceInfo> =
        if (gender == VoiceGender.FEMALE) female else male

    /** Look up by exact (case-insensitive) name; unknown names fall back to Charon. */
    fun fromName(name: String?): VoiceInfo =
        all.firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) }
            ?: all.first { it.name == DEFAULT_VOICE }

    fun isKnown(name: String?): Boolean =
        name != null && all.any { it.name.equals(name.trim(), ignoreCase = true) }

    /**
     * Resolve a voice-change request from the `change_voice` tool.
     *
     * Priority (deterministic, no guessing):
     * 1. An explicit voice name that exists in the catalog wins.
     * 2. Otherwise a gender ("female"/"male", case-insensitive) picks
     *    [FEMALE_PICK] / [MALE_PICK].
     * 3. Otherwise (unknown name, no gender) the BADSHAH default Charon.
     */
    fun resolve(voiceName: String?, gender: String?): VoiceInfo {
        val named = voiceName?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { n -> all.firstOrNull { it.name.equals(n, ignoreCase = true) } }
        if (named != null) return named
        return when (gender?.trim()?.lowercase()) {
            "female", "girl", "feminine", "lady" -> all.first { it.name == FEMALE_PICK }
            "male", "boy", "masculine", "man" -> all.first { it.name == MALE_PICK }
            else -> all.first { it.name == DEFAULT_VOICE }
        }
    }

    /** Female voice names, for the system prompt's voice-change section. */
    fun femaleNames(): String = female.joinToString(", ") { it.name }

    /** Male voice names, for the system prompt's voice-change section. */
    fun maleNames(): String = male.joinToString(", ") { it.name }
}
