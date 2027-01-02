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
    indices = [
        Index("bookId"),
        Index("nextReviewDate"),
        Index(value = ["bookId", "createdAt", "id"]),
        Index(value = ["bookId", "status", "createdAt", "id"]),
        Index(value = ["nextReviewDate", "intervalDays", "id"]),
        Index(value = ["bookId", "nextReviewDate", "intervalDays", "id"]),
    ]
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
            status = w.wordStatus.wire,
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

/**
 * Lightweight list projection for BooksScreen Paging 3 — ZERO JSON column decoding while scrolling 30k+ words!
 */
data class WordListItemRow(
    val id: String,
    val bookId: String,
    val word: String,
    val phonetic: String,
    val meaning: String,
    val starred: Boolean,
    val status: String,
    val intervalDays: Int,
    val reps: Int,
    val lapses: Int,
    val nextReviewDate: String?,
    val note: String,
    val createdAt: Long,
) {
    val wordStatus: WordStatus
        get() = WordStatus.fromWire(status)
}

/**
 * Ultra-lightweight projection for Quiz / Listen distractor sampling (P1-04) —
 * avoids scanning 6 JSON columns on every card flip.
 */
data class QuizDistractorRow(
    val id: String,
    val word: String,
    val meaning: String,
)

data class BookSummaryDbRow(
    val bookId: String,
    val totalCount: Int,
    val newCount: Int,
    val learningCount: Int,
    val reviewCount: Int,
    val masteredCount: Int,
    val dueCount: Int,
) {
    fun toModel() = BookWordSummary(
        bookId = bookId,
        totalCount = totalCount,
        newCount = newCount,
        learningCount = learningCount,
        reviewCount = reviewCount,
        masteredCount = masteredCount,
        dueCount = dueCount,
    )
}

data class GlobalStatsDbRow(
    val totalCount: Int,
    val learnedCount: Int,
    val masteredCount: Int,
    val dueAllCount: Int,
    val hardWordsCount: Int,
    val notesCount: Int,
) {
    fun toModel() = GlobalWordStats(
        totalCount = totalCount,
        learnedCount = learnedCount,
        masteredCount = masteredCount,
        dueAllCount = dueAllCount,
        hardWordsCount = hardWordsCount,
        notesCount = notesCount,
    )
}

data class ForecastCountRow(
    val reviewDate: String,
    val cnt: Int,
)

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

/**
 * Persistent Learn/Review session table (P1-01): survives tab switches, screen rotation,
 * and OS process death for seamless "无感续学" continuation!
 */
@Entity(tableName = "study_sessions")
data class StudySessionEntity(
    @PrimaryKey val sessionKey: String,
    val bookId: String?,
    val scope: String,
    val dateKey: String,
    val initialCount: Int,
    val completedCount: Int,
    val itemsJson: String,
    val missedWordIdsJson: String,
    val startedAt: Long,
    val updatedAt: Long,
) {
    fun toModel(): PersistedStudySession = PersistedStudySession(
        sessionKey = sessionKey,
        bookId = bookId,
        scope = scope,
        dateKey = dateKey,
        initialCount = initialCount,
        completedCount = completedCount,
        items = runCatching { dbJson.decodeFromString<List<PersistedSessionItem>>(itemsJson) }.getOrDefault(emptyList()),
        missedWordIds = runCatching { dbJson.decodeFromString<List<String>>(missedWordIdsJson) }.getOrDefault(emptyList()).toSet(),
        startedAt = startedAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun fromModel(s: PersistedStudySession) = StudySessionEntity(
            sessionKey = s.sessionKey,
            bookId = s.bookId,
            scope = s.scope,
            dateKey = s.dateKey,
            initialCount = s.initialCount,
            completedCount = s.completedCount,
            itemsJson = dbJson.encodeToString(s.items),
            missedWordIdsJson = dbJson.encodeToString(s.missedWordIds.toList()),
            startedAt = s.startedAt,
            updatedAt = s.updatedAt,
        )
    }
}
