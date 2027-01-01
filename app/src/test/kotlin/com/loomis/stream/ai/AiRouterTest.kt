package com.loomis.stream.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRouterTest {
    private fun base(
        mode: AiMode = AiMode.AUTO,
        privateMode: Boolean = false,
        task: AiTask = AiTask.CHAT,
        online: Boolean = true,
        localReady: Boolean = true,
        hasOpenAiKey: Boolean = true,
        hasGeminiKey: Boolean = true,
        preferredCloud: CloudProvider = CloudProvider.GEMINI,
        cloudVisionConsent: Boolean = false,
        hasImage: Boolean = false,
        lowMemoryCritical: Boolean = false,
        thermalCritical: Boolean = false,
    ) = AiRouter.decide(
        AiRouteInput(
            mode, privateMode, task, online, localReady, hasOpenAiKey, hasGeminiKey,
            preferredCloud, cloudVisionConsent, hasImage, lowMemoryCritical, thermalCritical,
        ),
    )

    @Test fun privateModeAlwaysBlocksCloud() {
        val d = base(mode = AiMode.CLOUD, privateMode = true, task = AiTask.VISION, hasImage = true, cloudVisionConsent = true)
        assertEquals(AiBackend.LOCAL_QWEN, d.backend)
        assertFalse(d.allowCloudUpload)

        val d2 = base(mode = AiMode.CLOUD, privateMode = true, localReady = false)
        assertEquals(AiBackend.NONE, d2.backend)
        assertFalse(d2.allowCloudUpload)
    }

    @Test fun autoModeUsesLocalForChatAndCloudForReasoningWhenOnline() {
        assertEquals(AiBackend.LOCAL_QWEN, base(task = AiTask.CHAT).backend)
        assertEquals(AiBackend.LOCAL_QWEN, base(task = AiTask.VOICE_COMMAND).backend)
        assertEquals(AiBackend.GEMINI, base(task = AiTask.REASONING).backend)
        assertEquals(AiBackend.OPENAI, base(task = AiTask.TRANSLATION, preferredCloud = CloudProvider.OPENAI).backend)
    }

    @Test fun fallsBackToOfflineWithoutInternet() {
        val d = base(mode = AiMode.CLOUD, online = false, localReady = true)
        assertEquals(AiBackend.LOCAL_QWEN, d.backend)
        assertFalse(d.allowCloudUpload)
    }

    @Test fun blocksCloudImageUploadWithoutConsent() {
        val d = base(mode = AiMode.CLOUD, task = AiTask.VISION, hasImage = true, cloudVisionConsent = false, localReady = false)
        assertEquals(AiBackend.NONE, d.backend)
        assertFalse(d.allowCloudUpload)

        val allowed = base(mode = AiMode.AUTO, task = AiTask.VISION, hasImage = true, cloudVisionConsent = true)
        assertEquals(AiBackend.GEMINI, allowed.backend)
        assertTrue(allowed.allowCloudUpload)
    }

    @Test fun thermalAndLowRamBlockLocalModelAndFallbackToCloudIfAllowed() {
        val d = base(mode = AiMode.AUTO, thermalCritical = true, online = true, hasGeminiKey = true)
        assertEquals(AiBackend.GEMINI, d.backend)

        val dOffline = base(mode = AiMode.OFFLINE, lowMemoryCritical = true)
        assertEquals(AiBackend.NONE, dOffline.backend)
    }
}
