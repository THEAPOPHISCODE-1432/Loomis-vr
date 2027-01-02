package com.loomis.stream.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class GestureRegistryTest {
    private fun baseHand(shiftX: Float = 0f, shiftY: Float = 0f): FloatArray {
        val lm = FloatArray(42)
        fun set(i: Int, x: Float, y: Float) { lm[i * 2] = x + shiftX; lm[i * 2 + 1] = y + shiftY }
        set(0, 0.50f, 0.80f)
        set(5, 0.42f, 0.52f); set(9, 0.50f, 0.50f); set(13, 0.57f, 0.52f); set(17, 0.64f, 0.55f)
        set(1, 0.41f, 0.72f); set(2, 0.36f, 0.66f); set(3, 0.39f, 0.63f); set(4, 0.42f, 0.62f)
        set(6, 0.42f, 0.42f); set(7, 0.42f, 0.50f); set(8, 0.43f, 0.58f)
        set(10, 0.50f, 0.40f); set(11, 0.50f, 0.49f); set(12, 0.50f, 0.57f)
        set(14, 0.57f, 0.42f); set(15, 0.57f, 0.51f); set(16, 0.57f, 0.59f)
        set(18, 0.64f, 0.46f); set(19, 0.64f, 0.54f); set(20, 0.63f, 0.62f)
        return lm
    }

    private fun openPalm(shiftX: Float = 0f, shiftY: Float = 0f): FloatArray = baseHand(shiftX, shiftY).apply {
        this[4 * 2] = 0.22f + shiftX; this[4 * 2 + 1] = 0.52f + shiftY
        this[8 * 2] = 0.40f + shiftX; this[8 * 2 + 1] = 0.16f + shiftY
        this[12 * 2] = 0.50f + shiftX; this[12 * 2 + 1] = 0.14f + shiftY
        this[16 * 2] = 0.60f + shiftX; this[16 * 2 + 1] = 0.17f + shiftY
        this[20 * 2] = 0.69f + shiftX; this[20 * 2 + 1] = 0.25f + shiftY
    }

    private fun frame(lm: FloatArray, ts: Long, side: HandSide = HandSide.RIGHT, conf: Float = 0.9f, pinchGap: Float = 0.8f) =
        HandFrame(side, conf, lm, FloatArray(10), pinchGap, 0.5f, 0.8f, ts)

    @Test fun recognizesStaticPosesAndConfidenceGate() {
        val reg = GestureRegistry(holdMs = 300L, cooldownMs = 500L, minConfidence = 0.5f)
        assertEquals(GestureType.OPEN_PALM, GestureRegistry.classifyStaticPose(openPalm()))
        assertEquals(GestureType.FIST, GestureRegistry.classifyStaticPose(baseHand()))
        // Low confidence is ignored.
        assertNull(reg.update(frame(openPalm(), 100L, conf = 0.2f)))
        assertNull(reg.update(frame(openPalm(), 500L, conf = 0.2f)))
    }

    @Test fun detectsSwipeRightAndCircle() {
        val unbound = GestureRegistry(holdMs = 900L, cooldownMs = 500L)
        for (i in 0..7) {
            assertNull(unbound.update(frame(baseHand(shiftX = -0.25f + i * 0.06f), ts = 1000L + i * 45L)))
        }

        val reg = GestureRegistry(holdMs = 900L, cooldownMs = 500L)
        reg.setAction(GestureType.SWIPE_RIGHT, VrInputAction.SWITCH_WINDOW)
        var swipe: GestureEvent? = null
        for (i in 0..7) {
            val ev = reg.update(frame(baseHand(shiftX = -0.25f + i * 0.06f), ts = 1000L + i * 45L))
            if (ev != null) swipe = ev
        }
        assertNotNull("Expected swipe right", swipe)
        assertEquals(GestureType.SWIPE_RIGHT, swipe!!.type)

        val reg2 = GestureRegistry(holdMs = 900L, cooldownMs = 500L)
        reg2.setAction(GestureType.CIRCLE_CW, VrInputAction.NEXT_ENVIRONMENT)
        var circle: GestureEvent? = null
        for (i in 0..11) {
            val a = i * (Math.PI * 2.0 / 10.0)
            val lm = baseHand(shiftX = (cos(a) * 0.10).toFloat(), shiftY = (sin(a) * 0.10).toFloat())
            val ev = reg2.update(frame(lm, ts = 2000L + i * 50L))
            if (ev != null) circle = ev
        }
        assertNotNull("Expected circular gesture", circle)
        assertEquals(GestureType.CIRCLE_CW, circle!!.type)
    }

    @Test fun detectsTwoHandSpreadAndCustomRecording() {
        val reg = GestureRegistry(holdMs = 250L, cooldownMs = 400L)
        val leftStart = frame(openPalm(shiftX = -0.10f), 1000L, side = HandSide.LEFT)
        val rightStart = frame(openPalm(shiftX = 0.10f), 1000L, side = HandSide.RIGHT)
        assertNull(reg.updateTwoHands(leftStart, rightStart))

        val leftWide = frame(openPalm(shiftX = -0.35f), 1120L, side = HandSide.LEFT)
        val rightWide = frame(openPalm(shiftX = 0.35f), 1120L, side = HandSide.RIGHT)
        val spread = reg.updateTwoHands(leftWide, rightWide)
        assertNotNull(spread)
        assertEquals(GestureType.TWO_HAND_SPREAD, spread!!.type)

        // Custom gesture recording
        reg.setAction(GestureType.CUSTOM_1, VrInputAction.TAKE_SCREENSHOT)
        reg.startRecording(GestureType.CUSTOM_1, "My Pose")
        val peace = baseHand().apply {
            this[8 * 2] = 0.40f; this[8 * 2 + 1] = 0.16f
            this[12 * 2] = 0.52f; this[12 * 2 + 1] = 0.15f
        }
        var saved: CustomGestureTemplate? = null
        for (i in 0 until GestureRegistry.RECORD_FRAMES) {
            saved = reg.recordSample(frame(peace, 2000L + i * 33L))
        }
        assertNotNull(saved)
        assertEquals("My Pose", saved!!.name)
        assertNull(reg.update(frame(peace, 3000L)))
        val fired = reg.update(frame(peace, 3300L))
        assertNotNull(fired)
        assertEquals(GestureType.CUSTOM_1, fired!!.type)
        assertEquals(VrInputAction.TAKE_SCREENSHOT, fired.action)
    }

    @Test fun longHoldFiresAfterRegularHold() {
        val reg = GestureRegistry(holdMs = 300L, longHoldMs = 800L, cooldownMs = 100L)
        reg.setAction(GestureType.FIST, VrInputAction.CLOSE_WINDOW)
        reg.setAction(GestureType.LONG_HOLD_FIST, VrInputAction.HOME)
        assertNull(reg.update(frame(baseHand(), 1000L)))
        val first = reg.update(frame(baseHand(), 1350L))
        assertEquals(GestureType.FIST, first?.type)
        val long = reg.update(frame(baseHand(), 1850L))
        assertEquals(GestureType.LONG_HOLD_FIST, long?.type)
        assertEquals(VrInputAction.HOME, long?.action)
    }
}
