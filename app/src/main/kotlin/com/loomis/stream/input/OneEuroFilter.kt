package com.loomis.stream.input

import kotlin.math.PI
import kotlin.math.abs

/**
 * Classic One Euro adaptive low-pass filter (Casiez et al., CHI 2012).
 * Smooths hand/controller jitter when moving slowly while remaining crisp and low-latency during fast motion.
 * Pure Kotlin with zero allocations per sample.
 */
class OneEuroFilter(
    var minCutoff: Float = DEFAULT_MIN_CUTOFF,
    var beta: Float = DEFAULT_BETA,
    var dCutoff: Float = DEFAULT_D_CUTOFF,
) {
    private var initialized = false
    private var prevX = 0f
    private var prevDx = 0f

    fun configure(minCutoff: Float, beta: Float, dCutoff: Float = DEFAULT_D_CUTOFF) {
        this.minCutoff = minCutoff.coerceIn(0.1f, 20f)
        this.beta = beta.coerceIn(0f, 5f)
        this.dCutoff = dCutoff.coerceIn(0.2f, 20f)
    }

    fun reset() {
        initialized = false
        prevX = 0f
        prevDx = 0f
    }

    fun filter(value: Float, dtSec: Float): Float {
        if (!value.isFinite()) return if (initialized) prevX else 0f
        if (!initialized) {
            initialized = true
            prevX = value
            prevDx = 0f
            return value
        }
        val dt = dtSec.coerceIn(0.001f, 0.25f)
        val rawDx = (value - prevX) / dt
        val aD = alpha(dCutoff, dt)
        val dx = prevDx + aD * (rawDx - prevDx)
        val cutoff = (minCutoff + beta * abs(dx)).coerceIn(0.1f, 120f)
        val a = alpha(cutoff, dt)
        val out = prevX + a * (value - prevX)
        prevX = out
        prevDx = dx
        return out
    }

    val lastValue: Float get() = prevX
    val isReady: Boolean get() = initialized

    companion object {
        const val DEFAULT_MIN_CUTOFF = 1.6f
        const val DEFAULT_BETA = 0.35f
        const val DEFAULT_D_CUTOFF = 1.0f

        private fun alpha(cutoffHz: Float, dt: Float): Float {
            val tau = 1f / (2f * PI.toFloat() * cutoffHz)
            return 1f / (1f + tau / dt)
        }
    }
}

/** 2D One Euro filter for pointer rays, fingertips, or analog stick aiming. Zero allocations per frame. */
class OneEuroFilter2D(
    minCutoff: Float = OneEuroFilter.DEFAULT_MIN_CUTOFF,
    beta: Float = OneEuroFilter.DEFAULT_BETA,
    dCutoff: Float = OneEuroFilter.DEFAULT_D_CUTOFF,
) {
    private val fx = OneEuroFilter(minCutoff, beta, dCutoff)
    private val fy = OneEuroFilter(minCutoff, beta, dCutoff)

    fun configure(minCutoff: Float, beta: Float, dCutoff: Float = OneEuroFilter.DEFAULT_D_CUTOFF) {
        fx.configure(minCutoff, beta, dCutoff)
        fy.configure(minCutoff, beta, dCutoff)
    }

    fun reset() {
        fx.reset()
        fy.reset()
    }

    fun filter(x: Float, y: Float, dtSec: Float, out: FloatArray, offset: Int = 0) {
        out[offset] = fx.filter(x, dtSec)
        out[offset + 1] = fy.filter(y, dtSec)
    }

    fun snap(x: Float, y: Float) {
        fx.reset(); fy.reset()
        fx.filter(x, 0.016f)
        fy.filter(y, 0.016f)
    }
}
