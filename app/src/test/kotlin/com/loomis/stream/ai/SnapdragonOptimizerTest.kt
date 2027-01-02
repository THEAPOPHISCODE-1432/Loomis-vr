package com.loomis.stream.ai

import com.loomis.stream.ThermalGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapdragonOptimizerTest {
    private fun hw(
        soc: String = "SM8550",
        totalRam: Long = 8192L,
        availRam: Long = 3200L,
        cores: Int = 8,
        lowMem: Boolean = false,
        qnn: Boolean = true,
        vulkan: Boolean = true,
        gpuBuilt: Boolean = false,
        thermal: ThermalGuard.Level = ThermalGuard.Level.COOL,
    ) = HardwareProfile(soc, totalRam, availRam, cores, lowMem, qnn, vulkan, true, gpuBuilt, thermal)

    @Test fun tunesForSnapdragon8GbRam() {
        val device = hw()
        assertTrue(device.isSnapdragon)
        assertEquals(RamTier.TARGET_8GB, device.ramTier)
        val plan = SnapdragonOptimizer.plan(device, requestedCtx = 4096, requestedThreads = 8)
        assertTrue(plan.allowed)
        assertEquals(2048, plan.nCtx)
        assertEquals(4, plan.nThreads)
        assertEquals(0, plan.nGpuLayers)
        assertTrue(plan.backendSummary.contains("QNN") || plan.backendSummary.contains("NEON"))
    }

    @Test fun blocksOnLowRamOrHighHeat() {
        assertFalse(SnapdragonOptimizer.plan(hw(availRam = 900L)).allowed)
        assertFalse(SnapdragonOptimizer.plan(hw(thermal = ThermalGuard.Level.HOT)).allowed)
        assertTrue(SnapdragonOptimizer.shouldUnload(hw(availRam = 950L), idleSeconds = 10L, autoUnloadEnabled = false))
        assertTrue(SnapdragonOptimizer.shouldUnload(hw(), idleSeconds = 400L, autoUnloadEnabled = true))
        assertFalse(SnapdragonOptimizer.shouldUnload(hw(), idleSeconds = 30L, autoUnloadEnabled = true))
    }

    @Test fun enablesGpuLayersOnlyWhenCompiledAndCool() {
        val coolGpu = SnapdragonOptimizer.plan(hw(gpuBuilt = true, thermal = ThermalGuard.Level.COOL))
        assertTrue(coolGpu.nGpuLayers > 0)
        val warmGpu = SnapdragonOptimizer.plan(hw(gpuBuilt = true, thermal = ThermalGuard.Level.WARM))
        assertEquals(0, warmGpu.nGpuLayers)
        assertEquals(1024, warmGpu.nCtx)
    }
}
