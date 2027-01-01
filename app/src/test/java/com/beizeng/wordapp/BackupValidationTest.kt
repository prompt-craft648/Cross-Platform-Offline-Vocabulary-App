package com.beizeng.wordapp

import com.beizeng.wordapp.core.BackupValidator
import com.beizeng.wordapp.model.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class BackupValidationTest {

    private val json = Json { encodeDefaults = true }

    @Test
    fun emptyJsonObject_isStrictlyRejected() {
        val res = BackupValidator.validate("{}", currentWordCount = 100, currentBookCount = 2)
        assertTrue("Empty {} MUST fail validation!", res.isFailure)
    }

    @Test
    fun missingRequiredArrays_areRejected() {
        val res = BackupValidator.validate("""{"version":1,"books":[]}""", currentWordCount = 10, currentBookCount = 1)
        assertTrue(res.isFailure)
    }

    @Test
    fun unsupportedVersion_isRejected() {
        val res = BackupValidator.validate(
            """{"version":99,"books":[],"words":[],"dailyLogs":[]}""",
            currentWordCount = 0,
            currentBookCount = 0,
        )
        assertTrue(res.isFailure)
    }

    @Test
    fun emptyBackupOverNonEmptyDb_isBlocked() {
        val res = BackupValidator.validate(
            """{"version":1,"books":[],"words":[],"dailyLogs":[]}""",
            currentWordCount = 4533,
            currentBookCount = 2,
        )
        assertTrue("Empty backup must NOT wipe non-empty local DB!", res.isFailure)
    }

    @Test
    fun orphanWordWithoutParentBook_isRejected() {
        val payload = BackupPayload(
            version = 1,
            books = listOf(WordBook(id = "b1", name = "Book 1")),
            words = listOf(WordCard(id = "w1", bookId = "missing-book", word = "orphan", meaning = "n. 孤儿")),
            dailyLogs = emptyList(),
        )
        val res = BackupValidator.validate(json.encodeToString(payload), currentWordCount = 0, currentBookCount = 0)
        assertTrue(res.isFailure)
    }

    @Test
    fun duplicateWordId_isRejected() {
        val payload = BackupPayload(
            version = 1,
            books = listOf(WordBook(id = "b1", name = "Book 1")),
            words = listOf(
                WordCard(id = "dup", bookId = "b1", word = "alpha", meaning = "a"),
                WordCard(id = "dup", bookId = "b1", word = "beta", meaning = "b"),
            ),
            dailyLogs = emptyList(),
        )
        val res = BackupValidator.validate(json.encodeToString(payload), currentWordCount = 0, currentBookCount = 0)
        assertTrue(res.isFailure)
    }

    @Test
    fun invalidStatusAndDateAndNegativeCounters_areRejected() {
        val badStatus = BackupPayload(
            version = 1,
            books = listOf(WordBook(id = "b1", name = "Book 1")),
            words = listOf(WordCard(id = "w1", bookId = "b1", word = "test", meaning = "测试", status = "hacked")),
        )
        assertTrue(BackupValidator.validate(json.encodeToString(badStatus), 0, 0).isFailure)

        val badDate = BackupPayload(
            version = 1,
            books = listOf(WordBook(id = "b1", name = "Book 1")),
            words = listOf(WordCard(id = "w1", bookId = "b1", word = "test", meaning = "测试", nextReviewDate = "not-a-date")),
        )
        assertTrue(BackupValidator.validate(json.encodeToString(badDate), 0, 0).isFailure)

        val badLog = BackupPayload(
            version = 1,
            books = listOf(WordBook(id = "b1", name = "Book 1")),
            dailyLogs = listOf(DailyLog(date = "2026-06-01", reviewed = -5)),
        )
        assertTrue(BackupValidator.validate(json.encodeToString(badLog), 0, 0).isFailure)
    }

    @Test
    fun validBackup_passesAndWarnsWhenSmallerThanLocalDb() {
        val payload = BackupPayload(
            version = 1,
            exportedAt = 1700000000000L,
            books = listOf(WordBook(id = "b1", name = "考研核心")),
            words = listOf(
                WordCard(
                    id = "w1",
                    bookId = "b1",
                    word = "resilient",
                    meaning = "adj. 有韧性的",
                    status = WordStatus.REVIEW.wire,
                    intervalDays = 8,
                    reps = 4,
                    nextReviewDate = "2026-06-10",
                )
            ),
            dailyLogs = listOf(DailyLog(date = "2026-06-01", newLearned = 10, reviewed = 5, known = 5)),
        )
        val res = BackupValidator.validate(json.encodeToString(payload), currentWordCount = 500, currentBookCount = 2)
        assertTrue("Valid backup must succeed: ${res.exceptionOrNull()}", res.isSuccess)
        val (info, parsed) = res.getOrThrow()
        assertEquals(1, info.bookCount)
        assertEquals(1, info.wordCount)
        assertEquals(1, info.logCount)
        assertEquals(1700000000000L, info.exportedAt)
        assertTrue(info.warnings.isNotEmpty())
        assertEquals("resilient", parsed.words.first().word)
    }
}
