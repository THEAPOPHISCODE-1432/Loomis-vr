package com.loomis.stream.input

import kotlin.math.abs
import kotlin.math.hypot

/** Detected hardware family (based on USB/BT vendor ID or device name; best-effort only). */
enum class ControllerKind(val label: String) {
    XBOX("Xbox"),
    PLAYSTATION("PlayStation"),
    SWITCH("Switch / Nintendo"),
    GENERIC("Generic HID");

    companion object {
        fun detect(vendorId: Int, name: String?): ControllerKind {
            val low = name?.lowercase().orEmpty()
            return when {
                vendorId == 0x045E || low.contains("xbox") -> XBOX
                vendorId == 0x054C || low.contains("playstation") || low.contains("dualsense") || low.contains("dualshock") -> PLAYSTATION
                vendorId == 0x057E || low.contains("nintendo") || low.contains("pro controller") || low.contains("joy-con") -> SWITCH
                else -> GENERIC
            }
        }
    }
}

/** Normalized gamepad buttons independent of vendor labeling. */
enum class ControllerButton(val label: String) {
    A("A / Cross"),
    B("B / Circle"),
    X("X / Square"),
    Y("Y / Triangle"),
    L1("L1 / LB"),
    R1("R1 / RB"),
    L2("L2 / LT"),
    R2("R2 / RT"),
    L3("L3 (Left stick)"),
    R3("R3 (Right stick)"),
    START("Start / Menu"),
    SELECT("Select / Share"),
    MODE("Home / Guide"),
    DPAD_UP("D-pad Up"),
    DPAD_DOWN("D-pad Down"),
    DPAD_LEFT("D-pad Left"),
    DPAD_RIGHT("D-pad Right"),
}

enum class ControllerAxis(val label: String) {
    LEFT_X("Left stick X"),
    LEFT_Y("Left stick Y"),
    RIGHT_X("Right stick X"),
    RIGHT_Y("Right stick Y"),
    LTRIGGER("Left trigger"),
    RTRIGGER("Right trigger"),
    HAT_X("D-pad hat X"),
    HAT_Y("D-pad hat Y"),
}

enum class StickRole(val label: String) {
    NONE("Off"),
    POINTER("Aim pointer"),
    SCROLL("Scroll window"),
    TURN("VR turn (snap/smooth)"),
    MOVE_WINDOW("Move window"),
}

/** Per-controller or global analog stick & trigger calibration settings. */
data class ControllerCalibration(
    val leftDeadzone: Float = 0.14f,
    val rightDeadzone: Float = 0.14f,
    val outerDeadzone: Float = 0.96f,
    val stickSensitivity: Float = 1.0f,
    val invertLeftY: Boolean = false,
    val invertRightY: Boolean = false,
    val leftTriggerMin: Float = 0.05f,
    val leftTriggerMax: Float = 0.95f,
    val rightTriggerMin: Float = 0.05f,
    val rightTriggerMax: Float = 0.95f,
    val hapticsEnabled: Boolean = true,
) {
    fun clamped(): ControllerCalibration = copy(
        leftDeadzone = leftDeadzone.coerceIn(0.02f, 0.45f),
        rightDeadzone = rightDeadzone.coerceIn(0.02f, 0.45f),
        outerDeadzone = outerDeadzone.coerceIn(0.70f, 1.0f),
        stickSensitivity = stickSensitivity.coerceIn(0.4f, 2.5f),
        leftTriggerMin = leftTriggerMin.coerceIn(0.0f, 0.40f),
        leftTriggerMax = leftTriggerMax.coerceIn(0.50f, 1.0f),
        rightTriggerMin = rightTriggerMin.coerceIn(0.0f, 0.40f),
        rightTriggerMax = rightTriggerMax.coerceIn(0.50f, 1.0f),
    )

    /** Applies radial deadzone, outer threshold, and response curve to a 2D stick pair into [out]. */
    fun applyStick(rawX: Float, rawY: Float, isRight: Boolean, out: FloatArray) {
        val dz = if (isRight) rightDeadzone else leftDeadzone
        val invY = if (isRight) invertRightY else invertLeftY
        val rx = if (rawX.isFinite()) rawX.coerceIn(-1f, 1f) else 0f
        val ry = (if (rawY.isFinite()) rawY.coerceIn(-1f, 1f) else 0f) * if (invY) -1f else 1f
        val mag = hypot(rx, ry)
        if (mag <= dz) {
            out[0] = 0f
            out[1] = 0f
            return
        }
        val span = (outerDeadzone - dz).coerceAtLeast(0.15f)
        val norm = ((mag - dz) / span).coerceIn(0f, 1f)
        // Mild cubic-blended curve for fine aim near center and fast sweeps near rim.
        val curved = norm * (0.55f + 0.45f * norm)
        val scale = (curved / mag) * stickSensitivity
        out[0] = (rx * scale).coerceIn(-2.5f, 2.5f)
        out[1] = (ry * scale).coerceIn(-2.5f, 2.5f)
    }

    /** Calibrates an analog trigger axis into 0..1. */
    fun applyTrigger(raw: Float, isRight: Boolean): Float {
        if (!raw.isFinite()) return 0f
        val minT = if (isRight) rightTriggerMin else leftTriggerMin
        val maxT = if (isRight) rightTriggerMax else leftTriggerMax
        return ((raw - minT) / (maxT - minT).coerceAtLeast(0.15f)).coerceIn(0f, 1f)
    }
}

/** Button + stick mapping profile for gamepads. */
data class ControllerProfile(
    val id: String = "default",
    val name: String = "Default VR",
    val leftStick: StickRole = StickRole.SCROLL,
    val rightStick: StickRole = StickRole.POINTER,
    val buttons: Map<ControllerButton, VrInputAction> = defaultButtons(),
    val calibration: ControllerCalibration = ControllerCalibration(),
) {
    fun actionFor(button: ControllerButton): VrInputAction = buttons[button] ?: VrInputAction.NONE

    companion object {
        fun defaultButtons(): Map<ControllerButton, VrInputAction> = linkedMapOf(
            ControllerButton.A to VrInputAction.CLICK,
            ControllerButton.B to VrInputAction.BACK,
            ControllerButton.X to VrInputAction.TOGGLE_KEYBOARD,
            ControllerButton.Y to VrInputAction.HOME,
            ControllerButton.L1 to VrInputAction.SWITCH_WINDOW,
            ControllerButton.R1 to VrInputAction.NEXT_ENVIRONMENT,
            ControllerButton.L2 to VrInputAction.RESIZE_SMALLER,
            ControllerButton.R2 to VrInputAction.RESIZE_LARGER,
            ControllerButton.L3 to VrInputAction.RECENTER,
            ControllerButton.R3 to VrInputAction.VOICE_AI,
            ControllerButton.START to VrInputAction.HOME,
            ControllerButton.SELECT to VrInputAction.TOGGLE_AI,
            ControllerButton.MODE to VrInputAction.HOME,
            ControllerButton.DPAD_UP to VrInputAction.VOLUME_UP,
            ControllerButton.DPAD_DOWN to VrInputAction.VOLUME_DOWN,
            ControllerButton.DPAD_LEFT to VrInputAction.SNAP_TURN_LEFT,
            ControllerButton.DPAD_RIGHT to VrInputAction.SNAP_TURN_RIGHT,
        )

        fun gamingButtons(): Map<ControllerButton, VrInputAction> = defaultButtons().toMutableMap().apply {
            this[ControllerButton.SELECT] = VrInputAction.TAKE_SCREENSHOT
            this[ControllerButton.R1] = VrInputAction.TOGGLE_GAME_MODE
            this[ControllerButton.L1] = VrInputAction.MEDIA_PLAY_PAUSE
        }

        fun mediaButtons(): Map<ControllerButton, VrInputAction> = defaultButtons().toMutableMap().apply {
            this[ControllerButton.A] = VrInputAction.MEDIA_PLAY_PAUSE
            this[ControllerButton.L1] = VrInputAction.MEDIA_PREV
            this[ControllerButton.R1] = VrInputAction.MEDIA_NEXT
            this[ControllerButton.DPAD_UP] = VrInputAction.VOLUME_UP
            this[ControllerButton.DPAD_DOWN] = VrInputAction.VOLUME_DOWN
            this[ControllerButton.DPAD_LEFT] = VrInputAction.MEDIA_PREV
            this[ControllerButton.DPAD_RIGHT] = VrInputAction.MEDIA_NEXT
        }
    }
}

/** Per-frame analog output produced from live controller axes. */
data class ControllerFrameOutput(
    val pointerDx: Float = 0f,
    val pointerDy: Float = 0f,
    val scrollX: Float = 0f,
    val scrollY: Float = 0f,
    val turnDelta: Float = 0f,
    val moveWindowX: Float = 0f,
    val moveWindowY: Float = 0f,
) {
    val hasMotion: Boolean
        get() = pointerDx != 0f || pointerDy != 0f || scrollX != 0f || scrollY != 0f ||
            turnDelta != 0f || moveWindowX != 0f || moveWindowY != 0f
}

/**
 * Pure-Kotlin state machine converting raw gamepad axes & buttons into VR actions.
 * Handles analog trigger digital edge firing, D-pad hat buttons, and safe disconnect resets.
 */
class ControllerMapper(profile: ControllerProfile = ControllerProfile()) {
    @Volatile var profile: ControllerProfile = profile
    private val lock = Any()
    private val rawAxes = FloatArray(ControllerAxis.entries.size)
    private val pressedButtons = BooleanArray(ControllerButton.entries.size)
    private val stickScratch = FloatArray(2)
    private var lTriggerDown = false
    private var rTriggerDown = false
    private var hatLeftDown = false
    private var hatRightDown = false
    private var hatUpDown = false
    private var hatDownDown = false
    private var lTriggerAnalogSeen = false
    private var rTriggerAnalogSeen = false
    private var hatAnalogSeen = false

    fun setAxis(axis: ControllerAxis, value: Float) = synchronized(lock) {
        val v = if (value.isFinite()) value else 0f
        rawAxes[axis.ordinal] = v
        if (axis == ControllerAxis.LTRIGGER && abs(v) > 0.05f) lTriggerAnalogSeen = true
        if (axis == ControllerAxis.RTRIGGER && abs(v) > 0.05f) rTriggerAnalogSeen = true
        if ((axis == ControllerAxis.HAT_X || axis == ControllerAxis.HAT_Y) && abs(v) > 0.1f) hatAnalogSeen = true
    }

    fun getRawAxis(axis: ControllerAxis): Float = synchronized(lock) { rawAxes[axis.ordinal] }

    /** Updates analog triggers & D-pad hat axes and returns any newly fired edge events. */
    fun consumeAxisButtons(): List<Pair<VrInputAction, Boolean>> = synchronized(lock) {
        val out = ArrayList<Pair<VrInputAction, Boolean>>(4)
        val p = profile
        val cal = p.calibration.clamped()

        val lt = cal.applyTrigger(rawAxes[ControllerAxis.LTRIGGER.ordinal], isRight = false)
        val rt = cal.applyTrigger(rawAxes[ControllerAxis.RTRIGGER.ordinal], isRight = true)
        if (lt >= 0.60f && !lTriggerDown) {
            lTriggerDown = true
            val act = p.actionFor(ControllerButton.L2)
            if (act != VrInputAction.NONE) out += act to true
        } else if (lt <= 0.35f && lTriggerDown) {
            lTriggerDown = false
            val act = p.actionFor(ControllerButton.L2)
            if (act != VrInputAction.NONE) out += act to false
        }
        if (rt >= 0.60f && !rTriggerDown) {
            rTriggerDown = true
            val act = p.actionFor(ControllerButton.R2)
            if (act != VrInputAction.NONE) out += act to true
        } else if (rt <= 0.35f && rTriggerDown) {
            rTriggerDown = false
            val act = p.actionFor(ControllerButton.R2)
            if (act != VrInputAction.NONE) out += act to false
        }

        val hx = rawAxes[ControllerAxis.HAT_X.ordinal]
        val hy = rawAxes[ControllerAxis.HAT_Y.ordinal]
        fun hatEdge(active: Boolean, was: Boolean, btn: ControllerButton): Boolean {
            if (active != was) {
                val act = p.actionFor(btn)
                if (act != VrInputAction.NONE) out += act to active
            }
            return active
        }
        hatLeftDown = hatEdge(hx < -0.55f, hatLeftDown, ControllerButton.DPAD_LEFT)
        hatRightDown = hatEdge(hx > 0.55f, hatRightDown, ControllerButton.DPAD_RIGHT)
        hatUpDown = hatEdge(hy < -0.55f, hatUpDown, ControllerButton.DPAD_UP)
        hatDownDown = hatEdge(hy > 0.55f, hatDownDown, ControllerButton.DPAD_DOWN)
        out
    }

    /** Handles a discrete button press/release and returns the mapped [VrInputAction], or null if ignored/repeat. */
    fun onButton(button: ControllerButton, down: Boolean): VrInputAction? = synchronized(lock) {
        // Avoid double-firing controllers that emit both analog axes and digital key events for triggers/hat.
        if (button == ControllerButton.L2 && lTriggerAnalogSeen) return@synchronized null
        if (button == ControllerButton.R2 && rTriggerAnalogSeen) return@synchronized null
        if (hatAnalogSeen && (button == ControllerButton.DPAD_LEFT || button == ControllerButton.DPAD_RIGHT ||
                button == ControllerButton.DPAD_UP || button == ControllerButton.DPAD_DOWN)
        ) return@synchronized null
        val idx = button.ordinal
        if (pressedButtons[idx] == down) return@synchronized null
        pressedButtons[idx] = down
        val act = profile.actionFor(button)
        if (act == VrInputAction.NONE) null else act
    }

    /** Returns raw calibrated horizontal value (-1..1) of any stick currently assigned to [StickRole.TURN]. */
    fun rawTurnStickX(): Float = synchronized(lock) {
        val p = profile
        val cal = p.calibration.clamped()
        var best = 0f
        if (p.leftStick == StickRole.TURN) {
            cal.applyStick(rawAxes[0], rawAxes[1], isRight = false, stickScratch)
            best = stickScratch[0]
        }
        if (p.rightStick == StickRole.TURN) {
            cal.applyStick(rawAxes[2], rawAxes[3], isRight = true, stickScratch)
            if (abs(stickScratch[0]) > abs(best)) best = stickScratch[0]
        }
        best
    }

    /** Produces calibrated continuous motion deltas for this VR frame. */
    fun sampleFrame(dtSec: Float): ControllerFrameOutput = synchronized(lock) {
        val dt = dtSec.coerceIn(0.001f, 0.05f)
        val p = profile
        val cal = p.calibration.clamped()
        var px = 0f; var py = 0f
        var sx = 0f; var sy = 0f
        var turn = 0f
        var mx = 0f; var my = 0f

        fun route(role: StickRole, x: Float, y: Float) {
            if (abs(x) < 0.001f && abs(y) < 0.001f) return
            when (role) {
                StickRole.POINTER -> { px += x * dt; py -= y * dt }
                StickRole.SCROLL -> { sx += x * dt; sy -= y * dt }
                StickRole.TURN -> { turn -= x * dt }
                StickRole.MOVE_WINDOW -> { mx -= x * dt; my -= y * dt }
                StickRole.NONE -> Unit
            }
        }

        cal.applyStick(rawAxes[ControllerAxis.LEFT_X.ordinal], rawAxes[ControllerAxis.LEFT_Y.ordinal], isRight = false, stickScratch)
        route(p.leftStick, stickScratch[0], stickScratch[1])

        cal.applyStick(rawAxes[ControllerAxis.RIGHT_X.ordinal], rawAxes[ControllerAxis.RIGHT_Y.ordinal], isRight = true, stickScratch)
        route(p.rightStick, stickScratch[0], stickScratch[1])

        ControllerFrameOutput(px, py, sx, sy, turn, mx, my)
    }

    /** Immediately clears all held buttons and analog axes (called on disconnect or pause). */
    fun reset() = synchronized(lock) {
        rawAxes.fill(0f)
        pressedButtons.fill(false)
        lTriggerDown = false
        rTriggerDown = false
        hatLeftDown = false
        hatRightDown = false
        hatUpDown = false
        hatDownDown = false
        lTriggerAnalogSeen = false
        rTriggerAnalogSeen = false
        hatAnalogSeen = false
    }

    fun isAnyButtonHeld(): Boolean = synchronized(lock) { pressedButtons.any { it } || lTriggerDown || rTriggerDown }

    /** Snapshot of calibrated values for the Axis Calibration / Diagnostics UI. */
    fun calibratedPreview(): String = synchronized(lock) {
        val cal = profile.calibration.clamped()
        val l = FloatArray(2); val r = FloatArray(2)
        cal.applyStick(rawAxes[0], rawAxes[1], isRight = false, l)
        cal.applyStick(rawAxes[2], rawAxes[3], isRight = true, r)
        val lt = cal.applyTrigger(rawAxes[4], isRight = false)
        val rt = cal.applyTrigger(rawAxes[5], isRight = true)
        "L(%.2f,%.2f) R(%.2f,%.2f) LT=%.2f RT=%.2f".format(l[0], l[1], r[0], r[1], lt, rt)
    }
}
