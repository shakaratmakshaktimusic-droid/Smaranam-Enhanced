package com.example.domain

import androidx.compose.runtime.Immutable
import java.util.concurrent.atomic.AtomicInteger

enum class DevotionalPillar(val label: String) {
    KRISHNA_SMARANAM("Krishna-Smaranam"),
    ACTIVE_SERVICE("Active Service"),
    STEADY_MIND("Steady Mind"),
    SADHU_SANGA("Sadhu-Sanga")
}

@Immutable
data class VedabaseVerseRef(
    val id: String,
    val citation: String,
    val vedabaseUrl: String,
    val pillar: DevotionalPillar
)

@Immutable
data class DevotionalVerse(
    val id: String,
    val citation: String,
    val vedabaseUrl: String,
    val pillar: DevotionalPillar,
    val sanskritIast: String,
    val englishTranslation: String,
    val fromLiveVedabase: Boolean = false
)

/**
 * Curated Gaudiya Vaishnava Krishna-smaranam library:
 *  - 108 authentic canonical Vedabase.io verse references across Bhagavad-gita (40),
 *    Srimad-Bhagavatam (32), Sri Caitanya-caritamrta (25), and Sri Upadesamrta (11),
 *    covering Krishna-smaranam, active offered service (yukta-vairagya), steadiness
 *    of mind, and devotee association (sadhu-sanga).
 *  - Pre-verified offline bank of authentic IAST Sanskrit shlokas + Srila Prabhupada
 *    translations (zero invented quotes) used instantly before or without internet.
 *  - Rotating gentle, active-service Krishna-smaranam reminders for blocked moments.
 *  - Exact four-line Hare Krishna Mahamantra for silent remembrance.
 */
object KrishnaSmaranamCatalog {

    val MAHAMANTRA_LINES: List<String> = listOf(
        "Hare Krishna Hare Krishna",
        "Krishna Krishna Hare Hare",
        "Hare Rama Hare Rama",
        "Rama Rama Hare Hare"
    )

    val MAHAMANTRA_TEXT: String = MAHAMANTRA_LINES.joinToString("\n")

    /**
     * Rotating, guilt-free active-service & sadhu-sanga reminders shown when a
     * distraction is gently paused or evicted.
     */
    val ACTIVE_SERVICE_REMINDERS: List<String> = listOf(
        "Pause. Remember Sri Krishna — now return to active service.",
        "Smartavyah satatam visnur — never forget Krishna; act with purpose (BG 8.7).",
        "Offer this study and practical duty to Sri Krishna (BG 9.27).",
        "Step away from the screen — pick up your japa beads or return to your duty.",
        "Real results come from steady active service, not passive scrolling.",
        "Remember Sri Krishna and seek real sadhu-sanga over digital distraction.",
        "Withdraw the flickering mind gently and engage it in offered work (BG 6.26).",
        "Use this moment for Krishna: finish your task, read a page of Gita, or call a devotee."
    )

    private val reminderCursor = AtomicInteger(0)

    fun nextActiveServiceReminder(seed: Int? = null): String {
        val idx = if (seed != null) {
            Math.floorMod(seed, ACTIVE_SERVICE_REMINDERS.size)
        } else {
            Math.floorMod(reminderCursor.getAndIncrement(), ACTIVE_SERVICE_REMINDERS.size)
        }
        return ACTIVE_SERVICE_REMINDERS[idx]
    }

    /**
     * Pre-verified offline bank of authentic Bhaktivedanta VedaBase verses (IAST Sanskrit +
     * Srila Prabhupada's exact English translations + exact citations).
     */
    val VERIFIED_OFFLINE_VERSES: List<DevotionalVerse> = listOf(
        DevotionalVerse(
            id = "bg_9_27",
            citation = "Bhagavad-gita 9.27",
            vedabaseUrl = "https://vedabase.io/en/library/bg/9/27/",
            pillar = DevotionalPillar.ACTIVE_SERVICE,
            sanskritIast = "yat karoṣi yad aśnāsi yaj juhoṣi dadāsi yat\nyat tapasyasi kaunteya tat kuruṣva mad-arpaṇam",
            englishTranslation = "Whatever you do, whatever you eat, whatever you offer or give away, and whatever austerities you perform — do that, O son of Kunti, as an offering to Me."
        ),
        DevotionalVerse(
            id = "bg_8_7",
            citation = "Bhagavad-gita 8.7",
            vedabaseUrl = "https://vedabase.io/en/library/bg/8/7/",
            pillar = DevotionalPillar.ACTIVE_SERVICE,
            sanskritIast = "tasmāt sarveṣu kāleṣu mām anusmara yudhya ca\nmayy arpita-mano-buddhir mām evaiṣyasy asaṁśayaḥ",
            englishTranslation = "Therefore, Arjuna, you should always think of Me in the form of Krsna and at the same time carry out your prescribed duty of fighting. With your activities dedicated to Me and your mind and intelligence fixed on Me, you will attain Me without doubt."
        ),
        DevotionalVerse(
            id = "sb_3_25_25",
            citation = "Srimad-Bhagavatam 3.25.25",
            vedabaseUrl = "https://vedabase.io/en/library/sb/3/25/25/",
            pillar = DevotionalPillar.SADHU_SANGA,
            sanskritIast = "satāṁ prasaṅgān mama vīrya-saṁvido\nbhavanti hṛt-karṇa-rasāyanāḥ kathāḥ\ntaj-joṣaṇād āśv apavarga-vartmani\nśraddhā ratir bhaktir anukramiṣyati",
            englishTranslation = "In the association of pure devotees, discussion of the pastimes and activities of the Supreme Personality of Godhead is very pleasing and satisfying to the ear and the heart. By cultivating such knowledge one gradually becomes advanced on the path of liberation, and thereafter he is freed, and his attraction becomes fixed. Then real devotion and devotional service begin."
        ),
        DevotionalVerse(
            id = "cc_madhya_22_113",
            citation = "Sri Caitanya-caritamrta, Madhya 22.113",
            vedabaseUrl = "https://vedabase.io/en/library/cc/madhya/22/113/",
            pillar = DevotionalPillar.KRISHNA_SMARANAM,
            sanskritIast = "smartavyaḥ satataṁ viṣṇur vismartavyo na jātucit\nsarve vidhi-niṣedhāḥ syur etayor eva kiṅkarāḥ",
            englishTranslation = "Krsna is the origin of Lord Visnu. He should always be remembered and never forgotten at any time. All the rules and prohibitions mentioned in the sastras should be the servants of these two principles."
        ),
        DevotionalVerse(
            id = "bg_6_26",
            citation = "Bhagavad-gita 6.26",
            vedabaseUrl = "https://vedabase.io/en/library/bg/6/26/",
            pillar = DevotionalPillar.STEADY_MIND,
            sanskritIast = "yato yato niścalati manaś cañcalam asthiram\ntatas tato niyamyaitad ātmany eva vaśaṁ nayet",
            englishTranslation = "From wherever the mind wanders due to its flickering and unsteady nature, one must certainly withdraw it and bring it back under the control of the Self."
        ),
        DevotionalVerse(
            id = "cc_madhya_22_54",
            citation = "Sri Caitanya-caritamrta, Madhya 22.54",
            vedabaseUrl = "https://vedabase.io/en/library/cc/madhya/22/54/",
            pillar = DevotionalPillar.SADHU_SANGA,
            sanskritIast = "‘sādhu-saṅga’, ‘sādhu-saṅga’ — sarva-śāstre kaya\nlava-mātra sādhu-saṅge sarva-siddhi haya",
            englishTranslation = "The verdict of all revealed scriptures is that by even a moment’s association with a pure devotee, one can attain all success."
        ),
        DevotionalVerse(
            id = "sb_2_2_36",
            citation = "Srimad-Bhagavatam 2.2.36",
            vedabaseUrl = "https://vedabase.io/en/library/sb/2/2/36/",
            pillar = DevotionalPillar.KRISHNA_SMARANAM,
            sanskritIast = "tasmāt sarvātmanā rājan hariḥ sarvatra sarvadā\nśrotavyaḥ kīrtitavyaś ca smartavyo bhagavān nṛṇām",
            englishTranslation = "O King, it is therefore essential that every human being hear about, glorify and remember the Supreme Lord, the Personality of Godhead, always and everywhere."
        ),
        DevotionalVerse(
            id = "noi_1",
            citation = "Sri Upadesamrta, Text 1",
            vedabaseUrl = "https://vedabase.io/en/library/noi/1/",
            pillar = DevotionalPillar.STEADY_MIND,
            sanskritIast = "vāco vegaṁ manasaḥ krodha-vegaṁ\njihvā-vegam udaropastha-vegam\netān vegān yo viṣaheta dhīraḥ\nsarvām apīmāṁ pṛthivīṁ sa śiṣyāt",
            englishTranslation = "A sober person who can tolerate the urge to speak, the mind’s demands, the actions of anger and the urges of the tongue, belly and genitals is qualified to make disciples all over the world."
        ),
        DevotionalVerse(
            id = "bg_10_9",
            citation = "Bhagavad-gita 10.9",
            vedabaseUrl = "https://vedabase.io/en/library/bg/10/9/",
            pillar = DevotionalPillar.SADHU_SANGA,
            sanskritIast = "mac-cittā mad-gata-prāṇā bodhayantaḥ parasparam\nkathayantaś ca māṁ nityaṁ tuṣyanti ca ramanti ca",
            englishTranslation = "The thoughts of My pure devotees dwell in Me, their lives are fully devoted to My service, and they derive great satisfaction and bliss from always enlightening one another and conversing about Me."
        ),
        DevotionalVerse(
            id = "bg_3_8",
            citation = "Bhagavad-gita 3.8",
            vedabaseUrl = "https://vedabase.io/en/library/bg/3/8/",
            pillar = DevotionalPillar.ACTIVE_SERVICE,
            sanskritIast = "niyataṁ kuru karma tvaṁ karma jyāyo hy akarmaṇaḥ\nśarīra-yātrāpi ca te na prasidhyed akarmaṇaḥ",
            englishTranslation = "Perform your prescribed duty, for doing so is better than not working. One cannot even maintain one’s physical body without work."
        ),
        DevotionalVerse(
            id = "sb_1_2_13",
            citation = "Srimad-Bhagavatam 1.2.13",
            vedabaseUrl = "https://vedabase.io/en/library/sb/1/2/13/",
            pillar = DevotionalPillar.ACTIVE_SERVICE,
            sanskritIast = "ataḥ pumbhir dvija-śreṣṭhā varṇāśrama-vibhāgaśaḥ\nsvanuṣṭhitasya dharmasya saṁsiddhir hari-toṣaṇam",
            englishTranslation = "O best among the twice-born, it is therefore concluded that the highest perfection one can achieve by discharging the duties prescribed for one’s own occupation according to caste divisions and orders of life is to please the Personality of Godhead."
        ),
        DevotionalVerse(
            id = "noi_4",
            citation = "Sri Upadesamrta, Text 4",
            vedabaseUrl = "https://vedabase.io/en/library/noi/4/",
            pillar = DevotionalPillar.SADHU_SANGA,
            sanskritIast = "dadāti pratigṛhṇāti guhyam ākhyāti pṛcchati\nbhuṅkte bhojayate caiva ṣaḍ-vidhaṁ prīti-lakṣaṇam",
            englishTranslation = "Offering gifts in charity, accepting charitable gifts, revealing one’s mind in confidence, inquiring confidentially, accepting prasadam and offering prasadam are the six symptoms of love shared by one devotee and another."
        ),
        DevotionalVerse(
            id = "cc_madhya_20_108",
            citation = "Sri Caitanya-caritamrta, Madhya 20.108",
            vedabaseUrl = "https://vedabase.io/en/library/cc/madhya/20/108/",
            pillar = DevotionalPillar.ACTIVE_SERVICE,
            sanskritIast = "jīvera ‘svarūpa’ haya — kṛṣṇera ‘nitya-dāsa’\nkṛṣṇera ‘taṭasthā-śakti’, ‘bhedābheda-prakāśa’",
            englishTranslation = "It is the living entity’s constitutional position to be an eternal servant of Krsna because he is the marginal energy of Krsna and a manifestation simultaneously one with and different from the Lord, like a molecular particle of sunshine or fire."
        ),
        DevotionalVerse(
            id = "cc_madhya_23_105",
            citation = "Sri Caitanya-caritamrta, Madhya 23.105 (BRS 1.2.255)",
            vedabaseUrl = "https://vedabase.io/en/library/cc/madhya/23/105/",
            pillar = DevotionalPillar.ACTIVE_SERVICE,
            sanskritIast = "anāsaktasya viṣayān yathārham upayuñjataḥ\nnirbandhaḥ kṛṣṇa-sambandhe yuktaṁ vairāgyam ucyate",
            englishTranslation = "When one is not attached to anything, but at the same time accepts everything in relation to Krsna, one is rightly situated above possessiveness. This is known as advanced or practical renunciation (yukta-vairagya)."
        )
    )

    private val offlineById: Map<String, DevotionalVerse> =
        VERIFIED_OFFLINE_VERSES.associateBy { it.id }

    /**
     * 108 canonical Vedabase.io verse references across Bhagavad-gita (40),
     * Srimad-Bhagavatam (32), Sri Caitanya-caritamrta (25), and Sri Upadesamrta (11).
     * Fetched live on-demand from vedabase.io when online, with seamless local cache
     * and offline bank fallback when offline.
     */
    val VEDABASE_108_REFS: List<VedabaseVerseRef> = listOf(
        // --- Bhagavad-gita (40 verses) ---
        bg(9, 27, DevotionalPillar.ACTIVE_SERVICE),
        bg(8, 7, DevotionalPillar.ACTIVE_SERVICE),
        bg(6, 26, DevotionalPillar.STEADY_MIND),
        bg(10, 9, DevotionalPillar.SADHU_SANGA),
        bg(3, 8, DevotionalPillar.ACTIVE_SERVICE),
        bg(2, 41, DevotionalPillar.STEADY_MIND),
        bg(2, 47, DevotionalPillar.ACTIVE_SERVICE),
        bg(2, 48, DevotionalPillar.STEADY_MIND),
        bg(2, 50, DevotionalPillar.ACTIVE_SERVICE),
        bg(2, 59, DevotionalPillar.STEADY_MIND),
        bg(2, 62, DevotionalPillar.STEADY_MIND),
        bg(2, 63, DevotionalPillar.STEADY_MIND),
        bg(2, 70, DevotionalPillar.STEADY_MIND),
        bg(3, 9, DevotionalPillar.ACTIVE_SERVICE),
        bg(3, 19, DevotionalPillar.ACTIVE_SERVICE),
        bg(3, 30, DevotionalPillar.ACTIVE_SERVICE),
        bg(4, 34, DevotionalPillar.SADHU_SANGA),
        bg(5, 10, DevotionalPillar.ACTIVE_SERVICE),
        bg(5, 22, DevotionalPillar.STEADY_MIND),
        bg(5, 29, DevotionalPillar.KRISHNA_SMARANAM),
        bg(6, 5, DevotionalPillar.STEADY_MIND),
        bg(6, 6, DevotionalPillar.STEADY_MIND),
        bg(6, 17, DevotionalPillar.STEADY_MIND),
        bg(6, 35, DevotionalPillar.STEADY_MIND),
        bg(6, 47, DevotionalPillar.KRISHNA_SMARANAM),
        bg(7, 1, DevotionalPillar.KRISHNA_SMARANAM),
        bg(7, 14, DevotionalPillar.KRISHNA_SMARANAM),
        bg(8, 5, DevotionalPillar.KRISHNA_SMARANAM),
        bg(8, 14, DevotionalPillar.KRISHNA_SMARANAM),
        bg(9, 14, DevotionalPillar.SADHU_SANGA),
        bg(9, 22, DevotionalPillar.KRISHNA_SMARANAM),
        bg(9, 26, DevotionalPillar.ACTIVE_SERVICE),
        bg(9, 34, DevotionalPillar.KRISHNA_SMARANAM),
        bg(10, 10, DevotionalPillar.ACTIVE_SERVICE),
        bg(11, 55, DevotionalPillar.ACTIVE_SERVICE),
        bg(12, 8, DevotionalPillar.KRISHNA_SMARANAM),
        bg(12, 9, DevotionalPillar.ACTIVE_SERVICE),
        bg(18, 46, DevotionalPillar.ACTIVE_SERVICE),
        bg(18, 57, DevotionalPillar.ACTIVE_SERVICE),
        bg(18, 65, DevotionalPillar.KRISHNA_SMARANAM),

        // --- Srimad-Bhagavatam (32 verses) ---
        sb(3, 25, 25, DevotionalPillar.SADHU_SANGA),
        sb(2, 2, 36, DevotionalPillar.KRISHNA_SMARANAM),
        sb(1, 2, 13, DevotionalPillar.ACTIVE_SERVICE),
        sb(1, 2, 6, DevotionalPillar.ACTIVE_SERVICE),
        sb(1, 2, 7, DevotionalPillar.KRISHNA_SMARANAM),
        sb(1, 2, 17, DevotionalPillar.SADHU_SANGA),
        sb(1, 2, 18, DevotionalPillar.SADHU_SANGA),
        sb(1, 2, 19, DevotionalPillar.STEADY_MIND),
        sb(1, 2, 20, DevotionalPillar.KRISHNA_SMARANAM),
        sb(1, 5, 11, DevotionalPillar.KRISHNA_SMARANAM),
        sb(1, 5, 22, DevotionalPillar.ACTIVE_SERVICE),
        sb(1, 18, 13, DevotionalPillar.SADHU_SANGA),
        sb(2, 1, 5, DevotionalPillar.KRISHNA_SMARANAM),
        sb(2, 3, 24, DevotionalPillar.KRISHNA_SMARANAM),
        sb(3, 25, 21, DevotionalPillar.SADHU_SANGA),
        sb(3, 25, 24, DevotionalPillar.SADHU_SANGA),
        sb(4, 22, 39, DevotionalPillar.SADHU_SANGA),
        sb(4, 29, 49, DevotionalPillar.ACTIVE_SERVICE),
        sb(5, 5, 2, DevotionalPillar.SADHU_SANGA),
        sb(5, 5, 4, DevotionalPillar.STEADY_MIND),
        sb(5, 12, 12, DevotionalPillar.SADHU_SANGA),
        sb(7, 5, 23, DevotionalPillar.KRISHNA_SMARANAM),
        sb(7, 5, 32, DevotionalPillar.SADHU_SANGA),
        sb(7, 6, 1, DevotionalPillar.ACTIVE_SERVICE),
        sb(7, 9, 43, DevotionalPillar.STEADY_MIND),
        sb(9, 4, 18, DevotionalPillar.ACTIVE_SERVICE),
        sb(9, 4, 19, DevotionalPillar.ACTIVE_SERVICE),
        sb(9, 4, 20, DevotionalPillar.ACTIVE_SERVICE),
        sb(10, 14, 8, DevotionalPillar.ACTIVE_SERVICE),
        sb(11, 2, 36, DevotionalPillar.ACTIVE_SERVICE),
        sb(11, 12, 1, DevotionalPillar.SADHU_SANGA),
        sb(11, 12, 2, DevotionalPillar.SADHU_SANGA),

        // --- Sri Caitanya-caritamrta (25 verses) ---
        cc("madhya", 22, 113, DevotionalPillar.KRISHNA_SMARANAM),
        cc("madhya", 22, 54, DevotionalPillar.SADHU_SANGA),
        cc("madhya", 20, 108, DevotionalPillar.ACTIVE_SERVICE),
        cc("madhya", 23, 105, DevotionalPillar.ACTIVE_SERVICE),
        cc("adi", 1, 55, DevotionalPillar.SADHU_SANGA),
        cc("adi", 7, 73, DevotionalPillar.KRISHNA_SMARANAM),
        cc("adi", 9, 41, DevotionalPillar.ACTIVE_SERVICE),
        cc("madhya", 7, 128, DevotionalPillar.ACTIVE_SERVICE),
        cc("madhya", 8, 274, DevotionalPillar.KRISHNA_SMARANAM),
        cc("madhya", 15, 106, DevotionalPillar.ACTIVE_SERVICE),
        cc("madhya", 16, 238, DevotionalPillar.ACTIVE_SERVICE),
        cc("madhya", 19, 151, DevotionalPillar.SADHU_SANGA),
        cc("madhya", 19, 152, DevotionalPillar.KRISHNA_SMARANAM),
        cc("madhya", 22, 51, DevotionalPillar.SADHU_SANGA),
        cc("madhya", 22, 62, DevotionalPillar.ACTIVE_SERVICE),
        cc("madhya", 22, 83, DevotionalPillar.SADHU_SANGA),
        cc("madhya", 22, 87, DevotionalPillar.SADHU_SANGA),
        cc("madhya", 22, 107, DevotionalPillar.KRISHNA_SMARANAM),
        cc("madhya", 22, 115, DevotionalPillar.ACTIVE_SERVICE),
        cc("madhya", 22, 128, DevotionalPillar.SADHU_SANGA),
        cc("antya", 4, 192, DevotionalPillar.ACTIVE_SERVICE),
        cc("antya", 6, 236, DevotionalPillar.STEADY_MIND),
        cc("antya", 20, 12, DevotionalPillar.KRISHNA_SMARANAM),
        cc("antya", 20, 21, DevotionalPillar.STEADY_MIND),
        cc("antya", 20, 29, DevotionalPillar.ACTIVE_SERVICE),

        // --- Sri Upadesamrta / Nectar of Instruction (all 11 texts) ---
        noi(1, DevotionalPillar.STEADY_MIND),
        noi(2, DevotionalPillar.STEADY_MIND),
        noi(3, DevotionalPillar.ACTIVE_SERVICE),
        noi(4, DevotionalPillar.SADHU_SANGA),
        noi(5, DevotionalPillar.SADHU_SANGA),
        noi(6, DevotionalPillar.SADHU_SANGA),
        noi(7, DevotionalPillar.KRISHNA_SMARANAM),
        noi(8, DevotionalPillar.KRISHNA_SMARANAM),
        noi(9, DevotionalPillar.KRISHNA_SMARANAM),
        noi(10, DevotionalPillar.SADHU_SANGA),
        noi(11, DevotionalPillar.KRISHNA_SMARANAM)
    )

    private fun bg(ch: Int, v: Int, pillar: DevotionalPillar) = VedabaseVerseRef(
        id = "bg_${ch}_$v",
        citation = "Bhagavad-gita $ch.$v",
        vedabaseUrl = "https://vedabase.io/en/library/bg/$ch/$v/",
        pillar = pillar
    )

    private fun sb(canto: Int, ch: Int, v: Int, pillar: DevotionalPillar) = VedabaseVerseRef(
        id = "sb_${canto}_${ch}_$v",
        citation = "Srimad-Bhagavatam $canto.$ch.$v",
        vedabaseUrl = "https://vedabase.io/en/library/sb/$canto/$ch/$v/",
        pillar = pillar
    )

    private fun cc(lila: String, ch: Int, v: Int, pillar: DevotionalPillar): VedabaseVerseRef {
        val label = lila.replaceFirstChar { it.uppercaseChar() }
        return VedabaseVerseRef(
            id = "cc_${lila}_${ch}_$v",
            citation = "Sri Caitanya-caritamrta, $label $ch.$v",
            vedabaseUrl = "https://vedabase.io/en/library/cc/$lila/$ch/$v/",
            pillar = pillar
        )
    }

    private fun noi(text: Int, pillar: DevotionalPillar) = VedabaseVerseRef(
        id = "noi_$text",
        citation = "Sri Upadesamrta, Text $text",
        vedabaseUrl = "https://vedabase.io/en/library/noi/$text/",
        pillar = pillar
    )

    /**
     * Picks a deterministic canonical Vedabase reference for the given day-of-year + offset.
     */
    fun refForDay(dayOfYear: Int, offset: Int = 0): VedabaseVerseRef {
        val idx = Math.floorMod(dayOfYear + offset, VEDABASE_108_REFS.size)
        return VEDABASE_108_REFS[idx]
    }

    /**
     * Returns an instant verified offline verse matching [refId] if available, or
     * deterministically picks from [VERIFIED_OFFLINE_VERSES] (zero invented quotes).
     */
    fun offlineFallbackFor(refId: String?, dayOfYear: Int, offset: Int = 0): DevotionalVerse {
        if (!refId.isNullOrBlank()) {
            offlineById[refId]?.let { return it }
        }
        val idx = Math.floorMod(dayOfYear + offset, VERIFIED_OFFLINE_VERSES.size)
        return VERIFIED_OFFLINE_VERSES[idx]
    }
}
