package com.loomis.stream.input

import android.content.Context
import android.hardware.BatteryState
import android.hardware.input.InputManager
import android.os.CombinedVibration
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent

/** Public snapshot of a connected game controller. Battery fields stay null/"Not reported" if Android cannot read them. */
data class ControllerInfo(
    val id: Int,
    val name: String,
    val kind: ControllerKind,
    val vendorId: Int,
    val productId: Int,
    val batteryPercent: Int?,
    val batteryStatus: String,
    val hasVibrator: Boolean,
) {
    fun summary(): String {
        val bat = batteryPercent?.let { "$it% ($batteryStatus)" } ?: "Battery: $batteryStatus"
        val vib = if (hasVibrator) "Haptics OK" else "No haptics"
        return "$name (${kind.label}) · $bat · $vib"
    }
}

/**
 * Manages hot-plug detection, multi-controller enumeration, battery reporting (only when exposed by Android),
 * controller vibration via VibratorManager, and safe disconnect resets.
 */
class GamepadManager(
    context: Context,
    val mapper: ControllerMapper = ControllerMapper(),
    private val onDevicesChanged: (List<ControllerInfo>) -> Unit = {},
) : InputManager.InputDeviceListener {
    private val appContext = context.applicationContext
    private val inputManager = appContext.getSystemService(InputManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var registered = false

    @Volatile var devices: List<ControllerInfo> = emptyList()
        private set
    @Volatile var activeDeviceId: Int = -1
        private set
    @Volatile private var lastEventTimeMs = 0L

    fun start() {
        if (registered) return
        registered = true
        inputManager?.registerInputDeviceListener(this, handler)
        refreshDevices()
    }

    fun stop() {
        if (!registered) return
        registered = false
        inputManager?.unregisterInputDeviceListener(this)
        mapper.reset()
    }

    fun refreshDevices(): List<ControllerInfo> {
        val im = inputManager ?: return emptyList()
        val found = ArrayList<ControllerInfo>()
        for (id in im.inputDeviceIds) {
            val d = im.getInputDevice(id) ?: continue
            if (!isGamepad(d)) continue
            found += readInfo(d)
        }
        devices = found
        if (activeDeviceId !in found.map { it.id }) {
            activeDeviceId = found.firstOrNull()?.id ?: -1
        }
        onDevicesChanged(found)
        return found
    }

    fun isGamepadEvent(event: KeyEvent): Boolean {
        val src = event.source
        return (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (src and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD
    }

    fun isGamepadMotion(event: MotionEvent): Boolean {
        val src = event.source
        return (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
    }

    fun handleMotionEvent(event: MotionEvent): List<Pair<VrInputAction, Boolean>> {
        if (event.actionMasked != MotionEvent.ACTION_MOVE || !isGamepadMotion(event)) return emptyList()
        activeDeviceId = event.deviceId
        lastEventTimeMs = event.eventTime
        mapper.setAxis(ControllerAxis.LEFT_X, event.getAxisValue(MotionEvent.AXIS_X))
        mapper.setAxis(ControllerAxis.LEFT_Y, event.getAxisValue(MotionEvent.AXIS_Y))
        mapper.setAxis(ControllerAxis.RIGHT_X, event.getAxisValue(MotionEvent.AXIS_Z))
        mapper.setAxis(ControllerAxis.RIGHT_Y, event.getAxisValue(MotionEvent.AXIS_RZ))
        val lt = maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE))
        val rt = maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS))
        mapper.setAxis(ControllerAxis.LTRIGGER, lt)
        mapper.setAxis(ControllerAxis.RTRIGGER, rt)
        mapper.setAxis(ControllerAxis.HAT_X, event.getAxisValue(MotionEvent.AXIS_HAT_X))
        mapper.setAxis(ControllerAxis.HAT_Y, event.getAxisValue(MotionEvent.AXIS_HAT_Y))
        return mapper.consumeAxisButtons()
    }

    /** Result of dispatching a key event: [consumed] is true for any gamepad button (even mapped to NONE/repeat). */
    data class KeyResult(val consumed: Boolean, val action: VrInputAction? = null, val down: Boolean = false)

    fun handleKeyEventDetailed(event: KeyEvent): KeyResult {
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return KeyResult(false)
        val button = mapKeyCode(event.keyCode) ?: return KeyResult(false)
        if (!isGamepadEvent(event)) return KeyResult(false)
        activeDeviceId = event.deviceId
        lastEventTimeMs = event.eventTime
        val down = event.action == KeyEvent.ACTION_DOWN
        if (down && event.repeatCount > 0) return KeyResult(true)
        val act = mapper.onButton(button, down)
        return KeyResult(true, act, down)
    }

    fun handleKeyEvent(event: KeyEvent): Pair<VrInputAction, Boolean>? {
        val r = handleKeyEventDetailed(event)
        return r.action?.let { it to r.down }
    }

    /** Triggers a short haptic pulse on the active controller if it exposes a vibrator through Android. */
    fun vibrate(durationMs: Long = 22L, amplitude: Int = 120): Boolean {
        if (!mapper.profile.calibration.hapticsEnabled) return false
        val id = activeDeviceId
        if (id < 0) return false
        return runCatching {
            val device = inputManager?.getInputDevice(id) ?: return false
            val vm = device.vibratorManager
            if (vm.vibratorIds.isEmpty()) return false
            val effect = VibrationEffect.createOneShot(durationMs.coerceIn(8L, 120L), amplitude.coerceIn(1, 255))
            vm.vibrate(CombinedVibration.createParallel(effect))
            true
        }.onFailure {
            Log.w("Loomis", "controller haptic failed", it)
        }.getOrDefault(false)
    }

    /** Returns live status line for settings/diagnostics cards. */
    fun statusSummary(): String {
        val list = devices
        if (list.isEmpty()) return "No game controller connected"
        return list.joinToString("\n") { it.summary() }
    }

    override fun onInputDeviceAdded(deviceId: Int) {
        refreshDevices()
    }

    override fun onInputDeviceRemoved(deviceId: Int) {
        if (deviceId == activeDeviceId) {
            // Safely release any stuck stick/button input immediately.
            mapper.reset()
            activeDeviceId = -1
        }
        refreshDevices()
    }

    override fun onInputDeviceChanged(deviceId: Int) {
        refreshDevices()
    }

    private fun isGamepad(d: InputDevice): Boolean {
        if (d.isVirtual) return false
        val src = d.sources
        val hasPad = (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
        val hasStick = (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
        return hasPad || hasStick
    }

    private fun readInfo(d: InputDevice): ControllerInfo {
        val bs = runCatching { d.batteryState }.getOrNull()
        val pct: Int?
        val status: String
        if (bs != null && bs.isPresent && bs.capacity.isFinite() && bs.capacity >= 0f) {
            pct = (bs.capacity * 100f).toInt().coerceIn(0, 100)
            status = when (bs.status) {
                BatteryState.STATUS_CHARGING -> "Charging"
                BatteryState.STATUS_DISCHARGING -> "Discharging"
                BatteryState.STATUS_FULL -> "Full"
                BatteryState.STATUS_NOT_CHARGING -> "Idle"
                else -> "Unknown"
            }
        } else {
            pct = null
            status = "Not reported"
        }
        val hasVib = runCatching { d.vibratorManager.vibratorIds.isNotEmpty() }.getOrDefault(false)
        return ControllerInfo(
            id = d.id,
            name = d.name.ifBlank { "Controller ${d.id}" },
            kind = ControllerKind.detect(d.vendorId, d.name),
            vendorId = d.vendorId,
            productId = d.productId,
            batteryPercent = pct,
            batteryStatus = status,
            hasVibrator = hasVib,
        )
    }

    companion object {
        fun mapKeyCode(keyCode: Int): ControllerButton? = when (keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> ControllerButton.A
            KeyEvent.KEYCODE_BUTTON_B -> ControllerButton.B
            KeyEvent.KEYCODE_BUTTON_X -> ControllerButton.X
            KeyEvent.KEYCODE_BUTTON_Y -> ControllerButton.Y
            KeyEvent.KEYCODE_BUTTON_L1 -> ControllerButton.L1
            KeyEvent.KEYCODE_BUTTON_R1 -> ControllerButton.R1
            KeyEvent.KEYCODE_BUTTON_L2 -> ControllerButton.L2
            KeyEvent.KEYCODE_BUTTON_R2 -> ControllerButton.R2
            KeyEvent.KEYCODE_BUTTON_THUMBL -> ControllerButton.L3
            KeyEvent.KEYCODE_BUTTON_THUMBR -> ControllerButton.R3
            KeyEvent.KEYCODE_BUTTON_START -> ControllerButton.START
            KeyEvent.KEYCODE_BUTTON_SELECT -> ControllerButton.SELECT
            KeyEvent.KEYCODE_BUTTON_MODE -> ControllerButton.MODE
            KeyEvent.KEYCODE_DPAD_UP -> ControllerButton.DPAD_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> ControllerButton.DPAD_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> ControllerButton.DPAD_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> ControllerButton.DPAD_RIGHT
            else -> null
        }
    }
}
