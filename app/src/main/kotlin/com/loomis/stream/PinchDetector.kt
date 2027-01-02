package com.loomis.stream

/** Turns per-frame hand position and finger gap into pointer movement and clicks. */
class PinchDetector(private val sink: Sink) {
    interface Sink {
        /**
         * A hand is visible. [tips]: x,y view-angle tangents of the five fingertips (thumb to pinky),
         * [closeness]: 0 open, 1 pinched, [depth]: hand distance from the camera (meters, approximate),
         * [palm]: 1 palm facing the user, -1 back of the hand, 0 unknown.
         */
        fun onHand(tips: FloatArray, closeness: Float, depth: Float, palm: Float)
        fun onPinchDown()
        fun onPinchUp()
        fun onHandLost()
    }

    private val lock = Any()
    private var seen = false
    private var down = false
    private var closedFrames = 0
    private var openFrames = 0
    private var missing = 0
    @Volatile private var closeThresh = CLOSE
    @Volatile private var openThresh = OPEN
    @Volatile private var lostOpenFrames = 6
    @Volatile private var lostPinchedFrames = 12

    fun setThresholds(close: Float, open: Float) = synchronized(lock) {
        val c = close.coerceIn(0.20f, 0.48f)
        closeThresh = c
        openThresh = open.coerceIn(c + 0.06f, 0.68f)
    }

    fun setRecoveryFrames(openFrames: Int = 6, pinchedFrames: Int = 12) = synchronized(lock) {
        val lo = openFrames.coerceIn(3, 24)
        lostOpenFrames = lo
        lostPinchedFrames = pinchedFrames.coerceIn(lo, 30)
    }

    /** 0 when tracking cleanly, approaching 1 right before tracking-loss timeout resets the hand. */
    val lossProgress: Float
        get() = synchronized(lock) {
            val limit = if (down) lostPinchedFrames else lostOpenFrames
            (missing.toFloat() / limit.coerceAtLeast(1)).coerceIn(0f, 1f)
        }

    /** [gap]: thumb-to-index fingertip distance / palm size, measured in 3D. */
    fun update(tips: FloatArray, gap: Float, depth: Float, palm: Float = 0f) {
        val close: Float
        val open: Float
        var fireDown = false
        var fireUp = false
        synchronized(lock) {
            close = closeThresh
            open = openThresh
            missing = 0
            seen = true
            if (!down) {
                closedFrames = if (gap < close) closedFrames + 1 else 0
                if (closedFrames >= 2) {
                    down = true
                    openFrames = 0
                    fireDown = true
                }
            } else {
                openFrames = if (gap > open) openFrames + 1 else 0
                if (openFrames >= 2) {
                    closedFrames = 0
                    down = false
                    fireUp = true
                }
            }
        }
        sink.onHand(tips, ((FAR - gap) / (FAR - close)).coerceIn(0f, 1f), depth, palm)
        if (fireDown) sink.onPinchDown()
        if (fireUp) sink.onPinchUp()
    }

    /** The hand left the image; a few frames of tolerance are allowed. */
    fun lost() {
        val shouldReset = synchronized(lock) {
            seen && ++missing >= if (down) lostPinchedFrames else lostOpenFrames
        }
        if (shouldReset) reset()
    }

    fun reset() {
        val fireUp: Boolean
        val fireLost: Boolean
        synchronized(lock) {
            closedFrames = 0
            fireUp = down
            down = false
            fireLost = seen
            seen = false
        }
        if (fireUp) sink.onPinchUp()
        if (fireLost) sink.onHandLost()
    }

    private companion object {
        const val CLOSE = 0.34f
        const val OPEN = 0.48f
        const val FAR = 1.0f
    }
}
