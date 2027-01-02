package com.loomis.stream.ai

import com.loomis.stream.ThermalGuard

/**
 * Pure-Kotlin Snapdragon & 8 GB RAM optimization policy engine.
 * Prioritizes 60 Hz VR smoothness: reserves CPU/RAM headroom for ARCore, MediaPipe, and OpenGL ES.
 */
enum class RamTier(val label: String) {
    LOW("Low (<6 GB)"),
    TARGET_8GB("8 GB target"),
    HIGH("High (>10 GB)"),
}

data class HardwareProfile(
    val socName: String,
    val totalRamMb: Long,
    val availRamMb: Long,
    val cpuCores: Int,
    val lowMemory: Boolean,
    val hasQnnHtp: Boolean,
    val hasVulkan: Boolean,
    val hasOpenCl: Boolean,
    val gpuOffloadBuilt: Boolean,
    val thermal: ThermalGuard.Level,
) {
    val isSnapdragon: Boolean
        get() {
            val s = socName.lowercase()
            return "sm" in s || "qcom" in s || "qualcomm" in s || "snapdragon" in s || "sdm" in s || "kona" in s || "lahaina" in s || "taro" in s || "kalama" in s || "pineapple" in s
        }

    val ramTier: RamTier
        get() = when {
            totalRamMb < 6000L -> RamTier.LOW
            totalRamMb <= 10500L -> RamTier.TARGET_8GB
            else -> RamTier.HIGH
        }
}

data class ModelLoadPlan(
    val allowed: Boolean,
    val nCtx: Int,
    val nThreads: Int,
    val nGpuLayers: Int,
    val useMmap: Boolean,
    val backendSummary: String,
    val denyReason: String? = null,
)

object SnapdragonOptimizer {
    /** Minimum free RAM required before loading Qwen3 1.7B Q4_K_M (~1.1 GB weights + KV cache). */
    const val MIN_LOAD_AVAIL_RAM_MB = 1800L
    /** Free RAM floor while loaded: below this, dynamically unload Qwen3 to keep VR stable. */
    const val UNLOAD_RAM_FLOOR_MB = 1100L
    /** Auto-unload after idle seconds on <=8 GB phones. */
    const val IDLE_UNLOAD_SECONDS_8GB = 300L

    fun plan(
        hw: HardwareProfile,
        requestedCtx: Int = 2048,
        requestedThreads: Int = 4,
        preferGpuOffload: Boolean = true,
        modelSizeBytes: Long = 0L,
    ): ModelLoadPlan {
        if (hw.thermal >= ThermalGuard.Level.HOT) {
            return ModelLoadPlan(
                allowed = false,
                nCtx = 1024,
                nThreads = 2,
                nGpuLayers = 0,
                useMmap = true,
                backendSummary = "Paused (thermal ${hw.thermal.name})",
                denyReason = "Phone is warm (${hw.thermal.name}): local AI paused to keep VR cool",
            )
        }
        val minRamMb = if (modelSizeBytes in 1L..650_000_000L) {
            maxOf(900L, (modelSizeBytes / (1024L * 1024L)) + 520L)
        } else {
            MIN_LOAD_AVAIL_RAM_MB
        }
        val modelLabel = if (modelSizeBytes in 1L..650_000_000L) "Qwen3 0.6B" else "local Qwen3"
        if (hw.lowMemory || hw.availRamMb < minRamMb) {
            return ModelLoadPlan(
                allowed = false,
                nCtx = 1024,
                nThreads = 2,
                nGpuLayers = 0,
                useMmap = true,
                backendSummary = "Blocked (low RAM: ${hw.availRamMb} MB free)",
                denyReason = "Need at least $minRamMb MB free RAM to load $modelLabel (${hw.availRamMb} MB free)",
            )
        }

        // Reserve at least half the cores / big-core headroom for GL 60 Hz, ARCore, and MediaPipe.
        val maxSafeThreads = when (hw.ramTier) {
            RamTier.LOW -> 2
            RamTier.TARGET_8GB -> (hw.cpuCores / 2).coerceIn(2, 4)
            RamTier.HIGH -> (hw.cpuCores / 2).coerceIn(3, 6)
        }
        val threads = requestedThreads.coerceIn(1, maxSafeThreads)

        // Cap context on 8 GB phones when warm to keep KV cache tight.
        val maxCtx = when {
            hw.thermal == ThermalGuard.Level.WARM -> 1024
            hw.ramTier == RamTier.LOW -> 1024
            hw.ramTier == RamTier.TARGET_8GB -> 2048
            else -> 4096
        }
        val ctx = requestedCtx.coerceIn(512, maxCtx)

        val gpuLayers = if (preferGpuOffload && hw.gpuOffloadBuilt && hw.thermal == ThermalGuard.Level.COOL) 28 else 0
        val backend = evaluateBackend(hw, gpuLayers)
        return ModelLoadPlan(true, ctx, threads, gpuLayers, useMmap = true, backendSummary = backend)
    }

    fun evaluateBackend(hw: HardwareProfile, activeGpuLayers: Int = 0): String = when {
        activeGpuLayers > 0 && hw.gpuOffloadBuilt -> "GPU offload (Vulkan/Adreno) + ARM64 CPU"
        hw.hasQnnHtp -> "CPU ARM64 NEON (Hexagon NPU/QNN probed; CPU fallback active in llama.cpp v1.3.0)"
        hw.hasVulkan -> "CPU ARM64 NEON (Vulkan detected; GPU offload disabled in CPU build)"
        else -> "CPU ARM64 NEON fallback"
    }

    fun shouldUnload(
        hw: HardwareProfile,
        idleSeconds: Long,
        autoUnloadEnabled: Boolean,
    ): Boolean {
        if (hw.thermal >= ThermalGuard.Level.HOT) return true
        if (hw.lowMemory || hw.availRamMb < UNLOAD_RAM_FLOOR_MB) return true
        if (autoUnloadEnabled && hw.ramTier != RamTier.HIGH && idleSeconds >= IDLE_UNLOAD_SECONDS_8GB) return true
        return false
    }
}
