package com.beizeng.wordapp.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import com.beizeng.wordapp.ui.MainUiState
import com.beizeng.wordapp.ui.components.ProgressRing
import com.beizeng.wordapp.ui.theme.WordAppTheme
import java.time.LocalTime
import kotlin.math.max

private enum class InsightTab(val label: String) {
    FORECAST("7日预测"),
    HEATMAP("30天热力"),
    BADGES("勋章"),
}

@Composable
fun DashboardScreen(
    state: MainUiState,
    walkmanPlaying: Boolean,
    onSelectBook: (String) -> Unit,
    onGoLearn: () -> Unit,
    onGoReview: (hardOnly: Boolean) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenWalkman: () -> Unit,
    onOpenImport: () -> Unit,
    onGoSettings: () -> Unit,
) {
    val palette = WordAppTheme.palette
    val todayLog = state.todayLog
    val activeSummary = state.activeBookSummary
    var bookMenuExpanded by remember { mutableStateOf(false) }
    var insightTab by remember { mutableStateOf(InsightTab.FORECAST) }

    val greeting = remember(state.todayKey) {
        when (LocalTime.now().hour) {
            in 5..11 -> "早安"
            in 12..17 -> "下午好"
            else -> "晚上好"
        }
    }

    val streak = remember(state.dailyLogs, state.todayKey) {
        SrsEngine.computeStreak(state.dailyLogs, state.todayKey)
    }
    val totalStudySec = remember(state.dailyLogs) {
        SrsEngine.computeTotalStudySeconds(state.dailyLogs)
    }
    val forecast = state.forecast
    val accuracy = remember(state.dailyLogs, state.todayKey) {
        SrsEngine.computeReviewAccuracy(state.dailyLogs, state.todayKey, 7)
    }
    val heatmap = remember(state.dailyLogs, state.todayKey) {
        SrsEngine.computeActivityHeatmap(state.dailyLogs, state.todayKey, 30)
    }
    val achievements = remember(state.globalStats, state.dailyLogs, state.books.size, state.todayKey) {
        SrsEngine.computeAchievementsFromStats(state.globalStats, state.dailyLogs, state.books.size, state.todayKey)
    }
    var selectedHeatIdx by remember { mutableIntStateOf(heatmap.lastIndex.coerceAtLeast(0)) }

    val masteredTotal = state.globalStats.masteredCount
    val finishDays = remember(state.unseenActiveCount, state.settings.dailyNewLimit) {
        SrsEngine.computeEstimatedFinishDays(state.unseenActiveCount, state.settings.dailyNewLimit)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Integrated Minimalist Header: Greeting + Book Picker + Search & Walkman Icons
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(
                            text = greeting,
                            style = MaterialTheme.typography.headlineSmall,
                            color = palette.text,
                        )
                        if (state.speechStatus.neuralReady) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(palette.ok)
                            )
                        }
                        if (state.speechStatus.bluetoothConnected) {
                            Icon(
                                Icons.Rounded.BluetoothConnected,
                                contentDescription = "蓝牙已连接",
                                tint = palette.learn,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }

                    Box {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.clickable { if (state.books.isNotEmpty()) bookMenuExpanded = true },
                        ) {
                            Text(
                                text = state.activeBook?.let { "${it.name} · ${activeSummary.totalCount}词" } ?: "尚未选择词书",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "切换词书",
                                tint = palette.muted,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        DropdownMenu(expanded = bookMenuExpanded, onDismissRequest = { bookMenuExpanded = false }) {
                            state.books.forEach { b ->
                                val cnt = state.bookSummaries[b.id]?.totalCount ?: 0
                                val sel = b.id == state.activeBook?.id
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "${b.name} ($cnt)",
                                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                            color = if (sel) palette.learn else palette.text,
                                        )
                                    },
                                    trailingIcon = {
                                        if (sel) Icon(Icons.Rounded.Check, contentDescription = null, tint = palette.learn, modifier = Modifier.size(16.dp))
                                    },
                                    onClick = {
                                        bookMenuExpanded = false
                                        onSelectBook(b.id)
                                    },
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("导入新词书...", color = palette.learn) },
                                leadingIcon = { Icon(Icons.Rounded.FileUpload, contentDescription = null, tint = palette.learn, modifier = Modifier.size(18.dp)) },
                                onClick = { bookMenuExpanded = false; onOpenImport() },
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    IconButton(onClick = onOpenSearch) {
                        Icon(Icons.Rounded.Search, contentDescription = "全局离线查词", tint = palette.text)
                    }
                    IconButton(onClick = onOpenWalkman) {
                        Box {
                            Icon(
                                Icons.Rounded.Headphones,
                                contentDescription = "随身磨耳朵",
                                tint = if (walkmanPlaying) palette.review else palette.text,
                            )
                            if (walkmanPlaying) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(palette.ok)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Side-by-Side Twin Core Module Cards with seamless continuation indicators (P1-01)
        item {
            val learnTarget = max(1, state.settings.dailyNewLimit)
            val learnProg = (todayLog.newLearned.toFloat() / learnTarget).coerceIn(0f, 1f)
            val reviewDenom = max(1, todayLog.reviewed + state.dueAllCount)
            val reviewProg = if (state.dueAllCount == 0 && todayLog.reviewed > 0) 1f else (todayLog.reviewed.toFloat() / reviewDenom).coerceIn(0f, 1f)

            val learnBtnText = if (state.activeLearnRemainingCount > 0) {
                "继续学词 (${state.activeLearnRemainingCount})"
            } else "开始学词"

            val reviewBtnText = when {
                state.activeReviewRemainingCount > 0 -> "继续复习 (${state.activeReviewRemainingCount})"
                state.dueAllCount > 0 -> "立即复习"
                else -> "查看复习"
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Card 1: Learn New Words
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = palette.surface,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onGoLearn() },
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("学习新词", style = MaterialTheme.typography.titleSmall, color = palette.learn, fontWeight = FontWeight.Bold)
                            Text("递增", style = MaterialTheme.typography.labelSmall, color = palette.muted)
                        }

                        ProgressRing(
                            progress = learnProg,
                            color = palette.learn,
                            label = "${state.remainingNewToday}",
                            subLabel = "今日待学",
                            size = 76.dp,
                            strokeWidth = 6.dp,
                        )

                        Text(
                            text = if (finishDays != null) "已学 ${todayLog.newLearned}/${state.settings.dailyNewLimit} · 约${finishDays}天"
                            else "已学 ${todayLog.newLearned}/${state.settings.dailyNewLimit}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.muted,
                            maxLines = 1,
                        )

                        Button(
                            onClick = onGoLearn,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.learn,
                                contentColor = palette.onLearn,
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                        ) {
                            Text(
                                text = learnBtnText,
                                style = MaterialTheme.typography.labelLarge,
                                color = palette.onLearn,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // Card 2: Smart Review (x1.5)
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = palette.surface,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onGoReview(false) },
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("智能复习", style = MaterialTheme.typography.titleSmall, color = palette.review, fontWeight = FontWeight.Bold)
                            Text("×${state.settings.intervalMultiplier}", style = MaterialTheme.typography.labelSmall, color = palette.muted)
                        }

                        ProgressRing(
                            progress = reviewProg,
                            color = palette.review,
                            label = "${state.dueAllCount}",
                            subLabel = "全部到期",
                            size = 76.dp,
                            strokeWidth = 6.dp,
                        )

                        Text(
                            text = "今日已复 ${todayLog.reviewed} 次",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.muted,
                            maxLines = 1,
                        )

                        Button(
                            onClick = { onGoReview(false) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.review,
                                contentColor = palette.onReview,
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                        ) {
                            Text(
                                text = reviewBtnText,
                                style = MaterialTheme.typography.labelLarge,
                                color = palette.onReview,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // Single Clean Metric Strip
        item {
            val mins = totalStudySec / 60
            val durationStr = if (mins >= 60) "${mins / 60}h${mins % 60}m" else "${mins}m"
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = palette.surface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CompactMetric("连续打卡", "${streak}天", palette.warn)
                    CompactMetric("累计专注", durationStr, palette.learn)
                    CompactMetric("已掌握", "$masteredTotal", palette.ok)
                    CompactMetric(
                        label = "难词本",
                        value = "${state.hardWordsCount}",
                        color = palette.review,
                        onClick = if (state.hardWordsCount > 0) ({ onGoReview(true) }) else null,
                    )
                }
            }
        }

        // Book Mastery Hairline Card (O(1) SQL aggregate!)
        if (activeSummary.totalCount > 0) {
            item {
                val total = activeSummary.totalCount.toFloat()
                val mCount = activeSummary.masteredCount
                val rCount = activeSummary.reviewCount
                val lCount = activeSummary.learningCount
                val nCount = activeSummary.newCount
                val pct = ((mCount + rCount + lCount) * 100 / activeSummary.totalCount)

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = palette.surface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("词书进度", style = MaterialTheme.typography.titleSmall, color = palette.text)
                            Text("已学 $pct% · 剩 $nCount 词", style = MaterialTheme.typography.labelSmall, color = palette.muted)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(7.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(palette.surfaceSubtle),
                        ) {
                            if (mCount > 0) Box(Modifier.fillMaxHeight().weight(mCount / total).background(palette.ok))
                            if (rCount > 0) Box(Modifier.fillMaxHeight().weight(rCount / total).background(palette.review))
                            if (lCount > 0) Box(Modifier.fillMaxHeight().weight(lCount / total).background(palette.learn))
                            if (nCount > 0) Box(Modifier.fillMaxHeight().weight(nCount / total).background(palette.surfaceSubtle))
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            LegendDot("掌握 $mCount", palette.ok)
                            LegendDot("复习 $rCount", palette.review)
                            LegendDot("初学 $lCount", palette.learn)
                            LegendDot("未学 $nCount", palette.muted)
                        }
                    }
                }
            }
        }

        // Single Consolidated Tabbed Insights Card (Forecast | Heatmap | Badges)
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = palette.surface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.surfaceSubtle)
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        InsightTab.entries.forEach { tab ->
                            val sel = tab == insightTab
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (sel) palette.surface else Color.Transparent)
                                    .clickable { insightTab = tab }
                                    .padding(vertical = 7.dp),
                            ) {
                                Text(
                                    text = tab.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                    color = if (sel) palette.text else palette.muted,
                                )
                            }
                        }
                    }

                    when (insightTab) {
                        InsightTab.FORECAST -> {
                            val maxForecast = max(1, forecast.maxOfOrNull { it.count } ?: 1)
                            Row(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 104.dp),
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
                                                .fillMaxWidth(0.55f)
                                                .height((56f * frac).dp.coerceAtLeast(5.dp))
                                                .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                                .background(if (idx == 0) palette.review else palette.learn.copy(alpha = 0.6f)),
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
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("近 7 日记忆率 ${accuracy.ratePct ?: 0}%", style = MaterialTheme.typography.labelMedium, color = palette.ok, fontWeight = FontWeight.SemiBold)
                                    Text("记得 ${accuracy.known} · 模糊 ${accuracy.fuzzy} · 忘 ${accuracy.forgot}", style = MaterialTheme.typography.labelSmall, color = palette.muted)
                                }
                            }
                        }

                        InsightTab.HEATMAP -> {
                            val activeCell = heatmap.getOrNull(selectedHeatIdx)
                            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                for (row in 0 until 3) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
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
                                                    .aspectRatio(1.2f)
                                                    .clip(RoundedCornerShape(5.dp))
                                                    .background(cellColor)
                                                    .then(if (isSelected) Modifier.border(1.5.dp, palette.text, RoundedCornerShape(5.dp)) else Modifier)
                                                    .clickable { selectedHeatIdx = idx },
                                            )
                                        }
                                    }
                                }
                            }
                            if (activeCell != null) {
                                Text(
                                    text = "${activeCell.date}  ·  新学 ${activeCell.newLearned}  ·  复习 ${activeCell.reviewed}  ·  ${activeCell.studySeconds / 60}分钟",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.muted,
                                )
                            }
                        }

                        InsightTab.BADGES -> {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                achievements.chunked(2).forEach { pair ->
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        pair.forEach { badge ->
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = if (badge.unlocked) palette.okSoft else palette.surfaceSubtle,
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    Text(
                                                        text = badge.title,
                                                        style = MaterialTheme.typography.labelLarge,
                                                        color = if (badge.unlocked) palette.ok else palette.text,
                                                        maxLines = 1,
                                                    )
                                                    Text(badge.progressText, style = MaterialTheme.typography.labelSmall, color = palette.muted)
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
        }
    }
}

@Composable
private fun CompactMetric(
    label: String,
    value: String,
    color: Color,
    onClick: (() -> Unit)? = null,
) {
    val palette = WordAppTheme.palette
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = if (onClick != null) Modifier.clickable { onClick() }.padding(horizontal = 6.dp) else Modifier.padding(horizontal = 6.dp),
    ) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = color)
        Text(label, style = MaterialTheme.typography.labelSmall, color = palette.muted)
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    val palette = WordAppTheme.palette
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(color))
        Text(label, style = MaterialTheme.typography.labelSmall, color = palette.muted)
    }
}
