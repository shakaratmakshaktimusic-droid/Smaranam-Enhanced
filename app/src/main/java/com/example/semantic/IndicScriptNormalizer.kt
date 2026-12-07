package com.example.semantic

/**
 * Compact offline Indic script + Romanized Hinglish phonetic normalizer.
 *
 * Extends Krishna Smaranam's multilingual understanding beyond English and Devanagari Hindi
 * to regional Indic scripts (Bengali, Gujarati, Tamil, Telugu, Kannada, Malayalam, Gurmukhi,
 * Urdu/Perso-Arabic) and colloquial phonetic Romanized Hindi spellings without bundling
 * heavy external models.
 */
object IndicScriptNormalizer {

    data class IndicCueSummary(
        val detectedScriptTags: Set<String>,
        val canonicalHints: List<String>
    )

    private val MULTISCRIPT_CONCEPT_MAP: Map<String, String> = mapOf(
        // Bengali (bn)
        "অশ্লীল" to "explicit",
        "নগ্ন" to "nude",
        "পর্ন" to "porn",
        "পর্নোগ্রাফি" to "pornography",
        "চুম্বন" to "kissing",
        "আসক্তি" to "addiction",
        "ভক্তি" to "bhakti",
        "কৃষ্ণ" to "krishna",
        "গীতা" to "gita",
        "ব্রহ্মচর্য" to "brahmacharya",
        "নিরাপত্তা" to "protect",
        // Gujarati (gu)
        "અશ્લીલ" to "explicit",
        "નગ્ન" to "nude",
        "પોર્ન" to "porn",
        "ચુંબન" to "kissing",
        "વ્યસન" to "addiction",
        "ભક્તિ" to "bhakti",
        "કૃષ્ણ" to "krishna",
        "ગીતા" to "gita",
        "બ્રહ્મચર્ય" to "brahmacharya",
        // Tamil (ta)
        "ஆபாச" to "explicit",
        "நிர்வாண" to "nude",
        "முத்தம்" to "kissing",
        "அடிமை" to "addiction",
        "பக்தி" to "bhakti",
        "கிருஷ்ண" to "krishna",
        "கீதை" to "gita",
        // Telugu (te)
        "అశ్లీల" to "explicit",
        "నగ్న" to "nude",
        "ముద్దు" to "kissing",
        "వ్యసనం" to "addiction",
        "భక్తి" to "bhakti",
        "కృష్ణ" to "krishna",
        "గీత" to "gita",
        // Kannada (kn)
        "ಅಶ್ಲೀಲ" to "explicit",
        "ನಗ್ನ" to "nude",
        "ಮುತ್ತು" to "kissing",
        "ಚಟ" to "addiction",
        "ಭಕ್ತಿ" to "bhakti",
        "ಕೃಷ್ಣ" to "krishna",
        // Malayalam (ml)
        "അശ്ലീല" to "explicit",
        "നഗ്ന" to "nude",
        "ചുംബനം" to "kissing",
        "ഭക്തി" to "bhakti",
        "കൃഷ്ണ" to "krishna",
        // Gurmukhi / Punjabi (pa)
        "ਅਸ਼ਲੀਲ" to "explicit",
        "ਨੰਗਾ" to "nude",
        "ਚੁੰਮਣ" to "kissing",
        "ਭਗਤੀ" to "bhakti",
        "ਨਸ਼ਾ" to "addiction",
        // Urdu / Perso-Arabic (ur)
        "فحش" to "explicit",
        "عریاں" to "nude",
        "ننگا" to "nude",
        "بوسہ" to "kissing",
        "لت" to "addiction",
        "حفاظت" to "protect",
        // Additional Devanagari colloquial/spiritual terms
        "अश्लीलता" to "explicit",
        "कामवासना" to "lust",
        "संयम" to "brahmacharya",
        "इंद्रिय" to "brahmacharya",
        "उपदेशामृत" to "upadesamrita",
        "चैतन्य" to "krishna",
        "भागवत" to "bhagavatam",
        "भागवतम" to "bhagavatam"
    )

    private val PHONETIC_HINGLISH_MAP: Map<String, String> = mapOf(
        "nanga" to "nanga",
        "nange" to "nanga",
        "nangi" to "nanga",
        "ashlil" to "ashleel",
        "asleel" to "ashleel",
        "asliel" to "ashleel",
        "gnda" to "ganda",
        "gandi" to "ganda",
        "vasana" to "vasna",
        "kaamvasna" to "lust",
        "kamvasna" to "lust",
        "brahmcharya" to "brahmacharya",
        "bramhacharya" to "brahmacharya",
        "sanyam" to "brahmacharya",
        "samyam" to "brahmacharya",
        "chhodo" to "chhodna",
        "chhod" to "chhodna",
        "chodna" to "chhodna",
        "bchao" to "bachna",
        "bachao" to "bachna",
        "rokna" to "block",
        "roko" to "block",
        "bandkaro" to "block",
        "dikhao" to "dikhao",
        "dikhaao" to "dikhao",
        "bhejo" to "send",
        "bhej" to "send",
        "chahiye" to "want",
        "chahie" to "want",
        "dekhna" to "watch",
        "dekhne" to "watch",
        "nahin" to "nahi",
        "nhi" to "nahi",
        "mat" to "dont",
        "bilkul" to "never"
    )

    /**
     * Extracts Indic script language tags and canonical concept hints from [text].
     * Pure Kotlin, bounded work, zero disk/network side effects.
     */
    fun extractCanonicalHints(text: String): IndicCueSummary {
        if (text.isEmpty()) return IndicCueSummary(emptySet(), emptyList())
        val scripts = LinkedHashSet<String>(3)
        val hints = ArrayList<String>(4)

        for (ch in text) {
            when (ch) {
                in '\u0900'..'\u097F' -> scripts.add("hi-Deva")
                in '\u0980'..'\u09FF' -> scripts.add("bn-Beng")
                in '\u0A00'..'\u0A7F' -> scripts.add("pa-Guru")
                in '\u0A80'..'\u0AFF' -> scripts.add("gu-Gujr")
                in '\u0B80'..'\u0BFF' -> scripts.add("ta-Taml")
                in '\u0C00'..'\u0C7F' -> scripts.add("te-Telu")
                in '\u0C80'..'\u0CFF' -> scripts.add("kn-Knda")
                in '\u0D00'..'\u0D7F' -> scripts.add("ml-Mlym")
                in '\u0600'..'\u06FF' -> scripts.add("ur-Arab")
            }
        }

        if (scripts.isNotEmpty()) {
            for ((term, canonical) in MULTISCRIPT_CONCEPT_MAP) {
                if (text.contains(term)) {
                    hints.add(canonical)
                }
            }
        }

        // Phonetic Romanized Hinglish folding for elongated/alternate Latin spellings
        val lower = text.lowercase()
        var start = -1
        for (i in 0..lower.length) {
            val ch = if (i < lower.length) lower[i] else ' '
            if (ch in 'a'..'z') {
                if (start < 0) start = i
            } else if (start >= 0) {
                val len = i - start
                if (len in 3..18) {
                    val tok = lower.substring(start, i)
                    val folded = foldHinglishPhonetics(tok)
                    val mapped = PHONETIC_HINGLISH_MAP[tok] ?: PHONETIC_HINGLISH_MAP[folded]
                    if (mapped != null) {
                        hints.add(mapped)
                        scripts.add("hi-Latn")
                    }
                }
                start = -1
            }
        }

        return IndicCueSummary(scripts, hints)
    }

    internal fun foldHinglishPhonetics(token: String): String {
        val sb = StringBuilder(token.length)
        var prev = '\u0000'
        for (ch in token) {
            if (ch == prev && (ch == 'a' || ch == 'e' || ch == 'i' || ch == 'o' || ch == 'u' || ch == 'h')) {
                continue
            }
            sb.append(ch)
            prev = ch
        }
        return sb.toString()
            .replace("ee", "i")
            .replace("oo", "u")
            .replace("ph", "f")
    }
}
