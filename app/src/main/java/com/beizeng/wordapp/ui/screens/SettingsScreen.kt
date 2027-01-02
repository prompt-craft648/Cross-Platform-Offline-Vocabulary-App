package com.beizeng.wordapp.ui.screens

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.beizeng.wordapp.audio.AudioOwner
import com.beizeng.wordapp.audio.SpeechEngine
import com.beizeng.wordapp.core.DateUtil
import com.beizeng.wordapp.core.SrsEngine
import com.beizeng.wordapp.core.WordbookParser
import com.beizeng.wordapp.model.*
import com.beizeng.wordapp.ui.MainUiState
import com.beizeng.wordapp.ui.theme.WordAppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private const val MAX_BACKUP_FILE_BYTES = 25 * 1024 * 1024 // 25 MB safety cap

@Composable
fun SettingsScreen(
    state: MainUiState,
    speechEngine: SpeechEngine,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onBuildBackupJson: suspend () -> String,
    onMarkBackupCompleted: () -> Unit,
    onInspectBackupJson: suspend (String) -> Result<BackupInspection>,
    onRestoreBackupJson: (String, (Boolean) -> Unit) -> Unit,
    onRetryNeuralSpeech: () -> Unit,
    onShowToast: (String) -> Unit,
) {
    val palette = WordAppTheme.palette
    val s = state.settings
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pendingBackupText by remember { mutableStateOf<String?>(null) }
    var pendingRestoreRaw by remember { mutableStateOf<String?>(null) }
    var pendingRestoreInfo by remember { mutableStateOf<BackupInspection?>(null) }
    var isRestoring by remember { mutableStateOf(false) }

    val exportBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val payload = pendingBackupText
        pendingBackupText = null
        if (uri != null && payload != null) {
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use {
                            it.write(payload.toByteArray(Charsets.UTF_8))
                        } ?: error("无法打开输出文件")
                    }
                }
                res.onSuccess {
                    // Only stamp lastBackupAt AFTER SAF file write actually succeeds (P0-01)!
                    onMarkBackupCompleted()
                    onShowToast("完整备份已保存（与网页版互通）")
                }.onFailure {
                    onShowToast("导出失败：${it.message}")
                }
            }
        }
    }

    val restoreBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val readResult = withContext(Dispatchers.IO) {
                    runCatching {
                        val reportedSize = runCatching {
                            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
                            } ?: -1L
                        }.getOrDefault(-1L)
                        if (reportedSize > MAX_BACKUP_FILE_BYTES) {
                            error("备份文件超过 25MB 限制")
                        }
                        val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                            val out = ByteArrayOutputStream()
                            val buf = ByteArray(8192)
                            var total = 0
                            while (true) {
                                val n = stream.read(buf)
                                if (n <= 0) break
                                total += n
                                if (total > MAX_BACKUP_FILE_BYTES) {
                                    error("备份文件超过 25MB 限制")
                                }
                                out.write(buf, 0, n)
                            }
                            out.toByteArray()
                        } ?: error("无法读取备份文件")
                        WordbookParser.decodeSmart(bytes)
                    }
                }
                val decoded = readResult.getOrElse { err ->
                    onShowToast(err.message ?: "无法读取备份文件")
                    return@launch
                }
                val inspected = onInspectBackupJson(decoded)
                inspected.onSuccess { info ->
                    pendingRestoreRaw = decoded
                    pendingRestoreInfo = info
                }.onFailure { err ->
                    onShowToast("恢复已拦截：${err.message ?: "不是有效的倍增词典备份"}")
                }
            }
        }
    }

    val intervalPreview = remember(s.intervalMultiplier) {
        SrsEngine.getIntervalSequencePreview(s.intervalMultiplier, 6).joinToString("→") + "天"
    }

    val lastBackupLabel = remember(s.lastBackupAt) {
        s.lastBackupAt?.let { ts ->
            runCatching {
                Instant.ofEpochMilli(ts)
                    .atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
            }.getOrNull()
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Text("设置", style = MaterialTheme.typography.headlineSmall, color = palette.text)
        }

        // Section 1: Pure Offline IPA Neural Voice & Bluetooth (P0-09: ZERO system TTS toggle!)
        item {
            SettingsGroup(title = "纯离线 IPA 神经语音与蓝牙") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = state.speechStatus.activeEngineLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = when {
                                state.speechStatus.neuralReady -> palette.ok
                                state.speechStatus.neuralLoading -> palette.learn
                                else -> palette.danger
                            },
                        )
                        Text(
                            text = state.speechStatus.errorMessage
                                ?: if (state.speechStatus.bluetoothConnected) "已连接蓝牙 · 自动无声保活防吞音"
                                else "22kHz Piper VITS 音标直出 · 零联网 · 零 to/a 拼接",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state.speechStatus.errorMessage != null) palette.danger else palette.muted,
                        )
                    }
                    when {
                        state.speechStatus.neuralLoading -> {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = palette.learn,
                            )
                        }
                        !state.speechStatus.neuralReady -> {
                            FilledTonalButton(
                                onClick = onRetryNeuralSpeech,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text("重试")
                            }
                        }
                        else -> {
                            Icon(
                                Icons.Rounded.Verified,
                                contentDescription = "离线语音就绪",
                                tint = palette.ok,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                // Compact 4-button Audition Strip
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AuditionChip("n. record", Modifier.weight(1f)) {
                        speechEngine.speakPronunciation(
                            word = "record",
                            pron = PronunciationEntry("n.", "/ˈrekərd/", "/ˈrekərd/", "/ˈrekɔːd/"),
                            owner = AudioOwner.PREVIEW,
                        )
                    }
                    AuditionChip("v. record", Modifier.weight(1f)) {
                        speechEngine.speakPronunciation(
                            word = "record",
                            pron = PronunciationEntry("v.", "/rɪˈkɔːrd/", "/rɪˈkɔːrd/", "/rɪˈkɔːd/"),
                            owner = AudioOwner.PREVIEW,
                        )
                    }
                    AuditionChip("慢读", Modifier.weight(0.75f)) {
                        speechEngine.speakPronunciation(
                            word = "versatile",
                            pron = PronunciationEntry("adj.", "/ˈvɜːrsətl/", "/ˈvɜːrsətl/", "/ˈvɜːsətaɪl/"),
                            slow = true,
                            owner = AudioOwner.PREVIEW,
                        )
                    }
                    AuditionChip("例句", Modifier.weight(0.75f)) {
                        speechEngine.speakSentence(
                            sentence = "They broke the world record and will record a new album.",
                            owner = AudioOwner.PREVIEW,
                        )
                    }
                }

                GroupDivider()

                DropdownSettingRow(
                    title = "默认音标显示",
                    subtitle = if (s.speechLang == "en-GB") "当前离线声线为美式模型，将按英式音标近似合成" else null,
                    currentLabel = if (s.speechLang == "en-GB") "英式 UK" else "美式 US",
                    options = listOf(
                        "en-US" to "美式 US（原生美音）",
                        "en-GB" to "英式 UK（英式音标 · 美音近似）",
                    ),
                    onSelect = { v -> onUpdateSettings { it.copy(speechLang = v) } },
                )

                GroupDivider()

                var draftRate by remember(s.speechRate) { mutableFloatStateOf(s.speechRate) }
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("朗读语速", style = MaterialTheme.typography.bodyMedium, color = palette.text)
                        Text("${(draftRate * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge, color = palette.learn)
                    }
                    Slider(
                        value = draftRate,
                        onValueChange = { v -> draftRate = (v * 20).roundToInt() / 20f },
                        onValueChangeFinished = {
                            if (draftRate != s.speechRate) {
                                onUpdateSettings { it.copy(speechRate = draftRate) }
                            }
                        },
                        valueRange = 0.7f..1.3f,
                    )
                }

                GroupDivider()

                SwitchSettingRow(
                    title = "蓝牙耳机无声保活防吞音",
                    checked = s.bluetoothKeepAlive,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(bluetoothKeepAlive = v) } },
                )

                GroupDivider()

                DropdownSettingRow(
                    title = "蓝牙冷起播缓冲",
                    currentLabel = "${s.bluetoothPreRollMs} ms",
                    options = listOf(0, 250, 300, 500).map { it to "$it ms" },
                    onSelect = { v -> onUpdateSettings { it.copy(bluetoothPreRollMs = v) } },
                )

                GroupDivider()

                SwitchSettingRow(
                    title = "翻卡/切词自动发音",
                    checked = s.autoSpeak,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(autoSpeak = v) } },
                )

                GroupDivider()

                SwitchSettingRow(
                    title = "轻触反馈音效",
                    checked = s.soundEffects,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(soundEffects = v) } },
                )
            }
        }

        // Section 2: Learning & SRS Algorithm
        item {
            SettingsGroup(title = "记忆算法与计划") {
                DropdownSettingRow(
                    title = "每日新词目标",
                    currentLabel = "${s.dailyNewLimit} 词",
                    options = listOf(10, 15, 20, 30, 50).map { it to "$it 词" },
                    onSelect = { v -> onUpdateSettings { it.copy(dailyNewLimit = v) } },
                )
                GroupDivider()
                DropdownSettingRow(
                    title = "每日复习上限",
                    currentLabel = "${s.dailyReviewLimit} 次",
                    options = listOf(50, 100, 150, 200).map { it to "$it 次" },
                    onSelect = { v -> onUpdateSettings { it.copy(dailyReviewLimit = v) } },
                )
                GroupDivider()
                DropdownSettingRow(
                    title = "复习间隔倍增系数",
                    subtitle = intervalPreview,
                    currentLabel = "×${s.intervalMultiplier}",
                    options = listOf(1.3, 1.5, 1.8, 2.0).map { it to "×$it" },
                    onSelect = { v -> onUpdateSettings { it.copy(intervalMultiplier = v) } },
                )
                GroupDivider()
                DropdownSettingRow(
                    title = "新词轮内巩固遍数",
                    currentLabel = "${s.learnRepeats} 遍",
                    options = listOf(2, 3, 4).map { it to "$it 遍" },
                    onSelect = { v -> onUpdateSettings { it.copy(learnRepeats = v) } },
                )
                GroupDivider()
                DropdownSettingRow(
                    title = "已掌握阈值",
                    currentLabel = "${s.masteryThresholdDays} 天",
                    options = listOf(12, 18, 25, 30).map { it to "$it 天" },
                    onSelect = { v -> onUpdateSettings { it.copy(masteryThresholdDays = v) } },
                )
                GroupDivider()
                DropdownSettingRow(
                    title = "新词学习顺序",
                    currentLabel = LearnOrder.fromId(s.learnOrder).label,
                    options = LearnOrder.entries.map { it.id to it.label },
                    onSelect = { v -> onUpdateSettings { it.copy(learnOrder = v) } },
                )
                GroupDivider()
                DropdownSettingRow(
                    title = "复习出词顺序",
                    currentLabel = ReviewOrder.fromId(s.reviewOrder).label,
                    options = ReviewOrder.entries.map { it.id to it.label },
                    onSelect = { v -> onUpdateSettings { it.copy(reviewOrder = v) } },
                )
            }
        }

        // Section 3: Theme & Typography
        item {
            SettingsGroup(title = "外观与阅读") {
                DropdownSettingRow(
                    title = "界面主题",
                    currentLabel = ThemePreset.fromId(s.theme).label,
                    options = ThemePreset.entries.map { it.id to it.label },
                    onSelect = { v -> onUpdateSettings { it.copy(theme = v) } },
                )
                GroupDivider()
                DropdownSettingRow(
                    title = "字号缩放",
                    currentLabel = FontScale.fromId(s.fontScale).label,
                    options = FontScale.entries.map { it.id to it.label },
                    onSelect = { v -> onUpdateSettings { it.copy(fontScale = v) } },
                )
                GroupDivider()
                SwitchSettingRow(
                    title = "优先展示中文释义",
                    checked = s.showChineseFirst,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(showChineseFirst = v) } },
                )
                GroupDivider()
                SwitchSettingRow(
                    title = "默认隐藏例句中文译文",
                    checked = s.hideExampleZhByDefault,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(hideExampleZhByDefault = v) } },
                )
            }
        }

        // Section 4: Local Offline Backup
        item {
            SettingsGroup(title = "本地离线数据（无联网权限 · 兼容网页版）") {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (lastBackupLabel != null) "上次备份：$lastBackupLabel" else "尚未导出本地备份（建议定期备份）",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FilledTonalButton(
                            onClick = {
                                scope.launch {
                                    pendingBackupText = onBuildBackupJson()
                                    exportBackupLauncher.launch("倍增词典备份-${DateUtil.todayKey()}.json")
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("导出备份")
                        }
                        OutlinedButton(
                            onClick = { restoreBackupLauncher.launch(arrayOf("application/json", "*/*")) },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("恢复备份")
                        }
                    }
                }
            }
        }
    }

    // Explicit secondary confirmation before destructive backup overwrite (P0-01)
    val info = pendingRestoreInfo
    val rawToRestore = pendingRestoreRaw
    if (info != null && rawToRestore != null) {
        val exportedLabel = remember(info.exportedAt) {
            if (info.exportedAt > 0L) {
                runCatching {
                    Instant.ofEpochMilli(info.exportedAt)
                        .atZone(ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                }.getOrNull()
            } else null
        }
        val shrunkWarning = info.wordCount < state.totalWordCount
        AlertDialog(
            onDismissRequest = {
                if (!isRestoring) {
                    pendingRestoreInfo = null
                    pendingRestoreRaw = null
                }
            },
            title = { Text("确认覆盖本地词库？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "当前本地共有 ${state.books.size} 本词书、${state.totalWordCount} 个单词。\n" +
                            "恢复后将完全替换为备份中的 ${info.bookCount} 本词书、${info.wordCount} 个单词、${info.logCount} 天学习记录" +
                            (exportedLabel?.let { "（备份时间：$it）" } ?: "") + "。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (shrunkWarning) {
                        Text(
                            text = "注意：备份中的单词数少于当前本地词库（将减少 ${state.totalWordCount - info.wordCount} 词），建议先导出当前数据以防丢失。",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.danger,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !isRestoring,
                    colors = ButtonDefaults.buttonColors(containerColor = palette.danger),
                    onClick = {
                        isRestoring = true
                        onRestoreBackupJson(rawToRestore) { ok ->
                            isRestoring = false
                            if (ok) {
                                pendingRestoreInfo = null
                                pendingRestoreRaw = null
                            }
                        }
                    },
                ) {
                    Text(if (isRestoring) "正在恢复..." else "确认覆盖恢复")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isRestoring,
                    onClick = {
                        pendingRestoreInfo = null
                        pendingRestoreRaw = null
                    },
                ) { Text("取消") }
            },
        )
    }
}

@Composable
private fun SettingsGroup(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = WordAppTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = palette.muted,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = palette.surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
private fun GroupDivider() {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = WordAppTheme.palette.border.copy(alpha = 0.65f),
        modifier = Modifier.padding(horizontal = 14.dp),
    )
}

@Composable
private fun SwitchSettingRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = WordAppTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, color = palette.text)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun <T> DropdownSettingRow(
    title: String,
    currentLabel: String,
    options: List<Pair<T, String>>,
    subtitle: String? = null,
    onSelect: (T) -> Unit,
) {
    val palette = WordAppTheme.palette
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = true }
                .padding(horizontal = 14.dp, vertical = 13.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, color = palette.text)
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, style = MaterialTheme.typography.labelSmall, color = palette.muted)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(currentLabel, style = MaterialTheme.typography.labelLarge, color = palette.learn)
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = palette.muted, modifier = Modifier.size(18.dp))
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (value, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        expanded = false
                        onSelect(value)
                    },
                )
            }
        }
    }
}

@Composable
private fun AuditionChip(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = WordAppTheme.palette
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = palette.learnSoft,
        modifier = modifier.clickable { onClick() },
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = palette.learn, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
