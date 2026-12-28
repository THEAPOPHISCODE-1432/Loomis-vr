package com.loomis.stream

import android.content.Context
import android.opengl.Matrix
import android.util.Log
import com.google.ar.core.ArCoreApk
import com.google.ar.core.CameraConfig
import com.google.ar.core.CameraConfigFilter
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.min

/**
 * Room scanning with ARCore: head position, wall/floor surfaces and the camera image.
 * Scene space is HeadTracker's space (y up); the ARCore world is tied to it by a fixed rotation and translation.
 */
class Room(private val context: Context) {
    /** [matrix]: from surface space (x-z plane, y normal) to the scene. */
    class Wall(val matrix: FloatArray, val polygon: FloatArray, val vertical: Boolean) {
        val inverse = FloatArray(16).also { Matrix.invertM(it, 0, matrix, 0) }
        val buffer: FloatBuffer = Gl.floats(polygon)
    }

    class WallHit(val distance: Float, val normal: FloatArray, val vertical: Boolean)

    private var session: Session? = null
    @Volatile private var running = false
    val active get() = running

    var tracked = false
        private set
    /** Smoothed head position in the scene (meters). */
    val position = FloatArray(3)
    var walls: List<Wall> = emptyList()
        private set
    /** 0..1: scanned surface area and directions looked at. */
    val progress get() = 0.5f * min(1f, area / 5f) + 0.5f * min(1f, Integer.bitCount(sectors) / 8f)
    private var area = 0f
    private var sectors = 0

    // Latest camera frame
    var texture = 0
        private set
    val cameraRotation = FloatArray(16)
    /** fx, fy, cx, cy: divided by the texture size. */
    val lens = FloatArray(4)
    private var frame: Frame? = null

    private var geometry = Triple(-1, 0, 0)
    private var stamp = 0L
    private var lagChecks = 0
    private var clockMatches = 0
    /** Latency of the latest frame (ms). */
    var lag = 0L
        private set
    /** Frame is fresh and tracking healthy: can be painted into the room and used for yaw correction. */
    var fresh = false
        private set
    /** When the last new camera frame arrived (uptime ms). */
    private var lastFrameAt = 0L
    /** When the last tracked frame arrived; 0 if never tracked. */
    private var lastTrackedAt = 0L
    /** A new camera frame arrived in this update (even without tracking): hand tracking uses this. */
    var newFrame = false
        private set

    /**
     * Stall duration (ms). Two cases: ARCore delivers no new frames, or it delivers frames but has lost tracking
     * for more than 3 seconds (when the CPU can't keep up, ARCore's internal state overflows and doesn't recover on its own).
     */
    val stalledFor: Long
        get() {
            if (!running) return 0L
            val now = android.os.SystemClock.uptimeMillis()
            val noFrames = now - lastFrameAt
            val lost = if (lastTrackedAt == 0L) 0L else now - lastTrackedAt - 1500L
            return maxOf(noFrames, lost)
        }
    private var frames = 0
    private var aligned = false
    private var yawDiff = 0f
    private val sceneFromAr = FloatArray(16)
    private val target = FloatArray(3)
    /** Camera position in the raw ARCore world of this session (used to check the phone is inside the saved room). */
    private val cameraAr = FloatArray(3)
    private val pose = FloatArray(16)
    private val scenePose = FloatArray(16)

    /** Called in the background; false if unsupported. */
    fun open(): Boolean = try {
        loadSaved()
        if (ArCoreApk.getInstance().checkAvailability(context) != ArCoreApk.Availability.SUPPORTED_INSTALLED) {
            Log.w(TAG, "ARCore unavailable: ${ArCoreApk.getInstance().checkAvailability(context)}")
            false
        } else {
            val s = Session(context)
            val configs = s.getSupportedCameraConfigs(CameraConfigFilter(s).setFacingDirection(CameraConfig.FacingDirection.BACK))
            // Small CPU image for hand tracking, the widest and sharpest texture for the real world.
            Log.i(TAG, "configs: " + configs.joinToString { "${it.textureSize}/${it.imageSize}/${it.fpsRange}" })
            configs.minWithOrNull(
                compareBy<CameraConfig>({ abs(it.textureSize.width * 3 - it.textureSize.height * 4) > 8 }, { it.textureSize.height < 1000 }, { abs(it.imageSize.height - 480) })
                    .thenByDescending { it.textureSize.width },
            )?.let {
                s.cameraConfig = it
                Log.i(TAG, "camera: texture=${it.textureSize} image=${it.imageSize}")
            }
            s.configure(
                Config(s).apply {
                    updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                    planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                    lightEstimationMode = Config.LightEstimationMode.DISABLED
                    focusMode = Config.FocusMode.AUTO
                },
            )
            session = s
            true
        }
    } catch (e: Throwable) {
        Log.e(TAG, "could not open ARCore", e)
        false
    }

    fun resume(): Boolean {
        val s = session ?: return false
        if (running) return true
        return try {
            s.resume()
            running = true
            lastFrameAt = android.os.SystemClock.uptimeMillis()
            // After a restart, allow some time to regain tracking.
            if (lastTrackedAt != 0L) lastTrackedAt = lastFrameAt + 2000L
            true
        } catch (e: Exception) {
            Log.e(TAG, "could not start ARCore", e)
            false
        }
    }

    /** Called after rendering has stopped. */
    fun pause() {
        if (!running) return
        running = false
        tracked = false
        frame = null
        session?.pause()
    }

    fun close() {
        pause()
        session?.close()
        session = null
    }

    fun rescan() {
        area = 0f
        sectors = 0
    }

    // ---------------------------------------------------------------- saved room (scan once, save for later)

    /** Surfaces saved from an earlier scan, in the ARCore world of that session; null if there are none. */
    var saved: RoomMap? = null
        private set
    val hasSavedMap get() = saved != null
    /** Looking for the saved room in the live ARCore world; ends with [mapLocked] or [locateExpired]. */
    var locating = false
        private set
    /** The saved room was placed onto the live world: [walls] are the saved surfaces at their live position. */
    var mapLocked = false
        private set
    /** Locating took longer than [LOCATE_TIMEOUT_MS]: the caller should fall back to a normal scan. */
    var locateExpired = false
        private set
    /** Time spent locating while the app was in front (ms); time in the background doesn't count. */
    private var locateElapsed = 0L
    private var locateAt = 0L

    private fun loadSaved() {
        saved = runCatching {
            val file = File(context.filesDir, MAP_FILE)
            if (file.isFile) RoomMap.parse(file.readText()) else null
        }.onFailure { Log.w(TAG, "saved room", it) }.getOrNull()
        Log.i(TAG, "saved room: ${saved?.walls?.size ?: 0} surfaces")
    }

    /** Looks for the [saved] room instead of scanning. Does nothing if no room was saved yet. */
    fun beginLocate() {
        val map = saved ?: return
        walls = emptyList()
        mapLocked = false
        locateExpired = false
        locateElapsed = 0L
        locateAt = 0L
        locating = true
        findPlanes(true)
        Log.i(TAG, "locating saved room (${map.walls.size} surfaces)")
    }

    /** Stops looking for the saved room without starting a scan (Back pressed or camera stopped). */
    fun stopLocate() {
        locating = false
        locateExpired = false
    }

    /** Starts a fresh scan: forget the walls found so far and reset the progress. */
    fun beginScan() {
        locating = false
        mapLocked = false
        locateExpired = false
        walls = emptyList()
        area = 0f
        sectors = 0
        findPlanes(true)
    }

    private var findingPlanes = true

    /**
     * Plane finding is ARCore's most CPU-hungry task. It is turned off after scanning: found walls remain,
     * tracking continues, the phone runs cooler and ARCore is less likely to fall behind and stall.
     */
    fun findPlanes(on: Boolean) {
        val s = session ?: return
        if (on == findingPlanes) return
        try {
            s.configure(s.config.apply {
                planeFindingMode = if (on) Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL else Config.PlaneFindingMode.DISABLED
            })
            findingPlanes = on
            Log.i(TAG, "plane finding ${if (on) "on" else "off"}")
        } catch (e: Exception) {
            Log.w(TAG, "plane finding config", e)
        }
    }

    /** GL thread. true if a new camera frame arrived. */
    fun update(head: HeadTracker, headM: FloatArray, dt: Float, rotation: Int, width: Int, height: Int): Boolean {
        newFrame = false
        val s = session
        if (!running || s == null) return false
        // Frames arrive at 30/s; smoothing only hides the steps, so windows don't "swim" behind head motion.
        val k = 1f - exp(-dt * 30f)
        for (i in 0..2) position[i] += (target[i] - position[i]) * k
        val f = try {
            if (texture == 0) texture = Gl.externalTexture()
            s.setCameraTextureName(texture)
            val now = Triple(rotation, width, height)
            if (geometry != now) {
                s.setDisplayGeometry(rotation, width, height)
                geometry = now
            }
            s.update()
        } catch (e: Exception) {
            Log.w(TAG, "frame", e)
            return false
        }
        if (f.timestamp == 0L || f.timestamp == stamp) return false
        stamp = f.timestamp
        newFrame = true
        // How old is the frame? On a hot phone ARCore falls behind; an old frame gets painted in the wrong place (double image).
        val lagMs = (android.os.SystemClock.elapsedRealtimeNanos() - f.timestamp) / 1_000_000
        if (lagChecks < 30) {
            lagChecks++
            if (lagMs in 0..300) clockMatches++
        }
        val clockOk = clockMatches >= 20 // the measurement is only meaningful if the camera clock matches the system clock
        lag = if (clockOk) lagMs else 0
        fresh = !clockOk || lagMs < 150
        if (!clockOk || lagMs < 600) lastFrameAt = android.os.SystemClock.uptimeMillis()
        frame = f
        val camera = f.camera
        tracked = camera.trackingState == TrackingState.TRACKING
        fresh = fresh && camera.trackingFailureReason == com.google.ar.core.TrackingFailureReason.NONE
        if (locating) {
            // Counts only while frames arrive (the app is in front), whether tracked or not: a long pause in
            // the background doesn't use up the search time, but a session that never tracks still times out.
            val now = android.os.SystemClock.uptimeMillis()
            val step = if (locateAt == 0L) 0L else now - locateAt
            locateAt = now
            if (step in 0..1000) locateElapsed += step
            if (locateElapsed > LOCATE_TIMEOUT_MS) locateExpired = true
        }
        if (!tracked) return false
        if (!clockOk || lagMs < 600) lastTrackedAt = android.os.SystemClock.uptimeMillis()

        camera.displayOrientedPose.toMatrix(pose, 0)
        cameraAr[0] = pose[12]; cameraAr[1] = pose[13]; cameraAr[2] = pose[14]
        val arYaw = yaw(pose)
        val headYaw = yaw(headM)
        if (!aligned) {
            yawDiff = headYaw - arYaw
            Matrix.setRotateM(sceneFromAr, 0, (yawDiff * 180.0 / PI).toFloat(), 0f, 1f, 0f)
            Matrix.translateM(sceneFromAr, 0, -pose[12], -pose[13], -pose[14])
            aligned = true
        } else if (fresh && head.turnRate < 0.3f) {
            // The gyro drifts slowly; correct it toward ARCore so windows stay fixed in the room.
            head.correctYaw(wrap(arYaw + yawDiff - headYaw) * 0.04f)
        }
        Matrix.multiplyMM(scenePose, 0, sceneFromAr, 0, pose, 0)
        for (i in 0..2) target[i] = scenePose[12 + i]
        sectors = sectors or (1 shl (((headYaw / (2 * PI) + 1.0) % 1.0) * 12).toInt().coerceIn(0, 11))

        camera.pose.toMatrix(pose, 0)
        Matrix.multiplyMM(cameraRotation, 0, sceneFromAr, 0, pose, 0)
        for (i in 12..14) cameraRotation[i] = 0f
        val intrinsics = camera.textureIntrinsics
        val size = intrinsics.imageDimensions
        lens[0] = intrinsics.focalLength[0] / size[0]
        lens[1] = intrinsics.focalLength[1] / size[1]
        lens[2] = intrinsics.principalPoint[0] / size[0]
        lens[3] = intrinsics.principalPoint[1] / size[1]

        // While plane finding is off, the last found walls stay as they are.
        if (frames++ % 15 == 0 && findingPlanes) collect(s)
        return true
    }

    private fun collect(s: Session) {
        if (locating) {
            val map = saved
            if (map != null && tryLock(s, map)) return
        }
        var sum = 0f
        val list = ArrayList<Wall>()
        for (plane in s.getAllTrackables(Plane::class.java)) {
            if (plane.trackingState != TrackingState.TRACKING || plane.subsumedBy != null) continue
            val points = plane.polygon.let { b -> FloatArray(b.remaining()).also(b::get) }
            if (points.size < 6) continue
            val m = FloatArray(16)
            val local = FloatArray(16)
            plane.centerPose.toMatrix(local, 0)
            Matrix.multiplyMM(m, 0, sceneFromAr, 0, local, 0)
            sum += Geometry.area(points)
            list += Wall(m, points, plane.type == Plane.Type.VERTICAL)
        }
        walls = list
        area = maxOf(area, sum)
        if (frames % 150 == 1) Log.i(TAG, "room: planes=${list.size} area=${"%.1f".format(sum)} sectors=${Integer.bitCount(sectors)} lag=${lag}ms")
    }

    /** Matches the live ARCore planes against the saved room; on success the saved walls are placed in the scene. */
    private fun tryLock(s: Session, map: RoomMap): Boolean {
        val live = ArrayList<RoomPlane>()
        for (plane in s.getAllTrackables(Plane::class.java)) {
            if (plane.trackingState != TrackingState.TRACKING || plane.subsumedBy != null) continue
            val points = plane.polygon.let { b -> FloatArray(b.remaining()).also(b::get) }
            if (points.size < 6) continue
            val local = FloatArray(16)
            plane.centerPose.toMatrix(local, 0)
            val n = points.size / 2
            val c = FloatArray(n * 3)
            for (k in 0 until n) {
                val u = points[k * 2]
                val v = points[k * 2 + 1]
                c[k * 3] = local[0] * u + local[8] * v + local[12]
                c[k * 3 + 1] = local[1] * u + local[9] * v + local[13]
                c[k * 3 + 2] = local[2] * u + local[10] * v + local[14]
            }
            live += RoomPlane(c, plane.type == Plane.Type.VERTICAL)
        }
        val r = RoomAlign.solve(live, map.walls, cameraAr) ?: return false
        lock(r, map)
        return true
    }

    private fun lock(r: RoomAlign.Result, map: RoomMap) {
        val tmp = FloatArray(3)
        val list = ArrayList<Wall>(map.walls.size)
        for (p in map.walls) {
            val n = p.count
            val c = FloatArray(n * 3)
            for (k in 0 until n) {
                r.toLive(p.corners[k * 3], p.corners[k * 3 + 1], p.corners[k * 3 + 2], tmp)
                for (j in 0..2) {
                    c[k * 3 + j] = sceneFromAr[j] * tmp[0] + sceneFromAr[4 + j] * tmp[1] + sceneFromAr[8 + j] * tmp[2] + sceneFromAr[12 + j]
                }
            }
            val mapped = RoomPlane(c, p.vertical)
            list += Wall(surfaceMatrix(mapped), mapped.uv.copyOf(), mapped.vertical)
        }
        walls = list
        mapLocked = true
        locating = false
        findPlanes(false)
        Log.i(TAG, "saved room locked: yaw=${"%.3f".format(r.yaw)} overlap=${"%.1f".format(r.overlap)} surfaces=${list.size}")
    }

    /** Same convention as ARCore's centerPose: surface space (x-z plane, y normal) to the scene. */
    private fun surfaceMatrix(p: RoomPlane): FloatArray = FloatArray(16).also {
        Matrix.setIdentityM(it, 0)
        it[0] = p.e1[0]; it[1] = p.e1[1]; it[2] = p.e1[2]
        it[4] = p.normal[0]; it[5] = p.normal[1]; it[6] = p.normal[2]
        it[8] = p.e2[0]; it[9] = p.e2[1]; it[10] = p.e2[2]
        it[12] = p.centroid[0]; it[13] = p.centroid[1]; it[14] = p.centroid[2]
    }

    /**
     * The walls of a finished scan as room map text, in the ARCore world frame. null if nothing was found.
     * Walls already placed from a saved room are written back as they are (in the current ARCore world).
     */
    fun saveMap(): String? {
        if (walls.isEmpty()) return null
        val inv = FloatArray(16).also { Matrix.invertM(it, 0, sceneFromAr, 0) }
        val list = ArrayList<RoomPlane>(walls.size)
        for (w in walls) {
            val n = w.polygon.size / 2
            val c = FloatArray(n * 3)
            for (k in 0 until n) {
                val u = w.polygon[k * 2]
                val v = w.polygon[k * 2 + 1]
                // Surface space -> scene -> ARCore world.
                val sx = w.matrix[0] * u + w.matrix[8] * v + w.matrix[12]
                val sy = w.matrix[1] * u + w.matrix[9] * v + w.matrix[13]
                val sz = w.matrix[2] * u + w.matrix[10] * v + w.matrix[14]
                for (j in 0..2) c[k * 3 + j] = inv[j] * sx + inv[4 + j] * sy + inv[8 + j] * sz + inv[12 + j]
            }
            list += RoomPlane(c, w.vertical)
        }
        return RoomMap(list).format()
    }

    /** Nearest scanned surface hit by the ray. */
    fun hit(origin: FloatArray, dir: FloatArray): WallHit? {
        var best: WallHit? = null
        for (w in walls) {
            val m = w.inverse
            val oy = m[1] * origin[0] + m[5] * origin[1] + m[9] * origin[2] + m[13]
            val dy = m[1] * dir[0] + m[5] * dir[1] + m[9] * dir[2]
            if (abs(dy) < 1e-4f) continue
            val t = -oy / dy
            if (t < 0.4f || t >= (best?.distance ?: MAX_DISTANCE)) continue
            val x = m[0] * (origin[0] + dir[0] * t) + m[4] * (origin[1] + dir[1] * t) + m[8] * (origin[2] + dir[2] * t) + m[12]
            val z = m[2] * (origin[0] + dir[0] * t) + m[6] * (origin[1] + dir[1] * t) + m[10] * (origin[2] + dir[2] * t) + m[14]
            if (!Geometry.inside(w.polygon, x, z)) continue
            val side = if (dy > 0) -1f else 1f // normal faces the viewer
            best = WallHit(t, floatArrayOf(w.matrix[4] * side, w.matrix[5] * side, w.matrix[6] * side), w.vertical)
        }
        return best
    }

    companion object {
        private const val TAG = "Loomis"
        const val MAX_DISTANCE = 12f
        /** File in the app's private storage holding the room saved by Scan-Once & Save. */
        const val MAP_FILE = "room.txt"
        /** How long locating may take before the caller falls back to a normal scan. */
        const val LOCATE_TIMEOUT_MS = 22_000L
        private fun yaw(m: FloatArray) = atan2(m[8], m[10])
        private fun wrap(a: Float) = atan2(kotlin.math.sin(a), kotlin.math.cos(a))
    }
}

/** Polygon math; points are x0,z0,x1,z1… */
object Geometry {
    fun area(p: FloatArray): Float {
        var s = 0f
        var j = p.size - 2
        for (i in p.indices step 2) {
            s += p[j] * p[i + 1] - p[i] * p[j + 1]
            j = i
        }
        return abs(s) / 2f
    }

    fun inside(p: FloatArray, x: Float, y: Float): Boolean {
        var inside = false
        var j = p.size - 2
        for (i in p.indices step 2) {
            if ((p[i + 1] > y) != (p[j + 1] > y) && x < (p[j] - p[i]) * (y - p[i + 1]) / (p[j + 1] - p[i + 1]) + p[i]) inside = !inside
            j = i
        }
        return inside
    }
}
