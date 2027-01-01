package com.loomis.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/** Tests for [PoseHistory]: interpolation and the age window that rejects stale or wrong-clock lookups. */
class PoseHistoryTest {
    private val ms = 1_000_000L

    /** Rotation about the y axis by [a] radians, column-major 4x4. */
    private fun rotY(a: Float): FloatArray {
        val c = cos(a); val s = sin(a)
        return floatArrayOf(
            c, 0f, -s, 0f,
            0f, 1f, 0f, 0f,
            s, 0f, c, 0f,
            0f, 0f, 0f, 1f
        )
    }

    /** Yaw of a column-major rotation matrix (radians), in the same convention as [rotY]. */
    private fun yaw(m: FloatArray): Float = kotlin.math.atan2(m[8], m[0]).toFloat()

    private val out = FloatArray(16)

    @Test
    fun emptyHistoryReturnsFalse() {
        val h = PoseHistory(8)
        assertFalse(h.at(1000L * ms, out))
    }

    @Test
    fun clearedHistoryReturnsFalse() {
        val h = PoseHistory(8)
        h.add(1000L * ms, rotY(0.1f))
        h.clear()
        assertFalse(h.at(1000L * ms, out))
    }

    @Test
    fun interpolatesBetweenSamples() {
        val h = PoseHistory(8)
        h.add(1000L * ms, rotY(0f))
        h.add(1100L * ms, rotY(1f))
        assertTrue(h.at(1050L * ms, out))
        assertEquals(0.5f, yaw(out), 1e-3f)
    }

    @Test
    fun holdsNewestSampleShortlyAfterIt() {
        val h = PoseHistory(8)
        h.add(1000L * ms, rotY(0.2f))
        h.add(1033L * ms, rotY(0.4f))
        assertTrue(h.at(1060L * ms, out))
        assertEquals(0.4f, yaw(out), 1e-4f)
        // Too far in the future (newest sample is older than the age limit): refused.
        assertFalse(h.at(1500L * ms, out))
    }

    @Test
    fun holdsOldestSampleShortlyBeforeIt() {
        val h = PoseHistory(8)
        h.add(1000L * ms, rotY(0.3f))
        h.add(1033L * ms, rotY(0.5f))
        assertTrue(h.at(950L * ms, out))
        assertEquals(0.3f, yaw(out), 1e-4f)
        // Far in the past (a clock in another time base): refused instead of returning a wrong pose.
        assertFalse(h.at(100L * ms, out))
    }

    @Test
    fun rejectsWrongClockInEitherDirection() {
        val h = PoseHistory(8)
        var t = 5_000_000L * ms
        for (i in 0 until 20) {
            h.add(t, rotY(i * 0.01f))
            t += 33 * ms
        }
        // ARCore timestamp from a clock that started much earlier (monotonic boot clock vs elapsedRealtime).
        assertFalse(h.at(2_000_000L * ms, out))
        // Same in the other direction.
        assertFalse(h.at(60_000_000L * ms, out))
    }

    @Test
    fun rejectsStaleSamplesAfterPause() {
        val h = PoseHistory(8)
        h.add(1000L * ms, rotY(0.1f))
        h.add(1033L * ms, rotY(0.2f))
        // The app was in the background for a second: the old poses must not be used.
        assertFalse(h.at(2033L * ms, out))
    }

    @Test
    fun worksAfterWrappingAroundCapacity() {
        val h = PoseHistory(4)
        var t = 1000L * ms
        for (i in 0 until 10) {
            h.add(t, rotY(i * 0.1f))
            t += 40 * ms
        }
        val newestTime = t - 40 * ms
        assertTrue(h.at(newestTime - 60 * ms, out))
        // Samples at 8*0.1 and 7*0.1 around halfway between them.
        assertEquals(0.75f, yaw(out), 1e-3f)
        // Anything before the oldest kept sample is out of range.
        assertFalse(h.at(1000L * ms, out))
    }

    @Test
    fun blendKeepsAProperRotation() {
        val a = rotY(0.2f)
        val b = rotY(0.8f)
        PoseHistory.blend(a, b, 0.5f, out)
        // Columns are unit length and perpendicular.
        for (c in 0..2) {
            val x = out[c * 4]; val y = out[c * 4 + 1]; val z = out[c * 4 + 2]
            assertEquals(1f, x * x + y * y + z * z, 1e-4f)
        }
        val d = out[0] * out[4] + out[1] * out[5] + out[2] * out[6]
        assertEquals(0f, d, 1e-4f)
        // Midway yaw (the mixed columns point halfway between the two angles).
        assertEquals(0.5f, yaw(out), 1e-3f)
    }
}
