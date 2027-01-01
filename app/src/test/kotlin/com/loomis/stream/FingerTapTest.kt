package com.loomis.stream

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FingerTapTest {
    private val dt = 1f / 60f

    @Test fun firesOnceWhenFingerComesClose() {
        val f = FingerTap()
        // The finger is far from the keyboard: pulling back arms it (ready for the next approach).
        assertFalse(f.update(dt, true, 0.4f))
        assertTrue(f.armed)
        // Approaching: no tap until the fingertip is close enough.
        assertFalse(f.update(dt, true, FingerTap.ARM - 0.01f))
        assertFalse(f.update(dt, true, FingerTap.FIRE + 0.01f))
        assertTrue(f.armed)
        // Contact: fires exactly once.
        assertTrue(f.update(dt, true, 0.01f))
        assertTrue(f.down)
        assertFalse(f.armed)
        repeat(30) { assertFalse(f.update(dt, true, 0.0f)) }
    }

    @Test fun neverFiresBeforeFirstArming() {
        val f = FingerTap()
        // A finger that appears right in front of the keys (hand only now in view) does not type by itself.
        assertFalse(f.update(dt, true, 0.05f))
        assertFalse(f.update(dt, true, 0.04f))
        assertFalse(f.update(dt, true, 0.01f))
        assertFalse(f.down)
        // Pulled back and brought down again, it types exactly one key.
        assertFalse(f.update(dt, true, 0.1f))
        assertTrue(f.update(dt, true, 0.01f))
    }

    @Test fun restTypingNeedsFingerToLiftBetweenKeys() {
        val f = FingerTap()
        assertFalse(f.update(dt, true, 0.2f))
        assertTrue(f.update(dt, true, 0.02f))
        // Small wobble around the glass keeps contact and never types again.
        assertFalse(f.update(dt, true, 0.05f))
        assertFalse(f.update(dt, true, 0.04f))
        assertTrue(f.down)
        // Lift past RELEASE but not past ARM: contact ends, not armed yet.
        assertFalse(f.update(dt, true, 0.06f))
        assertFalse(f.down)
        assertFalse(f.armed)
        assertFalse(f.update(dt, true, 0.03f))
        assertFalse(f.down)
        // Lift fully, then the next tap fires.
        assertFalse(f.update(dt, true, 0.12f))
        assertTrue(f.armed)
        assertTrue(f.update(dt, true, 0.02f))
    }

    @Test fun cooldownBlocksDoubleFiringFromJitter() {
        val f = FingerTap()
        f.update(dt, true, 0.2f)
        assertTrue(f.update(dt, true, 0.01f))
        // A fast bounce: finger is up and armed again, but the cooldown has not passed yet.
        assertFalse(f.update(dt, true, 0.1f))
        assertFalse(f.update(dt, true, 0.01f))
        // Hold still, then a fresh approach after the cooldown fires.
        repeat(6) { f.update(dt, true, 0.1f) }
        assertTrue(f.update(dt, true, 0.01f))
    }

    @Test fun inactiveResets() {
        val f = FingerTap()
        f.update(dt, true, 0.2f)
        assertTrue(f.update(dt, true, 0.01f))
        assertFalse(f.update(dt, false, 0.01f))
        assertFalse(f.down)
        assertFalse(f.armed)
        // A stale gap while inactive must not fire.
        assertFalse(f.update(dt, false, 0.0f))
        assertFalse(f.armed)
        // Coming back needs a fresh ready signal.
        assertFalse(f.update(dt, true, 0.2f))
        assertTrue(f.update(dt, true, 0.01f))
    }
}
