package com.loomis.stream.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerInputTest {
    @Test fun detectsControllerFamilies() {
        assertEquals(ControllerKind.XBOX, ControllerKind.detect(0x045E, "Wireless Controller"))
        assertEquals(ControllerKind.PLAYSTATION, ControllerKind.detect(0x054C, "Sony DualSense"))
        assertEquals(ControllerKind.SWITCH, ControllerKind.detect(0x057E, "Pro Controller"))
        assertEquals(ControllerKind.GENERIC, ControllerKind.detect(0x1234, "USB Gamepad"))
    }

    @Test fun deadzoneSensitivityInvertAndTriggerCalibration() {
        val cal = ControllerCalibration(
            leftDeadzone = 0.20f,
            rightDeadzone = 0.15f,
            stickSensitivity = 1.5f,
            invertRightY = true,
            rightTriggerMin = 0.10f,
            rightTriggerMax = 0.90f,
        )
        val out = FloatArray(2)
        // Inside deadzone yields exact zero.
        cal.applyStick(0.10f, -0.08f, isRight = false, out)
        assertEquals(0f, out[0], 0.0001f)
        assertEquals(0f, out[1], 0.0001f)

        // Outside deadzone scales smoothly and inverts Y when requested.
        cal.applyStick(0f, 0.80f, isRight = true, out)
        assertEquals(0f, out[0], 0.0001f)
        assertTrue("Expected inverted negative Y, got ${out[1]}", out[1] < -0.5f)

        // Trigger maps calibrated range cleanly.
        assertEquals(0f, cal.applyTrigger(0.08f, isRight = true), 0.001f)
        assertEquals(0.5f, cal.applyTrigger(0.50f, isRight = true), 0.001f)
        assertEquals(1f, cal.applyTrigger(0.95f, isRight = true), 0.001f)
    }

    @Test fun remappingAxisTriggersAndSafeDisconnectReset() {
        val customProfile = ControllerProfile(
            id = "custom",
            name = "Custom",
            leftStick = StickRole.TURN,
            rightStick = StickRole.POINTER,
            buttons = ControllerProfile.defaultButtons().toMutableMap().apply {
                this[ControllerButton.X] = VrInputAction.TAKE_SCREENSHOT
                this[ControllerButton.R2] = VrInputAction.VOICE_AI
            },
        )
        val mapper = ControllerMapper(customProfile)
        assertEquals(VrInputAction.TAKE_SCREENSHOT, mapper.onButton(ControllerButton.X, down = true))
        // Repeated identical state is ignored.
        assertNull(mapper.onButton(ControllerButton.X, down = true))
        assertTrue(mapper.isAnyButtonHeld())

        // Right trigger fires digital edge once past threshold.
        mapper.setAxis(ControllerAxis.RTRIGGER, 0.85f)
        val edges = mapper.consumeAxisButtons()
        assertEquals(1, edges.size)
        assertEquals(VrInputAction.VOICE_AI to true, edges[0])

        // Continuous frame motion maps sticks cleanly.
        mapper.setAxis(ControllerAxis.LEFT_X, 0.7f)
        mapper.setAxis(ControllerAxis.RIGHT_X, 0.6f)
        val motion = mapper.sampleFrame(0.016f)
        assertTrue(motion.hasMotion)
        assertTrue(motion.turnDelta < 0f)
        assertTrue(motion.pointerDx > 0f)

        // Disconnect resets all stuck inputs cleanly.
        mapper.reset()
        assertFalse(mapper.isAnyButtonHeld())
        assertFalse(mapper.sampleFrame(0.016f).hasMotion)
    }
}
