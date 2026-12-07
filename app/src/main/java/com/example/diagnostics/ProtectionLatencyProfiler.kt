package com.example.diagnostics

/**
 * Privacy-preserving, RAM-only performance & latency profiler for Krishna Smaranam.
 *
 * Stores ONLY bounded numerical timing ring buffers (last 64 samples) and anonymous counters.
 * NEVER stores URLs, queries, screenshots, package history, or personally identifiable data,
 * and NEVER writes to disk or network.
 */
object ProtectionLatencyProfiler {

    private const val RING_CAPACITY = 64

    data class PercentileSummary(
        val sampleCount: Int,
        val p50: Long,
        val p95: Long,
        val max: Long
    )

    data class Snapshot(
        val textSemanticUs: PercentileSummary,
        val visualCaptureMs: PercentileSummary,
        val visualPreprocessMs: PercentileSummary,
        val visualInferenceMs: PercentileSummary,
        val visualEndToEndMs: PercentileSummary,
        val unsafeCacheHits: Long,
        val staticSkips: Long,
        val earlyExitFrames: Long,
        val memoryPressureEvents: Long,
        val lowRamTierActive: Boolean
    )

    private class RingBuffer(private val capacity: Int = RING_CAPACITY) {
        private val samples = LongArray(capacity)
        private var writeIndex = 0
        private var size = 0

        fun add(value: Long) {
            samples[writeIndex] = value.coerceAtLeast(0L)
            writeIndex = (writeIndex + 1) % capacity
            if (size < capacity) size++
        }

        fun summary(): PercentileSummary {
            if (size == 0) return PercentileSummary(0, 0L, 0L, 0L)
            val copy = LongArray(size)
            for (i in 0 until size) {
                copy[i] = samples[i]
            }
            copy.sort()
            val p50Idx = ((size - 1) * 0.50).toInt().coerceIn(0, size - 1)
            val p95Idx = ((size - 1) * 0.95).toInt().coerceIn(0, size - 1)
            return PercentileSummary(
                sampleCount = size,
                p50 = copy[p50Idx],
                p95 = copy[p95Idx],
                max = copy[size - 1]
            )
        }

        fun reset() {
            writeIndex = 0
            size = 0
        }
    }

    private val lock = Any()
    private val textSemanticUs = RingBuffer()
    private val visualCaptureMs = RingBuffer()
    private val visualPreprocessMs = RingBuffer()
    private val visualInferenceMs = RingBuffer()
    private val visualEndToEndMs = RingBuffer()

    private var unsafeCacheHits: Long = 0L
    private var staticSkips: Long = 0L
    private var earlyExitFrames: Long = 0L
    private var memoryPressureEvents: Long = 0L
    private var lowRamTierActive: Boolean = false

    fun setLowRamTierActive(active: Boolean) {
        synchronized(lock) {
            lowRamTierActive = active
        }
    }

    fun recordTextSemanticUs(elapsedMicros: Long) {
        synchronized(lock) {
            textSemanticUs.add(elapsedMicros)
        }
    }

    fun recordVisualFrame(
        captureMs: Long,
        preprocessMs: Long,
        inferenceMs: Long,
        endToEndMs: Long,
        earlyExited: Boolean
    ) {
        synchronized(lock) {
            if (captureMs > 0L) visualCaptureMs.add(captureMs)
            visualPreprocessMs.add(preprocessMs)
            visualInferenceMs.add(inferenceMs)
            visualEndToEndMs.add(endToEndMs)
            if (earlyExited) earlyExitFrames++
        }
    }

    fun recordUnsafeCacheHit() {
        synchronized(lock) {
            unsafeCacheHits++
        }
    }

    fun recordStaticSkip() {
        synchronized(lock) {
            staticSkips++
        }
    }

    fun recordMemoryPressureEvent() {
        synchronized(lock) {
            memoryPressureEvents++
        }
    }

    fun snapshot(): Snapshot = synchronized(lock) {
        Snapshot(
            textSemanticUs = textSemanticUs.summary(),
            visualCaptureMs = visualCaptureMs.summary(),
            visualPreprocessMs = visualPreprocessMs.summary(),
            visualInferenceMs = visualInferenceMs.summary(),
            visualEndToEndMs = visualEndToEndMs.summary(),
            unsafeCacheHits = unsafeCacheHits,
            staticSkips = staticSkips,
            earlyExitFrames = earlyExitFrames,
            memoryPressureEvents = memoryPressureEvents,
            lowRamTierActive = lowRamTierActive
        )
    }

    fun reset() {
        synchronized(lock) {
            textSemanticUs.reset()
            visualCaptureMs.reset()
            visualPreprocessMs.reset()
            visualInferenceMs.reset()
            visualEndToEndMs.reset()
            unsafeCacheHits = 0L
            staticSkips = 0L
            earlyExitFrames = 0L
            memoryPressureEvents = 0L
        }
    }
}
