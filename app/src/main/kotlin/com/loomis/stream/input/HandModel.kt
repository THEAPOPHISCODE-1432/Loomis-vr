package com.loomis.stream.input

import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sqrt

/** Handedness reported by MediaPipe HandLandmarker. */
enum class HandSide(val label: String) {
    LEFT("Left"),
    RIGHT("Right"),
    UNKNOWN("Unknown");

    companion object {
        fun fromLabel(raw: String?): HandSide = when (raw?.lowercase()) {
            "left" -> LEFT
            "right" -> RIGHT
            else -> UNKNOWN
        }
    }
}

/** Individual finger index matching MediaPipe 21-landmark topology. */
enum class FingerId(val label: String, val mcp: Int, val pip: Int, val dip: Int, val tip: Int) {
    THUMB("Thumb", 1, 2, 3, 4),
    INDEX("Index", 5, 6, 7, 8),
    MIDDLE("Middle", 9, 10, 11, 12),
    RING("Ring", 13, 14, 15, 16),
    PINKY("Pinky", 17, 18, 19, 20),
}

/** Per-finger kinematic state extracted from one hand's 21 landmarks. */
data class FingerState(
    val id: FingerId,
    /** 0 = tightly curled, 1 = fully extended. */
    val extension: Float,
    /** Approximate bend angle at the middle joint in degrees (0 = straight, 140+ = curled). */
    val curlDeg: Float,
    val tipX: Float,
    val tipY: Float,
) {
    val isExtended: Boolean get() = extension >= 0.62f
    val isCurled: Boolean get() = extension <= 0.36f
}

/** Snapshot of one tracked hand emitted by [com.loomis.stream.CameraFeed]. */
class HandFrame(
    val side: HandSide,
    val confidence: Float,
    /** 21 normalized 2D image coordinates (x0, y0, ... x20, y20). */
    val landmarks: FloatArray,
    /** 5 projected view-angle tangent fingertip pairs (thumb..pinky). */
    val tips: FloatArray,
    /** Thumb-to-index 3D distance divided by palm size (0 = touching, 1+ = open). */
    val pinchGap: Float,
    /** Approximate camera-to-hand distance in meters. */
    val depthMeters: Float,
    /** 1 = palm facing camera/user, -1 = back of hand, 0 = unknown. */
    val palmFacing: Float,
    val timestampMs: Long,
) {
    val fingers: Array<FingerState> by lazy(LazyThreadSafetyMode.NONE) {
        HandKinematics.extractFingers(landmarks)
    }

    /** Normalized 5-float signature of finger extension (0..1) for custom gesture templates. */
    fun extensionSignature(): FloatArray = FloatArray(5) { fingers[it].extension }

    /** Wrist (0) normalized position in image space. */
    val wristX: Float get() = if (landmarks.size >= 2) landmarks[0] else 0.5f
    val wristY: Float get() = if (landmarks.size >= 2) landmarks[1] else 0.5f

    /** Palm center estimated as average of wrist (0) and middle MCP (9). */
    val palmCenterX: Float get() = if (landmarks.size >= 20) (landmarks[0] + landmarks[18]) * 0.5f else wristX
    val palmCenterY: Float get() = if (landmarks.size >= 20) (landmarks[1] + landmarks[19]) * 0.5f else wristY
}

/** Configurable hand tracking & calibration parameters (no Android deps). */
data class HandTrackingConfig(
    val sensitivity: Float = 1.0f,
    val minDetectionConfidence: Float = 0.40f,
    val minPresenceConfidence: Float = 0.35f,
    val minTrackingConfidence: Float = 0.35f,
    val gestureMinConfidence: Float = 0.25f,
    val oneEuroMinCutoff: Float = OneEuroFilter.DEFAULT_MIN_CUTOFF,
    val oneEuroBeta: Float = OneEuroFilter.DEFAULT_BETA,
    val lowLightBoost: Boolean = false,
    val pinchScaleBias: Float = 1.0f,
    val recoveryHoldFrames: Int = 10,
) {
    fun clamped(): HandTrackingConfig = copy(
        sensitivity = sensitivity.coerceIn(0.5f, 2.2f),
        minDetectionConfidence = minDetectionConfidence.coerceIn(0.20f, 0.85f),
        minPresenceConfidence = minPresenceConfidence.coerceIn(0.20f, 0.85f),
        minTrackingConfidence = minTrackingConfidence.coerceIn(0.20f, 0.85f),
        gestureMinConfidence = gestureMinConfidence.coerceIn(0.20f, 0.90f),
        oneEuroMinCutoff = oneEuroMinCutoff.coerceIn(0.3f, 8.0f),
        oneEuroBeta = oneEuroBeta.coerceIn(0.02f, 2.5f),
        pinchScaleBias = pinchScaleBias.coerceIn(0.75f, 1.35f),
        recoveryHoldFrames = recoveryHoldFrames.coerceIn(4, 24),
    )
}

/** Pure-Kotlin hand joint math and lightweight low-light adaptation utilities. */
object HandKinematics {
    fun dist2(lm: FloatArray, a: Int, b: Int): Float =
        hypot(lm[a * 2] - lm[b * 2], lm[a * 2 + 1] - lm[b * 2 + 1])

    /** Joint angle bend at [mid] in degrees (0 = straight line, 180 = folded back). */
    fun bendAngleDeg(lm: FloatArray, a: Int, mid: Int, b: Int): Float {
        val ux = lm[a * 2] - lm[mid * 2]
        val uy = lm[a * 2 + 1] - lm[mid * 2 + 1]
        val vx = lm[b * 2] - lm[mid * 2]
        val vy = lm[b * 2 + 1] - lm[mid * 2 + 1]
        val den = (hypot(ux, uy) * hypot(vx, vy)).coerceAtLeast(1e-6f)
        val dot = ((ux * vx + uy * vy) / den).coerceIn(-1f, 1f)
        val interior = acos(dot) * (180f / Math.PI.toFloat())
        return (180f - interior).coerceIn(0f, 180f)
    }

    /** Computes [FingerState] for all 5 fingers from 21 normalized 2D landmarks (42 floats). */
    fun extractFingers(lm: FloatArray): Array<FingerState> {
        if (lm.size < 42) {
            return Array(5) { FingerState(FingerId.entries[it], 0f, 0f, 0f, 0f) }
        }
        val palm = dist2(lm, 0, 9).coerceAtLeast(0.02f)
        return Array(5) { idx ->
            val f = FingerId.entries[idx]
            val ext = if (f == FingerId.THUMB) {
                // Thumb extension combines distance from index MCP (5) and straightness at IP joint (3).
                val spread = (dist2(lm, 4, 5) / (palm * 0.85f)).coerceIn(0f, 1.3f)
                val curl = bendAngleDeg(lm, 2, 3, 4)
                ((spread * 0.72f) + ((1f - (curl / 110f)).coerceIn(0f, 1f) * 0.35f)).coerceIn(0f, 1f)
            } else {
                val tipToWrist = dist2(lm, 0, f.tip)
                val pipToWrist = dist2(lm, 0, f.pip).coerceAtLeast(0.01f)
                val ratioScore = ((tipToWrist / pipToWrist - 0.82f) / 0.60f).coerceIn(0f, 1f)
                val curl = bendAngleDeg(lm, f.mcp, f.pip, f.tip)
                val angleScore = (1f - (curl / 135f)).coerceIn(0f, 1f)
                (ratioScore * 0.60f + angleScore * 0.40f).coerceIn(0f, 1f)
            }
            val curlDeg = if (f == FingerId.THUMB) bendAngleDeg(lm, 2, 3, 4) else bendAngleDeg(lm, f.mcp, f.pip, f.tip)
            FingerState(f, ext, curlDeg, lm[f.tip * 2], lm[f.tip * 2 + 1])
        }
    }

    /** Computes recommended gamma (< 1 brightens shadows) from an average luma value (0..255). */
    fun recommendedGamma(avgLuma: Float): Float = when {
        avgLuma >= 95f -> 1.0f
        avgLuma >= 65f -> 0.82f
        avgLuma >= 40f -> 0.66f
        else -> 0.54f
    }

    /** Builds a 256-entry RGB gamma + mild contrast lookup table for fast worker-thread low-light boost. */
    fun buildGammaLut(gamma: Float): ByteArray {
        val g = gamma.coerceIn(0.45f, 1.5f)
        val lut = ByteArray(256)
        for (i in 0 until 256) {
            val n = (i / 255f).pow(g)
            val v = (n * 255f).toInt().coerceIn(0, 255)
            lut[i] = v.toByte()
        }
        return lut
    }

    /** Estimates average luminance (0..255) from packed ARGB pixels using fast strided sampling. */
    fun estimateLuma(argb: IntArray, step: Int = 16): Float {
        if (argb.isEmpty()) return 128f
        val s = step.coerceAtLeast(1)
        var sum = 0L
        var count = 0L
        var i = 0
        while (i < argb.size) {
            val p = argb[i]
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            sum += (r * 30 + g * 59 + b * 11) / 100
            count++
            i += s
        }
        return if (count == 0L) 128f else sum.toFloat() / count
    }

    /** Applies [lut] in-place to RGB channels of ARGB pixels while preserving alpha. */
    fun applyLutInPlace(argb: IntArray, lut: ByteArray) {
        if (lut.size < 256) return
        for (i in argb.indices) {
            val p = argb[i]
            val a = p and 0xFF000000.toInt()
            val r = lut[(p ushr 16) and 0xFF].toInt() and 0xFF
            val g = lut[(p ushr 8) and 0xFF].toInt() and 0xFF
            val b = lut[p and 0xFF].toInt() and 0xFF
            argb[i] = a or (r shl 16) or (g shl 8) or b
        }
    }

    /**
     * Computes pinch calibration scale factor from observed open/closed thumb-index gaps.
     * Ensures users with smaller/larger hands or different camera distances calibrate comfortably.
     */
    fun calibratePinchScale(openGap: Float, closedGap: Float): Float {
        val span = (openGap - closedGap).coerceAtLeast(0.15f)
        val mid = (openGap + closedGap) * 0.5f
        val idealMid = 0.41f
        val scale = (mid / idealMid) * (0.65f / span).coerceIn(0.85f, 1.15f)
        return scale.coerceIn(0.75f, 1.35f)
    }

    /** Root-mean-square distance between two 5-finger extension signatures. */
    fun signatureDistance(a: FloatArray, b: FloatArray): Float {
        val n = minOf(a.size, b.size, 5)
        if (n == 0) return 1f
        var sum = 0f
        for (i in 0 until n) {
            val d = a[i] - b[i]
            sum += d * d
        }
        return sqrt(sum / n)
    }
}
