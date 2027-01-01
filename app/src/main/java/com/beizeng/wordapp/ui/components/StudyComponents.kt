package com.beizeng.wordapp.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.beizeng.wordapp.audio.SpeechEngine
import com.beizeng.wordapp.core.DiffCharState
import com.beizeng.wordapp.core.SrsEngine
import com.beizeng.wordapp.model.StudyMode
import com.beizeng.wordapp.model.WordCard
import com.beizeng.wordapp.model.WordStatus
import com.beizeng.wordapp.ui.theme.WordAppTheme
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
fun StudyModePicker(
    currentMode: StudyMode,
    accentColor: Color,
    accentSoft: Color,
    onSelect: (StudyMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = WordAppTheme.palette
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(StudyMode.entries) { mode ->
            val selected = mode == currentMode
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (selected) accentSoft else palette.surface,
                border = BorderStroke(1.dp, if (selected) accentColor else palette.border),
                modifier = Modifier.clickable { onSelect(mode) },
            ) {
                Text(
                    text = mode.label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) accentColor else palette.muted,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        }
    }
}

@Composable
fun SwipeableStudyCard(
    cardKey: String,
    swipeEnabled: Boolean,
    leftLabel: String,
    rightLabel: String,
    onSwipeLeft: () -> Unit,
    onSwipeRight: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = WordAppTheme.palette
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val offsetX = remember(cardKey) { Animatable(0f) }

    val threshold = 190f
    val progress = (abs(offsetX.value) / threshold).coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(cardKey, swipeEnabled) {
                if (!swipeEnabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragEnd = {
                        val cur = offsetX.value
                        when {
                            cur > threshold -> {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                scope.launch { offsetX.snapTo(0f) }
                                onSwipeRight()
                            }
                            cur < -threshold -> {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                scope.launch { offsetX.snapTo(0f) }
                                onSwipeLeft()
                            }
                            else -> {
                                scope.launch {
                                    offsetX.animateTo(
                                        0f,
                                        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
                                    )
                                }
                            }
                        }
                    },
                    onDragCancel = {
                        scope.launch { offsetX.animateTo(0f) }
                    },
                    onHorizontalDrag = { _, dragAmount ->
                        scope.launch {
                            offsetX.snapTo((offsetX.value + dragAmount).coerceIn(-340f, 340f))
                        }
                    },
                )
            }
            .graphicsLayer {
                translationX = offsetX.value
                rotationZ = (offsetX.value / 42f).coerceIn(-7f, 7f)
            },
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = palette.surface,
            border = BorderStroke(1.dp, palette.border),
            shadowElevation = 2.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                content = content,
            )
        }

        if (swipeEnabled && abs(offsetX.value) > 28f) {
            val isRight = offsetX.value > 0f
            val stampColor = if (isRight) palette.ok else palette.danger
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = stampColor.copy(alpha = 0.14f),
                border = BorderStroke(2.dp, stampColor),
                modifier = Modifier
                    .align(if (isRight) Alignment.TopStart else Alignment.TopEnd)
                    .padding(16.dp)
                    .alpha(progress),
            ) {
                Text(
                    text = if (isRight) rightLabel else leftLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = stampColor,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
fun CardMetaBar(
    card: WordCard,
    statusLabel: String,
    statusColor: Color,
    statusSoft: Color,
    onToggleStar: () -> Unit,
    onSaveNote: (String) -> Unit,
    onEditCard: () -> Unit,
) {
    val palette = WordAppTheme.palette
    var editingNote by remember(card.id) { mutableStateOf(false) }
    var draftNote by remember(card.id, card.note) { mutableStateOf(card.note) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = statusSoft,
            ) {
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = statusColor,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onToggleStar, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = if (card.starred) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                        contentDescription = "标记难词",
                        tint = if (card.starred) palette.warn else palette.muted,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(onClick = { editingNote = !editingNote }, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Notes,
                        contentDescription = "记忆笔记",
                        tint = if (card.note.isNotBlank() || editingNote) palette.learn else palette.muted,
                        modifier = Modifier.size(19.dp),
                    )
                }
                IconButton(onClick = onEditCard, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = "编辑卡片",
                        tint = palette.muted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        AnimatedVisibility(visible = editingNote) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draftNote,
                    onValueChange = { draftNote = it },
                    placeholder = { Text("写下词根联想、易混词对比或个人助记...") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { editingNote = false }) { Text("取消") }
                    Spacer(Modifier.width(6.dp))
                    Button(
                        onClick = {
                            onSaveNote(draftNote)
                            editingNote = false
                        },
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("保存笔记")
                    }
                }
            }
        }
    }
}

@Composable
fun QuizPromptBlock(
    choices: List<WordCard>,
    isListenMode: Boolean,
    onPick: (WordCard) -> Unit,
) {
    val palette = WordAppTheme.palette
    val labels = listOf("A", "B", "C", "D")
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        choices.forEachIndexed { idx, opt ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.surfaceSubtle,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(opt) },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = palette.surface,
                        border = BorderStroke(1.dp, palette.border),
                    ) {
                        Text(
                            text = labels.getOrElse(idx) { "${idx + 1}" },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.muted,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        if (isListenMode) {
                            Text(
                                text = opt.word,
                                style = MaterialTheme.typography.titleMedium,
                                fontFamily = FontFamily.Serif,
                                color = palette.text,
                            )
                            Text(
                                text = opt.meaning,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.muted,
                                maxLines = 1,
                            )
                        } else {
                            Text(
                                text = opt.meaning,
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.text,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun QuizResultBanner(
    pickedWord: WordCard?,
    targetWord: WordCard,
) {
    val palette = WordAppTheme.palette
    val isCorrect = pickedWord?.id == targetWord.id
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isCorrect) palette.okSoft else palette.dangerSoft,
        border = BorderStroke(1.dp, (if (isCorrect) palette.ok else palette.danger).copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (isCorrect) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = if (isCorrect) palette.ok else palette.danger,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = if (isCorrect) "回答正确！" else "你选了「${pickedWord?.word ?: "跳过"}」，正确答案如下",
                style = MaterialTheme.typography.labelLarge,
                color = if (isCorrect) palette.ok else palette.danger,
            )
        }
    }
}

@Composable
fun SpellingPromptBlock(
    card: WordCard,
    speechEngine: SpeechEngine,
    speechLang: String,
    onSubmit: (String) -> Unit,
    onGiveUp: () -> Unit,
) {
    val palette = WordAppTheme.palette
    var typed by remember(card.id) { mutableStateOf("") }
    var hintLevel by remember(card.id) { mutableIntStateOf(0) }

    val maskHint = remember(card.word, hintLevel) {
        val w = card.word
        when (hintLevel) {
            0 -> ""
            1 -> "${w.firstOrNull() ?: ""} ${"_ ".repeat((w.length - 1).coerceAtLeast(0)).trim()} (${w.length}字母)"
            else -> {
                val show = (w.length / 2).coerceAtLeast(2).coerceAtMost(w.length)
                w.mapIndexed { idx, ch ->
                    if (idx < show || idx == w.lastIndex || ch == '-' || ch == ' ') ch else '_'
                }.joinToString(" ")
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = card.meaning,
            style = MaterialTheme.typography.titleLarge,
            color = palette.text,
            textAlign = TextAlign.Center,
        )
        val firstPron = card.effectivePronunciations().firstOrNull()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = { speechEngine.speakPronunciation(card.word, firstPron, slow = false) },
                shape = RoundedCornerShape(999.dp),
            ) {
                Icon(Icons.Rounded.VolumeUp, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("听发音")
            }
            OutlinedButton(
                onClick = { speechEngine.speakPronunciation(card.word, firstPron, slow = true) },
                shape = RoundedCornerShape(999.dp),
            ) {
                Text("慢读")
            }
            OutlinedButton(
                onClick = { hintLevel = (hintLevel + 1).coerceAtMost(2) },
                shape = RoundedCornerShape(999.dp),
            ) {
                Text(if (hintLevel == 0) "提示" else "更多提示")
            }
        }

        if (hintLevel > 0) {
            val ipa = firstPron?.displayIpa(speechLang).orEmpty()
            Text(
                text = listOf(maskHint, ipa).filter { it.isNotBlank() }.joinToString("  ·  "),
                style = MaterialTheme.typography.labelLarge,
                color = palette.learn,
            )
        }

        OutlinedTextField(
            value = typed,
            onValueChange = { typed = it },
            singleLine = true,
            placeholder = { Text("输入英文拼写...") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                if (typed.isNotBlank()) onSubmit(typed)
            }),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = onGiveUp,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text("直接看答案")
            }
            Button(
                onClick = { onSubmit(typed) },
                enabled = typed.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1.4f),
            ) {
                Text("提交拼写")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpellingResultBanner(
    targetWord: String,
    typedWord: String,
) {
    val palette = WordAppTheme.palette
    val exact = targetWord.trim().equals(typedWord.trim(), ignoreCase = true)
    val diff = remember(targetWord, typedWord) { SrsEngine.computeSpellingDiff(targetWord, typedWord) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (exact) palette.okSoft else palette.dangerSoft,
        border = BorderStroke(1.dp, (if (exact) palette.ok else palette.danger).copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = if (exact) "拼写完全正确！" else "你输入了：${typedWord.ifBlank { "(未输入)" }}",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = if (exact) palette.ok else palette.danger,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                diff.forEach { cell ->
                    val bg = when (cell.state) {
                        DiffCharState.OK -> palette.okSoft
                        DiffCharState.ERR -> palette.dangerSoft
                        DiffCharState.MISS -> palette.warnSoft
                    }
                    val fg = when (cell.state) {
                        DiffCharState.OK -> palette.ok
                        DiffCharState.ERR -> palette.danger
                        DiffCharState.MISS -> palette.warn
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = bg,
                        border = BorderStroke(1.dp, fg.copy(alpha = 0.4f)),
                    ) {
                        Text(
                            text = cell.char.toString(),
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = fg,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SessionSummaryCard(
    title: String,
    subtitle: String,
    accentColor: Color,
    elapsedSeconds: Int,
    completedCount: Int,
    missedWords: List<WordCard>,
    onDrillMissed: (() -> Unit)? = null,
    primaryActionLabel: String,
    onPrimaryAction: () -> Unit,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    extraBatchActions: List<Pair<String, () -> Unit>> = emptyList(),
) {
    val palette = WordAppTheme.palette
    val mins = elapsedSeconds / 60
    val secs = elapsedSeconds % 60
    val timeText = if (mins > 0) "${mins}分${secs}秒" else "${secs}秒"

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = accentColor.copy(alpha = 0.14f),
            ) {
                Icon(
                    imageVector = Icons.Rounded.EmojiEvents,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.padding(14.dp).size(32.dp),
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = palette.text,
                textAlign = TextAlign.Center,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.muted,
                textAlign = TextAlign.Center,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SummaryStatBox("本次完成", "$completedCount 词", accentColor, Modifier.weight(1f))
                SummaryStatBox("专注耗时", timeText, palette.text, Modifier.weight(1f))
                SummaryStatBox("需巩固词", "${missedWords.size} 词", if (missedWords.isEmpty()) palette.ok else palette.warn, Modifier.weight(1f))
            }

            if (missedWords.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "本轮反复/易错词：",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.muted,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        missedWords.take(16).forEach { w ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = palette.warnSoft,
                                border = BorderStroke(1.dp, palette.warn.copy(alpha = 0.3f)),
                            ) {
                                Text(
                                    text = w.word,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.warn,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                    if (onDrillMissed != null) {
                        FilledTonalButton(
                            onClick = onDrillMissed,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Replay, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("立即专项巩固这 ${missedWords.size} 个易错词")
                        }
                    }
                }
            }

            if (extraBatchActions.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    extraBatchActions.forEach { (label, act) ->
                        OutlinedButton(
                            onClick = act,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(label)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (secondaryActionLabel != null && onSecondaryAction != null) {
                    OutlinedButton(
                        onClick = onSecondaryAction,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(secondaryActionLabel)
                    }
                }
                Button(
                    onClick = onPrimaryAction,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1.3f),
                ) {
                    Text(primaryActionLabel)
                }
            }
        }
    }
}

@Composable
private fun SummaryStatBox(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val palette = WordAppTheme.palette
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.surfaceSubtle,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(text = value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = valueColor)
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = palette.muted)
        }
    }
}

fun formatCardStatusLabel(card: WordCard): String = when (card.wordStatus) {
    WordStatus.NEW -> "新词"
    WordStatus.LEARNING -> "学习中 · ${card.intervalDays.coerceAtLeast(1)}天"
    WordStatus.REVIEW -> "复习中 · 间隔 ${card.intervalDays} 天"
    WordStatus.MASTERED -> "已掌握 · ${card.intervalDays}天"
}
