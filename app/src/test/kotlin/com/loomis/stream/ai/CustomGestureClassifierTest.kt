package com.loomis.stream.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class CustomGestureClassifierTest {
    private fun baseHand(): FloatArray {
        val lm = FloatArray(42)
        fun set(i: Int, x: Float, y: Float) { lm[i * 2] = x; lm[i * 2 + 1] = y }
        // Wrist at (0.5, 0.8), middle MCP (9) at (0.5, 0.5) => palm = 0.30
        set(0, 0.50f, 0.80f)
        set(9, 0.50f, 0.50f)
        set(5, 0.42f, 0.52f)
        set(2, 0.36f, 0.66f)
        set(4, 0.42f, 0.62f) // thumb tucked by default
        // All fingers curled by default: PIP farther than TIP
        set(6, 0.42f, 0.42f); set(8, 0.43f, 0.58f)
        set(10, 0.50f, 0.40f); set(12, 0.50f, 0.57f)
        set(14, 0.57f, 0.42f); set(16, 0.57f, 0.59f)
        set(18, 0.64f, 0.46f); set(20, 0.63f, 0.62f)
        return lm
    }

    @Test fun classifiesPeaceFistThumbsUpAndPointUp() {
        val fist = baseHand()
        assertEquals(CustomGesture.FIST, CustomGestureClassifier.classifyInstant(fist))

        val peace = baseHand().apply {
            this[8 * 2] = 0.40f; this[8 * 2 + 1] = 0.16f
            this[12 * 2] = 0.52f; this[12 * 2 + 1] = 0.15f
        }
        assertEquals(CustomGesture.PEACE_SIGN, CustomGestureClassifier.classifyInstant(peace))

        val pointUp = baseHand().apply {
            this[8 * 2] = 0.42f; this[8 * 2 + 1] = 0.16f
        }
        assertEquals(CustomGesture.POINT_UP, CustomGestureClassifier.classifyInstant(pointUp))

        val thumbsUp = baseHand().apply {
            this[4 * 2] = 0.24f; this[4 * 2 + 1] = 0.42f
        }
        assertEquals(CustomGesture.THUMBS_UP, CustomGestureClassifier.classifyInstant(thumbsUp))
    }

    @Test fun debouncesWithHoldAndCooldown() {
        val clf = CustomGestureClassifier(holdMs = 500L, cooldownMs = 1500L)
        val peace = baseHand().apply {
            this[8 * 2] = 0.40f; this[8 * 2 + 1] = 0.16f
            this[12 * 2] = 0.52f; this[12 * 2 + 1] = 0.15f
        }
        assertEquals(CustomGesture.NONE, clf.update(peace, 1000L))
        assertEquals(CustomGesture.NONE, clf.update(peace, 1400L))
        assertEquals(CustomGesture.PEACE_SIGN, clf.update(peace, 1520L))
        // Cooldown prevents immediate re-trigger.
        assertEquals(CustomGesture.NONE, clf.update(peace, 2000L))
        assertEquals(CustomGesture.NONE, clf.update(peace, 2800L))
        // After cooldown expires (1520 + 1500 = 3020), a new hold fires again.
        assertEquals(CustomGesture.NONE, clf.update(peace, 3100L))
        assertEquals(CustomGesture.PEACE_SIGN, clf.update(peace, 3620L))
    }
}
