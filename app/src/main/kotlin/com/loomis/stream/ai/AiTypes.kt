package com.loomis.stream.ai

/**
 * Pure-Kotlin Hybrid AI routing types and decision policy.
 * Zero Android dependencies so every privacy, fallback, and resource-guard rule is unit-tested.
 */
enum class AiMode(val label: String) {
    AUTO("Auto"),
    OFFLINE("Offline"),
    CLOUD("Cloud");

    companion object {
        fun fromIndex(i: Int): AiMode = entries.getOrElse(i) { AUTO }
    }
}

enum class CloudProvider(val label: String) {
    OPENAI("OpenAI"),
    GEMINI("Gemini");

    companion object {
        fun fromIndex(i: Int): CloudProvider = entries.getOrElse(i) { GEMINI }
    }
}

enum class AiBackend(val label: String) {
    LOCAL_QWEN("Qwen3 1.7B (Offline)"),
    OPENAI("OpenAI (Cloud)"),
    GEMINI("Gemini (Cloud)"),
    NONE("Unavailable"),
}

enum class AiTask {
    CHAT,
    VOICE_COMMAND,
    REASONING,
    TRANSLATION,
    VISION,
    OCR,
}

data class AiRouteInput(
    val mode: AiMode,
    val privateMode: Boolean,
    val task: AiTask,
    val online: Boolean,
    val localReady: Boolean,
    val hasOpenAiKey: Boolean,
    val hasGeminiKey: Boolean,
    val preferredCloud: CloudProvider,
    val cloudVisionConsent: Boolean,
    val hasImage: Boolean = false,
    val lowMemoryCritical: Boolean = false,
    val thermalCritical: Boolean = false,
)

data class AiRouteDecision(
    val backend: AiBackend,
    val reason: String,
    val allowCloudUpload: Boolean = false,
)

data class AiResponse(
    val text: String,
    val backend: AiBackend,
    val elapsedMs: Long,
    val error: String? = null,
    val fallbackNote: String? = null,
) {
    val ok get() = error == null && text.isNotBlank()
}

object AiRouter {
    fun decide(i: AiRouteInput): AiRouteDecision {
        val cloudBackend = pickCloud(i.preferredCloud, i.hasOpenAiKey, i.hasGeminiKey)
        val cloudAllowedByPrivacy = !i.privateMode && (!i.hasImage || i.cloudVisionConsent)
        val canUseCloud = i.online && cloudAllowedByPrivacy && cloudBackend != AiBackend.NONE
        val canUseLocal = i.localReady && !i.lowMemoryCritical && !i.thermalCritical

        // Private mode hard-blocks every cloud path regardless of requested mode.
        if (i.privateMode) {
            return if (canUseLocal) {
                AiRouteDecision(AiBackend.LOCAL_QWEN, "Private mode: staying completely offline", false)
            } else {
                val why = when {
                    i.thermalCritical -> "Private mode blocked cloud and phone is too hot for local AI"
                    i.lowMemoryCritical -> "Private mode blocked cloud and free RAM is critically low"
                    else -> "Private mode is on, and no local Qwen3 GGUF model is loaded"
                }
                AiRouteDecision(AiBackend.NONE, why, false)
            }
        }

        return when (i.mode) {
            AiMode.OFFLINE -> {
                if (canUseLocal) AiRouteDecision(AiBackend.LOCAL_QWEN, "Offline mode", false)
                else AiRouteDecision(AiBackend.NONE, offlineUnavailableReason(i), false)
            }
            AiMode.CLOUD -> {
                if (canUseCloud) {
                    AiRouteDecision(cloudBackend, "Cloud mode", allowCloudUpload = i.hasImage && i.cloudVisionConsent)
                } else if (i.hasImage && !i.cloudVisionConsent) {
                    if (canUseLocal) AiRouteDecision(AiBackend.LOCAL_QWEN, "Cloud image consent is off; using offline processing", false)
                    else AiRouteDecision(AiBackend.NONE, "Enable cloud camera consent in AI settings to upload images", false)
                } else if (canUseLocal) {
                    AiRouteDecision(
                        AiBackend.LOCAL_QWEN,
                        if (!i.online) "No internet — fell back to offline Qwen3" else "No cloud API key — fell back to offline Qwen3",
                        false,
                    )
                } else {
                    AiRouteDecision(AiBackend.NONE, if (!i.online) "No internet and no local model loaded" else "No cloud API key set and no local model loaded", false)
                }
            }
            AiMode.AUTO -> {
                val preferCloud = i.task == AiTask.REASONING || i.task == AiTask.TRANSLATION || (i.task == AiTask.VISION && i.hasImage)
                if (preferCloud && canUseCloud) {
                    AiRouteDecision(cloudBackend, "Auto: cloud selected for ${i.task.name.lowercase()}", allowCloudUpload = i.hasImage && i.cloudVisionConsent)
                } else if (canUseLocal && i.task != AiTask.VISION) {
                    AiRouteDecision(AiBackend.LOCAL_QWEN, "Auto: local Qwen3 selected (fast & private)", false)
                } else if (canUseCloud) {
                    AiRouteDecision(
                        cloudBackend,
                        if (!canUseLocal) "Auto: cloud fallback (local model unavailable/constrained)" else "Auto: cloud selected",
                        allowCloudUpload = i.hasImage && i.cloudVisionConsent,
                    )
                } else if (canUseLocal) {
                    AiRouteDecision(AiBackend.LOCAL_QWEN, "Auto: offline fallback", false)
                } else {
                    AiRouteDecision(AiBackend.NONE, if (!i.online) offlineUnavailableReason(i) else "Load a local Qwen3 GGUF model or add an OpenAI/Gemini API key", false)
                }
            }
        }
    }

    private fun pickCloud(preferred: CloudProvider, hasOpenAi: Boolean, hasGemini: Boolean): AiBackend = when (preferred) {
        CloudProvider.OPENAI -> when {
            hasOpenAi -> AiBackend.OPENAI
            hasGemini -> AiBackend.GEMINI
            else -> AiBackend.NONE
        }
        CloudProvider.GEMINI -> when {
            hasGemini -> AiBackend.GEMINI
            hasOpenAi -> AiBackend.OPENAI
            else -> AiBackend.NONE
        }
    }

    private fun offlineUnavailableReason(i: AiRouteInput): String = when {
        i.thermalCritical -> "Phone is too hot to run local AI"
        i.lowMemoryCritical -> "Free RAM too low to run local AI"
        else -> "No local Qwen3 1.7B GGUF model loaded"
    }
}
