package com.example.assistant

import android.content.Context
import com.example.domain.DevotionalVerse
import com.example.domain.KrishnaSmaranamCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ScriptureVerseCacheTest {
    private lateinit var context: Context
    private lateinit var cache: ScriptureVerseCache

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("smaranam_scripture_cache", Context.MODE_PRIVATE)
            .edit().clear().commit()
        cache = ScriptureVerseCache(context)
    }

    private fun liveVerse(id: String = "bg_18_65"): DevotionalVerse {
        val ref = KrishnaSmaranamCatalog.VEDABASE_108_REFS.first { it.id == id }
        return DevotionalVerse(
            id = ref.id,
            citation = ref.citation,
            vedabaseUrl = ref.vedabaseUrl,
            pillar = ref.pillar,
            sanskritIast = "sarva-dharmān parityajya mām ekaṁ śaraṇaṁ vraja",
            englishTranslation = "Abandon all varieties of religion and just surrender unto Me. I shall deliver you from all sinful reactions. Do not fear.",
            fromLiveVedabase = true
        )
    }

    @Test
    fun canonicalLiveVersePersistsAndCanBeReadBackOffline() {
        val verse = liveVerse()
        assertTrue(cache.save(verse))

        val recreated = ScriptureVerseCache(context)
        val ref = KrishnaSmaranamCatalog.VEDABASE_108_REFS.first { it.id == verse.id }
        assertEquals(verse, recreated.find(ref))
    }

    @Test
    fun rejectsNonCanonicalAndModifiedSourceUrls() {
        val verse = liveVerse()
        assertFalse(cache.save(verse.copy(id = "user_supplied_verse")))
        assertFalse(cache.save(verse.copy(vedabaseUrl = "https://example.com/fake")))
        assertFalse(cache.save(verse.copy(fromLiveVedabase = false)))
        val canonical = KrishnaSmaranamCatalog.VEDABASE_108_REFS.first { it.id == verse.id }
        assertNull(cache.find(canonical.copy(vedabaseUrl = "https://example.com/fake")))
    }

    @Test
    fun rejectsOversizedOrInsufficientTranslations() {
        assertFalse(cache.save(liveVerse().copy(englishTranslation = "short")))
        assertFalse(cache.save(liveVerse().copy(englishTranslation = "x".repeat(701))))
        assertFalse(cache.save(liveVerse().copy(sanskritIast = "x".repeat(421))))
    }

    @Test
    fun cacheIsBoundedToCuratedReferenceCountAndCanBeCleared() {
        assertEquals(108, ScriptureVerseCache.MAX_CACHED_VERSES)
        assertEquals(108, KrishnaSmaranamCatalog.VEDABASE_108_REFS.size)
        assertNotNull(KrishnaSmaranamCatalog.VEDABASE_108_REFS.firstOrNull())
        cache.save(liveVerse())
        cache.clear()
        assertNull(cache.find(KrishnaSmaranamCatalog.VEDABASE_108_REFS.first { it.id == "bg_18_65" }))
    }
}
