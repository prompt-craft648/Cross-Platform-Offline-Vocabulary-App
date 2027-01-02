package com.beizeng.wordapp.data

import android.content.Context
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import com.beizeng.wordapp.core.BackupValidator
import com.beizeng.wordapp.core.DateUtil
import com.beizeng.wordapp.core.ForecastDay
import com.beizeng.wordapp.core.SrsEngine
import com.beizeng.wordapp.core.WordbookParser
import com.beizeng.wordapp.data.db.*
import com.beizeng.wordapp.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import kotlin.math.max

@Serializable
private data class ExportedWordJsonItem(
    val word: String,
    val pronunciations: List<PronunciationEntry> = emptyList(),
    val meaning: String,
    val englishMeaning: String = "",
    val examples: List<ExampleSentence> = emptyList(),
    val wordForms: List<WordFormEntry> = emptyList(),
    val collocations: List<CollocationEntry> = emptyList(),
    val derivatives: List<RelatedWordEntry> = emptyList(),
    val synonyms: List<RelatedWordEntry> = emptyList(),
    val note: String = "",
)

class WordRepository(
    private val context: Context,
    private val db: AppDatabase,
    val settingsRepo: SettingsRepository,
) {
    private val dao = db.wordDao()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    val booksFlow: Flow<List<WordBook>> = dao.observeBooks()
        .map { list -> list.map { it.toModel() } }
        .flowOn(Dispatchers.Default)

    val dailyLogsFlow: Flow<List<DailyLog>> = dao.observeDailyLogs()
        .map { list -> list.map { it.toModel() } }
        .flowOn(Dispatchers.Default)

    val settingsFlow: Flow<AppSettings> = settingsRepo.settingsFlow

    fun observeGlobalStats(todayKey: String): Flow<GlobalWordStats> =
        dao.observeGlobalStats(todayKey).map { it.toModel() }.flowOn(Dispatchers.IO)

    fun observeBookSummaries(todayKey: String): Flow<Map<String, BookWordSummary>> =
        dao.observeBookSummaries(todayKey)
            .map { rows -> rows.associate { it.bookId to it.toModel() } }
            .flowOn(Dispatchers.IO)

    fun observeForecast(todayKey: String, days: Int = 7): Flow<List<ForecastDay>> {
        val endDate = DateUtil.addDays(todayKey, (days - 1).toLong())
        return dao.observeForecastCounts(todayKey, endDate)
            .map { rows ->
                val map = rows.associate { it.reviewDate to it.cnt }
                SrsEngine.buildForecastFromCounts(todayKey, map, days)
            }
            .flowOn(Dispatchers.IO)
    }

    fun observeStudySession(sessionKey: String): Flow<PersistedStudySession?> =
        dao.observeStudySession(sessionKey).map { it?.toModel() }.flowOn(Dispatchers.IO)

    fun observeReviewSessions(): Flow<List<PersistedStudySession>> =
        dao.observeReviewSessions()
            .map { rows -> rows.map { it.toModel() } }
            .flowOn(Dispatchers.IO)

    suspend fun getStudySession(sessionKey: String): PersistedStudySession? = withContext(Dispatchers.IO) {
        dao.getStudySession(sessionKey)?.toModel()
    }

    suspend fun getLatestActiveReviewSession(
        todayKey: String,
        activeBookId: String?,
    ): PersistedStudySession? = withContext(Dispatchers.IO) {
        val sessions = dao.getReviewSessions().map { it.toModel() }
        pickLatestActiveReviewSession(sessions, todayKey, activeBookId)
    }

    suspend fun saveStudySession(session: PersistedStudySession) = withContext(Dispatchers.IO) {
        dao.upsertStudySession(StudySessionEntity.fromModel(session))
    }

    suspend fun clearStudySession(sessionKey: String) = withContext(Dispatchers.IO) {
        dao.deleteStudySession(sessionKey)
    }

    companion object {
        fun escapeLikePattern(raw: String): String =
            raw.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_")

        fun pickLatestActiveReviewSession(
            sessions: List<PersistedStudySession>,
            todayKey: String,
            activeBookId: String?,
        ): PersistedStudySession? = sessions
            .asSequence()
            .filter { s ->
                s.dateKey == todayKey &&
                    s.items.isNotEmpty() &&
                    (s.scope != "ACTIVE_BOOK" || s.bookId == activeBookId)
            }
            .maxByOrNull { it.updatedAt }
    }

    // --- Paging 3 for 30,000+ word book browser (ZERO JSON decode while scrolling! — P0-03) ---

    private fun buildBookFilterSql(
        bookId: String,
        filterKey: String,
        sortKey: String,
        searchQuery: String,
        selectColumns: String,
        limit: Int? = null,
    ): SimpleSQLiteQuery {
        val where = mutableListOf("bookId = ?")
        val args = mutableListOf<Any>(bookId)

        when (filterKey) {
            "NEW" -> where += "status = 'new'"
            "LEARNING" -> where += "status = 'learning'"
            "REVIEW" -> where += "status = 'review'"
            "MASTERED" -> where += "status = 'mastered'"
            "HARD" -> where += "(starred = 1 OR (lapses >= 2 AND status != 'mastered'))"
        }

        val q = searchQuery.trim().lowercase()
        if (q.isNotEmpty()) {
            val pat = "%${escapeLikePattern(q)}%"
            where += "(LOWER(word) LIKE ? ESCAPE '\\' OR LOWER(meaning) LIKE ? ESCAPE '\\' OR LOWER(note) LIKE ? ESCAPE '\\')"
            args += pat
            args += pat
            args += pat
        }

        val orderBy = when (sortKey) {
            "ALPHA" -> "LOWER(word) ASC, id ASC"
            "INTERVAL" -> "intervalDays ASC, createdAt ASC, id ASC"
            "LAPSES" -> "lapses DESC, createdAt ASC, id ASC"
            else -> "createdAt ASC, id ASC"
        }

        val limitClause = if (limit != null) " LIMIT $limit" else ""
        val sql = "SELECT $selectColumns FROM words WHERE ${where.joinToString(" AND ")} ORDER BY $orderBy$limitClause"
        return SimpleSQLiteQuery(sql, args.toTypedArray())
    }

    fun pagingBookWords(
        bookId: String,
        filterKey: String,
        sortKey: String,
        searchQuery: String,
    ): Flow<PagingData<WordListItemRow>> {
        val columns = "id, bookId, word, phonetic, meaning, starred, status, intervalDays, reps, lapses, nextReviewDate, note, createdAt"
        return Pager(
            config = PagingConfig(pageSize = 60, prefetchDistance = 30, enablePlaceholders = false),
            pagingSourceFactory = {
                dao.pagingWordsRaw(buildBookFilterSql(bookId, filterKey, sortKey, searchQuery, columns))
            }
        ).flow
    }

    suspend fun getFilteredBookWordIds(
        bookId: String,
        filterKey: String,
        sortKey: String,
        searchQuery: String,
    ): List<String> = withContext(Dispatchers.IO) {
        dao.getWordIdsRaw(buildBookFilterSql(bookId, filterKey, sortKey, searchQuery, "id"))
    }

    suspend fun getFilteredBookWordsForRadio(
        bookId: String,
        filterKey: String,
        sortKey: String,
        searchQuery: String,
        limit: Int = 500,
    ): List<WordCard> = withContext(Dispatchers.IO) {
        dao.getWordsRaw(buildBookFilterSql(bookId, filterKey, sortKey, searchQuery, "*", limit = limit))
            .map { it.toModel() }
    }

    // --- On-demand deck, search, quiz & radio loading ---

    fun observeWordsByIds(ids: List<String>): Flow<Map<String, WordCard>> {
        val distinct = ids.distinct().take(64)
        if (distinct.isEmpty()) return flowOf(emptyMap())
        return dao.observeWordsByIds(distinct)
            .map { rows -> rows.associate { it.id to it.toModel() } }
            .flowOn(Dispatchers.Default)
    }

    suspend fun getWordById(wordId: String): WordCard? = withContext(Dispatchers.IO) {
        dao.getWordById(wordId)?.toModel()
    }

    fun observeWordById(wordId: String): Flow<WordCard?> =
        dao.observeWordById(wordId)
            .map { it?.toModel() }
            .flowOn(Dispatchers.Default)

    suspend fun getWordsByIds(ids: List<String>): List<WordCard> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext emptyList()
        val byId = HashMap<String, WordCard>(ids.size)
        ids.distinct().chunked(400).forEach { chunk ->
            dao.getWordsByIds(chunk).forEach { ent -> byId[ent.id] = ent.toModel() }
        }
        ids.mapNotNull { byId[it] }
    }

    suspend fun findWordByExactText(wordText: String): WordCard? = withContext(Dispatchers.IO) {
        val trimmed = wordText.trim()
        if (trimmed.isEmpty()) return@withContext null
        dao.findWordByExactText(trimmed)?.toModel()
    }

    suspend fun searchWords(query: String, limit: Int = 60): List<WordCard> = withContext(Dispatchers.IO) {
        val q = query.trim().lowercase()
        val rows = if (q.isEmpty()) {
            dao.getRecentWords(30)
        } else {
            val escaped = escapeLikePattern(q)
            dao.searchWords(pattern = "%$escaped%", exact = q, prefix = "$escaped%", limit = limit)
        }
        rows.map { it.toModel() }
    }

    suspend fun sampleQuizChoices(target: WordCard, count: Int = 4): List<WordCard> = withContext(Dispatchers.IO) {
        val posMatch = Regex("^([a-z]+\\.)", RegexOption.IGNORE_CASE).find(target.meaning.trim())?.groupValues?.get(1)?.lowercase()
        val rows = mutableListOf<QuizDistractorRow>()
        if (!posMatch.isNullOrBlank()) {
            rows += dao.sampleQuizDistractorsLite(target.id, "${escapeLikePattern(posMatch)}%", 12)
        }
        if (rows.size < count * 2) {
            rows += dao.sampleQuizDistractorsLite(target.id, "", 16)
        }
        val pool = rows.distinctBy { it.id }.map { r ->
            WordCard(
                id = r.id,
                bookId = target.bookId,
                word = r.word,
                meaning = r.meaning,
            )
        }
        SrsEngine.generateQuizChoices(target, pool + target, count)
    }

    suspend fun getNewWordsForSession(bookId: String, order: LearnOrder, limit: Int): List<WordCard> = withContext(Dispatchers.IO) {
        if (limit <= 0) return@withContext emptyList()
        val rows = when (order) {
            LearnOrder.RANDOM -> dao.getNewWordsRandom(bookId, limit)
            LearnOrder.SHORT_FIRST -> dao.getNewWordsShortFirst(bookId, limit)
            LearnOrder.SEQUENTIAL -> dao.getNewWordsSequential(bookId, limit)
        }
        rows.map { it.toModel() }
    }

    suspend fun getDueWordsForSession(
        scope: String,
        activeBookId: String?,
        todayKey: String,
        order: ReviewOrder,
        limit: Int,
    ): List<WordCard> = withContext(Dispatchers.IO) {
        if (limit <= 0) return@withContext emptyList()
        val rows = when (scope) {
            "HARD_WORDS" -> dao.getHardWords(limit)
            "ACTIVE_BOOK" -> {
                if (activeBookId == null) emptyList()
                else when (order) {
                    ReviewOrder.HARD_FIRST -> dao.getDueWordsByBookHardFirst(activeBookId, todayKey, limit)
                    ReviewOrder.RANDOM -> dao.getDueWordsByBookRandom(activeBookId, todayKey, limit)
                    ReviewOrder.OVERDUE_FIRST -> dao.getDueWordsByBookOverdueFirst(activeBookId, todayKey, limit)
                }
            }
            else -> when (order) {
                ReviewOrder.HARD_FIRST -> dao.getDueWordsAllHardFirst(todayKey, limit)
                ReviewOrder.RANDOM -> dao.getDueWordsAllRandom(todayKey, limit)
                ReviewOrder.OVERDUE_FIRST -> dao.getDueWordsAllOverdueFirst(todayKey, limit)
            }
        }
        rows.map { it.toModel() }
    }

    suspend fun getWalkmanPlaylist(
        sourceKey: String,
        activeBookId: String?,
        todayKey: String,
        limit: Int = 500,
    ): List<WordCard> = withContext(Dispatchers.IO) {
        val rows = when (sourceKey) {
            "due" -> dao.getDueWordsAllOverdueFirst(todayKey, limit)
            "hard" -> dao.getHardWords(limit)
            "book_all" -> if (activeBookId != null) dao.getWordsByBookLimited(activeBookId, limit) else emptyList()
            else -> if (activeBookId != null) dao.getUnmasteredWordsByBook(activeBookId, limit) else emptyList()
        }
        rows.map { it.toModel() }
    }

    suspend fun getBuiltInPacks(): List<BuiltInBookPack> = withContext(Dispatchers.IO) {
        BuiltInPackLoader.loadPacks(context)
    }

    suspend fun ensureInitialized() = withContext(Dispatchers.IO) {
        val existingBooks = dao.getAllBooks()
        if (existingBooks.isNotEmpty()) {
            if (!settingsRepo.isStarterSeeded()) {
                settingsRepo.markStarterSeeded()
            }
            val s = settingsRepo.getSettings()
            if (s.activeBookId == null || existingBooks.none { it.id == s.activeBookId }) {
                settingsRepo.updateSettings { it.copy(activeBookId = existingBooks.first().id) }
            }
            return@withContext
        }

        // Respect explicit deletion of all books — never resurrect the starter pack once seeded!
        if (settingsRepo.isStarterSeeded()) {
            val s = settingsRepo.getSettings()
            if (s.activeBookId != null) {
                settingsRepo.updateSettings { it.copy(activeBookId = null) }
            }
            return@withContext
        }

        val packs = getBuiltInPacks()
        val firstPack = packs.firstOrNull()
        val now = System.currentTimeMillis()

        if (firstPack != null) {
            val book = WordBook(
                id = "book-default-starter",
                name = firstPack.name,
                description = firstPack.description,
                createdAt = now,
                updatedAt = now,
            )
            val cards = firstPack.items.mapIndexed { idx, item ->
                WordCard(
                    id = "word-${UUID.randomUUID()}",
                    bookId = book.id,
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
            settingsRepo.updateSettings { it.copy(activeBookId = book.id) }
            settingsRepo.markStarterSeeded()
        } else {
            val fallbackBook = WordBook(
                id = "book-default-starter",
                name = "我的第一本词书",
                description = "可点击导入添加自己的词表",
                createdAt = now,
                updatedAt = now,
            )
            dao.upsertBook(WordBookEntity.fromModel(fallbackBook))
            settingsRepo.updateSettings { it.copy(activeBookId = fallbackBook.id) }
            settingsRepo.markStarterSeeded()
        }
    }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        settingsRepo.updateSettings(transform)
    }

    suspend fun createBook(name: String, description: String = ""): WordBook = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val book = WordBook(
            id = "book-${UUID.randomUUID()}",
            name = name.trim(),
            description = description.trim(),
            createdAt = now,
            updatedAt = now,
        )
        dao.upsertBook(WordBookEntity.fromModel(book))
        settingsRepo.updateSettings { it.copy(activeBookId = book.id) }
        book
    }

    suspend fun installBuiltInPack(pack: BuiltInBookPack): WordBook = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val book = WordBook(
            id = "book-${UUID.randomUUID()}",
            name = pack.name,
            description = pack.description,
            createdAt = now,
            updatedAt = now,
        )
        val cards = pack.items.mapIndexed { idx, item ->
            WordCard(
                id = "word-${UUID.randomUUID()}",
                bookId = book.id,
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
        settingsRepo.updateSettings { it.copy(activeBookId = book.id) }
        book
    }

    suspend fun renameBook(bookId: String, newName: String) = withContext(Dispatchers.IO) {
        val all = dao.getAllBooks()
        val target = all.firstOrNull { it.id == bookId } ?: return@withContext
        dao.upsertBook(target.copy(name = newName.trim(), updatedAt = System.currentTimeMillis()))
    }

    suspend fun resetBookProgress(bookId: String) = withContext(Dispatchers.IO) {
        db.withTransaction {
            dao.resetBookProgress(bookId)
            dao.clearStudySessions()
        }
    }

    suspend fun deleteBook(bookId: String) = withContext(Dispatchers.IO) {
        db.withTransaction {
            dao.deleteWordsByBook(bookId)
            dao.deleteBookById(bookId)
            dao.clearStudySessions()
        }
        val remaining = dao.getAllBooks()
        val currentActive = settingsRepo.getSettings().activeBookId
        if (currentActive == bookId) {
            settingsRepo.updateSettings { it.copy(activeBookId = remaining.firstOrNull()?.id) }
        }
    }

    suspend fun addWord(bookId: String, entry: ParsedWordEntry): WordCard = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val card = WordCard(
            id = "word-${UUID.randomUUID()}",
            bookId = bookId,
            word = entry.word.trim(),
            phonetic = entry.pronunciations.firstOrNull()?.phonetic ?: entry.phonetic.trim(),
            meaning = entry.meaning.trim(),
            example = entry.examples.firstOrNull()?.en ?: entry.example.trim(),
            pronunciations = entry.pronunciations,
            englishMeaning = entry.englishMeaning.trim(),
            examples = entry.examples,
            wordForms = entry.wordForms,
            collocations = entry.collocations,
            derivatives = entry.derivatives,
            synonyms = entry.synonyms,
            note = entry.note.trim(),
            createdAt = now,
        )
        dao.upsertWord(WordCardEntity.fromModel(card))
        card
    }

    suspend fun saveEditedWord(edited: WordCard): Boolean = withContext(Dispatchers.IO) {
        var updated = false
        db.withTransaction {
            val latest = dao.getWordById(edited.id)?.toModel() ?: return@withTransaction
            val merged = edited.copy(
                status = latest.wordStatus.wire,
                intervalDays = latest.intervalDays,
                reps = latest.reps,
                lapses = latest.lapses,
                nextReviewDate = latest.nextReviewDate,
                learnedDate = latest.learnedDate,
                lastReviewedAt = latest.lastReviewedAt,
                starred = latest.starred,
            )
            dao.upsertWord(WordCardEntity.fromModel(merged))
            updated = true
        }
        updated
    }

    suspend fun setWordStarred(wordId: String, starred: Boolean) = withContext(Dispatchers.IO) {
        dao.updateWordStarred(wordId, starred)
    }

    suspend fun setWordNote(wordId: String, note: String) = withContext(Dispatchers.IO) {
        dao.updateWordNote(wordId, note.trim())
    }

    suspend fun deleteWord(wordId: String) = withContext(Dispatchers.IO) {
        db.withTransaction {
            dao.deleteWordById(wordId)
            pruneWordFromStudySessions(wordId)
        }
    }

    private suspend fun pruneWordFromStudySessions(wordId: String) {
        val sessions = dao.getAllStudySessions()
        for (entity in sessions) {
            val model = entity.toModel()
            val hasInItems = model.items.any { it.wordId == wordId }
            val hasInMissed = wordId in model.missedWordIds
            if (!hasInItems && !hasInMissed) continue
            val remainingItems = model.items.filterNot { it.wordId == wordId }
            if (remainingItems.isEmpty()) {
                dao.deleteStudySession(model.sessionKey)
            } else {
                val updated = model.copy(
                    items = remainingItems,
                    missedWordIds = model.missedWordIds - wordId,
                    initialCount = max(
                        remainingItems.size + model.completedCount,
                        model.initialCount - if (hasInItems) 1 else 0,
                    ),
                    updatedAt = System.currentTimeMillis(),
                )
                dao.upsertStudySession(StudySessionEntity.fromModel(updated))
            }
        }
    }

    suspend fun bulkDeleteWords(bookId: String, wordIds: List<String>) = withContext(Dispatchers.IO) {
        if (wordIds.isEmpty()) return@withContext
        db.withTransaction {
            wordIds.distinct().chunked(400).forEach { chunk ->
                dao.deleteWordsByIdsInBook(bookId, chunk)
            }
            dao.clearStudySessions()
        }
    }

    suspend fun bulkMoveWords(sourceBookId: String, wordIds: List<String>, targetBookId: String) = withContext(Dispatchers.IO) {
        if (wordIds.isEmpty() || sourceBookId == targetBookId) return@withContext
        db.withTransaction {
            wordIds.distinct().chunked(400).forEach { chunk ->
                dao.moveWordsToBookFromSource(sourceBookId, chunk, targetBookId)
            }
            dao.clearStudySessions()
        }
    }

    suspend fun bulkResetWords(bookId: String, wordIds: List<String>) = withContext(Dispatchers.IO) {
        if (wordIds.isEmpty()) return@withContext
        db.withTransaction {
            wordIds.distinct().chunked(400).forEach { chunk ->
                dao.resetWordsProgressInBook(bookId, chunk)
            }
            dao.clearStudySessions()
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

    suspend fun commitLearnGraduationAtomic(
        wordId: String,
        action: String,
        dateKey: String,
        masteryThresholdDays: Int,
        studySecondsDelta: Int,
    ): WordCard? = withContext(Dispatchers.IO) {
        var previous: WordCard? = null
        val effectiveDateKey = dateKey.ifBlank { DateUtil.todayKey() }
        db.withTransaction {
            val latest = dao.getWordById(wordId)?.toModel() ?: return@withTransaction
            // Idempotency guard: prevent double-graduation and double daily_logs increment
            if (latest.wordStatus != WordStatus.NEW) return@withTransaction
            previous = latest
            val updated = SrsEngine.applyLearnAction(
                card = latest,
                action = action,
                todayKey = effectiveDateKey,
                masteryThresholdDays = masteryThresholdDays,
            )
            dao.updateWordSrsFields(
                wordId = wordId,
                status = updated.wordStatus.wire,
                intervalDays = updated.intervalDays,
                reps = updated.reps,
                lapses = updated.lapses,
                nextReviewDate = updated.nextReviewDate,
                learnedDate = updated.learnedDate,
                lastReviewedAt = updated.lastReviewedAt,
            )
            applyDailyLogDelta(
                dateKey = effectiveDateKey,
                newLearnedDelta = 1,
                studySecondsDelta = studySecondsDelta,
            )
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
                status = previousCard.wordStatus.wire,
                intervalDays = previousCard.intervalDays,
                reps = previousCard.reps,
                lapses = previousCard.lapses,
                nextReviewDate = previousCard.nextReviewDate,
                learnedDate = previousCard.learnedDate,
                lastReviewedAt = previousCard.lastReviewedAt,
            )
            applyDailyLogDelta(
                dateKey = originalDateKey,
                newLearnedDelta = -1,
                studySecondsDelta = -studySecondsDelta,
            )
        }
    }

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
        val effectiveDateKey = dateKey.ifBlank { DateUtil.todayKey() }
        db.withTransaction {
            val latest = dao.getWordById(wordId)?.toModel() ?: return@withTransaction
            previous = latest
            // Idempotent DUE guard: if the card is no longer due on effectiveDateKey (or is NEW),
            // downgrade to RETRY so it never double-multiplies long-term interval or double-counts daily_logs.
            val effectiveAttempt = if (attemptType == ReviewAttemptType.DUE && !SrsEngine.isDueForReview(latest, effectiveDateKey)) {
                ReviewAttemptType.RETRY
            } else {
                attemptType
            }
            val res = SrsEngine.applyReviewAttempt(
                card = latest,
                rating = rating,
                attemptType = effectiveAttempt,
                todayKey = effectiveDateKey,
                multiplier = multiplier,
                masteryThresholdDays = masteryThresholdDays,
            )
            shouldRequeue = res.shouldRequeueInSession
            if (res.mutatesSchedule) {
                val u = res.updatedCard
                dao.updateWordSrsFields(
                    wordId = wordId,
                    status = u.wordStatus.wire,
                    intervalDays = u.intervalDays,
                    reps = u.reps,
                    lapses = u.lapses,
                    nextReviewDate = u.nextReviewDate,
                    learnedDate = u.learnedDate,
                    lastReviewedAt = u.lastReviewedAt,
                )
                applyDailyLogDelta(
                    dateKey = effectiveDateKey,
                    reviewedDelta = 1,
                    forgotDelta = if (rating == ReviewRating.FORGOT) 1 else 0,
                    fuzzyDelta = if (rating == ReviewRating.FUZZY) 1 else 0,
                    knownDelta = if (rating == ReviewRating.KNOWN) 1 else 0,
                    studySecondsDelta = studySecondsDelta,
                )
            } else if (studySecondsDelta > 0) {
                applyDailyLogDelta(dateKey = effectiveDateKey, studySecondsDelta = studySecondsDelta)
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
                    status = previousCard.wordStatus.wire,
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
        val effectiveDateKey = todayKey.ifBlank { DateUtil.todayKey() }
        db.withTransaction {
            val latest = dao.getWordById(wordId)?.toModel() ?: return@withTransaction
            if (latest.wordStatus == WordStatus.NEW) {
                scheduled = false
                return@withTransaction
            }
            dao.updateWordSrsFields(
                wordId = latest.id,
                status = latest.wordStatus.wire,
                intervalDays = max(1, latest.intervalDays),
                reps = latest.reps,
                lapses = latest.lapses,
                nextReviewDate = effectiveDateKey,
                learnedDate = latest.learnedDate ?: effectiveDateKey,
                lastReviewedAt = latest.lastReviewedAt,
            )
            // Clear any untouched (0-progress) persisted review sessions so the newly scheduled word appears immediately
            dao.getReviewSessions().forEach { ent ->
                if (ent.completedCount == 0) {
                    dao.deleteStudySession(ent.sessionKey)
                }
            }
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
                requireNotNull(dao.getBookById(targetBookId)) { "目标词书不存在或已被删除" }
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
                        val nextProns = entry.pronunciations.ifEmpty { prev.pronunciations }
                        val nextExamples = entry.examples.ifEmpty { prev.examples }
                        val syncedPhonetic = entry.pronunciations.firstOrNull()?.phonetic?.takeIf { it.isNotBlank() }
                            ?: entry.phonetic.takeIf { it.isNotBlank() }
                            ?: prev.phonetic
                        val syncedExample = entry.examples.firstOrNull()?.en?.takeIf { it.isNotBlank() }
                            ?: entry.example.takeIf { it.isNotBlank() }
                            ?: prev.example
                        val merged = prev.copy(
                            word = entry.word,
                            phonetic = syncedPhonetic,
                            meaning = entry.meaning,
                            example = syncedExample,
                            pronunciations = nextProns,
                            englishMeaning = entry.englishMeaning.ifBlank { prev.englishMeaning },
                            examples = nextExamples,
                            wordForms = entry.wordForms.ifEmpty { prev.wordForms },
                            collocations = entry.collocations.ifEmpty { prev.collocations },
                            derivatives = entry.derivatives.ifEmpty { prev.derivatives },
                            synonyms = entry.synonyms.ifEmpty { prev.synonyms },
                            note = entry.note.ifBlank { prev.note },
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
            ExportedWordJsonItem(
                word = m.word,
                pronunciations = m.effectivePronunciations(),
                meaning = m.meaning,
                englishMeaning = m.englishMeaning,
                examples = m.effectiveExamples(),
                wordForms = m.wordForms,
                collocations = m.collocations,
                derivatives = m.derivatives,
                synonyms = m.synonyms,
                note = m.note,
            )
        }
        json.encodeToString(list)
    }

    suspend fun exportBookCsv(bookId: String, speechLang: String, hardOnly: Boolean): String = withContext(Dispatchers.IO) {
        val words = dao.getWordsByBook(bookId).map { it.toModel() }
        val target = if (hardOnly) words.filter { SrsEngine.isBookmarkedOrHard(it) } else words
        if (target.isEmpty()) "" else WordbookParser.exportWordsToCsv(target, speechLang)
    }

    suspend fun inspectBackupJson(rawJson: String): Result<Pair<BackupInspection, BackupPayload>> = withContext(Dispatchers.Default) {
        val currentWordCount = withContext(Dispatchers.IO) { dao.getWordCount() }
        val currentBookCount = withContext(Dispatchers.IO) { dao.getBookCount() }
        BackupValidator.validate(rawJson, currentWordCount, currentBookCount)
    }

    suspend fun restoreBackupJson(rawJson: String): BackupPayload = withContext(Dispatchers.IO) {
        val (_, payload) = inspectBackupJson(rawJson).getOrThrow()
        db.withTransaction {
            dao.clearBooks()
            dao.clearWords()
            dao.clearDailyLogs()
            dao.clearStudySessions()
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
        settingsRepo.replaceSettings(payload.settings)
        payload
    }
}
