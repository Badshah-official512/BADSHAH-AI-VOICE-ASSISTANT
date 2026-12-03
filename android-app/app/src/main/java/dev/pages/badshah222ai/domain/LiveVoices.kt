package dev.pages.badshah222ai.domain

/**
 * The REAL voices of BADSHAH AI: Google's Gemini Live prebuilt voices — the same
 * natural, human voices the reference apps (LIA / MYRA) use. These are NOT the
 * phone's robotic text-to-speech voices: the Live API generates native audio with
 * real tone, breathing and emotion. Names and style words are Google's own
 * documented descriptors for each voice.
 */
data class LiveVoice(val name: String, val style: String, val female: Boolean) {
    val label: String get() = "$name — $style"
}

object LiveVoices {
    // The 12 v8.0 voices (6 male + 6 female). Superseded in v9.0 by
    // VoiceCatalog (30 Google-verified prebuilt voices, Charon default) —
    // kept for compile-compat; A14 reads the catalog, not this list.
    val male = listOf(
        LiveVoice("Charon", "Informative, clear", false),
        LiveVoice("Fenrir", "Excitable, lively", false),
        LiveVoice("Puck", "Upbeat, cheerful", false),
        LiveVoice("Orus", "Firm, strong", false),
        LiveVoice("Algieba", "Smooth, deep", false),
        LiveVoice("Achird", "Friendly, warm", false),
    )
    val female = listOf(
        LiveVoice("Aoede", "Breezy, sweet", true),
        LiveVoice("Kore", "Firm, confident", true),
        LiveVoice("Zephyr", "Bright, fresh", true),
        LiveVoice("Leda", "Youthful, lovely", true),
        LiveVoice("Sulafat", "Warm, gentle", true),
        LiveVoice("Callirrhoe", "Easy-going, soft", true),
    )
    val all: List<LiveVoice> = male + female
    fun fromName(name: String?): LiveVoice = all.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: male.first()
}
