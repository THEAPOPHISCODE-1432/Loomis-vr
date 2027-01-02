package com.loomis.stream.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialOpticsTest {
    @Test
    fun immersionBlenderRespectsCameraAndBreakthrough() {
        assertEquals(0f, ImmersionBlender.effectiveImmersion(1f, 0f, isCameraSelected = true), 1e-5f)
        assertEquals(0.75f, ImmersionBlender.effectiveImmersion(0.75f, 0f, isCameraSelected = false), 1e-5f)
        assertEquals(0.375f, ImmersionBlender.effectiveImmersion(0.75f, 0.5f, isCameraSelected = false), 1e-5f)
        assertEquals(0f, ImmersionBlender.effectiveImmersion(1f, 1f, isCameraSelected = false), 1e-5f)
        assertTrue(ImmersionBlender.roomDimScale(0.85f, 0f) >= 0.25f)
        assertEquals(1f, ImmersionBlender.roomDimScale(0.85f, 1f), 1e-5f)
    }

    @Test
    fun safetyBreakthroughAttacksFasterThanRelease() {
        val sb = SafetyBreakthrough()
        assertEquals(0f, sb.update(speedMps = 0.2f, nearestWallDistM = 2.0f, enabled = true, dt = 0.05f), 1e-5f)
        val attacked = sb.update(speedMps = 1.6f, nearestWallDistM = 2.0f, enabled = true, dt = 0.05f)
        assertTrue("Expected fast attack > 0.25, got $attacked", attacked > 0.25f)
        val afterWall = sb.update(speedMps = 0.0f, nearestWallDistM = 0.2f, enabled = true, dt = 0.05f)
        assertTrue("Expected wall proximity to keep climbing", afterWall > attacked)
        val releasedStep = afterWall - sb.update(speedMps = 0.0f, nearestWallDistM = 3.0f, enabled = true, dt = 0.05f)
        assertTrue("Expected release slower than attack", releasedStep < attacked)
        assertEquals(0f, sb.update(speedMps = 2.0f, nearestWallDistM = 0.1f, enabled = false, dt = 0.05f), 1e-5f)
    }

    @Test
    fun lightAdapterStaysBoundedAndSmooth() {
        val la = LightAdapter()
        // Warm indoor lamp: red stronger than blue, moderate intensity.
        repeat(40) {
            la.update(enabled = true, valid = true, pixelIntensity = 0.25f, corrR = 1.3f, corrG = 1.0f, corrB = 0.7f, dt = 0.05f)
        }
        assertTrue(la.tintR > la.tintB)
        assertTrue(la.amp in 0.72f..1.18f)
        assertTrue(la.shadowScale in 0.65f..1.25f)

        // Bright cool daylight.
        repeat(40) {
            la.update(enabled = true, valid = true, pixelIntensity = 1.2f, corrR = 0.8f, corrG = 1.0f, corrB = 1.25f, dt = 0.05f)
        }
        assertTrue(la.tintB > la.tintR)
        assertTrue(la.shadowScale > 1.0f)

        // Disabled returns smoothly to neutral 1.0.
        repeat(60) {
            la.update(enabled = false, valid = true, pixelIntensity = 0.1f, corrR = 2f, corrG = 0.5f, corrB = 0.5f, dt = 0.05f)
        }
        assertEquals(1f, la.amp, 0.02f)
        assertEquals(1f, la.tintR, 0.02f)
        assertEquals(1f, la.shadowScale, 0.02f)
    }

    @Test
    fun depth16DecodingMasksConfidenceBitsAndRespectsWallGap() {
        // 1234 mm with top 3 confidence bits set (0b111 << 13 = 0xE000).
        val raw = 1234 or 0xE000
        assertEquals(1234, DepthOcclusionMath.decodeDepthMm(raw and 0xFF, (raw ushr 8) and 0xFF))

        // Invalid zero depth leaves virtual content visible.
        assertEquals(1f, DepthOcclusionMath.visibility(0f, 2.0f), 1e-5f)

        // Wall-anchored window sits 0.04m in front of a wall (diff = 0.04m <= margin 0.10m): NEVER clipped.
        assertEquals(1f, DepthOcclusionMath.visibility(realDepthM = 2.0f, virtualDepthM = 2.04f), 1e-5f)
        // Even slightly noisy wall depth (-0.04m diff) stays visible.
        assertEquals(1f, DepthOcclusionMath.visibility(realDepthM = 1.96f, virtualDepthM = 2.00f), 1e-5f)

        // Hand at 0.55m in front of a 2.0m window fully occludes it.
        assertEquals(0f, DepthOcclusionMath.visibility(realDepthM = 0.55f, virtualDepthM = 2.00f), 1e-5f)

        // Mid-band produces smooth intermediate opacity.
        val mid = DepthOcclusionMath.visibility(realDepthM = 1.83f, virtualDepthM = 2.00f)
        assertTrue("Expected soft mid alpha in (0, 1), got $mid", mid > 0.1f && mid < 0.9f)
    }
}
