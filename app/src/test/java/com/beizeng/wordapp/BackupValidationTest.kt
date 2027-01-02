package com.beizeng.wordapp

import com.beizeng.wordapp.core.BackupValidator
import com.beizeng.wordapp.data.db.WordCardEntity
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
    fun mixedCaseStatus_isNormalizedToStrictLowercaseInValidatorAndEntity() {
        // P0-08 regression: mixed-case "NEW" / "Mastered" must NEVER hit SQLite un-normalized
        val payload = BackupPayload(
            version = 1,
            books = listOf(WordBook(id = "b1", name = "Book 1")),
            words = listOf(
                WordCard(id = "w1", bookId = "b1", word = "alpha", meaning = "n. 阿尔法", status = "NEW"),
                WordCard(id = "w2", bookId = "b1", word = "beta", meaning = "n. 贝塔", status = "Mastered", intervalDays = 30),
            ),
        )
        val res = BackupValidator.validate(json.encodeToString(payload), 0, 0)
        assertTrue("Mixed-case valid status should normalize cleanly: ${res.exceptionOrNull()}", res.isSuccess)
        val (_, parsed) = res.getOrThrow()
        assertEquals("new", parsed.words[0].status)
        assertEquals("mastered", parsed.words[1].status)

        // Defense-in-depth at Room entity mapping layer
        val ent = WordCardEntity.fromModel(WordCard(id = "w3", bookId = "b1", word = "gamma", meaning = "n. 伽马", status = "NEW"))
        assertEquals("new", ent.status)
    }

    @Test
    fun blankMeaning_isStrictlyRejected() {
        // P1-05 regression
        val payload = BackupPayload(
            version = 1,
            books = listOf(WordBook(id = "b1", name = "Book 1")),
            words = listOf(WordCard(id = "w1", bookId = "b1", word = "blank", meaning = "   ")),
        )
        assertTrue("Blank meaning MUST fail backup validation", BackupValidator.validate(json.encodeToString(payload), 0, 0).isFailure)
    }

    @Test
    fun extendedYearDateLikePlus10000_isStrictlyRejected() {
        // P1-05 regression: LocalDate.parse accepts "+10000-01-01" unless strict ^\d{4}-\d{2}-\d{2}$ regex is enforced
        val badNext = BackupPayload(
            version = 1,
            books = listOf(WordBook(id = "b1", name = "Book 1")),
            words = listOf(WordCard(id = "w1", bookId = "b1", word = "future", meaning = "未来", nextReviewDate = "+10000-01-01")),
        )
        assertTrue(BackupValidator.validate(json.encodeToString(badNext), 0, 0).isFailure)

        val badLearned = BackupPayload(
            version = 1,
            books = listOf(WordBook(id = "b1", name = "Book 1")),
            words = listOf(WordCard(id = "w1", bookId = "b1", word = "future", meaning = "未来", learnedDate = "+10000-01-01")),
        )
        assertTrue(BackupValidator.validate(json.encodeToString(badLearned), 0, 0).isFailure)

        val badLogDate = BackupPayload(
            version = 1,
            books = listOf(WordBook(id = "b1", name = "Book 1")),
            dailyLogs = listOf(DailyLog(date = "+10000-01-01", reviewed = 1)),
        )
        assertTrue(BackupValidator.validate(json.encodeToString(badLogDate), 0, 0).isFailure)
    }

    @Test
    fun settingsSanitization_fixesNanSpeechRateOutOfBoundsAndDanglingActiveBookId() {
        // P1-05 regression: speechRate = NaN, negative limits, invalid multiplier, and dangling activeBookId
        val rawJson = """
            {
              "version": 1,
              "exportedAt": 1700000000000,
              "settings": {
                "activeBookId": "book-does-not-exist",
                "dailyNewLimit": -10,
                "dailyReviewLimit": 0,
                "intervalMultiplier": NaN,
                "masteryThresholdDays": -5,
                "learnRepeats": 0,
                "speechRate": NaN,
                "bluetoothPreRollMs": -200,
                "theme": "unknown-theme"
              },
              "books": [{"id": "b1", "name": "考研核心"}],
              "words": [{"id": "w1", "bookId": "b1", "word": "resilient", "meaning": "adj. 有韧性的", "status": "new"}],
              "dailyLogs": []
            }
        """.trimIndent()

        val res = BackupValidator.validate(rawJson, currentWordCount = 0, currentBookCount = 0)
        assertTrue("Sanitizable settings must pass: ${res.exceptionOrNull()}", res.isSuccess)
        val (_, parsed) = res.getOrThrow()
        val s = parsed.settings
        assertEquals("b1", s.activeBookId)
        assertTrue("speechRate must be finite and in 0.6..1.4", s.speechRate.isFinite() && s.speechRate in 0.6f..1.4f)
        assertEquals(0.95f, s.speechRate, 0.001f)
        assertTrue(s.dailyNewLimit >= 1)
        assertTrue(s.dailyReviewLimit >= 1)
        assertTrue(s.learnRepeats >= 1)
        assertTrue(s.masteryThresholdDays >= 1)
        assertTrue(s.intervalMultiplier.isFinite() && s.intervalMultiplier >= 1.1)
        assertTrue(s.bluetoothPreRollMs >= 0)
        assertEquals("system", s.theme)

        // Finite out-of-range speechRate values are clamped cleanly to [0.6f, 1.4f]
        val highRatePayload = BackupPayload(
            version = 1,
            settings = AppSettings(activeBookId = "b1", speechRate = 5.0f),
            books = listOf(WordBook(id = "b1", name = "Book 1")),
            words = listOf(WordCard(id = "w1", bookId = "b1", word = "fast", meaning = "快")),
        )
        val highRes = BackupValidator.validate(json.encodeToString(highRatePayload), 0, 0).getOrThrow().second
        assertEquals(1.4f, highRes.settings.speechRate, 0.001f)

        val lowRatePayload = highRatePayload.copy(settings = AppSettings(activeBookId = "b1", speechRate = 0.1f))
        val lowRes = BackupValidator.validate(json.encodeToString(lowRatePayload), 0, 0).getOrThrow().second
        assertEquals(0.6f, lowRes.settings.speechRate, 0.001f)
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
