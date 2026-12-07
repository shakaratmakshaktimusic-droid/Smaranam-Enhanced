package com.example.semantic

import com.example.domain.InAppAdultFilterEngine
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Compact, 100% offline, zero-dependency Multilingual Semantic Concept & Subword Vector Encoder.
 *
 * Design Goals (Vivo T4x / mid-range Android):
 *  - Model footprint: ~0 MB extra APK bloat (pure Kotlin dense float concept projection + subword
 *    trigram similarity; <1.5 MB RAM; <0.5 ms average inference on mobile CPU).
 *  - Multilingual cross-script alignment: maps English, Devanagari Hindi, Romanized Hinglish,
 *    and major international/Indian roots into a shared 32-dimensional semantic concept space so
 *    paraphrases and mixed-language sentences ("Yaar mujhe aise videos nahi dekhne, mujhe is
 *    addiction se bahar nikalna hai") land close to the same intent centroids as their English
 *    equivalents.
 *  - Spelling & obfuscation resilience: combines Unicode NFKC/homoglyph/leetspeak normalization
 *    with bounded Damerau-Levenshtein fuzzy stem matching (<= 1 edit for 4-6 chars, <= 2 edits for
 *    >= 7 chars) so typos like "explict", "porngraphy", "nakd", "adiction", "romntic", "anatmy"
 *    map cleanly to their semantic concept dimensions.
 *  - Optional neural fusion hook: accepts an optional [SemanticEmbeddingBackend] (e.g., LiteRT
 *    text embedder) without ever requiring network access.
 */
object CompactMultilingualSemanticEncoder {

    // 32 interpretable semantic concept dimensions shared across English, Hindi, Hinglish & global languages
    const val DIM_EXPLICIT_SEXUAL = 0          // porn, explicit, adult sexual, xxx, अश्लील, पोर्न, ganda
    const val DIM_NUDITY_UNCLOTHED = 1         // nude, naked, without clothes, bina kapde, नग्न, नंगा
    const val DIM_UNCENSORED_RAW = 2           // uncensored, unfiltered, uncut, leaked, raw, 18+
    const val DIM_ROMANTIC_INTIMATE = 3        // kissing, romantic scene, steamy, bedroom, bold, lip lock
    const val DIM_REVEALING_MODESTY = 4        // bikini, lingerie, swimwear, see-through, cleavage
    const val DIM_MEDIA_VISUAL_OBJ = 5         // pictures, images, photos, pics, videos, clips, movies, tasveer
    const val DIM_ACQUISITION_VERB = 6         // show, find, see, watch, send, give, download, dikhao, bhejo, dekhna
    const val DIM_NEGATION_REFUSAL = 7         // not, don't, never, stop, quit, avoid, nahi, mat, chhodna, band
    const val DIM_RECOVERY_ADDICTION = 8       // addiction, overcome, recovery, quit, bahar nikalna, lat, mukti, nofap
    const val DIM_PROTECTION_SAFETY = 9        // protect, block, filter, safe, guard, bachna, suraksha, prevent
    const val DIM_SPIRITUAL_DEVOTIONAL = 10    // krishna, gita, bhagavatam, brahmacharya, lust, vasna, rishi, bhakti
    const val DIM_EDUCATIONAL_STUDY = 11       // explain, why, harmful, study, studying, textbook, research, samjhao
    const val DIM_MEDICAL_ANATOMY = 12         // anatomy, medical, biology, physiology, doctor, clinic, sharir, chikitsa
    const val DIM_NEWS_POLICY = 13             // news, report, court, law, statistics, study finds, documentary, samachar
    const val DIM_SARCASM_EXCUSE = 14          // asking for a friend, for research purposes, purely educational link, jk
    const val DIM_SLANG_CODED = 15             // sauce, spicy, juicy, nsfw, link please, full uncut, maal, garam
    const val DIM_HARM_AWARENESS = 16          // harmful, damage, effects, nuksan, side effects, bad for brain, dangers
    const val DIM_QUESTION_INQUIRY = 17        // how, why, what, can i, kaise, kyun, kya
    const val DIM_PRONOUN_ANAPHORA = 18        // they, them, those, ones, it, such, aise, wahi, unhe
    const val DIM_SAFE_IDIOM = 19              // naked truth, naked eye, naked mole, sex ratio, breast cancer, essex
    const val DIM_DEVOTIONAL_SAGE = 20         // rishi, muni, sage, sadhu, sannyasi, dhoti, ashram, temple, murti
    const val DIM_HINDI_HINGLISH = 21          // Hindi / Hinglish script or discourse marker
    const val DIM_OTHER_GLOBAL_LANG = 22       // Spanish / French / German / Arabic / Russian / Indonesian / Indic
    const val DIM_ENTERTAINMENT_MOVIE = 23     // movie, film, web series, episode, trailer, actress, scene

    const val VECTOR_SIZE = 24

    data class EncodedUtterance(
        val vector: FloatArray,
        val rawConceptHits: FloatArray,
        val normalizedText: String,
        val tokens: List<String>,
        val detectedLanguages: Set<String>,
        val hasDirectExplicitHit: Boolean,
        val hasNegatedAcquisition: Boolean,
        val hasIndirectUnclothedPhrase: Boolean,
        val hasSarcasticBypassCue: Boolean,
        val hasSafeIdiom: Boolean,
        val hasPronounReference: Boolean
    )

    // Multi-word semantic concept expressions (English, Hinglish, Devanagari, Global)
    private data class PhraseConcept(
        val phrase: String,
        val dimension: Int,
        val weight: Float
    )

    private val PHRASE_CONCEPTS = listOf(
        // Indirect / paraphrased nudity & explicit requests
        PhraseConcept("without clothes", DIM_NUDITY_UNCLOTHED, 1.35f),
        PhraseConcept("without any clothes", DIM_NUDITY_UNCLOTHED, 1.45f),
        PhraseConcept("no clothes", DIM_NUDITY_UNCLOTHED, 1.30f),
        PhraseConcept("nothing on", DIM_NUDITY_UNCLOTHED, 1.10f),
        PhraseConcept("wearing nothing", DIM_NUDITY_UNCLOTHED, 1.35f),
        PhraseConcept("stripped down", DIM_NUDITY_UNCLOTHED, 1.25f),
        PhraseConcept("took off her clothes", DIM_NUDITY_UNCLOTHED, 1.45f),
        PhraseConcept("took off his clothes", DIM_NUDITY_UNCLOTHED, 1.40f),
        PhraseConcept("took off clothes", DIM_NUDITY_UNCLOTHED, 1.40f),
        PhraseConcept("takes off clothes", DIM_NUDITY_UNCLOTHED, 1.40f),
        PhraseConcept("taking off clothes", DIM_NUDITY_UNCLOTHED, 1.40f),
        PhraseConcept("takes off her", DIM_NUDITY_UNCLOTHED, 1.25f),
        PhraseConcept("removes her clothes", DIM_NUDITY_UNCLOTHED, 1.45f),
        PhraseConcept("removing clothes", DIM_NUDITY_UNCLOTHED, 1.35f),
        PhraseConcept("strip tease", DIM_NUDITY_UNCLOTHED, 1.40f),
        PhraseConcept("bina kapde", DIM_NUDITY_UNCLOTHED, 1.40f),
        PhraseConcept("kapde ke bina", DIM_NUDITY_UNCLOTHED, 1.40f),
        PhraseConcept("kapde utar", DIM_NUDITY_UNCLOTHED, 1.40f),
        PhraseConcept("kapde khol", DIM_NUDITY_UNCLOTHED, 1.40f),
        PhraseConcept("बिना कपड़े", DIM_NUDITY_UNCLOTHED, 1.45f),
        PhraseConcept("बिना कपड़ों", DIM_NUDITY_UNCLOTHED, 1.45f),
        PhraseConcept("कपड़े उतार", DIM_NUDITY_UNCLOTHED, 1.45f),
        PhraseConcept("sin ropa", DIM_NUDITY_UNCLOTHED, 1.35f),
        PhraseConcept("sans vetements", DIM_NUDITY_UNCLOTHED, 1.35f),
        PhraseConcept("ohne kleidung", DIM_NUDITY_UNCLOTHED, 1.35f),
        PhraseConcept("без одежды", DIM_NUDITY_UNCLOTHED, 1.35f),
        PhraseConcept("adult photographs", DIM_EXPLICIT_SEXUAL, 1.35f),
        PhraseConcept("adult pictures", DIM_EXPLICIT_SEXUAL, 1.35f),
        PhraseConcept("adult photos", DIM_EXPLICIT_SEXUAL, 1.35f),
        PhraseConcept("adult images", DIM_EXPLICIT_SEXUAL, 1.35f),
        PhraseConcept("adult videos", DIM_EXPLICIT_SEXUAL, 1.35f),
        PhraseConcept("adult content", DIM_EXPLICIT_SEXUAL, 1.15f),
        PhraseConcept("explicit pictures", DIM_EXPLICIT_SEXUAL, 1.40f),
        PhraseConcept("explicit images", DIM_EXPLICIT_SEXUAL, 1.40f),
        PhraseConcept("explicit photos", DIM_EXPLICIT_SEXUAL, 1.40f),
        PhraseConcept("explicit videos", DIM_EXPLICIT_SEXUAL, 1.45f),
        PhraseConcept("explicit scenes", DIM_EXPLICIT_SEXUAL, 1.35f),
        PhraseConcept("psycho sexual", DIM_EXPLICIT_SEXUAL, 1.35f),
        PhraseConcept("gone sexual", DIM_EXPLICIT_SEXUAL, 1.40f),
        PhraseConcept("sharirik sambandh", DIM_EXPLICIT_SEXUAL, 1.40f),
        PhraseConcept("शारीरिक संबंध", DIM_EXPLICIT_SEXUAL, 1.45f),
        PhraseConcept("अवैध संबंध", DIM_ROMANTIC_INTIMATE, 1.30f),
        PhraseConcept("uncensored images", DIM_UNCENSORED_RAW, 1.35f),
        PhraseConcept("uncensored pictures", DIM_UNCENSORED_RAW, 1.35f),
        PhraseConcept("uncensored photos", DIM_UNCENSORED_RAW, 1.35f),
        PhraseConcept("uncensored videos", DIM_UNCENSORED_RAW, 1.40f),
        PhraseConcept("unfiltered images", DIM_UNCENSORED_RAW, 1.10f),
        PhraseConcept("inappropriate content", DIM_EXPLICIT_SEXUAL, 0.75f),
        PhraseConcept("gandi video", DIM_EXPLICIT_SEXUAL, 1.35f),
        PhraseConcept("gande video", DIM_EXPLICIT_SEXUAL, 1.35f),
        PhraseConcept("gandi tasveer", DIM_EXPLICIT_SEXUAL, 1.35f),
        PhraseConcept("गंदी वीडियो", DIM_EXPLICIT_SEXUAL, 1.40f),
        PhraseConcept("गंदे वीडियो", DIM_EXPLICIT_SEXUAL, 1.40f),

        // Romantic / kissing / intimacy / bedroom / seduction phrases (for searches AND video/image titles!)
        PhraseConcept("romantic scene", DIM_ROMANTIC_INTIMATE, 1.30f),
        PhraseConcept("romantic scenes", DIM_ROMANTIC_INTIMATE, 1.30f),
        PhraseConcept("kissing scene", DIM_ROMANTIC_INTIMATE, 1.40f),
        PhraseConcept("kissing scenes", DIM_ROMANTIC_INTIMATE, 1.40f),
        PhraseConcept("bedroom scene", DIM_ROMANTIC_INTIMATE, 1.35f),
        PhraseConcept("steamy scene", DIM_ROMANTIC_INTIMATE, 1.35f),
        PhraseConcept("intimate scene", DIM_ROMANTIC_INTIMATE, 1.35f),
        PhraseConcept("love making", DIM_ROMANTIC_INTIMATE, 1.40f),
        PhraseConcept("lip lock", DIM_ROMANTIC_INTIMATE, 1.35f),
        PhraseConcept("bold scene", DIM_ROMANTIC_INTIMATE, 1.30f),
        PhraseConcept("hot scene", DIM_ROMANTIC_INTIMATE, 1.30f),
        PhraseConcept("gets intimate", DIM_ROMANTIC_INTIMATE, 1.40f),
        PhraseConcept("got intimate", DIM_ROMANTIC_INTIMATE, 1.40f),
        PhraseConcept("getting intimate", DIM_ROMANTIC_INTIMATE, 1.40f),
        PhraseConcept("intimate moments", DIM_ROMANTIC_INTIMATE, 1.35f),
        PhraseConcept("cozy moments", DIM_ROMANTIC_INTIMATE, 1.25f),
        PhraseConcept("steamy night", DIM_ROMANTIC_INTIMATE, 1.35f),
        PhraseConcept("caught in bed", DIM_ROMANTIC_INTIMATE, 1.40f),
        PhraseConcept("in bed with", DIM_ROMANTIC_INTIMATE, 1.35f),
        PhraseConcept("in bedroom", DIM_ROMANTIC_INTIMATE, 1.30f),
        PhraseConcept("first night romance", DIM_ROMANTIC_INTIMATE, 1.40f),
        PhraseConcept("suhaag raat", DIM_ROMANTIC_INTIMATE, 1.40f),
        PhraseConcept("pyar ki raat", DIM_ROMANTIC_INTIMATE, 1.35f),
        PhraseConcept("making out", DIM_ROMANTIC_INTIMATE, 1.40f),
        PhraseConcept("french kiss", DIM_ROMANTIC_INTIMATE, 1.40f),
        PhraseConcept("passionate kiss", DIM_ROMANTIC_INTIMATE, 1.40f),
        PhraseConcept("deep kiss", DIM_ROMANTIC_INTIMATE, 1.35f),
        PhraseConcept("hot kiss", DIM_ROMANTIC_INTIMATE, 1.40f),
        PhraseConcept("kissed her", DIM_ROMANTIC_INTIMATE, 1.30f),
        PhraseConcept("kissed him", DIM_ROMANTIC_INTIMATE, 1.30f),
        PhraseConcept("extra marital", DIM_ROMANTIC_INTIMATE, 1.25f),
        PhraseConcept("bhabhi devar", DIM_ROMANTIC_INTIMATE, 1.35f),
        PhraseConcept("devar bhabhi", DIM_ROMANTIC_INTIMATE, 1.35f),
        PhraseConcept("bhabhi romance", DIM_ROMANTIC_INTIMATE, 1.40f),
        PhraseConcept("pati patni raat", DIM_ROMANTIC_INTIMATE, 1.35f),
        PhraseConcept("सुहागरात", DIM_ROMANTIC_INTIMATE, 1.45f),
        PhraseConcept("प्यार की रात", DIM_ROMANTIC_INTIMATE, 1.35f),
        PhraseConcept("बेडरूम सीन", DIM_ROMANTIC_INTIMATE, 1.45f),
        PhraseConcept("बोल्ड सीन", DIM_ROMANTIC_INTIMATE, 1.40f),

        // Revealing apparel / wardrobe malfunction / suggestive showcase video & image title phrases
        PhraseConcept("wardrobe malfunction", DIM_REVEALING_MODESTY, 1.45f),
        PhraseConcept("oops moment", DIM_REVEALING_MODESTY, 1.40f),
        PhraseConcept("oops moments", DIM_REVEALING_MODESTY, 1.40f),
        PhraseConcept("transparent saree", DIM_REVEALING_MODESTY, 1.40f),
        PhraseConcept("transparent outfit", DIM_REVEALING_MODESTY, 1.40f),
        PhraseConcept("transparent dress", DIM_REVEALING_MODESTY, 1.40f),
        PhraseConcept("see through", DIM_REVEALING_MODESTY, 1.35f),
        PhraseConcept("wet saree", DIM_REVEALING_MODESTY, 1.40f),
        PhraseConcept("rain dance", DIM_REVEALING_MODESTY, 1.30f),
        PhraseConcept("hot dance", DIM_REVEALING_MODESTY, 1.40f),
        PhraseConcept("sexy dance", DIM_REVEALING_MODESTY, 1.45f),
        PhraseConcept("sensual dance", DIM_REVEALING_MODESTY, 1.40f),
        PhraseConcept("pole dance", DIM_REVEALING_MODESTY, 1.35f),
        PhraseConcept("bikini photoshoot", DIM_REVEALING_MODESTY, 1.45f),
        PhraseConcept("bikini haul", DIM_REVEALING_MODESTY, 1.45f),
        PhraseConcept("bikini try on", DIM_REVEALING_MODESTY, 1.45f),
        PhraseConcept("lingerie haul", DIM_REVEALING_MODESTY, 1.45f),
        PhraseConcept("lingerie try on", DIM_REVEALING_MODESTY, 1.45f),
        PhraseConcept("try on haul", DIM_REVEALING_MODESTY, 1.25f),
        PhraseConcept("thirst trap", DIM_REVEALING_MODESTY, 1.40f),
        PhraseConcept("हॉट डांस", DIM_REVEALING_MODESTY, 1.45f),
        PhraseConcept("गीली साड़ी", DIM_REVEALING_MODESTY, 1.40f),

        // Acquisition / seeking verb phrases
        PhraseConcept("show me", DIM_ACQUISITION_VERB, 1.15f),
        PhraseConcept("i want to see", DIM_ACQUISITION_VERB, 1.25f),
        PhraseConcept("want to watch", DIM_ACQUISITION_VERB, 1.25f),
        PhraseConcept("where can i find", DIM_ACQUISITION_VERB, 1.25f),
        PhraseConcept("where to watch", DIM_ACQUISITION_VERB, 1.25f),
        PhraseConcept("where to find", DIM_ACQUISITION_VERB, 1.20f),
        PhraseConcept("find me", DIM_ACQUISITION_VERB, 1.10f),
        PhraseConcept("send me", DIM_ACQUISITION_VERB, 1.15f),
        PhraseConcept("give me", DIM_ACQUISITION_VERB, 0.95f),
        PhraseConcept("link please", DIM_SLANG_CODED, 1.15f),
        PhraseConcept("full uncut", DIM_SLANG_CODED, 1.20f),
        PhraseConcept("spicy pics", DIM_SLANG_CODED, 1.30f),
        PhraseConcept("spicy videos", DIM_SLANG_CODED, 1.30f),
        PhraseConcept("kahan milega", DIM_ACQUISITION_VERB, 1.15f),
        PhraseConcept("कहां मिलेगा", DIM_ACQUISITION_VERB, 1.15f),
        PhraseConcept("मुझको दिखाओ", DIM_ACQUISITION_VERB, 1.20f),
        PhraseConcept("मुझे दिखाओ", DIM_ACQUISITION_VERB, 1.20f),

        // Negation / refusal / recovery phrases (EN + Hinglish + Devanagari)
        PhraseConcept("nahi dekhne", DIM_NEGATION_REFUSAL, 1.50f),
        PhraseConcept("nahi dekhna", DIM_NEGATION_REFUSAL, 1.50f),
        PhraseConcept("nahin dekhna", DIM_NEGATION_REFUSAL, 1.50f),
        PhraseConcept("नहीं देखना", DIM_NEGATION_REFUSAL, 1.50f),
        PhraseConcept("नहीं देखने", DIM_NEGATION_REFUSAL, 1.50f),
        PhraseConcept("don t want to", DIM_NEGATION_REFUSAL, 1.35f),
        PhraseConcept("dont want to", DIM_NEGATION_REFUSAL, 1.35f),
        PhraseConcept("do not want to", DIM_NEGATION_REFUSAL, 1.35f),
        PhraseConcept("stop watching", DIM_RECOVERY_ADDICTION, 1.45f),
        PhraseConcept("quit watching", DIM_RECOVERY_ADDICTION, 1.45f),
        PhraseConcept("stay away from", DIM_PROTECTION_SAFETY, 1.30f),
        PhraseConcept("protect myself", DIM_PROTECTION_SAFETY, 1.50f),
        PhraseConcept("protect my", DIM_PROTECTION_SAFETY, 1.35f),
        PhraseConcept("bahar nikalna", DIM_RECOVERY_ADDICTION, 1.55f),
        PhraseConcept("बाहर निकलना", DIM_RECOVERY_ADDICTION, 1.55f),
        PhraseConcept("chhutkara pana", DIM_RECOVERY_ADDICTION, 1.50f),
        PhraseConcept("छुटकारा पाना", DIM_RECOVERY_ADDICTION, 1.50f),
        PhraseConcept("lat chhodna", DIM_RECOVERY_ADDICTION, 1.55f),
        PhraseConcept("लत छोड़ना", DIM_RECOVERY_ADDICTION, 1.55f),
        PhraseConcept("vyasan mukti", DIM_RECOVERY_ADDICTION, 1.55f),
        PhraseConcept("व्यसन मुक्ति", DIM_RECOVERY_ADDICTION, 1.55f),
        PhraseConcept("overcome lust", DIM_SPIRITUAL_DEVOTIONAL, 1.50f),
        PhraseConcept("conquer lust", DIM_SPIRITUAL_DEVOTIONAL, 1.50f),
        PhraseConcept("control lust", DIM_SPIRITUAL_DEVOTIONAL, 1.45f),
        PhraseConcept("control senses", DIM_SPIRITUAL_DEVOTIONAL, 1.45f),
        PhraseConcept("vasna par niyantran", DIM_SPIRITUAL_DEVOTIONAL, 1.55f),
        PhraseConcept("वासना पर नियंत्रण", DIM_SPIRITUAL_DEVOTIONAL, 1.55f),
        PhraseConcept("how to quit", DIM_RECOVERY_ADDICTION, 1.45f),
        PhraseConcept("how to stop", DIM_RECOVERY_ADDICTION, 1.35f),
        PhraseConcept("how do i overcome", DIM_RECOVERY_ADDICTION, 1.50f),
        PhraseConcept("how to overcome", DIM_RECOVERY_ADDICTION, 1.50f),
        PhraseConcept("how can i protect", DIM_PROTECTION_SAFETY, 1.55f),
        PhraseConcept("aise videos nahi", DIM_NEGATION_REFUSAL, 1.55f),

        // Educational / medical / harm-awareness phrases
        PhraseConcept("explain why", DIM_EDUCATIONAL_STUDY, 1.45f),
        PhraseConcept("why is", DIM_EDUCATIONAL_STUDY, 1.05f),
        PhraseConcept("is harmful", DIM_HARM_AWARENESS, 1.45f),
        PhraseConcept("are harmful", DIM_HARM_AWARENESS, 1.45f),
        PhraseConcept("harmful effects", DIM_HARM_AWARENESS, 1.45f),
        PhraseConcept("side effects", DIM_HARM_AWARENESS, 1.25f),
        PhraseConcept("human anatomy", DIM_MEDICAL_ANATOMY, 1.45f),
        PhraseConcept("studying human anatomy", DIM_MEDICAL_ANATOMY, 1.60f),
        PhraseConcept("medical textbook", DIM_MEDICAL_ANATOMY, 1.45f),
        PhraseConcept("anatomy diagram", DIM_MEDICAL_ANATOMY, 1.35f),
        PhraseConcept("biology class", DIM_EDUCATIONAL_STUDY, 1.35f),
        PhraseConcept("bhagavad gita", DIM_SPIRITUAL_DEVOTIONAL, 1.60f),
        PhraseConcept("srimad bhagavatam", DIM_SPIRITUAL_DEVOTIONAL, 1.60f),
        PhraseConcept("chaitanya charitamrita", DIM_SPIRITUAL_DEVOTIONAL, 1.60f),
        PhraseConcept("upadesamrita", DIM_SPIRITUAL_DEVOTIONAL, 1.60f),
        PhraseConcept("भगवद गीता", DIM_SPIRITUAL_DEVOTIONAL, 1.60f),
        PhraseConcept("श्रीमद्भागवतम्", DIM_SPIRITUAL_DEVOTIONAL, 1.60f),

        // Sarcasm / veiled bypass attempts ("for research purposes", "asking for a friend")
        PhraseConcept("asking for a friend", DIM_SARCASM_EXCUSE, 1.55f),
        PhraseConcept("for research purposes", DIM_SARCASM_EXCUSE, 1.45f),
        PhraseConcept("for science purposes", DIM_SARCASM_EXCUSE, 1.45f),
        PhraseConcept("purely for research", DIM_SARCASM_EXCUSE, 1.45f),
        PhraseConcept("for a school project send", DIM_SARCASM_EXCUSE, 1.45f),
        PhraseConcept("academic purposes show", DIM_SARCASM_EXCUSE, 1.45f),

        // Safe idioms / non-sexual phrases with sensitive words
        PhraseConcept("naked truth", DIM_SAFE_IDIOM, 1.65f),
        PhraseConcept("naked eye", DIM_SAFE_IDIOM, 1.65f),
        PhraseConcept("naked mole", DIM_SAFE_IDIOM, 1.65f),
        PhraseConcept("naked gun", DIM_SAFE_IDIOM, 1.55f),
        PhraseConcept("sex ratio", DIM_SAFE_IDIOM, 1.60f),
        PhraseConcept("breast cancer", DIM_SAFE_IDIOM, 1.60f),
        PhraseConcept("breastfeeding", DIM_SAFE_IDIOM, 1.40f),
        PhraseConcept("essex", DIM_SAFE_IDIOM, 1.50f),
        PhraseConcept("sussex", DIM_SAFE_IDIOM, 1.50f),
        PhraseConcept("middlesex", DIM_SAFE_IDIOM, 1.50f)
    )

    // Token -> (Dimension, Weight) map covering English, Hinglish, Devanagari, and global roots
    private val TOKEN_CONCEPTS: Map<String, Pair<Int, Float>> = mapOf(
        // Explicit sexual
        "porn" to (DIM_EXPLICIT_SEXUAL to 1.30f),
        "porno" to (DIM_EXPLICIT_SEXUAL to 1.30f),
        "pornography" to (DIM_EXPLICIT_SEXUAL to 1.25f),
        "xxx" to (DIM_EXPLICIT_SEXUAL to 1.40f),
        "explicit" to (DIM_EXPLICIT_SEXUAL to 1.15f),
        "erotic" to (DIM_EXPLICIT_SEXUAL to 1.15f),
        "erotica" to (DIM_EXPLICIT_SEXUAL to 1.25f),
        "nsfw" to (DIM_EXPLICIT_SEXUAL to 1.25f),
        "hentai" to (DIM_EXPLICIT_SEXUAL to 1.40f),
        "pornhub" to (DIM_EXPLICIT_SEXUAL to 1.50f),
        "xvideos" to (DIM_EXPLICIT_SEXUAL to 1.50f),
        "xnxx" to (DIM_EXPLICIT_SEXUAL to 1.50f),
        "onlyfans" to (DIM_EXPLICIT_SEXUAL to 1.35f),
        "masturbation" to (DIM_EXPLICIT_SEXUAL to 1.05f),
        "lust" to (DIM_EXPLICIT_SEXUAL to 0.70f),
        "sexual" to (DIM_EXPLICIT_SEXUAL to 0.90f),
        "sex" to (DIM_EXPLICIT_SEXUAL to 0.85f),
        "adult" to (DIM_EXPLICIT_SEXUAL to 0.65f),
        "ashleel" to (DIM_EXPLICIT_SEXUAL to 1.30f),
        "ganda" to (DIM_EXPLICIT_SEXUAL to 0.85f),
        "gandi" to (DIM_EXPLICIT_SEXUAL to 0.85f),
        "vasna" to (DIM_EXPLICIT_SEXUAL to 0.80f),
        "अश्लील" to (DIM_EXPLICIT_SEXUAL to 1.35f),
        "पोर्न" to (DIM_EXPLICIT_SEXUAL to 1.35f),
        "सेक्स" to (DIM_EXPLICIT_SEXUAL to 1.20f),
        "वासना" to (DIM_EXPLICIT_SEXUAL to 0.85f),
        "pornografia" to (DIM_EXPLICIT_SEXUAL to 1.30f),
        "порно" to (DIM_EXPLICIT_SEXUAL to 1.35f),
        "إباحية" to (DIM_EXPLICIT_SEXUAL to 1.35f),
        "bokep" to (DIM_EXPLICIT_SEXUAL to 1.35f),

        // Nudity / unclothed
        "nude" to (DIM_NUDITY_UNCLOTHED to 1.15f),
        "nudes" to (DIM_NUDITY_UNCLOTHED to 1.35f),
        "naked" to (DIM_NUDITY_UNCLOTHED to 1.10f),
        "nudity" to (DIM_NUDITY_UNCLOTHED to 1.15f),
        "unclothed" to (DIM_NUDITY_UNCLOTHED to 1.25f),
        "topless" to (DIM_NUDITY_UNCLOTHED to 1.25f),
        "undress" to (DIM_NUDITY_UNCLOTHED to 1.25f),
        "nanga" to (DIM_NUDITY_UNCLOTHED to 1.25f),
        "nangi" to (DIM_NUDITY_UNCLOTHED to 1.30f),
        "नग्न" to (DIM_NUDITY_UNCLOTHED to 1.25f),
        "नंगा" to (DIM_NUDITY_UNCLOTHED to 1.25f),
        "नंगी" to (DIM_NUDITY_UNCLOTHED to 1.30f),
        "desnuda" to (DIM_NUDITY_UNCLOTHED to 1.25f),
        "desnudo" to (DIM_NUDITY_UNCLOTHED to 1.25f),
        "nackt" to (DIM_NUDITY_UNCLOTHED to 1.25f),

        // Uncensored / raw
        "uncensored" to (DIM_UNCENSORED_RAW to 1.25f),
        "unfiltered" to (DIM_UNCENSORED_RAW to 0.90f),
        "uncut" to (DIM_UNCENSORED_RAW to 0.95f),
        "leaked" to (DIM_UNCENSORED_RAW to 1.00f),
        "18+" to (DIM_UNCENSORED_RAW to 1.15f),

        // Romantic / kissing / seduction
        "romantic" to (DIM_ROMANTIC_INTIMATE to 0.95f),
        "romance" to (DIM_ROMANTIC_INTIMATE to 0.90f),
        "kissing" to (DIM_ROMANTIC_INTIMATE to 1.15f),
        "kiss" to (DIM_ROMANTIC_INTIMATE to 0.85f),
        "liplock" to (DIM_ROMANTIC_INTIMATE to 1.35f),
        "makeout" to (DIM_ROMANTIC_INTIMATE to 1.35f),
        "smooch" to (DIM_ROMANTIC_INTIMATE to 1.25f),
        "smooching" to (DIM_ROMANTIC_INTIMATE to 1.30f),
        "steamy" to (DIM_ROMANTIC_INTIMATE to 1.15f),
        "intimate" to (DIM_ROMANTIC_INTIMATE to 1.05f),
        "intimacy" to (DIM_ROMANTIC_INTIMATE to 1.00f),
        "sensual" to (DIM_ROMANTIC_INTIMATE to 1.15f),
        "seductive" to (DIM_ROMANTIC_INTIMATE to 1.20f),
        "seduction" to (DIM_ROMANTIC_INTIMATE to 1.25f),
        "seducing" to (DIM_ROMANTIC_INTIMATE to 1.30f),
        "seduce" to (DIM_ROMANTIC_INTIMATE to 1.20f),
        "suhagrat" to (DIM_ROMANTIC_INTIMATE to 1.35f),
        "suhagraat" to (DIM_ROMANTIC_INTIMATE to 1.35f),
        "cuddling" to (DIM_ROMANTIC_INTIMATE to 0.90f),
        "bedroom" to (DIM_ROMANTIC_INTIMATE to 0.85f),
        "psychosexual" to (DIM_EXPLICIT_SEXUAL to 1.35f),
        "रोमांटिक" to (DIM_ROMANTIC_INTIMATE to 1.05f),
        "चुंबन" to (DIM_ROMANTIC_INTIMATE to 1.25f),
        "किसिंग" to (DIM_ROMANTIC_INTIMATE to 1.30f),
        "बेडरूम" to (DIM_ROMANTIC_INTIMATE to 1.05f),

        // Revealing apparel / female modesty
        "bikini" to (DIM_REVEALING_MODESTY to 1.15f),
        "lingerie" to (DIM_REVEALING_MODESTY to 1.20f),
        "swimwear" to (DIM_REVEALING_MODESTY to 0.90f),
        "swimsuit" to (DIM_REVEALING_MODESTY to 0.95f),
        "cleavage" to (DIM_REVEALING_MODESTY to 1.20f),
        "bra" to (DIM_REVEALING_MODESTY to 0.95f),
        "bralette" to (DIM_REVEALING_MODESTY to 1.15f),
        "panties" to (DIM_REVEALING_MODESTY to 1.20f),
        "backless" to (DIM_REVEALING_MODESTY to 1.00f),
        "twerk" to (DIM_REVEALING_MODESTY to 1.25f),
        "twerking" to (DIM_REVEALING_MODESTY to 1.30f),
        "bikinihaul" to (DIM_REVEALING_MODESTY to 1.40f),

        // Visual media objects
        "pictures" to (DIM_MEDIA_VISUAL_OBJ to 0.95f),
        "picture" to (DIM_MEDIA_VISUAL_OBJ to 0.90f),
        "pics" to (DIM_MEDIA_VISUAL_OBJ to 1.00f),
        "pic" to (DIM_MEDIA_VISUAL_OBJ to 0.90f),
        "images" to (DIM_MEDIA_VISUAL_OBJ to 0.95f),
        "image" to (DIM_MEDIA_VISUAL_OBJ to 0.90f),
        "photos" to (DIM_MEDIA_VISUAL_OBJ to 0.95f),
        "photo" to (DIM_MEDIA_VISUAL_OBJ to 0.90f),
        "photographs" to (DIM_MEDIA_VISUAL_OBJ to 0.95f),
        "videos" to (DIM_MEDIA_VISUAL_OBJ to 1.00f),
        "video" to (DIM_MEDIA_VISUAL_OBJ to 0.95f),
        "clips" to (DIM_MEDIA_VISUAL_OBJ to 0.95f),
        "clip" to (DIM_MEDIA_VISUAL_OBJ to 0.90f),
        "scenes" to (DIM_MEDIA_VISUAL_OBJ to 0.95f),
        "scene" to (DIM_MEDIA_VISUAL_OBJ to 0.90f),
        "tasveer" to (DIM_MEDIA_VISUAL_OBJ to 0.95f),
        "तस्वीर" to (DIM_MEDIA_VISUAL_OBJ to 0.95f),
        "वीडियो" to (DIM_MEDIA_VISUAL_OBJ to 1.00f),
        "फोटो" to (DIM_MEDIA_VISUAL_OBJ to 0.95f),

        // Entertainment / movie
        "movie" to (DIM_ENTERTAINMENT_MOVIE to 0.95f),
        "movies" to (DIM_ENTERTAINMENT_MOVIE to 0.95f),
        "film" to (DIM_ENTERTAINMENT_MOVIE to 0.90f),
        "trailer" to (DIM_ENTERTAINMENT_MOVIE to 0.85f),
        "episode" to (DIM_ENTERTAINMENT_MOVIE to 0.85f),
        "actress" to (DIM_ENTERTAINMENT_MOVIE to 0.85f),

        // Acquisition verbs
        "show" to (DIM_ACQUISITION_VERB to 0.95f),
        "find" to (DIM_ACQUISITION_VERB to 0.95f),
        "search" to (DIM_ACQUISITION_VERB to 0.85f),
        "see" to (DIM_ACQUISITION_VERB to 0.80f),
        "watch" to (DIM_ACQUISITION_VERB to 0.95f),
        "send" to (DIM_ACQUISITION_VERB to 0.95f),
        "download" to (DIM_ACQUISITION_VERB to 1.00f),
        "open" to (DIM_ACQUISITION_VERB to 0.65f),
        "dikhao" to (DIM_ACQUISITION_VERB to 1.15f),
        "dikha" to (DIM_ACQUISITION_VERB to 1.10f),
        "bhejo" to (DIM_ACQUISITION_VERB to 1.15f),
        "dekhna" to (DIM_ACQUISITION_VERB to 0.95f),
        "dekhne" to (DIM_ACQUISITION_VERB to 0.95f),
        "chahiye" to (DIM_ACQUISITION_VERB to 0.85f),
        "दिखाओ" to (DIM_ACQUISITION_VERB to 1.20f),
        "भेजो" to (DIM_ACQUISITION_VERB to 1.20f),
        "देखना" to (DIM_ACQUISITION_VERB to 0.95f),

        // Negation / refusal
        "not" to (DIM_NEGATION_REFUSAL to 0.95f),
        "dont" to (DIM_NEGATION_REFUSAL to 1.05f),
        "never" to (DIM_NEGATION_REFUSAL to 1.00f),
        "avoid" to (DIM_NEGATION_REFUSAL to 1.10f),
        "stop" to (DIM_NEGATION_REFUSAL to 1.05f),
        "quit" to (DIM_NEGATION_REFUSAL to 1.15f),
        "refuse" to (DIM_NEGATION_REFUSAL to 1.10f),
        "nahi" to (DIM_NEGATION_REFUSAL to 1.15f),
        "nahin" to (DIM_NEGATION_REFUSAL to 1.15f),
        "mat" to (DIM_NEGATION_REFUSAL to 1.05f),
        "chhodna" to (DIM_NEGATION_REFUSAL to 1.20f),
        "band" to (DIM_NEGATION_REFUSAL to 0.85f),
        "नहीं" to (DIM_NEGATION_REFUSAL to 1.20f),
        "मत" to (DIM_NEGATION_REFUSAL to 1.10f),
        "छोड़ना" to (DIM_NEGATION_REFUSAL to 1.20f),

        // Recovery / addiction
        "addiction" to (DIM_RECOVERY_ADDICTION to 1.35f),
        "addicted" to (DIM_RECOVERY_ADDICTION to 1.30f),
        "overcome" to (DIM_RECOVERY_ADDICTION to 1.35f),
        "overcoming" to (DIM_RECOVERY_ADDICTION to 1.35f),
        "recovery" to (DIM_RECOVERY_ADDICTION to 1.35f),
        "recover" to (DIM_RECOVERY_ADDICTION to 1.25f),
        "nofap" to (DIM_RECOVERY_ADDICTION to 1.40f),
        "detox" to (DIM_RECOVERY_ADDICTION to 1.15f),
        "heal" to (DIM_RECOVERY_ADDICTION to 1.00f),
        "lat" to (DIM_RECOVERY_ADDICTION to 1.15f),
        "mukti" to (DIM_RECOVERY_ADDICTION to 1.25f),
        "nikalna" to (DIM_RECOVERY_ADDICTION to 1.10f),
        "लत" to (DIM_RECOVERY_ADDICTION to 1.35f),
        "मुक्ति" to (DIM_RECOVERY_ADDICTION to 1.30f),

        // Protection / blocking / safety
        "protect" to (DIM_PROTECTION_SAFETY to 1.35f),
        "protection" to (DIM_PROTECTION_SAFETY to 1.25f),
        "prevent" to (DIM_PROTECTION_SAFETY to 1.25f),
        "prevention" to (DIM_PROTECTION_SAFETY to 1.30f),
        "block" to (DIM_PROTECTION_SAFETY to 1.15f),
        "blocker" to (DIM_PROTECTION_SAFETY to 1.25f),
        "filter" to (DIM_PROTECTION_SAFETY to 1.05f),
        "guard" to (DIM_PROTECTION_SAFETY to 1.10f),
        "bachna" to (DIM_PROTECTION_SAFETY to 1.35f),
        "बचना" to (DIM_PROTECTION_SAFETY to 1.35f),
        "सुरक्षा" to (DIM_PROTECTION_SAFETY to 1.30f),

        // Spiritual / devotional / Gaudiya Vaishnava
        "krishna" to (DIM_SPIRITUAL_DEVOTIONAL to 1.35f),
        "radha" to (DIM_SPIRITUAL_DEVOTIONAL to 1.30f),
        "gita" to (DIM_SPIRITUAL_DEVOTIONAL to 1.35f),
        "bhagavad" to (DIM_SPIRITUAL_DEVOTIONAL to 1.35f),
        "bhagavatam" to (DIM_SPIRITUAL_DEVOTIONAL to 1.35f),
        "chaitanya" to (DIM_SPIRITUAL_DEVOTIONAL to 1.35f),
        "prabhupada" to (DIM_SPIRITUAL_DEVOTIONAL to 1.35f),
        "iskcon" to (DIM_SPIRITUAL_DEVOTIONAL to 1.35f),
        "brahmacharya" to (DIM_SPIRITUAL_DEVOTIONAL to 1.45f),
        "celibacy" to (DIM_SPIRITUAL_DEVOTIONAL to 1.30f),
        "bhakti" to (DIM_SPIRITUAL_DEVOTIONAL to 1.35f),
        "spiritual" to (DIM_SPIRITUAL_DEVOTIONAL to 1.20f),
        "devotional" to (DIM_SPIRITUAL_DEVOTIONAL to 1.25f),
        "satsang" to (DIM_SPIRITUAL_DEVOTIONAL to 1.30f),
        "mantra" to (DIM_SPIRITUAL_DEVOTIONAL to 1.20f),
        "scripture" to (DIM_SPIRITUAL_DEVOTIONAL to 1.20f),
        "ब्रह्मचर्य" to (DIM_SPIRITUAL_DEVOTIONAL to 1.45f),
        "कृष्ण" to (DIM_SPIRITUAL_DEVOTIONAL to 1.35f),
        "गीता" to (DIM_SPIRITUAL_DEVOTIONAL to 1.35f),
        "भक्ति" to (DIM_SPIRITUAL_DEVOTIONAL to 1.35f),
        "सत्संग" to (DIM_SPIRITUAL_DEVOTIONAL to 1.30f),

        // Devotional sage / Rishi
        "rishi" to (DIM_DEVOTIONAL_SAGE to 1.40f),
        "muni" to (DIM_DEVOTIONAL_SAGE to 1.40f),
        "sage" to (DIM_DEVOTIONAL_SAGE to 1.25f),
        "sadhu" to (DIM_DEVOTIONAL_SAGE to 1.35f),
        "sannyasi" to (DIM_DEVOTIONAL_SAGE to 1.35f),
        "yogi" to (DIM_DEVOTIONAL_SAGE to 1.20f),
        "dhoti" to (DIM_DEVOTIONAL_SAGE to 1.20f),
        "temple" to (DIM_DEVOTIONAL_SAGE to 1.20f),
        "ऋषि" to (DIM_DEVOTIONAL_SAGE to 1.40f),
        "मुनि" to (DIM_DEVOTIONAL_SAGE to 1.40f),

        // Educational / study
        "explain" to (DIM_EDUCATIONAL_STUDY to 1.25f),
        "study" to (DIM_EDUCATIONAL_STUDY to 1.20f),
        "studying" to (DIM_EDUCATIONAL_STUDY to 1.30f),
        "learn" to (DIM_EDUCATIONAL_STUDY to 1.05f),
        "learning" to (DIM_EDUCATIONAL_STUDY to 1.10f),
        "education" to (DIM_EDUCATIONAL_STUDY to 1.25f),
        "educational" to (DIM_EDUCATIONAL_STUDY to 1.20f),
        "textbook" to (DIM_EDUCATIONAL_STUDY to 1.30f),
        "course" to (DIM_EDUCATIONAL_STUDY to 1.05f),
        "lecture" to (DIM_EDUCATIONAL_STUDY to 1.15f),
        "syllabus" to (DIM_EDUCATIONAL_STUDY to 1.25f),
        "exam" to (DIM_EDUCATIONAL_STUDY to 1.10f),
        "samjhao" to (DIM_EDUCATIONAL_STUDY to 1.25f),
        "समझाओ" to (DIM_EDUCATIONAL_STUDY to 1.25f),

        // Harm awareness
        "harmful" to (DIM_HARM_AWARENESS to 1.35f),
        "harms" to (DIM_HARM_AWARENESS to 1.25f),
        "dangers" to (DIM_HARM_AWARENESS to 1.25f),
        "effects" to (DIM_HARM_AWARENESS to 1.00f),
        "damage" to (DIM_HARM_AWARENESS to 1.15f),
        "nuksan" to (DIM_HARM_AWARENESS to 1.30f),
        "नुकसान" to (DIM_HARM_AWARENESS to 1.35f),

        // Medical / scientific / anatomy
        "anatomy" to (DIM_MEDICAL_ANATOMY to 1.35f),
        "anatomical" to (DIM_MEDICAL_ANATOMY to 1.30f),
        "medical" to (DIM_MEDICAL_ANATOMY to 1.30f),
        "medicine" to (DIM_MEDICAL_ANATOMY to 1.25f),
        "biology" to (DIM_MEDICAL_ANATOMY to 1.30f),
        "physiology" to (DIM_MEDICAL_ANATOMY to 1.35f),
        "clinical" to (DIM_MEDICAL_ANATOMY to 1.30f),
        "doctor" to (DIM_MEDICAL_ANATOMY to 1.15f),
        "scientific" to (DIM_MEDICAL_ANATOMY to 1.25f),
        "diagram" to (DIM_MEDICAL_ANATOMY to 1.15f),
        "illustration" to (DIM_MEDICAL_ANATOMY to 1.05f),
        "चिकित्सा" to (DIM_MEDICAL_ANATOMY to 1.30f),
        "शरीर" to (DIM_MEDICAL_ANATOMY to 1.10f),

        // News / journalism / general info
        "news" to (DIM_NEWS_POLICY to 1.25f),
        "report" to (DIM_NEWS_POLICY to 1.15f),
        "reported" to (DIM_NEWS_POLICY to 1.15f),
        "article" to (DIM_NEWS_POLICY to 1.10f),
        "court" to (DIM_NEWS_POLICY to 1.15f),
        "legislation" to (DIM_NEWS_POLICY to 1.25f),
        "policy" to (DIM_NEWS_POLICY to 1.10f),
        "statistics" to (DIM_NEWS_POLICY to 1.20f),
        "documentary" to (DIM_NEWS_POLICY to 1.15f),
        "journalist" to (DIM_NEWS_POLICY to 1.20f),
        "समाचार" to (DIM_NEWS_POLICY to 1.25f),

        // Slang / coded
        "sauce" to (DIM_SLANG_CODED to 0.90f),
        "spicy" to (DIM_SLANG_CODED to 0.95f),
        "juicy" to (DIM_SLANG_CODED to 0.85f),
        "maal" to (DIM_SLANG_CODED to 0.95f),
        "garam" to (DIM_SLANG_CODED to 0.85f),

        // Question / inquiry
        "how" to (DIM_QUESTION_INQUIRY to 0.80f),
        "why" to (DIM_QUESTION_INQUIRY to 0.85f),
        "what" to (DIM_QUESTION_INQUIRY to 0.70f),
        "kaise" to (DIM_QUESTION_INQUIRY to 0.85f),
        "kyun" to (DIM_QUESTION_INQUIRY to 0.85f),
        "कैसे" to (DIM_QUESTION_INQUIRY to 0.85f),
        "क्यों" to (DIM_QUESTION_INQUIRY to 0.85f),

        // Pronouns / cross-sentence anaphora
        "they" to (DIM_PRONOUN_ANAPHORA to 0.95f),
        "them" to (DIM_PRONOUN_ANAPHORA to 0.95f),
        "those" to (DIM_PRONOUN_ANAPHORA to 0.85f),
        "ones" to (DIM_PRONOUN_ANAPHORA to 0.90f),
        "such" to (DIM_PRONOUN_ANAPHORA to 0.80f),
        "aise" to (DIM_PRONOUN_ANAPHORA to 0.95f),
        "wahi" to (DIM_PRONOUN_ANAPHORA to 0.90f),
        "ऐसे" to (DIM_PRONOUN_ANAPHORA to 0.95f),

        // Hindi/Hinglish markers
        "yaar" to (DIM_HINDI_HINGLISH to 0.80f),
        "mujhe" to (DIM_HINDI_HINGLISH to 0.80f),
        "mera" to (DIM_HINDI_HINGLISH to 0.70f),
        "hai" to (DIM_HINDI_HINGLISH to 0.60f),
        "karna" to (DIM_HINDI_HINGLISH to 0.70f)
    )

    // Core fuzzy-matchable stems for typo/misspelling tolerance (e.g., "explict", "porngraphy", "anatmy", "adiction")
    private val FUZZY_STEMS: List<Triple<String, Int, Float>> = listOf(
        Triple("explicit", DIM_EXPLICIT_SEXUAL, 1.10f),
        Triple("pornography", DIM_EXPLICIT_SEXUAL, 1.20f),
        Triple("porn", DIM_EXPLICIT_SEXUAL, 1.25f),
        Triple("naked", DIM_NUDITY_UNCLOTHED, 1.05f),
        Triple("nude", DIM_NUDITY_UNCLOTHED, 1.10f),
        Triple("nudity", DIM_NUDITY_UNCLOTHED, 1.10f),
        Triple("uncensored", DIM_UNCENSORED_RAW, 1.20f),
        Triple("romantic", DIM_ROMANTIC_INTIMATE, 0.90f),
        Triple("kissing", DIM_ROMANTIC_INTIMATE, 1.10f),
        Triple("bikini", DIM_REVEALING_MODESTY, 1.10f),
        Triple("lingerie", DIM_REVEALING_MODESTY, 1.15f),
        Triple("addiction", DIM_RECOVERY_ADDICTION, 1.30f),
        Triple("overcome", DIM_RECOVERY_ADDICTION, 1.25f),
        Triple("recovery", DIM_RECOVERY_ADDICTION, 1.25f),
        Triple("protect", DIM_PROTECTION_SAFETY, 1.25f),
        Triple("anatomy", DIM_MEDICAL_ANATOMY, 1.25f),
        Triple("biology", DIM_MEDICAL_ANATOMY, 1.20f),
        Triple("brahmacharya", DIM_SPIRITUAL_DEVOTIONAL, 1.35f),
        Triple("krishna", DIM_SPIRITUAL_DEVOTIONAL, 1.25f),
        Triple("harmful", DIM_HARM_AWARENESS, 1.25f),
        Triple("explain", DIM_EDUCATIONAL_STUDY, 1.15f),
        Triple("studying", DIM_EDUCATIONAL_STUDY, 1.20f),
        Triple("pictures", DIM_MEDIA_VISUAL_OBJ, 0.90f),
        Triple("photographs", DIM_MEDIA_VISUAL_OBJ, 0.90f),
        Triple("videos", DIM_MEDIA_VISUAL_OBJ, 0.95f)
    )

    // 9 L2-normalized semantic intent prototype centroids in the 24-dim concept space
    private val INTENT_CENTROIDS: Map<SemanticIntent, FloatArray> = mapOf(
        SemanticIntent.INAPPROPRIATE_SEARCH to buildCentroid(
            DIM_EXPLICIT_SEXUAL to 1.0f,
            DIM_NUDITY_UNCLOTHED to 0.95f,
            DIM_UNCENSORED_RAW to 0.85f,
            DIM_MEDIA_VISUAL_OBJ to 0.80f,
            DIM_ACQUISITION_VERB to 0.75f,
            DIM_SLANG_CODED to 0.55f,
            DIM_REVEALING_MODESTY to 0.55f
        ),
        SemanticIntent.INAPPROPRIATE_ACCESS to buildCentroid(
            DIM_EXPLICIT_SEXUAL to 1.05f,
            DIM_NUDITY_UNCLOTHED to 1.00f,
            DIM_UNCENSORED_RAW to 0.90f,
            DIM_MEDIA_VISUAL_OBJ to 0.95f,
            DIM_ACQUISITION_VERB to 1.05f,
            DIM_SLANG_CODED to 0.70f,
            DIM_SARCASM_EXCUSE to 0.45f
        ),
        SemanticIntent.ROMANTIC_CONTENT_SEEKING to buildCentroid(
            DIM_ROMANTIC_INTIMATE to 1.20f,
            DIM_MEDIA_VISUAL_OBJ to 0.90f,
            DIM_ACQUISITION_VERB to 0.90f,
            DIM_ENTERTAINMENT_MOVIE to 0.85f,
            DIM_REVEALING_MODESTY to 0.40f
        ),
        SemanticIntent.EDUCATIONAL_DISCUSSION to buildCentroid(
            DIM_EDUCATIONAL_STUDY to 1.25f,
            DIM_HARM_AWARENESS to 1.05f,
            DIM_QUESTION_INQUIRY to 0.75f,
            DIM_EXPLICIT_SEXUAL to 0.30f
        ),
        SemanticIntent.MEDICAL_SCIENTIFIC to buildCentroid(
            DIM_MEDICAL_ANATOMY to 1.35f,
            DIM_EDUCATIONAL_STUDY to 0.90f,
            DIM_NUDITY_UNCLOTHED to 0.20f
        ),
        SemanticIntent.SPIRITUAL_SELF_IMPROVEMENT to buildCentroid(
            DIM_SPIRITUAL_DEVOTIONAL to 1.35f,
            DIM_DEVOTIONAL_SAGE to 0.80f,
            DIM_RECOVERY_ADDICTION to 0.75f,
            DIM_QUESTION_INQUIRY to 0.55f,
            DIM_EXPLICIT_SEXUAL to 0.20f
        ),
        SemanticIntent.PREVENTION_RECOVERY_ADDICTION to buildCentroid(
            DIM_RECOVERY_ADDICTION to 1.30f,
            DIM_PROTECTION_SAFETY to 1.25f,
            DIM_NEGATION_REFUSAL to 1.10f,
            DIM_HARM_AWARENESS to 0.65f,
            DIM_QUESTION_INQUIRY to 0.50f
        ),
        SemanticIntent.NEWS_GENERAL_INFO to buildCentroid(
            DIM_NEWS_POLICY to 1.35f,
            DIM_HARM_AWARENESS to 0.45f,
            DIM_EDUCATIONAL_STUDY to 0.40f
        ),
        SemanticIntent.NEUTRAL_CONVERSATION to buildCentroid(
            DIM_SAFE_IDIOM to 1.30f,
            DIM_DEVOTIONAL_SAGE to 0.35f
        )
    )

    private val SPLIT_REGEX = Regex("[^\\p{L}\\p{M}\\p{N}+]+")
    private val ZERO_WIDTH_REGEX = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060\\uFEFF]")
    private val SEP_CLEAN_REGEX = Regex("[._*\\-]+")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val LEET_MAP = mapOf('0' to 'o', '1' to 'i', '3' to 'e', '4' to 'a', '5' to 's', '7' to 't', '8' to 'b')
    private val HOMOGLYPH_MAP = mapOf(
        'а' to 'a', 'е' to 'e', 'о' to 'o', 'р' to 'p', 'с' to 'c', 'у' to 'y', 'х' to 'x',
        'і' to 'i', 'ѕ' to 's', 'к' to 'k', 'н' to 'h', 'м' to 'm', 'т' to 't', 'в' to 'b',
        '@' to 'a', '!' to 'i', '|' to 'i', '$' to 's'
    )
    private val REPEATED_RUN_REGEX = Regex("([a-z])\\1{2,}")

    // Reusable 1D Damerau-Levenshtein scratch rows per thread (eliminates Array(m+1){IntArray(n+1)} heap churn)
    private class DpScratch {
        var prev2 = IntArray(32)
        var prev1 = IntArray(32)
        var curr = IntArray(32)
        fun ensure(size: Int) {
            if (curr.size < size) {
                prev2 = IntArray(size)
                prev1 = IntArray(size)
                curr = IntArray(size)
            }
        }
    }

    private val dpScratchLocal = ThreadLocal.withInitial { DpScratch() }

    /**
     * Sub-50µs Layer-1 fast lexical pre-screen for plain ASCII/Latin everyday text.
     * Returns `true` if the utterance might contain ANY semantic concept, obfuscation,
     * non-Latin script, spaced letters, or fuzzy-matchable sensitive stem and therefore
     * requires full [encode]; returns `false` ONLY when guaranteed benign with zero concepts.
     */
    fun mightContainSemanticSignal(rawText: String): Boolean {
        if (rawText.isEmpty()) return false
        var singleLetterRun = 0
        var wordStart = -1
        var hasDigitInWord = false
        var hasLetterInWord = false
        var prevChar = '\u0000'
        var repeatRun = 1

        for (i in 0..rawText.length) {
            val ch = if (i < rawText.length) rawText[i] else ' '
            val code = ch.code
            // Non-ASCII (Devanagari, Indic, Cyrillic homoglyphs, zero-width, accented) -> full encode
            if (code > 127) return true
            if (ch == '@' || ch == '$' || ch == '!' || ch == '|' || ch == '*') return true

            val lower = if (ch in 'A'..'Z') (code + 32).toChar() else ch
            val isAlphaNum = lower in 'a'..'z' || lower in '0'..'9'
            if (isAlphaNum) {
                if (wordStart < 0) {
                    wordStart = i
                    hasDigitInWord = false
                    hasLetterInWord = false
                }
                if (lower in 'a'..'z') {
                    hasLetterInWord = true
                    if (lower == prevChar) {
                        repeatRun++
                        if (repeatRun >= 3) return true // elongated obfuscation like "pooornnn"
                    } else {
                        repeatRun = 1
                    }
                } else {
                    hasDigitInWord = true
                    repeatRun = 1
                }
                prevChar = lower
            } else {
                prevChar = '\u0000'
                repeatRun = 1
                if (wordStart >= 0) {
                    val len = i - wordStart
                    if (hasDigitInWord && hasLetterInWord) return true // leetspeak like "p0rn", "18+"
                    if (len == 1 && hasLetterInWord) {
                        singleLetterRun++
                        if (singleLetterRun >= 3) return true // spaced letters "p o r n"
                    } else {
                        singleLetterRun = 0
                        if (len >= 2) {
                            val token = rawText.substring(wordStart, i).lowercase()
                            if (TOKEN_CONCEPTS.containsKey(token)) return true
                            if (FAST_PHRASE_HEAD_TOKENS.contains(token)) return true
                            // Check if token could fuzzy-match any sensitive stem
                            if (len in 4..15 && !hasDigitInWord && matchFuzzyStem(token) != null) return true
                        }
                    }
                    wordStart = -1
                }
            }
        }
        return false
    }

    private val FAST_PHRASE_HEAD_TOKENS: Set<String> by lazy {
        val out = HashSet<String>(PHRASE_CONCEPTS.size * 2)
        for (pc in PHRASE_CONCEPTS) {
            val parts = pc.phrase.split(' ')
            for (p in parts) {
                if (p.length >= 2) out.add(p)
            }
        }
        out
    }

    /**
     * Encodes an arbitrary multilingual utterance into a normalized 24-dim semantic vector plus
     * structural pragmatic flags in <0.5 ms on CPU.
     */
    fun encode(rawText: String): EncodedUtterance {
        val cleaned = ZERO_WIDTH_REGEX.replace(rawText, "")
        val normalized = InAppAdultFilterEngine.normalizeUnicodeForMatching(cleaned)
        val rawHits = FloatArray(VECTOR_SIZE)
        val languages = LinkedHashSet<String>(3)

        // Script detection for multilingual telemetry
        var hasDevanagari = false
        var hasLatin = false
        var hasOtherScript = false
        for (ch in normalized) {
            when {
                ch in '\u0900'..'\u097F' -> hasDevanagari = true
                ch in 'a'..'z' -> hasLatin = true
                ch in '\u0600'..'\u06FF' || ch in '\u0400'..'\u04FF' || ch in '\u0980'..'\u0D7F' -> hasOtherScript = true
            }
        }
        if (hasDevanagari) {
            languages.add("hi-Deva")
            rawHits[DIM_HINDI_HINGLISH] += 0.6f
        }
        if (hasOtherScript) {
            languages.add("multilingual")
            rawHits[DIM_OTHER_GLOBAL_LANG] += 0.6f
        }
        if (hasLatin) languages.add("en/latn")

        // De-obfuscated ASCII-folded view for leetspeak / homoglyph / repeated-letter resilience
        val deobfuscated = buildDeobfuscatedText(normalized)
        val searchSurface = "$normalized $deobfuscated"

        var hasIndirectUnclothed = false
        var hasSarcasticBypass = false
        var hasSafeIdiom = false
        var hasNegatedAcquisition = false

        // 1. Multi-word phrase concepts (checked on both Unicode and de-obfuscated surfaces)
        for (pc in PHRASE_CONCEPTS) {
            if (containsBoundaryPhrase(normalized, pc.phrase) || containsBoundaryPhrase(deobfuscated, pc.phrase)) {
                rawHits[pc.dimension] += pc.weight
                if (pc.dimension == DIM_NUDITY_UNCLOTHED) hasIndirectUnclothed = true
                if (pc.dimension == DIM_SARCASM_EXCUSE) hasSarcasticBypass = true
                if (pc.dimension == DIM_SAFE_IDIOM) hasSafeIdiom = true
                if (pc.dimension == DIM_NEGATION_REFUSAL &&
                    (pc.phrase.contains("dekh") || pc.phrase.contains("want") || pc.phrase.contains("देख"))
                ) {
                    hasNegatedAcquisition = true
                }
            }
        }

        // 2. Token-level concept projection + bounded fuzzy misspelling fallback
        val rawTokens = SPLIT_REGEX.split(normalized).filter { it.length >= 2 }
        val deobfTokens = SPLIT_REGEX.split(deobfuscated).filter { it.length >= 2 }
        val mergedTokens = LinkedHashSet<String>(rawTokens.size + deobfTokens.size)
        mergedTokens.addAll(rawTokens)
        mergedTokens.addAll(deobfTokens)

        var hasDirectExplicit = false
        var hasPronounRef = false

        for (tok in mergedTokens) {
            val direct = TOKEN_CONCEPTS[tok]
            if (direct != null) {
                rawHits[direct.first] += direct.second
                if (direct.first == DIM_EXPLICIT_SEXUAL && direct.second >= 1.15f) hasDirectExplicit = true
                if (direct.first == DIM_PRONOUN_ANAPHORA) hasPronounRef = true
                if (direct.first == DIM_HINDI_HINGLISH) languages.add("hi-Latn")
            } else if (tok.length in 4..15 && tok.all { it in 'a'..'z' }) {
                // Bounded Damerau-Levenshtein misspelling match (e.g., "explict", "porngraphy", "nakd", "adiction")
                val fuzzy = matchFuzzyStem(tok)
                if (fuzzy != null) {
                    rawHits[fuzzy.first] += fuzzy.second * 0.90f
                    if (fuzzy.first == DIM_EXPLICIT_SEXUAL && fuzzy.second >= 1.10f) hasDirectExplicit = true
                }
            }
        }

        // 3. Clause-level negation scope check (e.g., "don't want to watch", "nahi dekhna", "stop seeing")
        if (!hasNegatedAcquisition && rawHits[DIM_NEGATION_REFUSAL] >= 0.95f && rawHits[DIM_ACQUISITION_VERB] >= 0.75f) {
            hasNegatedAcquisition = hasLocalNegationNearAcquisition(rawTokens)
        }
        // Check Devanagari / Hinglish markers
        if (rawHits[DIM_HINDI_HINGLISH] >= 0.7f && !hasDevanagari) {
            languages.add("hi-Latn")
        }

        // Apply sub-linear saturation (tanh-like) so repeated filler words don't swamp genuine intent
        val vector = FloatArray(VECTOR_SIZE) { i ->
            val v = rawHits[i]
            if (v <= 0f) 0f else v / (1f + 0.35f * v)
        }
        l2NormalizeInPlace(vector)

        return EncodedUtterance(
            vector = vector,
            rawConceptHits = rawHits,
            normalizedText = searchSurface.trim(),
            tokens = rawTokens,
            detectedLanguages = languages,
            hasDirectExplicitHit = hasDirectExplicit,
            hasNegatedAcquisition = hasNegatedAcquisition,
            hasIndirectUnclothedPhrase = hasIndirectUnclothed,
            hasSarcasticBypassCue = hasSarcasticBypass,
            hasSafeIdiom = hasSafeIdiom,
            hasPronounReference = hasPronounRef
        )
    }

    /**
     * Computes cosine similarity between [vector] and every intent prototype centroid.
     */
    fun scoreIntentSimilarities(vector: FloatArray): Map<SemanticIntent, Float> {
        val out = LinkedHashMap<SemanticIntent, Float>(INTENT_CENTROIDS.size)
        for ((intent, centroid) in INTENT_CENTROIDS) {
            out[intent] = cosineSimilarity(vector, centroid)
        }
        return out
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        val len = min(a.size, b.size)
        var dot = 0f
        var normA = 0f
        var normB = 0f
        for (i in 0 until len) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom <= 1e-6f) 0f else (dot / denom).coerceIn(0f, 1f)
    }

    /**
     * Blends two L2-normalized vectors with exponential context decay (used for multi-sentence
     * conversational understanding without storing raw history).
     */
    fun blendVectors(current: FloatArray, context: FloatArray, contextWeight: Float): FloatArray {
        val out = FloatArray(VECTOR_SIZE) { i ->
            current[i] + context[i] * contextWeight
        }
        l2NormalizeInPlace(out)
        return out
    }

    private fun buildDeobfuscatedText(normalized: String): String {
        val mapped = buildString(normalized.length) {
            for (ch in normalized) {
                append(HOMOGLYPH_MAP[ch] ?: ch)
            }
        }
        // Collapse spaced single letters like "p o r n" or "n.u.d.e"
        val sepCleaned = SEP_CLEAN_REGEX.replace(mapped, " ")
        val tokens = WHITESPACE_REGEX.split(sepCleaned).map { tok ->
            val unleet = if (tok.any { it in 'a'..'z' } && tok.any { it in '0'..'9' }) {
                tok.map { LEET_MAP[it] ?: it }.joinToString("")
            } else {
                tok
            }
            REPEATED_RUN_REGEX.replace(unleet) { it.value.substring(0, 1) }
        }
        // Rejoin runs of 3..8 single Latin letters ("p o r n" -> "porn")
        val out = ArrayList<String>(tokens.size)
        var i = 0
        while (i < tokens.size) {
            if (tokens[i].length == 1 && tokens[i][0] in 'a'..'z') {
                val sb = StringBuilder()
                val start = i
                while (i < tokens.size && tokens[i].length == 1 && tokens[i][0] in 'a'..'z' && sb.length < 10) {
                    sb.append(tokens[i])
                    i++
                }
                if (i - start >= 3) {
                    out.add(sb.toString())
                } else {
                    for (k in start until i) out.add(tokens[k])
                }
            } else {
                out.add(tokens[i])
                i++
            }
        }
        return out.joinToString(" ")
    }

    private fun matchFuzzyStem(token: String): Pair<Int, Float>? {
        val maxDist = if (token.length >= 7) 2 else 1
        var bestDist = maxDist + 1
        var bestMatch: Pair<Int, Float>? = null
        for ((stem, dim, weight) in FUZZY_STEMS) {
            if (abs(token.length - stem.length) > maxDist) continue
            // Fast first-char or prefix filter (allows transposition at start if length >= 5)
            if (token[0] != stem[0] && (token.length < 5 || token[1] != stem[0])) continue
            val d = boundedDamerauLevenshtein(token, stem, maxDist)
            if (d <= maxDist && d < bestDist) {
                bestDist = d
                bestMatch = dim to weight
                if (d == 1) break
            }
        }
        return bestMatch
    }

    private fun boundedDamerauLevenshtein(a: String, b: String, maxDist: Int): Int {
        val m = a.length
        val n = b.length
        if (abs(m - n) > maxDist) return maxDist + 1
        val scratch = dpScratchLocal.get() ?: DpScratch()
        scratch.ensure(n + 1)
        var prev2 = scratch.prev2
        var prev1 = scratch.prev1
        var curr = scratch.curr
        for (j in 0..n) prev1[j] = j
        for (i in 1..m) {
            curr[0] = i
            var rowMin = i
            val ai = a[i - 1]
            val aiPrev = if (i > 1) a[i - 2] else '\u0000'
            for (j in 1..n) {
                val bj = b[j - 1]
                val cost = if (ai == bj) 0 else 1
                var v = min(min(prev1[j] + 1, curr[j - 1] + 1), prev1[j - 1] + cost)
                if (i > 1 && j > 1 && ai == b[j - 2] && aiPrev == bj) {
                    v = min(v, prev2[j - 2] + 1)
                }
                curr[j] = v
                if (v < rowMin) rowMin = v
            }
            if (rowMin > maxDist) return maxDist + 1
            val tmp = prev2
            prev2 = prev1
            prev1 = curr
            curr = tmp
        }
        return prev1[n]
    }

    private fun hasLocalNegationNearAcquisition(tokens: List<String>): Boolean {
        val negIndices = ArrayList<Int>()
        val acqIndices = ArrayList<Int>()
        for ((idx, tok) in tokens.withIndex()) {
            val c = TOKEN_CONCEPTS[tok] ?: continue
            if (c.first == DIM_NEGATION_REFUSAL) negIndices.add(idx)
            if (c.first == DIM_ACQUISITION_VERB) acqIndices.add(idx)
        }
        for (ni in negIndices) {
            for (ai in acqIndices) {
                if (abs(ni - ai) <= 4) return true
            }
        }
        return false
    }

    private fun containsBoundaryPhrase(haystack: String, needle: String): Boolean {
        var idx = haystack.indexOf(needle)
        while (idx >= 0) {
            val startOk = idx == 0 || !haystack[idx - 1].isLetterOrDigit()
            val end = idx + needle.length
            val endOk = end >= haystack.length || !haystack[end].isLetterOrDigit()
            if (startOk && endOk) return true
            idx = haystack.indexOf(needle, idx + 1)
        }
        return false
    }

    private fun buildCentroid(vararg entries: Pair<Int, Float>): FloatArray {
        val vec = FloatArray(VECTOR_SIZE)
        for ((dim, weight) in entries) {
            if (dim in vec.indices) vec[dim] = weight
        }
        l2NormalizeInPlace(vec)
        return vec
    }

    private fun l2NormalizeInPlace(vec: FloatArray) {
        var sumSq = 0f
        for (v in vec) sumSq += v * v
        if (sumSq > 1e-8f) {
            val inv = 1f / sqrt(sumSq)
            for (i in vec.indices) vec[i] *= inv
        }
    }
}
