package com.loomis.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Tests for the two room-tracking filters: [ViewLock] (orientation anchor) and [EyeSmooth] (eye position). */
class TrackingTest {
    private val dt = 1f / 30f
    private val dtNs = 33_333_333L

    // ---- helpers ----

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

    private val identity = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f
    )

    /** Rotation angle (radians) between the rotation parts of [a] and [b]. */
    private fun angle(a: FloatArray, b: FloatArray): Float {
        var tr = 0f
        for (c in 0..2) for (r in 0..2) tr += a[c * 4 + r] * b[c * 4 + r]
        return acos(((tr - 1f) * 0.5f).coerceIn(-1f, 1f))
    }

    /** Pose with the translation at columns 12..14 set (as ARCore writes it). */
    private fun pose(x: Float, y: Float, z: Float): FloatArray {
        val m = FloatArray(16)
        m[0] = 1f; m[5] = 1f; m[10] = 1f; m[15] = 1f
        m[12] = x; m[13] = y; m[14] = z
        return m
    }

    /** Deterministic noise sequence with zero mean and standard deviation [sd]. */
    private class Noise(sd: Float) {
        private var s = 12345L
        private val scale = sd * sqrt(12f) / 2f
        fun next(): Float {
            s = (s * 1103515245L + 12345L) and 0x7fffffffL
            val u = ((s shr 8) and 0xffff).toFloat() / 65535f * 2f - 1f // uniform in [-1, 1]
            return u * scale
        }
    }

    // ---- ViewLock ----

    @Test fun viewLockInactiveUntilAnchored() {
        val v = ViewLock()
        val out = FloatArray(16)
        assertFalse(v.apply(identity, out))
        assertFalse(v.active)
    }

    @Test fun viewLockFirstAnchorSnaps() {
        val v = ViewLock()
        val out = FloatArray(16)
        v.anchor(rotY(0.3f), identity, dt)
        assertTrue(v.active)
        assertTrue(v.apply(identity, out))
        assertTrue(angle(out, rotY(0.3f)) < 1e-3f)
    }

    @Test fun viewLockAppliesRotationSinceAnchor() {
        val v = ViewLock()
        val out = FloatArray(16)
        v.anchor(rotY(0.2f), identity, dt)
        v.apply(rotY(0.15f), out)
        // out = anchor * gyro = rotation by 0.35 rad.
        assertTrue(angle(out, rotY(0.35f)) < 1e-3f)
    }

    @Test fun viewLockEasesFrameNoise() {
        val v = ViewLock()
        val out = FloatArray(16)
        val d = 0.01f
        v.anchor(identity, identity, dt)
        // Alternate the ARCore anchor by +-d every frame: the eased anchor must stay near the middle.
        var worst = 0f
        for (i in 0 until 120) {
            v.anchor(rotY(if (i % 2 == 0) d else -d), identity, dt)
            v.apply(identity, out)
            worst = max(worst, angle(out, identity))
        }
        assertTrue("eased deviation " + worst, worst < 0.25f * d)
        assertTrue("frame step " + v.lastStep, v.lastStep < 0.5f * d)
    }

    @Test fun viewLockSnapsOnWorldReset() {
        val v = ViewLock()
        val out = FloatArray(16)
        v.anchor(identity, identity, dt)
        v.anchor(rotY(0.5f), identity, dt) // larger than the snap limit: follow at once
        v.apply(identity, out)
        assertTrue(angle(out, rotY(0.5f)) < 1e-3f)
    }

    @Test fun viewLockFollowsSlowCorrection() {
        val v = ViewLock()
        val out = FloatArray(16)
        v.anchor(identity, identity, dt)
        for (i in 0 until 90) v.anchor(rotY(0.05f), identity, dt) // 3 s, below the snap limit
        v.apply(identity, out)
        assertTrue("after 3 s: " + angle(out, rotY(0.05f)), angle(out, rotY(0.05f)) < 0.006f)
    }

    @Test fun viewLockResetClearsAnchor() {
        val v = ViewLock()
        val out = FloatArray(16)
        v.anchor(rotY(0.3f), identity, dt)
        v.reset()
        assertFalse(v.active)
        assertFalse(v.apply(identity, out))
    }

    // ---- EyeSmooth ----

    @Test fun eyeSmoothFirstFrameIsExact() {
        val e = EyeSmooth()
        val out = FloatArray(3)
        assertFalse(e.ready)
        e.add(pose(0.5f, 1.2f, -0.3f), 12, 1_000_000_000L)
        assertTrue(e.ready)
        e.at(out)
        assertEquals(0.5f, out[0], 1e-6f)
        assertEquals(1.2f, out[1], 1e-6f)
        assertEquals(-0.3f, out[2], 1e-6f)
        e.reset()
        assertFalse(e.ready)
    }

    @Test fun eyeSmoothReducesStillNoise() {
        val e = EyeSmooth()
        val out = FloatArray(3)
        val n = Noise(0.002f)
        val nFrames = 3000
        val inp = FloatArray(nFrames)
        val res = FloatArray(nFrames)
        var t = 1_000_000_000L
        for (i in 0 until nFrames) {
            inp[i] = n.next()
            e.add(pose(inp[i], 0f, 0f), 12, t)
            e.at(out)
            res[i] = out[0]
            t += dtNs
        }
        fun sd(a: FloatArray, from: Int): Float {
            var mean = 0f
            for (i in from until a.size) mean += a[i]
            mean /= (a.size - from)
            var v = 0f
            for (i in from until a.size) v += (a[i] - mean) * (a[i] - mean)
            return sqrt(v / (a.size - from))
        }
        val inSd = sd(inp, 300)
        val outSd = sd(res, 300)
        assertTrue("input sd " + inSd + " output sd " + outSd, outSd < 0.9f * inSd)
        // Frame-to-frame jitter of the output must be smaller than that of the input.
        var si = 0f; var so = 0f
        for (i in 301 until nFrames) {
            si += (inp[i] - inp[i - 1]) * (inp[i] - inp[i - 1])
            so += (res[i] - res[i - 1]) * (res[i] - res[i - 1])
        }
        assertTrue("step jitter out " + so + " input " + si, so < 0.95f * si)
    }

    @Test fun eyeSmoothFollowsMovementWithoutOvershoot() {
        val e = EyeSmooth()
        val out = FloatArray(3)
        var t = 1_000_000_000L
        val v = 0.4f // m/s
        var frames = 0
        // 2 s at 0.4 m/s, then stop for 2 s.
        for (i in 0 until 120) {
            e.add(pose(v * i * dt, 0f, 0f), 12, t)
            t += dtNs; frames++
        }
        val atStop = v * 119 * dt
        e.at(out)
        // Moving at 0.4 m/s the eye leads the camera frame by about 6 mm (the predictor term); never more.
        assertTrue("before stop: " + out[0] + " vs " + atStop, out[0] <= atStop + 0.012f && out[0] > atStop - 0.02f)
        var peak = out[0]
        for (i in 0 until 60) {
            e.add(pose(atStop, 0f, 0f), 12, t)
            t += dtNs
            e.at(out)
            peak = max(peak, out[0])
        }
        assertTrue("overshoot after stop: " + (peak - atStop), peak <= atStop + 0.01f)
        assertEquals(atStop, out[0], 1e-3f) // and settles exactly on it
    }

    @Test fun eyeSmoothSingleFrameGlitchIgnored() {
        val e = EyeSmooth()
        val out = FloatArray(3)
        var t = 1_000_000_000L
        for (i in 0 until 60) { e.add(pose(0f, 0f, 0f), 12, t); t += dtNs }
        e.add(pose(0.15f, 0f, 0f), 12, t); t += dtNs // one wild frame
        e.at(out)
        assertTrue("glitch leaked: " + out[0], abs(out[0]) < 1e-4f)
        for (i in 0 until 60) {
            e.add(pose(0f, 0f, 0f), 12, t); t += dtNs
            e.at(out)
            assertTrue("glitch leaked: " + out[0], abs(out[0]) < 1e-4f)
        }
    }

    @Test fun eyeSmoothTwoFrameGlitchIgnored() {
        val e = EyeSmooth()
        val out = FloatArray(3)
        var t = 1_000_000_000L
        for (i in 0 until 60) { e.add(pose(0f, 0f, 0f), 12, t); t += dtNs }
        e.add(pose(0.06f, 0f, 0f), 12, t); t += dtNs
        e.add(pose(0.06f, 0f, 0f), 12, t); t += dtNs
        e.at(out)
        assertTrue("glitch leaked: " + out[0], abs(out[0]) < 1e-4f)
        for (i in 0 until 60) {
            e.add(pose(0f, 0f, 0f), 12, t); t += dtNs
            e.at(out)
            assertTrue("glitch leaked: " + out[0], abs(out[0]) < 1e-4f)
        }
    }

    @Test fun eyeSmoothPersistentJumpIsFollowed() {
        val e = EyeSmooth()
        val out = FloatArray(3)
        var t = 1_000_000_000L
        for (i in 0 until 60) { e.add(pose(0f, 0f, 0f), 12, t); t += dtNs }
        // ARCore relocalised 40 cm away: stays there.
        for (i in 0 until 3) {
            e.add(pose(0.4f, 0f, 0f), 12, t); t += dtNs
            e.at(out)
            if (i < 2) assertTrue("followed too early: " + out[0], abs(out[0]) < 1e-4f)
        }
        assertEquals(0.4f, out[0], 1e-4f)
        for (i in 0 until 30) {
            e.add(pose(0.4f, 0f, 0f), 12, t); t += dtNs
            e.at(out)
            assertEquals(0.4f, out[0], 1e-4f)
        }
    }

    @Test fun eyeSmoothLongGapRestarts() {
        val e = EyeSmooth()
        val out = FloatArray(3)
        e.add(pose(0f, 0f, 0f), 12, 1_000_000_000L)
        e.add(pose(1f, 0f, 0f), 12, 1_500_000_000L) // frames stopped for 0.5 s
        e.at(out)
        assertEquals(1f, out[0], 1e-6f)
    }

    @Test fun eyeSmoothTimeGoingBackwardsRestarts() {
        val e = EyeSmooth()
        val out = FloatArray(3)
        e.add(pose(0f, 0f, 0f), 12, 2_000_000_000L)
        e.add(pose(1f, 0f, 0f), 12, 1_000_000_000L) // new ARCore session
        e.at(out)
        assertEquals(1f, out[0], 1e-6f)
    }

    @Test fun eyeSmoothSlowHeadMotionPassesAlone() {
        val e = EyeSmooth()
        val out = FloatArray(3)
        var t = 1_000_000_000L
        val amp = 0.05f
        val f = 1f
        var sum = 0f
        var count = 0
        var peak = 0f
        for (i in 0 until 180) {
            val tt = i * dt
            val x = amp * sin(2f * (PI.toFloat()) * f * tt)
            e.add(pose(x, 0f, 0f), 12, t); t += dtNs
            e.at(out)
            if (i >= 60) {
                val err = out[0] - x
                sum += err * err; count++
                if (abs(out[0]) > peak) peak = abs(out[0])
            }
        }
        val rms = sqrt(sum / count)
        assertTrue("rms error " + rms, rms < 0.006f) // within 6 mm of a 5 cm swing
        assertTrue("peak " + peak, peak <= amp * 1.08f) // never swings wider than the real movement
    }
}
