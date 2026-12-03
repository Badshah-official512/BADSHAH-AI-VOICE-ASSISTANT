package dev.pages.badshah222ai.ui.orb

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Earth-globe orb — shared math + bucketed frame computation
 * (EARTH-ORB-DESIGN.md, BADSHAH AI v9.0, Orb Dev 2026-12-03).
 *
 * Pure Kotlin, no UI imports: both renderers use it — [VoiceOrb] (Compose
 * Canvas, via nativeCanvas.drawPoints) and [AgenticOrbView] (android.view
 * View, via Canvas.drawPoints) — and the website module (earth-orb.js)
 * mirrors the same constants, so all three can never disagree about what
 * Earth looks like or how it turns.
 *
 * Projection convention (verified against a QA render of the poster phase):
 * unit vector x = cos(lat)·sin(lon) (east), y = sin(lat) (north),
 * z = cos(lat)·cos(lon) (toward the viewer at lon 0). Rotation angle
 * a = −centreLon: the centred longitude is −a. Eastward rotation =
 * centre longitude DECREASES over time, so land enters at the left limb
 * and exits at the right. Rest phase = Africa centred (centre lon +20°,
 * the poster frame). Tilt 0.42 rad about X, carried over from the old
 * globe — the spec reuses it, no new tilt number invented.
 *
 * Rotation: 11.25°/s, period 32 s (spec: 11°/s, 30–36 s period — 32 s
 * sits inside it; 360°/32 s = 11.25°/s).
 *
 * Perf (§7.5): the point set is ~10,000 (was ~300). Per frame the work
 * is one projection pass + one bucketed drawPoints call per bucket
 * (≤36 buckets × glow+core passes) instead of one drawCircle per dot.
 * No per-frame allocation: all working arrays are reused. If the frame
 * budget is missed, cut in this order (spec §7.5): ocean speckle →
 * sparks → orbital arc → fill density (halve) → outline density — never
 * below the recognisability floor without escalating.
 */
object EarthGlobe {

    /** Full revolution, ms. */
    const val ROTATION_PERIOD_MS = 32000L
    /** Rest / poster phase: Africa centred. */
    const val REST_CENTRE_LON_DEG = 20f
    /** Rotation rate, deg/s (360° per 32 s). */
    const val ROTATION_DEG_PER_SEC = 11.25f
    /** Globe axis tilt about X, radians (carried over from the old globe). */
    const val TILT_RAD = 0.42
    /** Rim band, as a fraction of R (brightest 0.92–0.94 R). */
    const val RIM_INNER = 0.88f
    const val RIM_OUTER = 0.95f
    /**
     * Depth → dot-size factor (QA-FIX F4, 2026-12-03 — the old
     * `(0.9 + 2.0·depth)` reached 2.56× base at the front, so front
     * outline cores were 0.0205 R (3.4× the pin) and merged into thick
     * beige bands. Pin-measured (EARTH-ORB-DESIGN.md §0): dot core
     * radius ≈ 0.006 R, glow halo ≈ 0.014 R. The new factor is
     * `(DEPTH_BASE + DEPTH_SLOPE·depthMid)`: front band (depthMid 0.83)
     * → 0.75×, so the front outline core is 0.008 R × 0.75 = 0.0060 R —
     * the pin value exactly; back band → 0.55×, so far dots stay small
     * and dim without vanishing (depth cue kept, 0.75/0.55 = 1.36×).
     * Fill front 0.0038 R, ocean front 0.0030 R, rim front 0.0075 R.
     */
    const val DEPTH_BASE = 0.50f
    const val DEPTH_SLOPE = 0.30f
    /**
     * Glow-halo radius as a multiple of the dot core radius (QA-FIX F4:
     * was 2.3×). Pin ratio halo/core = 0.014/0.006 ≈ 2.33, but our drawn
     * dot count (~5,200/frame) is ~2.4× the pin's ~2,150 bright dots, so
     * the halo is tightened to 2.0× to stop neighbouring glows merging
     * into bands: front outline halo = 0.0060 R × 2.0 = 0.0120 R
     * (pin 0.014 R, 0.86×). Both native renderers (VoiceOrb,
     * AgenticOrbView) MUST use this constant — never a local literal —
     * so they can never disagree. Website mirror: assets/earth-orb.js
     * mirrors these values (DEPTH_BASE 0.50 / DEPTH_SLOPE 0.30 /
     * GLOW_FACTOR 2.0 — QA-FIX F4 web mirror applied).
     */
    const val GLOW_FACTOR = 2.0f
    /** Continuous molten-edge ring, fraction of R. */
    const val RIM_RING_R = 0.935f
    const val RIM_RING_WIDTH = 0.012f
    /** Outer halo disc radius, fraction of R. */
    const val HALO_R = 1.12f
    /** Orbital arc radius, fraction of R; full precession, ms. */
    const val ARC_R = 1.25f
    const val ARC_PRECESSION_MS = 60000L
    /** Levitation bob (floating bubble ONLY): ±dp, period ms. */
    const val BOB_DP = 3f
    const val BOB_PERIOD_MS = 6000L

    // ---- Ember palette (measured from the pin, spec §0/§2) ----
    const val EMBER = 0xFFEE9537.toInt()      // mean bright rim
    const val RIM_HOT = 0xFFFFEA9A.toInt()    // hottest dots, near-white gold
    const val RIM_DARK = 0xFF93350A.toInt()   // median rim (outer falloff)
    const val OUTLINE = 0xFFFFE9C4.toInt()    // gold-white continent outlines
    const val FILL = 0xFFFFB35C.toInt()       // amber land fill
    const val OCEAN = 0xFFFF9E4F.toInt()      // dim amber ocean speckle
    const val THINKING_GOLD = 0xFFF6C445.toInt()

    /** Centre longitude (deg) at [elapsedMs] since the orb appeared. */
    fun centreLonDeg(elapsedMs: Long): Float {
        val t = (elapsedMs % ROTATION_PERIOD_MS) / 1000f
        return REST_CENTRE_LON_DEG - ROTATION_DEG_PER_SEC * t
    }

    /** Y-rotation angle (rad) for a centre longitude. */
    fun angleRad(centreLonDeg: Float): Double =
        -Math.toRadians(centreLonDeg.toDouble())

    /** Y-rotation angle (rad) for a Compose animated rotation 0..360°. */
    fun angleRadFromRotation(rotationDeg: Float): Double =
        angleRad(REST_CENTRE_LON_DEG - rotationDeg)

    /** Linear sRGB mix of two opaque ARGB colours; [t] = weight of [b]. */
    fun mixArgb(a: Int, b: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val r = (android.graphics.Color.red(a) +
            (android.graphics.Color.red(b) - android.graphics.Color.red(a)) * f).toInt()
        val g = (android.graphics.Color.green(a) +
            (android.graphics.Color.green(b) - android.graphics.Color.green(a)) * f).toInt()
        val bl = (android.graphics.Color.blue(a) +
            (android.graphics.Color.blue(b) - android.graphics.Color.blue(a)) * f).toInt()
        return android.graphics.Color.rgb(r, g, bl)
    }

    /**
     * Rim lighting factor for a dot at unit offset (dx, dy) from the globe
     * centre (dy positive DOWN). Light comes from the top-right: brightest
     * on the top arc and the right (east) limb, ~0.6× on the left limb,
     * ~0.45× at the bottom (measured, spec §2.3).
     */
    fun rimLightFactor(dx: Float, dy: Float): Float {
        val len = sqrt(dx * dx + dy * dy).coerceAtLeast(1e-6f)
        val dot = (dx / len) * 0.38f + (dy / len) * -0.92f
        return 0.45f + 0.55f * ((dot + 1f) / 2f)
    }

    /** Level of detail by drawn size (spec §5.3). */
    enum class Lod { FULL, STANDARD, AVATAR }

    fun lodForSizeDp(sizeDp: Float): Lod = when {
        sizeDp < 32f -> Lod.AVATAR
        sizeDp < 64f -> Lod.STANDARD
        else -> Lod.FULL
    }
}

/**
 * One reusable Earth-globe frame: projects [EarthGlobeData] once per frame
 * into depth/brightness buckets and hands the caller contiguous point
 * arrays + per-bucket paint parameters for drawPoints calls.
 *
 * Buckets: layer (outline / fill / ocean / rim) × depth band (back / mid /
 * front) × brightness bin (dim / normal / bright) = 36. Per-dot twinkle +
 * flicker + rim lighting are quantised into the 3 brightness bins, so the
 * bucketed draw keeps the pin's living shimmer without per-dot calls.
 *
 * No allocation after construction: [compute] only rewrites the arrays.
 */
class EarthGlobeFrame {

    companion object {
        const val BUCKET_COUNT = 36 // 4 layers × 3 depth bands × 3 brightness bins
        const val LAYER_RIM = 3
        private const val SPARK_COUNT = 12
        private const val AVATAR_OUTLINE = 240 // strided outline pts; ~half face front
    }

    // Precomputed unit-sphere vectors + twinkle phases (seed 222, like the
    // old globe) — built once from the packed cloud.
    private val ux = FloatArray(EarthGlobeData.POINT_COUNT)
    private val uy = FloatArray(EarthGlobeData.POINT_COUNT)
    private val uz = FloatArray(EarthGlobeData.POINT_COUNT)
    private val twinklePhase = FloatArray(EarthGlobeData.POINT_COUNT)
    /** Strided outline subset for the 26 dp avatar LOD. */
    private val avatarIndices = IntArray(AVATAR_OUTLINE)

    // Per-frame working arrays (reused, never reallocated).
    private val tmpX = FloatArray(EarthGlobeData.POINT_COUNT)
    private val tmpY = FloatArray(EarthGlobeData.POINT_COUNT)
    private val tmpBucket = IntArray(EarthGlobeData.POINT_COUNT)

    /** Contiguous projected points, 2 floats per point, bucket by bucket. */
    val xy = FloatArray(EarthGlobeData.POINT_COUNT * 2)
    /** Per bucket: float offset into [xy], point count, paint params. */
    val bucketStart = IntArray(BUCKET_COUNT)
    val bucketCount = IntArray(BUCKET_COUNT)
    val bucketColor = IntArray(BUCKET_COUNT)
    val bucketCoreAlpha = IntArray(BUCKET_COUNT)
    val bucketGlowAlpha = IntArray(BUCKET_COUNT)
    val bucketRadiusPx = FloatArray(BUCKET_COUNT)

    /** Stray sparks (outside the globe only): positions + alpha, px. */
    val sparkX = FloatArray(SPARK_COUNT)
    val sparkY = FloatArray(SPARK_COUNT)
    val sparkAlpha = IntArray(SPARK_COUNT)
    val sparkRadiusPx = FloatArray(SPARK_COUNT)
    var sparkDrawCount = 0
        private set

    /** Rim ring colour for the continuous 0.935 R stroke (feeling-tinted). */
    var rimRingColor: Int = EarthGlobe.EMBER
        private set

    // Spark constants (deterministic, seed 222).
    private val sparkBaseAngle = FloatArray(SPARK_COUNT)
    private val sparkRadiusFrac = FloatArray(SPARK_COUNT)
    private val sparkDrift = FloatArray(SPARK_COUNT)
    private val sparkLifeMs = FloatArray(SPARK_COUNT)
    private val sparkOffsetMs = FloatArray(SPARK_COUNT)
    private val sparkPeakAlpha = FloatArray(SPARK_COUNT)

    init {
        val rnd = java.util.Random(222L)
        for (i in 0 until EarthGlobeData.POINT_COUNT) {
            val lat = Math.toRadians(EarthGlobeData.lat(i).toDouble())
            val lon = Math.toRadians(EarthGlobeData.lon(i).toDouble())
            // x = east, z = toward viewer at lon 0 (see object doc).
            ux[i] = (cos(lat) * sin(lon)).toFloat()
            uy[i] = sin(lat).toFloat()
            uz[i] = (cos(lat) * cos(lon)).toFloat()
            twinklePhase[i] = (rnd.nextFloat() * 2 * PI).toFloat()
        }
        val outlineN = EarthGlobeData.OUTLINE_COUNT
        for (k in 0 until AVATAR_OUTLINE) {
            avatarIndices[k] = (k * outlineN / AVATAR_OUTLINE).coerceIn(0, outlineN - 1)
        }
        for (s in 0 until SPARK_COUNT) {
            sparkBaseAngle[s] = (rnd.nextFloat() * 2 * PI).toFloat()
            sparkRadiusFrac[s] = 1.05f + rnd.nextFloat() * 0.5f
            sparkDrift[s] = (rnd.nextFloat() - 0.5f) * 0.10f // rad/s
            sparkLifeMs[s] = 3000f + rnd.nextFloat() * 3000f
            sparkOffsetMs[s] = rnd.nextFloat() * 6000f
            sparkPeakAlpha[s] = 0.3f + rnd.nextFloat() * 0.4f
        }
    }

    /**
     * Project the globe for one frame.
     *
     * @param cx cy globe centre, px; [radius] globe radius R, px (already
     *   breathed / level-swelled by the caller).
     * @param angleRad Y-rotation angle (see [EarthGlobe.angleRad]).
     * @param timeMs wall clock, for twinkle / flicker / sparks.
     * @param level mic level 0..1 (dot size/brightness ×(1+0.45·level)).
     * @param energy feeling energy 0..1 (twinkle amplitude, rim brightness).
     * @param feelingArgb feeling colour ARGB, or null for the default ember look.
     * @param lowPower frozen globe: no rotation (caller passes the rest
     *   angle), no twinkle, no sparks/arc/ocean, rim at 0.7×.
     * @param lod layer cut-offs by size (spec §5.3).
     */
    fun compute(
        cx: Float, cy: Float, radius: Float,
        angleRad: Double, timeMs: Long,
        level: Float, energy: Float, feelingArgb: Int?,
        lowPower: Boolean, lod: EarthGlobe.Lod,
    ) {
        val ca = cos(angleRad)
        val sa = sin(angleRad)
        val tilt = EarthGlobe.TILT_RAD
        val ct = cos(tilt)
        val st = sin(tilt)
        val lvl = level.coerceIn(0f, 1f)
        val en = energy.coerceIn(0f, 1f)
        // Twinkle amplitude ±(20% + 25%·energy); frozen in low power.
        val twkAmp = if (lowPower) 0f else 0.20f + 0.25f * en
        val twBase = (timeMs % 2400L) / 2400.0 * 2 * PI
        val second = timeMs / 1000L
        val dotScale = 1f + 0.45f * lvl
        val rimEnergy = if (lowPower) 0.7f else 0.8f + 0.5f * en

        // Feeling tints the LIGHT, never repaints the Earth (spec §4.2).
        val f = feelingArgb
        val rimBase = if (f != null) EarthGlobe.mixArgb(f, EarthGlobe.EMBER, 0.5f) else EarthGlobe.EMBER
        val outlineBase = if (f != null) EarthGlobe.mixArgb(EarthGlobe.OUTLINE, f, 0.35f) else EarthGlobe.OUTLINE
        val fillBase = if (f != null) EarthGlobe.mixArgb(EarthGlobe.FILL, f, 0.55f) else EarthGlobe.FILL
        rimRingColor = rimBase

        java.util.Arrays.fill(bucketCount, 0)
        java.util.Arrays.fill(keptMask, false)
        val n = EarthGlobeData.POINT_COUNT
        val useAvatar = lod == EarthGlobe.Lod.AVATAR
        val count = if (useAvatar) AVATAR_OUTLINE else n

        // ---- Pass 1: project, classify into buckets, count. ----
        for (k in 0 until count) {
            val i = if (useAvatar) avatarIndices[k] else k
            val layer = EarthGlobeData.layer(i)
            if (lod == EarthGlobe.Lod.STANDARD && layer == EarthGlobeData.LAYER_OCEAN) continue
            if (lowPower && layer == EarthGlobeData.LAYER_OCEAN) continue
            val x = ux[i].toDouble()
            val y = uy[i].toDouble()
            val z = uz[i].toDouble()
            val xr = x * ca + z * sa
            val zr = -x * sa + z * ca
            val yr = y * ct - zr * st
            val zr2 = y * st + zr * ct
            val depth = ((zr2 + 1.0) / 2.0).toFloat()
            if (useAvatar && depth < 0.5f) continue // avatar: front dots only (~120 of 240)
            val sx = (cx + xr * radius).toFloat()
            val sy = (cy - yr * radius).toFloat()
            val dx = (sx - cx) / radius
            val dy = (sy - cy) / radius
            val rr = sqrt(dx * dx + dy * dy)
            val isRim = rr in EarthGlobe.RIM_INNER..EarthGlobe.RIM_OUTER
            val effLayer = if (isRim) LAYER_RIM else layer
            // Brightness: twinkle × 1 s flicker re-roll × rim light.
            var bright = 1f
            if (!lowPower) {
                val twk = (1f + twkAmp * sin(twBase + twinklePhase[i]).toFloat())
                    .coerceIn(0.1f, 1.45f)
                bright = twk * flicker(i, second)
                if (isRim) bright *= EarthGlobe.rimLightFactor(dx, dy)
            } else if (isRim) {
                bright = EarthGlobe.rimLightFactor(dx, dy)
            }
            val bin = when {
                bright < 0.8f -> 0
                bright < 1.15f -> 1
                else -> 2
            }
            val band = when {
                depth < 1f / 3f -> 0
                depth < 2f / 3f -> 1
                else -> 2
            }
            val bucket = (effLayer * 3 + band) * 3 + bin
            tmpX[i] = sx
            tmpY[i] = sy
            tmpBucket[i] = bucket
            keptMask[i] = true
            bucketCount[bucket]++
        }

        // ---- Pass 2: prefix sums, fill the contiguous xy array. ----
        var offset = 0
        for (b in 0 until BUCKET_COUNT) {
            bucketStart[b] = offset
            offset += bucketCount[b]
        }
        val cursor = bucketStart.copyOf()
        for (k in 0 until count) {
            val i = if (useAvatar) avatarIndices[k] else k
            if (!keptMask[i]) continue // skipped by an LOD / depth filter in pass 1
            val b = tmpBucket[i]
            val o = cursor[b] * 2
            xy[o] = tmpX[i]
            xy[o + 1] = tmpY[i]
            cursor[b]++
        }

        // ---- Per-bucket paint params. ----
        val coreLvl = 0.65f + 0.35f * lvl
        val glowLvl = 0.6f + 0.4f * lvl
        for (b in 0 until BUCKET_COUNT) {
            val layer = b / 9
            val band = (b % 9) / 3
            val bin = b % 3
            val depthMid = when (band) { 0 -> 0.165f; 1 -> 0.5f; else -> 0.83f }
            val binAlpha = when (bin) { 0 -> 0.7f; 1 -> 1.0f; else -> 1.25f }
            val baseFrac = when (layer) {
                EarthGlobeData.LAYER_OUTLINE -> 0.008f
                EarthGlobeData.LAYER_FILL -> 0.005f
                EarthGlobeData.LAYER_OCEAN -> 0.004f
                else -> 0.010f // rim (0.008 R × 1.25)
            }
            val layerAlpha = when (layer) {
                EarthGlobeData.LAYER_OUTLINE -> 1.0f
                EarthGlobeData.LAYER_FILL -> 0.8f
                EarthGlobeData.LAYER_OCEAN -> 0.27f // dim speckle, alpha 0.25 max
                else -> rimEnergy
            }
            var radiusPx = (EarthGlobe.DEPTH_BASE + EarthGlobe.DEPTH_SLOPE * depthMid) * baseFrac * radius * dotScale
            // QA-FIX F4: was (0.9 + 2.0·depthMid) — 2.56× at the front,
            // front outline core 0.0205 R = 3.4× the pin's 0.006 R. Now
            // 0.75× at the front → outline core 0.0060 R (pin value).
            if (radiusPx < 0.75f) radiusPx = 0.75f // never below 0.75 px core
            bucketRadiusPx[b] = radiusPx
            // Rim colour: ember/feeling mix → white-gold hot by band+bin.
            val hotness = (band / 2f + bin / 2f) / 2f
            bucketColor[b] = when (layer) {
                EarthGlobeData.LAYER_OUTLINE -> outlineBase
                EarthGlobeData.LAYER_FILL -> fillBase
                EarthGlobeData.LAYER_OCEAN -> EarthGlobe.OCEAN
                else -> EarthGlobe.mixArgb(rimBase, EarthGlobe.RIM_HOT, hotness)
            }
            bucketCoreAlpha[b] = ((70 + 170 * depthMid) / 255f * binAlpha * coreLvl * layerAlpha * 255f)
                .toInt().coerceIn(0, 255)
            bucketGlowAlpha[b] = ((26 + 70 * depthMid) / 255f * binAlpha * glowLvl * layerAlpha * 255f)
                .toInt().coerceIn(0, 255)
        }

        // ---- Stray sparks (full size only, never in low power). ----
        sparkDrawCount = 0
        if (lod == EarthGlobe.Lod.FULL && !lowPower) {
            val tSec = timeMs / 1000f
            for (s in 0 until SPARK_COUNT) {
                val ang = sparkBaseAngle[s] + sparkDrift[s] * tSec
                val r = sparkRadiusFrac[s] * radius
                sparkX[s] = cx + cos(ang) * r
                sparkY[s] = cy + sin(ang) * r * 0.9f
                val lifePhase = ((timeMs + sparkOffsetMs[s].toLong()) % sparkLifeMs[s].toLong()) /
                    sparkLifeMs[s]
                sparkAlpha[s] = (255f * sparkPeakAlpha[s] * sin(PI * lifePhase).toFloat())
                    .toInt().coerceIn(0, 255)
                sparkRadiusPx[s] = (0.006f + 0.006f * (s % 2)) * radius * dotScale
                sparkDrawCount++
            }
        }
    }

    // Kept-mask for pass 2: pass 1 sets keptMask[i] = true for points that
    // survive the LOD / depth filters; cleared at the start of compute.
    // (A plain BooleanArray is allocation-free after construction.)
    private val keptMask = BooleanArray(EarthGlobeData.POINT_COUNT)

    /**
     * Deterministic 8%/s flicker re-roll: each second, ~8% of dots get a
     * brightness multiplier in [0.7, 1.3] (spec §2.4). Hash of (index,
     * second) — stable within the second, no RNG state.
     */
    private fun flicker(i: Int, second: Long): Float {
        var h = (i.toLong() * 2654435761L) xor (second * 40503L)
        h = h xor (h ushr 13)
        h = h * 1274126177L
        h = h xor (h ushr 16)
        val frac = ((h ushr 8) % 100L) / 100f
        if (frac >= 0.08f) return 1f
        val mult = ((h ushr 15) % 100L) / 100f
        return 0.7f + 0.6f * mult
    }
}
