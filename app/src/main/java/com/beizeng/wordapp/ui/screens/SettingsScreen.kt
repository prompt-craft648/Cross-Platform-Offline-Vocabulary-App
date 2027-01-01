package com.beizeng.wordapp.ui.screens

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
            }.onSuccess { onShowToast("完整备份已保存（与网页版互通）") }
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
        SrsEngine.getIntervalSequencePreview(s.intervalMultiplier, 6).joinToString("→") + "天"
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Text("设置", style = MaterialTheme.typography.headlineSmall, color = palette.text)
        }

        // Section 1: Offline Neural Voice & Bluetooth
        item {
            SettingsGroup(title = "语音与蓝牙") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (state.speechStatus.neuralReady) "离线 IPA 神经人声就绪" else "正在初始化离线人声...",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (state.speechStatus.neuralReady) palette.ok else palette.warn,
                        )
                        Text(
                            text = if (state.speechStatus.bluetoothConnected) "已连接蓝牙 · 自动防吞音" else "22kHz 音标直出 · 零 to/a",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.muted,
                        )
                    }
                    Switch(
                        checked = s.useNeuralVoice,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(useNeuralVoice = v) } },
                    )
                }

                // Compact 4-button Audition Strip
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AuditionChip("n. record", Modifier.weight(1f)) {
                        speechEngine.speakPronunciation("record", PronunciationEntry("n.", "/ˈrekərd/", "/ˈrekərd/", "/ˈrekɔːd/"))
                    }
                    AuditionChip("v. record", Modifier.weight(1f)) {
                        speechEngine.speakPronunciation("record", PronunciationEntry("v.", "/rɪˈkɔːrd/", "/rɪˈkɔːrd/", "/rɪˈkɔːd/"))
                    }
                    AuditionChip("慢读", Modifier.weight(0.75f)) {
                        speechEngine.speakPronunciation("versatile", PronunciationEntry("adj.", "/ˈvɜːrsətl/", "/ˈvɜːrsətl/", "/ˈvɜːsətaɪl/"), slow = true)
                    }
                    AuditionChip("例句", Modifier.weight(0.75f)) {
                        speechEngine.speakSentence("They broke the world record and will record a new album.")
                    }
                }

                GroupDivider()

                DropdownSettingRow(
                    title = "默认音标显示",
                    currentLabel = if (s.speechLang == "en-GB") "英式 UK" else "美式 US",
                    options = listOf("en-US" to "美式 US", "en-GB" to "英式 UK"),
                    onSelect = { v -> onUpdateSettings { it.copy(speechLang = v) } },
                )

                GroupDivider()

                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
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

        // Section 2: Learning & SRS Algorithm (Clean iOS-style Rows!)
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
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FilledTonalButton(
                        onClick = {
                            scope.launch {
                                pendingBackupText = onExportBackupJson()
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
