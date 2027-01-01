package com.loomis.stream.ai

import com.loomis.stream.input.GestureRegistry
import com.loomis.stream.input.GestureType

/**
 * Backward-compatible wrapper around [GestureRegistry] preserving the original Phase 2 API
 * and unit tests while sharing the unified hand-pose classification logic.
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
        fun classifyInstant(lm: FloatArray): CustomGesture = when (GestureRegistry.classifyStaticPose(lm)) {
            GestureType.PEACE_SIGN -> CustomGesture.PEACE_SIGN
            GestureType.POINTING -> CustomGesture.POINT_UP
            GestureType.THUMBS_UP -> CustomGesture.THUMBS_UP
            GestureType.FIST -> CustomGesture.FIST
            else -> CustomGesture.NONE
        }
    }
}
