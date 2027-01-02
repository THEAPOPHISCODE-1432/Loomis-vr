package com.loomis.stream.ai

import com.loomis.stream.Environment
import com.loomis.stream.RoomVisualizerMode
import com.loomis.stream.SnapFormation
import com.loomis.stream.input.GestureType
import com.loomis.stream.input.VrInputAction

/**
 * Pure-Kotlin parser converting natural voice/text commands (or JSON actions emitted by Qwen3/OpenAI/Gemini)
 * into strongly-typed VR commands. Zero mock responses — only parses real user intent.
 */
sealed class VrCommand {
    data class OpenApp(val query: String) : VrCommand()
    data object CloseFocused : VrCommand()
    data object CloseAll : VrCommand()
    data class MoveWindow(val direction: String, val stepDeg: Float = 15f) : VrCommand()
    data class PushWindow(val factor: Float) : VrCommand()
    data class ResizeWindow(val delta: Float) : VrCommand()
    data class SetCurve(val percent: Int) : VrCommand()
    data class SetOpacity(val percent: Int) : VrCommand()
    data class SwitchEnvironment(val kind: Int, val label: String) : VrCommand()
    data class ArrangeWindows(val formation: SnapFormation) : VrCommand()
    data class SaveWorkspace(val name: String) : VrCommand()
    data class LoadWorkspace(val name: String) : VrCommand()
    data object GatherWindows : VrCommand()
    data object Recenter : VrCommand()
    data object ToggleKeyboard : VrCommand()
    data object ToggleHud : VrCommand()
    data object ToggleCinema : VrCommand()
    data class SetVisualizer(val mode: RoomVisualizerMode) : VrCommand()
    data class SwitchRoom(val name: String) : VrCommand()
    data object OpenPcScreen : VrCommand()
    data class SwitchPcMonitor(val indexOrNext: Int) : VrCommand()
    data object ScanTextOcr : VrCommand()
    data object DescribeScene : VrCommand()
    data class Translate(val text: String, val targetLanguage: String) : VrCommand()
    data class SetAiMode(val mode: AiMode) : VrCommand()
    data class SetPrivateMode(val enabled: Boolean) : VrCommand()
    data class SwitchProfile(val name: String) : VrCommand()
    data object ToggleGameMode : VrCommand()
    data object TakeScreenshot : VrCommand()
    data class MediaAction(val action: VrInputAction) : VrCommand()
    data class SetGestureAction(val gesture: GestureType, val action: VrInputAction) : VrCommand()
    data class SetControllerProfile(val name: String) : VrCommand()
    data object RecommendSetup : VrCommand()
    data object ResetProfiles : VrCommand()
}

/** True for destructive or privacy-relaxing commands that must ask the user to confirm in VR before running. */
val VrCommand.requiresConfirmation: Boolean
    get() = when (this) {
        VrCommand.CloseAll,
        VrCommand.ResetProfiles,
        -> true
        is VrCommand.SetPrivateMode -> !enabled
        else -> false
    }

object AiCommandParser {
    private val SPACE_RE = Regex("\\s+")

    /** System prompt instructing local Qwen3 or cloud models how to optionally emit executable VR actions. */
    const val VR_SYSTEM_PROMPT =
        "You are Loomis, a concise spatial computing AI assistant inside an Android VR headset. " +
        "Answer clearly in 1-3 short sentences suitable for reading in VR and speaking via TTS. " +
        "If the user asks to control VR, append a single line starting with `ACTION:` followed by a command such as: " +
        "open_app <name>, close_window, close_all, move left|right|up|down, closer, farther, bigger, smaller, " +
        "curve <0-100>, opacity <35-100>, env forest|meadow|rocks|winter|sky|lupin|camera, " +
        "arrange arc|side|focus|stack, save_workspace <name>, load_workspace <name>, gather, recenter, " +
        "keyboard, hud, cinema, visualizer auto|off|planes|wireframe, room <name>, pc_screen, next_monitor, " +
        "ocr, describe_scene, ai_mode auto|offline|cloud, private on|off, profile <gaming|productivity|movies|reading|accessibility>, " +
        "game_mode, screenshot, media play|next|prev, gesture <name> <action>, controller_profile <default|gaming|movies>, recommend_setup."

    /** Extracts an optional `ACTION: ...` directive emitted by an LLM, returning (cleanReply, command). */
    fun extractAction(rawReply: String): Pair<String, VrCommand?> {
        val lines = rawReply.lines()
        val kept = ArrayList<String>(lines.size)
        var cmd: VrCommand? = null
        for (line in lines) {
            val trimmed = line.trim()
            if (cmd == null && trimmed.startsWith("ACTION:", ignoreCase = true)) {
                val body = trimmed.substringAfter(':').trim()
                cmd = parse(body)
            } else {
                kept += line
            }
        }
        return kept.joinToString("\n").trim() to cmd
    }

    /** Parses a direct user utterance or `ACTION:` body into a [VrCommand], or null if it's general conversation. */
    fun parse(input: String): VrCommand? {
        val clean = input.trim().replace(SPACE_RE, " ")
        if (clean.isEmpty()) return null
        val low = clean.lowercase().trimEnd('.', '!', '?')

        // Direct action tokens from LLM ACTION: lines
        when {
            low.startsWith("open_app ") -> return VrCommand.OpenApp(clean.substring(9).trim())
            low.startsWith("save_workspace ") -> return VrCommand.SaveWorkspace(clean.substring(15).trim())
            low.startsWith("load_workspace ") -> return VrCommand.LoadWorkspace(clean.substring(15).trim())
            low.startsWith("env ") -> return matchEnv(low.substring(4))
            low.startsWith("arrange ") -> return matchFormation(low.substring(8))
            low.startsWith("visualizer ") -> return matchVisualizer(low.substring(11))
            low.startsWith("room ") -> return VrCommand.SwitchRoom(clean.substring(5).trim())
            low.startsWith("ai_mode ") -> return matchAiMode(low.substring(8))
            low == "private on" -> return VrCommand.SetPrivateMode(true)
            low == "private off" -> return VrCommand.SetPrivateMode(false)
            low.startsWith("profile ") -> return VrCommand.SwitchProfile(clean.substring(8).trim())
            low.startsWith("controller_profile ") -> return VrCommand.SetControllerProfile(clean.substring(19).trim())
            low.startsWith("gesture ") -> return parseGestureBinding(clean.substring(8).trim())
            low == "game_mode" -> return VrCommand.ToggleGameMode
            low == "screenshot" -> return VrCommand.TakeScreenshot
            low == "recommend_setup" -> return VrCommand.RecommendSetup
            low == "reset_profiles" -> return VrCommand.ResetProfiles
            low == "media play" || low == "media pause" -> return VrCommand.MediaAction(VrInputAction.MEDIA_PLAY_PAUSE)
            low == "media next" -> return VrCommand.MediaAction(VrInputAction.MEDIA_NEXT)
            low == "media prev" || low == "media previous" -> return VrCommand.MediaAction(VrInputAction.MEDIA_PREV)
            low == "close_window" -> return VrCommand.CloseFocused
            low == "close_all" -> return VrCommand.CloseAll
            low == "pc_screen" -> return VrCommand.OpenPcScreen
            low == "next_monitor" -> return VrCommand.SwitchPcMonitor(255)
            low == "ocr" -> return VrCommand.ScanTextOcr
            low == "describe_scene" -> return VrCommand.DescribeScene
            low == "keyboard" -> return VrCommand.ToggleKeyboard
            low == "hud" -> return VrCommand.ToggleHud
            low == "cinema" -> return VrCommand.ToggleCinema
            low == "gather" -> return VrCommand.GatherWindows
            low == "recenter" -> return VrCommand.Recenter
            low == "closer" -> return VrCommand.PushWindow(1f / 1.35f)
            low == "farther" || low == "further" -> return VrCommand.PushWindow(1.35f)
            low == "bigger" -> return VrCommand.ResizeWindow(0.20f)
            low == "smaller" -> return VrCommand.ResizeWindow(-0.20f)
        }

        // Natural voice/text commands
        if (low in listOf("what do you see", "describe scene", "describe this", "look around", "what is this", "identify objects", "scan scene")) {
            return VrCommand.DescribeScene
        }
        if (low in listOf("read text", "scan text", "ocr", "read this", "what does this say", "scan words")) {
            return VrCommand.ScanTextOcr
        }
        val noPunct = clean.trimEnd('.', '!', '?', ' ')
        Regex("^translate\\s+(.+?)\\s+(?:to|into)\\s+([a-zA-Z ]+)$", RegexOption.IGNORE_CASE).matchEntire(noPunct)?.let { m ->
            return VrCommand.Translate(m.groupValues[1].trim(), m.groupValues[2].trim())
        }
        Regex("^(?:load|restore|open)\\s+workspace\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(noPunct)?.let {
            return VrCommand.LoadWorkspace(it.groupValues[1].trim())
        }
        Regex("^(?:open|launch|start)\\s+(?:the\\s+)?pc(?:\\s+screen|\\s+desktop)?$").matchEntire(low)?.let {
            return VrCommand.OpenPcScreen
        }
        if (low.contains("next monitor") || low.contains("switch monitor")) return VrCommand.SwitchPcMonitor(255)
        Regex("^(?:open|launch|start)\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(clean)?.let { m ->
            val target = m.groupValues[1].trim().removePrefix("the ").trim()
            if (target.equals("keyboard", true)) return VrCommand.ToggleKeyboard
            if (target.equals("apps", true)) return null
            if (target.isNotEmpty()) return VrCommand.OpenApp(target)
        }
        if (low in listOf("close all", "close all windows", "clear windows")) return VrCommand.CloseAll
        if (low in listOf("close window", "close this", "close app", "hide window")) return VrCommand.CloseFocused
        Regex("^(?:move|shift)(?:\\s+window)?\\s+(left|right|up|down)$").matchEntire(low)?.let { m ->
            return VrCommand.MoveWindow(m.groupValues[1])
        }
        if (low.contains("pull closer") || low.contains("bring closer") || low == "move closer") return VrCommand.PushWindow(1f / 1.35f)
        if (low.contains("push away") || low.contains("push back") || low == "move farther" || low == "move further") return VrCommand.PushWindow(1.35f)
        if (low.contains("make bigger") || low.contains("resize bigger") || low == "bigger window" || low == "larger") return VrCommand.ResizeWindow(0.22f)
        if (low.contains("make smaller") || low.contains("resize smaller") || low == "smaller window") return VrCommand.ResizeWindow(-0.22f)
        Regex("^curve\\s+(\\d{1,3})%?$").matchEntire(low)?.let { return VrCommand.SetCurve(it.groupValues[1].toInt().coerceIn(0, 100)) }
        Regex("^opacity\\s+(\\d{1,3})%?$").matchEntire(low)?.let { return VrCommand.SetOpacity(it.groupValues[1].toInt().coerceIn(35, 100)) }
        Regex("^(?:switch|change|set)\\s+(?:environment|background|world|scene)\\s+(?:to\\s+)?(.+)$").matchEntire(low)?.let {
            return matchEnv(it.groupValues[1])
        }
        Regex("^(?:save|store)\\s+workspace(?:\\s+as)?\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(clean)?.let {
            return VrCommand.SaveWorkspace(it.groupValues[1].trim())
        }
        if (low == "save workspace" || low == "save layout") return VrCommand.SaveWorkspace("AI Saved")
        if (low.contains("smart organize") || low.contains("organize windows") || low.contains("arrange arc") || low.contains("arc layout")) {
            return VrCommand.ArrangeWindows(SnapFormation.ARC)
        }
        if (low.contains("side by side")) return VrCommand.ArrangeWindows(SnapFormation.SIDE_BY_SIDE)
        if (low.contains("focus layout") || low.contains("focus side")) return VrCommand.ArrangeWindows(SnapFormation.FOCUS_SIDE)
        if (low.contains("stack windows") || low.contains("stacked layout")) return VrCommand.ArrangeWindows(SnapFormation.STACKED)
        if (low in listOf("gather", "gather windows", "bring windows here")) return VrCommand.GatherWindows
        if (low in listOf("recenter", "reset view", "center view")) return VrCommand.Recenter
        if (low in listOf("show keyboard", "hide keyboard", "toggle keyboard")) return VrCommand.ToggleKeyboard
        if (low in listOf("show hud", "hide hud", "toggle hud", "performance hud")) return VrCommand.ToggleHud
        if (low in listOf("cinema mode", "toggle cinema", "theater mode")) return VrCommand.ToggleCinema
        if (low.contains("wireframe")) return VrCommand.SetVisualizer(RoomVisualizerMode.WIREFRAME)
        if (low.contains("show planes") || low.contains("room planes")) return VrCommand.SetVisualizer(RoomVisualizerMode.PLANES)
        if (low.contains("hide planes") || low.contains("visualizer off")) return VrCommand.SetVisualizer(RoomVisualizerMode.OFF)
        if (low in listOf("private mode on", "enable private mode", "go private")) return VrCommand.SetPrivateMode(true)
        if (low in listOf("private mode off", "disable private mode")) return VrCommand.SetPrivateMode(false)
        if (low in listOf("offline mode", "use offline ai", "go offline")) return VrCommand.SetAiMode(AiMode.OFFLINE)
        if (low in listOf("cloud mode", "use cloud ai", "go online")) return VrCommand.SetAiMode(AiMode.CLOUD)
        if (low in listOf("auto mode", "hybrid mode", "use auto ai")) return VrCommand.SetAiMode(AiMode.AUTO)
        if (low in listOf("take screenshot", "screenshot", "capture screen", "capture vr")) return VrCommand.TakeScreenshot
        if (low in listOf("game mode", "toggle game mode", "activate game mode", "gaming mode")) return VrCommand.ToggleGameMode
        if (low in listOf("play", "pause", "play pause", "resume music", "pause video", "play video")) return VrCommand.MediaAction(VrInputAction.MEDIA_PLAY_PAUSE)
        if (low in listOf("next track", "next song", "skip track")) return VrCommand.MediaAction(VrInputAction.MEDIA_NEXT)
        if (low in listOf("previous track", "previous song", "prev track")) return VrCommand.MediaAction(VrInputAction.MEDIA_PREV)
        if (low.contains("recommend profile") || low.contains("recommend setup") || low.contains("suggest setup")) return VrCommand.RecommendSetup
        if (low in listOf("reset profiles", "reset all profiles")) return VrCommand.ResetProfiles
        Regex("^(?:switch|use|activate|load)\\s+(?:to\\s+)?(?:profile\\s+)?(gaming|productivity|movies|reading|accessibility)(?:\\s+profile)?$").matchEntire(low)?.let {
            return VrCommand.SwitchProfile(it.groupValues[1])
        }
        Regex("^(?:controller|gamepad)\\s+profile\\s+(default|gaming|movies|media)$").matchEntire(low)?.let {
            return VrCommand.SetControllerProfile(it.groupValues[1])
        }
        Regex("^(?:map|bind|set)\\s+gesture\\s+([a-z_ ]+?)\\s+(?:to\\s+)([a-z_ ]+)$").matchEntire(low)?.let { m ->
            return parseGestureBinding("${m.groupValues[1].trim().replace(' ', '_')} ${m.groupValues[2].trim().replace(' ', '_')}")
        }
        return null
    }

    private fun parseGestureBinding(body: String): VrCommand.SetGestureAction? {
        val parts = body.split(' ').filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        val gRaw = parts[0].uppercase()
        val aRaw = parts.drop(1).joinToString("_").uppercase()
        val gesture = GestureType.entries.firstOrNull {
            it.name.equals(gRaw, true) || it.label.replace(' ', '_').equals(gRaw, true)
        } ?: return null
        val action = VrInputAction.entries.firstOrNull {
            it.name.equals(aRaw, true) || it.label.replace(' ', '_').equals(aRaw, true)
        } ?: return null
        return VrCommand.SetGestureAction(gesture, action)
    }

    private fun matchEnv(raw: String): VrCommand.SwitchEnvironment? {
        val q = raw.trim().lowercase()
        return when {
            "forest" in q -> VrCommand.SwitchEnvironment(Environment.PHOTO_BASE, "Forest")
            "meadow" in q -> VrCommand.SwitchEnvironment(Environment.PHOTO_BASE + 1, "Meadow")
            "rock" in q || "sunset" in q -> VrCommand.SwitchEnvironment(Environment.PHOTO_BASE + 2, "Rocks")
            "winter" in q || "night" in q || "snow" in q || "bridge" in q -> VrCommand.SwitchEnvironment(Environment.PHOTO_BASE + 3, "Winter night")
            "sky" in q -> VrCommand.SwitchEnvironment(Environment.PHOTO_BASE + 4, "Open sky")
            "lupin" in q || "video" in q || "field" in q -> VrCommand.SwitchEnvironment(Environment.VIDEO_BASE, "Lupin field")
            "camera" in q || "real" in q || "passthrough" in q || "room" in q -> VrCommand.SwitchEnvironment(Environment.CAMERA, "Real world")
            "custom" in q -> VrCommand.SwitchEnvironment(Environment.CUSTOM_PHOTO, "Custom 360°")
            else -> null
        }
    }

    private fun matchFormation(raw: String): VrCommand.ArrangeWindows? = when {
        "side" in raw -> VrCommand.ArrangeWindows(SnapFormation.SIDE_BY_SIDE)
        "focus" in raw -> VrCommand.ArrangeWindows(SnapFormation.FOCUS_SIDE)
        "stack" in raw -> VrCommand.ArrangeWindows(SnapFormation.STACKED)
        "arc" in raw -> VrCommand.ArrangeWindows(SnapFormation.ARC)
        else -> null
    }

    private fun matchVisualizer(raw: String): VrCommand.SetVisualizer? = when {
        "wire" in raw -> VrCommand.SetVisualizer(RoomVisualizerMode.WIREFRAME)
        "plane" in raw -> VrCommand.SetVisualizer(RoomVisualizerMode.PLANES)
        "off" in raw -> VrCommand.SetVisualizer(RoomVisualizerMode.OFF)
        "auto" in raw -> VrCommand.SetVisualizer(RoomVisualizerMode.AUTO)
        else -> null
    }

    private fun matchAiMode(raw: String): VrCommand.SetAiMode? = when {
        "off" in raw -> VrCommand.SetAiMode(AiMode.OFFLINE)
        "cloud" in raw -> VrCommand.SetAiMode(AiMode.CLOUD)
        "auto" in raw || "hybrid" in raw -> VrCommand.SetAiMode(AiMode.AUTO)
        else -> null
    }
}
