package com.beizeng.wordapp.data

import android.content.Context
import androidx.room.withTransaction
import com.beizeng.wordapp.core.DateUtil
import com.beizeng.wordapp.core.SrsEngine
import com.beizeng.wordapp.data.db.*
import com.beizeng.wordapp.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.util.UUID
import kotlin.math.max

class WordRepository(
    private val context: Context,
    private val db: AppDatabase,
    private val settingsRepo: SettingsRepository,
) {
    private val dao = db.wordDao()
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    // Offload all Room Entity -> Domain JSON decoding off the main thread immediately (P0-03 Stage 1)
    val booksFlow: Flow<List<WordBook>> = dao.observeBooks()
        .map { list -> list.map { it.toModel() } }
        .flowOn(Dispatchers.Default)

    val wordsFlow: Flow<List<WordCard>> = dao.observeAllWords()
        .map { list -> list.map { it.toModel() } }
        .flowOn(Dispatchers.Default)

    val dailyLogsFlow: Flow<List<DailyLog>> = dao.observeDailyLogs()
        .map { list -> list.map { it.toModel() } }
        .flowOn(Dispatchers.Default)

    val settingsFlow: Flow<AppSettings> = settingsRepo.settingsFlow

    suspend fun getBuiltInPacks(): List<BuiltInBookPack> = withContext(Dispatchers.IO) {
        BuiltInPackLoader.loadPacks(context)
    }

    suspend fun ensureInitialized() = withContext(Dispatchers.IO) {
        if (!settingsRepo.isStarterSeeded()) {
            val packs = BuiltInPackLoader.loadPacks(context)
            val starter = packs.firstOrNull()
            if (starter != null) {
                val book = installBuiltInPack(starter)
                settingsRepo.updateSettings { it.copy(activeBookId = book.id) }
            }
            settingsRepo.markStarterSeeded()
        } else {
            val books = dao.getAllBooks()
            val cur = settingsRepo.getSettings()
            if (books.isNotEmpty() && (cur.activeBookId == null || books.none { it.id == cur.activeBookId })) {
                settingsRepo.updateSettings { it.copy(activeBookId = books.first().id) }
            }
        }
    }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings): AppSettings =
        settingsRepo.updateSettings(transform)

    suspend fun createBook(name: String, description: String = ""): WordBook = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val book = WordBook(
            id = "book-${UUID.randomUUID()}",
            name = name.trim(),
            description = description,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsertBook(WordBookEntity.fromModel(book))
        settingsRepo.updateSettings { it.copy(activeBookId = book.id) }
        book
    }

    suspend fun installBuiltInPack(pack: BuiltInBookPack): WordBook = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val bookId = "book-${UUID.randomUUID()}"
        val book = WordBook(
            id = bookId,
            name = pack.name,
            description = pack.description,
            createdAt = now,
            updatedAt = now,
        )
        val cards = pack.items.mapIndexed { idx, item ->
            WordCard(
                id = "word-${UUID.randomUUID()}",
                bookId = bookId,
                word = item.word,
                phonetic = item.pronunciations.firstOrNull()?.phonetic.orEmpty(),
                meaning = item.meaning,
                example = item.examples.firstOrNull()?.en.orEmpty(),
                pronunciations = item.pronunciations,
                englishMeaning = item.englishMeaning,
                examples = item.examples,
                wordForms = item.wordForms,
                collocations = item.collocations,
                derivatives = item.derivatives,
                synonyms = item.synonyms,
                createdAt = now + idx,
            )
        }
        db.withTransaction {
            dao.upsertBook(WordBookEntity.fromModel(book))
            cards.chunked(400).forEach { chunk ->
                dao.upsertWords(chunk.map { WordCardEntity.fromModel(it) })
            }
        }
        settingsRepo.updateSettings { it.copy(activeBookId = bookId) }
        book
    }

    suspend fun renameBook(bookId: String, newName: String) = withContext(Dispatchers.IO) {
        val existing = dao.getAllBooks().firstOrNull { it.id == bookId } ?: return@withContext
        dao.upsertBook(existing.copy(name = newName.trim(), updatedAt = System.currentTimeMillis()))
    }

    suspend fun resetBookProgress(bookId: String) = withContext(Dispatchers.IO) {
        dao.resetBookProgress(bookId)
    }

    suspend fun deleteBook(bookId: String) = withContext(Dispatchers.IO) {
        db.withTransaction {
            dao.deleteWordsByBook(bookId)
            dao.deleteBookById(bookId)
        }
        val remaining = dao.getAllBooks()
        val cur = settingsRepo.getSettings()
        if (cur.activeBookId == bookId) {
            settingsRepo.updateSettings { it.copy(activeBookId = remaining.firstOrNull()?.id) }
        }
    }

    suspend fun addWord(bookId: String, entry: ParsedWordEntry): WordCard = withContext(Dispatchers.IO) {
        val card = WordCard(
            id = "word-${UUID.randomUUID()}",
            bookId = bookId,
            word = entry.word.trim(),
            phonetic = entry.pronunciations.firstOrNull()?.phonetic ?: entry.phonetic,
            meaning = entry.meaning.trim(),
            example = entry.examples.firstOrNull()?.en ?: entry.example,
            pronunciations = entry.pronunciations,
            englishMeaning = entry.englishMeaning,
            examples = entry.examples,
            wordForms = entry.wordForms,
            collocations = entry.collocations,
            derivatives = entry.derivatives,
            synonyms = entry.synonyms,
            note = entry.note.trim(),
            createdAt = System.currentTimeMillis(),
        )
        dao.upsertWord(WordCardEntity.fromModel(card))
        card
    }

    /**
     * Save edited content fields while preserving the latest SRS scheduling fields from DB
     * so editing a card can NEVER overwrite concurrent SRS progress.
     */
    suspend fun saveEditedWord(edited: WordCard) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val latest = dao.getWordById(edited.id)?.toModel()
            val merged = if (latest != null) {
                edited.copy(
                    status = latest.status,
                    intervalDays = latest.intervalDays,
                    reps = latest.reps,
                    lapses = latest.lapses,
                    nextReviewDate = latest.nextReviewDate,
                    learnedDate = latest.learnedDate,
                    lastReviewedAt = latest.lastReviewedAt,
                    starred = latest.starred,
                )
            } else edited
            dao.upsertWord(WordCardEntity.fromModel(merged))
        }
    }

    suspend fun setWordStarred(wordId: String, starred: Boolean) = withContext(Dispatchers.IO) {
        dao.updateWordStarred(wordId, starred)
    }

    suspend fun setWordNote(wordId: String, note: String) = withContext(Dispatchers.IO) {
        dao.updateWordNote(wordId, note.trim())
    }

    suspend fun deleteWord(wordId: String) = withContext(Dispatchers.IO) {
        dao.deleteWordById(wordId)
    }

    // All bulk SQL operations strictly chunked by 400 inside a single transaction + scoped by sourceBookId (P0-07)
    suspend fun bulkDeleteWords(bookId: String, wordIds: List<String>) = withContext(Dispatchers.IO) {
        if (wordIds.isEmpty()) return@withContext
        db.withTransaction {
            wordIds.distinct().chunked(400).forEach { chunk ->
                dao.deleteWordsByIdsInBook(bookId, chunk)
            }
        }
    }

    suspend fun bulkMoveWords(sourceBookId: String, wordIds: List<String>, targetBookId: String) = withContext(Dispatchers.IO) {
        if (wordIds.isEmpty() || sourceBookId == targetBookId) return@withContext
        db.withTransaction {
            wordIds.distinct().chunked(400).forEach { chunk ->
                dao.moveWordsToBookFromSource(sourceBookId, chunk, targetBookId)
            }
        }
    }

    suspend fun bulkResetWords(bookId: String, wordIds: List<String>) = withContext(Dispatchers.IO) {
        if (wordIds.isEmpty()) return@withContext
        db.withTransaction {
            wordIds.distinct().chunked(400).forEach { chunk ->
                dao.resetWordsProgressInBook(bookId, chunk)
            }
        }
    }

    suspend fun bulkStarWords(bookId: String, wordIds: List<String>, starred: Boolean) = withContext(Dispatchers.IO) {
        if (wordIds.isEmpty()) return@withContext
        db.withTransaction {
            wordIds.distinct().chunked(400).forEach { chunk ->
                dao.updateWordsStarredInBook(bookId, chunk, starred)
            }
        }
    }

    /**
     * Atomically apply a learn graduation against the latest DB row using column-level SRS update
     * (never clobbering concurrent star/note edits). Returns the pre-update snapshot for exact undo.
     */
    suspend fun commitLearnGraduationAtomic(
        wordId: String,
        action: String,
        dateKey: String,
        masteryThresholdDays: Int,
        studySecondsDelta: Int,
    ): WordCard? = withContext(Dispatchers.IO) {
        var previous: WordCard? = null
        db.withTransaction {
            val latest = dao.getWordById(wordId)?.toModel() ?: return@withTransaction
            previous = latest
            val updated = SrsEngine.applyLearnAction(latest, action, dateKey, masteryThresholdDays)
            dao.updateWordSrsFields(
                wordId = wordId,
                status = updated.status,
                intervalDays = updated.intervalDays,
                reps = updated.reps,
                lapses = updated.lapses,
                nextReviewDate = updated.nextReviewDate,
                learnedDate = updated.learnedDate,
                lastReviewedAt = updated.lastReviewedAt,
            )
            applyDailyLogDelta(dateKey, newLearnedDelta = 1, studySecondsDelta = studySecondsDelta)
        }
        previous
    }

    suspend fun undoLearnGraduationAtomic(
        previousCard: WordCard,
        originalDateKey: String,
        studySecondsDelta: Int,
    ) = withContext(Dispatchers.IO) {
        db.withTransaction {
            dao.updateWordSrsFields(
                wordId = previousCard.id,
                status = previousCard.status,
                intervalDays = previousCard.intervalDays,
                reps = previousCard.reps,
                lapses = previousCard.lapses,
                nextReviewDate = previousCard.nextReviewDate,
                learnedDate = previousCard.learnedDate,
                lastReviewedAt = previousCard.lastReviewedAt,
            )
            applyDailyLogDelta(originalDateKey, newLearnedDelta = -1, studySecondsDelta = -studySecondsDelta)
        }
    }

    /**
     * Atomically apply a formal DUE review rating against the latest DB row.
     * RETRY and DRILL attempts NEVER modify long-term SRS schedule or double-count reviews (P0-04).
     */
    suspend fun commitReviewAttemptAtomic(
        wordId: String,
        rating: ReviewRating,
        attemptType: ReviewAttemptType,
        dateKey: String,
        multiplier: Double,
        masteryThresholdDays: Int,
        studySecondsDelta: Int,
    ): Pair<WordCard?, Boolean> = withContext(Dispatchers.IO) {
        var previous: WordCard? = null
        var shouldRequeue = false
        db.withTransaction {
            val latest = dao.getWordById(wordId)?.toModel() ?: return@withTransaction
            previous = latest
            val res = SrsEngine.applyReviewAttempt(
                card = latest,
                rating = rating,
                attemptType = attemptType,
                todayKey = dateKey,
                multiplier = multiplier,
                masteryThresholdDays = masteryThresholdDays,
            )
            shouldRequeue = res.shouldRequeueInSession
            if (res.mutatesSchedule) {
                val u = res.updatedCard
                dao.updateWordSrsFields(
                    wordId = wordId,
                    status = u.status,
                    intervalDays = u.intervalDays,
                    reps = u.reps,
                    lapses = u.lapses,
                    nextReviewDate = u.nextReviewDate,
                    learnedDate = u.learnedDate,
                    lastReviewedAt = u.lastReviewedAt,
                )
                applyDailyLogDelta(
                    dateKey = dateKey,
                    reviewedDelta = 1,
                    forgotDelta = if (rating == ReviewRating.FORGOT) 1 else 0,
                    fuzzyDelta = if (rating == ReviewRating.FUZZY) 1 else 0,
                    knownDelta = if (rating == ReviewRating.KNOWN) 1 else 0,
                    studySecondsDelta = studySecondsDelta,
                )
            } else if (studySecondsDelta > 0) {
                applyDailyLogDelta(dateKey = dateKey, studySecondsDelta = studySecondsDelta)
            }
        }
        previous to shouldRequeue
    }

    suspend fun undoReviewAttemptAtomic(
        previousCard: WordCard,
        rating: ReviewRating,
        mutatedSchedule: Boolean,
        originalDateKey: String,
        studySecondsDelta: Int,
    ) = withContext(Dispatchers.IO) {
        db.withTransaction {
            if (mutatedSchedule) {
                dao.updateWordSrsFields(
                    wordId = previousCard.id,
                    status = previousCard.status,
                    intervalDays = previousCard.intervalDays,
                    reps = previousCard.reps,
                    lapses = previousCard.lapses,
                    nextReviewDate = previousCard.nextReviewDate,
                    learnedDate = previousCard.learnedDate,
                    lastReviewedAt = previousCard.lastReviewedAt,
                )
                applyDailyLogDelta(
                    dateKey = originalDateKey,
                    reviewedDelta = -1,
                    forgotDelta = if (rating == ReviewRating.FORGOT) -1 else 0,
                    fuzzyDelta = if (rating == ReviewRating.FUZZY) -1 else 0,
                    knownDelta = if (rating == ReviewRating.KNOWN) -1 else 0,
                    studySecondsDelta = -studySecondsDelta,
                )
            } else if (studySecondsDelta > 0) {
                applyDailyLogDelta(dateKey = originalDateKey, studySecondsDelta = -studySecondsDelta)
            }
        }
    }

    suspend fun scheduleLearnedWordForTodayReview(wordId: String, todayKey: String): Boolean = withContext(Dispatchers.IO) {
        var scheduled = false
        db.withTransaction {
            val latest = dao.getWordById(wordId)?.toModel() ?: return@withTransaction
            // Strict separation (P0-05): NEW words must NEVER bypass the Learn module into Review!
            if (latest.wordStatus == WordStatus.NEW) {
                scheduled = false
                return@withTransaction
            }
            dao.updateWordSrsFields(
                wordId = latest.id,
                status = latest.status,
                intervalDays = max(1, latest.intervalDays),
                reps = latest.reps,
                lapses = latest.lapses,
                nextReviewDate = todayKey,
                learnedDate = latest.learnedDate ?: todayKey,
                lastReviewedAt = latest.lastReviewedAt,
            )
            scheduled = true
        }
        scheduled
    }

    private suspend fun applyDailyLogDelta(
        dateKey: String,
        newLearnedDelta: Int = 0,
        reviewedDelta: Int = 0,
        forgotDelta: Int = 0,
        fuzzyDelta: Int = 0,
        knownDelta: Int = 0,
        studySecondsDelta: Int = 0,
    ) {
        val hasLog = newLearnedDelta != 0 || reviewedDelta != 0 || forgotDelta != 0 ||
            fuzzyDelta != 0 || knownDelta != 0 || studySecondsDelta != 0
        if (!hasLog) return
        val cur = dao.getDailyLog(dateKey)
        val next = DailyLogEntity(
            date = dateKey,
            newLearned = max(0, (cur?.newLearned ?: 0) + newLearnedDelta),
            reviewed = max(0, (cur?.reviewed ?: 0) + reviewedDelta),
            forgot = max(0, (cur?.forgot ?: 0) + forgotDelta),
            fuzzy = max(0, (cur?.fuzzy ?: 0) + fuzzyDelta),
            known = max(0, (cur?.known ?: 0) + knownDelta),
            studySeconds = max(0, (cur?.studySeconds ?: 0) + studySecondsDelta),
        )
        dao.upsertDailyLog(next)
    }

    suspend fun importEntries(
        targetBookId: String?,
        newBookName: String?,
        entries: List<ParsedWordEntry>,
        overwriteDuplicates: Boolean,
    ): Triple<Int, Int, Int> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        var finalBookId = targetBookId
        var added = 0
        var updated = 0
        var skipped = 0

        db.withTransaction {
            val bookId = if (targetBookId != null) {
                targetBookId
            } else {
                val created = WordBook(
                    id = "book-${UUID.randomUUID()}",
                    name = newBookName?.trim().orEmpty().ifEmpty { "导入词书-${DateUtil.todayKey()}" },
                    description = "导入于 ${DateUtil.todayKey()}",
                    createdAt = now,
                    updatedAt = now,
                )
                dao.upsertBook(WordBookEntity.fromModel(created))
                created.id
            }
            finalBookId = bookId

            val existingMap = dao.getWordsByBook(bookId)
                .associateBy { it.word.lowercase() }
                .toMutableMap()

            val toUpsert = mutableListOf<WordCardEntity>()

            entries.forEachIndexed { idx, entry ->
                val key = entry.word.lowercase()
                val prev = existingMap[key]?.toModel()
                if (prev != null) {
                    if (overwriteDuplicates) {
                        val merged = prev.copy(
                            word = entry.word,
                            phonetic = entry.phonetic.ifBlank { prev.phonetic },
                            meaning = entry.meaning,
                            example = entry.example.ifBlank { prev.example },
                            pronunciations = entry.pronunciations.ifEmpty { prev.pronunciations },
                            englishMeaning = entry.englishMeaning.ifBlank { prev.englishMeaning },
                            examples = entry.examples.ifEmpty { prev.examples },
                            wordForms = entry.wordForms.ifEmpty { prev.wordForms },
                            collocations = entry.collocations.ifEmpty { prev.collocations },
                            derivatives = entry.derivatives.ifEmpty { prev.derivatives },
                            synonyms = entry.synonyms.ifEmpty { prev.synonyms },
                        )
                        val ent = WordCardEntity.fromModel(merged)
                        existingMap[key] = ent
                        toUpsert += ent
                        updated++
                    } else {
                        skipped++
                    }
                } else {
                    val fresh = WordCard(
                        id = "word-${UUID.randomUUID()}",
                        bookId = bookId,
                        word = entry.word,
                        phonetic = entry.pronunciations.firstOrNull()?.phonetic ?: entry.phonetic,
                        meaning = entry.meaning,
                        example = entry.examples.firstOrNull()?.en ?: entry.example,
                        pronunciations = entry.pronunciations,
                        englishMeaning = entry.englishMeaning,
                        examples = entry.examples,
                        wordForms = entry.wordForms,
                        collocations = entry.collocations,
                        derivatives = entry.derivatives,
                        synonyms = entry.synonyms,
                        note = entry.note,
                        createdAt = now + idx,
                    )
                    val ent = WordCardEntity.fromModel(fresh)
                    existingMap[key] = ent
                    toUpsert += ent
                    added++
                }
            }

            if (toUpsert.isNotEmpty()) {
                toUpsert.chunked(400).forEach { chunk ->
                    dao.upsertWords(chunk)
                }
            }
        }
        finalBookId?.let { id -> settingsRepo.updateSettings { it.copy(activeBookId = id) } }
        Triple(added, updated, skipped)
    }

    /**
     * Builds full backup JSON WITHOUT prematurely mutating `lastBackupAt` (call `markBackupCompleted()`
     * ONLY after the user actually finishes writing the file via SAF!).
     */
    suspend fun buildBackupJson(): String = withContext(Dispatchers.IO) {
        val currentSettings = settingsRepo.getSettings()
        val payload = BackupPayload(
            version = 1,
            exportedAt = System.currentTimeMillis(),
            settings = currentSettings,
            books = dao.getAllBooks().map { it.toModel() },
            words = dao.getAllWords().map { it.toModel() },
            dailyLogs = dao.getAllDailyLogs().map { it.toModel() },
        )
        json.encodeToString(payload)
    }

    suspend fun markBackupCompleted() = withContext(Dispatchers.IO) {
        settingsRepo.updateSettings { it.copy(lastBackupAt = System.currentTimeMillis()) }
    }

    suspend fun exportBookJson(bookId: String): String = withContext(Dispatchers.IO) {
        val list = dao.getWordsByBook(bookId).map { w ->
            val m = w.toModel()
            BuiltInRichItem(
                word = m.word,
                pronunciations = m.pronunciations,
                meaning = m.meaning,
                englishMeaning = m.englishMeaning,
                examples = m.examples,
                wordForms = m.wordForms,
                collocations = m.collocations,
                derivatives = m.derivatives,
                synonyms = m.synonyms,
            )
        }
        json.encodeToString(list)
    }

    /**
     * Strictly inspect & validate backup JSON BEFORE touching the database (P0-01).
     * Explicitly rejects `{}` empty objects, unknown versions, duplicate IDs, orphan words,
     * invalid dates/statuses, and empty backups overwriting a non-empty DB.
     */
    suspend fun inspectBackupJson(rawJson: String): Result<Pair<BackupInspection, BackupPayload>> = withContext(Dispatchers.Default) {
        val currentWordCount = withContext(Dispatchers.IO) { dao.getWordCount() }
        val currentBookCount = withContext(Dispatchers.IO) { dao.getBookCount() }
        com.beizeng.wordapp.core.BackupValidator.validate(rawJson, currentWordCount, currentBookCount)
    }

    suspend fun restoreBackupJson(rawJson: String): BackupPayload = withContext(Dispatchers.IO) {
        val (_, payload) = inspectBackupJson(rawJson).getOrThrow()
        db.withTransaction {
            dao.clearBooks()
            dao.clearWords()
            dao.clearDailyLogs()
            payload.books.chunked(400).forEach { chunk ->
                dao.upsertBooks(chunk.map { WordBookEntity.fromModel(it) })
            }
            payload.words.chunked(400).forEach { chunk ->
                dao.upsertWords(chunk.map { WordCardEntity.fromModel(it) })
            }
            payload.dailyLogs.chunked(400).forEach { chunk ->
                dao.upsertDailyLogs(chunk.map { DailyLogEntity.fromModel(it) })
            }
        }
        // Apply settings only AFTER Room transaction commits cleanly
        settingsRepo.replaceSettings(payload.settings)
        payload
    }
}
