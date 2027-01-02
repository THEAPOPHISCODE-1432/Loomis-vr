package com.loomis.stream.spatial

import kotlin.math.exp

/**
 * Pure-Kotlin Apple Vision Pro–style real-world spatial optics, immersion blending,
 * obstacle safety breakthrough, ambient light adaptation, and depth occlusion math.
 * Zero Android dependencies so every behavior is unit-testable on the JVM.
 */
data class RealWorldConfig(
    val immersionPct: Int = 100,
    val roomDimPct: Int = 0,
    val depthOcclusion: Boolean = true,
    val lightMatching: Boolean = true,
    val safetyBreakthrough: Boolean = true,
    val surfaceSnapPreview: Boolean = true,
) {
    fun clamped(): RealWorldConfig = copy(
        immersionPct = immersionPct.coerceIn(0, 100),
        roomDimPct = roomDimPct.coerceIn(0, 85),
    )

    val immersion: Float get() = immersionPct.coerceIn(0, 100) / 100f
    val roomDim: Float get() = roomDimPct.coerceIn(0, 85) / 100f
}

object ImmersionBlender {
    /**
     * Effective environment blend (0 = real room passthrough only, 1 = full environment),
     * pulled smoothly toward 0 whenever [breakthrough] rises (fast movement or wall proximity).
     */
    fun effectiveImmersion(
        userImmersion: Float,
        breakthrough: Float,
        isCameraSelected: Boolean,
    ): Float {
        if (isCameraSelected) return 0f
        val base = userImmersion.coerceIn(0f, 1f)
        val bt = breakthrough.coerceIn(0f, 1f)
        return (base * (1f - bt)).coerceIn(0f, 1f)
    }

    /**
     * Room multiplier for dimming the physical room behind floating windows (Vision Pro spotlight dimmer).
     * Never crushes the room to pure black so spatial awareness remains intact.
     */
    fun roomDimScale(roomDim: Float, breakthrough: Float): Float {
        val effectiveDim = roomDim.coerceIn(0f, 0.85f) * (1f - breakthrough.coerceIn(0f, 1f))
        return (1f - effectiveDim * 0.85f).coerceIn(0.25f, 1f)
    }
}

/**
 * Estimates a 0..1 passthrough safety breakthrough factor when the user walks quickly
 * or steps too close to a scanned vertical wall.
 * Asymmetric easing attacks quickly (~220 ms) and releases calmly (~650 ms).
 */
class SafetyBreakthrough {
    var value: Float = 0f
        private set

    fun reset() {
        value = 0f
    }

    fun update(speedMps: Float, nearestWallDistM: Float, enabled: Boolean, dt: Float): Float {
        if (!enabled) {
            value = 0f
            return 0f
        }
        val safeDt = dt.coerceIn(0.001f, 0.1f)
        val speedFactor = if (speedMps.isFinite()) ((speedMps - SPEED_START_MPS) / (SPEED_FULL_MPS - SPEED_START_MPS)).coerceIn(0f, 1f) else 0f
        val wallFactor = if (nearestWallDistM.isFinite()) {
            ((WALL_START_M - nearestWallDistM) / (WALL_START_M - WALL_FULL_M)).coerceIn(0f, 1f)
        } else {
            0f
        }
        val target = maxOf(speedFactor, wallFactor)
        val rate = if (target > value) ATTACK_RATE else RELEASE_RATE
        value += (target - value) * (1f - exp(-safeDt * rate))
        if (value < 0.004f && target == 0f) value = 0f
        return value
    }

    companion object {
        const val SPEED_START_MPS = 0.75f
        const val SPEED_FULL_MPS = 1.45f
        const val WALL_START_M = 0.62f
        const val WALL_FULL_M = 0.26f
        private const val ATTACK_RATE = 9.0f
        private const val RELEASE_RATE = 2.6f
    }
}

/**
 * Smoothly adapts virtual window glass tint, specular rim brightness, and contact shadow weight
 * to ARCore LightEstimate (AMBIENT_INTENSITY) readings.
 */
class LightAdapter {
    var amp: Float = 1f
        private set
    var tintR: Float = 1f
        private set
    var tintG: Float = 1f
        private set
    var tintB: Float = 1f
        private set
    var shadowScale: Float = 1f
        private set

    fun reset() {
        amp = 1f
        tintR = 1f
        tintG = 1f
        tintB = 1f
        shadowScale = 1f
    }

    fun update(
        enabled: Boolean,
        valid: Boolean,
        pixelIntensity: Float,
        corrR: Float,
        corrG: Float,
        corrB: Float,
        dt: Float,
    ) {
        val safeDt = dt.coerceIn(0.001f, 0.2f)
        val targetAmp: Float
        val targetR: Float
        val targetG: Float
        val targetB: Float
        val targetShadow: Float

        if (!enabled || !valid || !pixelIntensity.isFinite() || !corrR.isFinite() || !corrG.isFinite() || !corrB.isFinite()) {
            targetAmp = 1f
            targetR = 1f
            targetG = 1f
            targetB = 1f
            targetShadow = 1f
        } else {
            // ARCore pixelIntensity centers around ~0.5 in indoor lighting and ~0.8-1.0 in daylight.
            val norm = (pixelIntensity / 0.55f).coerceIn(0.35f, 1.45f)
            targetAmp = (0.72f + 0.34f * norm).coerceIn(0.72f, 1.18f)
            // Keep color adaptation subtle so UI text and app content stay color-accurate.
            val sum = (corrR + corrG + corrB).coerceAtLeast(0.001f)
            val avg = sum / 3f
            targetR = (1f + ((corrR / avg) - 1f) * 0.35f).coerceIn(0.84f, 1.16f)
            targetG = (1f + ((corrG / avg) - 1f) * 0.35f).coerceIn(0.84f, 1.16f)
            targetB = (1f + ((corrB / avg) - 1f) * 0.35f).coerceIn(0.84f, 1.16f)
            // Bright daylight rooms cast crisper contact shadows; dim rooms soften them slightly.
            targetShadow = (0.65f + 0.45f * norm).coerceIn(0.65f, 1.25f)
        }

        val k = 1f - exp(-safeDt * 3.5f)
        amp += (targetAmp - amp) * k
        tintR += (targetR - tintR) * k
        tintG += (targetG - tintG) * k
        tintB += (targetB - tintB) * k
        shadowScale += (targetShadow - shadowScale) * k
    }
}

/**
 * Helpers for ARCore ImageFormat.DEPTH16 parsing and soft-edge real-world occlusion.
 * Margin defaults to 0.10 m so windows anchored WALL_GAP (0.04 m) in front of scanned walls
 * are never clipped by noisy depth against their own wall while hands/objects occlude cleanly.
 */
object DepthOcclusionMath {
    const val DEFAULT_MARGIN_M = 0.10f
    const val DEFAULT_SOFT_BAND_M = 0.14f
    const val MIN_VALID_MM = 80
    const val MAX_VALID_MM = 6000

    /** Decodes little-endian DEPTH16 bytes, masking out the top 3 confidence bits per spec. */
    fun decodeDepthMm(loByte: Int, hiByte: Int): Int {
        val raw = (loByte and 0xFF) or ((hiByte and 0xFF) shl 8)
        return raw and 0x1FFF
    }

    /** Returns visibility alpha (1 = fully visible, 0 = occluded behind closer real geometry). */
    fun visibility(
        realDepthM: Float,
        virtualDepthM: Float,
        marginM: Float = DEFAULT_MARGIN_M,
        softBandM: Float = DEFAULT_SOFT_BAND_M,
    ): Float {
        if (!realDepthM.isFinite() || realDepthM <= MIN_VALID_MM / 1000f || realDepthM >= MAX_VALID_MM / 1000f) {
            return 1f
        }
        val diff = virtualDepthM - realDepthM
        if (diff <= marginM) return 1f
        val band = softBandM.coerceAtLeast(0.01f)
        val t = ((diff - marginM) / band).coerceIn(0f, 1f)
        // Smoothstep fade from 1 -> 0 across [marginM, marginM + softBandM].
        val s = t * t * (3f - 2f * t)
        return (1f - s).coerceIn(0f, 1f)
    }
}
