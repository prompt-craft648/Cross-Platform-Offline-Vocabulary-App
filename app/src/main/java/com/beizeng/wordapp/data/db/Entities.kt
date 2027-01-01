package com.beizeng.wordapp.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.beizeng.wordapp.model.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val dbJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

@Entity(tableName = "books")
data class WordBookEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String,
    val createdAt: Long,
    val updatedAt: Long,
) {
    fun toModel() = WordBook(id, name, description, createdAt, updatedAt)

    companion object {
        fun fromModel(b: WordBook) = WordBookEntity(b.id, b.name, b.description, b.createdAt, b.updatedAt)
    }
}

@Entity(
    tableName = "words",
    indices = [Index("bookId"), Index("nextReviewDate")]
)
data class WordCardEntity(
    @PrimaryKey val id: String,
    val bookId: String,
    val word: String,
    val phonetic: String,
    val meaning: String,
    val example: String,
    val pronunciationsJson: String,
    val englishMeaning: String,
    val examplesJson: String,
    val wordFormsJson: String,
    val collocationsJson: String,
    val derivativesJson: String,
    val synonymsJson: String,
    val starred: Boolean,
    val note: String,
    val status: String,
    val intervalDays: Int,
    val reps: Int,
    val lapses: Int,
    val nextReviewDate: String?,
    val learnedDate: String?,
    val lastReviewedAt: Long?,
    val createdAt: Long,
) {
    fun toModel(): WordCard = WordCard(
        id = id,
        bookId = bookId,
        word = word,
        phonetic = phonetic,
        meaning = meaning,
        example = example,
        pronunciations = runCatching { dbJson.decodeFromString<List<PronunciationEntry>>(pronunciationsJson) }.getOrDefault(emptyList()),
        englishMeaning = englishMeaning,
        examples = runCatching { dbJson.decodeFromString<List<ExampleSentence>>(examplesJson) }.getOrDefault(emptyList()),
        wordForms = runCatching { dbJson.decodeFromString<List<WordFormEntry>>(wordFormsJson) }.getOrDefault(emptyList()),
        collocations = runCatching { dbJson.decodeFromString<List<CollocationEntry>>(collocationsJson) }.getOrDefault(emptyList()),
        derivatives = runCatching { dbJson.decodeFromString<List<RelatedWordEntry>>(derivativesJson) }.getOrDefault(emptyList()),
        synonyms = runCatching { dbJson.decodeFromString<List<RelatedWordEntry>>(synonymsJson) }.getOrDefault(emptyList()),
        starred = starred,
        note = note,
        status = status,
        intervalDays = intervalDays,
        reps = reps,
        lapses = lapses,
        nextReviewDate = nextReviewDate,
        learnedDate = learnedDate,
        lastReviewedAt = lastReviewedAt,
        createdAt = createdAt,
    )

    companion object {
        fun fromModel(w: WordCard): WordCardEntity = WordCardEntity(
            id = w.id,
            bookId = w.bookId,
            word = w.word,
            phonetic = w.phonetic.ifBlank { w.pronunciations.firstOrNull()?.phonetic.orEmpty() },
            meaning = w.meaning,
            example = w.example.ifBlank { w.examples.firstOrNull()?.en.orEmpty() },
            pronunciationsJson = dbJson.encodeToString(w.pronunciations),
            englishMeaning = w.englishMeaning,
            examplesJson = dbJson.encodeToString(w.examples),
            wordFormsJson = dbJson.encodeToString(w.wordForms),
            collocationsJson = dbJson.encodeToString(w.collocations),
            derivativesJson = dbJson.encodeToString(w.derivatives),
            synonymsJson = dbJson.encodeToString(w.synonyms),
            starred = w.starred,
            note = w.note,
            status = w.status,
            intervalDays = w.intervalDays,
            reps = w.reps,
            lapses = w.lapses,
            nextReviewDate = w.nextReviewDate,
            learnedDate = w.learnedDate,
            lastReviewedAt = w.lastReviewedAt,
            createdAt = w.createdAt,
        )
    }
}

@Entity(tableName = "daily_logs")
data class DailyLogEntity(
    @PrimaryKey val date: String,
    val newLearned: Int,
    val reviewed: Int,
    val forgot: Int,
    val fuzzy: Int,
    val known: Int,
    val studySeconds: Int,
) {
    fun toModel() = DailyLog(date, newLearned, reviewed, forgot, fuzzy, known, studySeconds)

    companion object {
        fun fromModel(l: DailyLog) = DailyLogEntity(
            l.date, l.newLearned, l.reviewed, l.forgot, l.fuzzy, l.known, l.studySeconds
        )
    }
}
