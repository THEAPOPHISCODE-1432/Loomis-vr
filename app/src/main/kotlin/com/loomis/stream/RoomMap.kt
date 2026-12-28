package com.loomis.stream

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A flat convex surface (wall, floor or ceiling) as 3D polygon corners in a gravity-aligned world (y up, metres).
 * [e1], [e2] span the plane and [uv] holds the corners as 2D coordinates in that plane, relative to [centroid].
 */
class RoomPlane(val corners: FloatArray, val vertical: Boolean) {
    val count = corners.size / 3
    val centroid = FloatArray(3)
    val normal = FloatArray(3)
    val e1 = FloatArray(3)
    val e2 = FloatArray(3)
    val uv = FloatArray(count * 2)
    val area: Float

    init {
        for (i in 0 until count) for (k in 0..2) centroid[k] += corners[i * 3 + k]
        for (k in 0..2) centroid[k] /= count
        // Newell's method relative to the centroid: stable even when the room is far from the world origin.
        var nx = 0f
        var ny = 0f
        var nz = 0f
        for (i in 0 until count) {
            val j = (i + 1) % count
            val ax = corners[i * 3] - centroid[0]
            val ay = corners[i * 3 + 1] - centroid[1]
            val az = corners[i * 3 + 2] - centroid[2]
            val bx = corners[j * 3] - centroid[0]
            val by = corners[j * 3 + 1] - centroid[1]
            val bz = corners[j * 3 + 2] - centroid[2]
            nx += ay * bz - az * by
            ny += az * bx - ax * bz
            nz += ax * by - ay * bx
        }
        area = 0.5f * sqrt(nx * nx + ny * ny + nz * nz)
        // ARCore's world is gravity aligned: walls are vertical, so drop any measured tilt from their normal.
        if (vertical) ny = 0f
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len > 1e-9f) {
            normal[0] = nx / len
            normal[1] = ny / len
            normal[2] = nz / len
        }
        // In-plane axes: e1 horizontal along the surface, e2 perpendicular to it.
        if (vertical) {
            e1[0] = -normal[2]; e1[1] = 0f; e1[2] = normal[0]
        } else if (abs(normal[0]) < 0.9f) {
            e1[0] = 1f - normal[0] * normal[0]; e1[1] = -normal[0] * normal[1]; e1[2] = -normal[0] * normal[2]
        } else {
            e1[0] = -normal[2] * normal[0]; e1[1] = -normal[2] * normal[1]; e1[2] = 1f - normal[2] * normal[2]
        }
        var l = sqrt(e1[0] * e1[0] + e1[1] * e1[1] + e1[2] * e1[2])
        if (l < 1e-6f) { e1[0] = 1f; e1[1] = 0f; e1[2] = 0f; l = 1f }
        for (k in 0..2) e1[k] /= l
        e2[0] = normal[1] * e1[2] - normal[2] * e1[1]
        e2[1] = normal[2] * e1[0] - normal[0] * e1[2]
        e2[2] = normal[0] * e1[1] - normal[1] * e1[0]
        for (i in 0 until count) {
            val dx = corners[i * 3] - centroid[0]
            val dy = corners[i * 3 + 1] - centroid[1]
            val dz = corners[i * 3 + 2] - centroid[2]
            uv[i * 2] = dx * e1[0] + dy * e1[1] + dz * e1[2]
            uv[i * 2 + 1] = dx * e2[0] + dy * e2[1] + dz * e2[2]
        }
    }
}

/**
 * The saved room: the flat surfaces found during a scan, in the ARCore world frame of that session.
 * Stored as a small text file in the app's private storage:
 *
 *     loomis-room 1
 *     W <vertical 0|1> <corner count> x y z x y z ...
 */
class RoomMap(val walls: List<RoomPlane>) {
    fun format(): String {
        val sb = StringBuilder("loomis-room $VERSION\n")
        for (w in walls) {
            sb.append("W ").append(if (w.vertical) 1 else 0).append(' ').append(w.count)
            for (v in w.corners) sb.append(' ').append(v)
            sb.append('\n')
        }
        return sb.toString()
    }

    companion object {
        const val VERSION = 1

        /** null if the text isn't a room map this version understands. */
        fun parse(text: String): RoomMap? {
            val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            if (lines.isEmpty() || lines[0] != "loomis-room $VERSION") return null
            val walls = ArrayList<RoomPlane>()
            for (line in lines.drop(1)) {
                val p = line.split(' ').filter { it.isNotEmpty() }
                if (p.size < 3 || p[0] != "W") return null
                val vertical = when (p[1]) { "1" -> true; "0" -> false; else -> return null }
                val n = p[2].toIntOrNull() ?: return null
                if (n < 3 || p.size != 3 + n * 3) return null
                val c = FloatArray(n * 3)
                for (i in c.indices) {
                    val v = p[3 + i].toFloatOrNull() ?: return null
                    if (!v.isFinite()) return null
                    c[i] = v
                }
                walls += RoomPlane(c, vertical)
            }
            return if (walls.isEmpty()) null else RoomMap(walls)
        }
    }
}

/**
 * Finds where a saved room sits in a live ARCore session. Both worlds are gravity-aligned (y up) but ARCore
 * gives every session its own origin and heading, so only a rotation [Result.yaw] about the vertical axis and
 * a translation are unknown. Live planes are matched to saved surfaces: every candidate placement is scored by
 * the detected area that lands on saved surfaces. A placement is accepted only if
 *
 *  - at least two walls in clearly different directions fit onto two different saved walls,
 *  - the matched area is large enough,
 *  - the phone ends up inside the saved room, and
 *  - no clearly different placement scores nearly as well (protects against symmetric rooms).
 */
object RoomAlign {
    /** Maps live-world points into the saved room: x' = cos(yaw)·x + sin(yaw)·z + tx, y' = y + ty, z' = -sin(yaw)·x + cos(yaw)·z + tz. */
    class Result(val yaw: Float, val tx: Float, val ty: Float, val tz: Float, val overlap: Float) {
        private val c = cos(yaw)
        private val s = sin(yaw)

        /** Writes the live-world position of the saved point (x, y, z) into [out]. */
        fun toLive(x: Float, y: Float, z: Float, out: FloatArray) {
            val dx = x - tx
            val dz = z - tz
            out[0] = c * dx - s * dz
            out[1] = y - ty
            out[2] = s * dx + c * dz
        }

        /** Writes the saved-room position of the live-world point (x, y, z) into [out]. */
        fun toSaved(x: Float, y: Float, z: Float, out: FloatArray) {
            out[0] = c * x + s * z + tx
            out[1] = y + ty
            out[2] = -s * x + c * z + tz
        }
    }

    private const val MIN_AREA = 0.06f       // ignore tiny fragments (m²)
    private const val OFFSET_TOL = 0.10f     // m: allowed distance between matched surfaces
    private const val MIN_OVERLAP = 0.10f    // m²: smallest overlap for a live plane to count as matched
    private const val COVER = 0.65f          // a matched live plane must lie mostly (this share) on the saved surface
    private const val MIN_SCORE = 0.8f       // m²: total matched area needed for a lock
    private const val MARGIN = 1.3f          // the best placement must beat any clearly different one by this factor
    private const val COS_TOL = 0.9877f      // cos(9°): allowed angle between matched surfaces
    private const val MAX_PLANES = 12
    private const val MAX_TYS = 16
    private const val FLOOR_STEP = 0.15f     // m: saved horizontal surfaces this close to the lowest one are floor pieces
    private const val BUDGET = 1500          // score evaluations per attempt, to keep the frame time bounded

    /**
     * [live]: planes detected in the current session (ARCore world, camera started at [camera]).
     * [saved]: surfaces of the saved room. Returns null while there isn't enough to be sure.
     */
    fun solve(live: List<RoomPlane>, saved: List<RoomPlane>, camera: FloatArray = FloatArray(3)): Result? {
        val lv = live.filter { it.vertical && it.area >= MIN_AREA }.sortedByDescending { it.area }.take(MAX_PLANES)
        val lh = live.filter { !it.vertical && it.area >= MIN_AREA }.sortedByDescending { it.area }.take(MAX_PLANES)
        val sv = saved.filter { it.vertical && it.area >= MIN_AREA }.sortedByDescending { it.area }.take(MAX_PLANES)
        val sh = saved.filter { !it.vertical && it.area >= MIN_AREA }.sortedByDescending { it.area }.take(MAX_PLANES)
        if (lv.isEmpty() || sv.isEmpty()) return null

        class Candidate(val yaw: Float, val tx: Float, val ty: Float, val tz: Float, val score: Float)

        val accepted = ArrayList<Candidate>()
        val floorDiffs = ArrayList<Float>()
        for (i in lh) for (j in sh) {
            val dy = j.centroid[1] - i.centroid[1]
            if (abs(dy) < 2.2f) floorDiffs += dy
        }
        var budget = BUDGET

        // 1. Yaw candidates: rotations that make a detected wall parallel to a saved wall.
        for (yaw in yawCandidates(lv, sv)) {
            if (budget <= 0) break
            val c = cos(yaw)
            val s = sin(yaw)
            // 2. Wall pairs that are parallel at this yaw each demand one linear constraint on (tx, tz):
            //    n_j · t = d_j - sign · d_i
            val cons = ArrayList<FloatArray>()   // ux, uz, b, live index, saved index
            for (i in lv.indices) {
                val p = lv[i]
                val nx = c * p.normal[0] + s * p.normal[2]
                val nz = -s * p.normal[0] + c * p.normal[2]
                val di = p.normal[0] * p.centroid[0] + p.normal[2] * p.centroid[2]
                for (j in sv.indices) {
                    val q = sv[j]
                    val dot = nx * q.normal[0] + nz * q.normal[2]
                    if (abs(dot) < COS_TOL) continue
                    val sign = if (dot > 0f) 1f else -1f
                    val dj = q.normal[0] * q.centroid[0] + q.normal[2] * q.centroid[2]
                    cons += floatArrayOf(q.normal[0], q.normal[2], dj - sign * di, i.toFloat(), j.toFloat())
                }
            }
            if (cons.size < 2) continue

            // 3. Translating along two non-parallel wall constraints fixes (tx, tz).
            val shifts = ArrayList<FloatArray>()  // tx, tz
            for (a in 0 until cons.size) for (b in a + 1 until cons.size) {
                val ca = cons[a]
                val cb = cons[b]
                if (ca[3] == cb[3] || ca[4] == cb[4]) continue
                val det = ca[0] * cb[1] - ca[1] * cb[0]
                if (abs(det) < 0.21f) continue   // < ~12° apart: nearly parallel, imprecise
                val tx = (ca[2] * cb[1] - cb[2] * ca[1]) / det
                val tz = (ca[0] * cb[2] - cb[0] * ca[2]) / det
                if (abs(tx) > 30f || abs(tz) > 30f) continue
                var seen = false
                for (q in shifts) if (abs(q[0] - tx) < 0.015f && abs(q[1] - tz) < 0.015f) { seen = true; break }
                if (!seen) shifts += floatArrayOf(tx, tz)
            }
            if (shifts.isEmpty()) continue

            // 4. Height offsets: from the floor/ceiling when one is seen, and from wall centre heights.
            val tys = FloatArray(MAX_TYS)
            var tn = 0
            fun addTy(v: Float) {
                if (abs(v) > 3f) return
                for (k in 0 until tn) if (abs(tys[k] - v) < 0.02f) return
                if (tn < tys.size) tys[tn++] = v
            }
            for (v in floorDiffs) addTy(v)
            for (p in lv) for (q in sv) addTy(q.centroid[1] - p.centroid[1])
            if (tn == 0) continue

            loop@ for (t in shifts) for (k in 0 until tn) {
                if (budget-- <= 0) break@loop
                val tx = t[0]
                val tz = t[1]
                val ty = tys[k]
                val total = score(lv, lh, sv, sh, c, s, tx, ty, tz)
                if (total < MIN_SCORE) continue
                if (!hasWallCorner(lv, sv, c, s, tx, ty, tz)) continue
                if (!insideRoom(sv, sh, c, s, tx, ty, tz, camera)) continue
                accepted += Candidate(yaw, tx, ty, tz, total)
            }
        }
        if (accepted.isEmpty()) return null

        accepted.sortByDescending { it.score }
        val best = accepted[0]
        // 5. Reject if a clearly different placement fits almost as well.
        for (k in 1 until accepted.size) {
            val other = accepted[k]
            val yawDiff = abs(wrap(other.yaw - best.yaw))
            val dist = sqrt((other.tx - best.tx) * (other.tx - best.tx) + (other.tz - best.tz) * (other.tz - best.tz))
            if (yawDiff < 0.26f && dist < 0.35f && abs(other.ty - best.ty) < 0.3f) continue
            if (best.score < MARGIN * other.score) return null
            break
        }
        return Result(best.yaw, best.tx, best.ty, best.tz, best.score)
    }

    /**
     * Rotations (radians, about +y) that make a live wall parallel to a saved wall. A wall pair votes for
     * yaw modulo pi (parallel has no direction); the strongest few peaks are returned, each with and without +pi.
     */
    private fun yawCandidates(lv: List<RoomPlane>, sv: List<RoomPlane>): FloatArray {
        // Doubling the angle turns "mod pi" into a plain circular average.
        val votes = ArrayList<FloatArray>()   // yaw mod pi, weight
        for (p in lv) {
            val a = atan2(p.normal[0], p.normal[2])
            for (q in sv) {
                val b = atan2(q.normal[0], q.normal[2])
                var d = (b - a) % PI_F
                if (d < 0f) d += PI_F
                votes += floatArrayOf(d, min(p.area, q.area))
            }
        }
        votes.sortByDescending { it[1] }
        val peaks = ArrayList<Float>()
        for (v in votes) {
            if (peaks.size >= 5) break
            var close = false
            for (u in peaks) if (angleDistance(v[0], u) < 0.14f) { close = true; break }
            if (!close) peaks += v[0]
        }
        val out = FloatArray(peaks.size * 2)
        var n = 0
        for (peak in peaks) {
            var sx = 0f
            var sy = 0f
            for (v in votes) {
                if (angleDistance(peak, v[0]) >= 0.14f) continue
                sx += cos(2f * v[0]) * v[1]
                sy += sin(2f * v[0]) * v[1]
            }
            var yaw = 0.5f * atan2(sy, sx)
            if (yaw < 0f) yaw += PI_F
            out[n++] = yaw
            out[n++] = wrap(yaw + PI_F)
        }
        return out
    }

    /** Convex polygon overlap area in m²: mapped live corners [mapped] against saved plane [q]. */
    private fun overlap(mapped: FloatArray, n: Int, q: RoomPlane): Float {
        val sub = FloatArray(n * 2)
        for (k in 0 until n) {
            val dx = mapped[k * 3] - q.centroid[0]
            val dy = mapped[k * 3 + 1] - q.centroid[1]
            val dz = mapped[k * 3 + 2] - q.centroid[2]
            sub[k * 2] = dx * q.e1[0] + dy * q.e1[1] + dz * q.e1[2]
            sub[k * 2 + 1] = dx * q.e2[0] + dy * q.e2[1] + dz * q.e2[2]
        }
        return clipArea(sub, n, q.uv, q.count)
    }

    private fun mapCorners(p: RoomPlane, c: Float, s: Float, tx: Float, ty: Float, tz: Float, out: FloatArray) {
        for (k in 0 until p.count) {
            val x = p.corners[k * 3]
            val y = p.corners[k * 3 + 1]
            val z = p.corners[k * 3 + 2]
            out[k * 3] = c * x + s * z + tx
            out[k * 3 + 1] = y + ty
            out[k * 3 + 2] = -s * x + c * z + tz
        }
    }

    /**
     * How well the detected surfaces fit saved ones under this placement. A detected plane that lies mostly
     * on a saved plane counts with its overlap area, minus whatever sticks out beyond the saved plane. A wall
     * lying half across a shorter saved wall therefore scores far lower than one that fits exactly.
     */
    private fun score(
        lv: List<RoomPlane>, lh: List<RoomPlane>, sv: List<RoomPlane>, sh: List<RoomPlane>,
        c: Float, s: Float, tx: Float, ty: Float, tz: Float,
    ): Float {
        var total = 0f
        for (p in lv) {
            val nx = c * p.normal[0] + s * p.normal[2]
            val nz = -s * p.normal[0] + c * p.normal[2]
            val cx = c * p.centroid[0] + s * p.centroid[2] + tx
            val cz = -s * p.centroid[0] + c * p.centroid[2] + tz
            var best = 0f
            var m: FloatArray? = null
            for (q in sv) {
                if (abs(nx * q.normal[0] + nz * q.normal[2]) < COS_TOL) continue
                if (abs(q.normal[0] * (cx - q.centroid[0]) + q.normal[2] * (cz - q.centroid[2])) > OFFSET_TOL) continue
                if (m == null) m = FloatArray(p.corners.size).also { mapCorners(p, c, s, tx, ty, tz, it) }
                val o = overlap(m, p.count, q)
                if (o > best) best = o
            }
            if (best >= max(MIN_OVERLAP, COVER * p.area)) total += 2f * best - p.area
        }
        if (lh.isEmpty() || sh.isEmpty()) return total
        // Horizontal planes: same height and overlapping footprint in plan view (x, z). The buffers are
        // allocated once per call, not once per plane pair: score() runs up to BUDGET times on the GL thread.
        val clips = Array(sh.size) { qi ->
            val q = sh[qi]
            FloatArray(q.count * 2).also { cl ->
                for (k in 0 until q.count) {
                    cl[k * 2] = q.corners[k * 3] - q.centroid[0]
                    cl[k * 2 + 1] = q.corners[k * 3 + 2] - q.centroid[2]
                }
            }
        }
        val m = FloatArray(lh.maxOf { it.corners.size })
        val sub = FloatArray(lh.maxOf { it.count } * 2)
        for (p in lh) {
            val py = p.centroid[1] + ty
            var best = 0f
            var mapped = false
            for (qi in sh.indices) {
                val q = sh[qi]
                if (abs(py - q.centroid[1]) > OFFSET_TOL) continue
                if (!mapped) {
                    mapCorners(p, c, s, tx, ty, tz, m)
                    mapped = true
                }
                for (k in 0 until p.count) {
                    sub[k * 2] = m[k * 3] - q.centroid[0]
                    sub[k * 2 + 1] = m[k * 3 + 2] - q.centroid[2]
                }
                val o = clipArea(sub, p.count, clips[qi], q.count)
                if (o > best) best = o
            }
            if (best >= max(MIN_OVERLAP, COVER * p.area)) total += 2f * best - p.area
        }
        return total
    }

    /** True if two detected walls in clearly different directions both fit onto different saved walls. */
    private fun hasWallCorner(
        lv: List<RoomPlane>, sv: List<RoomPlane>, c: Float, s: Float, tx: Float, ty: Float, tz: Float,
    ): Boolean {
        val hits = ArrayList<FloatArray>()   // live index, saved index, mapped nx, nz
        for (i in lv.indices) {
            val p = lv[i]
            val m = FloatArray(p.corners.size).also { mapCorners(p, c, s, tx, ty, tz, it) }
            val nx = c * p.normal[0] + s * p.normal[2]
            val nz = -s * p.normal[0] + c * p.normal[2]
            for (j in sv.indices) {
                val q = sv[j]
                if (abs(nx * q.normal[0] + nz * q.normal[2]) < COS_TOL) continue
                if (abs(q.normal[0] * (m[0] - q.centroid[0]) + q.normal[2] * (m[2] - q.centroid[2])) > OFFSET_TOL) continue
                if (overlap(m, p.count, q) < max(MIN_OVERLAP, COVER * p.area)) continue
                hits += floatArrayOf(i.toFloat(), j.toFloat(), nx, nz)
                break
            }
        }
        for (a in hits.indices) for (b in a + 1 until hits.size) {
            val h = hits[a]
            val g = hits[b]
            if (h[0] == g[0] || h[1] == g[1]) continue
            if (abs(h[2] * g[3] - h[3] * g[2]) > 0.25f) return true   // ≥ ~14.5° apart
        }
        return false
    }

    /** The phone (live-world [camera]) must end up inside the saved room. */
    private fun insideRoom(
        sv: List<RoomPlane>, sh: List<RoomPlane>,
        c: Float, s: Float, tx: Float, ty: Float, tz: Float, camera: FloatArray,
    ): Boolean {
        val px = c * camera[0] + s * camera[2] + tx
        val py = camera[1] + ty
        val pz = -s * camera[0] + c * camera[2] + tz
        if (sh.isNotEmpty()) {
            val floor = sh.minOf { it.centroid[1] }
            val height = py - floor
            if (height < 0.2f || height > 2.7f) return false
            // Standing outside the detected floor patch is fine (margins are soft): the polygon is enlarged by 0.4 m.
            for (q in sh) if (q.centroid[1] <= floor + FLOOR_STEP && insideXZ(q, px, pz, -0.4f)) return true
            return false
        }
        // No floor saved: the phone should be at wall height and not far outside the walls.
        if (sv.isEmpty()) return true
        var meanY = 0f
        for (q in sv) meanY += q.centroid[1]
        meanY /= sv.size
        if (abs(py - meanY) > 2.0f) return false
        var nearest = Float.MAX_VALUE
        for (q in sv) {
            for (i in 0 until q.count) {
                val j = (i + 1) % q.count
                nearest = min(nearest, segDist(px, pz, q.corners[i * 3], q.corners[i * 3 + 2], q.corners[j * 3], q.corners[j * 3 + 2]))
            }
        }
        return nearest <= 6f
    }

    /** Point in the (x, z) footprint of [q]; [margin] is how far outside the polygon still counts (negative: shrink). */
    private fun insideXZ(q: RoomPlane, x: Float, z: Float, margin: Float): Boolean {
        val poly = FloatArray(q.count * 2)
        for (k in 0 until q.count) { poly[k * 2] = q.corners[k * 3]; poly[k * 2 + 1] = q.corners[k * 3 + 2] }
        val sgn = if (area2(poly, q.count) >= 0f) 1f else -1f
        for (i in 0 until q.count) {
            val j = (i + 1) % q.count
            val ex = poly[j * 2] - poly[i * 2]
            val ez = poly[j * 2 + 1] - poly[i * 2 + 1]
            val len = sqrt(ex * ex + ez * ez)
            if (len < 1e-6f) continue
            val d = (ex * (z - poly[i * 2 + 1]) - ez * (x - poly[i * 2])) / len * sgn
            if (d < margin) return false
        }
        return true
    }

    private fun segDist(px: Float, pz: Float, ax: Float, az: Float, bx: Float, bz: Float): Float {
        val dx = bx - ax
        val dz = bz - az
        val l2 = dx * dx + dz * dz
        val t = if (l2 < 1e-9f) 0f else (((px - ax) * dx + (pz - az) * dz) / l2).coerceIn(0f, 1f)
        val qx = ax + dx * t
        val qz = az + dz * t
        return sqrt((px - qx) * (px - qx) + (pz - qz) * (pz - qz))
    }

    private fun wrap(a: Float): Float {
        var v = a % TWO_PI
        if (v > PI_F) v -= TWO_PI
        if (v <= -PI_F) v += TWO_PI
        return v
    }

    /** Distance between two angles modulo pi (parallelism). */
    private fun angleDistance(a: Float, b: Float): Float {
        var d = abs(a - b) % PI_F
        if (d > PI_F / 2f) d = PI_F - d
        return d
    }

    private fun area2(p: FloatArray, n: Int): Float {
        var s = 0f
        var j = n - 1
        for (i in 0 until n) {
            s += p[j * 2] * p[i * 2 + 1] - p[i * 2] * p[j * 2 + 1]
            j = i
        }
        return s
    }

    /** Area of the intersection of convex polygon [subject] (sn points, uv pairs) and [clip] (cn points). */
    private fun clipArea(subject: FloatArray, sn: Int, clip: FloatArray, cn: Int): Float {
        if (sn < 3 || cn < 3) return 0f
        val cap = (sn + cn + 2) * 2
        var a = FloatArray(cap)
        subject.copyInto(a, 0, 0, sn * 2)
        var an = sn
        var b = FloatArray(cap)
        val winding = if (area2(clip, cn) >= 0f) 1f else -1f
        for (i in 0 until cn) {
            if (an == 0) return 0f
            val ax = clip[i * 2]
            val ay = clip[i * 2 + 1]
            val bx = clip[((i + 1) % cn) * 2]
            val by = clip[((i + 1) % cn) * 2 + 1]
            val ex = bx - ax
            val ey = by - ay
            var bn = 0
            var px = a[(an - 1) * 2]
            var py = a[(an - 1) * 2 + 1]
            var pd = (ex * (py - ay) - ey * (px - ax)) * winding
            for (k in 0 until an) {
                val qx = a[k * 2]
                val qy = a[k * 2 + 1]
                val qd = (ex * (qy - ay) - ey * (qx - ax)) * winding
                if (qd >= 0f) {
                    if (pd < 0f) {
                        val t = pd / (pd - qd)
                        b[bn * 2] = px + (qx - px) * t
                        b[bn * 2 + 1] = py + (qy - py) * t
                        bn++
                    }
                    b[bn * 2] = qx
                    b[bn * 2 + 1] = qy
                    bn++
                } else if (pd >= 0f) {
                    val t = pd / (pd - qd)
                    b[bn * 2] = px + (qx - px) * t
                    b[bn * 2 + 1] = py + (qy - py) * t
                    bn++
                }
                px = qx
                py = qy
                pd = qd
            }
            val tmp = a
            a = b
            b = tmp
            an = bn
        }
        return abs(area2(a, an)) * 0.5f
    }

    private const val PI_F = 3.14159265f
    private const val TWO_PI = 6.2831853f
}
