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

private data class LearnUndoSnapshot(
    val snapshotId: Int,
    val previousQueue: List<LearnSessionItem>,
    val previousMissedWordIds: Set<String>,
    val previousCard: WordCard?,
    val graduated: Boolean,
    val originalDateKey: String,
    val studySecondsDelta: Int,
)

@Composable
fun LearnScreen(
    state: MainUiState,
    speechEngine: SpeechEngine,
    onObserveDeckCards: (List<String>) -> Flow<Map<String, WordCard>>,
    onLoadWordsByIds: suspend (List<String>) -> List<WordCard>,
    onLoadNewWords: suspend (bookId: String, order: LearnOrder, limit: Int) -> List<WordCard>,
    onLoadQuizChoices: suspend (WordCard) -> List<WordCard>,
    onLookupRelatedWord: suspend (String) -> WordCard?,
    onLoadPersistedSession: suspend () -> PersistedStudySession?,
    onSavePersistedSession: (PersistedStudySession) -> Unit,
    onClearPersistedSession: () -> Unit,
    onChangeStudyMode: (StudyMode) -> Unit,
    onToggleStar: (WordCard) -> Unit,
    onSaveNote: (WordCard, String) -> Unit,
    onEditCard: (WordCard) -> Unit,
    onCommitLearnGraduation: (
        wordId: String,
        action: String,
        dateKey: String,
        masteryThresholdDays: Int,
        studySecondsDelta: Int,
        onCommitted: (WordCard?) -> Unit,
    ) -> Unit,
    onUndoLearnGraduation: (previousCard: WordCard, originalDateKey: String, studySecondsDelta: Int) -> Unit,
    onGoDashboard: () -> Unit,
    onGoReview: () -> Unit,
    onGoBooks: () -> Unit,
    onShowToast: (String) -> Unit,
) {
    val palette = WordAppTheme.palette
    val settings = state.settings
    val studyMode = StudyMode.fromId(settings.studyMode)
    val learnOrder = LearnOrder.fromId(settings.learnOrder)

    var reloadTrigger by remember { mutableIntStateOf(0) }
    var extraAllowance by remember { mutableIntStateOf(0) }
    var isDrillMode by remember { mutableStateOf(false) }
    var pendingDrillIds by remember { mutableStateOf<List<String>?>(null) }
    var lastLoadedDateKey by remember { mutableStateOf(state.todayKey) }
    var isLoadingSession by remember { mutableStateOf(true) }

    var queue by remember { mutableStateOf<List<LearnSessionItem>>(emptyList()) }
    var initialSessionCount by remember { mutableIntStateOf(0) }
    var completedCount by remember { mutableIntStateOf(0) }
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
    var undoStack by remember { mutableStateOf<List<LearnUndoSnapshot>>(emptyList()) }
    var celebrateKey by remember { mutableIntStateOf(0) }
    var detailJumpCard by remember { mutableStateOf<WordCard?>(null) }

    DisposableEffect(Unit) {
        onDispose { speechEngine.stopForegroundIfActive() }
    }

    fun persistCurrentSession(
        nextQueue: List<LearnSessionItem>,
        nextCompleted: Int,
        nextMissed: Set<String>,
        initCount: Int = initialSessionCount,
    ) {
        val activeBookId = state.activeBook?.id ?: return
        if (nextQueue.isEmpty()) {
            onClearPersistedSession()
            return
        }
        onSavePersistedSession(
            PersistedStudySession(
                sessionKey = "learn",
                bookId = activeBookId,
                scope = if (isDrillMode) "drill" else "default",
                dateKey = state.todayKey,
                initialCount = initCount,
                completedCount = nextCompleted,
                items = nextQueue.map { PersistedSessionItem(wordId = it.wordId, stage = it.stage) },
                missedWordIds = nextMissed,
                startedAt = sessionStartedAt,
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    // Automatically reload if midnight passes while Learn screen is on empty/completed summary
    LaunchedEffect(state.todayKey, state.ready) {
        if (state.ready && state.todayKey != lastLoadedDateKey && queue.isEmpty() && !isLoadingSession) {
            isDrillMode = false
            pendingDrillIds = null
            extraAllowance = 0
            reloadTrigger++
        }
    }

    // Restore persisted Room session on entry / tab switch / process restart, or initialize fresh batch!
    LaunchedEffect(state.activeBook?.id, reloadTrigger, state.ready) {
        if (!state.ready) return@LaunchedEffect
        val activeBookId = state.activeBook?.id
        if (activeBookId == null) {
            queue = emptyList()
            isDrillMode = false
            pendingDrillIds = null
            extraAllowance = 0
            lastLoadedDateKey = state.todayKey
            isLoadingSession = false
            return@LaunchedEffect
        }
        isLoadingSession = true
        speechEngine.stopForegroundIfActive()

        val drillToStart = pendingDrillIds
        pendingDrillIds = null
        val allowance = extraAllowance
        extraAllowance = 0

        val restored = if (reloadTrigger == 0 && allowance == 0 && drillToStart == null) {
            onLoadPersistedSession()?.takeIf {
                it.bookId == activeBookId && it.dateKey == state.todayKey && it.items.isNotEmpty()
            }
        } else null

        if (restored != null) {
            // Verify restored IDs still exist in DB
            val existingIds = onLoadWordsByIds(restored.items.map { it.wordId }).map { it.id }.toSet()
            val validItems = restored.items
                .filter { it.wordId in existingIds }
                .map { LearnSessionItem(it.wordId, it.stage) }
            if (validItems.isNotEmpty()) {
                queue = validItems
                initialSessionCount = max(restored.initialCount, validItems.size + restored.completedCount)
                completedCount = restored.completedCount
                missedWordIds = restored.missedWordIds
                missedCardsForSummary = emptyList()
                sessionStartedAt = restored.startedAt
                isDrillMode = restored.scope == "drill"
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
                onClearPersistedSession()
            }
        }

        val targetCards = if (drillToStart != null) {
            isDrillMode = true
            onLoadWordsByIds(drillToStart)
        } else {
            isDrillMode = false
            val quota = if (allowance > 0) allowance else state.remainingNewToday
            onLoadNewWords(activeBookId, learnOrder, quota)
        }
        val newQueue = targetCards.map { LearnSessionItem(it.id, 0) }
        queue = newQueue
        initialSessionCount = targetCards.size
        completedCount = 0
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

    // 3-Card Deck Prefetch ONLY (current + next + prev) — ZERO 30k-word RAM overhead (P0-03)!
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

    // Load missed word cards only when session completes; clear if undo empties missedWordIds
    LaunchedEffect(queue.isEmpty(), missedWordIds) {
        missedCardsForSummary = if (queue.isEmpty() && missedWordIds.isNotEmpty()) {
            onLoadWordsByIds(missedWordIds.toList())
        } else {
            emptyList()
        }
    }

    // Load quiz distractors on-demand via SQLite O(1) sampling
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
                owner = AudioOwner.STUDY,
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
        persistCurrentSession(nextQueue, completedCount, missedWordIds)
    }

    fun handleLearnOutcome(outcome: LearnOutcome) {
        if (deckPhase != DeckPhase.IDLE || lastGradedStep == cardStepCounter) return
        val card = currentCard ?: return
        lastGradedStep = cardStepCounter

        speechEngine.stopForegroundIfActive()
        promotedFromSwipe = false

        val actionDateKey = state.todayKey
        val elapsedSec = (((System.currentTimeMillis() - cardShownAt) / 1000L).toInt()).coerceIn(1, 180)
        val res = SrsEngine.advanceLearnQueue(
            queue = queue,
            outcome = outcome,
            learnRepeats = settings.learnRepeats,
            multiplier = settings.intervalMultiplier,
        )

        val prevMissed = missedWordIds
        val nextMissed = if (outcome == LearnOutcome.AGAIN) {
            speechEngine.playChime("again")
            missedWordIds + card.id
        } else {
            speechEngine.playChime("good")
            missedWordIds
        }
        missedWordIds = nextMissed

        val graduatedNow = res.graduated && !isDrillMode
        val snapId = ++snapshotSeq

        if (graduatedNow && res.graduationAction != null) {
            onCommitLearnGraduation(
                card.id,
                res.graduationAction,
                actionDateKey,
                settings.masteryThresholdDays,
                elapsedSec,
            ) { dbPrevCard ->
                if (dbPrevCard != null) {
                    undoStack = undoStack.map { snap ->
                        if (snap.snapshotId == snapId) snap.copy(previousCard = dbPrevCard) else snap
                    }
                }
            }
        }
        val nextCompleted = if (res.graduated) completedCount + 1 else completedCount
        completedCount = nextCompleted

        undoStack = (undoStack + LearnUndoSnapshot(
            snapshotId = snapId,
            previousQueue = queue,
            previousMissedWordIds = prevMissed,
            previousCard = if (graduatedNow) card else null,
            graduated = graduatedNow,
            originalDateKey = actionDateKey,
            studySecondsDelta = elapsedSec,
        )).takeLast(12)

        revealed = false
        pickedQuizWord = null
        typedSpelling = ""
        cardStepCounter++
        queue = res.nextQueue
        persistCurrentSession(res.nextQueue, nextCompleted, nextMissed)

        if (res.nextQueue.isEmpty() && initialSessionCount > 0) {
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
        var nextCompleted = completedCount
        if (last.graduated && last.previousCard != null) {
            onUndoLearnGraduation(last.previousCard, last.originalDateKey, last.studySecondsDelta)
            nextCompleted = max(0, completedCount - 1)
        } else if (last.previousQueue.size > queue.size) {
            nextCompleted = max(0, completedCount - 1)
        }
        completedCount = nextCompleted
        missedWordIds = last.previousMissedWordIds
        revealed = false
        pickedQuizWord = null
        typedSpelling = ""
        cardStepCounter++
        queue = last.previousQueue
        persistCurrentSession(last.previousQueue, nextCompleted, last.previousMissedWordIds)
        onShowToast("已撤销上一步")
    }

    Box(modifier = Modifier.fillMaxSize().imePadding()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Compact single-row top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (isDrillMode) "易错巩固" else "学习新词",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.text,
                    )
                    if (initialSessionCount > 0) {
                        Text(
                            text = "$completedCount/$initialSessionCount",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.learn,
                            fontWeight = FontWeight.SemiBold,
                        )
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
                        accentColor = palette.learn,
                        accentSoft = palette.learnSoft,
                        onSelect = onChangeStudyMode,
                    )
                }
            }

            if (initialSessionCount > 0) {
                val frac = (completedCount.toFloat() / initialSessionCount).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { frac },
                    color = palette.learn,
                    trackColor = palette.border.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                )
            }

            if (isLoadingSession || (queue.isNotEmpty() && currentCard == null)) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = palette.learn, strokeWidth = 2.5.dp)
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
                    val hasMoreUnseen = state.unseenActiveCount > 0

                    if (initialSessionCount == 0 && !hasMoreUnseen) {
                        SessionSummaryCard(
                            title = "当前词书新词已学完",
                            subtitle = "去复习巩固记忆，或切换到其他词书继续。",
                            accentColor = palette.learn,
                            elapsedSeconds = 0,
                            completedCount = 0,
                            missedWords = emptyList(),
                            primaryActionLabel = "前往词书",
                            onPrimaryAction = onGoBooks,
                            secondaryActionLabel = "去复习",
                            onSecondaryAction = onGoReview,
                        )
                    } else {
                        val extras: List<Pair<String, () -> Unit>> = if (hasMoreUnseen) {
                            listOf(
                                "+10 新词" to {
                                    pendingDrillIds = null
                                    extraAllowance = 10
                                    reloadTrigger++
                                    Unit
                                },
                                "+20 新词" to {
                                    pendingDrillIds = null
                                    extraAllowance = 20
                                    reloadTrigger++
                                    Unit
                                },
                            )
                        } else emptyList()

                        SessionSummaryCard(
                            title = if (completedCount > 0) "本组新词学习完成" else "今日新词目标已达成",
                            subtitle = "新词已通过递增巩固，明日自动进入 ×${settings.intervalMultiplier} 智能复习。",
                            accentColor = palette.learn,
                            elapsedSeconds = elapsedTotal,
                            completedCount = completedCount,
                            missedWords = missedCardsForSummary,
                            onDrillMissed = if (missedCardsForSummary.isNotEmpty()) {
                                {
                                    extraAllowance = 0
                                    pendingDrillIds = missedCardsForSummary.map { it.id }
                                    reloadTrigger++
                                }
                            } else null,
                            primaryActionLabel = if (state.dueAllCount > 0) "去复习 (${state.dueAllCount})" else "返回概览",
                            onPrimaryAction = if (state.dueAllCount > 0) onGoReview else onGoDashboard,
                            secondaryActionLabel = "回首页",
                            onSecondaryAction = onGoDashboard,
                            extraBatchActions = extras,
                        )
                    }
                }
            } else {
                val stage = currentItem?.stage ?: 0
                val totalStages = max(1, settings.learnRepeats)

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
                        accentColor = palette.learn,
                        onAccentColor = palette.onLearn,
                        leftLabel = "下一词",
                        rightLabel = "上一词",
                        onPhaseChange = { deckPhase = it },
                        onSwipeLeft = { browseCard(forward = true) },
                        onSwipeRight = { browseCard(forward = false) },
                        nextCardContent = nextCard?.let { nc ->
                            val nStage = nextItem?.stage ?: 0
                            {
                                NextCardFrontPreview(
                                    card = nc,
                                    statusLabel = "第 ${nStage + 1}/$totalStages 轮 · ${state.activeBook?.name.orEmpty()}",
                                    statusColor = palette.learn,
                                    onStatusColor = palette.onLearn,
                                    studyMode = studyMode,
                                    speechLang = settings.speechLang,
                                )
                            }
                        },
                        prevCardContent = prevCard?.let { pc ->
                            val pStage = prevItem?.stage ?: 0
                            {
                                NextCardFrontPreview(
                                    card = pc,
                                    statusLabel = "第 ${pStage + 1}/$totalStages 轮 · ${state.activeBook?.name.orEmpty()}",
                                    statusColor = palette.learn,
                                    onStatusColor = palette.onLearn,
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
                                                    owner = AudioOwner.STUDY,
                                                )
                                            }
                                        }
                                    } else Modifier
                                )
                                .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 0.dp),
                        ) {
                            CardMetaBar(
                                card = currentCard,
                                statusLabel = "第 ${stage + 1}/$totalStages 轮 · ${state.activeBook?.name.orEmpty()}",
                                statusColor = palette.learn,
                                statusSoft = palette.learnSoft,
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
                                label = "learn_card_face",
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
                                                        audioOwner = AudioOwner.STUDY,
                                                    )
                                                    Spacer(Modifier.height(36.dp))
                                                    Text(
                                                        text = "点卡片看释义 · 左右滑翻看词卡（不计评定）",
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
                                                        audioOwner = AudioOwner.STUDY,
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
                                                                    owner = AudioOwner.STUDY,
                                                                )
                                                            },
                                                            modifier = Modifier.size(62.dp),
                                                            colors = IconButtonDefaults.filledIconButtonColors(
                                                                containerColor = palette.learn,
                                                                contentColor = palette.onLearn,
                                                            ),
                                                        ) {
                                                            Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "播放发音", tint = palette.onLearn, modifier = Modifier.size(28.dp))
                                                        }
                                                        FilledTonalButton(
                                                            onClick = {
                                                                speechEngine.speakPronunciation(
                                                                    word = currentCard.word,
                                                                    pron = currentCard.effectivePronunciations().firstOrNull(),
                                                                    slow = true,
                                                                    owner = AudioOwner.STUDY,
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
                                                        audioOwner = AudioOwner.STUDY,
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
                                                audioOwner = AudioOwner.STUDY,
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
                                                audioOwner = AudioOwner.STUDY,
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

                val remainingOther = (queue.size - 1).coerceAtLeast(0)
                val effectiveGap = minOf(SrsEngine.calcLearnSessionGap(stage, settings.intervalMultiplier), remainingOther)
                val isFinalStage = (stage + 1) >= totalStages
                val rememberSub = when {
                    isFinalStage -> if (isDrillMode) "通过本词" else "明日复习"
                    effectiveGap <= 0 -> "本轮再练"
                    else -> "+${effectiveGap}词后再见"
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
                        label = "learn_bottom_bar",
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
                                                    owner = AudioOwner.STUDY,
                                                )
                                            }
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = palette.learn,
                                        contentColor = palette.onLearn,
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                                ) {
                                    Text(
                                        text = when {
                                            studyMode == StudyMode.SPELL && spellInput.isNotBlank() -> "提交拼写"
                                            studyMode == StudyMode.SPELL -> "跳过看答案"
                                            studyMode == StudyMode.ZH_TO_EN -> "显示英文与发音"
                                            else -> "查看释义与例句"
                                        },
                                        color = palette.onLearn,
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
                                        onClick = { handleLearnOutcome(LearnOutcome.AGAIN) },
                                        colors = ButtonDefaults.filledTonalButtonColors(
                                            containerColor = palette.dangerSoft,
                                            contentColor = palette.danger,
                                        ),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 52.dp),
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text("还没记住", fontWeight = FontWeight.Bold, maxLines = 1)
                                            Text("马上再练", style = MaterialTheme.typography.labelSmall, color = palette.danger.copy(alpha = 0.8f), maxLines = 1)
                                        }
                                    }

                                    Button(
                                        enabled = deckPhase == DeckPhase.IDLE,
                                        onClick = { handleLearnOutcome(LearnOutcome.REMEMBER) },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = palette.learn,
                                            contentColor = palette.onLearn,
                                        ),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.weight(1.45f).fillMaxHeight().heightIn(min = 52.dp),
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text("记住了", color = palette.onLearn, fontWeight = FontWeight.Bold, maxLines = 1)
                                            Text(rememberSub, style = MaterialTheme.typography.labelSmall, color = palette.onLearn.copy(alpha = 0.85f), maxLines = 1)
                                        }
                                    }

                                    FilledTonalButton(
                                        enabled = deckPhase == DeckPhase.IDLE,
                                        onClick = { handleLearnOutcome(LearnOutcome.KNOWN_ALREADY) },
                                        colors = ButtonDefaults.filledTonalButtonColors(
                                            containerColor = palette.okSoft,
                                            contentColor = palette.ok,
                                        ),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.weight(0.9f).fillMaxHeight().heightIn(min = 52.dp),
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text("早会了", fontWeight = FontWeight.Bold, maxLines = 1)
                                            Text(
                                                if (isDrillMode) "跳过" else "30天后",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.ok.copy(alpha = 0.8f),
                                                maxLines = 1,
                                            )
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
