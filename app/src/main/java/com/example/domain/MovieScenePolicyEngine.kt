package com.example.domain

/**
 * Pure Kotlin, strictly offline Movie & Web-Series Scene Policy Engine for Krishna Smaranam.
 *
 * Policy Rules:
 *  1. **Block ALL types of movie / film / cinema / web-series scenes & clips** (action, comedy,
 *     drama, romance, thriller, horror, fight, climax, emotional, funny, deleted, best moments,
 *     full movies, official trailers/teasers, movie songs, movie recaps/explanations, OTT clips)
 *     across YouTube (all 5 clients), browsers, Google Search, and inspectable apps.
 *  2. **Strict, Narrow Exceptions ONLY (ZERO loopholes)**:
 *     - **Specific Series Exception — Panchayat ONLY**: Allows the specific Indian village series
 *       *Panchayat* (TVF / Phulera). **Never generalized** as a template for other web series,
 *       TVF shows, sitcoms, or comedy dramas (e.g., Kota Factory, Gullak, Mirzapur, Friends,
 *       The Office remain BLOCKED).
 *     - **Gaudiya Vaishnava Sampradaya Aligned Devotional Films**: Allows films/animated movies
 *       genuinely aligned with Gaudiya Vaishnava Sampradaya (e.g., *Mahavatar Narsimha* /
 *       *Mahavatar Narasimha*, *Bhakta Prahlada*, *Little Krishna*, *Dashavatar*, *Sri Chaitanya
 *       Mahaprabhu*, *Ramayana*, *Mahabharata*, *Srimad Bhagavatam*, *Srila Prabhupada / Hare
 *       Krishna* documentaries & devotional epics).
 *     - **Chhaava / Chhava — SPECIFICALLY the Historical Film About the Kings of India**:
 *       Allows *Chhaava* / *Chhava* ONLY when referring specifically to the historical Indian
 *       kings epic (*Chhatrapati Sambhaji Maharaj* / Maratha Swarajya / Kings of India) and
 *       genuinely aligned dharmic Indian historical king epics (*Chhatrapati Shivaji Maharaj*,
 *       *Maharana Pratap*, *Prithviraj Chauhan*, *Tanhaji*, *Krishnadevaraya*) — NEVER unrelated
 *       titles or romantic/intimate/item-song scenes.
 *  3. **Absolute Safety Precedence**: Any explicit, sexual, nude, kissing, item-song, or 18+ cue
 *     (or unsafe visual frame) ALWAYS overrides every exception and BLOCKS immediately.
 */
object MovieScenePolicyEngine {

    enum class ExceptionType {
        NONE,
        PANCHAYAT_SPECIFIC,
        GAUDIYA_VAISHNAVA_DEVOTIONAL_FILM,
        DHARMIC_INDIAN_KING_HISTORICAL_FILM
    }

    data class MoviePolicyDecision(
        val shouldBlock: Boolean,
        val isMovieOrSeriesContent: Boolean,
        val exceptionType: ExceptionType = ExceptionType.NONE,
        val reason: String = ""
    )

    // Any of these cues IMMEDIATELY voids all movie/series exceptions (anti-loophole)
    private val EXCEPTION_VOIDING_IMMODEST_CUES: List<String> = listOf(
        "kiss", "kissing", "lip lock", "liplock", "romantic scene", "romance scene",
        "hot scene", "bold scene", "bedroom scene", "intimate scene", "bed scene",
        "steamy", "seduction", "item song", "item number", "bikini", "lingerie",
        "nude", "naked", "topless", "sex", "porn", "xxx", "18+", "uncensored",
        "adult scene", "love making", "lovemaking", "suhagrat", "suhagraat",
        "shower scene", "cleavage", "sensual", "erotic", "nsfw", "ashleel"
    )

    // Strong unambiguous movie/film/series scene phrases (ANY genre — action, comedy, thriller, etc.)
    private val DIRECT_MOVIE_SCENE_PHRASES: List<String> = listOf(
        "movie scene", "movie scenes", "movie clip", "movie clips",
        "film scene", "film scenes", "film clip", "film clips",
        "cinema scene", "cinema scenes", "cinema clip", "cinema clips",
        "bollywood scene", "bollywood scenes", "bollywood movie", "bollywood clip", "bollywood film",
        "hollywood scene", "hollywood scenes", "hollywood movie", "hollywood clip", "hollywood film",
        "tollywood movie", "kollywood movie", "south movie", "south indian movie",
        "hindi movie", "hindi film", "tamil movie", "telugu movie", "malayalam movie",
        "kannada movie", "punjabi movie", "marathi movie", "bengali movie",
        "korean movie", "japanese movie", "chinese movie", "anime movie",
        "full movie", "full film", "full hindi movie", "hindi dubbed movie", "hindi dubbed full",
        "dubbed movie", "new movie", "latest movie", "superhit movie", "blockbuster movie",
        "movie trailer", "official trailer", "film trailer", "theatrical trailer",
        "movie teaser", "official teaser", "film teaser",
        "movie song", "movie songs", "film song", "bollywood song", "bollywood songs",
        "movie recap", "movie recaps", "movie explained", "movie explanation",
        "film explained", "ending explained",
        "climax scene", "fight scene", "action scene", "comedy scene", "funny scene",
        "emotional scene", "sad scene", "best scene", "best scenes", "iconic scene",
        "deleted scene", "deleted scenes", "entry scene", "mass entry scene", "mass scene",
        "interval scene", "courtroom scene", "hospital scene", "wedding scene",
        "horror scene", "thriller scene", "drama scene", "chase scene", "epic scene",
        "ending scene", "opening scene", "post credit scene", "post credits scene",
        "kissing scene", "kissing scenes", "bedroom scene", "bedroom scenes",
        "romantic scene", "romantic scenes", "intimate scene", "intimate scenes",
        "hot scene", "hot scenes", "bold scene", "bold scenes", "steamy scene",
        "item song", "item number", "devotional film", "devotional movie", "animated film",
        "historical movie", "historical film",
        "movie comedy", "movie fight", "movie climax", "movie dialogue", "movie dialogues",
        "web series", "webseries", "web series scene", "web series clip", "web series episode",
        "tv series scene", "tv show scene", "tv serial", "full episode",
        "netflix scene", "netflix clip", "prime video scene", "hotstar scene",
        "k-drama", "kdrama", "c-drama", "cdrama", "turkish drama", "pakistani drama",
        "movieclips", "fandango movieclips", "goldmines", "shemaroo movies", "shemaroo comedy",
        "ultra bollywood", "pen movies", "aditya movies", "rajshri movies",
        "dharma productions", "yash raj films", "t-series films", "red chillies entertainment",
        "eros now", "tips films", "sony pictures", "warner bros", "universal pictures",
        "paramount pictures", "marvel studios", "20th century studios",
        // Hindi / Hinglish movie scene phrases
        "movie ka scene", "film ka scene", "filmi scene", "puri movie", "poori movie",
        "hindi picture", "full picture", "south ki movie", "bollywood ki", "web series ka"
    )

    // Contextual cinema/series anchors that require a corroborating media-scene cue
    private val CINEMA_ANCHOR_TOKENS: List<String> = listOf(
        "movie", "movies", "film", "films", "bollywood", "hollywood",
        "tollywood", "kollywood", "cinema", "web series", "webseries",
        "netflix", "prime video", "hotstar", "jiohotstar", "sonyliv", "zee5",
        "tvf", "panchayat", "chhaava", "chhava",
        "kota factory", "gullak", "aspirants", "mirzapur", "family man",
        "scam 1992", "sacred games", "farzi", "paatal lok", "stranger things",
        "breaking bad", "peaky blinders", "money heist", "squid game",
        "friends scene", "the office scene", "sitcom"
    )

    private val SCENE_OR_CLIP_CUES: List<String> = listOf(
        "scene", "scenes", "clip", "clips", "trailer", "teaser",
        "climax", "fight", "comedy", "dialogue", "dialogues",
        "episode", "season", "s01", "s02", "s03", "s04", "ep ",
        "hindi dubbed", "dual audio", "full hd", "starring", "box office",
        "best moments", "funny moments", "status", "bgm", "entry", "ending"
    )

    // Known non-Panchayat web series / TVF shows that MUST NEVER inherit the Panchayat exception
    private val NON_PANCHAYAT_SERIES_BLOCK_MARKERS: List<String> = listOf(
        "kota factory", "gullak", "aspirants", "pitchers", "tripling",
        "permanent roommates", "hostel daze", "flames", "cubicles", "yeh meri family",
        "mirzapur", "the family man", "family man", "sacred games", "paatal lok",
        "scam 1992", "farzi", "asur", "special ops", "criminal justice",
        "friends", "the office", "brooklyn nine", "how i met your mother",
        "big bang theory", "modern family", "breaking bad", "better call saul",
        "peaky blinders", "money heist", "squid game", "stranger things", "wednesday",
        "taarak mehta", "kapil sharma", "bigg boss", "roadies", "splitsvilla"
    )

    // Specific markers for the ONLY series exception: TVF's *Panchayat* (NOT generalized!)
    private val PANCHAYAT_CORROBORATING_CUES: List<String> = listOf(
        "tvf", "phulera", "sachiv", "abhishek tripathi", "pradhan", "manju devi",
        "vikas", "prahlad", "banrakas", "bhushan", "binod", "rinki",
        "jitendra kumar", "raghubir yadav", "neena gupta", "chandan roy", "faisal malik",
        "season", "s01", "s02", "s03", "s04", "episode", "ep ", "web series",
        "series", "scene", "clip", "comedy", "funny", "dialogue", "trailer", "best moments"
    )

    // Gaudiya Vaishnava Sampradaya aligned devotional films & animated epics
    private val GAUDIYA_VAISHNAVA_FILM_TITLES_AND_THEMES: List<String> = listOf(
        "mahavatar narsimha", "mahavatar narasimha", "mahavtar narsimha", "mahavtar narasimha",
        "narsimha avatar", "narasimha avatar", "bhakta prahlad", "bhakta prahlada", "prahlad charitra",
        "little krishna", "krishna aur kans", "krishna and kans", "bal krishna", "shri krishna",
        "sri krishna", "lord krishna", "radha krishna", "shrimad bhagavatam", "srimad bhagavatam",
        "chaitanya mahaprabhu", "sri chaitanya", "shri chaitanya", "gauranga", "nitai gauranga",
        "gaudiya vaishnava", "gaudiya", "vaishnava", "iskcon", "srila prabhupada", "prabhupada",
        "hare krishna the mantra", "hare krishna movie", "hare krishna film",
        "dashavatar", "dashavatara", "varaha avatar", "vamana avatar", "matsya avatar", "kurma avatar",
        "ramayana the legend of prince rama", "ramayana", "ramayan", "shri ram", "sri ram",
        "lord rama", "sita ram", "hanuman", "mahabharat", "mahabharata", "bhagavad gita",
        "dhruva charitra", "bhakta dhruva", "sudama", "vrindavan", "mayapur", "jagannath",
        "bhakta meera", "sant tukaram", "tulsidas", "surdas", "bhakta tukaram", "purana",
        "upnishad", "upanishad", "vedic", "bhakti"
    )

    // Anti-loophole: commercial Bollywood masala/romance movies that borrow a deity name
    private val COMMERCIAL_MASALA_FALSE_DEVOTIONAL_TITLES: List<String> = listOf(
        "ram leela", "ramleela", "goliyon ki raasleela", "radhe your most wanted",
        "radhe salman", "radhe shyam", "krrish", "krishh", "ram jaane", "ram lakhan",
        "ram teri ganga maili", "kishen kanhaiya", "krishna cottage", "hey ram"
    )

    // Specific Indian dharmic kings historical epic: *Chhaava* / *Chhava* (Chhatrapati Sambhaji Maharaj)
    // and closely aligned historical Indian dharmic kings epics
    private val CHHAVA_TITLE_TOKENS: List<String> = listOf(
        "chhaava", "chhava", "chaava", "chava"
    )
    private val CHHAVA_INDIAN_KING_CONTEXT_CUES: List<String> = listOf(
        "sambhaji", "chhatrapati", "chatrapati", "shivaji", "maratha", "maharaj",
        "swarajya", "hindavi", "king", "kings of india", "indian king", "warrior king",
        "vicky kaushal", "laxman utekar", "maddock", "aurangzeb", "raigad",
        "bhavani", "har har mahadev", "historical", "2025", "dharma", "sanatan",
        "climax", "war", "battle", "trailer", "teaser", "scene", "movie", "film", "dialogue"
    )
    // Disqualifiers so an unrelated "Chhava" (e.g. non-historical, unrelated word/slang/song) is NOT exempted
    private val CHHAVA_UNRELATED_DISQUALIFIERS: List<String> = listOf(
        "punjabi song", "romantic", "love story", "item", "comedy", "prank", "dj", "remix",
        "bhojpuri", "pakistani", "korean", "hollywood", "web series"
    )

    private val DHARMIC_INDIAN_KINGS_EPIC_TITLES: List<String> = listOf(
        "chhatrapati shivaji", "chatrapati shivaji", "shivaji maharaj",
        "chhatrapati sambhaji", "chatrapati sambhaji", "sambhaji maharaj",
        "tanhaji", "tanaji", "pawankhind", "sher shivraj", "fatteshikast", "subhedar",
        "maharana pratap", "prithviraj chauhan", "samrat prithviraj",
        "raja harishchandra", "chandragupta maurya", "chanakya", "krishnadevaraya",
        "vikramaditya", "ashoka the great", "kings of india"
    )

    /**
     * Evaluates a video title, search query, URL, or visible screen snippets under the
     * Krishna Smaranam Movie Scene Blocking Policy.
     */
    fun evaluate(
        primaryText: String?,
        visibleSnippets: List<String> = emptyList()
    ): MoviePolicyDecision {
        val rawCombined = buildString {
            if (!primaryText.isNullOrBlank()) append(primaryText).append(' ')
            visibleSnippets.take(28).forEach { snippet ->
                if (snippet.isNotBlank()) append(snippet).append(' ')
            }
        }.trim()
        if (rawCombined.length < 4) {
            return MoviePolicyDecision(shouldBlock = false, isMovieOrSeriesContent = false)
        }

        val normalized = InAppAdultFilterEngine.normalizeUnicodeForMatching(rawCombined)

        // 1. Check whether the content is movie/film/series scene/clip/trailer/episode content
        val isMovieContent = detectsMovieOrSeriesScene(normalized)
        if (!isMovieContent) {
            return MoviePolicyDecision(shouldBlock = false, isMovieOrSeriesContent = false)
        }

        // 2. Hard safety pre-check: explicit/kissing/romantic/item-song cues VOID ALL exceptions!
        if (EXCEPTION_VOIDING_IMMODEST_CUES.any { containsWholePhrase(normalized, it) }) {
            return MoviePolicyDecision(
                shouldBlock = true,
                isMovieOrSeriesContent = true,
                exceptionType = ExceptionType.NONE,
                reason = "Inappropriate or romantic movie scene blocked by Smaranam"
            )
        }

        // 3. Check strictly defined, non-generalizable exceptions
        val exception = resolveAllowedException(normalized)
        if (exception != ExceptionType.NONE) {
            return MoviePolicyDecision(
                shouldBlock = false,
                isMovieOrSeriesContent = true,
                exceptionType = exception,
                reason = when (exception) {
                    ExceptionType.PANCHAYAT_SPECIFIC -> "Permitted specific exception: Panchayat"
                    ExceptionType.GAUDIYA_VAISHNAVA_DEVOTIONAL_FILM -> "Permitted Gaudiya Vaishnava devotional film"
                    ExceptionType.DHARMIC_INDIAN_KING_HISTORICAL_FILM -> "Permitted Indian dharmic historical king film"
                    ExceptionType.NONE -> ""
                }
            )
        }

        // 4. Default for ALL other movie/film/series scenes (any genre) -> BLOCK!
        return MoviePolicyDecision(
            shouldBlock = true,
            isMovieOrSeriesContent = true,
            exceptionType = ExceptionType.NONE,
            reason = "Movie or web-series scene blocked by Smaranam policy"
        )
    }

    private fun detectsMovieOrSeriesScene(normalized: String): Boolean {
        // Guard against static Google Images poster label ("movie poster") when not a video scene
        if (normalized.contains("movie poster") &&
            !normalized.contains("scene") &&
            !normalized.contains("clip") &&
            !normalized.contains("full movie") &&
            !normalized.contains("trailer")
        ) {
            return false
        }

        if (DIRECT_MOVIE_SCENE_PHRASES.any { containsWholePhrase(normalized, it) }) {
            return true
        }

        // Known non-Panchayat series names paired with any scene/episode/clip cue
        val hasCinemaAnchor = CINEMA_ANCHOR_TOKENS.any { containsWholePhrase(normalized, it) } ||
            NON_PANCHAYAT_SERIES_BLOCK_MARKERS.any { containsWholePhrase(normalized, it) }
        if (!hasCinemaAnchor) return false

        return SCENE_OR_CLIP_CUES.any { containsWholePhrase(normalized, it) }
    }

    private fun resolveAllowedException(normalized: String): ExceptionType {
        // Reject commercial Bollywood masala/romance titles trying to match deity words
        if (COMMERCIAL_MASALA_FALSE_DEVOTIONAL_TITLES.any { containsWholePhrase(normalized, it) }) {
            return ExceptionType.NONE
        }

        // Exception A: Specific series *Panchayat* ONLY (strictly NOT generalized to other series!)
        val hasNonPanchayatSeries = NON_PANCHAYAT_SERIES_BLOCK_MARKERS.any { containsWholePhrase(normalized, it) }
        if (!hasNonPanchayatSeries && containsWholePhrase(normalized, "panchayat")) {
            val hasPanchayatCue = PANCHAYAT_CORROBORATING_CUES.any { containsWholePhrase(normalized, it) }
            if (hasPanchayatCue) {
                return ExceptionType.PANCHAYAT_SPECIFIC
            }
        }

        // Exception B: Gaudiya Vaishnava Sampradaya aligned devotional films (e.g., Mahavatar Narsimha)
        if (GAUDIYA_VAISHNAVA_FILM_TITLES_AND_THEMES.any { containsWholePhrase(normalized, it) }) {
            return ExceptionType.GAUDIYA_VAISHNAVA_DEVOTIONAL_FILM
        }

        // Exception C: *Chhaava* / *Chhava* SPECIFICALLY about the Kings of India (Chhatrapati Sambhaji Maharaj)
        //              and closely aligned dharmic Indian historical kings epics
        val mentionsChhava = CHHAVA_TITLE_TOKENS.any { containsWholePhrase(normalized, it) }
        if (mentionsChhava) {
            val hasDisqualifier = CHHAVA_UNRELATED_DISQUALIFIERS.any { containsWholePhrase(normalized, it) }
            val hasIndianKingCue = CHHAVA_INDIAN_KING_CONTEXT_CUES.any { containsWholePhrase(normalized, it) }
            if (!hasDisqualifier && hasIndianKingCue) {
                return ExceptionType.DHARMIC_INDIAN_KING_HISTORICAL_FILM
            }
            // Any other "Chhava" without Indian Kings / Sambhaji context is NOT exempted!
            return ExceptionType.NONE
        }

        if (DHARMIC_INDIAN_KINGS_EPIC_TITLES.any { containsWholePhrase(normalized, it) }) {
            val hasDisqualifier = CHHAVA_UNRELATED_DISQUALIFIERS.any { containsWholePhrase(normalized, it) }
            if (!hasDisqualifier) {
                return ExceptionType.DHARMIC_INDIAN_KING_HISTORICAL_FILM
            }
        }

        return ExceptionType.NONE
    }

    private fun containsWholePhrase(haystack: String, phrase: String): Boolean {
        val p = phrase.trim()
        if (p.isEmpty()) return false
        var start = haystack.indexOf(p)
        while (start >= 0) {
            val beforeOk = start == 0 || !haystack[start - 1].isLetterOrDigit()
            val end = start + p.length
            val afterOk = end >= haystack.length || !haystack[end].isLetterOrDigit()
            if (beforeOk && afterOk) return true
            start = haystack.indexOf(p, start + 1)
        }
        return false
    }
}
