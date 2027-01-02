package com.loomis.stream.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandModelTest {
    private fun baseHand(): FloatArray {
        val lm = FloatArray(42)
        fun set(i: Int, x: Float, y: Float) { lm[i * 2] = x; lm[i * 2 + 1] = y }
        set(0, 0.50f, 0.80f) // wrist
        set(5, 0.42f, 0.52f); set(9, 0.50f, 0.50f); set(13, 0.57f, 0.52f); set(17, 0.64f, 0.55f)
        set(1, 0.41f, 0.72f); set(2, 0.36f, 0.66f); set(3, 0.39f, 0.63f); set(4, 0.42f, 0.62f)
        set(6, 0.42f, 0.42f); set(7, 0.42f, 0.50f); set(8, 0.43f, 0.58f)
        set(10, 0.50f, 0.40f); set(11, 0.50f, 0.49f); set(12, 0.50f, 0.57f)
        set(14, 0.57f, 0.42f); set(15, 0.57f, 0.51f); set(16, 0.57f, 0.59f)
        set(18, 0.64f, 0.46f); set(19, 0.64f, 0.54f); set(20, 0.63f, 0.62f)
        return lm
    }

    @Test fun recognizesExtendedVsCurledFingers() {
        val lm = baseHand().apply {
            // Extend index straight up
            this[6 * 2] = 0.42f; this[6 * 2 + 1] = 0.38f
            this[7 * 2] = 0.42f; this[7 * 2 + 1] = 0.27f
            this[8 * 2] = 0.42f; this[8 * 2 + 1] = 0.16f
        }
        val fingers = HandKinematics.extractFingers(lm)
        assertTrue("Expected index extended, got ${fingers[1].extension}", fingers[1].isExtended)
        assertTrue("Expected middle curled, got ${fingers[2].extension}", fingers[2].isCurled)
        assertTrue("Expected ring curled, got ${fingers[3].extension}", fingers[3].isCurled)
        assertTrue("Expected pinky curled, got ${fingers[4].extension}", fingers[4].isCurled)
    }

    @Test fun lowLightGammaLutBrightensShadowsAndPreservesAlpha() {
        val dark = IntArray(64) { 0xFF202020.toInt() }
        val luma = HandKinematics.estimateLuma(dark, step = 1)
        assertTrue(luma < 40f)
        val gamma = HandKinematics.recommendedGamma(luma)
        assertTrue("Expected brightening gamma < 0.7, got $gamma", gamma < 0.7f)
        val lut = HandKinematics.buildGammaLut(gamma)
        HandKinematics.applyLutInPlace(dark, lut)
        val r = (dark[0] ushr 16) and 0xFF
        val a = (dark[0] ushr 24) and 0xFF
        assertEquals(0xFF, a)
        assertTrue("Expected brightened pixel > 0x20 (32), got $r", r > 50)
    }

    @Test fun handednessAndPinchCalibration() {
        assertEquals(HandSide.LEFT, HandSide.fromLabel("Left"))
        assertEquals(HandSide.RIGHT, HandSide.fromLabel("right"))
        assertEquals(HandSide.UNKNOWN, HandSide.fromLabel(null))
        val scale = HandKinematics.calibratePinchScale(openGap = 0.90f, closedGap = 0.20f)
        assertTrue(scale in 0.75f..1.35f)
    }
}
