package com.loomis.stream

import android.content.Context
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** The app's own preferences; system settings are never touched. */
class Prefs(context: Context) {
    private val store = context.applicationContext.getSharedPreferences("loomis", Context.MODE_PRIVATE)

    var stereo by bool("stereo", true)
    var dwell by bool("dwell", false)
    var hands by bool("hands", false)
    /** Scan the room on entry so windows stay fixed in the room. */
    var room by bool("room", true)
    /** On: the pointer follows the hand. Off: the gazed point is selected and the hand only clicks. */
    var handPointer by bool("handPointer", true)
    /**
     * 3 real world camera, 4+ photo environments (Environment.PHOTO_FILES), then the 360-degree videos
     * (Environment.VIDEO_FILES). Older saved values that no longer exist (the removed generated landscapes and
     * videos) read back as [Environment.DEFAULT].
     */
    var environment: Int
        get() = store.getInt("environment", Environment.DEFAULT).let { if (Environment.isValid(it)) it else Environment.DEFAULT }
        set(value) = store.edit().putInt("environment", if (Environment.isValid(value)) value else Environment.DEFAULT).apply()
    /** Small menu that opens when the palm faces the user. */
    var wristMenu by bool("wristMenu", true)
    /** When on, a flat (undistorted) demo video is recorded during the VR session. */
    var demo by bool("demo", false)
    /** Short generated click when a key of the floating keyboard is pressed. */
    var keySound by bool("keySound", true)
    var ipdMm by int("ipd", 63, 50..78)
    /** Screen-to-lens distance; smaller value = wider view. */
    var lensMm by int("lens", 42, 30..65)
    var distortion by int("distortion", 100, 0..180)
    /** Stereo render scale percent (80..160; default 140). */
    var renderScale by int("renderScale", 140, 80..160)
    /** Chromatic aberration compensation (-20..20; 0 disables extra texture taps). */
    var chroma by int("chroma", 0, -20..20)
    /** Show live FPS / frame time / battery / thermal / PC bitrate HUD overlay in VR. */
    var perfHud by bool("perfHud", false)
    /** Show alignment calibration grid inside the headset for dialing IPD/distortion. */
    var lensGrid by bool("lensGrid", false)
    /** Environment brightness multiplier percent (25..140). */
    var envBrightness by int("envBrightness", 100, 25..140)
    /** Panorama yaw rotation offset in degrees (-180..180). */
    var envYawOffset by int("envYawOffset", 0, -180..180)
    /** User-picked custom 360° photo or video URI (via SAF document picker; no storage permission). */
    var customEnvUri by string("customEnvUri", "")
    var customEnvName by string("customEnvName", "Custom 360°")
    var customEnvIsVideo by bool("customEnvIsVideo", false)

    /** PC screen sharing: "host" or "host:port" of the PC on the same network; empty until set on the start screen. */
    var pcAddress by string("pcAddress", "")
    /** Open the PC screen window automatically when VR starts. */
    var pcAuto by bool("pcAuto", false)
    /** Interactive PC control (mouse, scroll, keyboard back to PC over VSC2). */
    var pcInteractive by bool("pcInteractive", true)
    /** Preferred PC monitor index (0 = primary). */
    var pcMonitor by int("pcMonitor", 0, 0..7)
    /** Preferred PC stream quality preset index (0=low, 1=bal, 2=high, 3=ultra). */
    var pcQuality by int("pcQuality", 1, 0..3)

    /** Advanced hand & gesture parameters. */
    var pinchClosePct by int("pinchClosePct", 34, 20..48)
    var pinchOpenPct by int("pinchOpenPct", 48, 28..68)
    var tapFireMm by int("tapFireMm", 32, 15..65)
    var dwellMs by int("dwellMs", 1100, 500..2500)
    var handSensitivityPct by int("handSensitivityPct", 100, 60..180)
    var inertiaScroll by bool("inertiaScroll", true)
    var twoHandResize by bool("twoHandResize", true)
    var airDrag by bool("airDrag", false)

    /** Workspace & floating keyboard customization. */
    var defaultCurvePct by int("defaultCurvePct", 0, 0..100)
    var defaultOpacityPct by int("defaultOpacityPct", 100, 35..100)
    var defaultDpi by int("defaultDpi", AppWindowProfile.DEFAULT_DPI, AppWindowProfile.MIN_DPI..AppWindowProfile.MAX_DPI)
    var appProfilesRaw by string("appProfilesRaw", "")
    var workspacePresetsRaw by string("workspacePresetsRaw", "")
    var kbTheme by int("kbTheme", 0, 0..KeyboardTheme.entries.lastIndex)
    var kbLayout by int("kbLayout", 0, 0..KeyboardLayoutMode.entries.lastIndex)
    var kbScalePct by int("kbScalePct", 90, 70..125)
    var kbSnippetsRaw by string("kbSnippetsRaw", "")

    /** Spatial room visualizer mode: 0=Auto, 1=Off, 2=Planes, 3=Wireframe. */
    var roomVisualizer by int("roomVisualizer", 0, 0..RoomVisualizerMode.entries.lastIndex)

    /** Vision Pro–style real-world spatial controls (hardware-honest defaults; Depth is opt-in to protect live camera). */
    var envImmersionPct by int("envImmersionPct", 100, 0..100)
    var roomDimPct by int("roomDimPct", 0, 0..85)
    var realWorldOcclusion by bool("realWorldOcclusion", false)
    var realWorldLightMatch by bool("realWorldLightMatch", true)
    var safetyBreakthrough by bool("safetyBreakthrough", true)
    var surfaceSnapPreview by bool("surfaceSnapPreview", true)

    fun realWorldConfig(): com.loomis.stream.spatial.RealWorldConfig =
        com.loomis.stream.spatial.RealWorldConfig(
            immersionPct = envImmersionPct,
            roomDimPct = roomDimPct,
            depthOcclusion = realWorldOcclusion,
            lightMatching = realWorldLightMatch,
            safetyBreakthrough = safetyBreakthrough,
            surfaceSnapPreview = surfaceSnapPreview,
        ).clamped()

    /** Hybrid AI preferences. Cloud API keys are NOT stored here; they live encrypted in AiKeyVault. */
    var aiMode by int("aiMode", 0, 0..2) // 0=Auto, 1=Offline, 2=Cloud
    var aiPrivateMode by bool("aiPrivateMode", false)
    var aiCloudProvider by int("aiCloudProvider", 1, 0..1) // 0=OpenAI, 1=Gemini
    var aiOpenAiModel by string("aiOpenAiModel", "gpt-4o-mini")
    var aiGeminiModel by string("aiGeminiModel", "gemini-2.5-flash")
    var aiLocalModelPath by string("aiLocalModelPath", "")
    var aiLocalModelName by string("aiLocalModelName", "")
    var aiCloudVisionConsent by bool("aiCloudVisionConsent", false)
    var aiCloudVoiceConsent by bool("aiCloudVoiceConsent", false)
    var aiVoiceTts by bool("aiVoiceTts", true)
    var aiVoiceAutoOffline by bool("aiVoiceAutoOffline", true)
    var aiCustomGestures by bool("aiCustomGestures", false)
    var aiAutoUnload by bool("aiAutoUnload", true)
    var aiUseGpuOffload by bool("aiUseGpuOffload", true)
    var aiTargetThreads by int("aiTargetThreads", 4, 1..6)
    var aiCtxSize by int("aiCtxSize", 2048, 512..4096)

    /** Advanced interaction upgrade: themes, pointers, comfort, hand tracking, controllers & profiles. */
    var activeProfileId by string("activeProfileId", "productivity")
    var interactionProfilesJson by string("interactionProfilesJson", "")
    var uiThemePreset by int("uiThemePreset", 0, 0..5)
    var windowBorderStyle by int("windowBorderStyle", 1, 0..3)
    var panelTransparencyPct by int("panelTransparencyPct", 84, 45..100)
    var windowSizePreset by int("windowSizePreset", 1, 0..3)
    var reticleShape by int("reticleShape", 0, 0..4)
    var laserEnabled by bool("laserEnabled", false)
    var laserColorPreset by int("laserColorPreset", 0, 0..5)
    var pointerThicknessPct by int("pointerThicknessPct", 100, 50..220)
    var pointerSensitivityPct by int("pointerSensitivityPct", 100, 50..220)
    var turnMode by int("turnMode", 0, 0..1)
    var snapTurnDeg by int("snapTurnDeg", 30, 15..90)
    var smoothTurnDegPerSec by int("smoothTurnDegPerSec", 75, 25..180)
    var vignettePct by int("vignettePct", 35, 0..100)
    var defaultDistanceCm by int("defaultDistanceCm", 200, 110..450)
    var windowAnchorMode by int("windowAnchorMode", 0, 0..2)
    var motionSensitivityPct by int("motionSensitivityPct", 100, 40..180)
    var handLowLightBoost by bool("handLowLightBoost", false)
    var handPinchBiasPct by int("handPinchBiasPct", 100, 75..135)
    var handMinConfPct by int("handMinConfPct", 40, 20..85)
    var handSmoothCutoffPct by int("handSmoothCutoffPct", 160, 30..800)
    var handSmoothBetaPct by int("handSmoothBetaPct", 35, 2..250)
    var handRecoveryFrames by int("handRecoveryFrames", 10, 4..24)
    var gestureHoldMs by int("gestureHoldMs", 520, 220..1200)
    var gestureCooldownMs by int("gestureCooldownMs", 1500, 400..3000)
    var gestureSensitivityPct by int("gestureSensitivityPct", 100, 60..180)
    var controllerLeftDeadzonePct by int("controllerLeftDeadzonePct", 14, 2..45)
    var controllerRightDeadzonePct by int("controllerRightDeadzonePct", 14, 2..45)
    var controllerSensitivityPct by int("controllerSensitivityPct", 100, 40..250)
    var controllerInvertLeftY by bool("controllerInvertLeftY", false)
    var controllerInvertRightY by bool("controllerInvertRightY", false)
    var controllerHaptics by bool("controllerHaptics", true)
    var controllerLeftStickRole by int("controllerLeftStickRole", 2, 0..4)
    var controllerRightStickRole by int("controllerRightStickRole", 1, 0..4)
    var gameModeEnabled by bool("gameModeEnabled", false)

    fun handTrackingConfig(): com.loomis.stream.input.HandTrackingConfig =
        com.loomis.stream.input.HandTrackingConfig(
            sensitivity = handSensitivityPct / 100f,
            minDetectionConfidence = handMinConfPct / 100f,
            minPresenceConfidence = (handMinConfPct - 5).coerceAtLeast(20) / 100f,
            minTrackingConfidence = (handMinConfPct - 5).coerceAtLeast(20) / 100f,
            gestureMinConfidence = (handMinConfPct - 10).coerceIn(20, 80) / 100f,
            oneEuroMinCutoff = handSmoothCutoffPct / 100f,
            oneEuroBeta = handSmoothBetaPct / 100f,
            lowLightBoost = handLowLightBoost,
            pinchScaleBias = handPinchBiasPct / 100f,
            recoveryHoldFrames = handRecoveryFrames,
        ).clamped()

    fun controllerCalibration(): com.loomis.stream.input.ControllerCalibration =
        com.loomis.stream.input.ControllerCalibration(
            leftDeadzone = controllerLeftDeadzonePct / 100f,
            rightDeadzone = controllerRightDeadzonePct / 100f,
            stickSensitivity = controllerSensitivityPct / 100f,
            invertLeftY = controllerInvertLeftY,
            invertRightY = controllerInvertRightY,
            hapticsEnabled = controllerHaptics,
        ).clamped()

    fun gestureParams(): GestureParams = GestureParams(
        pinchClose = pinchClosePct / 100f,
        pinchOpen = pinchOpenPct / 100f,
        tapFire = tapFireMm / 1000f,
        tapRelease = (tapFireMm + 23).coerceAtMost(95) / 1000f,
        tapArm = (tapFireMm + 46).coerceAtMost(140) / 1000f,
        dwellSeconds = dwellMs / 1000f,
        handSensitivity = handSensitivityPct / 100f,
        inertiaEnabled = inertiaScroll,
        twoHandEnabled = twoHandResize,
        airDragEnabled = airDrag,
    ).clamped()

    fun resetGestures() {
        pinchClosePct = 34
        pinchOpenPct = 48
        tapFireMm = 32
        dwellMs = 1100
        handSensitivityPct = 100
        inertiaScroll = true
        twoHandResize = true
        airDrag = false
    }

    fun resetOptics() {
        ipdMm = 63
        lensMm = 42
        distortion = 100
        renderScale = 140
        chroma = 0
    }

    private fun string(key: String, default: String) = object : ReadWriteProperty<Prefs, String> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>) = store.getString(key, default) ?: default
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: String) =
            store.edit().putString(key, value).apply()
    }

    private fun bool(key: String, default: Boolean) = object : ReadWriteProperty<Prefs, Boolean> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>) = store.getBoolean(key, default)
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Boolean) =
            store.edit().putBoolean(key, value).apply()
    }

    private fun int(key: String, default: Int, range: IntRange) = object : ReadWriteProperty<Prefs, Int> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>) = store.getInt(key, default).coerceIn(range)
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Int) =
            store.edit().putInt(key, value.coerceIn(range)).apply()
    }
}
