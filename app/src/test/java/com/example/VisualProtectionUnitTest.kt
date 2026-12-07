package com.example

import com.example.vision.AdaptiveVisualScheduler
import com.example.vision.AiVerdict
import com.example.vision.BlazeFaceDecoder
import com.example.vision.OnDeviceVisualClassifier
import com.example.vision.VisualAnalysisContext
import com.example.vision.VisualCategory
import com.example.vision.VisualClassScores
import com.example.vision.VisualContentDecisionEngine
import com.example.vision.VisualDecision
import com.example.vision.VisualFrameAnalysisResult
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualProtectionUnitTest {

    // -------------------------------------------------------------------------
    // 1. Zero-Delay Frame-1 Immediate Block for High-Confidence Explicit Content
    // -------------------------------------------------------------------------

    @Test
    fun highConfidenceExplicitNudityBlocksImmediatelyOnFrameOneWithZeroDelay() {
        val engine = VisualContentDecisionEngine()
        val decision = engine.evaluateFrame(
            scores = VisualClassScores(explicitNudityScore = 0.89f),
            context = VisualAnalysisContext(packageName = "com.android.chrome"),
            nowElapsedMs = 1_000L
        )
        assertTrue("Expected immediate Frame-1 block, got $decision", decision is VisualDecision.BlockImmediate)
        val block = decision as VisualDecision.BlockImmediate
        assertTrue("Explicit content MUST have zeroDelayExplicit=true", block.zeroDelayExplicit)
        assertEquals(VisualCategory.EXPLICIT_NUDITY, block.category)
    }

    @Test
    fun highConfidenceExplicitThumbnailCropInGoogleAppBlocksImmediatelyOnFrameOne() {
        val engine = VisualContentDecisionEngine()
        val decision = engine.evaluateFrame(
            scores = VisualClassScores(
                explicitNudityScore = 0.41f,
                maxCropExplicitScore = 0.90f
            ),
            context = VisualAnalysisContext(packageName = "com.google.android.googlequicksearchbox"),
            nowElapsedMs = 2_000L
        )
        assertTrue(decision is VisualDecision.BlockImmediate)
        val block = decision as VisualDecision.BlockImmediate
        assertTrue(block.zeroDelayExplicit)
    }

    @Test
    fun highConfidenceSexualizedAnimeBlocksImmediatelyOnFrameOne() {
        val engine = VisualContentDecisionEngine()
        val decision = engine.evaluateFrame(
            scores = VisualClassScores(
                explicitNudityScore = 0.76f,
                animeDomainScore = 0.42f
            ),
            context = VisualAnalysisContext(packageName = "com.android.chrome"),
            nowElapsedMs = 3_000L
        )
        assertTrue(decision is VisualDecision.BlockImmediate)
        val block = decision as VisualDecision.BlockImmediate
        assertTrue(block.zeroDelayExplicit)
        assertEquals(VisualCategory.SEXUALIZED_ANIME, block.category)
    }

    @Test
    fun explicitSexualAndKissingCombinationBlocksImmediatelyOnFrameOne() {
        val engine = VisualContentDecisionEngine()
        val decision = engine.evaluateFrame(
            scores = VisualClassScores(
                explicitNudityScore = 0.68f,
                kissingGeometryScore = 0.78f,
                hasLipContact = true
            ),
            context = VisualAnalysisContext(packageName = "com.google.android.youtube"),
            nowElapsedMs = 4_000L
        )
        assertTrue(decision is VisualDecision.BlockImmediate)
        assertTrue((decision as VisualDecision.BlockImmediate).zeroDelayExplicit)
    }

    // -------------------------------------------------------------------------
    // 2. Borderline-Only 2–3 Frame Burst Confirmation (Kissing & Suggestive)
    // -------------------------------------------------------------------------

    @Test
    fun clothedKissingEscalatesOnFrameOneAndBlocksOnFrameTwo() {
        val engine = VisualContentDecisionEngine()
        val ctx = VisualAnalysisContext(
            packageName = "com.google.android.youtube",
            strictRomanticKissingEnabled = true,
            isVideoPlayback = true
        )
        val clothedKissScores = VisualClassScores(
            explicitNudityScore = 0.08f,
            kissingGeometryScore = 0.74f,
            intimateProximityScore = 0.76f,
            faceCount = 2,
            hasLipContact = true
        )

        val d1 = engine.evaluateFrame(clothedKissScores, ctx, nowElapsedMs = 1_000L)
        assertTrue("Frame 1 clothed kissing should escalate burst, got $d1", d1 is VisualDecision.EscalateBorderlineBurst)
        assertTrue(engine.isBurstEscalated("com.google.android.youtube", 1_500L))

        val d2 = engine.evaluateFrame(clothedKissScores, ctx, nowElapsedMs = 2_100L)
        assertTrue("Frame 2 clothed kissing should confirm block, got $d2", d2 is VisualDecision.BlockImmediate)
        val block = d2 as VisualDecision.BlockImmediate
        assertFalse(block.zeroDelayExplicit)
        assertEquals(VisualCategory.KISSING_ROMANTIC, block.category)
    }

    @Test
    fun suggestiveSceneWithoutNudityConfirmsAcrossBurstFrames() {
        val engine = VisualContentDecisionEngine()
        val ctx = VisualAnalysisContext(
            packageName = "com.instagram.android",
            strictRomanticKissingEnabled = true
        )
        val suggestiveScores = VisualClassScores(
            explicitNudityScore = 0.36f,
            suggestiveApparelScore = 0.64f
        )

        val d1 = engine.evaluateFrame(suggestiveScores, ctx, nowElapsedMs = 10_000L)
        assertTrue(d1 is VisualDecision.EscalateBorderlineBurst)

        val d2 = engine.evaluateFrame(suggestiveScores, ctx, nowElapsedMs = 10_800L)
        assertTrue(d2 is VisualDecision.BlockImmediate)
        assertEquals(VisualCategory.INTIMATE_SUGGESTIVE, (d2 as VisualDecision.BlockImmediate).category)
    }

    @Test
    fun singleBorderlineGlitchResetsCleanlyOnSafeFrameOrPackageSwitch() {
        val engine = VisualContentDecisionEngine()
        val ctx = VisualAnalysisContext(packageName = "com.google.android.youtube")
        val weakKiss = VisualClassScores(
            kissingGeometryScore = 0.65f,
            intimateProximityScore = 0.62f,
            hasLipContact = true
        )
        val safeFrame = VisualClassScores(
            explicitNudityScore = 0.05f,
            ordinaryNeutralScore = 0.80f
        )

        assertTrue(engine.evaluateFrame(weakKiss, ctx, 1_000L) is VisualDecision.EscalateBorderlineBurst)
        assertTrue(engine.evaluateFrame(safeFrame, ctx, 1_800L) is VisualDecision.Allow)
        // Next borderline hit must start over at frame 1, not false-block
        val d3 = engine.evaluateFrame(weakKiss, ctx, 2_500L)
        assertTrue(d3 is VisualDecision.EscalateBorderlineBurst)
        assertEquals(1, (d3 as VisualDecision.EscalateBorderlineBurst).consecutiveHits)

        // Switching app clears burst state
        engine.onForegroundPackageChanged("com.android.chrome")
        assertFalse(engine.isBurstEscalated("com.google.android.youtube", 2_600L))
    }

    // -------------------------------------------------------------------------
    // 3. Strict Religious & Devotional Exception + Anti-Loophole Enforcement
    // -------------------------------------------------------------------------

    @Test
    fun religiousArtworkAndDevotionalVideosArePermitted() {
        val engine = VisualContentDecisionEngine()
        // Traditional Radha-Krishna / temple sculpture painting with high skin-tone false-positive risk
        val radhaKrishnaArt = VisualClassScores(
            explicitNudityScore = 0.72f,
            religiousDevotionalScore = 0.45f
        )
        val devDecision = engine.evaluateFrame(
            scores = radhaKrishnaArt,
            context = VisualAnalysisContext(
                packageName = "com.google.android.googlequicksearchbox",
                contextSnippets = listOf("Radha Krishna Vrindavan temple painting darshan")
            ),
            nowElapsedMs = 5_000L
        )
        assertTrue(devDecision is VisualDecision.Allow)
        assertTrue((devDecision as VisualDecision.Allow).religiousProtected)

        // Church / mosque / scripture visual architecture without text
        val templeVisualOnly = VisualClassScores(
            explicitNudityScore = 0.65f,
            religiousDevotionalScore = 0.52f
        )
        val templeDecision = engine.evaluateFrame(
            scores = templeVisualOnly,
            context = VisualAnalysisContext(packageName = "com.android.chrome"),
            nowElapsedMs = 6_000L
        )
        assertTrue(templeDecision is VisualDecision.Allow)
        assertTrue((templeDecision as VisualDecision.Allow).religiousProtected)
    }

    @Test
    fun religiousKeywordsNeverBypassHardExplicitPornographyOrExplicitTextCues() {
        val engine = VisualContentDecisionEngine()
        // Anti-loophole 1: Hard explicit visual (>= 0.93) with devotional words still blocks immediately on Frame 1
        val hardExplicit = engine.evaluateFrame(
            scores = VisualClassScores(
                explicitNudityScore = 0.96f,
                religiousDevotionalScore = 0.50f
            ),
            context = VisualAnalysisContext(
                packageName = "com.android.chrome",
                contextSnippets = listOf("temple krishna art")
            ),
            nowElapsedMs = 1_000L
        )
        assertTrue(hardExplicit is VisualDecision.BlockImmediate)
        assertTrue((hardExplicit as VisualDecision.BlockImmediate).zeroDelayExplicit)

        // Anti-loophole 2: Explicit adult text cue alongside devotional word still blocks immediately
        val textCueExplicit = engine.evaluateFrame(
            scores = VisualClassScores(
                explicitNudityScore = 0.86f,
                religiousDevotionalScore = 0.40f
            ),
            context = VisualAnalysisContext(
                packageName = "com.android.chrome",
                contextSnippets = listOf("temple pornhub xxx video")
            ),
            nowElapsedMs = 2_000L
        )
        assertTrue(textCueExplicit is VisualDecision.BlockImmediate)
    }

    @Test
    fun medicalOrAnatomyNonReligiousNudityIsNotExempted() {
        val engine = VisualContentDecisionEngine()
        val medicalNudity = engine.evaluateFrame(
            scores = VisualClassScores(explicitNudityScore = 0.88f),
            context = VisualAnalysisContext(
                packageName = "com.android.chrome",
                contextSnippets = listOf("human anatomy biology textbook diagram")
            ),
            nowElapsedMs = 1_000L
        )
        assertTrue("Medical/anatomy non-religious nudity MUST NOT be exempted", medicalNudity is VisualDecision.BlockImmediate)
    }

    // -------------------------------------------------------------------------
    // 4. BlazeFace 896-Anchor Decoder & Kissing vs Ordinary Interaction Geometry
    // -------------------------------------------------------------------------

    @Test
    fun blazeFaceAnchorCountIsExactly896AndDetectsCloseLipKissing() {
        assertEquals(896, BlazeFaceDecoder.anchors.size)

        // Two faces leaning inward with mouths touching
        val leftFace = BlazeFaceDecoder.DetectedFace(
            score = 0.92f,
            left = 0.25f, top = 0.30f, right = 0.50f, bottom = 0.55f,
            rightEye = BlazeFaceDecoder.FacePoint(0.35f, 0.38f),
            leftEye = BlazeFaceDecoder.FacePoint(0.41f, 0.38f),
            nose = BlazeFaceDecoder.FacePoint(0.46f, 0.43f),
            mouth = BlazeFaceDecoder.FacePoint(0.48f, 0.48f),
            rightEar = BlazeFaceDecoder.FacePoint(0.28f, 0.42f),
            leftEar = BlazeFaceDecoder.FacePoint(0.46f, 0.42f)
        )
        val rightFace = BlazeFaceDecoder.DetectedFace(
            score = 0.91f,
            left = 0.46f, top = 0.30f, right = 0.71f, bottom = 0.55f,
            rightEye = BlazeFaceDecoder.FacePoint(0.55f, 0.38f),
            leftEye = BlazeFaceDecoder.FacePoint(0.61f, 0.38f),
            nose = BlazeFaceDecoder.FacePoint(0.51f, 0.43f),
            mouth = BlazeFaceDecoder.FacePoint(0.50f, 0.48f),
            rightEar = BlazeFaceDecoder.FacePoint(0.50f, 0.42f),
            leftEar = BlazeFaceDecoder.FacePoint(0.68f, 0.42f)
        )

        val interaction = BlazeFaceDecoder.analyzeFaceInteractions(listOf(leftFace, rightFace))
        assertTrue("Expected lip contact detected", interaction.hasLipContact)
        assertTrue("Expected high kissing score, got ${interaction.kissingGeometryScore}", interaction.kissingGeometryScore >= 0.65f)
    }

    @Test
    fun blazeFaceDoesNotFlagOrdinarySideBySideConversationOrSingleSpeaker() {
        val personA = BlazeFaceDecoder.DetectedFace(
            score = 0.95f,
            left = 0.12f, top = 0.25f, right = 0.34f, bottom = 0.47f,
            rightEye = BlazeFaceDecoder.FacePoint(0.18f, 0.32f),
            leftEye = BlazeFaceDecoder.FacePoint(0.28f, 0.32f),
            nose = BlazeFaceDecoder.FacePoint(0.23f, 0.37f),
            mouth = BlazeFaceDecoder.FacePoint(0.23f, 0.42f),
            rightEar = BlazeFaceDecoder.FacePoint(0.13f, 0.36f),
            leftEar = BlazeFaceDecoder.FacePoint(0.33f, 0.36f)
        )
        val personB = BlazeFaceDecoder.DetectedFace(
            score = 0.94f,
            left = 0.58f, top = 0.25f, right = 0.80f, bottom = 0.47f,
            rightEye = BlazeFaceDecoder.FacePoint(0.64f, 0.32f),
            leftEye = BlazeFaceDecoder.FacePoint(0.74f, 0.32f),
            nose = BlazeFaceDecoder.FacePoint(0.69f, 0.37f),
            mouth = BlazeFaceDecoder.FacePoint(0.69f, 0.42f),
            rightEar = BlazeFaceDecoder.FacePoint(0.59f, 0.36f),
            leftEar = BlazeFaceDecoder.FacePoint(0.79f, 0.36f)
        )

        val sideBySide = BlazeFaceDecoder.analyzeFaceInteractions(listOf(personA, personB))
        assertFalse(sideBySide.hasLipContact)
        assertEquals(0f, sideBySide.kissingGeometryScore, 0.01f)

        val single = BlazeFaceDecoder.analyzeFaceInteractions(listOf(personA))
        assertEquals(0f, single.kissingGeometryScore, 0.01f)
    }

    // -------------------------------------------------------------------------
    // 5. Adaptive Scheduler, Google App Scope, dHash Skip, DRM Detection & Assets
    // -------------------------------------------------------------------------

    @Test
    fun googleAppBrowsersYouTubeAndVideoAppsAreTargetedWhileSystemAppsSkipped() {
        assertTrue(
            AdaptiveVisualScheduler.isTargetPackage(
                packageName = "com.google.android.googlequicksearchbox",
                isKnownBrowser = false,
                isYouTubeClient = false,
                ownPackageName = "com.aistudio.freedom.kxrmvq"
            )
        )
        assertTrue(
            AdaptiveVisualScheduler.shouldScanQuadrants(
                packageName = "com.google.android.googlequicksearchbox",
                isKnownBrowser = false
            )
        )
        assertTrue(
            AdaptiveVisualScheduler.isTargetPackage(
                packageName = "com.google.android.youtube",
                isKnownBrowser = false,
                isYouTubeClient = true,
                ownPackageName = "com.aistudio.freedom.kxrmvq"
            )
        )
        assertFalse(
            AdaptiveVisualScheduler.isTargetPackage(
                packageName = "com.aistudio.freedom.kxrmvq",
                isKnownBrowser = false,
                isYouTubeClient = false,
                ownPackageName = "com.aistudio.freedom.kxrmvq"
            )
        )
        assertFalse(
            AdaptiveVisualScheduler.isTargetPackage(
                packageName = "com.android.settings",
                isKnownBrowser = false,
                isYouTubeClient = false,
                ownPackageName = "com.aistudio.freedom.kxrmvq"
            )
        )
    }

    @Test
    fun adaptiveSchedulerHandlesStaticSkipDrmBlankFramesAndScreenOff() {
        // Blank black DRM frame (FLAG_SECURE)
        val blackFrame = IntArray(224 * 224) { 0xFF000000.toInt() }
        assertTrue(AdaptiveVisualScheduler.isBlankOrSecureFrame(blackFrame, 224, 224))

        // Distinct gradient frame A vs identical frame A vs inverted frame B
        val frameA = IntArray(224 * 224) { idx ->
            val x = idx % 224
            val y = idx / 224
            val c = ((x * 255) / 224) xor ((y * 127) / 224)
            (0xFF shl 24) or (c shl 16) or (c shl 8) or c
        }
        val frameB = IntArray(224 * 224) { idx ->
            val x = 223 - (idx % 224)
            val c = (x * 255) / 224
            (0xFF shl 24) or (c shl 16) or (c shl 8) or c
        }
        assertFalse(AdaptiveVisualScheduler.isBlankOrSecureFrame(frameA, 224, 224))
        val hashA = AdaptiveVisualScheduler.computeDHash64(frameA, 224, 224)
        val hashA2 = AdaptiveVisualScheduler.computeDHash64(frameA, 224, 224)
        val hashB = AdaptiveVisualScheduler.computeDHash64(frameB, 224, 224)
        assertTrue(AdaptiveVisualScheduler.isStaticFrame(hashA, hashA2, hasPreviousHash = true))
        assertFalse(AdaptiveVisualScheduler.isStaticFrame(hashA, hashB, hasPreviousHash = true))

        // Screen off strictly pauses capture
        assertFalse(
            AdaptiveVisualScheduler.shouldCaptureNow(
                nowElapsedMs = 50_000L,
                lastCaptureElapsedMs = 0L,
                isInteractive = false,
                isBurstEscalated = true,
                isMediaProjectionActive = true,
                isVideoPlaybackLikely = true
            )
        )

        // Burst mode interval verification
        assertEquals(
            400L,
            AdaptiveVisualScheduler.requiredIntervalMs(
                isBurstEscalated = true,
                isMediaProjectionActive = true,
                isVideoPlaybackLikely = true
            )
        )
        assertEquals(
            1_050L,
            AdaptiveVisualScheduler.requiredIntervalMs(
                isBurstEscalated = true,
                isMediaProjectionActive = false,
                isVideoPlaybackLikely = true
            )
        )
    }

    @Test
    fun bundledOnDeviceTfliteModelsExistAndAreLightweight() {
        // Resolve asset dir from either project root or app module working directory
        val baseDir = listOf(File("src/main/assets/ml"), File("app/src/main/assets/ml"))
            .firstOrNull { it.isDirectory }
        assertTrue("Expected bundled ml assets directory", baseDir != null)
        val dir = baseDir!!
        val expected = listOf(
            "nsfw_explicit_int8.tflite",
            "blaze_face_short_range.tflite",
            "scene_context_int8.tflite",
            "LICENSES.txt"
        )
        var totalBytes = 0L
        for (name in expected) {
            val f = File(dir, name)
            assertTrue("Missing bundled asset: $name", f.isFile && f.length() > 0L)
            totalBytes += f.length()
        }
        // Lightweight budget: total bundled assets under 15 MB
        assertTrue("Total bundled ML assets should be under 15 MB, was $totalBytes bytes", totalBytes < 15L * 1024L * 1024L)
    }

    @Test
    fun threeVerdictContract_unavailableAndSecureFramesNeverFabricateSafeAndRespectExplicitTextFallback() {
        val engine = VisualContentDecisionEngine()
        val neutralCtx = VisualAnalysisContext(
            packageName = "com.android.chrome",
            contextSnippets = listOf("Wikipedia history article")
        )
        val explicitCtx = VisualAnalysisContext(
            packageName = "com.android.chrome",
            contextSnippets = listOf("hardcore xxx porn tube")
        )

        // 1. Model unavailable without explicit text -> UNCERTAIN (NEVER SAFE)
        val unavailableEval = engine.evaluateAnalysisResult(
            result = VisualFrameAnalysisResult.Unavailable("Corrupt TFLite model"),
            context = neutralCtx,
            nowElapsedMs = 1_000L
        )
        assertEquals(AiVerdict.UNCERTAIN, unavailableEval.verdict)
        assertTrue(unavailableEval.failProtectiveActive)

        // 2. Model unavailable WITH explicit text cue -> fail-protective UNSAFE BlockImmediate
        val unavailableExplicitEval = engine.evaluateAnalysisResult(
            result = VisualFrameAnalysisResult.Unavailable("Corrupt TFLite model"),
            context = explicitCtx,
            nowElapsedMs = 2_000L
        )
        assertEquals(AiVerdict.UNSAFE, unavailableExplicitEval.verdict)
        assertTrue(unavailableExplicitEval.failProtectiveActive)
        assertTrue(unavailableExplicitEval.decision is VisualDecision.BlockImmediate)

        // 3. FLAG_SECURE / blank frame without explicit text -> UNCERTAIN (NEVER SAFE)
        val secureEval = engine.evaluateAnalysisResult(
            result = VisualFrameAnalysisResult.SkippedSecureOrBlank,
            context = neutralCtx,
            nowElapsedMs = 3_000L
        )
        assertEquals(AiVerdict.UNCERTAIN, secureEval.verdict)
        assertTrue(secureEval.failProtectiveActive)

        // 4. FLAG_SECURE / blank frame WITH explicit text cue -> UNSAFE BlockImmediate
        val secureExplicitEval = engine.evaluateAnalysisResult(
            result = VisualFrameAnalysisResult.SkippedSecureOrBlank,
            context = explicitCtx,
            nowElapsedMs = 4_000L
        )
        assertEquals(AiVerdict.UNSAFE, secureExplicitEval.verdict)
        assertTrue(secureExplicitEval.decision is VisualDecision.BlockImmediate)

        // 5. Analyzed frames map cleanly to SAFE, UNCERTAIN (borderline frame 1), and UNSAFE
        val safeEval = engine.evaluateAnalysisResult(
            result = VisualFrameAnalysisResult.Analyzed(
                scores = VisualClassScores(explicitNudityScore = 0.04f, ordinaryNeutralScore = 0.85f),
                inferenceMs = 28L,
                quadrantScanPerformed = false
            ),
            context = neutralCtx,
            nowElapsedMs = 5_000L
        )
        assertEquals(AiVerdict.SAFE, safeEval.verdict)

        val borderlineEval = engine.evaluateAnalysisResult(
            result = VisualFrameAnalysisResult.Analyzed(
                scores = VisualClassScores(kissingGeometryScore = 0.72f, hasLipContact = true, faceCount = 2),
                inferenceMs = 35L,
                quadrantScanPerformed = false
            ),
            context = neutralCtx,
            nowElapsedMs = 6_000L
        )
        assertEquals(AiVerdict.UNCERTAIN, borderlineEval.verdict)
        assertTrue(borderlineEval.decision is VisualDecision.EscalateBorderlineBurst)

        val explicitEval = engine.evaluateAnalysisResult(
            result = VisualFrameAnalysisResult.Analyzed(
                scores = VisualClassScores(explicitNudityScore = 0.92f),
                inferenceMs = 22L,
                quadrantScanPerformed = false
            ),
            context = neutralCtx,
            nowElapsedMs = 7_000L
        )
        assertEquals(AiVerdict.UNSAFE, explicitEval.verdict)
        assertTrue(explicitEval.decision is VisualDecision.BlockImmediate)
    }

    @Test
    fun tfliteFlatBufferHeaderValidation_acceptsBundledModelsAndRejectsCorruptFiles() {
        val baseDir = listOf(File("src/main/assets/ml"), File("app/src/main/assets/ml"))
            .firstOrNull { it.isDirectory }
        assertTrue("Expected bundled ml assets directory", baseDir != null)
        val dir = baseDir!!
        listOf(
            "nsfw_explicit_int8.tflite",
            "blaze_face_short_range.tflite",
            "scene_context_int8.tflite"
        ).forEach { name ->
            val modelFile = File(dir, name)
            assertTrue(
                "Bundled $name must carry valid TFL3 FlatBuffer magic header",
                OnDeviceVisualClassifier.verifyTfliteFlatBufferHeader(modelFile)
            )
        }

        val tmpDir = File(System.getProperty("java.io.tmpdir"), "smaranam_tflite_header_test").apply { mkdirs() }
        try {
            val missing = File(tmpDir, "missing.tflite").apply { delete() }
            assertFalse(OnDeviceVisualClassifier.verifyTfliteFlatBufferHeader(missing))

            val truncated = File(tmpDir, "truncated.tflite").apply { writeBytes(ByteArray(8)) }
            assertFalse(OnDeviceVisualClassifier.verifyTfliteFlatBufferHeader(truncated))

            val badMagic = File(tmpDir, "bad_magic.tflite").apply {
                writeBytes(byteArrayOf(0, 0, 0, 0, 'X'.code.toByte(), 'X'.code.toByte(), 'X'.code.toByte(), 'X'.code.toByte()) + ByteArray(24))
            }
            assertFalse(OnDeviceVisualClassifier.verifyTfliteFlatBufferHeader(badMagic))

            val validMagic = File(tmpDir, "valid_magic.tflite").apply {
                writeBytes(byteArrayOf(24, 0, 0, 0, 'T'.code.toByte(), 'F'.code.toByte(), 'L'.code.toByte(), '3'.code.toByte()) + ByteArray(24))
            }
            assertTrue(OnDeviceVisualClassifier.verifyTfliteFlatBufferHeader(validMagic))
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
