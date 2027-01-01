package com.beizeng.wordapp.data

import android.content.Context
import com.beizeng.wordapp.model.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class BuiltInRichItem(
    val word: String,
    val pronunciations: List<PronunciationEntry> = emptyList(),
    val meaning: String,
    val englishMeaning: String = "",
    val examples: List<ExampleSentence> = emptyList(),
    val wordForms: List<WordFormEntry> = emptyList(),
    val collocations: List<CollocationEntry> = emptyList(),
    val derivatives: List<RelatedWordEntry> = emptyList(),
    val synonyms: List<RelatedWordEntry> = emptyList(),
)

@Serializable
data class BuiltInBookPack(
    val packId: String,
    val name: String,
    val tag: String,
    val description: String,
    val items: List<BuiltInRichItem> = emptyList(),
)

object BuiltInPackLoader {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var cached: List<BuiltInBookPack>? = null

    fun loadPacks(context: Context): List<BuiltInBookPack> {
        cached?.let { return it }
        return try {
            val raw = context.assets.open("books/builtin_packs.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            json.decodeFromString<List<BuiltInBookPack>>(raw).also { cached = it }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
