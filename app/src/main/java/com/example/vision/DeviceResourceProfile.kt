package com.example.vision

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.SystemClock

/**
 * Hardware-aware resource tiering for Krishna Smaranam.
 *
 * Explicitly tuned for two real-world hardware envelopes:
 *  - **Minimum target (3 GB RAM / 32 GB storage)**: Accounts for Android OS + background apps
 *    leaving ~150–256 MB available to our process. Skips LiteRT GPU delegate (saving ~30–60 MB
 *    native shader/arena overhead), uses 2-thread INT8 CPU, caps region scans at 4 tiles,
 *    immediately unloads Stage 2/3 after escalated runs, uses a 30s idle timeout, and throttles
 *    model reloads briefly during `TRIM_MEMORY_RUNNING_LOW/CRITICAL` while keeping 100% of URL,
 *    OTT/piracy, YouTube, and semantic text guards continuously active.
 *  - **High-RAM target (e.g. Vivo T4x, 8 GB RAM)**: Enables GPU delegate (with 3–4 thread CPU
 *    fallback), up to 6 tiles per frame, 45s idle timeout, and multi-tile BlazeFace scanning.
 */
enum class DeviceMemoryTier {
    LOW_RAM_3GB,
    MID_RANGE_4_TO_6GB,
    HIGH_RAM_8GB_PLUS
}

data class ResourceBudgetConfig(
    val tier: DeviceMemoryTier,
    val totalRamMb: Long,
    val isLowRamDevice: Boolean,
    val preferGpuDelegate: Boolean,
    val cpuThreads: Int,
    val maxTilesPerFrame: Int,
    val maxBlazeFaceTilesPerFrame: Int,
    val maxSceneContextTilesPerFrame: Int,
    val unloadSecondaryModelsAfterFrame: Boolean,
    val idleUnloadMs: Long,
    val captureShortEdgePx: Int
)

class DeviceResourceProfile(
    private val initialBudget: ResourceBudgetConfig
) {
    @Volatile
    private var lowMemoryCooldownUntilElapsedMs: Long = 0L

    val budget: ResourceBudgetConfig get() = initialBudget

    fun isInLowMemoryCooldown(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Boolean {
        return nowElapsedMs < lowMemoryCooldownUntilElapsedMs
    }

    /**
     * Records an OS memory-trim callback. During critical memory pressure, enters a short
     * cooldown for secondary/heavy ML reloads to avoid OOM/reload thrashing while preserving
     * deterministic text, semantic, URL, OTT, and YouTube guards with zero interruption.
     */
    fun onTrimMemory(
        level: Int,
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): Boolean {
        @Suppress("DEPRECATION")
        val isSevere = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        @Suppress("DEPRECATION")
        val shouldUnload = isSevere || level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        if (isSevere) {
            val cooldownMs = if (initialBudget.tier == DeviceMemoryTier.LOW_RAM_3GB) 20_000L else 10_000L
            lowMemoryCooldownUntilElapsedMs = maxOf(lowMemoryCooldownUntilElapsedMs, nowElapsedMs + cooldownMs)
        }
        return shouldUnload
    }

    fun clearCooldown() {
        lowMemoryCooldownUntilElapsedMs = 0L
    }

    companion object {
        private const val BYTES_PER_MB = 1024L * 1024L

        fun detect(context: Context): DeviceResourceProfile {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            val totalRamMb = if (am != null) {
                runCatching {
                    am.getMemoryInfo(memInfo)
                    memInfo.totalMem / BYTES_PER_MB
                }.getOrDefault(4096L)
            } else {
                4096L
            }
            val isLowRam = am?.isLowRamDevice == true
            val cpus = Runtime.getRuntime().availableProcessors().coerceAtLeast(2)
            return DeviceResourceProfile(computeBudget(totalRamMb, isLowRam, cpus))
        }

        fun computeBudget(
            totalRamMb: Long,
            isLowRamDevice: Boolean,
            cpuCores: Int = 4
        ): ResourceBudgetConfig {
            val tier = when {
                isLowRamDevice || totalRamMb <= 3_584L -> DeviceMemoryTier.LOW_RAM_3GB
                totalRamMb < 6_144L -> DeviceMemoryTier.MID_RANGE_4_TO_6GB
                else -> DeviceMemoryTier.HIGH_RAM_8GB_PLUS
            }
            return when (tier) {
                DeviceMemoryTier.LOW_RAM_3GB -> ResourceBudgetConfig(
                    tier = tier,
                    totalRamMb = totalRamMb,
                    isLowRamDevice = isLowRamDevice,
                    preferGpuDelegate = false,
                    cpuThreads = cpuCores.coerceIn(2, 2),
                    maxTilesPerFrame = 6,
                    maxBlazeFaceTilesPerFrame = 2,
                    maxSceneContextTilesPerFrame = 1,
                    unloadSecondaryModelsAfterFrame = true,
                    idleUnloadMs = 30_000L,
                    captureShortEdgePx = 448
                )

                DeviceMemoryTier.MID_RANGE_4_TO_6GB -> ResourceBudgetConfig(
                    tier = tier,
                    totalRamMb = totalRamMb,
                    isLowRamDevice = isLowRamDevice,
                    preferGpuDelegate = true,
                    cpuThreads = cpuCores.coerceIn(2, 3),
                    maxTilesPerFrame = 8,
                    maxBlazeFaceTilesPerFrame = 3,
                    maxSceneContextTilesPerFrame = 2,
                    unloadSecondaryModelsAfterFrame = false,
                    idleUnloadMs = 35_000L,
                    captureShortEdgePx = 480
                )

                DeviceMemoryTier.HIGH_RAM_8GB_PLUS -> ResourceBudgetConfig(
                    tier = tier,
                    totalRamMb = totalRamMb,
                    isLowRamDevice = isLowRamDevice,
                    preferGpuDelegate = true,
                    cpuThreads = cpuCores.coerceIn(3, 4),
                    maxTilesPerFrame = 10,
                    maxBlazeFaceTilesPerFrame = 4,
                    maxSceneContextTilesPerFrame = 2,
                    unloadSecondaryModelsAfterFrame = false,
                    idleUnloadMs = 45_000L,
                    captureShortEdgePx = 540
                )
            }
        }
    }
}
