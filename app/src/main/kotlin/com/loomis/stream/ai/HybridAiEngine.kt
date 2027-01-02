package com.loomis.stream.ai

import android.content.Context
import android.graphics.Bitmap
import android.os.Process
import android.util.Log
import com.loomis.stream.Prefs
import com.loomis.stream.ThermalGuard
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Central Hybrid AI coordinator for Loomis VR.
 * All inference, HTTP calls, ML Kit vision, and model loads run strictly on a background executor
 * at THREAD_PRIORITY_BACKGROUND so the 60 Hz VR rendering thread is never blocked.
 */
class HybridAiEngine(
    private val context: Context,
    private val prefs: Prefs,
    private val vault: AiKeyVault,
    private val thermalLevel: () -> ThermalGuard.Level,
    private val onStateChanged: () -> Unit,
    private val onExecuteCommand: (VrCommand) -> String,
    private val requestCameraFrame: (((Bitmap?) -> Unit) -> Unit),
) {
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
            r.run()
        }.apply { name = "loomis-ai"; isDaemon = true }
    }
    private val monitor = SnapdragonMonitor(context)
    private val cloud = CloudAiClient()
    private val vision = AiVisionEngine()
    private val voice = AiVoiceAssistant(
        context = context,
        onTranscript = { text, isFinal ->
            lastPrompt = text
            if (isFinal) ask(text, AiTask.VOICE_COMMAND) else {
                lastStatus = "Heard: $text"
                onStateChanged()
            }
        },
        onState = { listening, note ->
            voiceListening = listening
            if (note.isNotEmpty()) lastStatus = note
            onStateChanged()
        },
    )

    private val busyFlag = AtomicBoolean(false)
    @Volatile private var runGen = 0L
    @Volatile private var cancelledGen = -1L
    @Volatile private var lastTokenEmitAt = 0L
    @Volatile private var lastUsedAtMs = System.currentTimeMillis()
    @Volatile var busy: Boolean = false
        private set
    @Volatile var voiceListening: Boolean = false
        private set
    @Volatile var lastPrompt: String = ""
        private set
    @Volatile var lastReply: String = "Ready. Load a Qwen3 GGUF model or add an OpenAI/Gemini key in Start screen → AI."
        private set
    @Volatile var lastBackend: String = AiBackend.NONE.label
        private set
    @Volatile var lastStatus: String = ""
        private set
    @Volatile var lastModelInfo: String = ""
        private set
    @Volatile var lastBackendSummary: String = ""
        private set
    @Volatile var modelPrepStatus: String = ""
        private set

    init {
        // Automatically unpack a preloaded bundled GGUF model (e.g., Qwen3 0.6B Q4_K_M) in the background
        // if no local model has been installed yet. Never blocks the UI or GL rendering thread.
        worker.execute {
            monitor.warmProbe()
            val unpacked = LocalModelManager.ensureBundledModel(context, prefs) { p ->
                modelPrepStatus = p.error ?: p.message
                lastStatus = modelPrepStatus
                onStateChanged()
            }
            if (unpacked != null && prefs.aiLocalModelPath.isEmpty()) {
                prefs.aiLocalModelPath = unpacked.absolutePath
                prefs.aiLocalModelName = unpacked.name
            }
        }
    }

    fun hasMicPermission(): Boolean = voice.hasMicPermission()
    fun isLocalLoaded(): Boolean = LocalLlamaBridge.isLoaded()

    fun deviceLine(): String = monitor.formatSummary(thermalLevel())

    fun ramAndThermalShort(): String {
        val hw = monitor.snapshot(thermalLevel())
        return "${hw.availRamMb}MB free · ${hw.thermal.name}" + (if (LocalLlamaBridge.isLoaded()) " · Qwen3 ON" else "")
    }

    /** Context-aware recommendation using live VR window/controller/lighting state (no network call). */
    fun recommendProfile(openWindows: Int, pcActive: Boolean, controllerConnected: Boolean, avgLuma: Float): Pair<com.loomis.stream.config.ProfileKind, String> =
        com.loomis.stream.config.ProfileStore.recommendForContext(openWindows, pcActive, controllerConnected, avgLuma)

    /** Asks the configured AI backend for gesture/controller mapping ideas tailored to the user's goal. */
    fun suggestMapping(goal: String) {
        ask(
            "Suggest concise hand gesture and gamepad button mappings in Loomis VR for: $goal. Keep it to 3 short bullet lines.",
            AiTask.CHAT,
        )
    }

    fun startVoice() {
        val preferOffline = prefs.aiPrivateMode || prefs.aiMode == AiMode.OFFLINE.ordinal || prefs.aiVoiceAutoOffline
        val allowCloudVoice = !prefs.aiPrivateMode && prefs.aiCloudVoiceConsent
        voice.startListening(preferOffline, allowCloudVoice)
    }

    fun stopVoice() = voice.stopListening()

    fun cancel() {
        cancelledGen = runGen
        LocalLlamaBridge.cancel()
        cloud.cancel()
        voice.stopSpeaking()
        voice.stopListening()
        lastStatus = "Cancelled"
        onStateChanged()
    }

    fun loadLocalModelAsync() {
        if (!busyFlag.compareAndSet(false, true)) return
        busy = true
        val path = prefs.aiLocalModelPath
        if (path.isEmpty() || !java.io.File(path).isFile) {
            lastStatus = "Checking preloaded local AI model…"
            onStateChanged()
            worker.execute {
                try {
                    val unpacked = LocalModelManager.ensureBundledModel(context, prefs) { p ->
                        modelPrepStatus = p.error ?: p.message
                        lastStatus = modelPrepStatus
                        onStateChanged()
                    }
                    if (unpacked != null) {
                        loadResolvedPath(unpacked.absolutePath, alreadyLocked = true)
                    } else {
                        lastStatus = "Download Qwen3 0.6B/1.7B or pick a .gguf file on Start screen → AI"
                    }
                } finally {
                    busy = false
                    busyFlag.set(false)
                    onStateChanged()
                }
            }
            return
        }
        lastStatus = "Loading local Qwen3 model…"
        onStateChanged()
        worker.execute {
            try {
                loadResolvedPath(path, alreadyLocked = true)
            } finally {
                busy = false
                busyFlag.set(false)
                onStateChanged()
            }
        }
    }

    private fun loadResolvedPath(path: String, alreadyLocked: Boolean = false) {
        if (!alreadyLocked && !busyFlag.compareAndSet(false, true)) return
        if (!alreadyLocked) busy = true
        try {
            val hw = monitor.snapshot(thermalLevel(), allowProbe = true)
            val modelBytes = runCatching { java.io.File(path).length() }.getOrDefault(0L)
            val plan = SnapdragonOptimizer.plan(hw, prefs.aiCtxSize, prefs.aiTargetThreads, prefs.aiUseGpuOffload, modelBytes)
            lastBackendSummary = plan.backendSummary
            if (!plan.allowed) {
                lastStatus = plan.denyReason ?: "Cannot load model right now"
                return
            }
            val ok = LocalLlamaBridge.loadModel(path, plan)
            if (ok) {
                lastUsedAtMs = System.currentTimeMillis()
                lastModelInfo = LocalLlamaBridge.modelInfo()
                lastBackend = AiBackend.LOCAL_QWEN.label
                lastStatus = "Loaded ${java.io.File(path).name} (${plan.nThreads} thr, ctx ${plan.nCtx})"
            } else {
                lastStatus = if (!LocalLlamaBridge.isNativeAvailable) {
                    "Native llama.cpp library missing in this build"
                } else "Failed to load GGUF model file"
            }
        } finally {
            if (!alreadyLocked) {
                busy = false
                busyFlag.set(false)
                onStateChanged()
            }
        }
    }

    fun unloadLocalModel() {
        LocalLlamaBridge.cancel()
        worker.execute {
            LocalLlamaBridge.unloadModel()
            lastBackend = AiBackend.NONE.label
            lastModelInfo = ""
            lastStatus = "Local model unloaded (RAM freed)"
            onStateChanged()
        }
    }

    /** Called periodically on heat changes or session ticks to reclaim RAM/thermals on 8 GB Snapdragon phones. */
    fun checkResourceGuard() {
        if (!LocalLlamaBridge.isLoaded() || busy) return
        worker.execute {
            if (!LocalLlamaBridge.isLoaded() || busy) return@execute
            val hw = monitor.snapshot(thermalLevel())
            val idleSec = (System.currentTimeMillis() - lastUsedAtMs) / 1000L
            if (SnapdragonOptimizer.shouldUnload(hw, idleSec, prefs.aiAutoUnload)) {
                Log.i(TAG, "Dynamic unload triggered (avail=${hw.availRamMb}MB thermal=${hw.thermal} idle=${idleSec}s)")
                LocalLlamaBridge.unloadModel()
                lastBackend = AiBackend.NONE.label
                lastModelInfo = ""
                lastStatus = "Local model unloaded (RAM/thermal guard)"
                onStateChanged()
            }
        }
    }

    fun ask(prompt: String, task: AiTask = AiTask.CHAT) {
        val clean = prompt.trim()
        if (clean.isEmpty()) return
        lastPrompt = clean
        // Fast local path: execute deterministic VR control commands off the main thread so voice callbacks never block UI.
        val directCmd = AiCommandParser.parse(clean)
        if (directCmd != null && directCmd !is VrCommand.ScanTextOcr && directCmd !is VrCommand.DescribeScene && directCmd !is VrCommand.Translate) {
            worker.execute {
                val result = onExecuteCommand(directCmd)
                lastBackend = "VR Command (Local)"
                lastReply = result
                lastStatus = "Executed locally"
                if (prefs.aiVoiceTts) voice.speak(result)
                onStateChanged()
            }
            return
        }
        when (directCmd) {
            is VrCommand.ScanTextOcr -> { scanOcr(); return }
            is VrCommand.DescribeScene -> { describeScene(); return }
            is VrCommand.Translate -> {
                val transPrompt = "Translate the following text into ${directCmd.targetLanguage}. Reply with only the translation.\n\n${directCmd.text}"
                runInference(transPrompt, AiTask.TRANSLATION, null)
                return
            }
            else -> runInference(clean, task, null)
        }
    }

    fun scanOcr() {
        if (!busyFlag.compareAndSet(false, true)) {
            lastStatus = "AI is busy — tap Stop to cancel"
            onStateChanged()
            return
        }
        busy = true
        lastPrompt = "Scan text in view (OCR)"
        lastStatus = "Capturing frame (on-device ML Kit)…"
        onStateChanged()
        requestCameraFrame { bmp ->
            if (bmp == null) {
                busy = false
                busyFlag.set(false)
                lastStatus = "Camera frame unavailable (enable camera or wait for passthrough)"
                onStateChanged()
                return@requestCameraFrame
            }
            worker.execute {
                try {
                    val text = vision.scanTextBlocking(bmp)
                    lastBackend = "ML Kit OCR (Offline)"
                    lastReply = if (text.isEmpty()) "No readable text found in view." else text
                    lastStatus = "Scanned locally — nothing uploaded"
                    if (prefs.aiVoiceTts) voice.speak(lastReply.take(220))
                } finally {
                    runCatching { bmp.recycle() }
                    busy = false
                    busyFlag.set(false)
                    onStateChanged()
                }
            }
        }
    }

    fun describeScene() {
        if (!busyFlag.compareAndSet(false, true)) {
            lastStatus = "AI is busy — tap Stop to cancel"
            onStateChanged()
            return
        }
        busy = true
        lastPrompt = "Describe what I see"
        lastStatus = "Capturing frame…"
        onStateChanged()
        requestCameraFrame { bmp ->
            if (bmp == null) {
                busy = false
                busyFlag.set(false)
                lastStatus = "Camera frame unavailable (enable camera or wait for passthrough)"
                onStateChanged()
                return@requestCameraFrame
            }
            worker.execute {
                try {
                    val offline = vision.analyzeOffline(bmp)
                    val hw = monitor.snapshot(thermalLevel())
                    val decision = AiRouter.decide(routeInput(AiTask.VISION, hw, hasImage = true))
                    if (decision.allowCloudUpload && (decision.backend == AiBackend.OPENAI || decision.backend == AiBackend.GEMINI)) {
                        val b64 = vision.encodeJpegBase64(bmp)
                        val cloudReply = callCloud(
                            decision.backend,
                            "Describe the scene clearly in 2 short sentences for a VR headset user. Mention key objects and any readable text.",
                            b64,
                        )
                        if (cloudReply.ok) {
                            lastBackend = cloudReply.backend.label
                            lastReply = cloudReply.text
                            lastStatus = "${decision.reason} (${cloudReply.elapsedMs} ms)"
                            if (prefs.aiVoiceTts) voice.speak(lastReply)
                            return@execute
                        }
                        // Fallback cleanly to real on-device ML Kit results if cloud fails.
                        lastBackend = "ML Kit Vision (Offline fallback)"
                        lastReply = offline.summary
                        lastStatus = "Cloud vision failed (${cloudReply.error ?: "offline"}); showing on-device result"
                        if (prefs.aiVoiceTts) voice.speak(lastReply)
                    } else {
                        lastBackend = "ML Kit Vision (Offline)"
                        lastReply = offline.summary
                        lastStatus = if (!prefs.aiCloudVisionConsent || prefs.aiPrivateMode) {
                            "On-device only (no image uploaded)"
                        } else decision.reason
                        if (prefs.aiVoiceTts) voice.speak(lastReply)
                    }
                } finally {
                    runCatching { bmp.recycle() }
                    busy = false
                    busyFlag.set(false)
                    onStateChanged()
                }
            }
        }
    }

    private fun runInference(prompt: String, task: AiTask, imageBase64: String?) {
        if (!busyFlag.compareAndSet(false, true)) {
            lastStatus = "AI is busy — tap Stop to cancel"
            onStateChanged()
            return
        }
        val myGen = ++runGen
        busy = true
        lastStatus = "Thinking…"
        onStateChanged()
        worker.execute {
            val started = System.currentTimeMillis()
            try {
                val hw = monitor.snapshot(thermalLevel())
                val decision = AiRouter.decide(routeInput(task, hw, hasImage = imageBase64 != null))
                lastBackendSummary = SnapdragonOptimizer.evaluateBackend(hw, 0)
                if (decision.backend == AiBackend.NONE) {
                    lastBackend = AiBackend.NONE.label
                    lastReply = decision.reason
                    lastStatus = "Unavailable"
                    return@execute
                }
                val rawResponse: AiResponse = when (decision.backend) {
                    AiBackend.LOCAL_QWEN -> {
                        lastUsedAtMs = System.currentTimeMillis()
                        val sb = StringBuilder()
                        val out = LocalLlamaBridge.generate(
                            systemPrompt = AiCommandParser.VR_SYSTEM_PROMPT,
                            userPrompt = prompt,
                            maxTokens = 220,
                            onToken = { piece ->
                                sb.append(piece)
                                lastReply = sb.toString()
                                lastBackend = AiBackend.LOCAL_QWEN.label
                                val t = System.currentTimeMillis()
                                if (t - lastTokenEmitAt >= 120L) {
                                    lastTokenEmitAt = t
                                    onStateChanged()
                                }
                            },
                        )
                        val elapsed = System.currentTimeMillis() - started
                        if (out.startsWith("ERROR:")) AiResponse("", AiBackend.LOCAL_QWEN, elapsed, error = out.removePrefix("ERROR:").trim())
                        else AiResponse(out, AiBackend.LOCAL_QWEN, elapsed)
                    }
                    AiBackend.OPENAI, AiBackend.GEMINI -> callCloud(decision.backend, prompt, imageBase64)
                    AiBackend.NONE -> AiResponse("", AiBackend.NONE, 0L, error = decision.reason)
                }

                // Skip local fallback if the user cancelled this request!
                val wasCancelled = cancelledGen == myGen
                val finalResp = if (!wasCancelled && !rawResponse.ok && decision.backend != AiBackend.LOCAL_QWEN && LocalLlamaBridge.isLoaded() && !hw.lowMemory && hw.thermal < ThermalGuard.Level.HOT) {
                    val out = LocalLlamaBridge.generate(AiCommandParser.VR_SYSTEM_PROMPT, prompt, 200)
                    val elapsed = System.currentTimeMillis() - started
                    if (!out.startsWith("ERROR:")) {
                        AiResponse(out, AiBackend.LOCAL_QWEN, elapsed, fallbackNote = "Cloud failed; answered locally")
                    } else rawResponse
                } else rawResponse

                lastBackend = finalResp.backend.label
                if (finalResp.ok) {
                    val (clean, action) = AiCommandParser.extractAction(finalResp.text)
                    val execNote = action?.let { onExecuteCommand(it) }
                    lastReply = buildString {
                        if (clean.isNotEmpty()) append(clean)
                        if (!execNote.isNullOrEmpty()) {
                            if (isNotEmpty()) append('\n')
                            append('[').append(execNote).append(']')
                        }
                    }.ifEmpty { execNote ?: finalResp.text }
                    lastStatus = (finalResp.fallbackNote ?: decision.reason) + " (${finalResp.elapsedMs} ms)"
                    if (prefs.aiVoiceTts) voice.speak(lastReply)
                } else {
                    lastReply = finalResp.error ?: "No response"
                    lastStatus = "Error"
                }
            } finally {
                busy = false
                busyFlag.set(false)
                onStateChanged()
            }
        }
    }

    private fun callCloud(backend: AiBackend, prompt: String, imageBase64: String?): AiResponse = when (backend) {
        AiBackend.OPENAI -> cloud.callOpenAi(
            apiKey = vault.openAiKey,
            model = prefs.aiOpenAiModel,
            systemPrompt = AiCommandParser.VR_SYSTEM_PROMPT,
            userPrompt = prompt,
            imageBase64Jpeg = imageBase64,
        )
        AiBackend.GEMINI -> cloud.callGemini(
            apiKey = vault.geminiKey,
            model = prefs.aiGeminiModel,
            systemPrompt = AiCommandParser.VR_SYSTEM_PROMPT,
            userPrompt = prompt,
            imageBase64Jpeg = imageBase64,
        )
        else -> AiResponse("", backend, 0L, error = "Unsupported cloud backend")
    }

    private fun routeInput(task: AiTask, hw: HardwareProfile, hasImage: Boolean) = AiRouteInput(
        mode = AiMode.fromIndex(prefs.aiMode),
        privateMode = prefs.aiPrivateMode,
        task = task,
        online = monitor.isOnline(),
        localReady = LocalLlamaBridge.isLoaded(),
        hasOpenAiKey = vault.hasOpenAiKey(),
        hasGeminiKey = vault.hasGeminiKey(),
        preferredCloud = CloudProvider.fromIndex(prefs.aiCloudProvider),
        cloudVisionConsent = prefs.aiCloudVisionConsent,
        hasImage = hasImage,
        lowMemoryCritical = hw.lowMemory || hw.availRamMb < SnapdragonOptimizer.UNLOAD_RAM_FLOOR_MB,
        thermalCritical = hw.thermal >= ThermalGuard.Level.HOT,
    )

    fun onPause() {
        voice.stopListening()
        voice.stopSpeaking()
        if (prefs.aiAutoUnload) checkResourceGuard()
    }

    fun close() {
        cancel()
        voice.close()
        worker.execute {
            vision.close()
            LocalLlamaBridge.unloadModel()
        }
        worker.shutdown()
    }

    private companion object {
        const val TAG = "LoomisHybridAI"
    }
}
