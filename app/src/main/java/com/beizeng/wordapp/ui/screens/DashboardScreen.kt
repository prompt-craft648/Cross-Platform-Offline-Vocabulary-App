package com.beizeng.wordapp.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.beizeng.wordapp.core.SrsEngine
import com.beizeng.wordapp.model.WordStatus
import com.beizeng.wordapp.ui.MainUiState
import com.beizeng.wordapp.ui.components.ProgressRing
import com.beizeng.wordapp.ui.theme.WordAppTheme
import java.time.LocalTime
import kotlin.math.max

@Composable
fun DashboardScreen(
    state: MainUiState,
    onSelectBook: (String) -> Unit,
    onGoLearn: () -> Unit,
    onGoReview: (hardOnly: Boolean) -> Unit,
    onOpenWalkman: () -> Unit,
    onOpenImport: () -> Unit,
    onGoSettings: () -> Unit,
) {
    val palette = WordAppTheme.palette
    val todayLog = state.todayLog
    val activeWords = state.activeBookWords

    val greeting = remember {
        when (LocalTime.now().hour) {
            in 5..11 -> "早安，开始今天的记忆倍增"
            in 12..17 -> "下午好，趁热打铁巩固记忆"
            else -> "晚上好，睡前复习记得最牢"
        }
    }

    val streak = remember(state.dailyLogs, state.todayKey) {
        SrsEngine.computeStreak(state.dailyLogs, state.todayKey)
    }
    val totalStudySec = remember(state.dailyLogs) {
        SrsEngine.computeTotalStudySeconds(state.dailyLogs)
    }
    val forecast = remember(state.words, state.todayKey) {
        SrsEngine.computeReviewForecast(state.words, state.todayKey, 7)
    }
    val accuracy = remember(state.dailyLogs, state.todayKey) {
        SrsEngine.computeReviewAccuracy(state.dailyLogs, state.todayKey, 7)
    }
    val heatmap = remember(state.dailyLogs, state.todayKey) {
        SrsEngine.computeActivityHeatmap(state.dailyLogs, state.todayKey, 30)
    }
    val achievements = remember(state.words, state.dailyLogs, state.books, state.todayKey) {
        SrsEngine.computeAchievements(state.words, state.dailyLogs, state.books, state.todayKey)
    }
    var selectedHeatIdx by remember { mutableStateOf(heatmap.lastIndex.coerceAtLeast(0)) }

    val learnedTotal = state.words.count { it.wordStatus != WordStatus.NEW }
    val masteredTotal = state.words.count { it.wordStatus == WordStatus.MASTERED }
    val learningTotal = state.words.count { it.wordStatus == WordStatus.LEARNING || it.wordStatus == WordStatus.REVIEW }

    val finishDays = remember(state.unseenActiveCount, state.settings.dailyNewLimit) {
        SrsEngine.computeEstimatedFinishDays(state.unseenActiveCount, state.settings.dailyNewLimit)
    }

    val needsBackupReminder = remember(learnedTotal, state.settings.lastBackupAt) {
        val last = state.settings.lastBackupAt
        learnedTotal >= 10 && (last == null || (System.currentTimeMillis() - last) > 14L * 86400_000L)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Greeting + Offline Neural Speech Status Pill
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = greeting,
                    style = MaterialTheme.typography.headlineSmall,
                    color = palette.text,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (state.speechStatus.neuralReady) palette.okSoft else palette.surfaceSubtle,
                        border = BorderStroke(1.dp, palette.border),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                tint = if (state.speechStatus.neuralReady) palette.ok else palette.muted,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = if (state.speechStatus.neuralReady) "离线 IPA 神经语音已就绪" else state.speechStatus.activeEngineLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.speechStatus.neuralReady) palette.ok else palette.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (state.speechStatus.bluetoothConnected) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = palette.learnSoft,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Rounded.BluetoothConnected, contentDescription = null, tint = palette.learn, modifier = Modifier.size(14.dp))
                                Text("蓝牙防吞音", style = MaterialTheme.typography.labelSmall, color = palette.learn)
                            }
                        }
                    }
                }
            }
        }

        // Active Book Switcher & Quick Utility Row
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.books.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.books, key = { it.id }) { book ->
                            val active = book.id == state.activeBook?.id
                            val count = state.words.count { it.bookId == book.id }
                            FilterChip(
                                selected = active,
                                onClick = { onSelectBook(book.id) },
                                label = { Text("${book.name} ($count)") },
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = onOpenWalkman,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Headphones, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("随身磨耳朵")
                    }
                    OutlinedButton(
                        onClick = onOpenImport,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("导入词书")
                    }
                }
            }
        }

        // Two Strictly Separated Core Modules: Learn New Words + Smart Review
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Module 1: Learn New Words
                val learnTarget = max(1, state.settings.dailyNewLimit)
                val learnProg = (todayLog.newLearned.toFloat() / learnTarget).coerceIn(0f, 1f)
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = palette.surface,
                    border = BorderStroke(1.5.dp, palette.learn.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(18.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ProgressRing(
                            progress = learnProg,
                            color = palette.learn,
                            label = "${todayLog.newLearned}/${state.settings.dailyNewLimit}",
                            subLabel = "今日新学",
                            size = 78.dp,
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("学习新词", style = MaterialTheme.typography.titleLarge, color = palette.learn)
                                Surface(shape = RoundedCornerShape(6.dp), color = palette.learnSoft) {
                                    Text(
                                        text = "递增巩固",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.learn,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            Text(
                                text = if (state.remainingNewToday > 0) {
                                    "当前词书今日待学 ${state.remainingNewToday} 词" + (finishDays?.let { " · 预计 $it 天学完" }.orEmpty())
                                } else if (state.unseenActiveCount > 0) {
                                    "今日目标已达成！词书还剩 ${state.unseenActiveCount} 个新词"
                                } else {
                                    "当前词书新词已全部学完"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.muted,
                            )
                            Button(
                                onClick = onGoLearn,
                                colors = ButtonDefaults.buttonColors(containerColor = palette.learn),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Rounded.AutoStories, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (state.remainingNewToday > 0) "开始学新词 (${state.remainingNewToday})" else "进入新词学习")
                            }
                        }
                    }
                }

                // Module 2: Review (x1.5 Spaced Repetition)
                val reviewDenom = max(1, todayLog.reviewed + state.dueAllCount)
                val reviewProg = (todayLog.reviewed.toFloat() / reviewDenom).coerceIn(0f, 1f)
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = palette.surface,
                    border = BorderStroke(1.5.dp, palette.review.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(18.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ProgressRing(
                            progress = if (state.dueAllCount == 0 && todayLog.reviewed > 0) 1f else reviewProg,
                            color = palette.review,
                            label = "${state.dueAllCount}",
                            subLabel = "全部到期",
                            size = 78.dp,
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("智能复习", style = MaterialTheme.typography.titleLarge, color = palette.review)
                                Surface(shape = RoundedCornerShape(6.dp), color = palette.reviewSoft) {
                                    Text(
                                        text = "×${state.settings.intervalMultiplier} 倍增",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.review,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            Text(
                                text = if (state.dueAllCount > 0) {
                                    "当前词书 ${state.dueActiveCount} 词到期 · 今日已复习 ${todayLog.reviewed} 次"
                                } else {
                                    "今日到期复习已清空（今日共复习 ${todayLog.reviewed} 次）"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.muted,
                            )
                            Button(
                                onClick = { onGoReview(false) },
                                colors = ButtonDefaults.buttonColors(containerColor = palette.review),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Rounded.Replay, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (state.dueAllCount > 0) "立即开始复习 (${state.dueAllCount})" else "查看复习与难词")
                            }
                        }
                    }
                }
            }
        }

        // Backup Reminder
        if (needsBackupReminder) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.warnSoft,
                    border = BorderStroke(1.dp, palette.warn.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onGoSettings() },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = palette.warn, modifier = Modifier.size(20.dp))
                        Text(
                            text = "所有数据仅存本机，建议定期在「设置」导出一份 JSON 备份（与网页端互通）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.text,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        // 4-Tile Stats Strip
        item {
            val mins = totalStudySec / 60
            val durationStr = if (mins >= 60) "${mins / 60}h${mins % 60}m" else "${mins}分钟"
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile("连续打卡", "${streak}天", palette.warn, Modifier.weight(1f))
                MetricTile("累计专注", durationStr, palette.learn, Modifier.weight(1f))
                MetricTile("复习中", "$learningTotal", palette.review, Modifier.weight(1f))
                MetricTile("已掌握", "$masteredTotal", palette.ok, Modifier.weight(1f))
            }
        }

        // Hard Word Spotlight
        if (state.hardWordsCount > 0) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onGoReview(true) },
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Rounded.Star, contentDescription = null, tint = palette.warn)
                            Column {
                                Text("难词重点攻坚", style = MaterialTheme.typography.titleSmall, color = palette.text)
                                Text("${state.hardWordsCount} 个星标或易忘词等待专项强化", style = MaterialTheme.typography.bodySmall, color = palette.muted)
                            }
                        }
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = palette.muted)
                    }
                }
            }
        }

        // Current Book Mastery Bar
        if (activeWords.isNotEmpty()) {
            item {
                val total = activeWords.size.toFloat()
                val mCount = activeWords.count { it.wordStatus == WordStatus.MASTERED }
                val rCount = activeWords.count { it.wordStatus == WordStatus.REVIEW }
                val lCount = activeWords.count { it.wordStatus == WordStatus.LEARNING }
                val nCount = activeWords.count { it.wordStatus == WordStatus.NEW }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("当前词书掌握分布", style = MaterialTheme.typography.titleSmall, color = palette.text)
                            Text("${state.activeBook?.name.orEmpty()} (${activeWords.size}词)", style = MaterialTheme.typography.labelSmall, color = palette.muted)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(palette.surfaceSubtle),
                        ) {
                            if (mCount > 0) Box(Modifier.fillMaxHeight().weight(mCount / total).background(palette.ok))
                            if (rCount > 0) Box(Modifier.fillMaxHeight().weight(rCount / total).background(palette.review))
                            if (lCount > 0) Box(Modifier.fillMaxHeight().weight(lCount / total).background(palette.learn))
                            if (nCount > 0) Box(Modifier.fillMaxHeight().weight(nCount / total).background(palette.border))
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            LegendDot("已掌握 $mCount", palette.ok)
                            LegendDot("复习中 $rCount", palette.review)
                            LegendDot("学习中 $lCount", palette.learn)
                            LegendDot("未学 $nCount", palette.muted)
                        }
                    }
                }
            }
        }

        // 7-Day Review Forecast + Accuracy
        item {
            val maxForecast = max(1, forecast.maxOfOrNull { it.count } ?: 1)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("未来 7 天复习预测", style = MaterialTheme.typography.titleSmall, color = palette.text)
                        val accText = accuracy.ratePct?.let { "近7日记忆率 $it%" } ?: "暂无复习记录"
                        Text(accText, style = MaterialTheme.typography.labelSmall, color = palette.ok)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(106.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        forecast.forEachIndexed { idx, day ->
                            val frac = (day.count.toFloat() / maxForecast).coerceIn(0f, 1f)
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Bottom,
                            ) {
                                Text(
                                    text = if (day.count > 0) "${day.count}" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (idx == 0) palette.review else palette.muted,
                                )
                                Spacer(Modifier.height(3.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(0.65f)
                                        .height((62f * frac).dp.coerceAtLeast(6.dp))
                                        .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                        .background(if (idx == 0) palette.review else palette.learn.copy(alpha = 0.65f)),
                                )
                                Spacer(Modifier.height(5.dp))
                                Text(
                                    text = day.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (idx == 0) palette.text else palette.muted,
                                )
                            }
                        }
                    }

                    if (accuracy.total > 0) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(palette.surfaceSubtle),
                        ) {
                            if (accuracy.known > 0) Box(Modifier.fillMaxHeight().weight(accuracy.known.toFloat()).background(palette.ok))
                            if (accuracy.fuzzy > 0) Box(Modifier.fillMaxHeight().weight(accuracy.fuzzy.toFloat()).background(palette.warn))
                            if (accuracy.forgot > 0) Box(Modifier.fillMaxHeight().weight(accuracy.forgot.toFloat()).background(palette.danger))
                        }
                        Text(
                            text = "近7日复习评分：记得 ${accuracy.known} · 模糊 ${accuracy.fuzzy} · 忘记 ${accuracy.forgot}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.muted,
                        )
                    }
                }
            }
        }

        // Interactive 30-Day Activity Heatmap
        item {
            val activeCell = heatmap.getOrNull(selectedHeatIdx)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("近 30 天学习热力图", style = MaterialTheme.typography.titleSmall, color = palette.text)
                        Text("点击格子看当日明细", style = MaterialTheme.typography.labelSmall, color = palette.muted)
                    }
                    // 3 rows x 10 cols
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (row in 0 until 3) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                for (col in 0 until 10) {
                                    val idx = row * 10 + col
                                    val cell = heatmap.getOrNull(idx)
                                    val cellColor = when (cell?.level ?: 0) {
                                        4 -> palette.heat4
                                        3 -> palette.heat3
                                        2 -> palette.heat2
                                        1 -> palette.heat1
                                        else -> palette.heat0
                                    }
                                    val isSelected = selectedHeatIdx == idx
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .aspectRatio(1.15f)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(cellColor)
                                            .then(
                                                if (isSelected) Modifier.border(2.dp, palette.text, RoundedCornerShape(6.dp))
                                                else Modifier
                                            )
                                            .clickable { selectedHeatIdx = idx },
                                    )
                                }
                            }
                        }
                    }
                    if (activeCell != null) {
                        Text(
                            text = "${activeCell.date}：新学 ${activeCell.newLearned} 词 · 复习 ${activeCell.reviewed} 次 · 专注 ${activeCell.studySeconds / 60} 分钟",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.text,
                        )
                    }
                }
            }
        }

        // 6 Achievement Badges
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val unlocked = achievements.count { it.unlocked }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("学习里程碑勋章", style = MaterialTheme.typography.titleSmall, color = palette.text)
                        Text("已解锁 $unlocked / ${achievements.size}", style = MaterialTheme.typography.labelSmall, color = palette.ok)
                    }
                    achievements.chunked(2).forEach { pair ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { badge ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (badge.unlocked) palette.okSoft else palette.surfaceSubtle,
                                    border = BorderStroke(
                                        1.dp,
                                        if (badge.unlocked) palette.ok.copy(alpha = 0.35f) else palette.border,
                                    ),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Icon(
                                                imageVector = if (badge.unlocked) Icons.Rounded.EmojiEvents else Icons.Rounded.AutoAwesome,
                                                contentDescription = null,
                                                tint = if (badge.unlocked) palette.ok else palette.muted,
                                                modifier = Modifier.size(15.dp),
                                            )
                                            Text(
                                                text = badge.title,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = if (badge.unlocked) palette.ok else palette.text,
                                                maxLines = 1,
                                            )
                                        }
                                        Text(badge.description, style = MaterialTheme.typography.labelSmall, color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(badge.progressText, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = palette.text)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val palette = WordAppTheme.palette
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.border),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = valueColor, maxLines = 1)
            Text(label, style = MaterialTheme.typography.labelSmall, color = palette.muted, maxLines = 1)
        }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    val palette = WordAppTheme.palette
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(label, style = MaterialTheme.typography.labelSmall, color = palette.muted)
    }
}
