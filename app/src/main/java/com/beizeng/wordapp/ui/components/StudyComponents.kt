package com.beizeng.wordapp.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.beizeng.wordapp.audio.AudioOwner
import com.beizeng.wordapp.audio.SpeechEngine
import com.beizeng.wordapp.core.DiffCharState
import com.beizeng.wordapp.core.SrsEngine
import com.beizeng.wordapp.model.StudyMode
import com.beizeng.wordapp.model.WordCard
import com.beizeng.wordapp.model.WordStatus
import com.beizeng.wordapp.ui.theme.WordAppTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Compact dropdown pill for the 5 study modes — replaces an entire bulky chip row.
 */
@Composable
fun StudyModeDropdownChip(
    currentMode: StudyMode,
    accentColor: Color,
    accentSoft: Color,
    onSelect: (StudyMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = accentSoft,
            modifier = Modifier.clickable { expanded = true },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = currentMode.label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = accentColor,
                )
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "切换学习模式",
                    tint = accentColor,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            StudyMode.entries.forEach { mode ->
                val sel = mode == currentMode
                DropdownMenuItem(
                    text = {
                        Text(
                            text = mode.label,
                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                            color = if (sel) accentColor else MaterialTheme.colorScheme.onSurface,
                        )
                    },
                    trailingIcon = {
                        if (sel) Icon(Icons.Rounded.Check, contentDescription = null, tint = accentColor, modifier = Modifier.size(16.dp))
                    },
                    onClick = {
                        expanded = false
                        onSelect(mode)
                    },
                )
            }
        }
    }
}

enum class DeckPhase { IDLE, DRAGGING, SETTLING }

/**
 * Full-height fixed-size flashcard deck for pure non-destructive card browsing (P1-02):
 * - Uses container width & dp-converted velocity/distance thresholds (consistent on all densities & foldables!)
 * - Synchronous drag float state during pointer moves (zero per-pixel coroutine allocation!)
 * - Reports `DeckPhase` so bottom rating buttons never fire mid-flyout
 * - Drag LEFT -> previews & advances to NEXT card; Drag RIGHT -> previews & returns to PREVIOUS card
 */
@Composable
fun SwipeableStudyCard(
    cardKey: String,
    swipeEnabled: Boolean,
    hasNextCard: Boolean = true,
    promotedFromSwipe: Boolean = false,
    accentColor: Color = WordAppTheme.palette.learn,
    onAccentColor: Color = when (accentColor) {
        WordAppTheme.palette.review -> WordAppTheme.palette.onReview
        WordAppTheme.palette.ok -> WordAppTheme.palette.onOk
        else -> WordAppTheme.palette.onLearn
    },
    leftLabel: String = "下一词",
    rightLabel: String = "上一词",
    onPhaseChange: (DeckPhase) -> Unit = {},
    onSwipeLeft: () -> Unit,
    onSwipeRight: () -> Unit,
    modifier: Modifier = Modifier,
    nextCardContent: (@Composable BoxScope.() -> Unit)? = null,
    prevCardContent: (@Composable BoxScope.() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val palette = WordAppTheme.palette
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    val currentOnSwipeLeft by rememberUpdatedState(onSwipeLeft)
    val currentOnSwipeRight by rememberUpdatedState(onSwipeRight)
    val currentOnPhaseChange by rememberUpdatedState(onPhaseChange)

    var containerWidthPx by remember { mutableFloatStateOf(with(density) { 360.dp.toPx() }) }
    val minThreshPx = with(density) { 64.dp.toPx() }
    val maxThreshPx = with(density) { 128.dp.toPx() }
    val flickVelThresholdPxPerSec = with(density) { 360.dp.toPx() }
    val minFlickDispPx = with(density) { 18.dp.toPx() }

    val commitThresholdPx = (containerWidthPx * 0.24f).coerceIn(minThreshPx, maxThreshPx)
    val flyOutX = containerWidthPx * 1.25f

    // Synchronous drag offset during touch (no coroutine per pointer event!), handed to Animatable on release
    var isDragging by remember(cardKey) { mutableStateOf(false) }
    var rawDragX by remember(cardKey) { mutableFloatStateOf(0f) }
    val settleOffsetX = remember(cardKey) { Animatable(0f) }
    var settleJob by remember(cardKey) { mutableStateOf<Job?>(null) }
    val currentOffsetX = if (isDragging) rawDragX else settleOffsetX.value

    val cardAlpha = remember(cardKey) { Animatable(if (promotedFromSwipe) 1f else 0.78f) }
    val cardScale = remember(cardKey) { Animatable(if (promotedFromSwipe) 1f else 0.96f) }
    val cardEnterY = remember(cardKey) { Animatable(if (promotedFromSwipe) 0f else with(density) { 10.dp.toPx() }) }
    var isDismissing by remember(cardKey) { mutableStateOf(false) }
    var crossedThreshold by remember(cardKey) { mutableStateOf(false) }

    DisposableEffect(cardKey) {
        onDispose {
            settleJob?.cancel()
            settleJob = null
        }
    }

    LaunchedEffect(cardKey) {
        currentOnPhaseChange(DeckPhase.IDLE)
        if (!promotedFromSwipe) {
            launch {
                cardAlpha.animateTo(1f, tween(durationMillis = 150, easing = FastOutSlowInEasing))
            }
            launch {
                cardScale.animateTo(1f, spring(dampingRatio = 0.86f, stiffness = 520f))
            }
            launch {
                cardEnterY.animateTo(0f, spring(dampingRatio = 0.86f, stiffness = 520f))
            }
        }
    }

    val dragProgress = (abs(currentOffsetX) / commitThresholdPx).coerceIn(0f, 1f)
    val isRightDrag = currentOffsetX > 0f
    val borderColor by animateColorAsState(
        targetValue = when {
            !swipeEnabled || abs(currentOffsetX) < 18f -> palette.border.copy(alpha = 0.5f)
            else -> accentColor.copy(alpha = 0.3f + 0.65f * dragProgress)
        },
        animationSpec = tween(90),
        label = "swipe_border",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { sz ->
                if (sz.width > 0) containerWidthPx = sz.width.toFloat()
            }
    ) {
        if (hasNextCard) {
            val underScale = 0.955f + 0.045f * dragProgress
            val underShiftY = with(density) { (10.dp * (1f - dragProgress)).toPx() }
            val scrimAlpha = (1f - dragProgress) * if (palette.isDark) 0.32f else 0.14f
            val underPreview = if (isRightDrag && prevCardContent != null) prevCardContent else nextCardContent
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = palette.surface,
                border = BorderStroke(0.75.dp, palette.border.copy(alpha = 0.5f)),
                shadowElevation = if (palette.isDark) 0.dp else 1.dp,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = underScale
                        scaleY = underScale
                        translationY = underShiftY
                    },
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (underPreview != null) {
                        underPreview()
                    }
                    if (scrimAlpha > 0.005f) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(palette.bg.copy(alpha = scrimAlpha))
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(cardKey, swipeEnabled, containerWidthPx) {
                    if (!swipeEnabled) return@pointerInput
                    val velocityTracker = VelocityTracker()
                    val touchSlop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (isDismissing) return@awaitEachGesture
                        var totalDx = 0f
                        var totalDy = 0f
                        var dragLocked = false
                        val pointerId = down.id

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            if (!change.pressed || change.isConsumed) break
                            val delta = change.positionChange()
                            totalDx += delta.x
                            totalDy += delta.y
                            val absX = abs(totalDx)
                            val absY = abs(totalDy)
                            if (absY > touchSlop && absY >= absX) {
                                // Vertical scroll gesture: yield to inner verticalScroll
                                return@awaitEachGesture
                            }
                            if (absX > touchSlop && absX > absY) {
                                dragLocked = true
                                change.consume()
                                settleJob?.cancel()
                                settleJob = null
                                velocityTracker.resetTracking()
                                velocityTracker.addPosition(change.uptimeMillis, change.position)
                                crossedThreshold = false
                                rawDragX = (settleOffsetX.value + delta.x).coerceIn(-flyOutX, flyOutX)
                                isDragging = true
                                currentOnPhaseChange(DeckPhase.DRAGGING)
                                break
                            }
                        }

                        if (!dragLocked) return@awaitEachGesture

                        var cancelled = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId }
                            if (change == null) {
                                cancelled = true
                                break
                            }
                            if (!change.pressed) break
                            if (isDismissing) {
                                cancelled = true
                                break
                            }
                            val dragAmount = change.positionChange().x
                            if (dragAmount != 0f) {
                                change.consume()
                            }
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            val nextX = (rawDragX + dragAmount).coerceIn(-flyOutX, flyOutX)
                            val nowCrossed = abs(nextX) >= commitThresholdPx
                            if (nowCrossed && !crossedThreshold) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            crossedThreshold = nowCrossed
                            rawDragX = nextX
                        }

                        if (isDismissing) return@awaitEachGesture
                        val startX = rawDragX
                        isDragging = false

                        if (cancelled) {
                            currentOnPhaseChange(DeckPhase.SETTLING)
                            settleJob?.cancel()
                            settleJob = scope.launch {
                                settleOffsetX.snapTo(startX)
                                settleOffsetX.animateTo(0f, spring(dampingRatio = 0.76f, stiffness = 460f))
                                currentOnPhaseChange(DeckPhase.IDLE)
                            }
                            return@awaitEachGesture
                        }

                        val vx = velocityTracker.calculateVelocity().x
                        val commitRight = startX > commitThresholdPx || (vx > flickVelThresholdPxPerSec && startX > minFlickDispPx)
                        val commitLeft = startX < -commitThresholdPx || (vx < -flickVelThresholdPxPerSec && startX < -minFlickDispPx)

                        when {
                            commitRight -> {
                                isDismissing = true
                                currentOnPhaseChange(DeckPhase.SETTLING)
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                settleJob?.cancel()
                                settleJob = scope.launch {
                                    settleOffsetX.snapTo(startX)
                                    launch {
                                        cardAlpha.animateTo(0f, tween(175, easing = FastOutLinearInEasing))
                                    }
                                    settleOffsetX.animateTo(
                                        flyOutX,
                                        animationSpec = tween(durationMillis = 190, easing = FastOutLinearInEasing)
                                    )
                                    currentOnSwipeRight()
                                }
                            }
                            commitLeft -> {
                                isDismissing = true
                                currentOnPhaseChange(DeckPhase.SETTLING)
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                settleJob?.cancel()
                                settleJob = scope.launch {
                                    settleOffsetX.snapTo(startX)
                                    launch {
                                        cardAlpha.animateTo(0f, tween(175, easing = FastOutLinearInEasing))
                                    }
                                    settleOffsetX.animateTo(
                                        -flyOutX,
                                        animationSpec = tween(durationMillis = 190, easing = FastOutLinearInEasing)
                                    )
                                    currentOnSwipeLeft()
                                }
                            }
                            else -> {
                                currentOnPhaseChange(DeckPhase.SETTLING)
                                settleJob?.cancel()
                                settleJob = scope.launch {
                                    settleOffsetX.snapTo(startX)
                                    settleOffsetX.animateTo(0f, spring(dampingRatio = 0.76f, stiffness = 460f))
                                    currentOnPhaseChange(DeckPhase.IDLE)
                                }
                            }
                        }
                    }
                }
                .graphicsLayer {
                    translationX = currentOffsetX
                    translationY = cardEnterY.value
                    rotationZ = (currentOffsetX / containerWidthPx.coerceAtLeast(1f)) * 13f
                    scaleX = cardScale.value
                    scaleY = cardScale.value
                    alpha = cardAlpha.value
                },
        ) {
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = palette.surface,
                border = BorderStroke(if (abs(currentOffsetX) > 18f) 1.5.dp else 0.75.dp, borderColor),
                shadowElevation = if (palette.isDark) 0.dp else 2.dp,
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    content = content,
                )
            }

            if (swipeEnabled && abs(currentOffsetX) > 22f) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = accentColor.copy(alpha = 0.94f),
                    modifier = Modifier
                        .align(if (isRightDrag) Alignment.TopStart else Alignment.TopEnd)
                        .padding(18.dp)
                        .alpha(dragProgress),
                ) {
                    Text(
                        text = if (isRightDrag) rightLabel else leftLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = onAccentColor,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                )
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.muted,
                    fontWeight = FontWeight.Medium,
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(0.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onToggleStar, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = if (card.starred) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                        contentDescription = "标记难词",
                        tint = if (card.starred) palette.warn else palette.muted.copy(alpha = 0.7f),
                        modifier = Modifier.size(19.dp),
                    )
                }
                IconButton(onClick = { editingNote = !editingNote }, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Notes,
                        contentDescription = "记忆笔记",
                        tint = if (card.note.isNotBlank() || editingNote) palette.learn else palette.muted.copy(alpha = 0.7f),
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onEditCard, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = "编辑卡片",
                        tint = palette.muted.copy(alpha = 0.7f),
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }

        AnimatedVisibility(visible = editingNote) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draftNote,
                    onValueChange = { draftNote = it },
                    placeholder = { Text("写下词根联想或个人助记...") },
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
                    Spacer(Modifier.width(4.dp))
                    FilledTonalButton(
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
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        choices.forEachIndexed { idx, opt ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.surfaceSubtle,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(opt) },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = labels.getOrElse(idx) { "${idx + 1}" },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.muted,
                    )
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
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (isCorrect) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = if (isCorrect) palette.ok else palette.danger,
                modifier = Modifier.size(17.dp),
            )
            Text(
                text = if (isCorrect) "回答正确" else "你选了「${pickedWord?.word ?: "跳过"}」，正确释义如下",
                style = MaterialTheme.typography.labelMedium,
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
    typed: String? = null,
    onTypedChange: ((String) -> Unit)? = null,
    audioOwner: AudioOwner = AudioOwner.STUDY,
) {
    val palette = WordAppTheme.palette
    var internalTyped by remember(card.id) { mutableStateOf("") }
    val currentTyped = typed ?: internalTyped
    val setTyped: (String) -> Unit = { next ->
        if (onTypedChange != null) onTypedChange(next) else internalTyped = next
    }
    var hintLevel by remember(card.id) { mutableIntStateOf(0) }

    val maskHint = remember(card.word, hintLevel) {
        val w = card.word
        when (hintLevel) {
            0 -> ""
            1 -> "${w.firstOrNull() ?: ""} ${"_ ".repeat((w.length - 1).coerceAtLeast(0)).trim()} (${w.length})"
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
                onClick = { speechEngine.speakPronunciation(card.word, firstPron, slow = false, owner = audioOwner) },
                shape = RoundedCornerShape(999.dp),
            ) {
                Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("听发音")
            }
            TextButton(onClick = { speechEngine.speakPronunciation(card.word, firstPron, slow = true, owner = audioOwner) }) {
                Text("慢读")
            }
            TextButton(onClick = { hintLevel = (hintLevel + 1).coerceAtMost(2) }) {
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
            value = currentTyped,
            onValueChange = setTyped,
            singleLine = true,
            placeholder = { Text("输入英文拼写...") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                if (currentTyped.isNotBlank()) onSubmit(currentTyped)
            }),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TextButton(onClick = onGiveUp, modifier = Modifier.weight(1f)) {
                Text("看答案")
            }
            Button(
                onClick = { onSubmit(currentTyped) },
                enabled = currentTyped.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1.5f),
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
        shape = RoundedCornerShape(12.dp),
        color = if (exact) palette.okSoft else palette.dangerSoft,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = if (exact) "拼写完全正确" else "你输入了：${typedWord.ifBlank { "(未输入)" }}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (exact) palette.ok else palette.danger,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                diff.forEach { cell ->
                    val fg = when (cell.state) {
                        DiffCharState.OK -> palette.ok
                        DiffCharState.ERR -> palette.danger
                        DiffCharState.MISS -> palette.warn
                        DiffCharState.EXTRA -> palette.danger
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = fg.copy(alpha = if (cell.state == DiffCharState.EXTRA) 0.22f else 0.12f),
                    ) {
                        Text(
                            text = if (cell.state == DiffCharState.EXTRA) "+${cell.char}" else cell.char.toString(),
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            textDecoration = if (cell.state == DiffCharState.EXTRA) TextDecoration.LineThrough else TextDecoration.None,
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
        shape = RoundedCornerShape(24.dp),
        color = palette.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.14f)),
            ) {
                Icon(
                    imageVector = Icons.Rounded.EmojiEvents,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(28.dp),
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
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.surfaceSubtle)
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                SummaryStatItem("完成", "$completedCount 词", accentColor)
                SummaryStatItem("耗时", timeText, palette.text)
                SummaryStatItem("需巩固", "${missedWords.size} 词", if (missedWords.isEmpty()) palette.ok else palette.warn)
            }

            if (missedWords.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        missedWords.take(14).forEach { w ->
                            Surface(shape = RoundedCornerShape(8.dp), color = palette.warnSoft) {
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
                            Icon(Icons.Rounded.Replay, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("专项巩固这 ${missedWords.size} 个易错词")
                        }
                    }
                }
            }

            if (extraBatchActions.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    extraBatchActions.forEach { (label, act) ->
                        FilledTonalButton(
                            onClick = act,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(label)
                        }
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (secondaryActionLabel != null && onSecondaryAction != null) {
                    TextButton(onClick = onSecondaryAction, modifier = Modifier.weight(0.9f)) {
                        Text(secondaryActionLabel)
                    }
                }
                Button(
                    onClick = onPrimaryAction,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1.4f),
                ) {
                    Text(primaryActionLabel)
                }
            }
        }
    }
}

@Composable
private fun SummaryStatItem(label: String, value: String, valueColor: Color) {
    val palette = WordAppTheme.palette
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = valueColor)
        Text(label, style = MaterialTheme.typography.labelSmall, color = palette.muted)
    }
}

fun formatCardStatusLabel(card: WordCard): String = when (card.wordStatus) {
    WordStatus.NEW -> "新词"
    WordStatus.LEARNING -> "学习中 · ${card.intervalDays.coerceAtLeast(1)}天"
    WordStatus.REVIEW -> "复习中 · 间隔 ${card.intervalDays} 天"
    WordStatus.MASTERED -> "已掌握 · ${card.intervalDays}天"
}

/**
 * Lightweight pixel-matched front preview of the upcoming card rendered inside the deck stack
 * so the user sees the real next word rising smoothly behind the card being swiped!
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NextCardFrontPreview(
    card: WordCard,
    statusLabel: String,
    statusColor: Color,
    studyMode: StudyMode,
    speechLang: String,
    onStatusColor: Color = when (statusColor) {
        WordAppTheme.palette.review -> WordAppTheme.palette.onReview
        WordAppTheme.palette.ok -> WordAppTheme.palette.onOk
        else -> WordAppTheme.palette.onLearn
    },
) {
    val palette = WordAppTheme.palette
    val prons = remember(card.id, card.pronunciations, card.phonetic) { card.effectivePronunciations() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 0.dp),
    ) {
        // Matching top meta row height
        Row(
            modifier = Modifier.fillMaxWidth().height(32.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(statusColor)
            )
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelSmall,
                color = palette.muted,
                fontWeight = FontWeight.Medium,
            )
        }

        Column(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            when (studyMode) {
                StudyMode.ZH_TO_EN -> {
                    Text(
                        text = card.meaning,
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
                StudyMode.SPELL -> {
                    Text(
                        text = card.meaning,
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.text,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    )
                    Spacer(Modifier.height(20.dp))
                    Text(
                        text = "拼写默写 · 下一词",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted.copy(alpha = 0.7f),
                    )
                }
                StudyMode.LISTEN -> {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(62.dp)
                            .clip(CircleShape)
                            .background(statusColor),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = null,
                            tint = onStatusColor,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    Spacer(Modifier.height(20.dp))
                    Text(
                        text = "听音辨词 · 下一词",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted.copy(alpha = 0.7f),
                    )
                }
                StudyMode.EN_TO_ZH, StudyMode.QUIZ -> {
                    Text(
                        text = card.word,
                        style = MaterialTheme.typography.displaySmall,
                        color = palette.text,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (prons.isNotEmpty()) {
                        Spacer(Modifier.height(14.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            prons.forEach { pron ->
                                val ipa = pron.displayIpa(speechLang)
                                Surface(shape = RoundedCornerShape(999.dp), color = palette.surfaceSubtle) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                            contentDescription = null,
                                            tint = palette.learn,
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        if (!pron.pos.isNullOrBlank()) {
                                            Text(pron.pos, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = palette.review)
                                            Spacer(Modifier.width(4.dp))
                                        }
                                        Text(ipa.ifBlank { card.word }, style = MaterialTheme.typography.labelLarge, color = palette.text)
                                    }
                                }
                            }
                            Surface(shape = RoundedCornerShape(999.dp), color = palette.surfaceSubtle) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.SlowMotionVideo,
                                        contentDescription = null,
                                        tint = palette.muted,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Spacer(Modifier.width(3.dp))
                                    Text("慢读", style = MaterialTheme.typography.labelMedium, color = palette.muted)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(36.dp))
                    Text(
                        text = if (studyMode == StudyMode.QUIZ) "四选一 · 下一词" else "点卡片看释义 · 左右滑翻看词卡（不计评定）",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted.copy(alpha = 0.7f),
                    )
                }
            }
        }
    }
}
