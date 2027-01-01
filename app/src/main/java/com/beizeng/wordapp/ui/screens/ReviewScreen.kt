package com.beizeng.wordapp.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.beizeng.wordapp.audio.SpeechEngine
import com.beizeng.wordapp.core.SrsEngine
import com.beizeng.wordapp.model.*
import com.beizeng.wordapp.ui.MainUiState
import com.beizeng.wordapp.ui.components.*
import com.beizeng.wordapp.ui.theme.WordAppTheme
import kotlin.math.max
import kotlin.math.min

enum class ReviewScope(val label: String) {
    ACTIVE_BOOK("当前词书"),
    ALL_BOOKS("全部到期"),
    HARD_WORDS("难词专攻"),
}

private data class ReviewUndoSnapshot(
    val previousQueue: List<String>,
    val previousCard: WordCard,
    val rating: ReviewRating,
    val studySecondsDelta: Int,
)

@Composable
fun ReviewScreen(
    state: MainUiState,
    initialHardOnly: Boolean,
    speechEngine: SpeechEngine,
    onChangeStudyMode: (StudyMode) -> Unit,
    onToggleStar: (WordCard) -> Unit,
    onSaveNote: (WordCard, String) -> Unit,
    onEditCard: (WordCard) -> Unit,
    onCommitReviewRating: (WordCard, ReviewRating, Int) -> Unit,
    onUndoReviewRating: (WordCard, ReviewRating, Int) -> Unit,
    onGoDashboard: () -> Unit,
    onGoLearn: () -> Unit,
    onShowToast: (String) -> Unit,
) {
    val palette = WordAppTheme.palette
    val settings = state.settings
    val studyMode = StudyMode.fromId(settings.studyMode)
    val reviewOrder = ReviewOrder.fromId(settings.reviewOrder)
    val wordMap = remember(state.words) { state.words.associateBy { it.id } }

    var scope by remember(initialHardOnly) {
        mutableStateOf(if (initialHardOnly) ReviewScope.HARD_WORDS else ReviewScope.ALL_BOOKS)
    }
    var scopeMenuExpanded by remember { mutableStateOf(false) }
    var sessionSeed by remember { mutableIntStateOf(0) }
    var extraAllowance by remember { mutableIntStateOf(0) }
    var drillWordIds by remember { mutableStateOf<List<String>?>(null) }

    var queue by remember { mutableStateOf<List<String>>(emptyList()) }
    var initialSessionCount by remember { mutableIntStateOf(0) }
    var reviewedInSession by remember { mutableIntStateOf(0) }
    var cardStepCounter by remember { mutableIntStateOf(0) }
    var missedWordIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var sessionStartedAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var cardShownAt by remember { mutableLongStateOf(System.currentTimeMillis()) }

    var revealed by remember { mutableStateOf(false) }
    var promotedFromSwipe by remember { mutableStateOf(false) }
    var pickedQuizWord by remember { mutableStateOf<WordCard?>(null) }
    var typedSpelling by remember { mutableStateOf("") }
    var undoStack by remember { mutableStateOf<List<ReviewUndoSnapshot>>(emptyList()) }
    var celebrateKey by remember { mutableIntStateOf(0) }
    var detailJumpCard by remember { mutableStateOf<WordCard?>(null) }

    DisposableEffect(Unit) {
        onDispose { speechEngine.stopAll() }
    }

    val matchingCandidates = remember(scope, state.words, state.activeBook?.id, state.todayKey) {
        when (scope) {
            ReviewScope.ACTIVE_BOOK -> state.activeBookWords.filter { SrsEngine.isDueForReview(it, state.todayKey) }
            ReviewScope.ALL_BOOKS -> state.words.filter { SrsEngine.isDueForReview(it, state.todayKey) }
            ReviewScope.HARD_WORDS -> state.words.filter { SrsEngine.isHardWord(it) }
        }
    }

    LaunchedEffect(scope, state.activeBook?.id, sessionSeed, drillWordIds, state.ready) {
        if (!state.ready) return@LaunchedEffect
        speechEngine.stopAll()
        val list = if (drillWordIds != null) {
            drillWordIds!!.mapNotNull { wordMap[it] }
        } else {
            val ordered = SrsEngine.orderDueWords(matchingCandidates, reviewOrder)
            if (scope == ReviewScope.HARD_WORDS) {
                ordered
            } else {
                val cap = if (extraAllowance > 0) extraAllowance else max(0, settings.dailyReviewLimit - state.todayLog.reviewed)
                ordered.take(if (extraAllowance == Int.MAX_VALUE) ordered.size else cap)
            }
        }
        queue = list.map { it.id }
        initialSessionCount = list.size
        reviewedInSession = 0
        cardStepCounter = 0
        missedWordIds = emptySet()
        undoStack = emptyList()
        sessionStartedAt = System.currentTimeMillis()
        cardShownAt = System.currentTimeMillis()
        revealed = false
        pickedQuizWord = null
        typedSpelling = ""
    }

    val currentWordId = queue.firstOrNull()
    val currentCard = currentWordId?.let { wordMap[it] }
    val nextCard = if (queue.size > 1) wordMap[queue[1]] else null
    val prevCard = if (queue.size > 1) wordMap[queue.last()] else null

    val quizChoices = remember(currentCard?.id, studyMode, state.words.size) {
        if (currentCard != null && (studyMode == StudyMode.QUIZ || studyMode == StudyMode.LISTEN)) {
            SrsEngine.generateQuizChoices(currentCard, state.words, 4)
        } else emptyList()
    }

    LaunchedEffect(currentCard?.id, cardStepCounter, studyMode) {
        cardShownAt = System.currentTimeMillis()
        revealed = false
        pickedQuizWord = null
        typedSpelling = ""
        if (currentCard != null && (settings.autoSpeak || studyMode == StudyMode.LISTEN)) {
            speechEngine.speakPronunciation(currentCard.word, currentCard.effectivePronunciations().firstOrNull())
        }
    }

    LaunchedEffect(revealed, currentCard?.id) {
        if (revealed && currentCard != null) {
            currentCard.effectiveExamples().firstOrNull()?.en?.let { speechEngine.prewarmSentence(it) }
        }
    }

    /**
     * Pure non-destructive browsing swipe: rotates the queue forward (next) or backward (prev)
     * WITHOUT recording any review rating, interval update, or daily log increment.
     */
    fun browseCard(forward: Boolean) {
        if (queue.size <= 1) return
        speechEngine.stopAll()
        promotedFromSwipe = true
        revealed = false
        pickedQuizWord = null
        typedSpelling = ""
        cardStepCounter++
        queue = if (forward) {
            queue.drop(1) + queue.first()
        } else {
            listOf(queue.last()) + queue.dropLast(1)
        }
    }

    fun handleRating(rating: ReviewRating) {
        val card = currentCard ?: return
        // Immediately stop previous word/sentence playback so new card speaks cleanly & never gets skipped
        speechEngine.stopAll()
        promotedFromSwipe = false

        val elapsedSec = (((System.currentTimeMillis() - cardShownAt) / 1000L).toInt()).coerceIn(1, 180)
        val res = SrsEngine.applyReviewRating(
            card = card,
            rating = rating,
            todayKey = state.todayKey,
            multiplier = settings.intervalMultiplier,
            masteryThresholdDays = settings.masteryThresholdDays,
        )

        val chime = when (rating) {
            ReviewRating.KNOWN -> "good"
            ReviewRating.FUZZY -> "fuzzy"
            ReviewRating.FORGOT -> "again"
        }
        speechEngine.playChime(chime)

        if (rating != ReviewRating.KNOWN) {
            missedWordIds = missedWordIds + card.id
        }

        val rest = queue.drop(1)
        val nextQueue = if (res.shouldRequeueInSession) {
            val gap = if (rating == ReviewRating.FORGOT) 2 else 4
            val insertAt = min(gap, rest.size)
            buildList {
                addAll(rest.take(insertAt))
                add(card.id)
                addAll(rest.drop(insertAt))
            }
        } else {
            reviewedInSession++
            rest
        }

        onCommitReviewRating(res.updatedCard, rating, elapsedSec)
        undoStack = (undoStack + ReviewUndoSnapshot(queue, card, rating, elapsedSec)).takeLast(12)
        revealed = false
        pickedQuizWord = null
        typedSpelling = ""
        cardStepCounter++
        queue = nextQueue

        if (nextQueue.isEmpty() && initialSessionCount > 0) {
            celebrateKey++
            speechEngine.playChime("celebrate")
        }
    }

    fun handleUndo() {
        val last = undoStack.lastOrNull() ?: return
        speechEngine.stopAll()
        promotedFromSwipe = false
        undoStack = undoStack.dropLast(1)
        onUndoReviewRating(last.previousCard, last.rating, last.studySecondsDelta)
        if (last.rating == ReviewRating.KNOWN) {
            reviewedInSession = max(0, reviewedInSession - 1)
        }
        revealed = false
        pickedQuizWord = null
        typedSpelling = ""
        cardStepCounter++
        queue = last.previousQueue
        onShowToast("已撤销上次评定")
    }

    val scopeCounts = mapOf(
        ReviewScope.ACTIVE_BOOK to state.dueActiveCount,
        ReviewScope.ALL_BOOKS to state.dueAllCount,
        ReviewScope.HARD_WORDS to state.hardWordsCount,
    )

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Minimalist single-row top bar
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
                            text = if (drillWordIds != null) "易忘复盘" else scope.label,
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
                            val sel = scope == sc && drillWordIds == null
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
                                    drillWordIds = null
                                    extraAllowance = 0
                                    scope = sc
                                    sessionSeed++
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

            if (currentCard == null) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    val elapsedTotal = ((System.currentTimeMillis() - sessionStartedAt) / 1000L).toInt().coerceAtLeast(1)
                    val missedCards = missedWordIds.mapNotNull { wordMap[it] }
                    val remainingOutsideCap = matchingCandidates.size

                    val extras: List<Pair<String, () -> Unit>> = if (remainingOutsideCap > 0 && scope != ReviewScope.HARD_WORDS) {
                        listOf(
                            "继续 +20 词" to {
                                drillWordIds = null
                                extraAllowance = 20
                                sessionSeed++
                                Unit
                            },
                            "清空全部 ($remainingOutsideCap)" to {
                                drillWordIds = null
                                extraAllowance = Int.MAX_VALUE
                                sessionSeed++
                                Unit
                            },
                        )
                    } else emptyList()

                    val nextUpcoming = remember(state.words, state.todayKey) {
                        SrsEngine.computeReviewForecast(state.words, state.todayKey, 7)
                            .drop(1)
                            .firstOrNull { it.count > 0 }
                    }

                    SessionSummaryCard(
                        title = if (reviewedInSession > 0) "本轮复习已完成" else if (remainingOutsideCap > 0) "今日复习上限已达成" else "当前暂无到期词",
                        subtitle = when {
                            remainingOutsideCap > 0 -> "已达每日上限（${settings.dailyReviewLimit} 次），还有 $remainingOutsideCap 词可继续清空。"
                            nextUpcoming != null -> "下次到期：${nextUpcoming.label}（${nextUpcoming.date}）预计 ${nextUpcoming.count} 词。"
                            else -> "去学习新词吧，明天会自动进入 ×${settings.intervalMultiplier} 倍增复习。"
                        },
                        accentColor = palette.review,
                        elapsedSeconds = elapsedTotal,
                        completedCount = reviewedInSession,
                        missedWords = missedCards,
                        onDrillMissed = if (missedCards.isNotEmpty()) {
                            {
                                drillWordIds = missedCards.map { it.id }
                                sessionSeed++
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
                // FIXED FULL-HEIGHT CARD DECK — exact same frame before & after reveal!
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    SwipeableStudyCard(
                        cardKey = "${currentCard.id}-$cardStepCounter",
                        swipeEnabled = queue.size > 1,
                        hasNextCard = nextCard != null,
                        promotedFromSwipe = promotedFromSwipe,
                        accentColor = palette.review,
                        leftLabel = "下一词",
                        rightLabel = "上一词",
                        onSwipeLeft = { browseCard(forward = true) },
                        onSwipeRight = { browseCard(forward = false) },
                        nextCardContent = nextCard?.let { nc ->
                            {
                                NextCardFrontPreview(
                                    card = nc,
                                    statusLabel = formatCardStatusLabel(nc),
                                    statusColor = palette.review,
                                    studyMode = studyMode,
                                    speechLang = settings.speechLang,
                                )
                            }
                        },
                        prevCardContent = prevCard?.let { pc ->
                            {
                                NextCardFrontPreview(
                                    card = pc,
                                    statusLabel = formatCardStatusLabel(pc),
                                    statusColor = palette.review,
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
                                                speechEngine.speakPronunciation(currentCard.word, currentCard.effectivePronunciations().firstOrNull())
                                            }
                                        }
                                    } else Modifier
                                )
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                        ) {
                            CardMetaBar(
                                card = currentCard,
                                statusLabel = formatCardStatusLabel(currentCard),
                                statusColor = palette.review,
                                statusSoft = palette.reviewSoft,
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
                                                            speechEngine.speakPronunciation(currentCard.word, currentCard.effectivePronunciations().firstOrNull())
                                                        },
                                                        modifier = Modifier.size(62.dp),
                                                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = palette.review),
                                                    ) {
                                                        Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "播放发音", tint = Color.White, modifier = Modifier.size(28.dp))
                                                    }
                                                    FilledTonalButton(
                                                        onClick = {
                                                            speechEngine.speakPronunciation(currentCard.word, currentCard.effectivePronunciations().firstOrNull(), slow = true)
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
                                    }
                                } else {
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
                                            allWords = state.words,
                                            onSelectRelatedWord = { detailJumpCard = it },
                                        )
                                        Spacer(Modifier.height(8.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                // FIXED-HEIGHT PINNED BOTTOM BAR (never resizes card!)
                val keepDays = max(1, currentCard.intervalDays)
                val nextKnownDays = SrsEngine.calcNextInterval(currentCard.intervalDays, settings.intervalMultiplier)
                val knownSub = if (nextKnownDays >= settings.masteryThresholdDays) {
                    "${nextKnownDays}天 · 掌握"
                } else {
                    "×${settings.intervalMultiplier} → ${nextKnownDays}天后"
                }

                Surface(color = palette.surface, modifier = Modifier.fillMaxWidth()) {
                    Column {
                        HorizontalDivider(thickness = 0.5.dp, color = palette.border)
                        AnimatedContent(
                            targetState = revealed,
                            transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(90)) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(72.dp)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            label = "review_bottom_bar",
                        ) { isRevealed ->
                            if (!isRevealed) {
                                Button(
                                    onClick = {
                                        revealed = true
                                        speechEngine.playChime("flip")
                                        if (studyMode == StudyMode.ZH_TO_EN) {
                                            speechEngine.speakPronunciation(currentCard.word, currentCard.effectivePronunciations().firstOrNull())
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = palette.review),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    Text(
                                        text = if (studyMode == StudyMode.ZH_TO_EN) "核对英文与发音" else "核对释义与例句",
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxSize(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    FilledTonalButton(
                                        onClick = { handleRating(ReviewRating.FORGOT) },
                                        colors = ButtonDefaults.filledTonalButtonColors(
                                            containerColor = palette.dangerSoft,
                                            contentColor = palette.danger,
                                        ),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                        contentPadding = PaddingValues(horizontal = 4.dp),
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text("不记得", fontWeight = FontWeight.Bold)
                                            Text("1天 · 重练", style = MaterialTheme.typography.labelSmall, color = palette.danger.copy(alpha = 0.8f))
                                        }
                                    }

                                    FilledTonalButton(
                                        onClick = { handleRating(ReviewRating.FUZZY) },
                                        colors = ButtonDefaults.filledTonalButtonColors(
                                            containerColor = palette.warnSoft,
                                            contentColor = palette.warn,
                                        ),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                        contentPadding = PaddingValues(horizontal = 4.dp),
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text("有点模糊", fontWeight = FontWeight.Bold)
                                            Text("维持 ${keepDays} 天", style = MaterialTheme.typography.labelSmall, color = palette.warn.copy(alpha = 0.8f))
                                        }
                                    }

                                    Button(
                                        onClick = { handleRating(ReviewRating.KNOWN) },
                                        colors = ButtonDefaults.buttonColors(containerColor = palette.ok),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.weight(1.3f).fillMaxHeight(),
                                        contentPadding = PaddingValues(horizontal = 6.dp),
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text("记得", color = Color.White, fontWeight = FontWeight.Bold)
                                            Text(knownSub, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.9f))
                                        }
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
                    PhoneticPillsRow(card = relCard, speechEngine = speechEngine, speechLang = settings.speechLang, centered = false)
                    Text(relCard.meaning, style = MaterialTheme.typography.bodyMedium)
                }
            },
        )
    }
}
