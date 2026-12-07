package com.example.assistant

import android.content.Context
import android.content.SharedPreferences
import com.example.domain.DevotionalVerse
import com.example.domain.KrishnaSmaranamCatalog
import com.example.domain.VedabaseVerseRef
import org.json.JSONObject

/**
 * Small app-private cache of passages fetched from the curated canonical Vedabase reference list.
 * It stores only source-verified scripture text, never user prompts or browsing context.
 */
class ScriptureVerseCache(context: Context) {
    private val preferences: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    @Synchronized
    fun find(reference: VedabaseVerseRef): DevotionalVerse? {
        val canonical = canonicalReference(reference.id) ?: return null
        if (canonical.vedabaseUrl != reference.vedabaseUrl) return null
        val raw = preferences.getString(keyFor(reference.id), null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            val verse = DevotionalVerse(
                id = json.getString("id"),
                citation = json.getString("citation"),
                vedabaseUrl = json.getString("url"),
                pillar = canonical.pillar,
                sanskritIast = json.optString("sanskrit"),
                englishTranslation = json.getString("translation"),
                fromLiveVedabase = true
            )
            verse.takeIf {
                it.id == canonical.id &&
                    it.citation == canonical.citation &&
                    it.vedabaseUrl == canonical.vedabaseUrl &&
                    it.englishTranslation.length in MIN_TRANSLATION_CHARS..MAX_TRANSLATION_CHARS &&
                    it.sanskritIast.length <= MAX_SANSKRIT_CHARS
            }
        }.getOrNull()
    }

    @Synchronized
    fun save(verse: DevotionalVerse): Boolean {
        val canonical = canonicalReference(verse.id) ?: return false
        if (!verse.fromLiveVedabase ||
            verse.citation != canonical.citation ||
            verse.vedabaseUrl != canonical.vedabaseUrl ||
            verse.englishTranslation.length !in MIN_TRANSLATION_CHARS..MAX_TRANSLATION_CHARS ||
            verse.sanskritIast.length > MAX_SANSKRIT_CHARS
        ) return false

        val key = keyFor(verse.id)
        val currentKeys = preferences.all.keys.filter { it.startsWith(VERSE_KEY_PREFIX) }
        val editor = preferences.edit()
        if (key !in currentKeys && currentKeys.size >= MAX_CACHED_VERSES) {
            val oldest = currentKeys.minByOrNull { stored ->
                runCatching {
                    JSONObject(preferences.getString(stored, null).orEmpty()).optLong("cached_at")
                }.getOrDefault(Long.MAX_VALUE)
            }
            oldest?.let(editor::remove)
        }

        val json = JSONObject()
            .put("id", verse.id)
            .put("citation", canonical.citation)
            .put("url", canonical.vedabaseUrl)
            .put("sanskrit", verse.sanskritIast)
            .put("translation", verse.englishTranslation)
            .put("cached_at", System.currentTimeMillis())
        return editor.putString(key, json.toString()).commit()
    }

    @Synchronized
    fun clear() {
        preferences.edit().clear().commit()
    }

    private fun canonicalReference(id: String): VedabaseVerseRef? =
        KrishnaSmaranamCatalog.VEDABASE_108_REFS.firstOrNull { it.id == id }

    private fun keyFor(id: String): String = VERSE_KEY_PREFIX + id

    companion object {
        private const val PREFERENCES_NAME = "smaranam_scripture_cache"
        private const val VERSE_KEY_PREFIX = "verse_"
        const val MAX_CACHED_VERSES = 108
        private const val MIN_TRANSLATION_CHARS = 20
        private const val MAX_TRANSLATION_CHARS = 700
        private const val MAX_SANSKRIT_CHARS = 420
    }
}
