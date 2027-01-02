package com.beizeng.wordapp

import com.beizeng.wordapp.core.DiffCharState
import com.beizeng.wordapp.core.SrsEngine
import com.beizeng.wordapp.data.WordRepository
import com.beizeng.wordapp.model.*
import org.junit.Assert.*
import org.junit.Test

class SrsEngineTest {

    @Test
    fun calcNextInterval_follows1Point5CeilingSequence() {
        val seq = SrsEngine.getIntervalSequencePreview(1.5, 8)
        assertEquals(listOf(1, 2, 3, 5, 8, 12, 18, 27), seq)
    }

    @Test
    fun calcNextInterval_capsAt3650DaysAndHandlesExtremeInputs() {
        // P1-05 regression: interval must cap at 3650 days so self-exported backups never exceed validator bounds
        assertEquals(3650, SrsEngine.calcNextInterval(3000, 1.5))
        assertEquals(3650, SrsEngine.calcNextInterval(3650, 2.0))
        assertEquals(3650, SrsEngine.calcNextInterval(Int.MAX_VALUE, 2.0))
        assertEquals(15, SrsEngine.calcNextInterval(10, Double.NaN))
        assertEquals(15, SrsEngine.calcNextInterval(10, Double.POSITIVE_INFINITY))

        var interval = 1
        repeat(40) {
            interval = SrsEngine.calcNextInterval(interval, 2.0)
        }
        assertEquals(3650, interval)
    }

    @Test
    fun calcLearnSessionGap_expandsSmoothly() {
        assertEquals(listOf(2, 4), SrsEngine.getLearnGapPreview(3, 1.5))
        assertEquals(listOf(2, 4, 7), SrsEngine.getLearnGapPreview(4, 1.5))
    }

    @Test
    fun advanceLearnQueue_expandsAndGraduates() {
        val queue = (1..8).map { LearnSessionItem("w$it", 0) }
        val step1 = SrsEngine.advanceLearnQueue(queue, LearnOutcome.REMEMBER, learnRepeats = 3, multiplier = 1.5)
        assertFalse(step1.graduated)
        assertEquals("w1", step1.nextQueue[2].wordId)
        assertEquals(1, step1.nextQueue[2].stage)

        val again = SrsEngine.advanceLearnQueue(
            listOf(LearnSessionItem("w1", 2), LearnSessionItem("w2", 0), LearnSessionItem("w3", 0)),
            LearnOutcome.AGAIN,
            learnRepeats = 3,
            multiplier = 1.5,
        )
        assertFalse(again.graduated)
        assertEquals("w1", again.nextQueue[1].wordId)
        assertEquals(0, again.nextQueue[1].stage)

        val grad = SrsEngine.advanceLearnQueue(
            listOf(LearnSessionItem("w1", 2), LearnSessionItem("w2", 0)),
            LearnOutcome.REMEMBER,
            learnRepeats = 3,
            multiplier = 1.5,
        )
        assertTrue(grad.graduated)
        assertEquals("learned", grad.graduationAction)
        assertEquals(listOf(LearnSessionItem("w2", 0)), grad.nextQueue)
    }

    @Test
    fun applyReviewRating_handlesForgotFuzzyKnownAndMastery() {
        val card = WordCard(
            id = "c1",
            bookId = "b1",
            word = "resilient",
            meaning = "adj. 有韧性的",
            status = WordStatus.REVIEW.wire,
            intervalDays = 12,
            reps = 5,
            lapses = 0,
            nextReviewDate = "2026-06-01",
        )

        val known = SrsEngine.applyReviewRating(card, ReviewRating.KNOWN, "2026-06-01", 1.5, 18)
        assertFalse(known.shouldRequeueInSession)
        assertTrue(known.mutatesSchedule)
        assertEquals(18, known.updatedCard.intervalDays)
        assertEquals(WordStatus.MASTERED.wire, known.updatedCard.status)
        assertEquals("2026-06-19", known.updatedCard.nextReviewDate)

        val fuzzy = SrsEngine.applyReviewRating(card, ReviewRating.FUZZY, "2026-06-01", 1.5, 18)
        assertTrue(fuzzy.shouldRequeueInSession)
        assertTrue(fuzzy.mutatesSchedule)
        assertEquals(12, fuzzy.updatedCard.intervalDays)
        assertEquals("2026-06-13", fuzzy.updatedCard.nextReviewDate)

        val forgot = SrsEngine.applyReviewRating(card, ReviewRating.FORGOT, "2026-06-01", 1.5, 18)
        assertTrue(forgot.shouldRequeueInSession)
        assertTrue(forgot.mutatesSchedule)
        assertEquals(1, forgot.updatedCard.intervalDays)
        assertEquals(1, forgot.updatedCard.lapses)
        assertEquals("2026-06-02", forgot.updatedCard.nextReviewDate)
    }

    @Test
    fun applyReviewAttempt_retryAndDrillNeverDoubleMultiplyOrMutateSchedule() {
        // P0-04 regression: 18d card rated FUZZY -> requeued as RETRY -> rated KNOWN MUST stay 18d, NOT 27d!
        val card18d = WordCard(
            id = "c18",
            bookId = "b1",
            word = "ubiquitous",
            meaning = "adj. 无处不在的",
            status = WordStatus.MASTERED.wire,
            intervalDays = 18,
            reps = 6,
            lapses = 0,
            nextReviewDate = "2026-06-01",
        )
        val fuzzyDue = SrsEngine.applyReviewAttempt(
            card = card18d,
            rating = ReviewRating.FUZZY,
            attemptType = ReviewAttemptType.DUE,
            todayKey = "2026-06-01",
            multiplier = 1.5,
            masteryThresholdDays = 18,
        )
        assertTrue(fuzzyDue.shouldRequeueInSession)
        assertTrue(fuzzyDue.mutatesSchedule)
        assertEquals(18, fuzzyDue.updatedCard.intervalDays)
        assertEquals("2026-06-19", fuzzyDue.updatedCard.nextReviewDate)

        val retryKnown = SrsEngine.applyReviewAttempt(
            card = fuzzyDue.updatedCard,
            rating = ReviewRating.KNOWN,
            attemptType = ReviewAttemptType.RETRY,
            todayKey = "2026-06-01",
            multiplier = 1.5,
            masteryThresholdDays = 18,
        )
        assertFalse(retryKnown.shouldRequeueInSession)
        assertFalse(retryKnown.mutatesSchedule)
        assertEquals(18, retryKnown.updatedCard.intervalDays)
        assertEquals("2026-06-19", retryKnown.updatedCard.nextReviewDate)

        // Same for FORGOT (1d) -> RETRY KNOWN must stay 1d (NOT 2d!)
        val forgotDue = SrsEngine.applyReviewAttempt(
            card = card18d,
            rating = ReviewRating.FORGOT,
            attemptType = ReviewAttemptType.DUE,
            todayKey = "2026-06-01",
            multiplier = 1.5,
            masteryThresholdDays = 18,
        )
        assertEquals(1, forgotDue.updatedCard.intervalDays)
        val forgotRetryKnown = SrsEngine.applyReviewAttempt(
            card = forgotDue.updatedCard,
            rating = ReviewRating.KNOWN,
            attemptType = ReviewAttemptType.RETRY,
            todayKey = "2026-06-01",
            multiplier = 1.5,
            masteryThresholdDays = 18,
        )
        assertFalse(forgotRetryKnown.mutatesSchedule)
        assertEquals(1, forgotRetryKnown.updatedCard.intervalDays)

        // DRILL never mutates schedule on KNOWN, FUZZY, or FORGOT
        val drillForgot = SrsEngine.applyReviewAttempt(
            card = card18d,
            rating = ReviewRating.FORGOT,
            attemptType = ReviewAttemptType.DRILL,
            todayKey = "2026-06-01",
            multiplier = 1.5,
            masteryThresholdDays = 18,
        )
        assertTrue(drillForgot.shouldRequeueInSession)
        assertFalse(drillForgot.mutatesSchedule)
        assertEquals(card18d, drillForgot.updatedCard)
    }

    @Test
    fun isHardWord_strictlyExcludesNewWordsEvenWhenStarred() {
        // P0-05 regression: strict separation between Learn (NEW) and Review (HARD_WORDS)
        val starredNew = WordCard(
            id = "n1",
            bookId = "b1",
            word = "ephemeral",
            meaning = "adj. 短暂的",
            status = WordStatus.NEW.wire,
            starred = true,
            lapses = 0,
        )
        val starredReviewed = starredNew.copy(id = "r1", status = WordStatus.REVIEW.wire, intervalDays = 3)
        val lapsedReviewed = starredNew.copy(id = "r2", status = WordStatus.LEARNING.wire, starred = false, lapses = 2)

        assertFalse(SrsEngine.isHardWord(starredNew))
        assertTrue(SrsEngine.isBookmarkedOrHard(starredNew))
        assertTrue(SrsEngine.isHardWord(starredReviewed))
        assertTrue(SrsEngine.isHardWord(lapsedReviewed))
    }

    @Test
    fun computeSpellingDiff_marksMissingAndExtraCharactersClearly() {
        val missingDiff = SrsEngine.computeSpellingDiff("record", "rcord")
        assertEquals(5, missingDiff.count { it.state == DiffCharState.OK })
        assertTrue(missingDiff.any { it.char == 'e' && (it.state == DiffCharState.MISS || it.state == DiffCharState.ERR) })

        // P1-10 regression: extra character in typed word ("cart" vs "cat") must surface as EXTRA
        val extraDiff = SrsEngine.computeSpellingDiff("cat", "cart")
        assertEquals(3, extraDiff.count { it.state == DiffCharState.OK })
        assertTrue(extraDiff.any { it.char == 'r' && it.state == DiffCharState.EXTRA })
    }

    @Test
    fun generateQuizChoices_prefersSamePosAndIncludesTarget() {
        val target = WordCard(id = "t", bookId = "b", word = "mitigate", meaning = "v. 缓解")
        val pool = listOf(
            target,
            WordCard(id = "1", bookId = "b", word = "alleviate", meaning = "v. 减轻"),
            WordCard(id = "2", bookId = "b", word = "bolster", meaning = "v. 加强"),
            WordCard(id = "3", bookId = "b", word = "curtail", meaning = "v. 削减"),
            WordCard(id = "4", bookId = "b", word = "catalyst", meaning = "n. 催化剂"),
        )
        val choices = SrsEngine.generateQuizChoices(target, pool, 4)
        assertEquals(4, choices.size)
        assertTrue(choices.any { it.id == "t" })
        assertTrue(choices.all { it.meaning.startsWith("v.") })
    }

    @Test
    fun streakForecastHeatmapAndAccuracy_computeAccurately() {
        val logs = listOf(
            DailyLog("2026-06-01", newLearned = 10, reviewed = 15, forgot = 2, fuzzy = 3, known = 10, studySeconds = 600),
            DailyLog("2026-06-02", newLearned = 5, reviewed = 20, forgot = 0, fuzzy = 5, known = 15, studySeconds = 900),
        )
        assertEquals(2, SrsEngine.computeStreak(logs, "2026-06-02"))
        val acc = SrsEngine.computeReviewAccuracy(logs, "2026-06-02", 7)
        assertEquals(35, acc.total)
        assertEquals(71, acc.ratePct)
        val heat = SrsEngine.computeActivityHeatmap(logs, "2026-06-02", 30)
        assertEquals(30, heat.size)
        assertEquals(3, heat.last().level) // 25 total -> level 3
    }

    @Test
    fun pickLatestActiveReviewSession_andEscapeLikePattern_workAccurately() {
        // P0-07 & P2 regression: per-scope review session picking and LIKE wildcard escaping
        val today = "2026-06-02"
        val item = listOf(PersistedSessionItem("w1", 0, ReviewAttemptType.DUE))
        val activeBookOther = PersistedStudySession(
            sessionKey = "review_ACTIVE_BOOK",
            bookId = "book-other",
            scope = "ACTIVE_BOOK",
            dateKey = today,
            initialCount = 5,
            completedCount = 1,
            items = item,
            missedWordIds = emptySet(),
            startedAt = 100L,
            updatedAt = 500L,
        )
        val allBooksOlder = activeBookOther.copy(
            sessionKey = "review_ALL_BOOKS",
            bookId = "book-other",
            scope = "ALL_BOOKS",
            updatedAt = 300L,
        )
        val hardNewer = activeBookOther.copy(
            sessionKey = "review_HARD_WORDS",
            bookId = null,
            scope = "HARD_WORDS",
            updatedAt = 400L,
        )
        val staleDay = activeBookOther.copy(
            sessionKey = "review_DRILL",
            scope = "DRILL",
            dateKey = "2026-06-01",
            updatedAt = 999L,
        )

        // When activeBook is "book-current", ACTIVE_BOOK session for "book-other" is ignored,
        // stale yesterday DRILL is ignored, and HARD_WORDS (updatedAt=400) wins over ALL_BOOKS (300).
        val pickedForCurrent = WordRepository.pickLatestActiveReviewSession(
            listOf(activeBookOther, allBooksOlder, hardNewer, staleDay),
            todayKey = today,
            activeBookId = "book-current",
        )
        assertEquals("review_HARD_WORDS", pickedForCurrent?.sessionKey)

        // When activeBook matches "book-other", ACTIVE_BOOK (updatedAt=500) wins.
        val pickedForOther = WordRepository.pickLatestActiveReviewSession(
            listOf(activeBookOther, allBooksOlder, hardNewer, staleDay),
            todayKey = today,
            activeBookId = "book-other",
        )
        assertEquals("review_ACTIVE_BOOK", pickedForOther?.sessionKey)

        assertEquals("100\\%\\_ok\\\\test", WordRepository.escapeLikePattern("100%_ok\\test"))
    }
}
