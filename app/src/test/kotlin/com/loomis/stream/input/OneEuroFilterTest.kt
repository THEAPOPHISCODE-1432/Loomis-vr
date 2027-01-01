package com.loomis.stream.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class OneEuroFilterTest {
    @Test fun smoothsStaticJitterWhileTrackingFastJumps() {
        val f = OneEuroFilter(minCutoff = 1.2f, beta = 0.4f)
        // Small alternating jitter around 0.5 should be heavily damped.
        var last = 0f
        var sumDev = 0f
        for (i in 0 until 30) {
            val raw = 0.5f + if (i % 2 == 0) 0.03f else -0.03f
            last = f.filter(raw, 0.033f)
            if (i >= 10) sumDev += abs(last - 0.5f)
        }
        assertTrue("Expected jitter to be damped, avg dev=${sumDev / 20}", sumDev / 20 < 0.02f)

        // Large rapid movement should respond quickly without excessive lag.
        val jumped = f.filter(1.5f, 0.033f)
        assertTrue("Expected fast response to step jump, got $jumped", jumped > 0.72f)
    }

    @Test fun filter2DResetAndSanitizesNaN() {
        val f = OneEuroFilter2D()
        val out = FloatArray(2)
        f.filter(0.2f, 0.4f, 0.016f, out)
        assertEquals(0.2f, out[0], 0.001f)
        assertEquals(0.4f, out[1], 0.001f)

        // Non-finite values keep the previous stable state.
        f.filter(Float.NaN, Float.POSITIVE_INFINITY, 0.016f, out)
        assertEquals(0.2f, out[0], 0.001f)
        assertEquals(0.4f, out[1], 0.001f)

        f.reset()
        f.filter(0.9f, -0.3f, 0.016f, out)
        assertEquals(0.9f, out[0], 0.001f)
        assertEquals(-0.3f, out[1], 0.001f)
    }

    @Test fun snapReinitializesImmediately() {
        val f = OneEuroFilter2D()
        val out = FloatArray(2)
        f.filter(0f, 0f, 0.016f, out)
        f.snap(1f, -1f)
        f.filter(1f, -1f, 0.016f, out)
        assertEquals(1f, out[0], 0.001f)
        assertEquals(-1f, out[1], 0.001f)
        assertFalse(out[0].isNaN())
    }
}
