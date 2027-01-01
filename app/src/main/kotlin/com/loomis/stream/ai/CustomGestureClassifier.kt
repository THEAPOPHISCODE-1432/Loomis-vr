package com.loomis.stream.ai

import kotlin.math.hypot

/**
 * Pure-Kotlin custom hand gesture classifier working on MediaPipe's 21 normalized 2D landmarks
 * (x0, y0, x1, y1, ... -> 42 floats). Debounces via hold time + cooldown so gestures never misfire.
 */
enum class CustomGesture(val label: String) {
    NONE(""),
    PEACE_SIGN("Peace (Voice AI)"),
    FIST("Fist (Close window)"),
    THUMBS_UP("Thumbs up (Save workspace)"),
    POINT_UP("Point up (Organize windows)"),
}

class CustomGestureClassifier(
    private val holdMs: Long = 520L,
    private val cooldownMs: Long = 1600L,
) {
    private var candidate = CustomGesture.NONE
    private var candidateSince = 0L
    private var hasFired = false
    private var lastFiredAt = 0L

    fun reset() {
        candidate = CustomGesture.NONE
        candidateSince = 0L
    }

    /** Returns a [CustomGesture] on the frame it finishes holding; otherwise [CustomGesture.NONE]. */
    fun update(landmarks: FloatArray, nowMs: Long): CustomGesture {
        if (landmarks.size < 42) {
            reset()
            return CustomGesture.NONE
        }
        if (hasFired && nowMs - lastFiredAt < cooldownMs) return CustomGesture.NONE
        val detected = classifyInstant(landmarks)
        if (detected == CustomGesture.NONE) {
            reset()
            return CustomGesture.NONE
        }
        if (detected != candidate) {
            candidate = detected
            candidateSince = nowMs
            return CustomGesture.NONE
        }
        if (nowMs - candidateSince >= holdMs) {
            hasFired = true
            lastFiredAt = nowMs
            reset()
            return detected
        }
        return CustomGesture.NONE
    }

    companion object {
        private fun dist(lm: FloatArray, a: Int, b: Int): Float =
            hypot(lm[a * 2] - lm[b * 2], lm[a * 2 + 1] - lm[b * 2 + 1])

        /**
         * Stateless geometric classification using wrist-to-tip vs wrist-to-PIP ratios (scale invariant!).
         * Landmark indices follow MediaPipe Hand Landmarker:
         * wrist=0, thumb(2,4), index(6,8), middle(10,12), ring(14,16), pinky(18,20).
         */
        fun classifyInstant(lm: FloatArray): CustomGesture {
            if (lm.size < 42) return CustomGesture.NONE
            val palm = dist(lm, 0, 9).coerceAtLeast(0.02f)

            fun extended(pip: Int, tip: Int): Boolean = dist(lm, 0, tip) > dist(lm, 0, pip) * 1.18f && dist(lm, 0, tip) > palm * 1.15f
            fun curled(pip: Int, tip: Int): Boolean = dist(lm, 0, tip) < dist(lm, 0, pip) * 1.05f

            val idxExt = extended(6, 8)
            val midExt = extended(10, 12)
            val rngExt = extended(14, 16)
            val pnkExt = extended(18, 20)

            val idxCurl = curled(6, 8)
            val midCurl = curled(10, 12)
            val rngCurl = curled(14, 16)
            val pnkCurl = curled(18, 20)

            // Thumb raised upward (smaller y in image coordinates) and far from index knuckle (5).
            val thumbFar = dist(lm, 4, 5) > palm * 0.55f
            val thumbUp = lm[4 * 2 + 1] < lm[2 * 2 + 1] - palm * 0.25f

            // Index tip pointing upward (y smaller than PIP).
            val idxUp = lm[8 * 2 + 1] < lm[6 * 2 + 1] - palm * 0.20f

            return when {
                idxExt && midExt && rngCurl && pnkCurl -> CustomGesture.PEACE_SIGN
                idxExt && idxUp && midCurl && rngCurl && pnkCurl && !thumbUp -> CustomGesture.POINT_UP
                thumbUp && thumbFar && idxCurl && midCurl && rngCurl && pnkCurl -> CustomGesture.THUMBS_UP
                !thumbUp && idxCurl && midCurl && rngCurl && pnkCurl && dist(lm, 4, 8) < palm * 0.9f -> CustomGesture.FIST
                else -> CustomGesture.NONE
            }
        }
    }
}
