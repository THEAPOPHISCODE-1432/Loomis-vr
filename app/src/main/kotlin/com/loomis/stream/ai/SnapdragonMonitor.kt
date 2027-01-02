package com.loomis.stream.ai

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.loomis.stream.ThermalGuard

/** Reads live RAM, SoC, connectivity, thermal level, and native backend probes on Android 13+. */
class SnapdragonMonitor(private val context: Context) {
    private val am = context.getSystemService(ActivityManager::class.java)
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    @Volatile private var cachedProbe: LocalLlamaBridge.BackendProbe? = null

    /** Call off the main/GL thread to populate native Vulkan/OpenCL/QNN probe without stalling rendering. */
    fun warmProbe(): LocalLlamaBridge.BackendProbe =
        LocalLlamaBridge.probeBackend().also { cachedProbe = it }

    fun snapshot(thermalLevel: ThermalGuard.Level, allowProbe: Boolean = false): HardwareProfile {
        val mem = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mem)
        val probe = cachedProbe ?: if (allowProbe) warmProbe() else LocalLlamaBridge.BackendProbe()
        val soc = buildString {
            append(Build.SOC_MODEL)
            if (Build.HARDWARE.isNotBlank() && !Build.SOC_MODEL.contains(Build.HARDWARE, true)) {
                append(' ').append(Build.HARDWARE)
            }
        }.trim()
        return HardwareProfile(
            socName = soc.ifEmpty { Build.HARDWARE },
            totalRamMb = mem.totalMem / (1024L * 1024L),
            availRamMb = mem.availMem / (1024L * 1024L),
            cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
            lowMemory = mem.lowMemory,
            hasQnnHtp = probe.hasQnnHtp,
            hasVulkan = probe.hasVulkan,
            hasOpenCl = probe.hasOpenCl,
            gpuOffloadBuilt = probe.gpuOffloadBuilt,
            thermal = thermalLevel,
        )
    }

    fun isOnline(): Boolean {
        val net = cm?.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun formatSummary(thermalLevel: ThermalGuard.Level): String {
        val hw = snapshot(thermalLevel)
        val chip = if (hw.isSnapdragon) "Snapdragon (${hw.socName})" else hw.socName
        val backend = SnapdragonOptimizer.evaluateBackend(hw, 0)
        return "$chip · RAM ${hw.availRamMb}/${hw.totalRamMb} MB free (${hw.ramTier.label}) · ${hw.cpuCores} cores · $backend"
    }
}
