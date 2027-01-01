package com.beizeng.wordapp.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.expandVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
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

private data class LearnUndoSnapshot(
    val previousQueue: List<LearnSessionItem>,
    val previousCard: WordCard?,
    val graduated: Boolean,
    val studySecondsDelta: Int,
)

@Composable
fun LearnScreen(
    state: MainUiState,
    speechEngine: SpeechEngine,
    onChangeStudyMode: (StudyMode) -> Unit,
    onToggleStar: (WordCard) -> Unit,
    onSaveNote: (WordCard, String) -> Unit,
    onEditCard: (WordCard) -> Unit,
    onCommitLearnGraduation: (WordCard, Int) -> Unit,
    onUndoLearnGraduation: (WordCard, Int) -> Unit,
    onGoDashboard: () -> Unit,
    onGoReview: () -> Unit,
    onGoBooks: () -> Unit,
    onShowToast: (String) -> Unit,
) {
    val palette = WordAppTheme.palette
    val settings = state.settings
    val studyMode = StudyMode.fromId(settings.studyMode)
    val learnOrder = LearnOrder.fromId(settings.learnOrder)
    val wordMap = remember(state.words) { state.words.associateBy { it.id } }

    var sessionSeed by remember { mutableIntStateOf(0) }
    var extraAllowance by remember { mutableIntStateOf(0) }
    var drillWordIds by remember { mutableStateOf<List<String>?>(null) }

    var queue by remember { mutableStateOf<List<LearnSessionItem>>(emptyList()) }
    var initialSessionCount by remember { mutableIntStateOf(0) }
    var completedCount by remember { mutableIntStateOf(0) }
    var cardStepCounter by remember { mutableIntStateOf(0) }
    var missedWordIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var sessionStartedAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var cardShownAt by remember { mutableLongStateOf(System.currentTimeMillis()) }

    var revealed by remember { mutableStateOf(false) }
    var pickedQuizWord by remember { mutableStateOf<WordCard?>(null) }
    var typedSpelling by remember { mutableStateOf("") }
    var undoStack by remember { mutableStateOf<List<LearnUndoSnapshot>>(emptyList()) }
    var celebrateKey by remember { mutableIntStateOf(0) }
    var detailJumpCard by remember { mutableStateOf<WordCard?>(null) }

    LaunchedEffect(state.activeBook?.id, sessionSeed, drillWordIds, state.ready) {
        if (!state.ready) return@LaunchedEffect
        val targetCards = if (drillWordIds != null) {
            drillWordIds!!.mapNotNull { wordMap[it] }
        } else {
            val unseen = SrsEngine.orderNewWords(
                state.activeBookWords.filter { it.wordStatus == WordStatus.NEW },
                learnOrder,
            )
            val quota = if (extraAllowance > 0) extraAllowance else state.remainingNewToday
            unseen.take(quota)
        }
        queue = targetCards.map { LearnSessionItem(it.id, 0) }
        initialSessionCount = targetCards.size
        completedCount = 0
        cardStepCounter = 0
        missedWordIds = emptySet()
        undoStack = emptyList()
        sessionStartedAt = System.currentTimeMillis()
        cardShownAt = System.currentTimeMillis()
        revealed = false
        pickedQuizWord = null
        typedSpelling = ""
    }

    val currentItem = queue.firstOrNull()
    val currentCard = currentItem?.let { wordMap[it.wordId] }

    val quizChoices = remember(currentCard?.id, studyMode, state.words.size) {
        if (currentCard != null && (studyMode == StudyMode.QUIZ || studyMode == StudyMode.LISTEN)) {
            SrsEngine.generateQuizChoices(currentCard, state.words, 4)
        } else emptyList()
    }

    LaunchedEffect(currentCard?.id, currentItem?.stage, cardStepCounter, studyMode) {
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

    fun handleLearnOutcome(outcome: LearnOutcome) {
        val card = currentCard ?: return
        val elapsedSec = (((System.currentTimeMillis() - cardShownAt) / 1000L).toInt()).coerceIn(1, 180)
        val res = SrsEngine.advanceLearnQueue(
            queue = queue,
            outcome = outcome,
            learnRepeats = settings.learnRepeats,
            multiplier = settings.intervalMultiplier,
        )

        if (outcome == LearnOutcome.AGAIN) {
            missedWordIds = missedWordIds + card.id
            speechEngine.playChime("again")
        } else {
            speechEngine.playChime("good")
        }

        val isDrill = drillWordIds != null
        val graduatedNow = res.graduated && !isDrill
        if (graduatedNow && res.graduationAction != null) {
            val updated = SrsEngine.applyLearnAction(
                card = card,
                action = res.graduationAction,
                todayKey = state.todayKey,
                masteryThresholdDays = settings.masteryThresholdDays,
            )
            onCommitLearnGraduation(updated, elapsedSec)
        }
        if (res.graduated) {
            completedCount++
        }

        undoStack = (undoStack + LearnUndoSnapshot(
            previousQueue = queue,
            previousCard = if (graduatedNow) card else null,
            graduated = graduatedNow,
            studySecondsDelta = elapsedSec,
        )).takeLast(12)

        revealed = false
        pickedQuizWord = null
        typedSpelling = ""
        cardStepCounter++
        queue = res.nextQueue
        if (res.nextQueue.isEmpty() && initialSessionCount > 0) {
            celebrateKey++
            speechEngine.playChime("celebrate")
        }
    }

    fun handleUndo() {
        val last = undoStack.lastOrNull() ?: return
        undoStack = undoStack.dropLast(1)
        if (last.graduated && last.previousCard != null) {
            onUndoLearnGraduation(last.previousCard, last.studySecondsDelta)
            completedCount = max(0, completedCount - 1)
        }
        cardStepCounter++
        queue = last.previousQueue
        revealed = false
        onShowToast("已撤销上一步")
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Minimalist single-row top header (replaces bulky AppBar + mode row!)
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
                        text = if (drillWordIds != null) "易错巩固" else "学习新词",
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

            // Ultra-thin 3dp progress hairline
            if (initialSessionCount > 0) {
                val frac = (completedCount.toFloat() / initialSessionCount).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { frac },
                    color = palette.learn,
                    trackColor = palette.border.copy(alpha = 0.5f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                )
            }

            // Scrollable Card Viewport
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (currentCard == null) {
                    val elapsedTotal = ((System.currentTimeMillis() - sessionStartedAt) / 1000L).toInt().coerceAtLeast(1)
                    val missedCards = missedWordIds.mapNotNull { wordMap[it] }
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
                                    drillWordIds = null
                                    extraAllowance = 10
                                    sessionSeed++
                                    Unit
                                },
                                "+20 新词" to {
                                    drillWordIds = null
                                    extraAllowance = 20
                                    sessionSeed++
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
                            missedWords = missedCards,
                            onDrillMissed = if (missedCards.isNotEmpty()) {
                                {
                                    drillWordIds = missedCards.map { it.id }
                                    sessionSeed++
                                }
                            } else null,
                            primaryActionLabel = if (state.dueAllCount > 0) "去复习 (${state.dueAllCount})" else "返回概览",
                            onPrimaryAction = if (state.dueAllCount > 0) onGoReview else onGoDashboard,
                            secondaryActionLabel = "回首页",
                            onSecondaryAction = onGoDashboard,
                            extraBatchActions = extras,
                        )
                    }
                } else {
                    val stage = currentItem?.stage ?: 0
                    val totalStages = max(1, settings.learnRepeats)

                    // Compact stage dots
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for (s in 0 until totalStages) {
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 3.dp)
                                    .size(if (s == stage) 8.dp else 6.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            s < stage -> palette.ok
                                            s == stage -> palette.learn
                                            else -> palette.border
                                        }
                                    )
                            )
                        }
                    }

                    // Smooth physics swipe card (keyed by cardStepCounter, NOT revealed, so flip never re-animates!)
                    SwipeableStudyCard(
                        cardKey = "${currentCard.id}-$cardStepCounter",
                        swipeEnabled = revealed,
                        leftLabel = "还没记住",
                        rightLabel = "记住了",
                        onSwipeLeft = { handleLearnOutcome(LearnOutcome.AGAIN) },
                        onSwipeRight = { handleLearnOutcome(LearnOutcome.REMEMBER) },
                    ) {
                        CardMetaBar(
                            card = currentCard,
                            statusLabel = "${state.activeBook?.name.orEmpty()} · 第 ${stage + 1}/$totalStages 轮",
                            statusColor = palette.learn,
                            statusSoft = palette.learnSoft,
                            onToggleStar = { onToggleStar(currentCard) },
                            onSaveNote = { onSaveNote(currentCard, it) },
                            onEditCard = { onEditCard(currentCard) },
                        )

                        Spacer(Modifier.height(16.dp))

                        val showWordFront = revealed || studyMode == StudyMode.EN_TO_ZH || studyMode == StudyMode.QUIZ
                        if (showWordFront) {
                            Text(
                                text = currentCard.word,
                                style = MaterialTheme.typography.displaySmall,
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
                        }

                        Spacer(Modifier.height(18.dp))

                        if (!revealed) {
                            when (studyMode) {
                                StudyMode.EN_TO_ZH -> {
                                    Button(
                                        onClick = {
                                            revealed = true
                                            speechEngine.playChime("flip")
                                        },
                                        shape = RoundedCornerShape(14.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = palette.learn),
                                        modifier = Modifier.fillMaxWidth().height(48.dp),
                                    ) {
                                        Text("查看释义与例句")
                                    }
                                }
                                StudyMode.ZH_TO_EN -> {
                                    Text(
                                        text = currentCard.meaning,
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = palette.text,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Button(
                                        onClick = {
                                            revealed = true
                                            speechEngine.playChime("flip")
                                            speechEngine.speakPronunciation(currentCard.word, currentCard.effectivePronunciations().firstOrNull())
                                        },
                                        shape = RoundedCornerShape(14.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = palette.learn),
                                        modifier = Modifier.fillMaxWidth().height(48.dp),
                                    ) {
                                        Text("显示英文与发音")
                                    }
                                }
                                StudyMode.QUIZ -> {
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
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                            FilledIconButton(
                                                onClick = {
                                                    speechEngine.speakPronunciation(currentCard.word, currentCard.effectivePronunciations().firstOrNull())
                                                },
                                                modifier = Modifier.size(60.dp),
                                                colors = IconButtonDefaults.filledIconButtonColors(containerColor = palette.learn),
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

                        AnimatedVisibility(
                            visible = revealed,
                            enter = fadeIn() + expandVertically(),
                            exit = ExitTransition.None,
                        ) {
                            Column {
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
                            }
                        }
                    }
                }
            }

            // Pinned sleek bottom rating controls
            if (currentCard != null && revealed) {
                val stage = currentItem?.stage ?: 0
                val totalStages = max(1, settings.learnRepeats)
                val nextGap = SrsEngine.calcLearnSessionGap(stage, settings.intervalMultiplier)
                val isFinalStage = (stage + 1) >= totalStages
                val rememberSub = if (isFinalStage) "明日复习" else "+$nextGap 词后再见"

                Surface(color = palette.surface, modifier = Modifier.fillMaxWidth()) {
                    Column {
                        HorizontalDivider(thickness = 0.5.dp, color = palette.border)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(
                                onClick = { handleLearnOutcome(LearnOutcome.AGAIN) },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = palette.dangerSoft,
                                    contentColor = palette.danger,
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f).height(52.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp),
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("还没记住", fontWeight = FontWeight.Bold)
                                    Text("马上再练", style = MaterialTheme.typography.labelSmall, color = palette.danger.copy(alpha = 0.8f))
                                }
                            }

                            Button(
                                onClick = { handleLearnOutcome(LearnOutcome.REMEMBER) },
                                colors = ButtonDefaults.buttonColors(containerColor = palette.learn),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1.45f).height(52.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp),
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("记住了", color = Color.White, fontWeight = FontWeight.Bold)
                                    Text(rememberSub, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.88f))
                                }
                            }

                            FilledTonalButton(
                                onClick = { handleLearnOutcome(LearnOutcome.KNOWN_ALREADY) },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = palette.okSoft,
                                    contentColor = palette.ok,
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(0.9f).height(52.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp),
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("早会了", fontWeight = FontWeight.Bold)
                                    Text("30天后", style = MaterialTheme.typography.labelSmall, color = palette.ok.copy(alpha = 0.8f))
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
