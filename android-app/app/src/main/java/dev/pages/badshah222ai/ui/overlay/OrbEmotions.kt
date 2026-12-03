package dev.pages.badshah222ai.ui.overlay

import androidx.compose.ui.graphics.Color
import dev.pages.badshah222ai.domain.Feeling
import dev.pages.badshah222ai.domain.Feelings

/**
 * Team F — Voices & Feelings (BADSHAH AI v9.0, Phase 3 Dev, 2026-12-03).
 *
 * Maps each of the 100 [Feelings] to what the orb SHOWS: glow colour,
 * glow energy (how strong the halo is) and pulse speed (how fast the
 * orb breathes).
 *
 * What is live NOW (this file + the OverlayPanel / OverlayBubble edits):
 * - Glow COLOUR: the radial-gradient halo around the orb takes the
 *   feeling's [Feeling.orbColor].
 * - Glow ENERGY: the halo alpha scales with [Feeling.orbEnergy]
 *   (0.25 = soft halo, 0.60 = bright halo).
 *
 * What is NOT live yet (honest limit, open item in
 * DEV-LOG-VOICES-FEELINGS.md §7): pulse SPEED. [OrbFeelingStyle.pulseMs]
 * is the requested breathe period for the feeling (fast feeling = fast
 * pulse), but `ui/orb/VoiceOrb.kt` (Team C) hard-codes its breathe at
 * 2200 ms and takes no energy parameter. Wiring pulse speed needs a
 * `VoiceOrb` energy/pulse parameter — a Team C change, NOT done here
 * (VoiceOrb is outside Team F's file ownership). Until then the orb
 * shows colour + halo strength, and pulse stays at the orb's own pace.
 *
 * Service path (FloatingOrbService, Team C — NOT modified here): the
 * host drives the floating orb with
 * `FloatingOrbService.setOrbState(OrbState.EMOTION, argb)`; use
 * [argbFor] for the ARGB int. The [OrbState] enum is NOT modified.
 */
data class OrbFeelingStyle(
    /** Glow colour for the halo. */
    val color: Color,
    /** Glow energy 0..1 (from [Feeling.orbEnergy]). */
    val energy: Float,
    /**
     * Requested orb breathe period in ms — fast feelings pulse faster.
     * 2600 ms at energy 0, 1200 ms at energy 1. Needs a VoiceOrb
     * energy parameter to take effect (see the file header).
     */
    val pulseMs: Long,
)

object OrbEmotions {

    /** Full orb style for one feeling. */
    fun styleFor(feeling: Feeling): OrbFeelingStyle {
        val energy = feeling.orbEnergy.coerceIn(0f, 1f)
        return OrbFeelingStyle(
            color = Color(feeling.orbColor),
            energy = energy,
            pulseMs = (2600L - (energy * 1400f).toLong()).coerceIn(1200L, 2600L),
        )
    }

    fun styleForId(feelingId: String?): OrbFeelingStyle =
        styleFor(Feelings.fromId(feelingId))

    /**
     * Bridge for Team C's existing 4 Awareness emotions
     * ([OverlayEmotion]): HAPPY / SAD / ANGRY / AFFECTIONATE map to the
     * closest 100-feeling entry so the old path and the new path agree
     * on one colour per emotion. NONE maps to the BADSHAH red default.
     */
    fun styleForEmotion(emotion: OverlayEmotion): OrbFeelingStyle =
        when (emotion) {
            OverlayEmotion.HAPPY -> styleFor(Feelings.fromId("happy"))
            OverlayEmotion.SAD -> styleFor(Feelings.fromId("comforting"))
            OverlayEmotion.ANGRY -> styleFor(Feelings.fromId("calm"))
            OverlayEmotion.AFFECTIONATE -> styleFor(Feelings.fromId("affectionate"))
            OverlayEmotion.NONE -> OrbFeelingStyle(OverlayColors.Red2, 0.5f, 2200L)
        }

    /**
     * Resolve the glow colour for an overlay state: the 100-feeling
     * entry wins when present; otherwise the Awareness emotion; otherwise
     * the BADSHAH red default. Both overlays use this one function so
     * the bubble and the panel can never disagree.
     */
    fun glowColor(feeling: Feeling?, emotion: OverlayEmotion): Color =
        feeling?.let { Color(it.orbColor) }
            ?: if (emotion != OverlayEmotion.NONE) emotion.glow else OverlayColors.Red2

    /**
     * Halo alpha for a feeling (0.25 soft → 0.60 bright). No feeling =
     * [defaultAlpha], which keeps each surface's previous look (bubble
     * 0.45, panel 0.35) instead of silently changing it.
     */
    fun glowAlpha(feeling: Feeling?, defaultAlpha: Float = 0.35f): Float =
        feeling?.let { 0.25f + 0.35f * it.orbEnergy.coerceIn(0f, 1f) } ?: defaultAlpha

    /** ARGB int for `FloatingOrbService.setOrbState(EMOTION, argb)`. */
    fun argbFor(feeling: Feeling): Int {
        val c = feeling.orbColor
        return (c and 0xFFFFFFFFL).toInt()
    }
}
