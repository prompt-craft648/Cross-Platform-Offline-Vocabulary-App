package com.beizeng.wordapp.core

import com.beizeng.wordapp.model.*
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object DateUtil {
    fun todayKey(): String = LocalDate.now().toString()

    fun addDays(dateKey: String, days: Long): String {
        val dt = parse(dateKey)
        return dt.plusDays(days).toString()
    }

    fun diffDays(fromKey: String, toKey: String): Int {
        return ChronoUnit.DAYS.between(parse(fromKey), parse(toKey)).toInt()
    }

    fun formatShortDate(dateKey: String, todayKey: String = todayKey()): String {
        return when (diffDays(todayKey, dateKey)) {
            0 -> "今天"
            1 -> "明天"
            -1 -> "昨天"
            else -> {
                val dt = parse(dateKey)
                "${dt.monthValue}/${dt.dayOfMonth}"
            }
        }
    }

    private fun parse(dateKey: String): LocalDate {
        return try {
            LocalDate.parse(dateKey)
        } catch (_: Exception) {
            LocalDate.now()
        }
    }
}

data class LearnAdvanceResult(
    val nextQueue: List<LearnSessionItem>,
    val graduated: Boolean,
    val graduationAction: String? = null, // "learned" | "known_already"
    val nextStage: Int,
    val insertedGap: Int?,
)

data class ReviewApplyResult(
    val updatedCard: WordCard,
    val shouldRequeueInSession: Boolean,
    val mutatesSchedule: Boolean = true,
)

data class ForecastDay(
    val date: String,
    val label: String,
    val count: Int,
)

data class HeatmapCell(
    val date: String,
    val newLearned: Int,
    val reviewed: Int,
    val studySeconds: Int,
    val total: Int,
    val level: Int, // 0..4
)

data class ReviewAccuracy(
    val total: Int,
    val known: Int,
    val fuzzy: Int,
    val forgot: Int,
    val ratePct: Int?,
)

enum class DiffCharState { OK, ERR, MISS, EXTRA }

data class SpellingDiffCell(
    val char: Char,
    val state: DiffCharState,
)

data class AchievementBadge(
    val id: String,
    val title: String,
    val description: String,
    val unlocked: Boolean,
    val progressText: String,
)

object SrsEngine {

    const val MAX_INTERVAL_DAYS = 3650

    /**
     * Calculate next interval using multiplier (default x1.5, rounded up), capped at 3650 days (10 years)
     * so long-lived cards never overflow or exceed BackupValidator's upper bound (P1-05).
     * For 1.5 starting from 1: 1 -> 2 -> 3 -> 5 -> 8 -> 12 -> 18 -> 27 -> 41 -> 62.
     */
    fun calcNextInterval(currentInterval: Int, multiplier: Double = 1.5): Int {
        val base = max(1, currentInterval)
        val safeMult = if (multiplier.isFinite() && multiplier > 1.0) multiplier else 1.5
        val next = ceil(base * safeMult)
        return if (!next.isFinite() || next >= MAX_INTERVAL_DAYS) MAX_INTERVAL_DAYS else min(MAX_INTERVAL_DAYS, next.toInt())
    }

    fun getIntervalSequencePreview(multiplier: Double = 1.5, steps: Int = 7): List<Int> {
        val seq = mutableListOf(1)
        for (i in 1 until steps) {
            seq += calcNextInterval(seq.last(), multiplier)
        }
        return seq
    }

    /**
     * Expanding in-session card gap when learning new words.
     * For 1.5: stage 0 -> 2, stage 1 -> 4, stage 2 -> 7, stage 3 -> 12, stage 4 -> 19.
     */
    fun calcLearnSessionGap(stage: Int, multiplier: Double = 1.5): Int {
        val safeMult = if (multiplier > 1.0) multiplier else 1.5
        var gap = 2
        for (i in 0 until max(0, stage)) {
            gap = ceil(gap * safeMult).toInt() + 1
        }
        return gap
    }

    fun getLearnGapPreview(learnRepeats: Int = 3, multiplier: Double = 1.5): List<Int> {
        val repeats = max(1, learnRepeats)
        return (0 until repeats - 1).map { calcLearnSessionGap(it, multiplier) }
    }

    fun advanceLearnQueue(
        queue: List<LearnSessionItem>,
        outcome: LearnOutcome,
        learnRepeats: Int = 3,
        multiplier: Double = 1.5,
    ): LearnAdvanceResult {
        if (queue.isEmpty()) {
            return LearnAdvanceResult(emptyList(), false, null, 0, null)
        }
        val head = queue.first()
        val rest = queue.drop(1)
        val required = max(1, learnRepeats)

        if (outcome == LearnOutcome.KNOWN_ALREADY) {
            return LearnAdvanceResult(rest, true, "known_already", required, null)
        }

        if (outcome == LearnOutcome.AGAIN) {
            val insertAt = min(1, rest.size)
            val next = buildList {
                addAll(rest.take(insertAt))
                add(LearnSessionItem(head.wordId, 0))
                addAll(rest.drop(insertAt))
            }
            return LearnAdvanceResult(next, false, null, 0, insertAt)
        }

        val nextStage = head.stage + 1
        if (nextStage >= required) {
            return LearnAdvanceResult(rest, true, "learned", nextStage, null)
        }

        val gap = calcLearnSessionGap(head.stage, multiplier)
        val insertAt = min(gap, rest.size)
        val next = buildList {
            addAll(rest.take(insertAt))
            add(LearnSessionItem(head.wordId, nextStage))
            addAll(rest.drop(insertAt))
        }
        return LearnAdvanceResult(next, false, null, nextStage, gap)
    }

    fun applyLearnAction(
        card: WordCard,
        action: String,
        todayKey: String,
        masteryThresholdDays: Int = 18,
    ): WordCard {
        val now = System.currentTimeMillis()
        if (action == "known_already") {
            val interval = max(30, masteryThresholdDays)
            return card.copy(
                status = WordStatus.MASTERED.wire,
                intervalDays = interval,
                reps = max(card.reps, 6),
                learnedDate = card.learnedDate ?: todayKey,
                nextReviewDate = DateUtil.addDays(todayKey, interval.toLong()),
                lastReviewedAt = now,
            )
        }
        return card.copy(
            status = WordStatus.LEARNING.wire,
            intervalDays = 1,
            reps = 1,
            learnedDate = card.learnedDate ?: todayKey,
            nextReviewDate = DateUtil.addDays(todayKey, 1),
            lastReviewedAt = now,
        )
    }

    fun applyReviewRating(
        card: WordCard,
        rating: ReviewRating,
        todayKey: String,
        multiplier: Double = 1.5,
        masteryThresholdDays: Int = 18,
    ): ReviewApplyResult = applyReviewAttempt(
        card = card,
        rating = rating,
        attemptType = ReviewAttemptType.DUE,
        todayKey = todayKey,
        multiplier = multiplier,
        masteryThresholdDays = masteryThresholdDays,
    )

    /**
     * Strictly separates formal scheduled first-attempt review (DUE) from
     * same-session RETRY and voluntary DRILL so retries never double-multiply
     * long-term intervals (e.g. 18d fuzzy -> 27d on immediate retry is prevented!).
     */
    fun applyReviewAttempt(
        card: WordCard,
        rating: ReviewRating,
        attemptType: ReviewAttemptType,
        todayKey: String,
        multiplier: Double = 1.5,
        masteryThresholdDays: Int = 18,
    ): ReviewApplyResult {
        if (attemptType != ReviewAttemptType.DUE) {
            return ReviewApplyResult(
                updatedCard = card,
                shouldRequeueInSession = rating != ReviewRating.KNOWN,
                mutatesSchedule = false,
            )
        }
        val now = System.currentTimeMillis()
        return when (rating) {
            ReviewRating.FORGOT -> ReviewApplyResult(
                updatedCard = card.copy(
                    status = WordStatus.LEARNING.wire,
                    intervalDays = 1,
                    reps = 0,
                    lapses = card.lapses + 1,
                    nextReviewDate = DateUtil.addDays(todayKey, 1),
                    lastReviewedAt = now,
                ),
                shouldRequeueInSession = true,
                mutatesSchedule = true,
            )
            ReviewRating.FUZZY -> {
                val keepInterval = max(1, card.intervalDays)
                ReviewApplyResult(
                    updatedCard = card.copy(
                        status = if (keepInterval >= masteryThresholdDays) WordStatus.MASTERED.wire else WordStatus.REVIEW.wire,
                        intervalDays = keepInterval,
                        nextReviewDate = DateUtil.addDays(todayKey, keepInterval.toLong()),
                        lastReviewedAt = now,
                    ),
                    shouldRequeueInSession = true,
                    mutatesSchedule = true,
                )
            }
            ReviewRating.KNOWN -> {
                val nextInterval = calcNextInterval(card.intervalDays, multiplier)
                ReviewApplyResult(
                    updatedCard = card.copy(
                        status = if (nextInterval >= masteryThresholdDays) WordStatus.MASTERED.wire else WordStatus.REVIEW.wire,
                        intervalDays = nextInterval,
                        reps = card.reps + 1,
                        nextReviewDate = DateUtil.addDays(todayKey, nextInterval.toLong()),
                        lastReviewedAt = now,
                    ),
                    shouldRequeueInSession = false,
                    mutatesSchedule = true,
                )
            }
        }
    }

    fun isDueForReview(card: WordCard, todayKey: String): Boolean {
        val nextDate = card.nextReviewDate ?: return false
        return card.wordStatus != WordStatus.NEW && nextDate <= todayKey
    }

    /**
     * Hard words eligible for hard-word practice/review MUST have already been learned
     * (strictly excludes NEW words so Learn & Review stay cleanly separated — P0-05).
     */
    fun isHardWord(card: WordCard): Boolean {
        if (card.wordStatus == WordStatus.NEW) return false
        return card.starred || (card.lapses >= 2 && card.wordStatus != WordStatus.MASTERED)
    }

    /**
     * General starred/hard filter for book browser (may include starred NEW words as bookmarks).
     */
    fun isBookmarkedOrHard(card: WordCard): Boolean {
        return card.starred || (card.lapses >= 2 && card.wordStatus != WordStatus.MASTERED)
    }

    fun orderNewWords(words: List<WordCard>, order: LearnOrder): List<WordCard> = when (order) {
        LearnOrder.RANDOM -> words.shuffled()
        LearnOrder.SHORT_FIRST -> words.sortedWith(compareBy<WordCard> { it.word.length }.thenBy { it.createdAt })
        LearnOrder.SEQUENTIAL -> words.sortedBy { it.createdAt }
    }

    fun orderDueWords(words: List<WordCard>, order: ReviewOrder): List<WordCard> = when (order) {
        ReviewOrder.RANDOM -> words.shuffled()
        ReviewOrder.HARD_FIRST -> words.sortedWith(
            compareByDescending<WordCard> { it.starred }
                .thenByDescending { it.lapses }
                .thenBy { it.intervalDays }
                .thenBy { it.nextReviewDate.orEmpty() }
        )
        ReviewOrder.OVERDUE_FIRST -> words.sortedWith(
            compareBy<WordCard> { it.nextReviewDate.orEmpty() }.thenBy { it.intervalDays }
        )
    }

    private val posRegex = Regex("^(n\\.|v\\.|vt\\.|vi\\.|adj\\.|adv\\.|prep\\.|conj\\.)", RegexOption.IGNORE_CASE)

    fun generateQuizChoices(target: WordCard, pool: List<WordCard>, count: Int = 4): List<WordCard> {
        val targetPos = posRegex.find(target.meaning.trim())?.value?.lowercase().orEmpty()
        val seenWords = mutableSetOf(target.word.lowercase())
        val seenMeanings = mutableSetOf(target.meaning.trim().lowercase())
        val samePos = mutableListOf<WordCard>()
        val otherPos = mutableListOf<WordCard>()

        // Bounded random sampling avoids O(N) full-library shuffle on 10,000+ word decks (P1-10)
        val needed = max(0, count - 1)
        val poolSize = pool.size
        val sampleLimit = min(poolSize, 96)
        val startOffset = if (poolSize > sampleLimit) kotlin.random.Random.nextInt(poolSize) else 0

        for (step in 0 until sampleLimit) {
            val w = pool[(startOffset + step) % poolSize]
            if (w.id == target.id) continue
            val wk = w.word.lowercase()
            val mk = w.meaning.trim().lowercase()
            if (wk in seenWords || mk in seenMeanings) continue
            seenWords += wk
            seenMeanings += mk
            val pos = posRegex.find(w.meaning.trim())?.value?.lowercase().orEmpty()
            if (targetPos.isNotEmpty() && pos == targetPos) {
                samePos += w
                if (samePos.size >= needed * 4) break
            } else if (otherPos.size < needed * 4) {
                otherPos += w
            }
        }

        val distractors = (samePos.shuffled() + otherPos.shuffled()).take(needed)
        return (listOf(target) + distractors).shuffled()
    }

    /**
     * Full edit-path LCS diff including EXTRA typed characters (so typing "cart" for "cat"
     * explicitly flags the extra 'r' instead of showing all-green!). Bounded to 80 chars.
     */
    fun computeSpellingDiff(targetWord: String, typedWord: String): List<SpellingDiffCell> {
        val target = targetWord.trim().take(80)
        val typed = typedWord.trim().take(80)
        val n = target.length
        val m = typed.length
        if (m == 0) {
            return target.map { SpellingDiffCell(it, DiffCharState.MISS) }
        }
        val tLow = target.lowercase()
        val yLow = typed.lowercase()
        val dp = Array(n + 1) { IntArray(m + 1) }

        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                dp[i][j] = if (tLow[i] == yLow[j]) {
                    dp[i + 1][j + 1] + 1
                } else {
                    max(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        val out = mutableListOf<SpellingDiffCell>()
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                tLow[i] == yLow[j] -> {
                    out += SpellingDiffCell(target[i], DiffCharState.OK)
                    i++
                    j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    out += SpellingDiffCell(target[i], DiffCharState.ERR)
                    i++
                }
                else -> {
                    out += SpellingDiffCell(typed[j], DiffCharState.EXTRA)
                    j++
                }
            }
        }
        while (i < n) {
            out += SpellingDiffCell(target[i], DiffCharState.MISS)
            i++
        }
        while (j < m) {
            out += SpellingDiffCell(typed[j], DiffCharState.EXTRA)
            j++
        }
        return out
    }

    fun computeReviewForecast(words: List<WordCard>, todayKey: String, days: Int = 7): List<ForecastDay> {
        val dates = (0 until days).map { DateUtil.addDays(todayKey, it.toLong()) }
        val buckets = dates.associateWith { 0 }.toMutableMap()
        for (w in words) {
            val next = w.nextReviewDate ?: continue
            if (w.wordStatus == WordStatus.NEW) continue
            val effective = if (next <= todayKey) todayKey else next
            if (effective in buckets) {
                buckets[effective] = (buckets[effective] ?: 0) + 1
            }
        }
        return dates.map { d ->
            ForecastDay(d, DateUtil.formatShortDate(d, todayKey), buckets[d] ?: 0)
        }
    }

    fun computeStreak(logs: List<DailyLog>, todayKey: String): Int {
        val active = logs.filter { it.newLearned > 0 || it.reviewed > 0 }.map { it.date }.toSet()
        if (active.isEmpty()) return 0
        var cursor = if (todayKey in active) todayKey else DateUtil.addDays(todayKey, -1)
        if (cursor !in active) return 0
        var streak = 0
        while (cursor in active) {
            streak++
            cursor = DateUtil.addDays(cursor, -1)
        }
        return streak
    }

    fun computeActivityHeatmap(logs: List<DailyLog>, todayKey: String, days: Int = 30): List<HeatmapCell> {
        val byDate = logs.associateBy { it.date }
        return (days - 1 downTo 0).map { offset ->
            val date = DateUtil.addDays(todayKey, -offset.toLong())
            val log = byDate[date]
            val n = log?.newLearned ?: 0
            val r = log?.reviewed ?: 0
            val sec = log?.studySeconds ?: 0
            val total = n + r
            val level = when {
                total > 30 -> 4
                total >= 16 -> 3
                total >= 6 -> 2
                total >= 1 -> 1
                else -> 0
            }
            HeatmapCell(date, n, r, sec, total, level)
        }
    }

    fun computeReviewAccuracy(logs: List<DailyLog>, todayKey: String, days: Int = 7): ReviewAccuracy {
        val start = if (days > 0) DateUtil.addDays(todayKey, -(days - 1).toLong()) else ""
        var known = 0
        var fuzzy = 0
        var forgot = 0
        for (l in logs) {
            if (days > 0 && (l.date < start || l.date > todayKey)) continue
            known += l.known
            fuzzy += l.fuzzy
            forgot += l.forgot
        }
        val total = known + fuzzy + forgot
        val pct = if (total > 0) ((known.toDouble() / total) * 100.0).roundToInt() else null
        return ReviewAccuracy(total, known, fuzzy, forgot, pct)
    }

    fun computeEstimatedFinishDays(unseenCount: Int, dailyNewLimit: Int): Int? {
        if (unseenCount <= 0 || dailyNewLimit <= 0) return null
        return ceil(unseenCount.toDouble() / dailyNewLimit).toInt()
    }

    fun computeTotalStudySeconds(logs: List<DailyLog>): Int =
        logs.sumOf { max(0, it.studySeconds) }

    fun buildForecastFromCounts(
        todayKey: String,
        countsByDate: Map<String, Int>,
        days: Int = 7,
    ): List<ForecastDay> {
        return (0 until days).map { offset ->
            val d = DateUtil.addDays(todayKey, offset.toLong())
            ForecastDay(d, DateUtil.formatShortDate(d, todayKey), countsByDate[d] ?: 0)
        }
    }

    fun computeAchievementsFromStats(
        stats: GlobalWordStats,
        logs: List<DailyLog>,
        bookCount: Int,
        todayKey: String,
    ): List<AchievementBadge> {
        val learned = stats.learnedCount
        val mastered = stats.masteredCount
        val reviews = logs.sumOf { it.reviewed }
        val streak = computeStreak(logs, todayKey)
        val notes = stats.notesCount

        return listOf(
            AchievementBadge("first-10", "初露锋芒", "累计学习 10 个新词", learned >= 10, "${min(learned, 10)} / 10"),
            AchievementBadge("centurion", "百词里程碑", "累计学习 100 个新词", learned >= 100, "${min(learned, 100)} / 100"),
            AchievementBadge("master-20", "长时记忆官", "20 词进入已掌握", mastered >= 20, "${min(mastered, 20)} / 20"),
            AchievementBadge("streak-7", "七日连击", "连续 7 天学习打卡", streak >= 7, "${min(streak, 7)} / 7 天"),
            AchievementBadge("review-100", "复习践行者", "累计复习 100 次", reviews >= 100, "${min(reviews, 100)} / 100"),
            AchievementBadge("collector", "笔记词书家", "拥有≥2本词书或≥5条笔记", bookCount >= 2 || notes >= 5, "$bookCount 书 · $notes 笔记"),
        )
    }

    fun computeAchievements(
        words: List<WordCard>,
        logs: List<DailyLog>,
        books: List<WordBook>,
        todayKey: String,
    ): List<AchievementBadge> {
        return computeAchievementsFromStats(
            stats = GlobalWordStats(
                totalCount = words.size,
                learnedCount = words.count { it.wordStatus != WordStatus.NEW },
                masteredCount = words.count { it.wordStatus == WordStatus.MASTERED },
                notesCount = words.count { it.note.isNotBlank() },
            ),
            logs = logs,
            bookCount = books.size,
            todayKey = todayKey,
        )
    }
}
