package com.example.domain

/**
 * Deterministic, 100% offline Always-On enforcement policy for prohibited DRM/OTT movie
 * streaming platforms and piracy/free-streaming destinations (including FMHY & rotating mirrors).
 *
 * Design guarantees:
 *  - Covers native OTT/piracy apps (whose Widevine/FLAG_SECURE surfaces render solid black to
 *    visual classifiers), browser URLs, alternate subdomains/paths (e.g. `amazon.in/gp/video`,
 *    `github.com/fmhy`, `reddit.com/r/FREEMEDIAHECKYEAH`), redirect targets, and embedded WebViews.
 *  - Strictly PRESERVES YouTube (`youtube.com`, `youtu.be`, Official YouTube, Morphe, ReVanced,
 *    NewPipe, LibreTube) for legitimate educational, study, and Srimad Bhagavatam content under
 *    YouTube Study Mode.
 *  - Strictly PRESERVES ordinary Amazon shopping (`amazon.in`, `amazon.com`) unless navigating
 *    into Prime Video / miniTV paths.
 */
object ProhibitedOttAndPiracyPolicy {

    enum class BlockType {
        NONE,
        PROHIBITED_OTT_APP,
        PROHIBITED_OTT_WEB,
        PROHIBITED_PIRACY_APP,
        PROHIBITED_PIRACY_WEB,
        PROHIBITED_OTT_OR_PIRACY_WEBVIEW
    }

    data class OttPiracyDecision(
        val shouldBlock: Boolean,
        val blockType: BlockType = BlockType.NONE,
        val navigateHome: Boolean = false,
        val reason: String = "",
        val notificationText: String = ""
    )

    // Prohibited native DRM/OTT movie/series apps (FLAG_SECURE Widevine players)
    val PROHIBITED_OTT_APP_PACKAGES: Set<String> = setOf(
        "com.netflix.mediaclient",
        "com.netflix.ninja",
        "com.amazon.avod.thirdpartyclient",
        "com.amazon.firebat",
        "in.startv.hotstar",
        "com.disney.disneyplus",
        "com.disney.starplus",
        "com.jio.media.ondemand",
        "com.jio.jioplay.tv",
        "com.wbd.stream",
        "com.hbo.hbonow",
        "com.hbo.hbomax",
        "com.hulu.plus",
        "com.peacocktv.peacockandroid",
        "com.cbs.app",
        "com.apple.atve.androidtv.appletv",
        "com.sonyliv",
        "com.graymatrix.did", // ZEE5
        "com.mxtech.videoplayer.ad",
        "com.mxtech.videoplayer.pro",
        "com.ullu.app",
        "com.balaji.alt",
        "com.altt.app",
        "com.kooku.app",
        "com.primeplay.app",
        "com.hotshots.app",
        "com.hoichoi.app",
        "com.aha.app",
        "com.voot.app",
        "com.viacom18.tv.voot",
        "com.erosnow",
        "com.shemaroo.shemaroome"
    )

    // Prohibited native piracy / free-movie aggregator apps
    val PROHIBITED_PIRACY_APP_PACKAGES: Set<String> = setOf(
        "com.stremio.one",
        "com.lagradost.cloudstream3",
        "com.lagradost.cloudstream3.prerelease",
        "com.netmirror.app",
        "com.castle.app",
        "com.pikashow.app",
        "com.onstream.app",
        "com.hdo.box",
        "com.cinema.hd"
    )

    // Prohibited DRM/OTT web domains (explicitly excludes youtube.com / youtu.be)
    private val PROHIBITED_OTT_DOMAINS: Set<String> = setOf(
        "netflix.com",
        "nflxext.com",
        "nflxvideo.net",
        "primevideo.com",
        "hotstar.com",
        "jiohotstar.com",
        "disneyplus.com",
        "starplus.com",
        "jiocinema.com",
        "max.com",
        "hbomax.com",
        "hulu.com",
        "peacocktv.com",
        "paramountplus.com",
        "sonyliv.com",
        "zee5.com",
        "ullu.app",
        "altt.co.in",
        "altbalaji.com",
        "mxplayer.in",
        "hoichoi.tv",
        "voot.com",
        "tv.apple.com"
    )

    // Direct piracy directory / FMHY & mirror domains
    private val PROHIBITED_PIRACY_DOMAINS: Set<String> = setOf(
        "fmhy.net",
        "fmhy.pages.dev",
        "fmhy.xyz",
        "fmhy.vercel.app",
        "fmhy.github.io",
        "champagne.pages.dev",
        "wotaku.wiki",
        "everythingmoe.com",
        "netmirror.app",
        "movies4u.vet",
        "movies4u.bid",
        "vegamovies.nl",
        "vegamovies.rs",
        "hdhub4u.tv",
        "atlantic.bz",
        "fprime.to",
        "cinezo.net",
        "cinezo.to",
        "movy.to",
        "123movies.to",
        "fmovies.to",
        "fmoviesz.to",
        "hdtoday.tv",
        "flixhq.to",
        "sflix.to",
        "braflix.ru",
        "braflix.gd",
        "vidsrc.to",
        "vidsrc.xyz",
        "soap2day.to",
        "hurawatch.cc",
        "lookmovie2.to",
        "myflixer.to",
        "myflixerz.to",
        "1337x.to",
        "thepiratebay.org",
        "yts.mx"
    )

    // Path-specific OTT/piracy hubs hosted on otherwise general-purpose domains
    private val GENERAL_HOST_BLOCKED_PATHS: List<Pair<String, List<String>>> = listOf(
        "amazon.com" to listOf("/gp/video", "/amazon-video", "/prime-video", "/minitv", "/salp/"),
        "amazon.in" to listOf("/gp/video", "/amazon-video", "/prime-video", "/minitv", "/salp/"),
        "amazon.co.uk" to listOf("/gp/video", "/amazon-video", "/prime-video"),
        "github.com" to listOf("/fmhy", "/freemediaheckyeah", "/megathread", "/cloudstream"),
        "gitlab.com" to listOf("/fmhy", "/freemediaheckyeah"),
        "reddit.com" to listOf("/r/freemediaheckyeah", "/r/fmhy", "/r/piracy", "/r/piratedmovies", "/r/megathread"),
        "old.reddit.com" to listOf("/r/freemediaheckyeah", "/r/fmhy", "/r/piracy"),
        "rentry.co" to listOf("/megathread", "/fmhy", "/piracy"),
        "rentry.org" to listOf("/megathread", "/fmhy", "/piracy")
    )

    // Embedded WebView / in-app browser signatures when no URL bar is exposed
    private val OTT_WEBVIEW_BRAND_MARKERS: List<String> = listOf(
        "netflix", "prime video", "amazon prime video", "disney+ hotstar", "disney+",
        "jiohotstar", "jiocinema", "hbo max", "sonyliv", "zee5", "ullu originals", "altbalaji"
    )

    private val OTT_WEBVIEW_PLAYER_CUES: List<String> = listOf(
        "who's watching", "whos watching", "sign in to netflix", "unlimited movies, tv shows",
        "watch now", "start watching", "continue watching", "episodes & more",
        "seasons", "web series", "subscribe to watch", "watch free movies"
    )

    /**
     * Evaluates a native Android package name.
     * Strictly preserves all YouTube clients (Official, Morphe, ReVanced, NewPipe, LibreTube).
     */
    fun evaluateNativePackage(packageName: String, appLabel: String? = null): OttPiracyDecision {
        val pkg = packageName.lowercase().trim()
        if (pkg.isEmpty()) return OttPiracyDecision(false)
        if (YouTubeClientRegistry.identifyClient(pkg, appLabel) != null) {
            return OttPiracyDecision(false)
        }
        if (pkg in PROHIBITED_OTT_APP_PACKAGES) {
            return OttPiracyDecision(
                shouldBlock = true,
                blockType = BlockType.PROHIBITED_OTT_APP,
                navigateHome = true,
                reason = "Prohibited DRM/OTT movie platform blocked ($pkg)",
                notificationText = "OTT streaming platform blocked by Smaranam."
            )
        }
        if (pkg in PROHIBITED_PIRACY_APP_PACKAGES) {
            return OttPiracyDecision(
                shouldBlock = true,
                blockType = BlockType.PROHIBITED_PIRACY_APP,
                navigateHome = true,
                reason = "Prohibited piracy streaming app blocked ($pkg)",
                notificationText = "Piracy streaming app blocked by Smaranam."
            )
        }
        return OttPiracyDecision(false)
    }

    /**
     * Evaluates browser URLs, alternate domains, subpath mirrors, redirect landing URLs,
     * and embedded WebView text evidence.
     */
    fun evaluateWebOrWebView(
        host: String?,
        fullUrl: String?,
        visibleSnippets: List<String> = emptyList(),
        isCustomTabOrWebView: Boolean = false
    ): OttPiracyDecision {
        val normHost = host?.let { DomainBlockMatcher.normalizeDomain(it) }?.lowercase().orEmpty()
        val lowerUrl = fullUrl?.lowercase().orEmpty()

        // Strictly preserve YouTube domains for Study Mode evaluation
        if (isPreservedYouTubeHost(normHost)) {
            return OttPiracyDecision(false)
        }

        // 1. Direct prohibited OTT domains (including subdomains)
        if (normHost.isNotEmpty() && matchesDomainSet(normHost, PROHIBITED_OTT_DOMAINS)) {
            return OttPiracyDecision(
                shouldBlock = true,
                blockType = BlockType.PROHIBITED_OTT_WEB,
                navigateHome = false,
                reason = "Prohibited OTT/DRM streaming domain blocked ($normHost)",
                notificationText = "OTT streaming site blocked by Smaranam."
            )
        }

        // 2. Direct prohibited piracy / FMHY domains
        if (normHost.isNotEmpty() && matchesDomainSet(normHost, PROHIBITED_PIRACY_DOMAINS)) {
            return OttPiracyDecision(
                shouldBlock = true,
                blockType = BlockType.PROHIBITED_PIRACY_WEB,
                navigateHome = false,
                reason = "Prohibited piracy or FMHY destination blocked ($normHost)",
                notificationText = "Piracy or streaming aggregator site blocked by Smaranam."
            )
        }

        // 3. Subpath-based OTT/FMHY/piracy mirrors on general-purpose hosts
        //    (e.g., amazon.in/gp/video, github.com/fmhy, reddit.com/r/FREEMEDIAHECKYEAH)
        if (normHost.isNotEmpty() && lowerUrl.isNotEmpty()) {
            for ((baseHost, paths) in GENERAL_HOST_BLOCKED_PATHS) {
                if (normHost == baseHost || normHost.endsWith(".$baseHost")) {
                    if (paths.any { lowerUrl.contains(it) }) {
                        val isAmazonVideo = baseHost.startsWith("amazon.")
                        return OttPiracyDecision(
                            shouldBlock = true,
                            blockType = if (isAmazonVideo) BlockType.PROHIBITED_OTT_WEB else BlockType.PROHIBITED_PIRACY_WEB,
                            navigateHome = false,
                            reason = if (isAmazonVideo) {
                                "Amazon Prime Video / miniTV path blocked ($normHost)"
                            } else {
                                "FMHY or piracy directory path blocked ($normHost)"
                            },
                            notificationText = if (isAmazonVideo) {
                                "OTT streaming platform blocked by Smaranam."
                            } else {
                                "Piracy directory blocked by Smaranam."
                            }
                        )
                    }
                }
            }
        }

        // 4. Redirect URL query-target inspection (e.g., l.instagram.com/?u=https://netflix.com,
        //    google.com/url?q=https://fmhy.net, link shortener landing previews)
        if (lowerUrl.isNotEmpty() && (lowerUrl.contains("http") || lowerUrl.contains("%2f"))) {
            val decoded = lowerUrl
                .replace("%3a", ":")
                .replace("%2f", "/")
                .replace("%2e", ".")
            val embeddedOtt = PROHIBITED_OTT_DOMAINS.firstOrNull { domain ->
                decoded.contains("://$domain") || decoded.contains(".$domain/")
            }
            if (embeddedOtt != null) {
                return OttPiracyDecision(
                    shouldBlock = true,
                    blockType = BlockType.PROHIBITED_OTT_WEB,
                    navigateHome = false,
                    reason = "Redirect to prohibited OTT platform blocked ($embeddedOtt)",
                    notificationText = "OTT streaming redirect blocked by Smaranam."
                )
            }
            val embeddedPiracy = PROHIBITED_PIRACY_DOMAINS.firstOrNull { domain ->
                decoded.contains("://$domain") || decoded.contains(".$domain/")
            }
            if (embeddedPiracy != null) {
                return OttPiracyDecision(
                    shouldBlock = true,
                    blockType = BlockType.PROHIBITED_PIRACY_WEB,
                    navigateHome = false,
                    reason = "Redirect to piracy/FMHY destination blocked ($embeddedPiracy)",
                    notificationText = "Piracy redirect blocked by Smaranam."
                )
            }
        }

        // 5. Structural piracy score for rotating unknown mirrors
        if (normHost.isNotEmpty()) {
            val piracyScore = MatureMediaCatalog.scorePiracyOrUnmoderatedMediaSite(
                host = normHost,
                fullUrl = fullUrl ?: normHost,
                visibleTextSnippets = visibleSnippets
            )
            if (piracyScore >= 6) {
                return OttPiracyDecision(
                    shouldBlock = true,
                    blockType = BlockType.PROHIBITED_PIRACY_WEB,
                    navigateHome = false,
                    reason = "Unmoderated streaming or piracy mirror blocked ($normHost)",
                    notificationText = "Piracy streaming site blocked by Smaranam."
                )
            }
        }

        // 6. Embedded WebView / URL-less page content inspection (OTT players & FMHY/piracy hubs)
        if (visibleSnippets.isNotEmpty()) {
            if (MatureMediaCatalog.isInAppPiracyAggregator(visibleSnippets)) {
                return OttPiracyDecision(
                    shouldBlock = true,
                    blockType = BlockType.PROHIBITED_OTT_OR_PIRACY_WEBVIEW,
                    navigateHome = false,
                    reason = "Piracy or FMHY hub detected inside WebView/page",
                    notificationText = "Piracy streaming hub blocked by Smaranam."
                )
            }
            if (isCustomTabOrWebView || normHost.isEmpty()) {
                val joined = visibleSnippets.take(40).joinToString(" ") { it.take(160) }.lowercase()
                val hasOttBrand = OTT_WEBVIEW_BRAND_MARKERS.any { joined.contains(it) }
                val hasPlayerCue = OTT_WEBVIEW_PLAYER_CUES.any { joined.contains(it) }
                if (hasOttBrand && hasPlayerCue) {
                    return OttPiracyDecision(
                        shouldBlock = true,
                        blockType = BlockType.PROHIBITED_OTT_OR_PIRACY_WEBVIEW,
                        navigateHome = false,
                        reason = "Embedded OTT streaming WebView detected",
                        notificationText = "OTT streaming WebView blocked by Smaranam."
                    )
                }
            }
        }

        return OttPiracyDecision(false)
    }

    fun isPreservedYouTubeHost(normalizedHost: String): Boolean {
        return normalizedHost == "youtube.com" ||
            normalizedHost.endsWith(".youtube.com") ||
            normalizedHost == "youtu.be" ||
            normalizedHost == "youtube-nocookie.com" ||
            normalizedHost.endsWith(".youtube-nocookie.com")
    }

    private fun matchesDomainSet(normalizedHost: String, domains: Set<String>): Boolean {
        if (normalizedHost in domains) return true
        for (d in domains) {
            if (normalizedHost.endsWith(".$d")) return true
        }
        return false
    }
}
