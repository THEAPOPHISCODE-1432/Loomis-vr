package com.loomis.stream

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.opengl.GLES11Ext
import android.opengl.GLES30.*
import android.opengl.GLUtils
import android.opengl.Matrix
import android.util.Log
import android.view.Surface
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos

/**
 * Background: procedural environments, photo panoramas, looping 360° videos or the real world from the camera.
 * Used only on the GL thread (the video player's callbacks arrive on the main thread and only flip flags).
 */
class Environment(private val drawQuad: () -> Unit, private val assets: AssetManager? = null) {
    private val generator = Program(Shaders.SCREEN_V, Shaders.ENV_F)
    private val sky = Program(Shaders.SCREEN_V, Shaders.SKY_F)
    private var pano: Target? = null
    private var cameraTex = 0
    private var cameraSize = 0 to 0

    private var shown = -1
    private var wanted = 0
    private var tile = -1
    var fade = 0f
        private set
    /** Environment ready in pano; -1: none or incomplete. */
    private var panoKind = -1
    private var genKind = -1
    /** How much of the real world turns into the virtual environment (0..1); starts in front and spreads around. */
    var immersion = 0f
    var immersionKind = 0
    private var immersionNow = 0f
    private val immersionCenter = floatArrayOf(0f, 0f, -1f)
    /** Cinema: the surroundings dim (0..1). */
    var dim = 0f
    private var dimNow = 0f
    private val blendPainter = runCatching { Program(Shaders.SCREEN_V, Shaders.BLEND_F) }.getOrNull()
    private val shade get() = fade * (1f - 0.8f * dimNow)

    /** The blend opens around [yaw] (degrees), the gaze direction. */
    fun immersionToward(yaw: Float) {
        Panel.direction(yaw, 0f, immersionCenter)
    }

    /** null if the driver doesn't support it: continue without the room view. */
    private val roomPainter = runCatching { Program(Shaders.SCREEN_V, Shaders.ROOM_F) }
        .onFailure { android.util.Log.e("Loomis", "room painter", it) }.getOrNull()
    private val livePainter = runCatching { Program(Shaders.LIVE_V, Shaders.LIVE_F) }
        .onFailure { android.util.Log.e("Loomis", "live painter", it) }.getOrNull()
    private var liveTexture = 0
    private var roomPano: Target? = null
    private var roomFrames = 0
    private var paintTick = 0
    private var genTick = 0
    private val live = FloatArray(16)
    private val lens = FloatArray(4)

    // 360° video environments: MediaPlayer -> SurfaceTexture -> videoPano (equirectangular, same layout as photos).
    private val videoPainter = runCatching { Program(Shaders.SCREEN_V, Shaders.VIDEO_F) }
        .onFailure { Log.e("Loomis", "video painter", it) }.getOrNull()
    private var videoPano: Target? = null
    private var videoTexture = 0
    private var videoSurfaceTexture: SurfaceTexture? = null
    @Volatile private var videoSurface: Surface? = null
    @Volatile private var videoPlayer: MediaPlayer? = null
    /** Video kind the player belongs to, or -1. */
    private var videoKind = -1
    /** The player was prepared and start() was called for [videoKind]. */
    @Volatile private var videoPrepared = false
    /** The bundled file is missing or couldn't be played: show black instead of waiting forever. */
    @Volatile private var videoFailed = false
    /** At least one frame of [videoKind] is in videoPano. */
    private var videoReady = false
    /** VR is in the background: don't start or continue playing. */
    @Volatile private var videoPaused = false
    private val videoFrame = AtomicBoolean()
    private val videoMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private var videoBlits = 0

    /** The real world is shown (live camera or scanned room). */
    val realWorld get() = shown == CAMERA
    /** Without room scanning, the camera image is head-locked. */
    val isCamera get() = shown == CAMERA && roomPano == null
    val texture
        get() = when {
            shown == CAMERA -> roomPano?.tex ?: cameraTex
            shown >= VIDEO_BASE -> videoPano?.tex ?: 0
            else -> pano?.tex ?: 0
        }

    fun select(kind: Int) {
        wanted = kind
    }

    fun thumbnail(kind: Int): Int {
        // Photo and video environments ship a small upright preview next to the full panorama.
        val preview = when {
            kind >= VIDEO_BASE -> VIDEO_FILES.getOrNull(kind - VIDEO_BASE)?.let { "env/video/${it}_thumb.jpg" }
            else -> PHOTO_FILES.getOrNull(kind - PHOTO_BASE)?.let { "env/${it}_thumb.jpg" }
        }
        if (preview != null) {
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            val bmp = runCatching { assets?.open(preview)?.use { BitmapFactory.decodeStream(it) } }
                .onFailure { Log.e("Loomis", "env thumb $preview", it) }.getOrNull() ?: return 0
            return Gl.texture(bmp).also { bmp.recycle() }
        }
        val t = Target(384, 240, mipmaps = true)
        t.bind()
        generator.use()
        glUniform1i(generator["uKind"], kind)
        glUniform1i(generator["uThumb"], 1)
        glDisable(GL_BLEND)
        drawQuad()
        Gl.bind(0, t.tex)
        glGenerateMipmap(GL_TEXTURE_2D)
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        return t.tex
    }

    /** Spreads heavy generation across frames: doesn't stall or overheat the GPU. */
    fun update(dt: Float) {
        if (shown != wanted) {
            fade = (fade - dt * 3f).coerceAtLeast(0f)
            if (fade > 0f) {
                // A video keeps playing while it fades out; the next environment starts once it is gone.
                if (shown >= VIDEO_BASE && videoKind == shown) blitVideo()
                return
            }
            if (wanted == CAMERA) {
                if (cameraTex == 0 && roomPano == null) return // waiting for the first frame
                stopVideo(shown)
                shown = CAMERA
                return
            }
            if (generate(wanted)) {
                stopVideo(shown)
                shown = wanted
            }
        } else {
            fade = (fade + dt * 1.2f).coerceAtMost(1f)
            if (shown >= VIDEO_BASE && videoKind == shown) blitVideo()
        }
        // While in the real world, the virtual environment is prepared piece by piece in the background for blending.
        if (shown == CAMERA && immersion > 0f && genTick++ % 2 == 0) generate(immersionKind)
        val ready = shown == CAMERA && panoKind == immersionKind && blendPainter != null
        immersionNow += ((if (ready) immersion else 0f) - immersionNow) * (1f - kotlin.math.exp(-dt * 2.2f))
        if (immersionNow < 0.002f && immersion == 0f) immersionNow = 0f
        dimNow += (dim - dimNow) * (1f - kotlin.math.exp(-dt * 3f))
    }

    /** Generates one tile of the environment; true when all are done. */
    private fun generate(kind: Int): Boolean {
        if (kind >= VIDEO_BASE) return prepareVideo(kind)
        if (panoKind == kind) return true
        val photo = PHOTO_FILES.getOrNull(kind - PHOTO_BASE)
        if (photo != null) {
            loadPhoto(kind, photo)
            return true
        }
        if (genKind != kind) {
            genKind = kind
            panoKind = -1
            tile = -1
        }
        val target = pano ?: Target(PANO_W, PANO_H, mipmaps = true, repeat = true).also { pano = it }
        tile++
        target.bind()
        glEnable(GL_SCISSOR_TEST)
        glScissor(tile % COLS * TILE, tile / COLS * TILE, TILE, TILE)
        generator.use()
        glUniform1i(generator["uKind"], kind)
        glUniform1i(generator["uThumb"], 0)
        glDisable(GL_BLEND)
        drawQuad()
        glDisable(GL_SCISSOR_TEST)
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glEnable(GL_BLEND)
        if (tile < COLS * ROWS - 1) return false
        Gl.bind(0, target.tex)
        glGenerateMipmap(GL_TEXTURE_2D)
        panoKind = kind
        tile = -1
        return true
    }

    /**
     * Uploads a bundled photo panorama (assets/env/<name>.jpg, 4096x2048 equirectangular) into the same
     * texture the procedural environments are painted into. Other sizes are scaled to 4096x2048 first.
     *
     * The full panoramas are stored vertically flipped (sky at the file's bottom row): Android Bitmap row 0
     * is the top of the picture, but OpenGL texture v=0 is the bottom and the panorama shader expects the
     * ground there. Flipping the asset once avoids a runtime flip or an extra bitmap. The _thumb.jpg files
     * are ordinary upright images shown through [Gl.texture].
     */
    private fun loadPhoto(kind: Int, name: String) {
        genKind = kind
        panoKind = -1
        tile = -1
        val target = pano ?: Target(PANO_W, PANO_H, mipmaps = true, repeat = true).also { pano = it }
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        val bmp = runCatching { assets?.open("env/$name.jpg")?.use { BitmapFactory.decodeStream(it) } }
            .onFailure { Log.e("Loomis", "env photo $name", it) }.getOrNull()
        if (bmp == null) {
            // Missing or unreadable file: show black instead of whatever the texture held before.
            Log.e("Loomis", "env photo $name could not be loaded")
            target.bind()
            glDisable(GL_SCISSOR_TEST)
            glDisable(GL_BLEND)
            glClearColor(0f, 0f, 0f, 1f)
            glClear(GL_COLOR_BUFFER_BIT)
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            glEnable(GL_BLEND)
        } else {
            val full = if (bmp.width == PANO_W && bmp.height == PANO_H) bmp
            else Bitmap.createScaledBitmap(bmp, PANO_W, PANO_H, true).also { if (it !== bmp) bmp.recycle() }
            Gl.bind(0, target.tex)
            GLUtils.texSubImage2D(GL_TEXTURE_2D, 0, 0, 0, full)
            full.recycle()
        }
        Gl.bind(0, target.tex)
        glGenerateMipmap(GL_TEXTURE_2D)
        panoKind = kind
    }

    // ---------------------------------------------------------------- video environments

    /** Starts the bundled video for [kind] once; true when its first frame is in [videoPano]. */
    private fun prepareVideo(kind: Int): Boolean {
        if (videoKind != kind) {
            openVideo(kind)
            return false
        }
        if (videoFailed) return true // black instead of waiting forever
        if (videoReady) return true
        blitVideo()
        return videoReady
    }

    private fun openVideo(kind: Int) {
        releaseVideo()
        videoKind = kind
        videoFailed = false
        videoPrepared = false
        videoBlits = 0
        // A recreated GL context (new Environment) takes over from the old one, so two videos never play at once.
        // The old context is gone, so its texture ids must not be deleted in the new one.
        lastOwner?.takeIf { it !== this }?.let { old ->
            old.freeVideo(deleteTexture = false)
            old.videoKind = -1
        }
        lastOwner = this
        val name = VIDEO_FILES.getOrNull(kind - VIDEO_BASE)
        val painter = videoPainter
        val a = assets
        if (name == null || painter == null || a == null) {
            Log.e("Loomis", "env video $kind is not available")
            videoFailed = true
            return
        }
        try {
            // The mp4 is stored uncompressed in the APK, so the player reads it straight from the asset.
            a.openFd("env/video/$name.mp4").use { fd ->
                val tex = Gl.externalTexture()
                videoTexture = tex
                val st = SurfaceTexture(tex)
                videoFrame.set(false)
                st.setOnFrameAvailableListener { videoFrame.set(true) }
                videoSurfaceTexture = st
                val surface = Surface(st)
                videoSurface = surface
                val mp = MediaPlayer()
                videoPlayer = mp
                mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
                mp.setSurface(surface)
                mp.isLooping = true
                mp.setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build())
                mp.setOnPreparedListener { player ->
                    if (videoPlayer !== player) return@setOnPreparedListener
                    videoPrepared = true
                    if (videoPaused) return@setOnPreparedListener // started by [resumeVideo] instead
                    runCatching { player.start() }.onFailure {
                        Log.e("Loomis", "env video $name start", it)
                        videoFailed = true
                    }
                }
                mp.setOnErrorListener { player, what, extra ->
                    Log.e("Loomis", "env video $name error $what/$extra")
                    if (videoPlayer === player) videoFailed = true
                    true
                }
                mp.prepareAsync()
            }
        } catch (e: Exception) {
            Log.e("Loomis", "env video $name", e)
            videoFailed = true
            freeVideo(deleteTexture = true)
        }
    }

    /** Copies the newest video frame into [videoPano]; true if a new frame was drawn. */
    private fun blitVideo(): Boolean {
        val painter = videoPainter ?: return false
        val st = videoSurfaceTexture ?: return false
        val tex = videoTexture
        if (!videoFrame.getAndSet(false)) return false
        return try {
            // The external texture must be bound while the SurfaceTexture updates it.
            Gl.bind(0, tex, GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
            st.updateTexImage()
            st.getTransformMatrix(videoMatrix)
            val target = videoPano ?: Target(VIDEO_W, VIDEO_H, mipmaps = true, repeat = true).also { videoPano = it }
            target.bind()
            glDisable(GL_BLEND)
            glDisable(GL_SCISSOR_TEST)
            painter.use()
            glUniform1i(painter["uTex"], 0)
            glUniformMatrix4fv(painter["uTexM"], 1, false, videoMatrix, 0)
            drawQuad()
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            glEnable(GL_BLEND)
            // Mipmaps are only read by the frosted-glass blur behind the menus: every few frames is plenty.
            if (videoBlits++ % 8 == 0) {
                Gl.bind(0, target.tex)
                glGenerateMipmap(GL_TEXTURE_2D)
            }
            videoReady = true
            true
        } catch (e: RuntimeException) {
            // The surface went away under us (player error): skip this frame.
            Log.w("Loomis", "env video frame", e)
            false
        }
    }

    /** Stops the player when leaving the video environment [kind]. */
    private fun stopVideo(kind: Int) {
        if (kind >= VIDEO_BASE && videoKind == kind) releaseVideo()
    }

    /** VR went to the background: freeze the video so its picture and sound don't keep running unseen. */
    fun pauseVideo() {
        videoPaused = true
        val mp = videoPlayer ?: return
        runCatching { if (mp.isPlaying) mp.pause() }
    }

    /** VR is visible again: continue the selected video where it stopped. */
    fun resumeVideo() {
        videoPaused = false
        val mp = videoPlayer ?: return
        // Still preparing: the prepared callback starts it because videoPaused is false again.
        if (videoPrepared && !videoFailed) runCatching { if (!mp.isPlaying) mp.start() }
    }

    /** Releases the player and its textures; [videoKind] and [videoFailed] stay so callers can tell what happened. */
    private fun freeVideo(deleteTexture: Boolean) {
        val mp = videoPlayer
        videoPlayer = null
        if (mp != null) {
            runCatching { mp.setOnPreparedListener(null) }
            runCatching { mp.setOnErrorListener(null) }
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.setSurface(null) }
            runCatching { mp.reset() }
            runCatching { mp.release() }
        }
        val surface = videoSurface
        videoSurface = null
        runCatching { surface?.release() }
        val st = videoSurfaceTexture
        videoSurfaceTexture = null
        runCatching { st?.setOnFrameAvailableListener(null) }
        runCatching { st?.release() }
        if (deleteTexture && videoTexture != 0) Gl.delete(videoTexture)
        videoTexture = 0
        videoPrepared = false
        videoReady = false
        videoFrame.set(false)
    }

    /** Stops the current video and forgets it. */
    private fun releaseVideo() {
        freeVideo(deleteTexture = true)
        videoKind = -1
        videoFailed = false
        if (lastOwner === this) lastOwner = null
    }

    /** Room scanning was disabled; the camera image is head-locked again. */
    fun dropRoom() {
        roomPano = null
    }

    /** Paints what the camera sees into the surroundings; every place looked at stays in place at full resolution. */
    fun paintRoom(room: Room, motion: Float) {
        // The room view isn't visible in a virtual environment; don't waste heat.
        if (shown != CAMERA && wanted != CAMERA) return
        val roomPainter = checkNotNull(roomPainter) { "no room painter" }
        val target = roomPano ?: Target(PANO_W, PANO_H, mipmaps = true, repeat = true).also {
            roomPano = it
            it.bind()
            glClearColor(0f, 0f, 0f, 0f) // alpha 0: not seen yet
            glClear(GL_COLOR_BUFFER_BIT)
        }
        room.cameraRotation.copyInto(live)
        room.lens.copyInto(lens)
        liveTexture = room.texture
        // Frames in motion are blurry and leave gray streaks: only paint while the head moves slowly.
        // The surroundings update every other frame: invisible to the eye, halves the GPU load.
        if (motion > 0.25f || paintTick++ % 2 != 0) {
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            return
        }
        target.bind()
        roomPainter.use()
        Gl.bind(0, room.texture, android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        glUniform1i(roomPainter["uTex"], 0)
        glUniformMatrix4fv(roomPainter["uLive"], 1, false, live, 0)
        glUniform4fv(roomPainter["uLens"], 1, lens, 0)
        glEnable(GL_BLEND)
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        glEnable(GL_SCISSOR_TEST)
        // Only the slice the camera sees is painted.
        val pitch = asin((-live[9]).coerceIn(-1f, 1f))
        val yaw = atan2(-live[8], live[10])
        val half = 0.80f
        val y0 = (((pitch - half) / PI + 0.5) * PANO_H).toInt().coerceIn(0, PANO_H)
        val y1 = (((pitch + half) / PI + 0.5) * PANO_H).toInt().coerceIn(0, PANO_H)
        if (abs(pitch) > 0.6f) {
            glScissor(0, y0, PANO_W, y1 - y0)
            drawQuad()
        } else {
            val w = (half / cos(pitch + if (pitch > 0) 0.5f else -0.5f) / PI * PANO_W).toInt().coerceAtMost(PANO_W)
            val x0 = ((yaw / (2 * PI) + 0.5) * PANO_W).toInt() - w / 2
            for (shift in intArrayOf(-PANO_W, 0, PANO_W)) {
                val a = (x0 + shift).coerceIn(0, PANO_W)
                val c = (x0 + shift + w).coerceIn(0, PANO_W)
                if (c <= a) continue
                glScissor(a, y0, c - a, y1 - y0)
                drawQuad()
            }
        }
        glDisable(GL_SCISSOR_TEST)
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        if (shown == CAMERA && roomFrames++ % 120 == 0) { // for glass blur and filling gaps
            Gl.bind(0, target.tex)
            glGenerateMipmap(GL_TEXTURE_2D)
        }
    }

    private val handPainter = runCatching { Program(Shaders.SCREEN_V, Shaders.HAND_F) }.getOrNull()
    private var handTarget: Target? = null

    private val pbo = IntArray(2)
    private val fences = LongArray(2)
    private var pboNext = 0
    private var pboSize = 0

    /**
     * Downscales the camera frame to [w]x[h] and starts an asynchronous readback. A synchronous read waits for the GPU
     * and stalls rendering every time, so the result is collected on a later frame with [takeHands].
     */
    fun startHands(room: Room, w: Int, h: Int, flip: Boolean) {
        val painter = handPainter ?: return
        if (fences[pboNext] != 0L) return // previous readback not collected yet
        val target = handTarget?.takeIf { it.width == w && it.height == h } ?: Target(w, h).also { handTarget?.release(); handTarget = it }
        if (pbo[0] == 0 || pboSize != w * h * 4) {
            if (pbo[0] != 0) glDeleteBuffers(2, pbo, 0)
            glGenBuffers(2, pbo, 0)
            pboSize = w * h * 4
            for (id in pbo) {
                glBindBuffer(GL_PIXEL_PACK_BUFFER, id)
                glBufferData(GL_PIXEL_PACK_BUFFER, pboSize, null, GL_STREAM_READ)
            }
        }
        target.bind()
        glDisable(GL_BLEND)
        painter.use()
        Gl.bind(0, room.texture, android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        glUniform1i(painter["uTex"], 0)
        glUniform1i(painter["uFlip"], if (flip) 1 else 0)
        drawQuad()
        glBindBuffer(GL_PIXEL_PACK_BUFFER, pbo[pboNext])
        glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, 0)
        glBindBuffer(GL_PIXEL_PACK_BUFFER, 0)
        fences[pboNext] = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
        pboNext = 1 - pboNext
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glEnable(GL_BLEND)
    }

    /** Fills [out] if a readback has finished. Never waits. */
    fun takeHands(out: () -> java.nio.ByteBuffer?): Boolean {
        for (k in 0..1) {
            val i = (pboNext + k) % 2 // oldest first
            val f = fences[i]
            if (f == 0L) continue
            val state = glClientWaitSync(f, 0, 0)
            if (state != GL_ALREADY_SIGNALED && state != GL_CONDITION_SATISFIED) continue
            glDeleteSync(f)
            fences[i] = 0L
            val buffer = out() ?: return false
            glBindBuffer(GL_PIXEL_PACK_BUFFER, pbo[i])
            val mapped = glMapBufferRange(GL_PIXEL_PACK_BUFFER, 0, pboSize, GL_MAP_READ_BIT) as? java.nio.ByteBuffer
            val ok = mapped != null
            if (mapped != null) {
                buffer.clear()
                buffer.put(mapped)
                buffer.flip()
            }
            glUnmapBuffer(GL_PIXEL_PACK_BUFFER)
            glBindBuffer(GL_PIXEL_PACK_BUFFER, 0)
            return ok
        }
        return false
    }

    fun uploadCamera(bitmap: Bitmap) {
        val size = bitmap.width to bitmap.height
        if (cameraTex == 0 || size != cameraSize) {
            if (cameraTex != 0) Gl.delete(cameraTex)
            cameraTex = Gl.texture(bitmap)
            cameraSize = size
        } else {
            Gl.bind(0, cameraTex)
            GLUtils.texSubImage2D(GL_TEXTURE_2D, 0, 0, 0, bitmap)
            glGenerateMipmap(GL_TEXTURE_2D)
        }
    }

    /** [tan]: tangents of the left, bottom, right and top view angles. */
    fun draw(head: FloatArray, tan: FloatArray, viewProj: FloatArray, eye: FloatArray) {
        glDisable(GL_BLEND)
        sky.use()
        Gl.bind(0, texture)
        glUniform1i(sky["uEnv"], 0)
        glUniformMatrix4fv(sky["uHead"], 1, false, head, 0)
        glUniform4fv(sky["uTan"], 1, tan, 0)
        glUniform1f(sky["uFade"], shade)
        glUniform1i(sky["uCamera"], if (isCamera) 1 else if (realWorld) 2 else 0)
        glUniform2f(sky["uCamTan"], CAM_TAN_X, CAM_TAN_Y)
        drawQuad()
        glEnable(GL_BLEND)
        if (shown != CAMERA) return
        if (roomPano != null && livePainter != null) drawLive(viewProj, eye)
        val painter = blendPainter
        if (immersionNow > 0.003f && painter != null && panoKind == immersionKind) {
            glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
            painter.use()
            Gl.bind(0, pano!!.tex)
            glUniform1i(painter["uEnv"], 0)
            glUniformMatrix4fv(painter["uHead"], 1, false, head, 0)
            glUniform4fv(painter["uTan"], 1, tan, 0)
            glUniform1f(painter["uFade"], shade)
            glUniform1f(painter["uAmount"], immersionNow)
            glUniform3fv(painter["uCenter"], 1, immersionCenter, 0)
            drawQuad()
        }
    }

    private fun drawLive(viewProj: FloatArray, eye: FloatArray) {
        val livePainter = livePainter ?: return
        glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        livePainter.use()
        Gl.bind(0, liveTexture, android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        glUniform1i(livePainter["uTex"], 0)
        glUniformMatrix4fv(livePainter["uViewProj"], 1, false, viewProj, 0)
        glUniform3fv(livePainter["uEye"], 1, eye, 0)
        glUniformMatrix4fv(livePainter["uLive"], 1, false, live, 0)
        glUniform4fv(livePainter["uLens"], 1, lens, 0)
        glUniform1f(livePainter["uFade"], shade)
        drawQuad()
    }

    companion object {
        /** Kinds 0-2 are the procedural environments (lake, moon, dunes); 3 is the real world camera. */
        const val CAMERA = 3
        /** Photo environments start here, one per entry of [PHOTO_FILES]; 3 stays the real world for saved settings. */
        const val PHOTO_BASE = 4
        /**
         * File names under assets/env/: `<name>.jpg` is the full 4096x2048 panorama, stored vertically flipped
         * (see [loadPhoto]); `<name>_thumb.jpg` is the upright 384x240 card preview.
         */
        val PHOTO_FILES = arrayOf("forest", "meadow", "rocks", "night_bridge", "pure_sky")
        /** Labels shown in the Environments tab, same order as [PHOTO_FILES]. */
        val PHOTO_NAMES = arrayOf("Forest", "Meadow", "Rocks", "Winter night", "Open sky")
        /**
         * Video environments start here, one per entry of [VIDEO_FILES]: assets/env/video/<name>.mp4 is a looping
         * 2048x1024 equirectangular video with sound, <name>_thumb.jpg its upright 384x240 card preview.
         */
        val VIDEO_BASE = PHOTO_BASE + PHOTO_FILES.size
        val VIDEO_FILES = arrayOf("falls", "bridge", "ducks", "beach", "suthep")
        val VIDEO_NAMES = arrayOf("Crystal falls", "Tower Bridge", "Park pond", "Pebbly beach", "Doi Suthep")
        /** Highest environment kind; stored in the preferences. */
        val MAX_KIND = VIDEO_BASE + VIDEO_FILES.size - 1
        /** Poco F5 main camera: 6.49 x 4.87 mm sensor, 4.68 mm focal length. */
        const val CAM_TAN_X = 0.694f
        const val CAM_TAN_Y = 0.521f
        private const val PANO_W = 4096
        private const val PANO_H = 2048
        private const val TILE = 512
        private const val COLS = PANO_W / TILE
        private const val ROWS = PANO_H / TILE
        /** Bundled videos are 2048x1024 (2:1 equirectangular): sharp enough in VR and light to decode. */
        const val VIDEO_W = 2048
        const val VIDEO_H = 1024
        /** The Environment that opened the active video; a recreated GL context takes it over. */
        private var lastOwner: Environment? = null
    }
}
