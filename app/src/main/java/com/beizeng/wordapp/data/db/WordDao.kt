package com.beizeng.wordapp.data.db

import androidx.paging.PagingSource
import androidx.room.*
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

@Dao
interface WordDao {
    @Query("SELECT * FROM books ORDER BY createdAt ASC")
    fun observeBooks(): Flow<List<WordBookEntity>>

    @Query("SELECT * FROM books ORDER BY createdAt ASC")
    suspend fun getAllBooks(): List<WordBookEntity>

    @Query("SELECT * FROM books WHERE id = :bookId LIMIT 1")
    suspend fun getBookById(bookId: String): WordBookEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBook(book: WordBookEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBooks(books: List<WordBookEntity>)

    @Query("DELETE FROM books WHERE id = :bookId")
    suspend fun deleteBookById(bookId: String)

    // --- Lightweight SQL aggregates (replaces global observeAllWords! — P0-03) ---

    @Query(
        """
        SELECT
            COUNT(*) AS totalCount,
            COALESCE(SUM(CASE WHEN status != 'new' THEN 1 ELSE 0 END), 0) AS learnedCount,
            COALESCE(SUM(CASE WHEN status = 'mastered' THEN 1 ELSE 0 END), 0) AS masteredCount,
            COALESCE(SUM(CASE WHEN status != 'new' AND nextReviewDate IS NOT NULL AND nextReviewDate <= :todayKey THEN 1 ELSE 0 END), 0) AS dueAllCount,
            COALESCE(SUM(CASE WHEN status != 'new' AND (starred = 1 OR (lapses >= 2 AND status != 'mastered')) THEN 1 ELSE 0 END), 0) AS hardWordsCount,
            COALESCE(SUM(CASE WHEN TRIM(note) != '' THEN 1 ELSE 0 END), 0) AS notesCount
        FROM words
        """
    )
    fun observeGlobalStats(todayKey: String): Flow<GlobalStatsDbRow>

    @Query(
        """
        SELECT
            bookId,
            COUNT(*) AS totalCount,
            COALESCE(SUM(CASE WHEN status = 'new' THEN 1 ELSE 0 END), 0) AS newCount,
            COALESCE(SUM(CASE WHEN status = 'learning' THEN 1 ELSE 0 END), 0) AS learningCount,
            COALESCE(SUM(CASE WHEN status = 'review' THEN 1 ELSE 0 END), 0) AS reviewCount,
            COALESCE(SUM(CASE WHEN status = 'mastered' THEN 1 ELSE 0 END), 0) AS masteredCount,
            COALESCE(SUM(CASE WHEN status != 'new' AND nextReviewDate IS NOT NULL AND nextReviewDate <= :todayKey THEN 1 ELSE 0 END), 0) AS dueCount
        FROM words
        GROUP BY bookId
        """
    )
    fun observeBookSummaries(todayKey: String): Flow<List<BookSummaryDbRow>>

    @Query(
        """
        SELECT
            CASE WHEN nextReviewDate <= :todayKey THEN :todayKey ELSE nextReviewDate END AS reviewDate,
            COUNT(*) AS cnt
        FROM words
        WHERE status != 'new' AND nextReviewDate IS NOT NULL AND nextReviewDate <= :endDate
        GROUP BY CASE WHEN nextReviewDate <= :todayKey THEN :todayKey ELSE nextReviewDate END
        """
    )
    fun observeForecastCounts(todayKey: String, endDate: String): Flow<List<ForecastCountRow>>

    // --- Paging 3 & on-demand lightweight list queries for BooksScreen ---

    @RawQuery(observedEntities = [WordCardEntity::class])
    fun pagingWordsRaw(query: SupportSQLiteQuery): PagingSource<Int, WordListItemRow>

    @RawQuery(observedEntities = [WordCardEntity::class])
    suspend fun getWordIdsRaw(query: SupportSQLiteQuery): List<String>

    @RawQuery(observedEntities = [WordCardEntity::class])
    suspend fun getWordsRaw(query: SupportSQLiteQuery): List<WordCardEntity>

    // --- On-demand deck, search, quiz & radio queries ---

    @Query("SELECT * FROM words WHERE id IN (:wordIds)")
    fun observeWordsByIds(wordIds: List<String>): Flow<List<WordCardEntity>>

    @Query("SELECT * FROM words WHERE id IN (:wordIds)")
    suspend fun getWordsByIds(wordIds: List<String>): List<WordCardEntity>

    @Query("SELECT * FROM words WHERE id = :wordId LIMIT 1")
    suspend fun getWordById(wordId: String): WordCardEntity?

    @Query("SELECT * FROM words WHERE id = :wordId LIMIT 1")
    fun observeWordById(wordId: String): Flow<WordCardEntity?>

    @Query("SELECT * FROM words WHERE LOWER(word) = LOWER(:wordText) LIMIT 1")
    suspend fun findWordByExactText(wordText: String): WordCardEntity?

    @Query("SELECT * FROM words WHERE bookId = :bookId AND status = 'new' ORDER BY createdAt ASC LIMIT :limit")
    suspend fun getNewWordsSequential(bookId: String, limit: Int): List<WordCardEntity>

    @Query("SELECT * FROM words WHERE bookId = :bookId AND status = 'new' ORDER BY LENGTH(word) ASC, createdAt ASC LIMIT :limit")
    suspend fun getNewWordsShortFirst(bookId: String, limit: Int): List<WordCardEntity>

    @Query("SELECT * FROM words WHERE bookId = :bookId AND status = 'new' ORDER BY RANDOM() LIMIT :limit")
    suspend fun getNewWordsRandom(bookId: String, limit: Int): List<WordCardEntity>

    @Query(
        """
        SELECT * FROM words
        WHERE status != 'new' AND nextReviewDate IS NOT NULL AND nextReviewDate <= :todayKey
        ORDER BY nextReviewDate ASC, intervalDays ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getDueWordsAllOverdueFirst(todayKey: String, limit: Int): List<WordCardEntity>

    @Query(
        """
        SELECT * FROM words
        WHERE status != 'new' AND nextReviewDate IS NOT NULL AND nextReviewDate <= :todayKey
        ORDER BY starred DESC, lapses DESC, intervalDays ASC, nextReviewDate ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getDueWordsAllHardFirst(todayKey: String, limit: Int): List<WordCardEntity>

    @Query(
        """
        SELECT * FROM words
        WHERE status != 'new' AND nextReviewDate IS NOT NULL AND nextReviewDate <= :todayKey
        ORDER BY RANDOM()
        LIMIT :limit
        """
    )
    suspend fun getDueWordsAllRandom(todayKey: String, limit: Int): List<WordCardEntity>

    @Query(
        """
        SELECT * FROM words
        WHERE bookId = :bookId AND status != 'new' AND nextReviewDate IS NOT NULL AND nextReviewDate <= :todayKey
        ORDER BY nextReviewDate ASC, intervalDays ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getDueWordsByBookOverdueFirst(bookId: String, todayKey: String, limit: Int): List<WordCardEntity>

    @Query(
        """
        SELECT * FROM words
        WHERE bookId = :bookId AND status != 'new' AND nextReviewDate IS NOT NULL AND nextReviewDate <= :todayKey
        ORDER BY starred DESC, lapses DESC, intervalDays ASC, nextReviewDate ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getDueWordsByBookHardFirst(bookId: String, todayKey: String, limit: Int): List<WordCardEntity>

    @Query(
        """
        SELECT * FROM words
        WHERE bookId = :bookId AND status != 'new' AND nextReviewDate IS NOT NULL AND nextReviewDate <= :todayKey
        ORDER BY RANDOM()
        LIMIT :limit
        """
    )
    suspend fun getDueWordsByBookRandom(bookId: String, todayKey: String, limit: Int): List<WordCardEntity>

    @Query(
        """
        SELECT * FROM words
        WHERE status != 'new' AND (starred = 1 OR (lapses >= 2 AND status != 'mastered'))
        ORDER BY starred DESC, lapses DESC, intervalDays ASC, nextReviewDate ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getHardWords(limit: Int): List<WordCardEntity>

    @Query(
        """
        SELECT * FROM words
        WHERE bookId = :bookId AND status != 'mastered'
        ORDER BY createdAt ASC
        LIMIT :limit
        """
    )
    suspend fun getUnmasteredWordsByBook(bookId: String, limit: Int): List<WordCardEntity>

    @Query("SELECT * FROM words WHERE bookId = :bookId ORDER BY createdAt ASC LIMIT :limit")
    suspend fun getWordsByBookLimited(bookId: String, limit: Int): List<WordCardEntity>

    @Query(
        """
        SELECT * FROM words
        WHERE LOWER(word) LIKE :pattern ESCAPE '\'
           OR LOWER(meaning) LIKE :pattern ESCAPE '\'
           OR LOWER(note) LIKE :pattern ESCAPE '\'
           OR LOWER(englishMeaning) LIKE :pattern ESCAPE '\'
        ORDER BY CASE WHEN LOWER(word) = :exact THEN 0 WHEN LOWER(word) LIKE :prefix ESCAPE '\' THEN 1 ELSE 2 END, createdAt ASC
        LIMIT :limit
        """
    )
    suspend fun searchWords(pattern: String, exact: String, prefix: String, limit: Int = 60): List<WordCardEntity>

    @Query("SELECT * FROM words ORDER BY createdAt ASC LIMIT :limit")
    suspend fun getRecentWords(limit: Int = 30): List<WordCardEntity>

    @Query(
        """
        SELECT id, word, meaning FROM words
        WHERE id != :excludeId AND (:posPrefix = '' OR LOWER(meaning) LIKE :posPrefix ESCAPE '\')
        ORDER BY RANDOM()
        LIMIT :limit
        """
    )
    suspend fun sampleQuizDistractorsLite(excludeId: String, posPrefix: String, limit: Int = 12): List<QuizDistractorRow>

    // --- Full export / backup helpers (called only on background IO when exporting) ---

    @Query("SELECT * FROM words ORDER BY createdAt ASC")
    suspend fun getAllWords(): List<WordCardEntity>

    @Query("SELECT * FROM words WHERE bookId = :bookId ORDER BY createdAt ASC")
    suspend fun getWordsByBook(bookId: String): List<WordCardEntity>

    @Query("SELECT COUNT(*) FROM words")
    suspend fun getWordCount(): Int

    @Query("SELECT COUNT(*) FROM books")
    suspend fun getBookCount(): Int

    // --- Atomic mutations ---

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWord(word: WordCardEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWords(words: List<WordCardEntity>)

    @Query("UPDATE words SET starred = :starred WHERE id = :wordId")
    suspend fun updateWordStarred(wordId: String, starred: Boolean)

    @Query("UPDATE words SET note = :note WHERE id = :wordId")
    suspend fun updateWordNote(wordId: String, note: String)

    @Query(
        """
        UPDATE words SET
            status = :status,
            intervalDays = :intervalDays,
            reps = :reps,
            lapses = :lapses,
            nextReviewDate = :nextReviewDate,
            learnedDate = :learnedDate,
            lastReviewedAt = :lastReviewedAt
        WHERE id = :wordId
        """
    )
    suspend fun updateWordSrsFields(
        wordId: String,
        status: String,
        intervalDays: Int,
        reps: Int,
        lapses: Int,
        nextReviewDate: String?,
        learnedDate: String?,
        lastReviewedAt: Long?,
    )

    @Query("DELETE FROM words WHERE id = :wordId")
    suspend fun deleteWordById(wordId: String)

    @Query("DELETE FROM words WHERE bookId = :bookId AND id IN (:wordIds)")
    suspend fun deleteWordsByIdsInBook(bookId: String, wordIds: List<String>)

    @Query("DELETE FROM words WHERE bookId = :bookId")
    suspend fun deleteWordsByBook(bookId: String)

    @Query("UPDATE words SET bookId = :targetBookId WHERE bookId = :sourceBookId AND id IN (:wordIds)")
    suspend fun moveWordsToBookFromSource(sourceBookId: String, wordIds: List<String>, targetBookId: String)

    @Query("UPDATE words SET starred = :starred WHERE bookId = :bookId AND id IN (:wordIds)")
    suspend fun updateWordsStarredInBook(bookId: String, wordIds: List<String>, starred: Boolean)

    @Query(
        """
        UPDATE words SET
            status = 'new', intervalDays = 0, reps = 0, lapses = 0,
            nextReviewDate = NULL, learnedDate = NULL, lastReviewedAt = NULL
        WHERE bookId = :bookId
        """
    )
    suspend fun resetBookProgress(bookId: String)

    @Query(
        """
        UPDATE words SET
            status = 'new', intervalDays = 0, reps = 0, lapses = 0,
            nextReviewDate = NULL, learnedDate = NULL, lastReviewedAt = NULL
        WHERE bookId = :bookId AND id IN (:wordIds)
        """
    )
    suspend fun resetWordsProgressInBook(bookId: String, wordIds: List<String>)

    // --- Daily logs ---

    @Query("SELECT * FROM daily_logs ORDER BY date ASC")
    fun observeDailyLogs(): Flow<List<DailyLogEntity>>

    @Query("SELECT * FROM daily_logs ORDER BY date ASC")
    suspend fun getAllDailyLogs(): List<DailyLogEntity>

    @Query("SELECT * FROM daily_logs WHERE date = :date LIMIT 1")
    suspend fun getDailyLog(date: String): DailyLogEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDailyLog(log: DailyLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDailyLogs(logs: List<DailyLogEntity>)

    // --- Persistent Study Sessions (P1-01) ---

    @Query("SELECT * FROM study_sessions WHERE sessionKey = :sessionKey LIMIT 1")
    fun observeStudySession(sessionKey: String): Flow<StudySessionEntity?>

    @Query("SELECT * FROM study_sessions WHERE sessionKey = :sessionKey LIMIT 1")
    suspend fun getStudySession(sessionKey: String): StudySessionEntity?

    @Query("SELECT * FROM study_sessions WHERE sessionKey LIKE 'review%' ORDER BY updatedAt DESC")
    fun observeReviewSessions(): Flow<List<StudySessionEntity>>

    @Query("SELECT * FROM study_sessions WHERE sessionKey LIKE 'review%' ORDER BY updatedAt DESC")
    suspend fun getReviewSessions(): List<StudySessionEntity>

    @Query("SELECT * FROM study_sessions")
    suspend fun getAllStudySessions(): List<StudySessionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStudySession(session: StudySessionEntity)

    @Query("DELETE FROM study_sessions WHERE sessionKey = :sessionKey")
    suspend fun deleteStudySession(sessionKey: String)

    @Query("DELETE FROM study_sessions")
    suspend fun clearStudySessions()

    // --- Backup clear helpers ---

    @Query("DELETE FROM books")
    suspend fun clearBooks()

    @Query("DELETE FROM words")
    suspend fun clearWords()

    @Query("DELETE FROM daily_logs")
    suspend fun clearDailyLogs()
}
