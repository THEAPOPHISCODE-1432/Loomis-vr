package com.loomis.stream.config

import com.loomis.stream.input.ControllerButton
import com.loomis.stream.input.ControllerCalibration
import com.loomis.stream.input.ControllerProfile
import com.loomis.stream.input.CustomGestureTemplate
import com.loomis.stream.input.GestureRegistry
import com.loomis.stream.input.GestureType
import com.loomis.stream.input.HandTrackingConfig
import com.loomis.stream.input.StickRole
import com.loomis.stream.input.VrInputAction

enum class UiThemePreset(
    val label: String,
    val r: Float,
    val g: Float,
    val b: Float,
) {
    FROST_BLUE("Frost Blue", 0.36f, 0.72f, 1.00f),
    MIDNIGHT_EMERALD("Emerald", 0.22f, 0.86f, 0.62f),
    SOLAR_AMBER("Solar Amber", 1.00f, 0.72f, 0.26f),
    CRIMSON("Crimson", 0.96f, 0.36f, 0.42f),
    SLATE_MONO("Slate Mono", 0.82f, 0.86f, 0.92f),
    OLED_DARK("OLED Dark", 0.50f, 0.62f, 0.82f),
}

enum class BorderStyle(val label: String, val widthM: Float) {
    NONE("None", 0f),
    SUBTLE("Subtle", 0.003f),
    ACCENT("Accent", 0.006f),
    GLOW("Glow", 0.011f),
}

enum class WindowSizePreset(val label: String, val scale: Float) {
    COMPACT("Compact", 0.78f),
    STANDARD("Standard", 1.00f),
    LARGE("Large", 1.28f),
    CINEMA("Cinema", 1.60f),
}

enum class ReticleShape(val label: String) {
    DOT("Dot"),
    RING("Ring"),
    CROSSHAIR("Crosshair"),
    PLUS("Plus"),
    MINIMAL("Minimal"),
}

enum class TurnMode(val label: String) {
    SNAP("Snap turn"),
    SMOOTH("Smooth turn"),
}

enum class WindowAnchorMode(val label: String) {
    WORLD_LOCKED("World locked"),
    FOLLOW_HEAD("Follow head"),
    HEAD_RELATIVE("Head HUD"),
}

enum class ProfileKind(val label: String) {
    GAMING("Gaming"),
    PRODUCTIVITY("Productivity"),
    MOVIES("Movies"),
    READING("Reading"),
    ACCESSIBILITY("Accessibility"),
    CUSTOM("Custom"),
}

data class UiTheme(
    val preset: UiThemePreset = UiThemePreset.FROST_BLUE,
    val panelTransparency: Float = 0.82f,
    val borderStyle: BorderStyle = BorderStyle.SUBTLE,
    val windowSizePreset: WindowSizePreset = WindowSizePreset.STANDARD,
)

data class PointerStyle(
    val reticle: ReticleShape = ReticleShape.DOT,
    val laserEnabled: Boolean = false,
    val colorPreset: UiThemePreset = UiThemePreset.FROST_BLUE,
    val thickness: Float = 1.0f,
    val sensitivity: Float = 1.0f,
)

data class ComfortSettings(
    val turnMode: TurnMode = TurnMode.SNAP,
    val snapAngleDeg: Int = 30,
    val smoothTurnDegPerSec: Int = 75,
    val vignetteStrength: Float = 0.35f,
    val defaultDistanceM: Float = 2.0f,
    val anchorMode: WindowAnchorMode = WindowAnchorMode.WORLD_LOCKED,
    val motionSensitivity: Float = 1.0f,
    val lensMm: Int = 42,
) {
    fun clamped(): ComfortSettings = copy(
        snapAngleDeg = snapAngleDeg.coerceIn(15, 90),
        smoothTurnDegPerSec = smoothTurnDegPerSec.coerceIn(25, 180),
        vignetteStrength = vignetteStrength.coerceIn(0f, 1f),
        defaultDistanceM = defaultDistanceM.coerceIn(1.1f, 4.5f),
        motionSensitivity = motionSensitivity.coerceIn(0.4f, 1.8f),
        lensMm = lensMm.coerceIn(30, 65),
    )
}

/** Complete interaction profile bundling gestures, controllers, theme, pointer, comfort & workspace defaults. */
data class InteractionProfile(
    val id: String,
    val name: String,
    val kind: ProfileKind,
    val theme: UiTheme = UiTheme(),
    val pointer: PointerStyle = PointerStyle(),
    val comfort: ComfortSettings = ComfortSettings(),
    val handConfig: HandTrackingConfig = HandTrackingConfig(),
    val gestureBindings: Map<GestureType, VrInputAction> = GestureRegistry.defaultBindings(),
    val gestureTemplates: List<CustomGestureTemplate> = emptyList(),
    val controllerProfile: ControllerProfile = ControllerProfile(),
    val keyboardTheme: Int = 0,
    val keyboardLayout: Int = 0,
    val keyboardScalePct: Int = 90,
    val defaultCurvePct: Int = 0,
    val defaultOpacityPct: Int = 100,
    val defaultDpi: Int = 270,
)

data class ProfileBundle(
    val schemaVersion: Int,
    val activeId: String,
    val profiles: List<InteractionProfile>,
    val migratedFrom: Int? = null,
)

/**
 * Pure-Kotlin profile catalog + strict versioned JSON export/import with v1 -> v2 schema migration.
 * Zero Android dependencies so every edge case is unit-tested on the JVM.
 */
object ProfileStore {
    const val SCHEMA_VERSION = 2

    fun builtIns(): List<InteractionProfile> = listOf(
        InteractionProfile(
            id = "gaming",
            name = "Gaming",
            kind = ProfileKind.GAMING,
            theme = UiTheme(UiThemePreset.CRIMSON, 0.88f, BorderStyle.ACCENT, WindowSizePreset.LARGE),
            pointer = PointerStyle(ReticleShape.CROSSHAIR, laserEnabled = true, colorPreset = UiThemePreset.CRIMSON, thickness = 1.15f, sensitivity = 1.2f),
            comfort = ComfortSettings(TurnMode.SNAP, snapAngleDeg = 45, vignetteStrength = 0.55f, defaultDistanceM = 1.8f, anchorMode = WindowAnchorMode.WORLD_LOCKED, lensMm = 38),
            controllerProfile = ControllerProfile("gaming", "Gaming", StickRole.TURN, StickRole.POINTER, ControllerProfile.gamingButtons(), ControllerCalibration(leftDeadzone = 0.10f, rightDeadzone = 0.10f, stickSensitivity = 1.25f)),
            defaultCurvePct = 35,
            defaultDpi = 240,
        ),
        InteractionProfile(
            id = "productivity",
            name = "Productivity",
            kind = ProfileKind.PRODUCTIVITY,
            theme = UiTheme(UiThemePreset.FROST_BLUE, 0.84f, BorderStyle.SUBTLE, WindowSizePreset.STANDARD),
            pointer = PointerStyle(ReticleShape.DOT, laserEnabled = false, colorPreset = UiThemePreset.FROST_BLUE, thickness = 1.0f, sensitivity = 1.0f),
            comfort = ComfortSettings(TurnMode.SNAP, snapAngleDeg = 30, vignetteStrength = 0.25f, defaultDistanceM = 1.9f, anchorMode = WindowAnchorMode.WORLD_LOCKED),
            defaultCurvePct = 20,
            defaultDpi = 270,
        ),
        InteractionProfile(
            id = "movies",
            name = "Movies",
            kind = ProfileKind.MOVIES,
            theme = UiTheme(UiThemePreset.OLED_DARK, 0.72f, BorderStyle.NONE, WindowSizePreset.CINEMA),
            pointer = PointerStyle(ReticleShape.MINIMAL, laserEnabled = false, colorPreset = UiThemePreset.SLATE_MONO, thickness = 0.85f, sensitivity = 0.9f),
            comfort = ComfortSettings(TurnMode.SMOOTH, smoothTurnDegPerSec = 50, vignetteStrength = 0.15f, defaultDistanceM = 2.6f, anchorMode = WindowAnchorMode.WORLD_LOCKED, lensMm = 40),
            controllerProfile = ControllerProfile("movies", "Movies", StickRole.SCROLL, StickRole.POINTER, ControllerProfile.mediaButtons()),
            defaultCurvePct = 45,
            defaultOpacityPct = 100,
        ),
        InteractionProfile(
            id = "reading",
            name = "Reading",
            kind = ProfileKind.READING,
            theme = UiTheme(UiThemePreset.SOLAR_AMBER, 0.90f, BorderStyle.SUBTLE, WindowSizePreset.STANDARD),
            pointer = PointerStyle(ReticleShape.RING, laserEnabled = false, colorPreset = UiThemePreset.SOLAR_AMBER, thickness = 0.9f, sensitivity = 0.9f),
            comfort = ComfortSettings(TurnMode.SNAP, snapAngleDeg = 30, vignetteStrength = 0.30f, defaultDistanceM = 1.5f, anchorMode = WindowAnchorMode.FOLLOW_HEAD),
            defaultCurvePct = 10,
            defaultDpi = 300,
            keyboardScalePct = 95,
        ),
        InteractionProfile(
            id = "accessibility",
            name = "Accessibility",
            kind = ProfileKind.ACCESSIBILITY,
            theme = UiTheme(UiThemePreset.MIDNIGHT_EMERALD, 0.94f, BorderStyle.GLOW, WindowSizePreset.LARGE),
            pointer = PointerStyle(ReticleShape.PLUS, laserEnabled = true, colorPreset = UiThemePreset.MIDNIGHT_EMERALD, thickness = 1.45f, sensitivity = 0.8f),
            comfort = ComfortSettings(TurnMode.SNAP, snapAngleDeg = 15, vignetteStrength = 0.75f, defaultDistanceM = 1.7f, anchorMode = WindowAnchorMode.FOLLOW_HEAD, motionSensitivity = 0.65f, lensMm = 46),
            handConfig = HandTrackingConfig(sensitivity = 0.85f, oneEuroMinCutoff = 1.0f, oneEuroBeta = 0.2f, lowLightBoost = true, recoveryHoldFrames = 14),
            controllerProfile = ControllerProfile("accessibility", "Accessibility", StickRole.POINTER, StickRole.SCROLL, ControllerProfile.defaultButtons(), ControllerCalibration(leftDeadzone = 0.22f, rightDeadzone = 0.22f, stickSensitivity = 0.75f, hapticsEnabled = true)),
            keyboardScalePct = 115,
            defaultDpi = 320,
        ),
    )

    fun recommendForContext(openWindowCount: Int, pcActive: Boolean, controllerConnected: Boolean, avgLuma: Float): Pair<ProfileKind, String> = when {
        controllerConnected && openWindowCount <= 1 -> ProfileKind.GAMING to "Game controller detected — Gaming profile adds snap-turn & crosshair."
        pcActive || openWindowCount >= 2 -> ProfileKind.PRODUCTIVITY to "Multi-window/PC session — Productivity profile sharpens borders & DPI."
        avgLuma < 50f -> ProfileKind.MOVIES to "Low ambient light — Movies profile reduces brightness & enlarges screen."
        else -> ProfileKind.READING to "Single calm window — Reading profile keeps text crisp & gentle."
    }

    fun exportJson(profiles: List<InteractionProfile>, activeId: String): String {
        val sb = StringBuilder(2048)
        sb.append("{\n")
        sb.append("  \"schemaVersion\": ").append(SCHEMA_VERSION).append(",\n")
        sb.append("  \"activeId\": ").append(q(activeId)).append(",\n")
        sb.append("  \"profiles\": [\n")
        profiles.forEachIndexed { idx, p ->
            sb.append("    {\n")
            sb.append("      \"id\": ").append(q(p.id)).append(",\n")
            sb.append("      \"name\": ").append(q(p.name)).append(",\n")
            sb.append("      \"kind\": ").append(q(p.kind.name)).append(",\n")
            sb.append("      \"theme\": {\"preset\":").append(q(p.theme.preset.name))
                .append(",\"transparency\":").append(f(p.theme.panelTransparency))
                .append(",\"borderStyle\":").append(q(p.theme.borderStyle.name))
                .append(",\"windowSize\":").append(q(p.theme.windowSizePreset.name)).append("},\n")
            sb.append("      \"pointer\": {\"reticle\":").append(q(p.pointer.reticle.name))
                .append(",\"laser\":").append(p.pointer.laserEnabled)
                .append(",\"color\":").append(q(p.pointer.colorPreset.name))
                .append(",\"thickness\":").append(f(p.pointer.thickness))
                .append(",\"sensitivity\":").append(f(p.pointer.sensitivity)).append("},\n")
            val c = p.comfort.clamped()
            sb.append("      \"comfort\": {\"turnMode\":").append(q(c.turnMode.name))
                .append(",\"snapAngleDeg\":").append(c.snapAngleDeg)
                .append(",\"smoothTurnDegPerSec\":").append(c.smoothTurnDegPerSec)
                .append(",\"vignette\":").append(f(c.vignetteStrength))
                .append(",\"distance\":").append(f(c.defaultDistanceM))
                .append(",\"anchorMode\":").append(q(c.anchorMode.name))
                .append(",\"motionSensitivity\":").append(f(c.motionSensitivity))
                .append(",\"lensMm\":").append(c.lensMm).append("},\n")
            val h = p.handConfig.clamped()
            sb.append("      \"hand\": {\"sensitivity\":").append(f(h.sensitivity))
                .append(",\"minDet\":").append(f(h.minDetectionConfidence))
                .append(",\"minPres\":").append(f(h.minPresenceConfidence))
                .append(",\"minTrack\":").append(f(h.minTrackingConfidence))
                .append(",\"gestureMinConf\":").append(f(h.gestureMinConfidence))
                .append(",\"cutoff\":").append(f(h.oneEuroMinCutoff))
                .append(",\"beta\":").append(f(h.oneEuroBeta))
                .append(",\"lowLight\":").append(h.lowLightBoost)
                .append(",\"pinchBias\":").append(f(h.pinchScaleBias))
                .append(",\"recoveryFrames\":").append(h.recoveryHoldFrames).append("},\n")
            sb.append("      \"gestures\": {")
            sb.append(p.gestureBindings.entries.joinToString(",") { "${q(it.key.name)}:${q(it.value.name)}" })
            sb.append("},\n")
            sb.append("      \"templates\": [")
            sb.append(p.gestureTemplates.joinToString(",") { t ->
                "{\"slot\":${q(t.slot.name)},\"name\":${q(t.name)},\"ext\":[${t.extensions.joinToString(",") { f(it) }}],\"palmUp\":${t.requirePalmUp},\"maxDist\":${f(t.maxDistance)}}"
            })
            sb.append("],\n")
            val cp = p.controllerProfile
            val cal = cp.calibration.clamped()
            sb.append("      \"controller\": {\"id\":").append(q(cp.id))
                .append(",\"name\":").append(q(cp.name))
                .append(",\"leftStick\":").append(q(cp.leftStick.name))
                .append(",\"rightStick\":").append(q(cp.rightStick.name))
                .append(",\"cal\":{\"lDz\":").append(f(cal.leftDeadzone))
                .append(",\"rDz\":").append(f(cal.rightDeadzone))
                .append(",\"outer\":").append(f(cal.outerDeadzone))
                .append(",\"sens\":").append(f(cal.stickSensitivity))
                .append(",\"invLY\":").append(cal.invertLeftY)
                .append(",\"invRY\":").append(cal.invertRightY)
                .append(",\"ltMin\":").append(f(cal.leftTriggerMin))
                .append(",\"ltMax\":").append(f(cal.leftTriggerMax))
                .append(",\"rtMin\":").append(f(cal.rightTriggerMin))
                .append(",\"rtMax\":").append(f(cal.rightTriggerMax))
                .append(",\"haptics\":").append(cal.hapticsEnabled).append("}")
                .append(",\"buttons\":{")
                .append(cp.buttons.entries.joinToString(",") { "${q(it.key.name)}:${q(it.value.name)}" })
                .append("}},\n")
            sb.append("      \"workspace\": {\"kbTheme\":").append(p.keyboardTheme)
                .append(",\"kbLayout\":").append(p.keyboardLayout)
                .append(",\"kbScalePct\":").append(p.keyboardScalePct)
                .append(",\"curvePct\":").append(p.defaultCurvePct)
                .append(",\"opacityPct\":").append(p.defaultOpacityPct)
                .append(",\"dpi\":").append(p.defaultDpi).append("}\n")
            sb.append("    }").append(if (idx < profiles.lastIndex) "," else "").append("\n")
        }
        sb.append("  ]\n}")
        return sb.toString()
    }

    /** Parses, validates, and migrates (v1 -> v2) an exported JSON profile bundle. */
    fun importJson(raw: String): Result<ProfileBundle> = runCatching {
        val root = MiniJson.parse(raw) as? Map<*, *> ?: error("Root must be a JSON object")
        val version = (root["schemaVersion"] as? Number)?.toInt() ?: (root["version"] as? Number)?.toInt()
            ?: error("Missing schemaVersion")
        if (version !in 1..SCHEMA_VERSION) error("Unsupported schemaVersion: $version")
        val migratedFrom = if (version < SCHEMA_VERSION) version else null
        val arr = root["profiles"] as? List<*> ?: error("Missing profiles array")
        if (arr.isEmpty()) error("Profiles array is empty")

        val profiles = ArrayList<InteractionProfile>(arr.size)
        for (item in arr) {
            val obj = item as? Map<*, *> ?: error("Profile entry must be an object")
            val id = (obj["id"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: error("Profile missing id")
            val name = (obj["name"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: id
            val kind = enumOr(obj["kind"] as? String, ProfileKind.CUSTOM)

            // v1 stored flat "accent" / "border" fields; migrate cleanly to v2 theme/pointer/comfort objects.
            val themeObj = obj["theme"] as? Map<*, *>
            val theme = UiTheme(
                preset = enumOr((themeObj?.get("preset") ?: obj["accent"]) as? String, UiThemePreset.FROST_BLUE),
                panelTransparency = num(themeObj?.get("transparency"), 0.82f).coerceIn(0.45f, 1.0f),
                borderStyle = enumOr((themeObj?.get("borderStyle") ?: obj["border"]) as? String, BorderStyle.SUBTLE),
                windowSizePreset = enumOr(themeObj?.get("windowSize") as? String, WindowSizePreset.STANDARD),
            )
            val ptrObj = obj["pointer"] as? Map<*, *>
            val pointer = PointerStyle(
                reticle = enumOr(ptrObj?.get("reticle") as? String, ReticleShape.DOT),
                laserEnabled = bool(ptrObj?.get("laser"), false),
                colorPreset = enumOr(ptrObj?.get("color") as? String, theme.preset),
                thickness = num(ptrObj?.get("thickness"), 1.0f).coerceIn(0.5f, 2.2f),
                sensitivity = num(ptrObj?.get("sensitivity"), 1.0f).coerceIn(0.5f, 2.2f),
            )
            val comObj = obj["comfort"] as? Map<*, *>
            val comfort = ComfortSettings(
                turnMode = enumOr(comObj?.get("turnMode") as? String, TurnMode.SNAP),
                snapAngleDeg = num(comObj?.get("snapAngleDeg"), 30f).toInt(),
                smoothTurnDegPerSec = num(comObj?.get("smoothTurnDegPerSec"), 75f).toInt(),
                vignetteStrength = num(comObj?.get("vignette"), 0.35f),
                defaultDistanceM = num(comObj?.get("distance"), 2.0f),
                anchorMode = enumOr(comObj?.get("anchorMode") as? String, WindowAnchorMode.WORLD_LOCKED),
                motionSensitivity = num(comObj?.get("motionSensitivity"), 1.0f),
                lensMm = num(comObj?.get("lensMm"), 42f).toInt(),
            ).clamped()
            val handObj = obj["hand"] as? Map<*, *>
            val hand = HandTrackingConfig(
                sensitivity = num(handObj?.get("sensitivity"), 1.0f),
                minDetectionConfidence = num(handObj?.get("minDet"), 0.40f),
                minPresenceConfidence = num(handObj?.get("minPres"), 0.35f),
                minTrackingConfidence = num(handObj?.get("minTrack"), 0.35f),
                gestureMinConfidence = num(handObj?.get("gestureMinConf"), 0.25f),
                oneEuroMinCutoff = num(handObj?.get("cutoff"), 1.6f),
                oneEuroBeta = num(handObj?.get("beta"), 0.35f),
                lowLightBoost = bool(handObj?.get("lowLight"), false),
                pinchScaleBias = num(handObj?.get("pinchBias"), 1.0f),
                recoveryHoldFrames = num(handObj?.get("recoveryFrames"), 10f).toInt(),
            ).clamped()

            val gMap = GestureRegistry.defaultBindings().toMutableMap()
            (obj["gestures"] as? Map<*, *>)?.forEach { (k, v) ->
                val g = enumNull<GestureType>(k as? String)
                val a = enumNull<VrInputAction>(v as? String)
                if (g != null && a != null) gMap[g] = a
            }

            val templates = ArrayList<CustomGestureTemplate>()
            (obj["templates"] as? List<*>)?.forEach { rawT ->
                val t = rawT as? Map<*, *> ?: return@forEach
                val slot = enumNull<GestureType>(t["slot"] as? String) ?: return@forEach
                val extRaw = t["ext"] as? List<*> ?: return@forEach
                if (extRaw.size < 5) return@forEach
                val ext = FloatArray(5) { num(extRaw[it], 0f).coerceIn(0f, 1f) }
                templates += CustomGestureTemplate(
                    slot = slot,
                    name = (t["name"] as? String)?.ifBlank { slot.label } ?: slot.label,
                    extensions = ext,
                    requirePalmUp = bool(t["palmUp"], false),
                    maxDistance = num(t["maxDist"], 0.22f).coerceIn(0.08f, 0.50f),
                )
            }

            val cObj = obj["controller"] as? Map<*, *>
            val calObj = cObj?.get("cal") as? Map<*, *>
            val cal = ControllerCalibration(
                leftDeadzone = num(calObj?.get("lDz"), 0.14f),
                rightDeadzone = num(calObj?.get("rDz"), 0.14f),
                outerDeadzone = num(calObj?.get("outer"), 0.96f),
                stickSensitivity = num(calObj?.get("sens"), 1.0f),
                invertLeftY = bool(calObj?.get("invLY"), false),
                invertRightY = bool(calObj?.get("invRY"), false),
                leftTriggerMin = num(calObj?.get("ltMin"), 0.05f),
                leftTriggerMax = num(calObj?.get("ltMax"), 0.95f),
                rightTriggerMin = num(calObj?.get("rtMin"), 0.05f),
                rightTriggerMax = num(calObj?.get("rtMax"), 0.95f),
                hapticsEnabled = bool(calObj?.get("haptics"), true),
            ).clamped()
            val btns = ControllerProfile.defaultButtons().toMutableMap()
            (cObj?.get("buttons") as? Map<*, *>)?.forEach { (k, v) ->
                val b = enumNull<ControllerButton>(k as? String)
                val a = enumNull<VrInputAction>(v as? String)
                if (b != null && a != null) btns[b] = a
            }
            val cp = ControllerProfile(
                id = (cObj?.get("id") as? String)?.ifBlank { "default" } ?: "default",
                name = (cObj?.get("name") as? String)?.ifBlank { "Default VR" } ?: "Default VR",
                leftStick = enumOr(cObj?.get("leftStick") as? String, StickRole.SCROLL),
                rightStick = enumOr(cObj?.get("rightStick") as? String, StickRole.POINTER),
                buttons = btns,
                calibration = cal,
            )

            val ws = obj["workspace"] as? Map<*, *>
            profiles += InteractionProfile(
                id = id,
                name = name,
                kind = kind,
                theme = theme,
                pointer = pointer,
                comfort = comfort,
                handConfig = hand,
                gestureBindings = gMap,
                gestureTemplates = templates,
                controllerProfile = cp,
                keyboardTheme = num(ws?.get("kbTheme"), 0f).toInt().coerceIn(0, 3),
                keyboardLayout = num(ws?.get("kbLayout"), 0f).toInt().coerceIn(0, 2),
                keyboardScalePct = num(ws?.get("kbScalePct"), 90f).toInt().coerceIn(70, 125),
                defaultCurvePct = num(ws?.get("curvePct"), 0f).toInt().coerceIn(0, 100),
                defaultOpacityPct = num(ws?.get("opacityPct"), 100f).toInt().coerceIn(35, 100),
                defaultDpi = num(ws?.get("dpi"), 270f).toInt().coerceIn(160, 420),
            )
        }
        val activeId = (root["activeId"] as? String)?.takeIf { id -> profiles.any { it.id == id } } ?: profiles.first().id
        ProfileBundle(SCHEMA_VERSION, activeId, profiles, migratedFrom)
    }

    private fun q(s: String): String = buildString {
        append('"')
        for (ch in s) when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
        }
        append('"')
    }

    private fun f(v: Float): String = String.format(java.util.Locale.US, "%.3f", if (v.isFinite()) v else 0f)
    private fun num(v: Any?, def: Float): Float = (v as? Number)?.toFloat()?.takeIf { it.isFinite() } ?: def
    private fun bool(v: Any?, def: Boolean): Boolean = v as? Boolean ?: def
    private inline fun <reified T : Enum<T>> enumOr(raw: String?, def: T): T = enumNull<T>(raw) ?: def
    private inline fun <reified T : Enum<T>> enumNull(raw: String?): T? =
        raw?.let { name -> enumValues<T>().firstOrNull { it.name.equals(name, ignoreCase = true) } }
}

/** Minimal zero-dependency RFC 8259 JSON parser for pure-Kotlin profile validation & JVM unit tests. */
internal object MiniJson {
    fun parse(input: String): Any? {
        val p = Parser(input)
        val v = p.readValue()
        p.skipWs()
        if (!p.eof) error("Unexpected trailing characters at ${p.pos}")
        return v
    }

    private class Parser(private val s: String) {
        var pos = 0
        val eof get() = pos >= s.length

        fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        fun readValue(): Any? {
            skipWs()
            if (eof) error("Unexpected end of JSON")
            return when (s[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                else -> readNumber()
            }
        }

        private fun expect(lit: String) {
            if (!s.startsWith(lit, pos)) error("Expected $lit at $pos")
            pos += lit.length
        }

        private fun readObject(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            pos++ // '{'
            skipWs()
            if (pos < s.length && s[pos] == '}') { pos++; return map }
            while (true) {
                skipWs()
                if (eof || s[pos] != '"') error("Expected string key at $pos")
                val k = readString()
                skipWs()
                if (eof || s[pos] != ':') error("Expected ':' at $pos")
                pos++
                map[k] = readValue()
                skipWs()
                if (eof) error("Unterminated object")
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return map }
                    else -> error("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun readArray(): List<Any?> {
            val list = ArrayList<Any?>()
            pos++ // '['
            skipWs()
            if (pos < s.length && s[pos] == ']') { pos++; return list }
            while (true) {
                list += readValue()
                skipWs()
                if (eof) error("Unterminated array")
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return list }
                    else -> error("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun readString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    if (eof) error("Unterminated escape")
                    when (val e = s[pos++]) {
                        '"', '\\', '/' -> sb.append(e)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > s.length) error("Short unicode escape")
                            sb.append(s.substring(pos, pos + 4).toInt(16).toChar())
                            pos += 4
                        }
                        else -> error("Invalid escape \\$e")
                    }
                } else sb.append(c)
            }
            error("Unterminated string")
        }

        private fun readNumber(): Double {
            val start = pos
            if (s[pos] == '-') pos++
            while (pos < s.length && s[pos].isDigit()) pos++
            if (pos < s.length && s[pos] == '.') {
                pos++
                while (pos < s.length && s[pos].isDigit()) pos++
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                while (pos < s.length && s[pos].isDigit()) pos++
            }
            return s.substring(start, pos).toDoubleOrNull() ?: error("Invalid number at $start")
        }
    }
}
