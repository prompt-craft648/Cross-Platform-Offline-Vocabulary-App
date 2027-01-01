package com.beizeng.wordapp

import com.beizeng.wordapp.core.DiffCharState
import com.beizeng.wordapp.core.SrsEngine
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
        assertEquals(18, known.updatedCard.intervalDays)
        assertEquals(WordStatus.MASTERED.wire, known.updatedCard.status)
        assertEquals("2026-06-19", known.updatedCard.nextReviewDate)

        val fuzzy = SrsEngine.applyReviewRating(card, ReviewRating.FUZZY, "2026-06-01", 1.5, 18)
        assertTrue(fuzzy.shouldRequeueInSession)
        assertEquals(12, fuzzy.updatedCard.intervalDays)
        assertEquals("2026-06-13", fuzzy.updatedCard.nextReviewDate)

        val forgot = SrsEngine.applyReviewRating(card, ReviewRating.FORGOT, "2026-06-01", 1.5, 18)
        assertTrue(forgot.shouldRequeueInSession)
        assertEquals(1, forgot.updatedCard.intervalDays)
        assertEquals(1, forgot.updatedCard.lapses)
        assertEquals("2026-06-02", forgot.updatedCard.nextReviewDate)
    }

    @Test
    fun computeSpellingDiff_usesLcsAlignmentWithoutCascadingErrors() {
        val diff = SrsEngine.computeSpellingDiff("record", "rcord")
        val okCount = diff.count { it.state == DiffCharState.OK }
        assertEquals(5, okCount)
        assertEquals(DiffCharState.ERR, diff[1].state) // missing 'e' only flags index 1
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
}
