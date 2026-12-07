package com.example.assistant

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.UUID

enum class CompanionMemoryCommandKind { LIST, FORGET_ALL }

sealed interface CompanionMemoryCommand {
    data class Remember(val text: String) : CompanionMemoryCommand
    data object List : CompanionMemoryCommand
    data object ForgetAll : CompanionMemoryCommand
    data class ForgetMatching(val query: String) : CompanionMemoryCommand
}

data class CompanionMemory(
    val id: String,
    val text: String,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

sealed interface CompanionMemorySaveResult {
    data class Saved(val memory: CompanionMemory) : CompanionMemorySaveResult
    data object Empty : CompanionMemorySaveResult
    data object TooLong : CompanionMemorySaveResult
    data object SensitiveCredential : CompanionMemorySaveResult
}

/** Recognizes only explicit memory-management commands typed by the user. */
object CompanionMemoryCommandParser {
    fun parse(message: String): CompanionMemoryCommand? {
        val trimmed = message.trim()
        val normalized = trimmed.lowercase()
        val rememberPrefixes = listOf("please remember that ", "remember that ")
        rememberPrefixes.firstOrNull { normalized.startsWith(it) }?.let { prefix ->
            return CompanionMemoryCommand.Remember(trimmed.drop(prefix.length).trim())
        }

        if (normalized in setOf(
                "what do you remember about me",
                "what do you remember about me?",
                "show my memories",
                "show what you remember"
            )
        ) return CompanionMemoryCommand.List

        if (normalized in setOf(
                "forget everything you remember",
                "forget all memories",
                "forget all"
            )
        ) return CompanionMemoryCommand.ForgetAll

        if (normalized.startsWith("forget ")) {
            val query = trimmed.drop(7).trim()
            if (query.isNotBlank()) return CompanionMemoryCommand.ForgetMatching(query)
        }
        return null
    }
}

/**
 * Compact user-approved memory stored only in app-private SharedPreferences.
 * It stores short explicit notes, never raw conversations, browsing data, or screen content.
 */
class CompanionMemoryRepository(context: Context) {
    private val preferences: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun remember(rawText: String, nowMs: Long = System.currentTimeMillis()): CompanionMemorySaveResult {
        val text = rawText.trim().replace(WHITESPACE, " ")
        if (text.isBlank()) return CompanionMemorySaveResult.Empty
        if (text.length > MAX_MEMORY_CHARS) return CompanionMemorySaveResult.TooLong
        if (CREDENTIAL_PATTERN.containsMatchIn(text)) return CompanionMemorySaveResult.SensitiveCredential

        val memories = readAll().toMutableList()
        val existing = memories.indexOfFirst { normalize(it.text) == normalize(text) }
        val saved = if (existing >= 0) {
            memories[existing].copy(text = text, updatedAtMs = nowMs).also { memories[existing] = it }
        } else {
            CompanionMemory(
                id = UUID.randomUUID().toString(),
                text = text,
                createdAtMs = nowMs,
                updatedAtMs = nowMs
            ).also { memories.add(it) }
        }
        writeAll(memories.sortedByDescending { it.updatedAtMs }.take(MAX_MEMORIES))
        return CompanionMemorySaveResult.Saved(saved)
    }

    @Synchronized
    fun all(): List<CompanionMemory> = readAll().sortedByDescending { it.updatedAtMs }

    @Synchronized
    fun findRelevant(query: String, limit: Int = 3): List<CompanionMemory> {
        val terms = tokenize(normalize(query)).filter { it.length > 2 }.toSet()
        if (terms.isEmpty()) return emptyList()
        return readAll().mapNotNull { memory ->
            val memoryTerms = tokenize(normalize(memory.text)).toSet()
            val score = terms.intersect(memoryTerms).size
            if (score == 0) null else memory to score
        }.sortedWith(compareByDescending<Pair<CompanionMemory, Int>> { it.second }
            .thenByDescending { it.first.updatedAtMs })
            .take(limit.coerceIn(1, 5))
            .map { it.first }
    }

    @Synchronized
    fun forgetMatching(query: String): Int {
        val terms = tokenize(normalize(query)).filter { it.length > 2 }.toSet()
        if (terms.isEmpty()) return 0
        val memories = readAll()
        val kept = memories.filterNot { memory ->
            val memoryTerms = tokenize(normalize(memory.text)).toSet()
            terms.all { it in memoryTerms }
        }
        val removed = memories.size - kept.size
        if (removed > 0) writeAll(kept)
        return removed
    }

    @Synchronized
    fun clearAll() {
        preferences.edit().remove(KEY_MEMORIES).apply()
    }

    private fun readAll(): List<CompanionMemory> {
        val raw = preferences.getString(KEY_MEMORIES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optString("id")
                    val text = item.optString("text")
                    if (id.isBlank() || text.isBlank()) continue
                    add(
                        CompanionMemory(
                            id = id,
                            text = text.take(MAX_MEMORY_CHARS),
                            createdAtMs = item.optLong("createdAtMs"),
                            updatedAtMs = item.optLong("updatedAtMs")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeAll(memories: List<CompanionMemory>) {
        val array = JSONArray()
        memories.take(MAX_MEMORIES).forEach { memory ->
            array.put(
                JSONObject()
                    .put("id", memory.id)
                    .put("text", memory.text.take(MAX_MEMORY_CHARS))
                    .put("createdAtMs", memory.createdAtMs)
                    .put("updatedAtMs", memory.updatedAtMs)
            )
        }
        preferences.edit().putString(KEY_MEMORIES, array.toString()).apply()
    }

    private fun normalize(value: String): String =
        Normalizer.normalize(value.lowercase(), Normalizer.Form.NFD)
            .replace(DIACRITICS, "")
            .replace(NON_WORD, " ")
            .trim()
            .replace(WHITESPACE, " ")

    private fun tokenize(value: String): List<String> =
        value.split(' ').filter { it.isNotBlank() }

    companion object {
        const val MAX_MEMORIES = 48
        const val MAX_MEMORY_CHARS = 240
        private const val PREFERENCES_NAME = "smaranam_companion_memory"
        private const val KEY_MEMORIES = "approved_memories"
        private val CREDENTIAL_PATTERN = Regex(
            "(?i)\\b(password|passcode|pin|api[ _-]?key|secret|access token|private key|otp|cvv)\\b"
        )
        private val DIACRITICS = Regex("\\p{Mn}+")
        private val NON_WORD = Regex("[^a-z0-9]+")
        private val WHITESPACE = Regex("\\s+")
    }
}
