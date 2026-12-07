package com.example.vision

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Pure Kotlin BlazeFace Short-Range (128x128, 896 anchors) SSD decoder and
 * multi-face geometric interaction analyzer for kissing and close romantic intimacy.
 *
 * Output tensor contract (MediaPipe blaze_face_short_range.tflite):
 * - regressors: [1, 896, 16] = [cx, cy, w, h, rightEyeX, rightEyeY, leftEyeX, leftEyeY,
 *   noseX, noseY, mouthX, mouthY, rightEarX, rightEarY, leftEarX, leftEarY] (in 128px space)
 * - classificators: [1, 896, 1] = raw face logits
 */
object BlazeFaceDecoder {

    const val INPUT_SIZE = 128
    const val ANCHOR_COUNT = 896
    const val REGRESSOR_STRIDE = 16

    data class Anchor(val xCenter: Float, val yCenter: Float)

    data class FacePoint(val x: Float, val y: Float)

    data class DetectedFace(
        val score: Float,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val rightEye: FacePoint,
        val leftEye: FacePoint,
        val nose: FacePoint,
        val mouth: FacePoint,
        val rightEar: FacePoint,
        val leftEar: FacePoint
    ) {
        val width: Float get() = max(0.001f, right - left)
        val height: Float get() = max(0.001f, bottom - top)
        val size: Float get() = max(width, height)
        val centerX: Float get() = (left + right) * 0.5f
        val centerY: Float get() = (top + bottom) * 0.5f
    }

    data class FaceInteractionScores(
        val kissingGeometryScore: Float = 0f,
        val intimateProximityScore: Float = 0f,
        val hasLipContact: Boolean = false,
        val faceCount: Int = 0
    )

    val anchors: List<Anchor> by lazy { generateShortRangeAnchors() }

    /**
     * Generates the exact 896 anchors for MediaPipe BlazeFace short-range:
     * - Stride 8 (16x16 grid) x 2 anchors per cell = 512
     * - Stride 16 (8x8 grid) x 6 anchors per cell = 384
     */
    internal fun generateShortRangeAnchors(): List<Anchor> {
        val list = ArrayList<Anchor>(ANCHOR_COUNT)
        // Layer 0: 16x16, 2 anchors each
        for (y in 0 until 16) {
            val yCenter = (y + 0.5f) / 16f
            for (x in 0 until 16) {
                val xCenter = (x + 0.5f) / 16f
                list.add(Anchor(xCenter, yCenter))
                list.add(Anchor(xCenter, yCenter))
            }
        }
        // Layer 1: 8x8, 6 anchors each
        for (y in 0 until 8) {
            val yCenter = (y + 0.5f) / 8f
            for (x in 0 until 8) {
                val xCenter = (x + 0.5f) / 8f
                repeat(6) {
                    list.add(Anchor(xCenter, yCenter))
                }
            }
        }
        return list
    }

    fun decodeFaces(
        regressors: FloatArray,
        classificators: FloatArray,
        scoreThreshold: Float = 0.55f,
        iouThreshold: Float = 0.35f,
        maxDetections: Int = 8
    ): List<DetectedFace> {
        if (regressors.size < ANCHOR_COUNT * REGRESSOR_STRIDE || classificators.size < ANCHOR_COUNT) {
            return emptyList()
        }

        val candidates = ArrayList<DetectedFace>(16)
        val invScale = 1f / INPUT_SIZE.toFloat()

        for (i in 0 until ANCHOR_COUNT) {
            val rawLogit = classificators[i].coerceIn(-100f, 100f)
            val score = 1f / (1f + exp(-rawLogit))
            if (score < scoreThreshold) continue

            val anchor = anchors[i]
            val base = i * REGRESSOR_STRIDE

            val cx = regressors[base + 0] * invScale + anchor.xCenter
            val cy = regressors[base + 1] * invScale + anchor.yCenter
            val w = abs(regressors[base + 2] * invScale)
            val h = abs(regressors[base + 3] * invScale)
            if (w < 0.03f || h < 0.03f) continue

            fun kp(offset: Int): FacePoint {
                val px = (regressors[base + offset] * invScale + anchor.xCenter).coerceIn(0f, 1f)
                val py = (regressors[base + offset + 1] * invScale + anchor.yCenter).coerceIn(0f, 1f)
                return FacePoint(px, py)
            }

            candidates.add(
                DetectedFace(
                    score = score,
                    left = (cx - w * 0.5f).coerceIn(0f, 1f),
                    top = (cy - h * 0.5f).coerceIn(0f, 1f),
                    right = (cx + w * 0.5f).coerceIn(0f, 1f),
                    bottom = (cy + h * 0.5f).coerceIn(0f, 1f),
                    rightEye = kp(4),
                    leftEye = kp(6),
                    nose = kp(8),
                    mouth = kp(10),
                    rightEar = kp(12),
                    leftEar = kp(14)
                )
            )
        }

        if (candidates.isEmpty()) return emptyList()
        candidates.sortByDescending { it.score }

        val selected = ArrayList<DetectedFace>(min(candidates.size, maxDetections))
        for (candidate in candidates) {
            var suppressed = false
            for (kept in selected) {
                if (computeIoU(candidate, kept) > iouThreshold) {
                    suppressed = true
                    break
                }
            }
            if (!suppressed) {
                selected.add(candidate)
                if (selected.size >= maxDetections) break
            }
        }
        return selected
    }

    /**
     * Evaluates pairwise geometric proximity, mouth/lip contact, and inward face lean
     * across detected faces.
     *
     * Distinguishes:
     * - Close lip/cheek kissing and intimate face-to-face embraces -> high scores
     * - Ordinary side-by-side conversations, single speaker, or distant crowds -> near-zero scores
     */
    fun analyzeFaceInteractions(faces: List<DetectedFace>): FaceInteractionScores {
        if (faces.size < 2) {
            return FaceInteractionScores(faceCount = faces.size)
        }

        var maxKissingScore = 0f
        var maxIntimateScore = 0f
        var anyLipContact = false

        for (i in 0 until faces.size) {
            for (j in i + 1 until faces.size) {
                val a = faces[i]
                val b = faces[j]

                // Guard against duplicate detections of the same person
                val iou = computeIoU(a, b)
                if (iou >= 0.72f) continue

                val avgSize = (a.size + b.size) * 0.5f
                if (avgSize < 0.06f) continue // Ignore tiny background crowd faces

                // Scale similarity check: kissing/embracing partners are in a similar depth plane
                val sizeRatio = min(a.size, b.size) / max(a.size, b.size)
                if (sizeRatio < 0.45f) continue

                val mouthDist = hypot(a.mouth.x - b.mouth.x, a.mouth.y - b.mouth.y) / avgSize
                val centerDist = hypot(a.centerX - b.centerX, a.centerY - b.centerY) / avgSize
                val noseDist = hypot(a.nose.x - b.nose.x, a.nose.y - b.nose.y) / avgSize
                val verticalMouthOffset = abs(a.mouth.y - b.mouth.y) / avgSize

                // Cheek/forehead kiss distance: one person's mouth near the other's face interior
                val aMouthToBCenter = hypot(a.mouth.x - b.centerX, a.mouth.y - b.centerY) / avgSize
                val bMouthToACenter = hypot(b.mouth.x - a.centerX, b.mouth.y - a.centerY) / avgSize
                val minMouthToOtherFace = min(aMouthToBCenter, bMouthToACenter)

                // Check whether faces are leaning inward / facing each other
                val inwardFactor = computeInwardFacingFactor(a, b)

                // Lip-to-lip contact: mouths very close and roughly aligned vertically
                val lipContact = mouthDist <= 0.42f && centerDist <= 1.25f && verticalMouthOffset <= 0.45f
                if (lipContact) {
                    anyLipContact = true
                }

                // Compute kissing geometry score
                var pairKissScore = 0f
                if (mouthDist <= 0.62f && centerDist <= 1.32f) {
                    // Closer mouths rapidly push score toward 1.0
                    val mouthComponent = ((0.62f - mouthDist) / 0.42f).coerceIn(0f, 1f)
                    val centerComponent = ((1.32f - centerDist) / 0.65f).coerceIn(0f, 1f)
                    val noseBonus = if (noseDist <= 0.65f) 0.14f else 0f
                    val inwardBonus = inwardFactor * 0.22f
                    pairKissScore = (mouthComponent * 0.56f + centerComponent * 0.24f + noseBonus + inwardBonus)
                        .coerceIn(0f, 1f)
                }

                // Cheek or neck/forehead kiss: mouth pressed right against partner's face box
                if (minMouthToOtherFace <= 0.46f && centerDist <= 1.20f) {
                    val cheekKissScore = (
                        ((0.46f - minMouthToOtherFace) / 0.30f).coerceIn(0f, 1f) * 0.64f +
                            inwardFactor * 0.24f +
                            if (iou > 0.05f) 0.12f else 0f
                        ).coerceIn(0f, 0.92f)
                    pairKissScore = max(pairKissScore, cheekKissScore)
                }

                // Intimate proximity (very close embrace / faces overlapping or pressed together)
                var pairIntimateScore = 0f
                if (centerDist <= 1.12f) {
                    val proximity = ((1.12f - centerDist) / 0.55f).coerceIn(0f, 1f)
                    val overlapBonus = (iou * 0.8f).coerceAtMost(0.28f)
                    pairIntimateScore = (proximity * 0.58f + overlapBonus + inwardFactor * 0.22f)
                        .coerceIn(0f, 1f)
                }

                // Ordinary side-by-side forward-facing conversation suppression:
                // If centers are > 1.15 face-widths apart and mouths are far apart, zero out.
                if (centerDist > 1.25f && mouthDist > 0.55f) {
                    pairKissScore = 0f
                    pairIntimateScore = 0f
                }

                maxKissingScore = max(maxKissingScore, pairKissScore)
                maxIntimateScore = max(maxIntimateScore, max(pairIntimateScore, pairKissScore * 0.9f))
            }
        }

        return FaceInteractionScores(
            kissingGeometryScore = maxKissingScore,
            intimateProximityScore = maxIntimateScore,
            hasLipContact = anyLipContact,
            faceCount = faces.size
        )
    }

    /**
     * Estimates how strongly two faces are oriented toward each other (0f..1f)
     * by checking whether each nose/mouth shifts horizontally toward the partner
     * relative to the eye-midpoint.
     */
    private fun computeInwardFacingFactor(a: DetectedFace, b: DetectedFace): Float {
        val leftFace = if (a.centerX <= b.centerX) a else b
        val rightFace = if (a.centerX <= b.centerX) b else a

        val leftEyeMidX = (leftFace.leftEye.x + leftFace.rightEye.x) * 0.5f
        val rightEyeMidX = (rightFace.leftEye.x + rightFace.rightEye.x) * 0.5f

        val leftTurningRight = ((leftFace.nose.x - leftEyeMidX) / leftFace.width).coerceIn(-0.5f, 0.5f)
        val rightTurningLeft = ((rightEyeMidX - rightFace.nose.x) / rightFace.width).coerceIn(-0.5f, 0.5f)

        val mouthShiftLeft = ((leftFace.mouth.x - leftFace.centerX) / leftFace.width).coerceIn(-0.5f, 0.5f)
        val mouthShiftRight = ((rightFace.centerX - rightFace.mouth.x) / rightFace.width).coerceIn(-0.5f, 0.5f)

        val combined = (
            max(0f, leftTurningRight) +
                max(0f, rightTurningLeft) +
                max(0f, mouthShiftLeft) +
                max(0f, mouthShiftRight)
            )
        return (combined / 0.55f).coerceIn(0f, 1f)
    }

    internal fun computeIoU(a: DetectedFace, b: DetectedFace): Float {
        val interLeft = max(a.left, b.left)
        val interTop = max(a.top, b.top)
        val interRight = min(a.right, b.right)
        val interBottom = min(a.bottom, b.bottom)
        val interW = max(0f, interRight - interLeft)
        val interH = max(0f, interBottom - interTop)
        val interArea = interW * interH
        if (interArea <= 0f) return 0f
        val unionArea = (a.width * a.height) + (b.width * b.height) - interArea
        return if (unionArea <= 0f) 0f else (interArea / unionArea).coerceIn(0f, 1f)
    }
}
