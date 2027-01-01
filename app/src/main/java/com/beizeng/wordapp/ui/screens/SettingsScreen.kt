package com.beizeng.wordapp.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import com.beizeng.wordapp.audio.SpeechEngine
import com.beizeng.wordapp.core.DateUtil
import com.beizeng.wordapp.core.SrsEngine
import com.beizeng.wordapp.core.WordbookParser
import com.beizeng.wordapp.model.*
import com.beizeng.wordapp.ui.MainUiState
import com.beizeng.wordapp.ui.theme.WordAppTheme
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    state: MainUiState,
    speechEngine: SpeechEngine,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onExportBackupJson: suspend () -> String,
    onRestoreBackupJson: (String) -> Unit,
    onShowToast: (String) -> Unit,
) {
    val palette = WordAppTheme.palette
    val s = state.settings
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pendingBackupText by remember { mutableStateOf<String?>(null) }

    val exportBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val payload = pendingBackupText
        if (uri != null && payload != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            }.onSuccess { onShowToast("全量 JSON 备份已保存（与网页版互通）") }
                .onFailure { onShowToast("导出失败：${it.message}") }
        }
        pendingBackupText = null
    }

    val restoreBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()?.let { bytes ->
                onRestoreBackupJson(WordbookParser.decodeSmart(bytes))
            }
        }
    }

    val intervalPreview = remember(s.intervalMultiplier) {
        SrsEngine.getIntervalSequencePreview(s.intervalMultiplier, 7).joinToString(" → ") + " 天"
    }
    val learnGapPreview = remember(s.learnRepeats, s.intervalMultiplier) {
        val gaps = SrsEngine.getLearnGapPreview(s.learnRepeats, s.intervalMultiplier)
        if (gaps.isEmpty()) "认出 1 遍即完成" else gaps.joinToString(" → ") { "+${it}词" }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text("设置与语音中心", style = MaterialTheme.typography.headlineSmall, color = palette.text)
        }

        // 1. Offline Neural IPA Voice & Bluetooth Anti-Clipping
        item {
            SettingsCard(title = "离线 IPA 神经语音 & 蓝牙防吞音", icon = Icons.Rounded.GraphicEq) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (state.speechStatus.neuralReady) palette.okSoft else palette.warnSoft,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = state.speechStatus.activeEngineLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (state.speechStatus.neuralReady) palette.ok else palette.warn,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = if (state.speechStatus.bluetoothConnected) {
                                "已检测到蓝牙音频输出设备 · 无声保活与起播缓冲已就绪"
                            } else {
                                "当前使用本机扬声器 · 连接蓝牙耳机后将自动启用防吞音保活"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.muted,
                        )
                    }
                }

                SettingsSwitchRow(
                    title = "优先使用内置离线 IPA 神经人声",
                    subtitle = "直接按音标合成自然美式发音，彻底消除 to / a 前缀",
                    checked = s.useNeuralVoice,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(useNeuralVoice = checked) } },
                )

                // Live Heteronym Audition Panel!
                Text("现场试听对比（纯音标直出，无任何 to / a）：", style = MaterialTheme.typography.labelMedium, color = palette.muted)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = {
                            speechEngine.speakPronunciation(
                                "record",
                                PronunciationEntry("n.", "/ˈrekərd/", "/ˈrekərd/", "/ˈrekɔːd/")
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    ) {
                        Text("n. /ˈrekərd/", style = MaterialTheme.typography.labelMedium)
                    }
                    FilledTonalButton(
                        onClick = {
                            speechEngine.speakPronunciation(
                                "record",
                                PronunciationEntry("v.", "/rɪˈkɔːrd/", "/rɪˈkɔːrd/", "/rɪˈkɔːd/")
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    ) {
                        Text("v. /rɪˈkɔːrd/", style = MaterialTheme.typography.labelMedium)
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            speechEngine.speakPronunciation(
                                "versatile",
                                PronunciationEntry("adj.", "/ˈvɜːrsətl/", "/ˈvɜːrsətl/", "/ˈvɜːsətaɪl/"),
                                slow = true,
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("慢读试听")
                    }
                    OutlinedButton(
                        onClick = {
                            speechEngine.speakSentence("They broke the world record and will record a new album.")
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("整句试听")
                    }
                }

                HorizontalDivider(color = palette.border)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("默认音标显示", style = MaterialTheme.typography.bodyMedium, color = palette.text)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = s.speechLang == "en-US",
                            onClick = { onUpdateSettings { it.copy(speechLang = "en-US") } },
                            label = { Text("美式 US") },
                        )
                        FilterChip(
                            selected = s.speechLang == "en-GB",
                            onClick = { onUpdateSettings { it.copy(speechLang = "en-GB") } },
                            label = { Text("英式 UK") },
                        )
                    }
                }

                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("朗读语速", style = MaterialTheme.typography.bodyMedium, color = palette.text)
                        Text("${(s.speechRate * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge, color = palette.learn)
                    }
                    Slider(
                        value = s.speechRate,
                        onValueChange = { v -> onUpdateSettings { it.copy(speechRate = (v * 20).roundToInt() / 20f) } },
                        valueRange = 0.7f..1.3f,
                    )
                }

                SettingsSwitchRow(
                    title = "蓝牙耳机无声保活防吞音",
                    subtitle = "原生 AudioTrack -90dBFS 静音链路，90秒无操作自动休眠省电",
                    checked = s.bluetoothKeepAlive,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(bluetoothKeepAlive = checked) } },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("蓝牙冷起播缓冲", style = MaterialTheme.typography.bodyMedium, color = palette.text)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0, 250, 300, 500).forEach { ms ->
                            FilterChip(
                                selected = s.bluetoothPreRollMs == ms,
                                onClick = { onUpdateSettings { it.copy(bluetoothPreRollMs = ms) } },
                                label = { Text("${ms}ms") },
                            )
                        }
                    }
                }

                SettingsSwitchRow(
                    title = "翻卡/切词自动发音",
                    subtitle = "出现新单词时自动播放第一条读音",
                    checked = s.autoSpeak,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(autoSpeak = checked) } },
                )

                SettingsSwitchRow(
                    title = "轻触反馈音效",
                    subtitle = "答对、翻卡与完成本组时播放柔和提示音",
                    checked = s.soundEffects,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(soundEffects = checked) } },
                )
            }
        }

        // 2. Spaced Repetition & Study Goals
        item {
            SettingsCard(title = "记忆算法与学习目标", icon = Icons.Rounded.Tune) {
                ChipSelectorRow(
                    label = "每日新词目标",
                    options = listOf(10, 15, 20, 30, 50).map { it to "${it}词" },
                    selected = s.dailyNewLimit,
                    onSelect = { v -> onUpdateSettings { it.copy(dailyNewLimit = v) } },
                )
                ChipSelectorRow(
                    label = "每日复习上限",
                    options = listOf(50, 100, 150, 200).map { it to "${it}次" },
                    selected = s.dailyReviewLimit,
                    onSelect = { v -> onUpdateSettings { it.copy(dailyReviewLimit = v) } },
                )
                ChipSelectorRow(
                    label = "复习间隔倍增系数",
                    options = listOf(1.3, 1.5, 1.8, 2.0).map { it to "×$it" },
                    selected = s.intervalMultiplier,
                    onSelect = { v -> onUpdateSettings { it.copy(intervalMultiplier = v) } },
                )
                Text("当前复习间隔序列：$intervalPreview", style = MaterialTheme.typography.labelSmall, color = palette.review)

                ChipSelectorRow(
                    label = "新词轮内巩固遍数",
                    options = listOf(2, 3, 4).map { it to "${it}遍" },
                    selected = s.learnRepeats,
                    onSelect = { v -> onUpdateSettings { it.copy(learnRepeats = v) } },
                )
                Text("当前轮内递增穿插间隔：$learnGapPreview", style = MaterialTheme.typography.labelSmall, color = palette.learn)

                ChipSelectorRow(
                    label = "已掌握判定阈值",
                    options = listOf(12, 18, 25, 30).map { it to "${it}天" },
                    selected = s.masteryThresholdDays,
                    onSelect = { v -> onUpdateSettings { it.copy(masteryThresholdDays = v) } },
                )

                ChipSelectorRow(
                    label = "新词学习顺序",
                    options = LearnOrder.entries.map { it.id to it.label },
                    selected = s.learnOrder,
                    onSelect = { v -> onUpdateSettings { it.copy(learnOrder = v) } },
                )

                ChipSelectorRow(
                    label = "复习出词顺序",
                    options = ReviewOrder.entries.map { it.id to it.label },
                    selected = s.reviewOrder,
                    onSelect = { v -> onUpdateSettings { it.copy(reviewOrder = v) } },
                )
            }
        }

        // 3. Appearance & Reading
        item {
            SettingsCard(title = "主题外观与阅读排版", icon = Icons.Rounded.AutoStories) {
                ChipSelectorRow(
                    label = "界面主题",
                    options = ThemePreset.entries.map { it.id to it.label },
                    selected = s.theme,
                    onSelect = { v -> onUpdateSettings { it.copy(theme = v) } },
                )
                ChipSelectorRow(
                    label = "字号缩放",
                    options = FontScale.entries.map { it.id to it.label },
                    selected = s.fontScale,
                    onSelect = { v -> onUpdateSettings { it.copy(fontScale = v) } },
                )
                SettingsSwitchRow(
                    title = "优先展示中文释义",
                    subtitle = "关闭后将把英英原版释义排在首位",
                    checked = s.showChineseFirst,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(showChineseFirst = checked) } },
                )
                SettingsSwitchRow(
                    title = "默认隐藏例句中文译文",
                    subtitle = "阅读英文例句时先自主理解，点击可随时展开译文",
                    checked = s.hideExampleZhByDefault,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(hideExampleZhByDefault = checked) } },
                )
            }
        }

        // 4. Local Backup & Cross-Platform Migration
        item {
            SettingsCard(title = "离线数据备份与跨端互通", icon = Icons.Rounded.FileDownload) {
                Text(
                    text = "本应用无任何联网权限（不请求 INTERNET），全部词书、笔记与打卡历史仅保存在你的手机本地 Room 数据库中。备份文件与桌面 Web 版完全兼容。",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.muted,
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            scope.launch {
                                pendingBackupText = onExportBackupJson()
                                exportBackupLauncher.launch("倍增词典备份-${DateUtil.todayKey()}.json")
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("导出备份")
                    }
                    OutlinedButton(
                        onClick = { restoreBackupLauncher.launch(arrayOf("application/json", "*/*")) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("导入恢复")
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = WordAppTheme.palette
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(icon, contentDescription = null, tint = palette.learn, modifier = Modifier.size(20.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, color = palette.text)
            }
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = WordAppTheme.palette
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = palette.text)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = palette.muted)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun <T> ChipSelectorRow(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    val palette = WordAppTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = palette.text)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(options) { (value, text) ->
                FilterChip(
                    selected = value == selected,
                    onClick = { onSelect(value) },
                    label = { Text(text) },
                )
            }
        }
    }
}
