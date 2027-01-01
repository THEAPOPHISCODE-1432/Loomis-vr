package com.loomis.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests for [SpatialStore]'s window layout format (pure text parsing, no Android calls). */
class SpatialStoreTest {
    @Test fun layoutRoundTrips() {
        val list = listOf(
            PlacedWindow(PlacedWindow.APP, "com.example.app/.Main", 1.5f, -0.2f, -2f, 12f, 3f, 1f, 2f, 1f, 1200, 720),
            PlacedWindow(PlacedWindow.PC, "", 0f, 0.1f, -1.5f, -5f, 0f, 1.2f, 2.4f, 1f, 1440, 810),
        )
        val back = SpatialStore.parseLayout(SpatialStore.formatLayout(list))
        assertNotNull(back)
        assertEquals(2, back!!.size)
        assertEquals("com.example.app/.Main", back[0].component)
        assertEquals(1200, back[0].pixelW)
        assertEquals(1.5f, back[0].x, 1e-5f)
        assertEquals(PlacedWindow.PC, back[1].kind)
        assertEquals(810, back[1].pixelH)
    }

    @Test fun emptyAndMissingLayouts() {
        assertEquals(0, SpatialStore.parseLayout(null)?.size)
        assertEquals(0, SpatialStore.parseLayout("")?.size)
        assertEquals(0, SpatialStore.parseLayout("loomis-layout 1\n")?.size)
        assertNull(SpatialStore.parseLayout("loomis-layout 2\n"))
    }

    @Test fun damagedLinesAreRejectedInsteadOfCrashing() {
        // Cut-off, unknown or nonsensical lines must give null (and never throw).
        val bad = listOf(
            "A",
            "P",
            "A com.example/.Main",
            "A com.example/.Main 1200 720 1 2 3 4 5 6 7",
            "A com.example/.Main 1200 720 1 2 3 4 5 6 7 8 9",
            "P 1200 720 1 2 3 4 5 6 7",
            "X 1200 720 1 2 3 4 5 6 7 8 9 10",
            "A com.example/.Main 1200 720 NaN 2 3 4 5 6 7 8",
            "A com.example/.Main 50 720 1 2 3 4 5 6 7 8",
            "A com.example/.Main 1200 720 1 2 3 4 5 6 7 abc",
        )
        for (line in bad) {
            val r = runCatching { SpatialStore.parseLayout("loomis-layout 1\n" + line + "\n") }
            assertTrue("threw on: " + line, r.isSuccess)
            assertNull("accepted: " + line, r.getOrNull())
        }
    }
}
