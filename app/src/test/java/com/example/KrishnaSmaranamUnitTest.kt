package com.example

import com.example.data.remote.VedabaseVerseService
import com.example.domain.DevotionalPillar
import com.example.domain.KrishnaSmaranamCatalog
import com.example.domain.VedabaseVerseRef
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KrishnaSmaranamUnitTest {

    @Test
    fun vedabaseCatalog_contains108UniqueCanonicalScriptureRefsIncludingSadhuSanga() {
        val refs = KrishnaSmaranamCatalog.VEDABASE_108_REFS
        assertEquals(108, refs.size)
        assertEquals(108, refs.map { it.id }.toSet().size)

        assertTrue(refs.all { it.vedabaseUrl.startsWith("https://vedabase.io/en/library/") })
        assertTrue(refs.all { it.citation.isNotBlank() })

        val bgCount = refs.count { it.id.startsWith("bg_") }
        val sbCount = refs.count { it.id.startsWith("sb_") }
        val ccCount = refs.count { it.id.startsWith("cc_") }
        val noiCount = refs.count { it.id.startsWith("noi_") }
        assertEquals(40, bgCount)
        assertEquals(32, sbCount)
        assertEquals(25, ccCount)
        assertEquals(11, noiCount)

        // All four devotional pillars represented, with strong sadhu-sanga & active service coverage
        for (pillar in DevotionalPillar.entries) {
            assertTrue("Missing pillar $pillar", refs.any { it.pillar == pillar })
        }
        assertTrue(refs.count { it.pillar == DevotionalPillar.SADHU_SANGA } >= 20)
        assertTrue(refs.count { it.pillar == DevotionalPillar.ACTIVE_SERVICE } >= 25)
    }

    @Test
    fun verifiedOfflineVerses_haveAuthenticSanskritTranslationsAndCitations() {
        val offline = KrishnaSmaranamCatalog.VERIFIED_OFFLINE_VERSES
        assertTrue(offline.size >= 14)
        for (verse in offline) {
            assertTrue("Blank Sanskrit for ${verse.id}", verse.sanskritIast.isNotBlank())
            assertTrue("Short translation for ${verse.id}", verse.englishTranslation.length >= 40)
            assertTrue("Invalid URL for ${verse.id}", verse.vedabaseUrl.startsWith("https://vedabase.io/en/library/"))
            assertTrue("Blank citation for ${verse.id}", verse.citation.isNotBlank())
        }
    }

    @Test
    fun mahamantraAndActiveServiceReminders_areCompleteAndRotateCleanly() {
        assertEquals(
            listOf(
                "Hare Krishna Hare Krishna",
                "Krishna Krishna Hare Hare",
                "Hare Rama Hare Rama",
                "Rama Rama Hare Hare"
            ),
            KrishnaSmaranamCatalog.MAHAMANTRA_LINES
        )
        assertEquals(4, KrishnaSmaranamCatalog.MAHAMANTRA_TEXT.lines().size)

        val total = KrishnaSmaranamCatalog.ACTIVE_SERVICE_REMINDERS.size
        assertTrue(total >= 6)
        val sampled = (0 until total).map { KrishnaSmaranamCatalog.nextActiveServiceReminder(seed = it) }.toSet()
        assertEquals(total, sampled.size)
    }

    @Test
    fun vedabaseHtmlParser_extractsSanskritAndTranslationFromRealVedabaseStructure() {
        val ref = VedabaseVerseRef(
            id = "bg_9_27",
            citation = "Bhagavad-gita 9.27",
            vedabaseUrl = "https://vedabase.io/en/library/bg/9/27/",
            pillar = DevotionalPillar.ACTIVE_SERVICE
        )
        val sampleHtml = """
            <html>
              <head><title>BG 9.27</title></head>
              <body>
                <div class="av-verse_text"><p>yat karo&#7779;i yad a&#347;n&#257;si<br/>tat kuru&#7779;va mad-arpa&#7751;am</p></div>
                <div class="av-translation"><h2>Translation</h2><p>Whatever you do, whatever you eat, whatever you offer or give away &mdash; do that as an offering to Me.</p></div>
              </body>
            </html>
        """.trimIndent()

        val parsed = VedabaseVerseService.parseVedabaseVerseHtml(sampleHtml, ref)
        assertNotNull(parsed)
        assertEquals(true, parsed!!.fromLiveVedabase)
        assertTrue(parsed.sanskritIast.contains("yat karoṣi"))
        assertTrue(parsed.sanskritIast.contains("\n"))
        assertTrue(parsed.englishTranslation.contains("Whatever you do"))
        assertTrue(parsed.englishTranslation.contains("—"))
        assertEquals("Bhagavad-gita 9.27", parsed.citation)
    }

    @Test
    fun vedabaseHtmlParser_usesMetaFallbackAndRejectsEmptyOrMalformedHtml() {
        val ref = VedabaseVerseRef(
            id = "cc_madhya_22_54",
            citation = "Sri Caitanya-caritamrta, Madhya 22.54",
            vedabaseUrl = "https://vedabase.io/en/library/cc/madhya/22/54/",
            pillar = DevotionalPillar.SADHU_SANGA
        )
        val metaOnlyHtml = """
            <html><head>
              <meta name="description" content="The verdict of all revealed scriptures is that by even a moment&#39;s association with a pure devotee, one can attain all success." />
            </head><body></body></html>
        """.trimIndent()

        val fromMeta = VedabaseVerseService.parseVedabaseVerseHtml(metaOnlyHtml, ref)
        assertNotNull(fromMeta)
        assertTrue(fromMeta!!.englishTranslation.contains("association with a pure devotee"))

        assertNull(VedabaseVerseService.parseVedabaseVerseHtml("", ref))
        assertNull(VedabaseVerseService.parseVedabaseVerseHtml("<html><body>404</body></html>", ref))
    }

    @Test
    fun vedabaseService_handlesOfflineErrorsWithoutThrowing() = runBlocking {
        val ref = KrishnaSmaranamCatalog.refForDay(dayOfYear = 1)
        val offlineService = VedabaseVerseService(httpGet = { throw java.io.IOException("No internet") })
        val result = offlineService.fetchLiveVerse(ref)
        assertNull(result)
    }
}
