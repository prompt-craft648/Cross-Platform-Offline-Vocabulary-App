package com.beizeng.wordapp.data.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface WordDao {
    @Query("SELECT * FROM books ORDER BY createdAt ASC")
    fun observeBooks(): Flow<List<WordBookEntity>>

    @Query("SELECT * FROM books ORDER BY createdAt ASC")
    suspend fun getAllBooks(): List<WordBookEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBook(book: WordBookEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBooks(books: List<WordBookEntity>)

    @Query("DELETE FROM books WHERE id = :bookId")
    suspend fun deleteBookById(bookId: String)

    @Query("SELECT * FROM words ORDER BY createdAt ASC")
    fun observeAllWords(): Flow<List<WordCardEntity>>

    @Query("SELECT * FROM words ORDER BY createdAt ASC")
    suspend fun getAllWords(): List<WordCardEntity>

    @Query("SELECT * FROM words WHERE id = :wordId LIMIT 1")
    suspend fun getWordById(wordId: String): WordCardEntity?

    @Query("SELECT * FROM words WHERE bookId = :bookId ORDER BY createdAt ASC")
    suspend fun getWordsByBook(bookId: String): List<WordCardEntity>

    @Query("SELECT COUNT(*) FROM words")
    suspend fun getWordCount(): Int

    @Query("SELECT COUNT(*) FROM books")
    suspend fun getBookCount(): Int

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

    @Query("DELETE FROM words WHERE id IN (:wordIds)")
    suspend fun deleteWordsByIds(wordIds: List<String>)

    @Query("DELETE FROM words WHERE bookId = :bookId AND id IN (:wordIds)")
    suspend fun deleteWordsByIdsInBook(bookId: String, wordIds: List<String>)

    @Query("DELETE FROM words WHERE bookId = :bookId")
    suspend fun deleteWordsByBook(bookId: String)

    @Query("UPDATE words SET bookId = :targetBookId WHERE id IN (:wordIds)")
    suspend fun moveWordsToBook(wordIds: List<String>, targetBookId: String)

    @Query("UPDATE words SET bookId = :targetBookId WHERE bookId = :sourceBookId AND id IN (:wordIds)")
    suspend fun moveWordsToBookFromSource(sourceBookId: String, wordIds: List<String>, targetBookId: String)

    @Query("UPDATE words SET starred = :starred WHERE id IN (:wordIds)")
    suspend fun updateWordsStarred(wordIds: List<String>, starred: Boolean)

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
        WHERE id IN (:wordIds)
        """
    )
    suspend fun resetWordsProgress(wordIds: List<String>)

    @Query(
        """
        UPDATE words SET
            status = 'new', intervalDays = 0, reps = 0, lapses = 0,
            nextReviewDate = NULL, learnedDate = NULL, lastReviewedAt = NULL
        WHERE bookId = :bookId AND id IN (:wordIds)
        """
    )
    suspend fun resetWordsProgressInBook(bookId: String, wordIds: List<String>)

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

    @Query("DELETE FROM books")
    suspend fun clearBooks()

    @Query("DELETE FROM words")
    suspend fun clearWords()

    @Query("DELETE FROM daily_logs")
    suspend fun clearDailyLogs()
}
