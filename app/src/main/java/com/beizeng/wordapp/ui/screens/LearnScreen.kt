package com.beizeng.wordapp.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
    var missedWordIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var sessionStartedAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var cardShownAt by remember { mutableLongStateOf(System.currentTimeMillis()) }

    var revealed by remember { mutableStateOf(false) }
    var pickedQuizWord by remember { mutableStateOf<WordCard?>(null) }
    var typedSpelling by remember { mutableStateOf("") }
    var undoStack by remember { mutableStateOf<List<LearnUndoSnapshot>>(emptyList()) }
    var zenMode by remember { mutableStateOf(false) }
    var celebrateKey by remember { mutableIntStateOf(0) }
    var detailJumpCard by remember { mutableStateOf<WordCard?>(null) }

    // Build learning session queue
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

    LaunchedEffect(currentCard?.id, currentItem?.stage, studyMode) {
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
        queue = last.previousQueue
        revealed = false
        onShowToast("已撤销上一步操作")
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = if (drillWordIds != null) "易错词专项巩固" else "学习新词",
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.learn,
                    )
                    Text(
                        text = "${state.activeBook?.name ?: "未选词书"} · 进度 $completedCount / $initialSessionCount",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (undoStack.isNotEmpty()) {
                        IconButton(onClick = { handleUndo() }) {
                            Icon(Icons.Rounded.Undo, contentDescription = "撤销", tint = palette.text)
                        }
                    }
                    IconButton(onClick = { zenMode = !zenMode }) {
                        Icon(
                            imageVector = if (zenMode) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                            contentDescription = "专注模式",
                            tint = if (zenMode) palette.learn else palette.muted,
                        )
                    }
                }
            }

            if (!zenMode) {
                StudyModePicker(
                    currentMode = studyMode,
                    accentColor = palette.learn,
                    accentSoft = palette.learnSoft,
                    onSelect = onChangeStudyMode,
                )
            }

            // Progress bar
            if (initialSessionCount > 0) {
                val frac = (completedCount.toFloat() / initialSessionCount).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { frac },
                    color = palette.learn,
                    trackColor = palette.surfaceSubtle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp)),
                )
            }

            if (currentCard == null) {
                val elapsedTotal = ((System.currentTimeMillis() - sessionStartedAt) / 1000L).toInt().coerceAtLeast(1)
                val missedCards = missedWordIds.mapNotNull { wordMap[it] }
                val hasMoreUnseen = state.unseenActiveCount > 0

                if (initialSessionCount == 0 && !hasMoreUnseen) {
                    SessionSummaryCard(
                        title = "当前词书已无未学新词",
                        subtitle = "你可以前往复习模块巩固记忆，或导入/切换一本新词书。",
                        accentColor = palette.learn,
                        elapsedSeconds = 0,
                        completedCount = 0,
                        missedWords = emptyList(),
                        primaryActionLabel = "前往词书管理",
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
                        title = if (completedCount > 0) "本组新词学习完成！" else "今日新词目标已达成！",
                        subtitle = "每个新词都已通过递增间隔巩固，将于明天进入 ×${settings.intervalMultiplier} 智能复习。",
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
                        primaryActionLabel = if (state.dueAllCount > 0) "去复习到期词 (${state.dueAllCount})" else "返回今日概览",
                        onPrimaryAction = if (state.dueAllCount > 0) onGoReview else onGoDashboard,
                        secondaryActionLabel = "回首页",
                        onSecondaryAction = onGoDashboard,
                        extraBatchActions = extras,
                    )
                }
            } else {
                val stage = currentItem?.stage ?: 0
                val totalStages = max(1, settings.learnRepeats)

                // Stage indicator dots
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "本词巩固进度 ",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted,
                    )
                    for (s in 0 until totalStages) {
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 3.dp)
                                .size(if (s == stage) 10.dp else 7.dp)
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
                    Text(
                        text = "  (${stage + 1}/$totalStages)",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.learn,
                        fontWeight = FontWeight.Bold,
                    )
                }

                SwipeableStudyCard(
                    cardKey = "${currentCard.id}-$stage-$revealed",
                    swipeEnabled = revealed,
                    leftLabel = "还没记住",
                    rightLabel = "记住了",
                    onSwipeLeft = { handleLearnOutcome(LearnOutcome.AGAIN) },
                    onSwipeRight = { handleLearnOutcome(LearnOutcome.REMEMBER) },
                ) {
                    CardMetaBar(
                        card = currentCard,
                        statusLabel = "新词学习 · 第 ${stage + 1}/$totalStages 轮",
                        statusColor = palette.learn,
                        statusSoft = palette.learnSoft,
                        onToggleStar = { onToggleStar(currentCard) },
                        onSaveNote = { onSaveNote(currentCard, it) },
                        onEditCard = { onEditCard(currentCard) },
                    )

                    Spacer(Modifier.height(14.dp))

                    // Headword & Prompt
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

                    Spacer(Modifier.height(16.dp))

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
                                    Text("点击查看释义与语境例句")
                                }
                            }
                            StudyMode.ZH_TO_EN -> {
                                Text(
                                    text = currentCard.meaning,
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = palette.text,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                                )
                                Spacer(Modifier.height(10.dp))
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
                                    Text("显示英文单词与读音")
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
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        FilledIconButton(
                                            onClick = {
                                                speechEngine.speakPronunciation(currentCard.word, currentCard.effectivePronunciations().firstOrNull())
                                            },
                                            modifier = Modifier.size(62.dp),
                                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = palette.learn),
                                        ) {
                                            Icon(Icons.Rounded.VolumeUp, contentDescription = "播放发音", tint = Color.White, modifier = Modifier.size(30.dp))
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                speechEngine.speakPronunciation(currentCard.word, currentCard.effectivePronunciations().firstOrNull(), slow = true)
                                            },
                                            shape = RoundedCornerShape(999.dp),
                                            modifier = Modifier.align(Alignment.CenterVertically),
                                        ) {
                                            Text("慢读")
                                        }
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
                    } else {
                        if (studyMode == StudyMode.QUIZ || studyMode == StudyMode.LISTEN) {
                            QuizResultBanner(pickedWord = pickedQuizWord, targetWord = currentCard)
                            Spacer(Modifier.height(12.dp))
                        } else if (studyMode == StudyMode.SPELL) {
                            SpellingResultBanner(targetWord = currentCard.word, typedWord = typedSpelling)
                            Spacer(Modifier.height(12.dp))
                        }

                        HorizontalDivider(color = palette.border)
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
            } // end scrollable content column

            // Pinned Bottom Learn Action Controls (always reachable by thumb!)
            if (currentCard != null && revealed) {
                val stage = currentItem?.stage ?: 0
                val totalStages = max(1, settings.learnRepeats)
                val nextGap = SrsEngine.calcLearnSessionGap(stage, settings.intervalMultiplier)
                val isFinalStage = (stage + 1) >= totalStages
                val rememberSub = if (isFinalStage) "完成学词 · 明日复习" else "+$nextGap 词后再巩固"

                Surface(
                    color = palette.surface,
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = { handleLearnOutcome(LearnOutcome.AGAIN) },
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.2.dp, palette.danger),
                                modifier = Modifier.weight(1f).height(54.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp),
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("还没记住", color = palette.danger, fontWeight = FontWeight.Bold)
                                    Text("马上再练", style = MaterialTheme.typography.labelSmall, color = palette.muted)
                                }
                            }

                            Button(
                                onClick = { handleLearnOutcome(LearnOutcome.REMEMBER) },
                                colors = ButtonDefaults.buttonColors(containerColor = palette.learn),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1.4f).height(54.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp),
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("记住了", color = Color.White, fontWeight = FontWeight.Bold)
                                    Text(rememberSub, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.85f))
                                }
                            }

                            OutlinedButton(
                                onClick = { handleLearnOutcome(LearnOutcome.KNOWN_ALREADY) },
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.2.dp, palette.ok),
                                modifier = Modifier.weight(0.95f).height(54.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp),
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("早会了", color = palette.ok, fontWeight = FontWeight.Bold)
                                    Text("30天后", style = MaterialTheme.typography.labelSmall, color = palette.muted)
                                }
                            }
                        }
                    }
                }
            }
        }

        CelebrationBurst(triggerKey = celebrateKey)
    }

    // Related word quick preview popup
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
                    )
                    Text(relCard.meaning, style = MaterialTheme.typography.bodyMedium)
                    relCard.effectiveExamples().firstOrNull()?.let { ex ->
                        Text(ex.en, style = MaterialTheme.typography.bodySmall, color = palette.muted)
                    }
                }
            },
        )
    }
}
