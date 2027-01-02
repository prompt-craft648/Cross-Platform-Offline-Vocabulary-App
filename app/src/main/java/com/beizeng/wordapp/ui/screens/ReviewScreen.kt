package com.beizeng.wordapp.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.beizeng.wordapp.audio.AudioOwner
import com.beizeng.wordapp.audio.SpeechEngine
import com.beizeng.wordapp.core.SrsEngine
import com.beizeng.wordapp.model.*
import com.beizeng.wordapp.ui.MainUiState
import com.beizeng.wordapp.ui.components.*
import com.beizeng.wordapp.ui.theme.WordAppTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlin.math.max
import kotlin.math.min

enum class ReviewScope(val label: String) {
    ACTIVE_BOOK("当前词书"),
    ALL_BOOKS("全部到期"),
    HARD_WORDS("难词专攻"),
}

private data class ReviewUndoSnapshot(
    val snapshotId: Int,
    val previousQueue: List<ReviewSessionItem>,
    val previousMissedWordIds: Set<String>,
    val previousCard: WordCard,
    val rating: ReviewRating,
    val mutatedSchedule: Boolean,
    val incrementedReviewed: Boolean,
    val originalDateKey: String,
    val studySecondsDelta: Int,
)

@Composable
fun ReviewScreen(
    state: MainUiState,
    initialHardOnly: Boolean,
    speechEngine: SpeechEngine,
    onObserveDeckCards: (List<String>) -> Flow<Map<String, WordCard>>,
    onLoadWordsByIds: suspend (List<String>) -> List<WordCard>,
    onLoadDueWords: suspend (scope: String, activeBookId: String?, todayKey: String, order: ReviewOrder, limit: Int) -> List<WordCard>,
    onLoadQuizChoices: suspend (WordCard) -> List<WordCard>,
    onLookupRelatedWord: suspend (String) -> WordCard?,
    onLoadPersistedSession: suspend (sessionKey: String) -> PersistedStudySession?,
    onLoadLatestReviewSession: suspend (todayKey: String, activeBookId: String?) -> PersistedStudySession?,
    onSavePersistedSession: (PersistedStudySession) -> Unit,
    onClearPersistedSession: (sessionKey: String) -> Unit,
    onChangeStudyMode: (StudyMode) -> Unit,
    onToggleStar: (WordCard) -> Unit,
    onSaveNote: (WordCard, String) -> Unit,
    onEditCard: (WordCard) -> Unit,
    onCommitReviewAttempt: (
        wordId: String,
        rating: ReviewRating,
        attemptType: ReviewAttemptType,
        dateKey: String,
        multiplier: Double,
        masteryThresholdDays: Int,
        studySecondsDelta: Int,
        onCommitted: (WordCard?, Boolean) -> Unit,
    ) -> Unit,
    onUndoReviewAttempt: (
        previousCard: WordCard,
        rating: ReviewRating,
        mutatedSchedule: Boolean,
        originalDateKey: String,
        studySecondsDelta: Int,
    ) -> Unit,
    onGoDashboard: () -> Unit,
    onGoLearn: () -> Unit,
    onShowToast: (String) -> Unit,
) {
    val palette = WordAppTheme.palette
    val settings = state.settings
    val studyMode = StudyMode.fromId(settings.studyMode)
    val reviewOrder = ReviewOrder.fromId(settings.reviewOrder)

    var scope by remember {
        mutableStateOf(if (initialHardOnly) ReviewScope.HARD_WORDS else ReviewScope.ALL_BOOKS)
    }
    var scopeMenuExpanded by remember { mutableStateOf(false) }
    var reloadTrigger by remember { mutableIntStateOf(0) }
    var extraAllowance by remember { mutableIntStateOf(0) }
    var isDrillMode by remember { mutableStateOf(false) }
    var pendingDrillIds by remember { mutableStateOf<List<String>?>(null) }
    var isExplicitScopeSwitch by remember { mutableStateOf(false) }
    var lastLoadedDateKey by remember { mutableStateOf(state.todayKey) }
    var lastInitialHardOnly by remember { mutableStateOf(initialHardOnly) }
    var activeLegacySessionKey by remember { mutableStateOf<String?>(null) }
    var isLoadingSession by remember { mutableStateOf(true) }

    var queue by remember { mutableStateOf<List<ReviewSessionItem>>(emptyList()) }
    var initialSessionCount by remember { mutableIntStateOf(0) }
    var reviewedInSession by remember { mutableIntStateOf(0) }
    var cardStepCounter by remember { mutableIntStateOf(0) }
    var lastGradedStep by remember { mutableIntStateOf(-1) }
    var snapshotSeq by remember { mutableIntStateOf(0) }
    var missedWordIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var missedCardsForSummary by remember { mutableStateOf<List<WordCard>>(emptyList()) }
    var sessionStartedAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var cardShownAt by remember { mutableLongStateOf(System.currentTimeMillis()) }

    var deckPhase by remember { mutableStateOf(DeckPhase.IDLE) }
    var revealed by remember { mutableStateOf(false) }
    var promotedFromSwipe by remember { mutableStateOf(false) }
    var pickedQuizWord by remember { mutableStateOf<WordCard?>(null) }
    var typedSpelling by remember { mutableStateOf("") }
    var undoStack by remember { mutableStateOf<List<ReviewUndoSnapshot>>(emptyList()) }
    var celebrateKey by remember { mutableIntStateOf(0) }
    var detailJumpCard by remember { mutableStateOf<WordCard?>(null) }

    DisposableEffect(Unit) {
        onDispose { speechEngine.stopForegroundIfActive() }
    }

    fun activeSessionKey(drill: Boolean = isDrillMode, targetScope: ReviewScope = scope): String =
        if (drill) "review_DRILL" else "review_${targetScope.name}"

    fun persistCurrentSession(
        nextQueue: List<ReviewSessionItem>,
        nextReviewed: Int,
        nextMissed: Set<String>,
        initCount: Int = initialSessionCount,
    ) {
        val key = activeSessionKey()
        activeLegacySessionKey?.let { legacyKey ->
            if (legacyKey != key) {
                onClearPersistedSession(legacyKey)
            }
            activeLegacySessionKey = null
        }
        if (nextQueue.isEmpty()) {
            onClearPersistedSession(key)
            return
        }
        onSavePersistedSession(
            PersistedStudySession(
                sessionKey = key,
                bookId = state.activeBook?.id,
                scope = if (isDrillMode) "DRILL" else scope.name,
                dateKey = state.todayKey,
                initialCount = initCount,
                completedCount = nextReviewed,
                items = nextQueue.map { PersistedSessionItem(wordId = it.wordId, attemptType = it.attemptType) },
                missedWordIds = nextMissed,
                startedAt = sessionStartedAt,
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    // Automatically reload if midnight passes while Review screen is on empty/completed summary
    LaunchedEffect(state.todayKey, state.ready) {
        if (state.ready && state.todayKey != lastLoadedDateKey && queue.isEmpty() && !isLoadingSession) {
            isDrillMode = false
            pendingDrillIds = null
            extraAllowance = 0
            isExplicitScopeSwitch = false
            reloadTrigger++
        }
    }

    LaunchedEffect(initialHardOnly, state.activeBook?.id, reloadTrigger, state.ready) {
        if (!state.ready) return@LaunchedEffect
        if (initialHardOnly != lastInitialHardOnly) {
            lastInitialHardOnly = initialHardOnly
            isDrillMode = false
            pendingDrillIds = null
            extraAllowance = 0
            isExplicitScopeSwitch = false
            scope = if (initialHardOnly) ReviewScope.HARD_WORDS else ReviewScope.ALL_BOOKS
        }

        val drillToStart = pendingDrillIds
        pendingDrillIds = null
        val allowance = extraAllowance
        extraAllowance = 0
        val explicitSwitch = isExplicitScopeSwitch
        isExplicitScopeSwitch = false

        isLoadingSession = true
        speechEngine.stopForegroundIfActive()

        if (drillToStart == null && allowance == 0) {
            if (!initialHardOnly && reloadTrigger == 0 && !explicitSwitch) {
                val latest = onLoadLatestReviewSession(state.todayKey, state.activeBook?.id)?.takeIf {
                    it.dateKey == state.todayKey &&
                        it.items.isNotEmpty() &&
                        (it.scope != ReviewScope.ACTIVE_BOOK.name || it.bookId == state.activeBook?.id)
                }
                if (latest != null) {
                    val existingIds = onLoadWordsByIds(latest.items.map { it.wordId }).map { it.id }.toSet()
                    val validItems = latest.items
                        .filter { it.wordId in existingIds }
                        .map { ReviewSessionItem(it.wordId, it.attemptType) }
                    if (validItems.isNotEmpty()) {
                        if (latest.scope == "DRILL") {
                            isDrillMode = true
                        } else {
                            isDrillMode = false
                            scope = ReviewScope.entries.firstOrNull { it.name == latest.scope } ?: ReviewScope.ALL_BOOKS
                        }
                        val expectedKey = activeSessionKey()
                        activeLegacySessionKey = if (latest.sessionKey != expectedKey) latest.sessionKey else null
                        queue = validItems
                        initialSessionCount = max(latest.initialCount, validItems.size + latest.completedCount)
                        reviewedInSession = latest.completedCount
                        missedWordIds = latest.missedWordIds
                        missedCardsForSummary = emptyList()
                        sessionStartedAt = latest.startedAt
                        cardStepCounter = 0
                        lastGradedStep = -1
                        deckPhase = DeckPhase.IDLE
                        undoStack = emptyList()
                        cardShownAt = System.currentTimeMillis()
                        revealed = false
                        pickedQuizWord = null
                        typedSpelling = ""
                        lastLoadedDateKey = state.todayKey
                        isLoadingSession = false
                        return@LaunchedEffect
                    } else {
                        onClearPersistedSession(latest.sessionKey)
                    }
                }
            } else {
                if (initialHardOnly && !explicitSwitch) {
                    scope = ReviewScope.HARD_WORDS
                    isDrillMode = false
                }
                val targetKey = activeSessionKey(drill = false, targetScope = scope)
                val savedForScope = onLoadPersistedSession(targetKey)?.takeIf {
                    it.dateKey == state.todayKey &&
                        it.items.isNotEmpty() &&
                        (scope != ReviewScope.ACTIVE_BOOK || it.bookId == state.activeBook?.id)
                }
                if (savedForScope != null) {
                    val existingIds = onLoadWordsByIds(savedForScope.items.map { it.wordId }).map { it.id }.toSet()
                    val validItems = savedForScope.items
                        .filter { it.wordId in existingIds }
                        .map { ReviewSessionItem(it.wordId, it.attemptType) }
                    if (validItems.isNotEmpty()) {
                        isDrillMode = false
                        activeLegacySessionKey = null
                        queue = validItems
                        initialSessionCount = max(savedForScope.initialCount, validItems.size + savedForScope.completedCount)
                        reviewedInSession = savedForScope.completedCount
                        missedWordIds = savedForScope.missedWordIds
                        missedCardsForSummary = emptyList()
                        sessionStartedAt = savedForScope.startedAt
                        cardStepCounter = 0
                        lastGradedStep = -1
                        deckPhase = DeckPhase.IDLE
                        undoStack = emptyList()
                        cardShownAt = System.currentTimeMillis()
                        revealed = false
                        pickedQuizWord = null
                        typedSpelling = ""
                        lastLoadedDateKey = state.todayKey
                        isLoadingSession = false
                        return@LaunchedEffect
                    } else {
                        onClearPersistedSession(targetKey)
                    }
                }
            }
        }

        activeLegacySessionKey = null
        val list = if (drillToStart != null) {
            isDrillMode = true
            onLoadWordsByIds(drillToStart)
        } else {
            isDrillMode = false
            val cap = when {
                scope == ReviewScope.HARD_WORDS -> 500
                allowance == Int.MAX_VALUE -> 1000
                allowance > 0 -> allowance
                else -> max(0, settings.dailyReviewLimit - state.todayLog.reviewed)
            }
            onLoadDueWords(scope.name, state.activeBook?.id, state.todayKey, reviewOrder, cap)
        }
        val isDrillSession = isDrillMode || scope == ReviewScope.HARD_WORDS
        val initialType = if (isDrillSession) ReviewAttemptType.DRILL else ReviewAttemptType.DUE
        val newQueue = list.map { ReviewSessionItem(it.id, initialType) }
        queue = newQueue
        initialSessionCount = list.size
        reviewedInSession = 0
        cardStepCounter = 0
        lastGradedStep = -1
        deckPhase = DeckPhase.IDLE
        missedWordIds = emptySet()
        missedCardsForSummary = emptyList()
        undoStack = emptyList()
        sessionStartedAt = System.currentTimeMillis()
        cardShownAt = System.currentTimeMillis()
        revealed = false
        pickedQuizWord = null
        typedSpelling = ""
        lastLoadedDateKey = state.todayKey
        isLoadingSession = false
    }

    // 3-Card Deck Prefetch ONLY (current + next + prev) — ZERO 30k-word RAM overhead!
    val currentItem = queue.firstOrNull()
    val nextItem = if (queue.size > 1) queue[1] else null
    val prevItem = if (queue.size > 1) queue.last() else null
    val deckIds = remember(currentItem?.wordId, nextItem?.wordId, prevItem?.wordId) {
        listOfNotNull(currentItem?.wordId, nextItem?.wordId, prevItem?.wordId).distinct()
    }
    val deckMap by remember(deckIds) {
        if (deckIds.isEmpty()) flowOf(emptyMap()) else onObserveDeckCards(deckIds)
    }.collectAsState(initial = emptyMap())

    val currentCard = currentItem?.let { deckMap[it.wordId] }
    val nextCard = nextItem?.let { deckMap[it.wordId] }
    val prevCard = prevItem?.let { deckMap[it.wordId] }
    var spellInput by remember(currentCard?.id, cardStepCounter) { mutableStateOf("") }

    LaunchedEffect(queue.isEmpty(), missedWordIds) {
        missedCardsForSummary = if (queue.isEmpty() && missedWordIds.isNotEmpty()) {
            onLoadWordsByIds(missedWordIds.toList())
        } else {
            emptyList()
        }
    }

    var quizChoices by remember { mutableStateOf<List<WordCard>>(emptyList()) }
    LaunchedEffect(currentCard?.id, studyMode) {
        quizChoices = if (currentCard != null && (studyMode == StudyMode.QUIZ || studyMode == StudyMode.LISTEN)) {
            onLoadQuizChoices(currentCard)
        } else emptyList()
    }

    LaunchedEffect(currentCard?.id, cardStepCounter, studyMode) {
        cardShownAt = System.currentTimeMillis()
        revealed = false
        pickedQuizWord = null
        typedSpelling = ""
        if (currentCard != null && ((settings.autoSpeak && studyMode != StudyMode.ZH_TO_EN) || studyMode == StudyMode.LISTEN)) {
            speechEngine.speakPronunciation(
                word = currentCard.word,
                pron = currentCard.effectivePronunciations().firstOrNull(),
                owner = AudioOwner.REVIEW,
            )
        }
    }

    LaunchedEffect(revealed, currentCard?.id) {
        if (revealed && currentCard != null) {
            currentCard.effectiveExamples().firstOrNull()?.en?.let { speechEngine.prewarmSentence(it) }
        }
    }

    fun browseCard(forward: Boolean) {
        if (queue.size <= 1) return
        speechEngine.stopForegroundIfActive()
        promotedFromSwipe = true
        revealed = false
        pickedQuizWord = null
        typedSpelling = ""
        cardStepCounter++
        val nextQueue = if (forward) {
            queue.drop(1) + queue.first()
        } else {
            listOf(queue.last()) + queue.dropLast(1)
        }
        queue = nextQueue
        persistCurrentSession(nextQueue, reviewedInSession, missedWordIds)
    }

    fun formatItemStatusLabel(card: WordCard, item: ReviewSessionItem): String {
        val base = formatCardStatusLabel(card)
        return when (item.attemptType) {
            ReviewAttemptType.DUE -> base
            ReviewAttemptType.RETRY -> "本轮重练 · 不重复倍增"
            ReviewAttemptType.DRILL -> "专项练习 · 不改排程"
        }
    }

    fun handleRating(rating: ReviewRating) {
        if (deckPhase != DeckPhase.IDLE || lastGradedStep == cardStepCounter) return
        val item = currentItem ?: return
        val card = currentCard ?: return
        lastGradedStep = cardStepCounter

        speechEngine.stopForegroundIfActive()
        promotedFromSwipe = false

        val actionDateKey = state.todayKey
        val elapsedSec = (((System.currentTimeMillis() - cardShownAt) / 1000L).toInt()).coerceIn(1, 180)
        val previewRes = SrsEngine.applyReviewAttempt(
            card = card,
            rating = rating,
            attemptType = item.attemptType,
            todayKey = actionDateKey,
            multiplier = settings.intervalMultiplier,
            masteryThresholdDays = settings.masteryThresholdDays,
        )

        val chime = when (rating) {
            ReviewRating.KNOWN -> "good"
            ReviewRating.FUZZY -> "fuzzy"
            ReviewRating.FORGOT -> "again"
        }
        speechEngine.playChime(chime)

        val prevMissed = missedWordIds
        val nextMissed = if (rating != ReviewRating.KNOWN) missedWordIds + card.id else missedWordIds
        missedWordIds = nextMissed

        val rest = queue.drop(1)
        val nextReviewed: Int
        val nextQueue = if (previewRes.shouldRequeueInSession) {
            nextReviewed = reviewedInSession
            val gap = if (rating == ReviewRating.FORGOT) 2 else 4
            val insertAt = min(gap, rest.size)
            val requeueType = if (item.attemptType == ReviewAttemptType.DRILL) {
                ReviewAttemptType.DRILL
            } else {
                ReviewAttemptType.RETRY
            }
            buildList {
                addAll(rest.take(insertAt))
                add(ReviewSessionItem(card.id, requeueType))
                addAll(rest.drop(insertAt))
            }
        } else {
            nextReviewed = reviewedInSession + 1
            reviewedInSession = nextReviewed
            rest
        }

        val snapId = ++snapshotSeq
        onCommitReviewAttempt(
            card.id,
            rating,
            item.attemptType,
            actionDateKey,
            settings.intervalMultiplier,
            settings.masteryThresholdDays,
            elapsedSec,
        ) { dbPrevCard, _ ->
            if (dbPrevCard != null) {
                undoStack = undoStack.map { snap ->
                    if (snap.snapshotId == snapId) snap.copy(previousCard = dbPrevCard) else snap
                }
            }
        }

        undoStack = (undoStack + ReviewUndoSnapshot(
            snapshotId = snapId,
            previousQueue = queue,
            previousMissedWordIds = prevMissed,
            previousCard = card,
            rating = rating,
            mutatedSchedule = previewRes.mutatesSchedule,
            incrementedReviewed = !previewRes.shouldRequeueInSession,
            originalDateKey = actionDateKey,
            studySecondsDelta = elapsedSec,
        )).takeLast(12)

        revealed = false
        pickedQuizWord = null
        typedSpelling = ""
        cardStepCounter++
        queue = nextQueue
        persistCurrentSession(nextQueue, nextReviewed, nextMissed)

        if (nextQueue.isEmpty() && initialSessionCount > 0) {
            celebrateKey++
            speechEngine.playChime("celebrate")
        }
    }

    fun handleUndo() {
        if (deckPhase != DeckPhase.IDLE) return
        val last = undoStack.lastOrNull() ?: return
        speechEngine.stopForegroundIfActive()
        promotedFromSwipe = false
        undoStack = undoStack.dropLast(1)
        onUndoReviewAttempt(
            last.previousCard,
            last.rating,
            last.mutatedSchedule,
            last.originalDateKey,
            last.studySecondsDelta,
        )
        val nextReviewed = if (last.incrementedReviewed) max(0, reviewedInSession - 1) else reviewedInSession
        reviewedInSession = nextReviewed
        missedWordIds = last.previousMissedWordIds
        revealed = false
        pickedQuizWord = null
        typedSpelling = ""
        cardStepCounter++
        queue = last.previousQueue
        persistCurrentSession(last.previousQueue, nextReviewed, last.previousMissedWordIds)
        onShowToast("已撤销上次评定")
    }

    val scopeCounts = mapOf(
        ReviewScope.ACTIVE_BOOK to state.dueActiveCount,
        ReviewScope.ALL_BOOKS to state.dueAllCount,
        ReviewScope.HARD_WORDS to state.hardWordsCount,
    )

    val remainingOutsideCap = when (scope) {
        ReviewScope.ACTIVE_BOOK -> state.dueActiveCount
        ReviewScope.ALL_BOOKS -> state.dueAllCount
        ReviewScope.HARD_WORDS -> state.hardWordsCount
    }

    Box(modifier = Modifier.fillMaxSize().imePadding()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .clickable { scopeMenuExpanded = true }
                            .padding(vertical = 2.dp),
                    ) {
                        Text(
                            text = if (isDrillMode) "易忘复盘" else scope.label,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.text,
                        )
                        Text(
                            text = "${queue.size}",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.review,
                            fontWeight = FontWeight.Bold,
                        )
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "切换复习范围",
                            tint = palette.muted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    DropdownMenu(expanded = scopeMenuExpanded, onDismissRequest = { scopeMenuExpanded = false }) {
                        ReviewScope.entries.forEach { sc ->
                            val sel = scope == sc && !isDrillMode
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "${sc.label} (${scopeCounts[sc] ?: 0})",
                                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                        color = if (sel) palette.review else palette.text,
                                    )
                                },
                                trailingIcon = {
                                    if (sel) Icon(Icons.Rounded.Check, contentDescription = null, tint = palette.review, modifier = Modifier.size(16.dp))
                                },
                                onClick = {
                                    scopeMenuExpanded = false
                                    pendingDrillIds = null
                                    isDrillMode = false
                                    extraAllowance = 0
                                    scope = sc
                                    isExplicitScopeSwitch = true
                                    reloadTrigger++
                                },
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (undoStack.isNotEmpty()) {
                        IconButton(onClick = { handleUndo() }, modifier = Modifier.size(34.dp)) {
                            Icon(
                                Icons.AutoMirrored.Rounded.Undo,
                                contentDescription = "撤销",
                                tint = palette.muted,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    StudyModeDropdownChip(
                        currentMode = studyMode,
                        accentColor = palette.review,
                        accentSoft = palette.reviewSoft,
                        onSelect = onChangeStudyMode,
                    )
                }
            }

            if (initialSessionCount > 0) {
                val frac = (reviewedInSession.toFloat() / initialSessionCount).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { frac },
                    color = palette.review,
                    trackColor = palette.border.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                )
            }

            if (isLoadingSession || (queue.isNotEmpty() && currentCard == null)) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = palette.review, strokeWidth = 2.5.dp)
                }
            } else if (currentCard == null) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    val elapsedTotal = ((System.currentTimeMillis() - sessionStartedAt) / 1000L).toInt().coerceAtLeast(1)
                    val reachedDailyLimit = scope != ReviewScope.HARD_WORDS &&
                        !isDrillMode &&
                        remainingOutsideCap > 0 &&
                        state.todayLog.reviewed >= settings.dailyReviewLimit
                    val extras: List<Pair<String, () -> Unit>> = if (remainingOutsideCap > 0 && scope != ReviewScope.HARD_WORDS) {
                        listOf(
                            "继续 +20 词" to {
                                pendingDrillIds = null
                                extraAllowance = 20
                                isExplicitScopeSwitch = false
                                reloadTrigger++
                                Unit
                            },
                            "清空全部 ($remainingOutsideCap)" to {
                                pendingDrillIds = null
                                extraAllowance = Int.MAX_VALUE
                                isExplicitScopeSwitch = false
                                reloadTrigger++
                                Unit
                            },
                        )
                    } else emptyList()

                    val nextUpcoming = state.forecast.drop(1).firstOrNull { it.count > 0 }

                    SessionSummaryCard(
                        title = when {
                            reviewedInSession > 0 -> "本轮复习已完成"
                            reachedDailyLimit -> "今日复习上限已达成"
                            scope == ReviewScope.HARD_WORDS -> "暂无难词需要专攻"
                            else -> "当前暂无到期词"
                        },
                        subtitle = when {
                            reachedDailyLimit -> "已达每日上限（${settings.dailyReviewLimit} 次），还有 $remainingOutsideCap 词可继续清空。"
                            remainingOutsideCap > 0 && scope != ReviewScope.HARD_WORDS -> "当前还有 $remainingOutsideCap 个到期词等待复习，可随时继续。"
                            scope == ReviewScope.HARD_WORDS && reviewedInSession > 0 -> "难词专项练习不会修改正式复习排程，随时可再来巩固。"
                            scope == ReviewScope.HARD_WORDS -> "在学习或词书中标星收藏，或答错过的词会自动进入难词本。"
                            nextUpcoming != null -> "下次到期：${nextUpcoming.label}（${nextUpcoming.date}）预计 ${nextUpcoming.count} 词。"
                            else -> "去学习新词吧，明天会自动进入 ×${settings.intervalMultiplier} 倍增复习。"
                        },
                        accentColor = palette.review,
                        elapsedSeconds = elapsedTotal,
                        completedCount = reviewedInSession,
                        missedWords = missedCardsForSummary,
                        onDrillMissed = if (missedCardsForSummary.isNotEmpty()) {
                            {
                                extraAllowance = 0
                                isExplicitScopeSwitch = false
                                pendingDrillIds = missedCardsForSummary.map { it.id }
                                reloadTrigger++
                            }
                        } else null,
                        primaryActionLabel = if (state.remainingNewToday > 0) "去学新词 (${state.remainingNewToday})" else "返回概览",
                        onPrimaryAction = if (state.remainingNewToday > 0) onGoLearn else onGoDashboard,
                        secondaryActionLabel = "回首页",
                        onSecondaryAction = onGoDashboard,
                        extraBatchActions = extras,
                    )
                }
            } else {
                val activeItem = currentItem!!
                val statusColorForItem = when (activeItem.attemptType) {
                    ReviewAttemptType.DUE -> palette.review
                    ReviewAttemptType.RETRY -> palette.warn
                    ReviewAttemptType.DRILL -> palette.learn
                }
                val statusSoftForItem = when (activeItem.attemptType) {
                    ReviewAttemptType.DUE -> palette.reviewSoft
                    ReviewAttemptType.RETRY -> palette.warnSoft
                    ReviewAttemptType.DRILL -> palette.learnSoft
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
                ) {
                    SwipeableStudyCard(
                        cardKey = "${currentCard.id}-$cardStepCounter",
                        swipeEnabled = queue.size > 1,
                        hasNextCard = nextCard != null,
                        promotedFromSwipe = promotedFromSwipe,
                        accentColor = palette.review,
                        onAccentColor = palette.onReview,
                        leftLabel = "下一词",
                        rightLabel = "上一词",
                        onPhaseChange = { deckPhase = it },
                        onSwipeLeft = { browseCard(forward = true) },
                        onSwipeRight = { browseCard(forward = false) },
                        nextCardContent = nextCard?.let { nc ->
                            val nItem = nextItem!!
                            val nColor = when (nItem.attemptType) {
                                ReviewAttemptType.DUE -> palette.review
                                ReviewAttemptType.RETRY -> palette.warn
                                ReviewAttemptType.DRILL -> palette.learn
                            }
                            {
                                NextCardFrontPreview(
                                    card = nc,
                                    statusLabel = formatItemStatusLabel(nc, nItem),
                                    statusColor = nColor,
                                    onStatusColor = if (nItem.attemptType == ReviewAttemptType.DRILL) palette.onLearn else palette.onReview,
                                    studyMode = studyMode,
                                    speechLang = settings.speechLang,
                                )
                            }
                        },
                        prevCardContent = prevCard?.let { pc ->
                            val pItem = prevItem!!
                            val pColor = when (pItem.attemptType) {
                                ReviewAttemptType.DUE -> palette.review
                                ReviewAttemptType.RETRY -> palette.warn
                                ReviewAttemptType.DRILL -> palette.learn
                            }
                            {
                                NextCardFrontPreview(
                                    card = pc,
                                    statusLabel = formatItemStatusLabel(pc, pItem),
                                    statusColor = pColor,
                                    onStatusColor = if (pItem.attemptType == ReviewAttemptType.DRILL) palette.onLearn else palette.onReview,
                                    studyMode = studyMode,
                                    speechLang = settings.speechLang,
                                )
                            }
                        },
                    ) {
                        val tapToRevealEnabled = !revealed && (studyMode == StudyMode.EN_TO_ZH || studyMode == StudyMode.ZH_TO_EN)
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (tapToRevealEnabled) {
                                        Modifier.clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                        ) {
                                            revealed = true
                                            speechEngine.playChime("flip")
                                            if (studyMode == StudyMode.ZH_TO_EN) {
                                                speechEngine.speakPronunciation(
                                                    word = currentCard.word,
                                                    pron = currentCard.effectivePronunciations().firstOrNull(),
                                                    owner = AudioOwner.REVIEW,
                                                )
                                            }
                                        }
                                    } else Modifier
                                )
                                .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 0.dp),
                        ) {
                            CardMetaBar(
                                card = currentCard,
                                statusLabel = formatItemStatusLabel(currentCard, activeItem),
                                statusColor = statusColorForItem,
                                statusSoft = statusSoftForItem,
                                onToggleStar = { onToggleStar(currentCard) },
                                onSaveNote = { onSaveNote(currentCard, it) },
                                onEditCard = { onEditCard(currentCard) },
                            )

                            AnimatedContent(
                                targetState = revealed,
                                transitionSpec = {
                                    fadeIn(tween(180)) togetherWith fadeOut(tween(110))
                                },
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                label = "review_card_face",
                            ) { isRevealed ->
                                if (!isRevealed) {
                                    Box(modifier = Modifier.fillMaxSize()) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .verticalScroll(rememberScrollState()),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center,
                                        ) {
                                            when (studyMode) {
                                                StudyMode.EN_TO_ZH -> {
                                                    Text(
                                                        text = currentCard.word,
                                                        style = MaterialTheme.typography.displaySmall,
                                                        color = palette.text,
                                                        textAlign = TextAlign.Center,
                                                        modifier = Modifier.fillMaxWidth(),
                                                    )
                                                    Spacer(Modifier.height(14.dp))
                                                    PhoneticPillsRow(
                                                        card = currentCard,
                                                        speechEngine = speechEngine,
                                                        speechLang = settings.speechLang,
                                                        audioOwner = AudioOwner.REVIEW,
                                                    )
                                                    Spacer(Modifier.height(36.dp))
                                                    Text(
                                                        text = "点卡片核对释义 · 左右滑翻看词卡（不计评定）",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = palette.muted.copy(alpha = 0.7f),
                                                    )
                                                }
                                                StudyMode.ZH_TO_EN -> {
                                                    Text(
                                                        text = currentCard.meaning,
                                                        style = MaterialTheme.typography.headlineSmall,
                                                        color = palette.text,
                                                        textAlign = TextAlign.Center,
                                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                                                    )
                                                    Spacer(Modifier.height(32.dp))
                                                    Text(
                                                        text = "点卡片核对英文 · 左右滑翻看词卡（不计评定）",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = palette.muted.copy(alpha = 0.7f),
                                                    )
                                                }
                                                StudyMode.QUIZ -> {
                                                    Text(
                                                        text = currentCard.word,
                                                        style = MaterialTheme.typography.displaySmall,
                                                        color = palette.text,
                                                        textAlign = TextAlign.Center,
                                                    )
                                                    Spacer(Modifier.height(10.dp))
                                                    PhoneticPillsRow(
                                                        card = currentCard,
                                                        speechEngine = speechEngine,
                                                        speechLang = settings.speechLang,
                                                        audioOwner = AudioOwner.REVIEW,
                                                    )
                                                    Spacer(Modifier.height(20.dp))
                                                    QuizPromptBlock(
                                                        choices = quizChoices,
                                                        isListenMode = false,
                                                        onPick = { opt ->
                                                            pickedQuizWord = opt
                                                            revealed = true
                                                            speechEngine.playChime(if (opt.id == currentCard.id) "good" else "again")
                                                        },
                                                    )
                                                }
                                                StudyMode.LISTEN -> {
                                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                                        FilledIconButton(
                                                            onClick = {
                                                                speechEngine.speakPronunciation(
                                                                    word = currentCard.word,
                                                                    pron = currentCard.effectivePronunciations().firstOrNull(),
                                                                    owner = AudioOwner.REVIEW,
                                                                )
                                                            },
                                                            modifier = Modifier.size(62.dp),
                                                            colors = IconButtonDefaults.filledIconButtonColors(
                                                                containerColor = palette.review,
                                                                contentColor = palette.onReview,
                                                            ),
                                                        ) {
                                                            Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "播放发音", tint = palette.onReview, modifier = Modifier.size(28.dp))
                                                        }
                                                        FilledTonalButton(
                                                            onClick = {
                                                                speechEngine.speakPronunciation(
                                                                    word = currentCard.word,
                                                                    pron = currentCard.effectivePronunciations().firstOrNull(),
                                                                    slow = true,
                                                                    owner = AudioOwner.REVIEW,
                                                                )
                                                            },
                                                            shape = RoundedCornerShape(999.dp),
                                                        ) { Text("慢读") }
                                                    }
                                                    Spacer(Modifier.height(20.dp))
                                                    QuizPromptBlock(
                                                        choices = quizChoices,
                                                        isListenMode = true,
                                                        onPick = { opt ->
                                                            pickedQuizWord = opt
                                                            revealed = true
                                                            speechEngine.playChime(if (opt.id == currentCard.id) "good" else "again")
                                                        },
                                                    )
                                                }
                                                StudyMode.SPELL -> {
                                                    SpellingPromptBlock(
                                                        card = currentCard,
                                                        speechEngine = speechEngine,
                                                        speechLang = settings.speechLang,
                                                        typed = spellInput,
                                                        onTypedChange = { spellInput = it },
                                                        audioOwner = AudioOwner.REVIEW,
                                                        onSubmit = { ans ->
                                                            typedSpelling = ans
                                                            revealed = true
                                                            speechEngine.playChime(
                                                                if (ans.trim().equals(currentCard.word.trim(), ignoreCase = true)) "good" else "again"
                                                            )
                                                        },
                                                        onGiveUp = {
                                                            typedSpelling = ""
                                                            revealed = true
                                                            speechEngine.playChime("flip")
                                                        },
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(16.dp))
                                        }
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomCenter)
                                                .fillMaxWidth()
                                                .height(20.dp)
                                                .background(
                                                    Brush.verticalGradient(
                                                        listOf(Color.Transparent, palette.surface)
                                                    )
                                                )
                                        )
                                    }
                                } else {
                                    Box(modifier = Modifier.fillMaxSize()) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .verticalScroll(rememberScrollState()),
                                        ) {
                                            Spacer(Modifier.height(6.dp))
                                            Text(
                                                text = currentCard.word,
                                                style = MaterialTheme.typography.headlineMedium,
                                                color = palette.text,
                                                textAlign = TextAlign.Center,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                            Spacer(Modifier.height(10.dp))
                                            PhoneticPillsRow(
                                                card = currentCard,
                                                speechEngine = speechEngine,
                                                speechLang = settings.speechLang,
                                                audioOwner = AudioOwner.REVIEW,
                                            )
                                            Spacer(Modifier.height(14.dp))

                                            if (studyMode == StudyMode.QUIZ || studyMode == StudyMode.LISTEN) {
                                                QuizResultBanner(pickedWord = pickedQuizWord, targetWord = currentCard)
                                                Spacer(Modifier.height(12.dp))
                                            } else if (studyMode == StudyMode.SPELL) {
                                                SpellingResultBanner(targetWord = currentCard.word, typedWord = typedSpelling)
                                                Spacer(Modifier.height(12.dp))
                                            }

                                            HorizontalDivider(thickness = 0.5.dp, color = palette.border)
                                            Spacer(Modifier.height(12.dp))

                                            WordDetailsSection(
                                                card = currentCard,
                                                settings = settings,
                                                speechEngine = speechEngine,
                                                onLookupRelatedWord = onLookupRelatedWord,
                                                onSelectRelatedWord = { detailJumpCard = it },
                                                audioOwner = AudioOwner.REVIEW,
                                            )
                                            Spacer(Modifier.height(16.dp))
                                        }
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomCenter)
                                                .fillMaxWidth()
                                                .height(20.dp)
                                                .background(
                                                    Brush.verticalGradient(
                                                        listOf(Color.Transparent, palette.surface)
                                                    )
                                                )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                val keepDays = max(1, currentCard.intervalDays)
                val nextKnownDays = SrsEngine.calcNextInterval(currentCard.intervalDays, settings.intervalMultiplier)
                val forgotSub = when (activeItem.attemptType) {
                    ReviewAttemptType.DUE -> "1天 · 重练"
                    ReviewAttemptType.RETRY -> "继续重练"
                    ReviewAttemptType.DRILL -> "稍后再练"
                }
                val fuzzySub = when (activeItem.attemptType) {
                    ReviewAttemptType.DUE -> "维持 ${keepDays} 天"
                    ReviewAttemptType.RETRY -> "继续重练"
                    ReviewAttemptType.DRILL -> "稍后再练"
                }
                val knownSub = when (activeItem.attemptType) {
                    ReviewAttemptType.DUE -> if (nextKnownDays >= settings.masteryThresholdDays) {
                        "${nextKnownDays}天 · 掌握"
                    } else {
                        "×${settings.intervalMultiplier} → ${nextKnownDays}天后"
                    }
                    ReviewAttemptType.RETRY -> "完成本轮"
                    ReviewAttemptType.DRILL -> "通过本词"
                }

                val dockCorner = 24.dp
                val dockBorderColor = palette.border.copy(alpha = if (palette.isDark) 0.75f else 0.85f)
                Surface(
                    shape = RoundedCornerShape(topStart = dockCorner, topEnd = dockCorner),
                    color = palette.surface,
                    shadowElevation = if (palette.isDark) 0.dp else 6.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .drawWithContent {
                            drawContent()
                            val strokePx = 0.75.dp.toPx()
                            val half = strokePx / 2f
                            val r = dockCorner.toPx().coerceAtMost(size.height).coerceAtMost(size.width / 2f)
                            val topArc = Path().apply {
                                moveTo(half, r)
                                arcTo(
                                    rect = Rect(left = half, top = half, right = 2f * r - half, bottom = 2f * r - half),
                                    startAngleDegrees = 180f,
                                    sweepAngleDegrees = 90f,
                                    forceMoveTo = false,
                                )
                                lineTo(size.width - r, half)
                                arcTo(
                                    rect = Rect(left = size.width - 2f * r + half, top = half, right = size.width - half, bottom = 2f * r - half),
                                    startAngleDegrees = 270f,
                                    sweepAngleDegrees = 90f,
                                    forceMoveTo = false,
                                )
                            }
                            drawPath(
                                path = topArc,
                                color = dockBorderColor,
                                style = Stroke(width = strokePx),
                            )
                        },
                ) {
                    AnimatedContent(
                        targetState = revealed,
                        transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(90)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 72.dp)
                            .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 10.dp),
                        label = "review_bottom_bar",
                    ) { isRevealed ->
                            if (!isRevealed) {
                                Button(
                                    enabled = deckPhase == DeckPhase.IDLE,
                                    onClick = {
                                        if (studyMode == StudyMode.SPELL) {
                                            val ans = spellInput.trim()
                                            typedSpelling = ans
                                            revealed = true
                                            if (ans.isNotEmpty()) {
                                                speechEngine.playChime(
                                                    if (ans.equals(currentCard.word.trim(), ignoreCase = true)) "good" else "again"
                                                )
                                            } else {
                                                speechEngine.playChime("flip")
                                            }
                                        } else {
                                            revealed = true
                                            speechEngine.playChime("flip")
                                            if (studyMode == StudyMode.ZH_TO_EN) {
                                                speechEngine.speakPronunciation(
                                                    word = currentCard.word,
                                                    pron = currentCard.effectivePronunciations().firstOrNull(),
                                                    owner = AudioOwner.REVIEW,
                                                )
                                            }
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = palette.review,
                                        contentColor = palette.onReview,
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                                ) {
                                    Text(
                                        text = when {
                                            studyMode == StudyMode.SPELL && spellInput.isNotBlank() -> "提交拼写"
                                            studyMode == StudyMode.SPELL -> "跳过看答案"
                                            studyMode == StudyMode.ZH_TO_EN -> "核对英文与发音"
                                            else -> "核对释义与例句"
                                        },
                                        color = palette.onReview,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    FilledTonalButton(
                                        enabled = deckPhase == DeckPhase.IDLE,
                                        onClick = { handleRating(ReviewRating.FORGOT) },
                                        colors = ButtonDefaults.filledTonalButtonColors(
                                            containerColor = palette.dangerSoft,
                                            contentColor = palette.danger,
                                        ),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 52.dp),
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text("不记得", fontWeight = FontWeight.Bold, maxLines = 1)
                                            Text(forgotSub, style = MaterialTheme.typography.labelSmall, color = palette.danger.copy(alpha = 0.8f), maxLines = 1)
                                        }
                                    }

                                    FilledTonalButton(
                                        enabled = deckPhase == DeckPhase.IDLE,
                                        onClick = { handleRating(ReviewRating.FUZZY) },
                                        colors = ButtonDefaults.filledTonalButtonColors(
                                            containerColor = palette.warnSoft,
                                            contentColor = palette.warn,
                                        ),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 52.dp),
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text("有点模糊", fontWeight = FontWeight.Bold, maxLines = 1)
                                            Text(fuzzySub, style = MaterialTheme.typography.labelSmall, color = palette.warn.copy(alpha = 0.8f), maxLines = 1)
                                        }
                                    }

                                    Button(
                                        enabled = deckPhase == DeckPhase.IDLE,
                                        onClick = { handleRating(ReviewRating.KNOWN) },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = palette.ok,
                                            contentColor = palette.onOk,
                                        ),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.weight(1.3f).fillMaxHeight().heightIn(min = 52.dp),
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text("记得", color = palette.onOk, fontWeight = FontWeight.Bold, maxLines = 1)
                                            Text(knownSub, style = MaterialTheme.typography.labelSmall, color = palette.onOk.copy(alpha = 0.88f), maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
            }
        }

        CelebrationBurst(triggerKey = celebrateKey)
    }

    detailJumpCard?.let { relCard ->
        AlertDialog(
            onDismissRequest = { detailJumpCard = null },
            confirmButton = { TextButton(onClick = { detailJumpCard = null }) { Text("关闭") } },
            title = { Text(relCard.word, style = MaterialTheme.typography.headlineSmall) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PhoneticPillsRow(
                        card = relCard,
                        speechEngine = speechEngine,
                        speechLang = settings.speechLang,
                        centered = false,
                        audioOwner = AudioOwner.PREVIEW,
                    )
                    Text(relCard.meaning, style = MaterialTheme.typography.bodyMedium)
                }
            },
        )
    }
}
