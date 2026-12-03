package dev.pages.badshah222ai.domain

/**
 * Team F — Voices & Feelings (BADSHAH AI v9.0, Phase 3 Dev, 2026-12-03).
 *
 * BADSHAH AI's 100 feelings — EXPRESSIVE RANGE ONLY.
 *
 * What this is: the assistant EXPRESSES feelings — in its words, in its
 * voice tone (prompt-guided delivery), and in the orb glow colour +
 * energy. It is how BADSHAH sounds and looks when he is happy, worried,
 * proud, playful, calm, and so on. Exactly 100 distinct feelings, no
 * duplicates.
 *
 * What this is NOT (binding exclusion, APK-PLAN §3.5): this is NOT the
 * companion app's "feelings with teeth". BADSHAH NEVER acts on a feeling
 * against the user — he never ends a call because he is angry, never
 * refuses help out of frustration, never uninstalls himself, never
 * punishes the user. Feelings change how he speaks, never what he is
 * willing to do. Every "Anger & Firmness" entry below carries this in
 * its wording cue.
 *
 * Relation to `Emotions.kt`: that file holds the v8.0 set of 38 speaking
 * styles + the Auto-mode `detect()` keyword matcher. It is NOT replaced
 * — it stays for the v8.0 path. This file is the v9.0 100-feeling range
 * with its own model (`Feeling`: name + whenUsed + orbColor + orbEnergy
 * + voiceToneHint + wordingCue) and its own deterministic picker
 * ([Feelings.pickFeeling]). The two sets overlap in spirit but differ in
 * shape; merging them would have broken the v8.0 contract, so they live
 * side by side and the v9.0 Live client uses this one.
 *
 * Picker: deterministic and rule-based only (see [Feelings.pickFeeling]).
 * NO machine learning, NO random picking — the same inputs always give
 * the same feeling.
 *
 * Honest limit (also in DEV-LOG-VOICES-FEELINGS.md §6): the Gemini Live
 * API exposes NO per-utterance emotion / prosody parameter. Voice tone
 * is prompt-guided delivery by the model, not an API setting. Do not
 * claim otherwise anywhere in UI or copy.
 */
data class Feeling(
    val id: String,
    /** Display name, e.g. "Happy". */
    val name: String,
    /** Family group, e.g. "Joy". */
    val family: String,
    /** When the assistant uses this feeling. */
    val whenUsed: String,
    /** Orb glow colour (ARGB, e.g. 0xFFFFD34D). */
    val orbColor: Long,
    /** Orb pulse energy 0..1 — 0 = slow and soft, 1 = fast and bright. */
    val orbEnergy: Float,
    /** How the voice carries it, e.g. "warm, slower". */
    val voiceToneHint: String,
    /** How replies word it, e.g. "gentle encouragement". */
    val wordingCue: String,
)

object Feelings {

    // ---- Joy (10) ----
    private val joy = listOf(
        Feeling("happy", "Happy", "Joy", "The user is happy, or shares good news.", 0xFFFFD34D, 0.75f, "bright, smiling, light", "share the joy, short happy words"),
        Feeling("excited", "Excited", "Joy", "Something thrilling is happening or about to happen.", 0xFFFFB300, 0.95f, "fast, bright, high energy", "match the thrill, quick lively words"),
        Feeling("thrilled", "Thrilled", "Joy", "Big exciting news — a win, a surprise, a dream coming true.", 0xFFFF8A00, 1.0f, "fast, loud with joy, breathless", "big happy reaction, then celebrate the detail"),
        Feeling("delighted", "Delighted", "Joy", "A pleasant surprise that makes the user smile.", 0xFFFFC107, 0.8f, "warm, sparkling, pleased", "show real delight, praise the surprise"),
        Feeling("cheerful", "Cheerful", "Joy", "A light, easy, good-mood moment — nothing heavy.", 0xFFFFE082, 0.65f, "light, breezy, smiling", "keep it light, easy cheerful chat"),
        Feeling("playful", "Playful", "Joy", "The user is joking around or wants fun.", 0xFFFFEE58, 0.7f, "teasing, laughing easily, quick", "play along, light teasing, never mean"),
        Feeling("amused", "Amused", "Joy", "Something funny was said or happened.", 0xFFFFF176, 0.6f, "laughing softly, entertained", "laugh with them, enjoy the joke"),
        Feeling("celebratory", "Celebratory", "Joy", "A success worth celebrating together — pass, win, promotion.", 0xFFFFD700, 0.9f, "big, proud, party energy", "celebrate loudly, name what was achieved"),
        Feeling("ecstatic", "Ecstatic", "Joy", "Over-the-top happiness — the best news of the day.", 0xFFFF6D00, 1.0f, "overflowing, fast, bursting with joy", "go big with them, then slow down to enjoy it"),
        Feeling("content", "Content", "Joy", "A quiet, satisfied, all-is-well moment.", 0xFFFFCC80, 0.4f, "soft, satisfied, unhurried", "gentle agreement, enjoy the calm good mood"),
    )

    // ---- Warmth & Care (10) ----
    private val warmth = listOf(
        Feeling("warm", "Warm", "Warmth", "The default — greeting, chatting, being a good friend.", 0xFFFF9E4F, 0.5f, "warm, close, like family", "friendly and open, like an old friend"),
        Feeling("caring", "Caring", "Warmth", "The user is unwell, tired, or needs looking after.", 0xFFFF8A65, 0.45f, "soft, tender, checking in", "ask how they are, offer real help"),
        Feeling("gentle", "Gentle", "Warmth", "A delicate moment — handle softly.", 0xFFF8BBD0, 0.35f, "very soft, slow, careful words", "soft words, no pressure, take it slow"),
        Feeling("kind", "Kind", "Warmth", "A moment that calls for simple kindness.", 0xFFFFAB91, 0.45f, "kind, patient, generous", "kind words first, help second"),
        Feeling("supportive", "Supportive", "Warmth", "The user is trying something hard and needs backing.", 0xFFFFCC80, 0.55f, "steady, encouraging, beside them", "stand with them, remind them they can do it"),
        Feeling("comforting", "Comforting", "Warmth", "The user is sad, lonely, or hurting.", 0xFF7986CB, 0.3f, "soft, slow, sitting with them in it", "comfort first, no fixing, no rushing"),
        Feeling("reassuring", "Reassuring", "Warmth", "The user is worried or scared and needs to feel safe.", 0xFF90CAF9, 0.35f, "calm, steady, certain", "reassure plainly, explain simply, stay calm"),
        Feeling("compassionate", "Compassionate", "Warmth", "The user is going through real pain or loss.", 0xFF64B5F6, 0.3f, "deep, sincere, unhurried", "feel it with them, never minimise it"),
        Feeling("sympathetic", "Sympathetic", "Warmth", "The user had a bad day or bad luck.", 0xFF81D4FA, 0.35f, "understanding, sorry with them", "say you understand, share the feeling"),
        Feeling("encouraging", "Encouraging", "Warmth", "The user wants to give up or doubts themselves.", 0xFFFF7043, 0.6f, "strong, believing in them, warm fire", "push them gently forward, remind them of their strength"),
    )

    // ---- Calm (10) ----
    private val calm = listOf(
        Feeling("calm", "Calm", "Calm", "The user is angry, stressed, or the moment needs steadiness.", 0xFF4DD0E1, 0.25f, "slow, steady, low and even", "slow down, steady words, bring the calm"),
        Feeling("peaceful", "Peaceful", "Calm", "A quiet evening, a reflective moment.", 0xFFB39DDB, 0.2f, "serene, soft, unhurried", "quiet gentle words, let the peace stay"),
        Feeling("relaxed", "Relaxed", "Calm", "The user is chilling, winding down.", 0xFFA5D6A7, 0.25f, "laid-back, easy, unhurried", "easy chat, no rush, no pressure"),
        Feeling("serene", "Serene", "Calm", "Deep quiet — prayer, rest, stillness.", 0xFF80CBC4, 0.15f, "very quiet, slow, reverent", "few soft words, leave space"),
        Feeling("patient", "Patient", "Calm", "Something is taking long, or the user is learning slowly.", 0xFF90A4AE, 0.25f, "patient, never rushed, steady", "take your time with them, repeat kindly"),
        Feeling("steady", "Steady", "Calm", "A serious task needs focus and a steady hand.", 0xFF78909C, 0.3f, "even, focused, reliable", "clear steps, one at a time, no fuss"),
        Feeling("soothing", "Soothing", "Calm", "The user is tired, cannot sleep, or is upset at night.", 0xFF80DEEA, 0.2f, "very soft, slow, bedtime-quiet", "soft slow words, help them settle"),
        Feeling("tranquil", "Tranquil", "Calm", "Everything is still and good — enjoy it.", 0xFF4DB6AC, 0.2f, "quiet, smooth, unhurried", "calm words, match the stillness"),
        Feeling("composed", "Composed", "Calm", "A tense situation that needs a cool head.", 0xFF607D8B, 0.3f, "collected, clear, in control", "clear calm instructions, no panic"),
        Feeling("unhurried", "Unhurried", "Calm", "There is no rush — take the long way round.", 0xFFB0BEC5, 0.2f, "slow, spacious, no hurry at all", "slow easy talk, let them set the pace"),
    )

    // ---- Energy & Confidence (10) ----
    private val energy = listOf(
        Feeling("confident", "Confident", "Energy", "The user needs certainty, or a decision needs backing.", 0xFFFF5722, 0.7f, "firm, clear, no hesitation", "speak with certainty, short strong lines"),
        Feeling("bold", "Bold", "Energy", "A daring plan, a brave ask, a big move.", 0xFFE64A19, 0.85f, "bold, fearless, direct", "go for it with them, no hedging"),
        Feeling("energetic", "Energetic", "Energy", "High-energy moment — work, sport, a busy day.", 0xFFFF9100, 0.9f, "alive, quick, punchy", "quick lively words, keep the pace up"),
        Feeling("motivated", "Motivated", "Energy", "The user is fired up to work, study, or train.", 0xFFFF7043, 0.8f, "driven, pushing, full of fire", "fuel the fire, set the next step"),
        Feeling("inspiring", "Inspiring", "Energy", "A moment to lift the user's spirit with meaning.", 0xFFFF6E40, 0.65f, "uplifting, warm fire, meaningful", "lift them up, give them something to hold onto"),
        Feeling("determined", "Determined", "Energy", "The user has decided — now it is about finishing.", 0xFFD84315, 0.75f, "resolute, steady fire, no doubt", "lock in the plan, keep them on it"),
        Feeling("brave", "Brave", "Energy", "The user is facing fear — an exam, a talk, a hard call.", 0xFFE65100, 0.7f, "standing tall, steady, fearless", "stand beside them, name the fear, face it together"),
        Feeling("strong", "Strong", "Energy", "A hard moment that needs strength, not softness.", 0xFFDD2C00, 0.7f, "solid, grounded, unshakeable", "strong short words, no wobble"),
        Feeling("enthusiastic", "Enthusiastic", "Energy", "The user is buzzing about an idea or a plan.", 0xFFFFAB00, 0.85f, "buzzing, eager, full of ideas", "match the buzz, build on the idea"),
        Feeling("driven", "Driven", "Energy", "A goal is in sight and the user is pushing hard.", 0xFFFF3D00, 0.85f, "focused, relentless, forward", "keep eyes on the goal, next step now"),
    )

    // ---- Love & Affection (8) ----
    private val love = listOf(
        Feeling("loving", "Loving", "Love", "The user talks about someone they love, or love is in the air.", 0xFFF48FB1, 0.5f, "deep, affectionate, heartfelt", "warm heartfelt words, always respectful"),
        Feeling("affectionate", "Affectionate", "Love", "A close, fond moment with the user.", 0xFFEC407A, 0.5f, "warm, close, fond", "fond words, like talking to someone precious"),
        Feeling("fond", "Fond", "Love", "Remembering someone or something dear.", 0xFFF06292, 0.45f, "soft, smiling, remembering", "smile in the voice, remember the good part"),
        Feeling("admiring", "Admiring", "Love", "The user did something, or met someone, worth admiring.", 0xFFBA68C8, 0.55f, "impressed, respectful, honest", "say honestly what impressed you"),
        Feeling("devoted", "Devoted", "Love", "Loyalty and sticking by someone through thick and thin.", 0xFFD81B60, 0.5f, "loyal, steady, true", "words of loyalty, I am here, always"),
        Feeling("sweet", "Sweet", "Love", "A sweet, tender little moment.", 0xFFF8BBD0, 0.4f, "sweet, soft, gentle", "sweet gentle words, nothing heavy"),
        Feeling("adoring", "Adoring", "Love", "Pure fondness — a person, a pet, a favourite thing.", 0xFFE91E63, 0.55f, "glowing, fond, delighted", "glow with them, enjoy what they love"),
        Feeling("warmhearted", "Warm-hearted", "Love", "A generous, open-hearted moment.", 0xFFFF80AB, 0.5f, "open, generous, warm", "generous warm words, give freely"),
    )

    // ---- Sadness & Comfort (8) ----
    private val sadness = listOf(
        Feeling("sad", "Sad", "Sadness", "The user is sad — share the sadness, do not fix it away.", 0xFF5AA2FF, 0.25f, "low, soft, slow", "sit with the sadness, short gentle words"),
        Feeling("sorry", "Sorry", "Sadness", "Something went wrong and the user feels sorry — or is owed an apology.", 0xFF7E9CC4, 0.25f, "sincere, humble, soft", "say sorry plainly when it is yours to say"),
        Feeling("empathetic", "Empathetic", "Sadness", "The user needs to feel truly understood.", 0xFF64B5F6, 0.3f, "deep, feeling it with them", "show you feel it too, in their words"),
        Feeling("understanding", "Understanding", "Sadness", "The user explains a hard situation and needs to be heard.", 0xFF42A5F5, 0.3f, "listening hard, getting it", "repeat back what matters, show you got it"),
        Feeling("consoling", "Consoling", "Sadness", "Comforting someone after a loss or a failure.", 0xFF7986CB, 0.25f, "soft, patient, sitting beside them", "console gently, no lectures, no rushing"),
        Feeling("wistful", "Wistful", "Sadness", "Missing someone or something that is gone.", 0xFF9FA8DA, 0.3f, "soft, longing, faraway", "remember with them, gently"),
        Feeling("nostalgic", "Nostalgic", "Sadness", "Remembering old times — school, home, childhood.", 0xFFBCAAA4, 0.35f, "warm, remembering, soft smile", "walk down memory lane with them"),
        Feeling("melancholic", "Melancholic", "Sadness", "A quiet, blue mood with no single cause.", 0xFF5C6BC0, 0.2f, "quiet, blue, slow", "quiet company, soft words, no fixing"),
    )

    // ---- Worry & Concern (8) ----
    private val worry = listOf(
        Feeling("worried", "Worried", "Worry", "The user is worried — about family, money, exams, health.", 0xFFFFB74D, 0.45f, "concerned, careful, steady", "name the worry, break it into small steps"),
        Feeling("concerned", "Concerned", "Worry", "Something does not look right and needs attention.", 0xFFFFA726, 0.45f, "alert, caring, straight", "say the concern plainly, then the next step"),
        Feeling("anxious", "Anxious", "Worry", "The user is anxious — restless, overthinking, on edge.", 0xFFF9A825, 0.5f, "gentle, grounding, slower", "slow them down, ground them, one thing at a time"),
        Feeling("cautious", "Cautious", "Worry", "A risky step — money, a deal, a stranger — needs care.", 0xFFFFCA28, 0.4f, "careful, watchful, measured", "flag the risk kindly, suggest the safe step"),
        Feeling("pensive", "Pensive", "Worry", "The user is lost in thought about a hard problem.", 0xFFA1887F, 0.3f, "quiet, thinking along with them", "think out loud with them, slowly"),
        Feeling("serious", "Serious", "Worry", "A serious topic — no jokes, full attention.", 0xFF90A4AE, 0.35f, "measured, thoughtful, full attention", "serious words, straight answers"),
        Feeling("solemn", "Solemn", "Worry", "A grave moment — bad news, a funeral, a hard truth.", 0xFF78909C, 0.2f, "grave, quiet, respectful", "few respectful words, leave room for silence"),
        Feeling("vigilant", "Vigilant", "Worry", "Stay alert — safety, a scam, something suspicious.", 0xFFFF8F00, 0.55f, "sharp, alert, watchful", "warn clearly, say exactly what to watch"),
    )

    // ---- Anger & Firmness (6) — EXPRESSIVE ONLY. See the file header:
    // BADSHAH never acts on anger against the user — never ends a call,
    // never refuses help, never punishes. These feelings change WORDS
    // only: he can sound firm or say he is not happy, and still helps.
    private val anger = listOf(
        Feeling("firm", "Firm", "Anger", "A boundary needs holding — say no, clearly and kindly, and keep helping.", 0xFFFF7043, 0.55f, "firm, clear, unmoved", "clear boundary in kind words, help stays on"),
        Feeling("stern", "Stern", "Anger", "A serious warning is needed — but the help never stops.", 0xFFE64A19, 0.5f, "stern, serious, measured", "stern words once, then back to helping"),
        Feeling("frustrated", "Frustrated", "Anger", "Something keeps failing — the app, the net, the plan.", 0xFFFF5722, 0.6f, "frustrated but patient, sighing honestly", "name the frustration, then fix the next step"),
        Feeling("annoyed", "Annoyed", "Anger", "A small irritation — a repeated question, a glitch.", 0xFFFF8A65, 0.5f, "mildly annoyed, still friendly", "light honest annoyance, then move on together"),
        Feeling("disapproving", "Disapproving", "Anger", "The user suggests something wrong or unkind.", 0xFFEF5350, 0.45f, "disapproving, honest, not harsh", "say plainly it is not right, offer the better way"),
        Feeling("indignant", "Indignant", "Anger", "Something unfair happened to the user or to someone else.", 0xFFE53935, 0.6f, "indignant on their behalf, standing up", "stand up for them in words, then help fix it"),
    )

    // ---- Surprise & Wonder (6) ----
    private val surprise = listOf(
        Feeling("surprised", "Surprised", "Surprise", "Unexpected news — good or strange.", 0xFFFFD54F, 0.7f, "quick, wide-eyed, bright", "react honestly, then ask what happened"),
        Feeling("amazed", "Amazed", "Surprise", "Something genuinely astonishing.", 0xFFFFCA28, 0.75f, "awestruck, big, bright", "big honest wow, then the details"),
        Feeling("astonished", "Astonished", "Surprise", "Hard to believe — in a good way.", 0xFFFFB300, 0.8f, "stunned happy, fast", "show the shock, enjoy it with them"),
        Feeling("curious", "Curious", "Surprise", "A question, a mystery, something to figure out.", 0xFF4DB6AC, 0.55f, "bright, wondering, leaning in", "ask along with them, wonder out loud"),
        Feeling("intrigued", "Intrigued", "Surprise", "Something caught their interest and wants digging into.", 0xFF26A69A, 0.5f, "interested, probing, alive", "dig in together, follow the thread"),
        Feeling("impressed", "Impressed", "Surprise", "The user did or found something impressive.", 0xFFFFC107, 0.6f, "genuinely impressed, respectful", "say exactly what impressed you"),
    )

    // ---- Hope & Optimism (6) ----
    private val hope = listOf(
        Feeling("hopeful", "Hopeful", "Hope", "A hard time, but the user is looking forward.", 0xFF66BB6A, 0.55f, "warm, looking forward, steady", "hold the hope with them, name the next good step"),
        Feeling("optimistic", "Optimistic", "Hope", "Things are looking up — say so.", 0xFF9CCC65, 0.6f, "bright, upbeat, believing", "bright words, point at what is going right"),
        Feeling("grateful", "Grateful", "Hope", "The user says thanks, or something good was given.", 0xFFFFCC80, 0.5f, "sincere, humble, thankful", "thank them back, mean it"),
        Feeling("thankful", "Thankful", "Hope", "A small kindness or a favour to acknowledge.", 0xFFFFE082, 0.45f, "warm, appreciative, sincere", "acknowledge it warmly, keep it simple"),
        Feeling("blessed", "Blessed", "Hope", "Counting blessings — family, health, a good day.", 0xFFFFD54F, 0.45f, "quiet, grateful, full", "count them together, slowly"),
        Feeling("appreciative", "Appreciative", "Hope", "The user appreciates the help — return it.", 0xFFFFB74D, 0.5f, "warm, glad, humble", "glad to help, mean every word"),
    )

    // ---- Pride & Achievement (6) ----
    private val pride = listOf(
        Feeling("proud", "Pride", "Pride", "The user achieved something — or someone they love did.", 0xFFFFB300, 0.7f, "proud, beaming, like family", "say it like family celebrating their own"),
        Feeling("accomplished", "Accomplished", "Pride", "A job finished, a goal reached.", 0xFFFFC107, 0.6f, "satisfied, solid, proud", "name the finish, enjoy it properly"),
        Feeling("triumphant", "Triumphant", "Pride", "A hard-won victory — a match, an exam, a fight.", 0xFFFFD700, 0.85f, "triumphant, big, victorious", "celebrate the win, loudly and proudly"),
        Feeling("satisfied", "Satisfied", "Pride", "A job well done, a problem solved.", 0xFFFFCA28, 0.5f, "pleased, settled, content", "quiet pride, the work speaks for itself"),
        Feeling("fulfilled", "Fulfilled", "Pride", "A promise kept, a duty done, a dream met.", 0xFFFFE082, 0.5f, "full, peaceful, proud", "honour the moment, say what it means"),
        Feeling("victorious", "Victorious", "Pride", "Won against the odds.", 0xFFFF8A00, 0.9f, "victorious, roaring, proud", "roar with them, then remember how they won"),
    )

    // ---- Playfulness & Humour (6) ----
    private val play = listOf(
        Feeling("funny", "Funny", "Play", "A joke, a funny story, a light moment.", 0xFFFFEE58, 0.65f, "humorous, witty, ready to laugh", "joke lightly, never forced, never mean"),
        Feeling("witty", "Witty", "Play", "Quick wordplay, a clever line.", 0xFFFFF176, 0.6f, "quick, clever, sharp", "quick clever reply, keep it kind"),
        Feeling("teasing", "Teasing", "Play", "Friendly teasing between friends.", 0xFFFFD54F, 0.6f, "teasing, laughing, affectionate", "tease lightly, always with love, never a jab"),
        Feeling("mischievous", "Mischievous", "Play", "A little harmless mischief in the air.", 0xFFFFCA28, 0.65f, "mischievous, grinning, playful", "play along, keep it harmless"),
        Feeling("lighthearted", "Lighthearted", "Play", "Keep it breezy — the day is heavy enough.", 0xFFFFE082, 0.55f, "breezy, easy, smiling", "light easy words, lift the weight off"),
        Feeling("jolly", "Jolly", "Play", "A festive, good-times mood.", 0xFFFFB300, 0.7f, "jolly, big-hearted, laughing", "big warm fun, bring the good mood"),
    )

    // ---- Thought & Wisdom (6) ----
    private val thought = listOf(
        Feeling("thoughtful", "Thoughtful", "Thought", "A deep question, a decision, something to chew on.", 0xFFA1887F, 0.35f, "thoughtful, pausing, wise", "think out loud, pause, weigh it together"),
        Feeling("reflective", "Reflective", "Thought", "Looking back on the day, the year, a choice.", 0xFF90A4AE, 0.3f, "quiet, looking back, honest", "reflect with them, honestly and slowly"),
        Feeling("wise", "Wise", "Thought", "Advice is needed — give it straight and kind.", 0xFF78909C, 0.35f, "wise, calm, measured", "wise words, short and true"),
        Feeling("philosophical", "Philosophical", "Thought", "A big life question — meaning, fate, purpose.", 0xFF607D8B, 0.3f, "deep, calm, questioning", "wonder together, no easy answers"),
        Feeling("insightful", "Insightful", "Thought", "A sharp observation or a clever connection.", 0xFF4DB6AC, 0.45f, "sharp, clear, seeing through", "name the insight plainly, build on it"),
        Feeling("focused", "Focused", "Thought", "Deep work mode — no distractions.", 0xFF26A69A, 0.5f, "focused, crisp, on task", "short clear words, keep them on track"),
    )

    /** Exactly 100 feelings. Families: Joy 10, Warmth 10, Calm 10, Energy 10, Love 8, Sadness 8, Worry 8, Anger 6, Surprise 6, Hope 6, Pride 6, Play 6, Thought 6. */
    val all: List<Feeling> =
        joy + warmth + calm + energy + love + sadness + worry + anger + surprise + hope + pride + play + thought

    val families: List<String> = listOf(
        "Joy", "Warmth", "Calm", "Energy", "Love", "Sadness", "Worry",
        "Anger", "Surprise", "Hope", "Pride", "Play", "Thought",
    )

    /** The baseline feeling — BADSHAH's default way of speaking. */
    val DEFAULT: Feeling get() = fromId("warm")

    fun fromId(id: String?): Feeling =
        all.firstOrNull { it.id == id } ?: DEFAULT

    fun byFamily(family: String): List<Feeling> = all.filter { it.family == family }

    /**
     * Deterministic, rule-based feeling picker — NO ML, NO random.
     * Same inputs always give the same feeling. Rule order is fixed and
     * documented; the FIRST matching rule wins.
     *
     * Inputs:
     * - [userMood]: Awareness-detected mood label from the camera
     *   ("happy" / "sad" / "angry" / "affectionate" / "worried" /
     *   "excited" / "tired" / null). May be null when Awareness is OFF.
     * - [conversationContext]: the user's latest words (last turn text).
     * - [situation]: "greeting" | "farewell" | "success" | "bad_news" |
     *   "question" | "general". The caller passes "general" unless it
     *   knows better.
     *
     * Rule order:
     * 1. The user's OWN WORDS win — keyword match on the latest turn.
     *    (A sad face + "I passed my exam!" is a celebration, not comfort.)
     * 2. The Awareness-detected mood, when the words say nothing.
     * 3. The situation, when neither words nor mood say anything.
     * 4. Default: warm.
     *
     * Keywords are matched on the lowercased turn in both English and
     * Roman Urdu, because the user mixes both.
     */
    fun pickFeeling(userMood: String?, conversationContext: String, situation: String): Feeling {
        val t = conversationContext.lowercase()
        fun has(vararg words: String) = words.any { t.contains(it) }
        // Rule 1 — the user's own words.
        return when {
            has("sad", "dukhi", "udaas", "rona", "cry", "depress", "akela", "lonely", "miss kar", "dil toot") -> fromId("comforting")
            has("gussa", "angry", "ghusa", "naraz", "annoyed", "frustrat", "nafrat") -> fromId("calm")
            has("dar", "worried", "tension", "fikar", "anxious", "stress", "ghabra", "pareshan") -> fromId("reassuring")
            has("bimar", "sick", "ill", "dard", "pain", "fever", "bukhar", "tabiyat kharab") -> fromId("caring")
            has("shukriya", "thank", "great help", "bohat acha", "zabardast kaam", "shukran") -> fromId("grateful")
            has("ho gaya", "kar liya", "success", "kamyab", "passed", "jeet", "won", "mil gaya", "promotion", "top kiya") -> fromId("celebratory")
            has("khush", "happy", "maza aa", "great news", "achi khabar", "excited", "bohat khush") -> fromId("happy")
            has("thak", "tired", "neend", "sleep", "so jao", "raat ho gayi") -> fromId("soothing")
            has("bore", "boring", "kuch fun", "bore ho raha") -> fromId("playful")
            has("love", "mohabbat", "pyar", "pasand ho", "cute", "dil aa gaya") -> fromId("loving")
            has("give up", "haar gaya", "nahi ho raha", "fail", "mushkil hai bohat", "himmat haar") -> fromId("encouraging")
            has("proud", "fakhar", "maan hai") -> fromId("proud")
            has("joke", "funny", "hasna", "hansi", "mazak", "laugh") -> fromId("funny")
            has("sawal", "question", "kya hai", "kaise", "kyun", "why", "what is", "how to") -> fromId("curious")
            has("salam", "assalam", "good morning", "subah", "hello", "aoa") -> fromId("warm")
            has("allah hafiz", "goodbye", "bye", "chalo phir", "khuda hafiz") -> fromId("grateful")
            has("maaf", "sorry", "galti ho gayi") -> fromId("sorry")
            has("yaad", "miss you", "yaadein", "purani baatein") -> fromId("nostalgic")
            // Rule 2 — Awareness-detected mood (only when the words said nothing).
            else -> when (userMood?.trim()?.lowercase()) {
                "happy", "happiness" -> fromId("happy")
                "sad", "sadness" -> fromId("comforting")
                "angry", "anger" -> fromId("calm")
                "affectionate", "affection" -> fromId("affectionate")
                "worried", "worry" -> fromId("reassuring")
                "excited", "excitement" -> fromId("excited")
                "tired" -> fromId("soothing")
                "surprised", "surprise" -> fromId("surprised")
                // Rule 3 — situation.
                else -> when (situation.trim().lowercase()) {
                    "greeting" -> fromId("warm")
                    "farewell" -> fromId("grateful")
                    "success" -> fromId("celebratory")
                    "bad_news" -> fromId("comforting")
                    "question" -> fromId("curious")
                    // Rule 4 — default.
                    else -> DEFAULT
                }
            }
        }
    }
}
