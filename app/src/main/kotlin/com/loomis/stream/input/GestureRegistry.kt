package com.loomis.stream.input

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max

/** All built-in recognizable hand gestures (static poses, motion gestures, two-hand combos, long-hold). */
enum class GestureType(val label: String, val motion: Boolean = false, val twoHand: Boolean = false) {
    NONE("None"),
    PINCH("Pinch"),
    FIST("Fist"),
    OPEN_PALM("Open palm"),
    PEACE_SIGN("Peace sign"),
    THUMBS_UP("Thumbs up"),
    POINTING("Pointing"),
    FINGER_TAP("Finger tap"),
    SWIPE_LEFT("Swipe left", motion = true),
    SWIPE_RIGHT("Swipe right", motion = true),
    SWIPE_UP("Swipe up", motion = true),
    SWIPE_DOWN("Swipe down", motion = true),
    CIRCLE_CW("Circle clockwise", motion = true),
    CIRCLE_CCW("Circle counter-cw", motion = true),
    TWO_HAND_SPREAD("Two-hand spread", twoHand = true),
    TWO_HAND_CLOSE("Two-hand clap", twoHand = true),
    TWO_HAND_FRAME("Two-hand frame", twoHand = true),
    LONG_HOLD_FIST("Hold fist"),
    LONG_HOLD_PALM("Hold palm"),
    CUSTOM_1("Custom slot 1"),
    CUSTOM_2("Custom slot 2"),
    CUSTOM_3("Custom slot 3"),
}

/** Configurable actions bound to any gesture or controller input. */
enum class VrInputAction(val label: String, val sensitive: Boolean = false) {
    NONE("No action"),
    CLICK("Select / click"),
    BACK("Back"),
    HOME("Toggle home"),
    OPEN_APP("Open favorite app"),
    CLOSE_WINDOW("Close window"),
    CLOSE_ALL("Close all windows", sensitive = true),
    SWITCH_WINDOW("Next window"),
    RESIZE_LARGER("Bigger window"),
    RESIZE_SMALLER("Smaller window"),
    MOVE_WINDOW_LEFT("Move window left"),
    MOVE_WINDOW_RIGHT("Move window right"),
    ARRANGE_ARC("Smart Arc layout"),
    SAVE_WORKSPACE("Save workspace"),
    NEXT_ENVIRONMENT("Next environment"),
    TOGGLE_AI("Open AI assistant"),
    VOICE_AI("Voice AI"),
    SCAN_OCR("Scan text (OCR)"),
    DESCRIBE_SCENE("Describe scene"),
    TAKE_SCREENSHOT("Take screenshot"),
    MEDIA_PLAY_PAUSE("Media play / pause"),
    MEDIA_NEXT("Media next track"),
    MEDIA_PREV("Media prev track"),
    VOLUME_UP("Volume up"),
    VOLUME_DOWN("Volume down"),
    TOGGLE_GAME_MODE("Toggle game mode"),
    TOGGLE_KEYBOARD("Toggle keyboard"),
    RECENTER("Recenter view"),
    SNAP_TURN_LEFT("Snap turn left"),
    SNAP_TURN_RIGHT("Snap turn right"),
}

/** User-recorded custom static pose template matched via 5-finger extension + thumb-up/index-up flags. */
data class CustomGestureTemplate(
    val slot: GestureType,
    val name: String,
    /** 5 average finger extension values (0..1, thumb..pinky). */
    val extensions: FloatArray,
    val requirePalmUp: Boolean = false,
    val maxDistance: Float = 0.22f,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CustomGestureTemplate) return false
        return slot == other.slot && name == other.name &&
            extensions.contentEquals(other.extensions) &&
            requirePalmUp == other.requirePalmUp &&
            maxDistance == other.maxDistance
    }

    override fun hashCode(): Int {
        var r = slot.hashCode()
        r = 31 * r + name.hashCode()
        r = 31 * r + extensions.contentHashCode()
        r = 31 * r + requirePalmUp.hashCode()
        r = 31 * r + maxDistance.hashCode()
        return r
    }
}

/** Event fired when a gesture completes its hold/motion threshold and passes confidence & cooldown checks. */
data class GestureEvent(
    val type: GestureType,
    val action: VrInputAction,
    val side: HandSide,
    val confidence: Float,
    val timestampMs: Long,
)

/**
 * Full customizable gesture engine supporting:
 * - Static poses (fist, open palm, peace, thumbs up, pointing, pinch)
 * - Long-hold variants (hold fist, hold open palm)
 * - Motion gestures (swipe L/R/U/D, clockwise/counter-clockwise circle)
 * - Two-hand combinations (spread, clap/close, frame)
 * - User-recorded custom templates (3 slots)
 * - Per-gesture action bindings, confidence gating, debounce hold, and cooldown
 */
class GestureRegistry(
    var holdMs: Long = 520L,
    var longHoldMs: Long = 1350L,
    var cooldownMs: Long = 1500L,
    var minConfidence: Float = 0.25f,
    var sensitivity: Float = 1.0f,
) {
    val bindings: MutableMap<GestureType, VrInputAction> = defaultBindings().toMutableMap()
    val templates: MutableMap<GestureType, CustomGestureTemplate> = LinkedHashMap()

    private var candidate = GestureType.NONE
    private var candidateSince = 0L
    private var regularFired = false
    private var longFired = false
    private var hasFired = false
    private var lastFiredAt = 0L

    // Motion history ring buffer (palm center normalized coordinates + timestamp)
    private val histX = FloatArray(MOTION_SAMPLES)
    private val histY = FloatArray(MOTION_SAMPLES)
    private val histT = LongArray(MOTION_SAMPLES)
    private var histCount = 0
    private var histHead = 0
    private var lastMotionAt = 0L

    // Two-hand combo state
    private var twoHandLastAt = 0L
    private var prevSpan = -1f
    private var frameSince = 0L

    // Live template recorder
    private var recordingSlot: GestureType? = null
    private var recordingName: String = ""
    private val recordAccum = FloatArray(5)
    private var recordCount = 0
    private var recordPalmSum = 0f

    val isRecording: Boolean get() = recordingSlot != null

    /** Hold progress 0..1 for HUD ring feedback. */
    var holdProgress: Float = 0f
        private set
    var activeCandidate: GestureType = GestureType.NONE
        private set

    fun startRecording(slot: GestureType, name: String = slot.label) {
        recordingSlot = slot
        recordingName = name.ifBlank { slot.label }
        recordAccum.fill(0f)
        recordCount = 0
        recordPalmSum = 0f
    }

    fun cancelRecording() {
        recordingSlot = null
        recordCount = 0
        recordingSide = HandSide.UNKNOWN
    }

    private var recordingSide: HandSide = HandSide.UNKNOWN
    private var lastTwoHandSeenAt: Long = 0L

    /** Feeds one sample during recording; returns the finished [CustomGestureTemplate] once enough frames are captured. */
    fun recordSample(frame: HandFrame): CustomGestureTemplate? {
        val slot = recordingSlot ?: return null
        if (frame.confidence < minConfidence) return null
        if (recordingSide == HandSide.UNKNOWN) recordingSide = frame.side
        else if (frame.side != HandSide.UNKNOWN && frame.side != recordingSide) return null
        val sig = frame.extensionSignature()
        for (i in 0 until 5) recordAccum[i] += sig[i]
        recordPalmSum += frame.palmFacing
        recordCount++
        if (recordCount < RECORD_FRAMES) return null
        val avg = FloatArray(5) { recordAccum[it] / recordCount }
        val requirePalmUp = (recordPalmSum / recordCount) > 0.45f
        val tmpl = CustomGestureTemplate(slot, recordingName, avg, requirePalmUp)
        templates[slot] = tmpl
        recordingSlot = null
        recordCount = 0
        recordingSide = HandSide.UNKNOWN
        return tmpl
    }

    fun reset() {
        candidate = GestureType.NONE
        activeCandidate = GestureType.NONE
        candidateSince = 0L
        holdProgress = 0f
        regularFired = false
        longFired = false
        histCount = 0
        histHead = 0
        prevSpan = -1f
        frameSince = 0L
        lastTwoHandSeenAt = 0L
    }

    fun setAction(gesture: GestureType, action: VrInputAction) {
        bindings[gesture] = action
    }

    fun actionFor(gesture: GestureType): VrInputAction = bindings[gesture] ?: VrInputAction.NONE

    /** Processes a single hand frame and returns a [GestureEvent] when triggered, otherwise null. */
    fun update(frame: HandFrame): GestureEvent? {
        if (frame.landmarks.size < 42 || frame.confidence < minConfidence) {
            holdProgress = 0f
            activeCandidate = GestureType.NONE
            candidate = GestureType.NONE
            regularFired = false
            longFired = false
            return null
        }
        val now = frame.timestampMs
        if (isRecording) {
            recordSample(frame)
            return null
        }

        // 1. Check motion gestures (swipes & circles) using palm center trail.
        recordMotion(frame.palmCenterX, frame.palmCenterY, now)
        if (!inCooldown(now, lastMotionAt, cooldownMs)) {
            val motion = detectMotion(now)
            if (motion != GestureType.NONE && actionFor(motion) != VrInputAction.NONE) {
                lastMotionAt = now
                hasFired = true
                lastFiredAt = now
                histCount = 0
                return emit(motion, frame.side, frame.confidence, now)
            }
        }

        // 2. Check static poses & custom templates.
        val pose = matchTemplate(frame) ?: classifyStaticPose(frame.landmarks, frame.fingers, frame.pinchGap)
        if (pose == GestureType.NONE) {
            candidate = GestureType.NONE
            activeCandidate = GestureType.NONE
            holdProgress = 0f
            regularFired = false
            longFired = false
            return null
        }
        val longTarget = when (pose) {
            GestureType.FIST -> GestureType.LONG_HOLD_FIST
            GestureType.OPEN_PALM -> GestureType.LONG_HOLD_PALM
            else -> GestureType.NONE
        }
        val hasRegularBinding = actionFor(pose) != VrInputAction.NONE
        val hasLongBinding = longTarget != GestureType.NONE && actionFor(longTarget) != VrInputAction.NONE
        if (!hasRegularBinding && !hasLongBinding) {
            candidate = GestureType.NONE
            activeCandidate = GestureType.NONE
            holdProgress = 0f
            regularFired = false
            longFired = false
            return null
        }
        val continuingLong = pose == candidate && regularFired && !longFired && hasLongBinding
        if (!continuingLong && hasFired && now - lastFiredAt < cooldownMs) {
            holdProgress = 0f
            return null
        }
        if (pose != candidate) {
            candidate = pose
            activeCandidate = pose
            candidateSince = now
            holdProgress = 0f
            regularFired = false
            longFired = false
            return null
        }
        val elapsed = now - candidateSince
        val scaledHold = (holdMs / sensitivity.coerceIn(0.6f, 1.8f)).toLong().coerceAtLeast(200L)
        val effLongHold = maxOf(longHoldMs, scaledHold + 400L)
        holdProgress = if (regularFired) ((elapsed - scaledHold).toFloat() / (effLongHold - scaledHold).coerceAtLeast(100L)).coerceIn(0f, 1f)
        else (elapsed.toFloat() / scaledHold).coerceIn(0f, 1f)

        // Check long-hold variant while continuing to hold fist or open palm after initial fire.
        if (longFired) return null
        if (elapsed >= effLongHold && hasLongBinding) {
            longFired = true
            hasFired = true
            lastFiredAt = now
            holdProgress = 1f
            return emit(longTarget, frame.side, frame.confidence, now)
        }
        if (!regularFired && elapsed >= scaledHold) {
            regularFired = true
            if (hasRegularBinding) {
                hasFired = true
                lastFiredAt = now
            }
            if (!hasLongBinding) {
                candidate = GestureType.NONE
                activeCandidate = GestureType.NONE
                holdProgress = 0f
                regularFired = false
            }
            if (hasRegularBinding) return emit(pose, frame.side, frame.confidence, now)
        }
        return null
    }

    /** Detects simultaneous two-hand combinations (spread, clap/close, rectangular frame). */
    fun updateTwoHands(a: HandFrame, b: HandFrame): GestureEvent? {
        val now = max(a.timestampMs, b.timestampMs)
        if (a.confidence < minConfidence || b.confidence < minConfidence) {
            prevSpan = -1f
            frameSince = 0L
            lastTwoHandSeenAt = 0L
            return null
        }
        val span = hypot(a.palmCenterX - b.palmCenterX, a.palmCenterY - b.palmCenterY)
        val staleGap = lastTwoHandSeenAt > 0L && now - lastTwoHandSeenAt > 250L
        lastTwoHandSeenAt = now
        if (staleGap) {
            prevSpan = span
            frameSince = 0L
            return null
        }
        if (inCooldown(now, twoHandLastAt, cooldownMs)) {
            prevSpan = span
            return null
        }
        val conf = (a.confidence + b.confidence) * 0.5f

        // Two-hand spread / clap detected via span velocity over consecutive frames.
        if (prevSpan >= 0f) {
            val delta = span - prevSpan
            val threshold = (0.14f / sensitivity.coerceIn(0.6f, 1.8f))
            if (delta > threshold && span > 0.42f && actionFor(GestureType.TWO_HAND_SPREAD) != VrInputAction.NONE) {
                twoHandLastAt = now
                prevSpan = span
                return emit(GestureType.TWO_HAND_SPREAD, HandSide.UNKNOWN, conf, now)
            }
            if (delta < -threshold && span < 0.16f && actionFor(GestureType.TWO_HAND_CLOSE) != VrInputAction.NONE) {
                twoHandLastAt = now
                prevSpan = span
                return emit(GestureType.TWO_HAND_CLOSE, HandSide.UNKNOWN, conf, now)
            }
        }
        prevSpan = span

        // Two-hand camera frame (both hands show index + thumb extended, L-shape, moderate distance).
        val aFrame = a.fingers[0].isExtended && a.fingers[1].isExtended && a.fingers[2].isCurled && a.fingers[3].isCurled
        val bFrame = b.fingers[0].isExtended && b.fingers[1].isExtended && b.fingers[2].isCurled && b.fingers[3].isCurled
        if (aFrame && bFrame && span in 0.22f..0.72f && actionFor(GestureType.TWO_HAND_FRAME) != VrInputAction.NONE) {
            if (frameSince == 0L) frameSince = now
            else if (now - frameSince >= holdMs) {
                twoHandLastAt = now
                frameSince = 0L
                return emit(GestureType.TWO_HAND_FRAME, HandSide.UNKNOWN, conf, now)
            }
        } else {
            frameSince = 0L
        }
        return null
    }

    private fun emit(type: GestureType, side: HandSide, confidence: Float, now: Long): GestureEvent {
        return GestureEvent(type, actionFor(type), side, confidence, now)
    }

    private fun inCooldown(now: Long, last: Long, cd: Long): Boolean = last != 0L && now - last < cd

    private fun recordMotion(x: Float, y: Float, t: Long) {
        histX[histHead] = x
        histY[histHead] = y
        histT[histHead] = t
        histHead = (histHead + 1) % MOTION_SAMPLES
        if (histCount < MOTION_SAMPLES) histCount++
    }

    private fun detectMotion(now: Long): GestureType {
        if (histCount < 5) return GestureType.NONE
        val oldestIdx = (histHead - histCount + MOTION_SAMPLES) % MOTION_SAMPLES
        val newestIdx = (histHead - 1 + MOTION_SAMPLES) % MOTION_SAMPLES
        val dt = now - histT[oldestIdx]
        if (dt !in 120L..900L) return GestureType.NONE

        val dx = histX[newestIdx] - histX[oldestIdx]
        val dy = histY[newestIdx] - histY[oldestIdx]
        val dist = hypot(dx, dy)
        val swipeThresh = 0.24f / sensitivity.coerceIn(0.6f, 1.8f)

        // Straight swipe if displacement is large and reasonably direct.
        if (dist >= swipeThresh) {
            var pathLen = 0f
            for (k in 1 until histCount) {
                val i0 = (oldestIdx + k - 1) % MOTION_SAMPLES
                val i1 = (oldestIdx + k) % MOTION_SAMPLES
                pathLen += hypot(histX[i1] - histX[i0], histY[i1] - histY[i0])
            }
            if (dist / pathLen.coerceAtLeast(1e-4f) > 0.80f) {
                return if (abs(dx) > abs(dy) * 1.25f) {
                    if (dx > 0f) GestureType.SWIPE_RIGHT else GestureType.SWIPE_LEFT
                } else if (abs(dy) > abs(dx) * 1.25f) {
                    if (dy > 0f) GestureType.SWIPE_DOWN else GestureType.SWIPE_UP
                } else GestureType.NONE
            }
        }

        // Circular motion: closed path with high cumulative signed angular sweep.
        if (histCount >= 8) {
            var cx = 0f
            var cy = 0f
            for (k in 0 until histCount) {
                val idx = (oldestIdx + k) % MOTION_SAMPLES
                cx += histX[idx]; cy += histY[idx]
            }
            cx /= histCount; cy /= histCount
            var avgR = 0f
            for (k in 0 until histCount) {
                val idx = (oldestIdx + k) % MOTION_SAMPLES
                avgR += hypot(histX[idx] - cx, histY[idx] - cy)
            }
            avgR /= histCount
            val minR = 0.06f / sensitivity.coerceIn(0.6f, 1.8f)
            if (avgR >= minR && dist < avgR * 1.4f) {
                var angleSum = 0f
                var prevA = atan2(histY[oldestIdx] - cy, histX[oldestIdx] - cx)
                for (k in 1 until histCount) {
                    val idx = (oldestIdx + k) % MOTION_SAMPLES
                    val a = atan2(histY[idx] - cy, histX[idx] - cx)
                    var d = a - prevA
                    while (d > Math.PI) d -= (2.0 * Math.PI).toFloat()
                    while (d < -Math.PI) d += (2.0 * Math.PI).toFloat()
                    angleSum += d
                    prevA = a
                }
                if (abs(angleSum) >= 4.2f) { // ~240 deg closed arc
                    return if (angleSum > 0f) GestureType.CIRCLE_CW else GestureType.CIRCLE_CCW
                }
            }
        }
        return GestureType.NONE
    }

    private fun matchTemplate(frame: HandFrame): GestureType? {
        if (templates.isEmpty()) return null
        val sig = frame.extensionSignature()
        var best: GestureType? = null
        var bestDist = Float.MAX_VALUE
        for (tmpl in templates.values) {
            if (actionFor(tmpl.slot) == VrInputAction.NONE) continue
            if (tmpl.requirePalmUp && frame.palmFacing < 0.35f) continue
            val d = HandKinematics.signatureDistance(sig, tmpl.extensions)
            if (d <= tmpl.maxDistance && d < bestDist) {
                bestDist = d
                best = tmpl.slot
            }
        }
        return best
    }

    companion object {
        const val MOTION_SAMPLES = 16
        const val RECORD_FRAMES = 12

        fun defaultBindings(): Map<GestureType, VrInputAction> = linkedMapOf(
            // Conservative defaults: only deliberate, unambiguous poses fire out of the box
            // so aiming, pinching, typing, and moving your hand never trigger accidental actions.
            GestureType.PEACE_SIGN to VrInputAction.VOICE_AI,
            GestureType.FIST to VrInputAction.NONE,
            GestureType.LONG_HOLD_FIST to VrInputAction.CLOSE_WINDOW,
            GestureType.OPEN_PALM to VrInputAction.NONE,
            GestureType.LONG_HOLD_PALM to VrInputAction.RECENTER,
            GestureType.THUMBS_UP to VrInputAction.SAVE_WORKSPACE,
            GestureType.POINTING to VrInputAction.NONE,
            GestureType.SWIPE_LEFT to VrInputAction.NONE,
            GestureType.SWIPE_RIGHT to VrInputAction.NONE,
            GestureType.SWIPE_UP to VrInputAction.NONE,
            GestureType.SWIPE_DOWN to VrInputAction.NONE,
            GestureType.CIRCLE_CW to VrInputAction.NONE,
            GestureType.CIRCLE_CCW to VrInputAction.NONE,
            GestureType.TWO_HAND_SPREAD to VrInputAction.ARRANGE_ARC,
            GestureType.TWO_HAND_CLOSE to VrInputAction.NONE,
            GestureType.TWO_HAND_FRAME to VrInputAction.TAKE_SCREENSHOT,
            GestureType.CUSTOM_1 to VrInputAction.NONE,
            GestureType.CUSTOM_2 to VrInputAction.NONE,
            GestureType.CUSTOM_3 to VrInputAction.NONE,
        )

        /**
         * Stateless scale-invariant pose classification from 21 normalized 2D landmarks.
         * Also compatible with callers that only pass a raw 42-float landmark array.
         */
        fun classifyStaticPose(
            lm: FloatArray,
            fingers: Array<FingerState> = HandKinematics.extractFingers(lm),
            pinchGap: Float = Float.NaN,
        ): GestureType {
            if (lm.size < 42) return GestureType.NONE
            val palm = HandKinematics.dist2(lm, 0, 9).coerceAtLeast(0.02f)

            fun extended(pip: Int, tip: Int): Boolean =
                HandKinematics.dist2(lm, 0, tip) > HandKinematics.dist2(lm, 0, pip) * 1.18f &&
                    HandKinematics.dist2(lm, 0, tip) > palm * 1.15f

            fun curled(pip: Int, tip: Int): Boolean =
                HandKinematics.dist2(lm, 0, tip) < HandKinematics.dist2(lm, 0, pip) * 1.05f

            val idxExt = extended(6, 8)
            val midExt = extended(10, 12)
            val rngExt = extended(14, 16)
            val pnkExt = extended(18, 20)

            val idxCurl = curled(6, 8)
            val midCurl = curled(10, 12)
            val rngCurl = curled(14, 16)
            val pnkCurl = curled(18, 20)

            val thumbFar = HandKinematics.dist2(lm, 4, 5) > palm * 0.55f
            val thumbUp = lm[4 * 2 + 1] < lm[2 * 2 + 1] - palm * 0.25f
            val idxUp = lm[8 * 2 + 1] < lm[6 * 2 + 1] - palm * 0.20f

            val isOpenPalm = idxExt && midExt && rngExt && pnkExt && (thumbFar || fingers[0].extension > 0.58f)
            val isPinch = !pinchGap.isNaN() && pinchGap < 0.30f && midExt && rngExt

            return when {
                isPinch -> GestureType.PINCH
                idxExt && midExt && rngCurl && pnkCurl -> GestureType.PEACE_SIGN
                idxExt && idxUp && midCurl && rngCurl && pnkCurl && !thumbUp -> GestureType.POINTING
                thumbUp && thumbFar && idxCurl && midCurl && rngCurl && pnkCurl -> GestureType.THUMBS_UP
                isOpenPalm -> GestureType.OPEN_PALM
                !thumbUp && idxCurl && midCurl && rngCurl && pnkCurl && HandKinematics.dist2(lm, 4, 8) < palm * 0.9f -> GestureType.FIST
                else -> GestureType.NONE
            }
        }
    }
}
