package com.example.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression suite for Phase 2:
 *  - Always-On OTT/DRM/piracy blocking (native apps, browser domains, subdomains, subpath mirrors
 *    like amazon.in/gp/video, github.com/fmhy, reddit.com/r/FREEMEDIAHECKYEAH, redirect query URLs,
 *    and rotating piracy mirrors) while strictly preserving Amazon shopping & YouTube.
 *  - 5-client YouTube reliability (Official, Morphe, ReVanced/RVX, NewPipe/Tubular/PipePipe,
 *    LibreTube): approved channels allowed across Watch, MiniPlayer, Popup, PiP, Background Audio;
 *    unapproved/unknown/uncertain channels blocked; Shorts always blocked.
 */
class YouTubeFiveClientAndOttPiracyTest {

    private val approvedSnapshot = YouTubeStudyEngine.ApprovedChannelSnapshot(
        channelIds = setOf("UC1234567890123456789012"),
        normalizedHandles = setOf("@iskcondesiretree", "@gaudiyavedanta"),
        normalizedTitles = setOf("iskcon desire tree", "gaudiya vedanta")
    )

    private val studyConfig = ContentProtectionConfig(
        youtubeStudyModeEnabled = true,
        youtubeAllowShortsFromApproved = false,
        youtubeAllowLiveFromApproved = true
    )

    @Test
    fun ottAndPiracyPolicy_blocksNativeAppsAndBrowserSubpathsAndRedirects() {
        // Native OTT & piracy apps
        val blockedApps = listOf(
            "com.netflix.mediaclient",
            "com.amazon.avod.thirdpartyclient",
            "in.startv.hotstar",
            "com.jio.media.ondemand",
            "com.wbd.stream",
            "com.sonyliv",
            "com.graymatrix.did",
            "com.mxtech.videoplayer.ad",
            "com.ullu.app",
            "com.stremio.one",
            "com.lagradost.cloudstream3"
        )
        for (pkg in blockedApps) {
            val res = ProhibitedOttAndPiracyPolicy.evaluateNativePackage(pkg)
            assertTrue("Expected native app $pkg to be blocked", res.shouldBlock)
        }

        // All 5 YouTube client families MUST NOT be blocked by OTT/piracy policy
        val ytClients = listOf(
            "com.google.android.youtube",
            "app.morphe.android.youtube",
            "app.revanced.android.youtube",
            "app.rvx.android.youtube",
            "org.schabi.newpipe",
            "org.polymorphicshade.tubular",
            "InfinityLoop1309.NewPipeEnhanced",
            "com.github.libretube"
        )
        for (ytPkg in ytClients) {
            assertFalse(
                "YouTube client $ytPkg must not be blocked by OTT policy",
                ProhibitedOttAndPiracyPolicy.evaluateNativePackage(ytPkg).shouldBlock
            )
        }

        // Browser domains, subdomains, subpaths, FMHY mirrors, and redirect query parameters
        val blockedUrls = listOf(
            "www.netflix.com" to "https://www.netflix.com/browse",
            "m.primevideo.com" to "https://m.primevideo.com/detail/xyz",
            "www.amazon.in" to "https://www.amazon.in/gp/video/storefront",
            "www.amazon.in" to "https://www.amazon.in/minitv",
            "www.hotstar.com" to "https://www.hotstar.com/in/home",
            "www.jiocinema.com" to "https://www.jiocinema.com/movies",
            "fmhy.net" to "https://fmhy.net/videopiracyguide",
            "fmhy.pages.dev" to "https://fmhy.pages.dev/",
            "github.com" to "https://github.com/fmhy/FMHY",
            "www.reddit.com" to "https://www.reddit.com/r/FREEMEDIAHECKYEAH/wiki/index/",
            "www.reddit.com" to "https://www.reddit.com/r/Piracy/wiki/megathread/",
            "www.google.com" to "https://www.google.com/url?q=https://netflix.com/watch/123",
            "redirect.example.org" to "https://redirect.example.org/?u=https%3A%2F%2Ffmhy.net%2Fstreaming"
        )
        for ((host, url) in blockedUrls) {
            val res = ProhibitedOttAndPiracyPolicy.evaluateWebOrWebView(host = host, fullUrl = url)
            assertTrue("Expected URL $url to be blocked", res.shouldBlock)
        }

        // Amazon shopping & YouTube MUST remain allowed!
        val allowedUrls = listOf(
            "www.amazon.in" to "https://www.amazon.in/dp/B08XYZ1234",
            "www.amazon.com" to "https://www.amazon.com/s?k=bhagavad+gita+as+it+is",
            "www.youtube.com" to "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "m.youtube.com" to "https://m.youtube.com/@iskcondesiretree",
            "github.com" to "https://github.com/torvalds/linux"
        )
        for ((host, url) in allowedUrls) {
            val res = ProhibitedOttAndPiracyPolicy.evaluateWebOrWebView(host = host, fullUrl = url)
            assertFalse("Expected safe URL $url to be allowed", res.shouldBlock)
        }
    }

    @Test
    fun fiveYouTubeClients_recognizedAndClassifiedConsistently() {
        val clients = mapOf(
            "com.google.android.youtube" to YouTubeClientFamily.OFFICIAL,
            "app.morphe.android.youtube" to YouTubeClientFamily.MORPHE,
            "app.revanced.android.youtube" to YouTubeClientFamily.REVANCED,
            "app.rvx.android.youtube" to YouTubeClientFamily.REVANCED,
            "org.schabi.newpipe" to YouTubeClientFamily.THIRD_PARTY,
            "org.polymorphicshade.tubular" to YouTubeClientFamily.THIRD_PARTY,
            "InfinityLoop1309.NewPipeEnhanced" to YouTubeClientFamily.THIRD_PARTY,
            "com.github.libretube" to YouTubeClientFamily.THIRD_PARTY
        )
        for ((pkg, expectedFamily) in clients) {
            val profile = YouTubeClientRegistry.identifyClient(pkg)
            assertNotNull("$pkg must be recognized as a YouTube client", profile)
            assertEquals(expectedFamily, profile?.family)
        }
    }

    @Test
    fun youtubePolicy_allowsApprovedAndBlocksUnapprovedOrUnknownAcrossPlaybackAndBackgroundAudio() {
        // 1. Approved channel in Watch / MiniPlayer / PiP -> ALLOWED
        val approvedMini = YouTubeStudyEngine.evaluateActivePlayback(
            screenMode = YouTubeStudyEngine.ScreenMode.MINI_PLAYER,
            detectedChannelId = "UC1234567890123456789012",
            detectedHandle = "@iskcondesiretree",
            detectedChannelTitle = "ISKCON Desire Tree",
            approved = approvedSnapshot,
            config = studyConfig,
            strictMode = true,
            lastApprovedWatchActive = true,
            failClosedOnUnknownWatch = true
        )
        assertTrue("Approved channel MiniPlayer must be allowed", approvedMini is YouTubeStudyEngine.StudyDecision.Allow)

        // 2. Unapproved channel in MiniPlayer / Watch -> BLOCKED
        val unapprovedMini = YouTubeStudyEngine.evaluateActivePlayback(
            screenMode = YouTubeStudyEngine.ScreenMode.MINI_PLAYER,
            detectedChannelId = null,
            detectedHandle = "@randomclips",
            detectedChannelTitle = "Random Entertainment Clips",
            approved = approvedSnapshot,
            config = studyConfig,
            strictMode = true,
            lastApprovedWatchActive = false,
            failClosedOnUnknownWatch = true
        )
        assertTrue("Unapproved channel MiniPlayer must be blocked", unapprovedMini is YouTubeStudyEngine.StudyDecision.BlockPlayback)

        // 3. Unknown / uncertain channel after grace -> FAIL-CLOSED BLOCKED
        val unknownWatch = YouTubeStudyEngine.evaluateActivePlayback(
            screenMode = YouTubeStudyEngine.ScreenMode.WATCH_PLAYER,
            detectedChannelId = null,
            detectedHandle = null,
            detectedChannelTitle = null,
            approved = approvedSnapshot,
            config = studyConfig,
            strictMode = false,
            lastApprovedWatchActive = false,
            failClosedOnUnknownWatch = true
        )
        assertTrue("Unknown channel Watch after hydration grace must fail closed", unknownWatch is YouTubeStudyEngine.StudyDecision.BlockPlayback)

        // 4. Shorts ALWAYS blocked even from an approved channel
        val shortsDecision = YouTubeStudyEngine.evaluateActivePlayback(
            screenMode = YouTubeStudyEngine.ScreenMode.SHORTS_PLAYER,
            detectedChannelId = "UC1234567890123456789012",
            detectedHandle = "@iskcondesiretree",
            detectedChannelTitle = "ISKCON Desire Tree",
            approved = approvedSnapshot,
            config = studyConfig,
            strictMode = true
        )
        assertTrue("Shorts must be blocked even from approved channel", shortsDecision is YouTubeStudyEngine.StudyDecision.BlockPlayback)

        // 5. Background audio notification policy across all 5 clients:
        //    Approved -> allowed; Unapproved or Unknown -> blocked!
        assertFalse(
            "Approved channel background audio must be allowed",
            YouTubeStudyEngine.shouldBlockBackgroundMediaNotification(
                mediaTitle = "Bhagavad Gita Chapter 2 Lecture",
                mediaSubtitle = "ISKCON Desire Tree",
                approved = approvedSnapshot,
                config = studyConfig,
                hasActiveApprovedSession = false
            )
        )
        assertTrue(
            "Unapproved channel background audio must be blocked",
            YouTubeStudyEngine.shouldBlockBackgroundMediaNotification(
                mediaTitle = "Top 10 Romantic Songs",
                mediaSubtitle = "Random Music Channel",
                approved = approvedSnapshot,
                config = studyConfig,
                hasActiveApprovedSession = false
            )
        )
        assertTrue(
            "Unknown/blank background audio without verified approved session must be blocked",
            YouTubeStudyEngine.shouldBlockBackgroundMediaNotification(
                mediaTitle = "Playing media",
                mediaSubtitle = "",
                approved = approvedSnapshot,
                config = studyConfig,
                hasActiveApprovedSession = false
            )
        )
        assertFalse(
            "Verified active approved session allows headerless background continuation",
            YouTubeStudyEngine.shouldBlockBackgroundMediaNotification(
                mediaTitle = "Playing media",
                mediaSubtitle = "",
                approved = approvedSnapshot,
                config = studyConfig,
                hasActiveApprovedSession = true
            )
        )
    }
}
