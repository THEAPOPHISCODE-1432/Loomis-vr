package com.loomis.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class RoomMapTest {
    private fun rect(o: FloatArray, u: FloatArray, v: FloatArray, vertical: Boolean) = RoomPlane(
        floatArrayOf(
            o[0], o[1], o[2],
            o[0] + u[0], o[1] + u[1], o[2] + u[2],
            o[0] + u[0] + v[0], o[1] + u[1] + v[1], o[2] + u[2] + v[2],
            o[0] + v[0], o[1] + v[1], o[2] + v[2],
        ),
        vertical,
    )

    // Axes: x right, y up, z toward the viewer. Room spans x 0..w, z 0..d, y 0..h.
    private fun north(w: Float, h: Float, x0: Float = 0f, x1: Float = w) = rect(floatArrayOf(x0, 0f, 0f), floatArrayOf(x1 - x0, 0f, 0f), floatArrayOf(0f, h, 0f), true)
    private fun south(w: Float, d: Float, h: Float) = rect(floatArrayOf(0f, 0f, d), floatArrayOf(w, 0f, 0f), floatArrayOf(0f, h, 0f), true)
    private fun west(d: Float, h: Float) = rect(floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 0f, d), floatArrayOf(0f, h, 0f), true)
    private fun east(w: Float, d: Float, h: Float, z0: Float = 0f, z1: Float = d) = rect(floatArrayOf(w, 0f, z0), floatArrayOf(0f, 0f, z1 - z0), floatArrayOf(0f, h, 0f), true)
    private fun floor(w: Float, d: Float, x0: Float = 0f, x1: Float = w, z0: Float = 0f, z1: Float = d) =
        rect(floatArrayOf(x0, 0f, z0), floatArrayOf(x1 - x0, 0f, 0f), floatArrayOf(0f, 0f, z1 - z0), false)

    private fun room(w: Float, d: Float, h: Float) = listOf(north(w, h), south(w, d, h), west(d, h), east(w, d, h), floor(w, d))

    private fun wall(x0: Float, z0: Float, x1: Float, z1: Float, h: Float = 2.6f) =
        rect(floatArrayOf(x0, 0f, z0), floatArrayOf(x1 - x0, 0f, z1 - z0), floatArrayOf(0f, h, 0f), true)

    private fun slab(x0: Float, x1: Float, z0: Float, z1: Float) = floor(x1, z1, x0 = x0, x1 = x1, z0 = z0, z1 = z1)

    /**
     * An L-shaped room, the 4 x 3 m rectangle minus a 1.5 x 0.6 m nook in the south-west corner. The nook
     * breaks the half-turn symmetry of a plain rectangle, so a placement can be uniquely recognised.
     */
    private fun lRoom(): List<RoomPlane> = listOf(
        wall(0f, 0f, 4f, 0f),        // 0 north, 4 m
        wall(4f, 0f, 4f, 3f),        // 1 east, 3 m
        wall(1.5f, 3f, 4f, 3f),      // 2 south, 2.5 m
        wall(1.5f, 2.4f, 1.5f, 3f),  // 3 nook, facing west
        wall(0f, 2.4f, 1.5f, 2.4f),  // 4 nook, facing south
        wall(0f, 0f, 0f, 2.4f),      // 5 west, 2.4 m
        slab(0f, 4f, 0f, 2.4f),      // 6 floor, main part
        slab(1.5f, 4f, 2.4f, 3f),    // 7 floor, beside the nook
    )

    /** Live-world copy of saved planes: p_live = R(yaw)^T (p_saved - t). */
    private fun toLive(saved: List<RoomPlane>, yaw: Float, tx: Float, ty: Float, tz: Float): List<RoomPlane> {
        val c = cos(yaw)
        val s = sin(yaw)
        return saved.map { p ->
            val c3 = FloatArray(p.corners.size)
            for (k in 0 until p.count) {
                val dx = p.corners[k * 3] - tx
                val dy = p.corners[k * 3 + 1] - ty
                val dz = p.corners[k * 3 + 2] - tz
                c3[k * 3] = c * dx - s * dz
                c3[k * 3 + 1] = dy
                c3[k * 3 + 2] = s * dx + c * dz
            }
            RoomPlane(c3, p.vertical)
        }
    }

    private fun wrap(a: Float): Float {
        var v = a % (2f * Math.PI.toFloat())
        if (v > Math.PI) v -= (2f * Math.PI).toFloat()
        if (v <= -Math.PI) v += (2f * Math.PI).toFloat()
        return v
    }

    @Test fun mapSurvivesSaveAndLoad() {
        val saved = room(4.2f, 3.1f, 2.6f)
        val back = RoomMap.parse(RoomMap(saved).format())
        assertNotNull(back)
        assertEquals(saved.size, back!!.walls.size)
        for (i in saved.indices) {
            assertEquals(saved[i].vertical, back.walls[i].vertical)
            assertEquals(saved[i].area, back.walls[i].area, 1e-4f)
            assertEquals(saved[i].count, back.walls[i].count)
            for (k in saved[i].corners.indices) assertEquals(saved[i].corners[k], back.walls[i].corners[k], 1e-4f)
        }
        assertNull(RoomMap.parse(""))
        assertNull(RoomMap.parse("hello"))
        assertNull(RoomMap.parse("loomis-room 1\nW 1 4 0 0 0\n"))
        assertNull(RoomMap.parse("loomis-room 2\nW 0 4 0 0 0 1 0 0 1 0 1 0 0 1\n"))
    }

    @Test fun legacyVersionOneMapIsRead() {
        // v1 has no kind field: "W <vertical> <corner count> x y z ..."; points were not stored in v1.
        val m = RoomMap.parse("loomis-room 1\nW 1 3 0 0 0 1 0 0 1 0 1\nW 0 3 0 0 0 1 0 0 0 0 1\n")
        assertNotNull(m)
        assertEquals(2, m!!.walls.size)
        assertTrue(m.walls[0].vertical)
        assertEquals(RoomPlane.KIND_WALL, m.walls[0].kind)
        assertEquals(3, m.walls[0].count)
        assertEquals(1f, m.walls[0].corners[3], 1e-4f)
        assertFalse(m.walls[1].vertical)
        assertEquals(RoomPlane.KIND_SURFACE, m.walls[1].kind)
        // A point line in a v1 map is not valid.
        assertNull(RoomMap.parse("loomis-room 1\nP 0 0 0\n"))
        // v1 still rejects a wrong corner count (too few corners, or trailing data).
        assertNull(RoomMap.parse("loomis-room 1\nW 1 3 0 0 0 1 0 0 1 0\n"))
        assertNull(RoomMap.parse("loomis-room 1\nW 1 3 0 0 0 1 0 0 1 0 1 2\n"))
    }

    @Test fun planeGeometryIsConsistent() {
        val w = north(4f, 2.5f)
        assertEquals(10f, w.area, 1e-4f)
        assertEquals(0f, w.normal[1], 1e-5f)
        assertEquals(1f, abs(w.normal[2]), 1e-5f)   // faces along z
        assertEquals(2f, w.centroid[0], 1e-4f)
        assertEquals(1.25f, w.centroid[1], 1e-4f)
        assertEquals(0f, w.centroid[2], 1e-4f)
        val f = floor(4f, 3f)
        assertEquals(12f, f.area, 1e-4f)
        assertEquals(1f, abs(f.normal[1]), 1e-5f)
    }

    @Test fun exactRoomIsFound() {
        val saved = lRoom()
        val yaw = 0.7f
        val tx = 1.6f
        val ty = 1.35f
        val tz = 1.1f
        val live = toLive(listOf(saved[0], saved[1], saved[6]), yaw, tx, ty, tz)   // north + east wall + floor
        val r = RoomAlign.solve(live, saved)
        assertNotNull(r)
        assertEquals(0f, wrap(r!!.yaw - yaw), 0.01f)
        val out = FloatArray(3)
        r.toSaved(0f, 0f, 0f, out)   // the phone: live origin
        assertEquals(tx, out[0], 0.02f)
        assertEquals(ty, out[1], 0.02f)
        assertEquals(tz, out[2], 0.02f)
        assertEquals(10.4f + 7.8f + 9.6f, r.overlap, 0.3f)
    }

    @Test fun partialNoisyScanStillLocks() {
        val saved = lRoom()
        // Live data: only parts of two walls and part of the floor, as ARCore delivers them, with small errors.
        val liveSavedCoords = listOf(
            wall(1.2f, 0f, 4f, 0f),        // part of the north wall
            wall(4f, 2f, 4f, 3f),          // the south end of the east wall
            wall(1.5f, 3f, 2.6f, 3f),      // the corner where the nook meets the south wall
            slab(0.6f, 2.4f, 0.5f, 1.8f),  // a middle patch of the floor
        )
        val yaw = -2.1f
        val tx = 2.1f
        val ty = 1.2f
        val tz = 1.4f
        // Errors: 1° yaw and ~2 cm shift.
        val live = toLive(liveSavedCoords, yaw + 0.017f, tx + 0.02f, ty - 0.015f, tz - 0.02f)
        val r = RoomAlign.solve(live, saved)
        assertNotNull(r)
        assertEquals(0f, wrap(r!!.yaw - yaw), 0.02f)
        val out = FloatArray(3)
        r.toSaved(0f, 0f, 0f, out)
        assertEquals(tx, out[0], 0.06f)
        assertEquals(ty, out[1], 0.05f)
        assertEquals(tz, out[2], 0.06f)
    }

    @Test fun needsEnoughInformation() {
        val saved = lRoom()
        val liveOneWall = toLive(listOf(saved[0]), 0.3f, 1.5f, 1.3f, 1.2f)
        assertNull(RoomAlign.solve(liveOneWall, saved))
        // Only the floor: no heading, no position along the floor.
        assertNull(RoomAlign.solve(toLive(listOf(saved[6]), 0.3f, 1.5f, 1.3f, 1.2f), saved))
        assertNull(RoomAlign.solve(emptyList(), saved))
        assertNull(RoomAlign.solve(toLive(listOf(saved[0], saved[1]), 0.3f, 1.5f, 1.3f, 1.2f), emptyList()))
    }

    @Test fun oppositeWallsOnlyCannotFixPositionAlongThem() {
        val saved = listOf(north(4f, 2.6f), south(4f, 3f, 2.6f))
        val live = toLive(saved, 0.4f, 2f, 1.3f, 1.5f)
        assertNull(RoomAlign.solve(live, saved))
    }

    @Test fun differentRoomIsRejected() {
        // Saved room 4 x 3 m, now standing in a 6 x 5 m room: the detected walls are too long to fit.
        val saved = room(4f, 3f, 2.6f)
        val other = room(6f, 5f, 2.6f)
        val live = toLive(listOf(other[0], other[3], other[4]), 0.2f, 3f, 1.3f, 2.5f)
        assertNull(RoomAlign.solve(live, saved))
    }

    @Test fun phoneMustBeInsideTheSavedRoom() {
        // Correctly shaped corner, but placed so that the phone would be outside the saved room.
        val saved = lRoom()
        val live = toLive(listOf(saved[0], saved[1], saved[6]), 0f, 9f, 1.3f, 0f)   // camera 9 m to the right of the room
        assertNull(RoomAlign.solve(live, saved))
    }

    @Test fun symmetricRoomIsNotGuessed() {
        // A plain 4 x 3 m rectangle with a floor: turning it half a turn fits exactly as well, so wait for more.
        val saved = room(4f, 3f, 2.6f)
        val live = toLive(listOf(saved[0], saved[3], saved[4]), 0.7f, 1.6f, 1.35f, 1.1f)
        assertNull(RoomAlign.solve(live, saved))
    }

    @Test fun noFloorSavedFallsBackToWallHeights() {
        val saved = lRoom().filter { it.vertical }   // scan that never saw the floor
        val live = toLive(listOf(saved[0], saved[1]), 1.1f, 1.5f, 1.3f, 1.2f)
        val r = RoomAlign.solve(live, saved)
        assertNotNull(r)
        val out = FloatArray(3)
        r!!.toSaved(0f, 0f, 0f, out)
        assertEquals(1.5f, out[0], 0.05f)
        assertEquals(1.3f, out[1], 0.02f)
        assertEquals(1.2f, out[2], 0.05f)
    }

    private fun toLivePoints(pts: List<RoomPoint>, yaw: Float, tx: Float, ty: Float, tz: Float, noise: Float = 0f, seed: Long = 1L): List<RoomPoint> {
        val c = cos(yaw)
        val s = sin(yaw)
        val rng = java.util.Random(seed)
        return pts.map { p ->
            val dx = p.x - tx
            val dy = p.y - ty
            val dz = p.z - tz
            val n = { if (noise > 0f) (rng.nextGaussian() * noise).toFloat() else 0f }
            RoomPoint(c * dx - s * dz + n(), dy + n() * 0.7f, s * dx + c * dz + n())
        }
    }

    private fun roomPoints(w: Float, d: Float, h: Float, furniture: Boolean, seed: Long, nWall: Int = 2500, nFurn: Int = 1800): List<RoomPoint> {
        val rng = java.util.Random(seed)
        fun u(a: Float, b: Float) = a + rng.nextFloat() * (b - a)
        val out = ArrayList<RoomPoint>(nWall + if (furniture) nFurn else 0)
        repeat(nWall) {
            when (rng.nextInt(5)) {
                0 -> out += RoomPoint(u(0f, w), u(0f, h), 0f)
                1 -> out += RoomPoint(u(0f, w), u(0f, h), d)
                2 -> out += RoomPoint(0f, u(0f, h), u(0f, d))
                3 -> out += RoomPoint(w, u(0f, h), u(0f, d))
                else -> out += RoomPoint(u(0f, w), 0f, u(0f, d))
            }
        }
        if (furniture) {
            repeat(nFurn / 3) { out += RoomPoint(u(0.05f, 1.8f), u(0.25f, 0.65f), u(0.05f, 2.0f)) }       // bed
            repeat(nFurn / 3) { out += RoomPoint(u(w - 0.75f, w - 0.02f), u(0.7f, 1.25f), u(0.3f, 1.6f)) } // desk
            repeat(nFurn / 3) { out += RoomPoint(u(w - 1.2f, w - 0.05f), u(0.3f, 2.1f), u(d - 0.6f, d - 0.02f)) } // wardrobe
        }
        return out
    }

    @Test fun rectangularRoomLocksWithPointCloud() {
        val saved = room(4f, 3f, 2.6f)
        val savedPts = roomPoints(4f, 3f, 2.6f, furniture = true, seed = 10L)
        val yaw = -1.2f
        val tx = 1.9f
        val ty = 1.35f
        val tz = 1.4f
        val live = toLive(listOf(wall(0.4f, 0f, 3.8f, 0f), wall(4f, 0.2f, 4f, 2.8f), slab(0.6f, 3.2f, 0.5f, 2.4f)), yaw, tx, ty, tz)
        // Without points a plain rectangle is ambiguous.
        assertNull(RoomAlign.solve(live, saved))
        // With the saved room's 3D point cloud (mix of walls and furniture), the 180° twin is rejected and the true pose locks.
        val visible = savedPts.filter { it.x > 0.3f && it.z < 2.4f }.shuffled(java.util.Random(21L)).take(400)
        val livePts = toLivePoints(visible, yaw, tx, ty, tz, noise = 0.04f, seed = 20L)
        val idx = RoomAlign.PointIndex(savedPts)
        val r = RoomAlign.solve(live, saved, livePoints = livePts, savedIndex = idx)
        assertNotNull("Expected rectangular room to lock with 3D points, reason=${RoomAlign.lastReason}", r)
        assertEquals(0f, wrap(r!!.yaw - yaw), 0.05f)
        val out = FloatArray(3)
        r.toSaved(0f, 0f, 0f, out)
        assertEquals(tx, out[0], 0.1f)
        assertEquals(ty, out[1], 0.08f)
        assertEquals(tz, out[2], 0.1f)
    }

    @Test fun squareRoomLocksWithPointCloud() {
        val saved = room(3.5f, 3.5f, 2.6f)
        val savedPts = roomPoints(3.5f, 3.5f, 2.6f, furniture = true, seed = 30L)
        val yaw = 2.4f
        val tx = 1.5f
        val ty = 1.4f
        val tz = 1.8f
        val live = toLive(listOf(wall(0.2f, 0f, 3.2f, 0f), wall(3.5f, 0.3f, 3.5f, 3.1f), slab(0.5f, 2.9f, 0.5f, 2.9f)), yaw, tx, ty, tz)
        assertNull(RoomAlign.solve(live, saved))
        val livePts = toLivePoints(savedPts.shuffled(java.util.Random(41L)).take(400), yaw, tx, ty, tz, noise = 0.04f, seed = 40L)
        val r = RoomAlign.solve(live, saved, livePoints = livePts, savedPoints = savedPts)
        assertNotNull("Expected square room to lock with 3D points, reason=${RoomAlign.lastReason}", r)
        assertEquals(0f, wrap(r!!.yaw - yaw), 0.05f)
    }

    @Test fun emptySymmetricRoomWithPointsStillRejected() {
        val saved = room(4f, 3f, 2.6f)
        val savedPts = roomPoints(4f, 3f, 2.6f, furniture = false, seed = 50L)
        val freshPts = roomPoints(4f, 3f, 2.6f, furniture = false, seed = 60L, nWall = 400)
        val yaw = 0.8f
        val tx = 2.0f
        val ty = 1.3f
        val tz = 1.5f
        val live = toLive(listOf(saved[0], saved[3], saved[4]), yaw + 0.02f, tx + 0.03f, ty - 0.01f, tz - 0.03f)
        val livePts = toLivePoints(freshPts, yaw, tx, ty, tz, noise = 0.04f, seed = 70L)
        assertNull(RoomAlign.solve(live, saved, livePoints = livePts, savedPoints = savedPts))
    }

    @Test fun noisyFragmentedRectangularRoomLocks() {
        val saved = listOf(
            wall(0f, 0f, 1.6f, 0f), wall(2.0f, 0f, 4.0f, 0f),  // north wall split in two pieces
            wall(4f, 0f, 4f, 3f), wall(0f, 3f, 4f, 3f), wall(0f, 0f, 0f, 3f),
            slab(0f, 1.5f, 0f, 1.5f),                          // only a corner patch of floor saved
        )
        val savedPts = roomPoints(4f, 3f, 2.6f, furniture = true, seed = 80L)
        val yaw = 0.45f
        val tx = 2.8f
        val ty = 1.35f
        val tz = 2.2f
        val live = toLive(listOf(wall(0.3f, 0f, 3.9f, 0f), wall(4f, 0.2f, 4f, 2.8f)), yaw + 0.025f, tx + 0.03f, ty - 0.02f, tz - 0.03f)
        val livePts = toLivePoints(savedPts.filter { it.z < 2.2f }.shuffled(java.util.Random(91L)).take(400), yaw, tx, ty, tz, noise = 0.05f, seed = 90L)
        val r = RoomAlign.solve(live, saved, livePoints = livePts, savedPoints = savedPts)
        assertNotNull("Expected fragmented noisy rect room to lock, reason=${RoomAlign.lastReason}", r)
        assertEquals(0f, wrap(r!!.yaw - yaw), 0.08f)
    }

    @Test fun solveIsFastEnoughForTheUiThread() {
        val saved = lRoom() + listOf(
            rect(floatArrayOf(1f, 0.75f, 0f), floatArrayOf(1.2f, 0f, 0f), floatArrayOf(0f, 0f, 0.6f), false),   // table
            rect(floatArrayOf(0.2f, 1.1f, 2.2f), floatArrayOf(0.8f, 0f, 0f), floatArrayOf(0f, 1.1f, 0f), true),   // wardrobe
            rect(floatArrayOf(3.5f, 0.9f, 1.0f), floatArrayOf(0.5f, 0f, 0f), floatArrayOf(0f, 0.8f, 0f), true),   // shelf
        )
        val live = toLive(saved, 0.9f, 1.8f, 1.3f, 1.2f)
        RoomAlign.solve(live, saved)   // warm up
        // Wall-clock test on a shared machine: take the best of several batches so a parallel build
        // or a GC pause can't fail it, while a real slowdown still shows up.
        var ms = Double.MAX_VALUE
        repeat(4) {
            val t0 = System.nanoTime()
            repeat(10) { RoomAlign.solve(live, saved) }
            ms = minOf(ms, (System.nanoTime() - t0) / 1e6 / 10)
        }
        println("solve took $ms ms")
        assertTrue("solve took $ms ms", ms < 60)
    }

    @Test fun pointCloudDisambiguationIsFast() {
        val saved = room(4f, 3f, 2.6f)
        val savedPts = roomPoints(4f, 3f, 2.6f, furniture = true, seed = 100L, nWall = 3000, nFurn = 2300)
        val idx = RoomAlign.PointIndex(savedPts)
        val live = toLive(listOf(saved[0], saved[3], saved[4]), 0.7f, 1.6f, 1.35f, 1.1f)
        val livePts = toLivePoints(savedPts.shuffled(java.util.Random(111L)).take(400), 0.7f, 1.6f, 1.35f, 1.1f, noise = 0.03f, seed = 110L)
        RoomAlign.solve(live, saved, livePoints = livePts, savedIndex = idx) // warm up
        var ms = Double.MAX_VALUE
        repeat(4) {
            val t0 = System.nanoTime()
            repeat(10) { RoomAlign.solve(live, saved, livePoints = livePts, savedIndex = idx) }
            ms = minOf(ms, (System.nanoTime() - t0) / 1e6 / 10)
        }
        println("point-cloud solve took $ms ms")
        assertTrue("point-cloud solve took $ms ms", ms < 60)
    }

    // ---------------------------------------------------------------- silent learning: maps without walls

    @Test fun onlyARoomWithAWallCanBeFoundByPlanes() {
        assertTrue(RoomMap(room(4f, 3f, 2.6f)).canMatch())
        // A thin scan that caught only the floor and a table top has no wall: planes can never lock it again.
        assertFalse(RoomMap(listOf(floor(4f, 3f), slab(0.5f, 2f, 0.5f, 1.5f))).canMatch())
        // A tiny wall sliver (0.2 m x 0.1 m) is below the smallest usable wall.
        assertFalse(RoomMap(listOf(floor(4f, 3f), wall(0f, 0f, 0.2f, 0f, h = 0.1f))).canMatch())
        assertFalse(RoomMap(emptyList()).canMatch())
        assertFalse(RoomMap(listOf(floor(4f, 3f))).canMatch())
        // Saving and reading back keeps the answer.
        val thin = RoomMap(listOf(floor(4f, 3f)), listOf(RoomPoint(1f, 0f, 1f)))
        val back = RoomMap.parse(thin.format())
        assertNotNull(back)
        assertFalse(back!!.canMatch())
        assertTrue(RoomMap.parse(RoomMap(lRoom()).format())!!.canMatch())
    }

    @Test fun savedRoomWithoutWallsIsFoundByPointsAlone() {
        // The saved room is thin: only the floor and 3D points were kept, no wall.
        val savedFloor = floor(4f, 3f)
        val savedPts = roomPoints(4f, 3f, 2.6f, furniture = true, seed = 31L, nWall = 700, nFurn = 500)
        val savedWalls = listOf(savedFloor)
        assertFalse(RoomMap(savedWalls, savedPts).canMatch())
        val yaw = 0.8f
        val tx = 1.7f
        val ty = 0.6f
        val tz = 1.2f
        val liveFloor = toLive(savedWalls, yaw, tx, ty, tz)
        val livePts = toLivePoints(savedPts.shuffled(java.util.Random(32L)).take(700), yaw, tx, ty, tz, noise = 0.03f, seed = 33L)
        // The camera is 1.5 m above the live floor at the live origin, so its place in the saved room is
        // (tx, 1.5 + ty, tz): [toSaved] adds the live-to-saved offset to the phone's own height as well.
        val camera = floatArrayOf(0f, 1.5f, 0f)
        val r = RoomAlign.solve(liveFloor, savedWalls, camera, livePts, savedPts)
        assertNotNull("Expected a point-only lock, reason=${RoomAlign.lastReason} | ${RoomAlign.lastDiagnostic}", r)
        assertTrue(RoomAlign.lastReason, RoomAlign.lastReason.startsWith("pts-lock-only"))
        assertEquals(0f, wrap(r!!.yaw - yaw), 0.06f)
        val out = FloatArray(3)
        r.toSaved(camera[0], camera[1], camera[2], out)
        assertEquals(tx, out[0], 0.12f)
        assertEquals(camera[1] + ty, out[1], 1e-4f)
        assertEquals(tz, out[2], 0.12f)
    }

    @Test fun unrelatedPointsDoNotLockTheRoom() {
        // The saved room and the room the points come from are different: the point-only fallback must not guess.
        val savedFloor = floor(4f, 3f)
        val savedPts = roomPoints(4f, 3f, 2.6f, furniture = false, seed = 41L, nWall = 900)
        val otherPts = roomPoints(6f, 5f, 2.6f, furniture = true, seed = 42L, nWall = 900, nFurn = 450).take(700)
        val camera = floatArrayOf(0f, 1.5f, 0f)
        val r = RoomAlign.solve(listOf(floor(6f, 5f)), listOf(savedFloor), camera, otherPts, savedPts)
        assertNull("Unrelated points must not lock: ${RoomAlign.lastReason} | ${RoomAlign.lastDiagnostic}", r)
        assertTrue(RoomAlign.lastReason, RoomAlign.lastReason.startsWith("pts-only"))
    }
}
