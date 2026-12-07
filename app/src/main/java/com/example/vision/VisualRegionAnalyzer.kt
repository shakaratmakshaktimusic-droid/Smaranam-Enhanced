package com.example.vision

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure Kotlin sub-millisecond image region prioritization, blur/sharpness estimation,
 * gender-neutral body-coverage pixel geometry, and per-region incremental change tracking.
 *
 * Designed specifically for:
 *  - Dense thumbnail grids (Google Images, browsers, Pinterest, Reddit) where explicit
 *    thumbnails occupy a small fraction of the display.
 *  - Blurred/low-res previews that sharpen asynchronously after tapping or scrolling.
 *  - Distinguishing bare-chested male upper-body exposure (lower body properly covered)
 *    from full-body/lower-body nudity.
 */
object VisualRegionAnalyzer {

    const val BLURRED_SHARPNESS_THRESHOLD = 11.5f
    const val SHARP_TRANSITION_DELTA = 6.0f
    const val REGION_DHASH_CHANGE_THRESHOLD = 3

    data class PixelRect(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val fromAccessibility: Boolean = false
    ) {
        val width: Int get() = (right - left).coerceAtLeast(0)
        val height: Int get() = (bottom - top).coerceAtLeast(0)
        val area: Long get() = width.toLong() * height.toLong()
    }

    data class BodyCoverageMetrics(
        val overallSkinRatio: Float,
        val upperBodySkinRatio: Float,
        val lowerBodySkinRatio: Float,
        val lowerCoveredRatio: Float,
        val sharpnessScore: Float,
        val isBlurredPreview: Boolean
    )

    data class RegionFingerprint(
        val regionKey: Int,
        val dHash64: Long,
        val sharpnessScore: Float
    )

    /**
     * Stateful per-region change & blur-to-sharp tracker.
     * Ensures a single newly loaded or newly sharpened thumbnail in a dense grid is NEVER
     * skipped even when the full-screen 9x8 global dHash barely changed.
     */
    class PerRegionChangeTracker {
        private var lastPackage: String = ""
        private val lastFingerprints = HashMap<Int, RegionFingerprint>(16)

        fun reset(packageName: String = "") {
            lastPackage = packageName
            lastFingerprints.clear()
        }

        /**
         * Returns true if this region is new, visually changed (dHash distance > threshold),
         * or sharpened significantly from a blurred preview to a clearer image.
         */
        fun hasRegionChangedOrSharpened(
            packageName: String,
            regionKey: Int,
            dHash64: Long,
            sharpnessScore: Float
        ): Boolean {
            if (packageName != lastPackage) {
                reset(packageName)
            }
            val prev = lastFingerprints[regionKey]
            lastFingerprints[regionKey] = RegionFingerprint(regionKey, dHash64, sharpnessScore)
            if (prev == null) return true
            val hashDiff = AdaptiveVisualScheduler.hammingDistance(prev.dHash64, dHash64)
            if (hashDiff > REGION_DHASH_CHANGE_THRESHOLD) return true
            val sharpenedFromBlur = prev.sharpnessScore < BLURRED_SHARPNESS_THRESHOLD &&
                (sharpnessScore - prev.sharpnessScore) >= SHARP_TRANSITION_DELTA
            return sharpenedFromBlur
        }
    }

    /**
     * Builds prioritized candidate crop regions for thumbnail/grid inspection:
     *  - When Accessibility provides real image/thumbnail bounds inside the content viewport,
     *    clips and deduplicates them (filtering tiny icons) and keeps up to [maxRegions]
     *    regions prioritized by prominence and grid diversity.
     *  - When Accessibility cannot expose individual DOM `<img>` bounds (common inside Chrome
     *    composited WebViews), generates an overlapping multi-scale 3x3 grid (9 overlapping
     *    tiles covering small Google Images thumbnails without slicing across tile seams)
     *    so dense grids are scanned far more reliably than a coarse 2x2 split.
     */
    /**
     * Scales physical screen Accessibility bounds into the coordinate space of a downsampled
     * capture bitmap (e.g. 420–512 px short edge from MediaProjection or downsampled takeScreenshot).
     */
    fun scaleRegionsToBitmap(
        regions: List<PixelRect>,
        screenWidth: Int,
        screenHeight: Int,
        bitmapWidth: Int,
        bitmapHeight: Int
    ): List<PixelRect> {
        if (regions.isEmpty() || screenWidth <= 0 || screenHeight <= 0 || bitmapWidth <= 0 || bitmapHeight <= 0) {
            return regions
        }
        if (screenWidth == bitmapWidth && screenHeight == bitmapHeight) {
            return regions
        }
        val sx = bitmapWidth.toFloat() / screenWidth.toFloat()
        val sy = bitmapHeight.toFloat() / screenHeight.toFloat()
        return regions.map { r ->
            PixelRect(
                left = (r.left * sx).toInt().coerceIn(0, bitmapWidth),
                top = (r.top * sy).toInt().coerceIn(0, bitmapHeight),
                right = (r.right * sx).toInt().coerceIn(0, bitmapWidth),
                bottom = (r.bottom * sy).toInt().coerceIn(0, bitmapHeight),
                fromAccessibility = r.fromAccessibility
            )
        }
    }

    fun buildCandidateRegions(
        accessibilityImageRegions: List<PixelRect>,
        contentLeft: Int,
        contentTop: Int,
        contentRight: Int,
        contentBottom: Int,
        maxRegions: Int = 10
    ): List<PixelRect> {
        val contentW = (contentRight - contentLeft).coerceAtLeast(0)
        val contentH = (contentBottom - contentTop).coerceAtLeast(0)
        if (contentW < 48 || contentH < 48 || maxRegions <= 0) return emptyList()

        val minTileW = max(40, (contentW * 0.14f).toInt())
        val minTileH = max(40, (contentH * 0.07f).toInt())
        val fullArea = contentW.toLong() * contentH.toLong()

        val validAccessibility = ArrayList<PixelRect>()
        for (raw in accessibilityImageRegions) {
            val l = raw.left.coerceIn(contentLeft, contentRight)
            val t = raw.top.coerceIn(contentTop, contentBottom)
            val r = raw.right.coerceIn(contentLeft, contentRight)
            val b = raw.bottom.coerceIn(contentTop, contentBottom)
            val w = r - l
            val h = b - t
            if (w < minTileW || h < minTileH) continue
            // Skip regions that essentially duplicate the entire viewport (already scanned in Stage 1)
            if (w.toLong() * h.toLong() >= (fullArea * 0.85).toLong()) continue
            val candidate = PixelRect(l, t, r, b, fromAccessibility = true)
            if (validAccessibility.none { iou(it, candidate) >= 0.70f }) {
                validAccessibility.add(candidate)
            }
        }

        // Build overlapping masonry grid matching Google Images / Chrome / recommended-underneath grids:
        //  - Portrait (phone): 2 columns x 4 overlapping rows (8 tiles) so each left/right card is
        //    cropped intact without splitting down the center gutter, AND lower recommended thumbnails
        //    underneath a safe opened image are ALWAYS covered even when Accessibility exposes only
        //    the single top preview ImageView!
        //  - Landscape (tablet/wide): 3 columns x 2 overlapping rows (6 tiles).
        val isPortrait = contentH >= contentW
        val cols = if (isPortrait) 2 else 3
        val rows = if (isPortrait) 4 else 2
        val stepX = contentW / cols
        val stepY = contentH / rows
        val padX = (stepX * 0.08f).toInt()
        val padY = (stepY * 0.14f).toInt()

        val grid = ArrayList<PixelRect>(cols * rows)
        for (row in 0 until rows) {
            val baseTop = contentTop + row * stepY
            val baseBottom = if (row == rows - 1) contentBottom else contentTop + (row + 1) * stepY
            val t = (baseTop - padY).coerceAtLeast(contentTop)
            val b = (baseBottom + padY).coerceAtMost(contentBottom)
            for (col in 0 until cols) {
                val baseLeft = contentLeft + col * stepX
                val baseRight = if (col == cols - 1) contentRight else contentLeft + (col + 1) * stepX
                val l = (baseLeft - padX).coerceAtLeast(contentLeft)
                val r = (baseRight + padX).coerceAtMost(contentRight)
                if (r - l >= 32 && b - t >= 32) {
                    grid.add(PixelRect(l, t, r, b, fromAccessibility = false))
                }
            }
        }

        if (validAccessibility.isEmpty()) {
            return grid.take(maxRegions)
        }

        // Merge exact Accessibility image regions WITH uncovered masonry grid tiles so that
        // opening a safe image at the top (which exposes 1 Accessibility ImageView) NEVER blinds
        // the scanner to explicit recommended thumbnails sitting underneath it!
        val merged = ArrayList<PixelRect>(maxRegions)
        // Sort Accessibility regions top-to-bottom / area-balanced (not huge-only first)
        for (acc in validAccessibility.sortedByDescending { it.area }) {
            if (merged.size >= maxRegions) break
            merged.add(acc)
        }
        for (tile in grid) {
            if (merged.size >= maxRegions) break
            val alreadyCovered = merged.any { existing -> iou(existing, tile) >= 0.62f }
            if (!alreadyCovered) {
                merged.add(tile)
            }
        }
        return merged.take(maxRegions)
    }

    /**
     * Resolves the true active video surface inside a captured screen bitmap so portrait YouTube /
     * browser watch players do NOT dilute the 16:9 video with 65-70% static comments & UI below.
     *
     * Priority:
     *  1. Explicit [videoPlayerBounds] extracted from Accessibility (scaled to bitmap space) when valid.
     *  2. Portrait YouTube / browser watch-page heuristic (top 16:9 video band y = 3%..39%) when
     *     [isPortraitWatchLayout] is true and bitmap is portrait (`bitmapHeight > bitmapWidth`).
     *  3. Landscape fullscreen (`bitmapWidth > bitmapHeight`): full 0..W x 0..H (zero status-bar crop
     *     clipping heads/faces!).
     *  4. Portrait fullscreen / Shorts / Reels: trimmed content viewport.
     */
    fun resolveEffectiveVideoViewport(
        bitmapWidth: Int,
        bitmapHeight: Int,
        videoPlayerBounds: PixelRect? = null,
        isPortraitWatchLayout: Boolean = false
    ): PixelRect {
        if (bitmapWidth < 32 || bitmapHeight < 32) {
            return PixelRect(0, 0, bitmapWidth.coerceAtLeast(0), bitmapHeight.coerceAtLeast(0))
        }
        if (videoPlayerBounds != null) {
            val l = videoPlayerBounds.left.coerceIn(0, bitmapWidth)
            val t = videoPlayerBounds.top.coerceIn(0, bitmapHeight)
            val r = videoPlayerBounds.right.coerceIn(0, bitmapWidth)
            val b = videoPlayerBounds.bottom.coerceIn(0, bitmapHeight)
            val w = r - l
            val h = b - t
            if (w >= (bitmapWidth * 0.45f).toInt() && h >= (bitmapHeight * 0.16f).toInt()) {
                return PixelRect(l, t, r, b, fromAccessibility = true)
            }
        }
        val isLandscape = bitmapWidth > bitmapHeight
        if (isLandscape) {
            return PixelRect(0, 0, bitmapWidth, bitmapHeight, fromAccessibility = false)
        }
        if (isPortraitWatchLayout) {
            val top = (bitmapHeight * 0.03f).toInt().coerceIn(0, bitmapHeight / 8)
            // Standard 16:9 player in portrait phone occupies width * 9 / 16 (+ slight margin for 4:3/cinema)
            val natural16x9Bottom = top + ((bitmapWidth * 9f) / 16f * 1.12f).toInt()
            val bottom = natural16x9Bottom.coerceIn(
                (bitmapHeight * 0.28f).toInt(),
                (bitmapHeight * 0.44f).toInt()
            ).coerceAtMost(bitmapHeight)
            return PixelRect(0, top, bitmapWidth, bottom, fromAccessibility = false)
        }
        val cropTop = (bitmapHeight * 0.05f).toInt().coerceIn(0, bitmapHeight / 6)
        val cropBottom = (bitmapHeight * 0.94f).toInt().coerceIn(cropTop + 32, bitmapHeight)
        return PixelRect(0, cropTop, bitmapWidth, cropBottom, fromAccessibility = false)
    }

    /**
     * Generates overlapping **aspect-ratio-preserving square focus crops** inside an active video
     * viewport so LiteRT models (224x224 NSFW/Scene & 128x128 BlazeFace) inspect undistorted,
     * full-resolution video subjects instead of squished 16:9 or 9:16 ribbons.
     *
     *  - Landscape / 16:9 video (including portrait YouTube's top video player):
     *      Center square, Left square, Right square, and a zoomed Center-Upper focus square.
     *  - Vertical / 9:16 video (Shorts, Reels, TikTok):
     *      Center square, Upper square, Lower square, and zoomed Center focus square.
     *  - Near-square video:
     *      Center-zoomed crop + upper/lower half focus.
     */
    fun buildVideoPlayerFocusRegions(
        videoViewport: PixelRect,
        maxRegions: Int = 5
    ): List<PixelRect> {
        val w = videoViewport.width
        val h = videoViewport.height
        if (w < 48 || h < 48 || maxRegions <= 0) return emptyList()

        val crops = ArrayList<PixelRect>(maxRegions)
        val aspect = w.toFloat() / h.toFloat()

        when {
            // Wide / 16:9 video (portrait YouTube watch player OR fullscreen landscape video)
            aspect >= 1.18f -> {
                val side = h
                val centerLeft = videoViewport.left + (w - side) / 2
                // 1. Center square (most actions, speakers, couples, kisses happen near center)
                crops.add(PixelRect(centerLeft, videoViewport.top, centerLeft + side, videoViewport.bottom))
                // 2. Left-anchored square
                crops.add(PixelRect(videoViewport.left, videoViewport.top, videoViewport.left + side, videoViewport.bottom))
                // 3. Right-anchored square
                crops.add(PixelRect(videoViewport.right - side, videoViewport.top, videoViewport.right, videoViewport.bottom))
                // 4. Zoomed center-upper focus square (74% height) for medium-shot faces/kissing
                val zoomSide = (side * 0.74f).toInt().coerceAtLeast(48)
                val zLeft = videoViewport.left + (w - zoomSide) / 2
                val zTop = videoViewport.top + ((h - zoomSide) * 0.30f).toInt()
                crops.add(PixelRect(zLeft, zTop, zLeft + zoomSide, (zTop + zoomSide).coerceAtMost(videoViewport.bottom)))
            }
            // Tall / 9:16 video (Shorts, Reels, TikTok)
            aspect <= 0.85f -> {
                val side = w
                val centerTop = videoViewport.top + (h - side) / 2
                // 1. Center square (torso/couple action)
                crops.add(PixelRect(videoViewport.left, centerTop, videoViewport.right, centerTop + side))
                // 2. Upper square (faces/upper body/kissing)
                crops.add(PixelRect(videoViewport.left, videoViewport.top, videoViewport.right, videoViewport.top + side))
                // 3. Lower-middle square
                val lowerTop = (videoViewport.bottom - side).coerceAtLeast(videoViewport.top)
                crops.add(PixelRect(videoViewport.left, lowerTop, videoViewport.right, videoViewport.bottom))
                // 4. Zoomed upper-center square (72% width)
                val zoomSide = (side * 0.72f).toInt().coerceAtLeast(48)
                val zLeft = videoViewport.left + (w - zoomSide) / 2
                val zTop = videoViewport.top + ((h - zoomSide) * 0.34f).toInt()
                crops.add(PixelRect(zLeft, zTop, zLeft + zoomSide, (zTop + zoomSide).coerceAtMost(videoViewport.bottom)))
            }
            // Nearly square video
            else -> {
                val zoomW = (w * 0.74f).toInt().coerceAtLeast(48)
                val zoomH = (h * 0.74f).toInt().coerceAtLeast(48)
                val zLeft = videoViewport.left + (w - zoomW) / 2
                val zTop = videoViewport.top + ((h - zoomH) * 0.35f).toInt()
                crops.add(PixelRect(zLeft, zTop, zLeft + zoomW, (zTop + zoomH).coerceAtMost(videoViewport.bottom)))
            }
        }

        return crops
            .filter { it.width >= 32 && it.height >= 32 }
            .distinctBy { "${it.left},${it.top},${it.right},${it.bottom}" }
            .take(maxRegions)
    }

    /**
     * Sub-millisecond pixel analyzer for a 224x224 (or any WxH) ARGB crop:
     *  - Skin-tone presence in YCbCr color space (robust across diverse human skin tones).
     *  - Upper-body (top 52%) vs lower-body (bottom 48%) skin distribution for distinguishing
     *    bare-chested male upper bodies (properly covered lower body) from lower/full nudity.
     *  - Edge gradient sharpness proxy for detecting blurred/low-resolution previews.
     */
    fun analyzeBodyCoverage(argbPixels: IntArray, width: Int, height: Int): BodyCoverageMetrics {
        if (width < 16 || height < 16 || argbPixels.size < width * height) {
            return BodyCoverageMetrics(0f, 0f, 0f, 1f, 0f, isBlurredPreview = true)
        }

        // Sample on a fast ~32x32 stride (~1,024 samples -> <0.15 ms on mobile CPU)
        val stepX = max(1, width / 32)
        val stepY = max(1, height / 32)
        val midY = (height * 0.52f).toInt()

        var totalSamples = 0
        var totalSkin = 0
        var upperSamples = 0
        var upperSkin = 0
        var lowerSamples = 0
        var lowerSkin = 0

        var gradSum = 0L
        var gradCount = 0

        var y = stepY
        while (y < height - stepY) {
            val rowOffset = y * width
            val prevRowOffset = (y - stepY) * width
            var x = stepX
            while (x < width - stepX) {
                val px = argbPixels[rowOffset + x]
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF

                val isSkin = isYCbCrSkinPixel(r, g, b)
                totalSamples++
                if (isSkin) totalSkin++
                if (y < midY) {
                    upperSamples++
                    if (isSkin) upperSkin++
                } else {
                    lowerSamples++
                    if (isSkin) lowerSkin++
                }

                // Fast horizontal + vertical luma gradient magnitude for blur/sharpness estimation
                val luma = (r * 77 + g * 150 + b * 29) ushr 8
                val leftPx = argbPixels[rowOffset + x - stepX]
                val leftLuma = (((leftPx ushr 16) and 0xFF) * 77 + ((leftPx ushr 8) and 0xFF) * 150 + (leftPx and 0xFF) * 29) ushr 8
                val upPx = argbPixels[prevRowOffset + x]
                val upLuma = (((upPx ushr 16) and 0xFF) * 77 + ((upPx ushr 8) and 0xFF) * 150 + (upPx and 0xFF) * 29) ushr 8
                gradSum += abs(luma - leftLuma) + abs(luma - upLuma)
                gradCount++

                x += stepX
            }
            y += stepY
        }

        val overallSkin = if (totalSamples > 0) totalSkin.toFloat() / totalSamples else 0f
        val upperSkinRatio = if (upperSamples > 0) upperSkin.toFloat() / upperSamples else 0f
        val lowerSkinRatio = if (lowerSamples > 0) lowerSkin.toFloat() / lowerSamples else 0f
        val lowerCovered = (1f - lowerSkinRatio).coerceIn(0f, 1f)
        val sharpness = if (gradCount > 0) gradSum.toFloat() / gradCount else 0f

        return BodyCoverageMetrics(
            overallSkinRatio = overallSkin,
            upperBodySkinRatio = upperSkinRatio,
            lowerBodySkinRatio = lowerSkinRatio,
            lowerCoveredRatio = lowerCovered,
            sharpnessScore = sharpness,
            isBlurredPreview = sharpness < BLURRED_SHARPNESS_THRESHOLD
        )
    }

    /**
     * Fast integer YCbCr skin-tone classifier covering light, olive, brown, and dark skin tones.
     * Used ONLY for region prioritization and upper/lower body coverage geometry — NEVER as a
     * standalone block trigger (neural networks + policy make the actual decision).
     */
    fun isYCbCrSkinPixel(r: Int, g: Int, b: Int): Boolean {
        val y = (77 * r + 150 * g + 29 * b) ushr 8
        if (y < 42 || y > 245) return false
        val cb = 128 + ((-43 * r - 85 * g + 128 * b) shr 8)
        val cr = 128 + ((128 * r - 107 * g - 21 * b) shr 8)
        return cb in 77..129 && cr in 133..176 && r > g && r > b
    }

    private fun iou(a: PixelRect, b: PixelRect): Float {
        val interLeft = max(a.left, b.left)
        val interTop = max(a.top, b.top)
        val interRight = min(a.right, b.right)
        val interBottom = min(a.bottom, b.bottom)
        val interW = (interRight - interLeft).coerceAtLeast(0)
        val interH = (interBottom - interTop).coerceAtLeast(0)
        val interArea = interW.toLong() * interH.toLong()
        if (interArea <= 0L) return 0f
        val union = a.area + b.area - interArea
        return if (union <= 0L) 0f else interArea.toFloat() / union.toFloat()
    }
}
