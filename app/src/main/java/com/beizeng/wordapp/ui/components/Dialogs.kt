package com.beizeng.wordapp.ui.components

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.beizeng.wordapp.audio.AudioOwner
import com.beizeng.wordapp.audio.SpeechEngine
import com.beizeng.wordapp.audio.WalkmanController
import com.beizeng.wordapp.core.SrsEngine
import com.beizeng.wordapp.core.WordbookParser
import com.beizeng.wordapp.model.*
import com.beizeng.wordapp.ui.theme.WordAppTheme
import java.io.ByteArrayOutputStream

private const val MAX_IMPORT_BACKUP_BYTES = 25 * 1024 * 1024 // 25 MB safety cap

private fun readUriBoundedBytes(context: Context, uri: Uri, maxBytes: Int = MAX_IMPORT_BACKUP_BYTES): Result<ByteArray> =
    runCatching {
        val reportedSize = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
            } ?: -1L
        }.getOrDefault(-1L)
        if (reportedSize > maxBytes) {
            error("备份文件超过 ${maxBytes / (1024 * 1024)}MB 限制")
        }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = stream.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) {
                    error("备份文件超过 ${maxBytes / (1024 * 1024)}MB 限制")
                }
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } ?: error("无法读取备份文件")
    }

@Composable
fun WordEditDialog(
    initialCard: WordCard?,
    speechLang: String,
    onDismiss: () -> Unit,
    onSave: (ParsedWordEntry, String) -> Unit,
) {
    val palette = WordAppTheme.palette
    val cardKey = initialCard?.id
    val initialPhoneticFormatted = remember(cardKey, speechLang) {
        initialCard?.formattedPhonetics(speechLang, "; ").orEmpty()
    }
    var word by remember(cardKey) { mutableStateOf(initialCard?.word.orEmpty()) }
    var phoneticText by remember(cardKey, speechLang) { mutableStateOf(initialPhoneticFormatted) }
    var meaning by remember(cardKey) { mutableStateOf(initialCard?.meaning.orEmpty()) }
    var englishMeaning by remember(cardKey) { mutableStateOf(initialCard?.englishMeaning.orEmpty()) }
    val firstEx = remember(cardKey) { initialCard?.effectiveExamples()?.firstOrNull() }
    var exampleEn by remember(cardKey) { mutableStateOf(firstEx?.en.orEmpty()) }
    var exampleZh by remember(cardKey) { mutableStateOf(firstEx?.zh.orEmpty()) }
    var wordFormsText by remember(cardKey) {
        mutableStateOf(initialCard?.wordForms?.joinToString("; ") { "${it.label}:${it.form}" }.orEmpty())
    }
    var collocationsText by remember(cardKey) {
        mutableStateOf(initialCard?.collocations?.joinToString("; ") { if (it.meaning.isNotBlank()) "${it.phrase}=${it.meaning}" else it.phrase }.orEmpty())
    }
    var note by remember(cardKey) { mutableStateOf(initialCard?.note.orEmpty()) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = palette.surface,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier
                .systemBarsPadding()
                .imePadding()
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.86f),
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (initialCard == null) "手动添加单词" else "编辑单词卡片",
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.text,
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭")
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = word,
                        onValueChange = { word = it },
                        label = { Text("单词 *") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                    OutlinedTextField(
                        value = phoneticText,
                        onValueChange = { phoneticText = it },
                        label = { Text("音标（支持多读音分号分隔，如 n. /ˈrekərd/; v. /rɪˈkɔːrd/）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                    OutlinedTextField(
                        value = meaning,
                        onValueChange = { meaning = it },
                        label = { Text("中文释义 *") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                    OutlinedTextField(
                        value = englishMeaning,
                        onValueChange = { englishMeaning = it },
                        label = { Text("英英释义（选填）") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                    OutlinedTextField(
                        value = exampleEn,
                        onValueChange = { exampleEn = it },
                        label = { Text("英文例句（选填）") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                    OutlinedTextField(
                        value = exampleZh,
                        onValueChange = { exampleZh = it },
                        label = { Text("例句中文翻译（选填）") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                    OutlinedTextField(
                        value = wordFormsText,
                        onValueChange = { wordFormsText = it },
                        label = { Text("词形变化（如 过去式:recorded; 复数:records）") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                    OutlinedTextField(
                        value = collocationsText,
                        onValueChange = { collocationsText = it },
                        label = { Text("高频搭配（如 break a record=打破纪录）") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("个人记忆笔记（选填）") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text("取消") }
                    Button(
                        enabled = word.isNotBlank() && meaning.isNotBlank(),
                        onClick = {
                            // P0-07A: Preserve original dual US/UK pronunciations intact if phonetic text was not modified!
                            val trimmedPhonetic = phoneticText.trim()
                            val prons = when {
                                initialCard != null && trimmedPhonetic == initialPhoneticFormatted.trim() ->
                                    initialCard.pronunciations
                                trimmedPhonetic.isNotBlank() -> {
                                    val parsed = WordbookParser.parsePronunciationsString(trimmedPhonetic)
                                    val prev = initialCard?.pronunciations.orEmpty()
                                    parsed.mapIndexed { idx, p ->
                                        val old = prev.getOrNull(idx)
                                        if (speechLang == "en-GB") {
                                            p.copy(
                                                phoneticUS = old?.phoneticUS,
                                                phoneticUK = p.phonetic,
                                            )
                                        } else {
                                            p.copy(
                                                phoneticUS = p.phonetic,
                                                phoneticUK = old?.phoneticUK,
                                            )
                                        }
                                    }
                                }
                                else -> emptyList()
                            }
                            val examples = buildList {
                                if (exampleEn.isNotBlank()) add(ExampleSentence(exampleEn.trim(), exampleZh.trim()))
                                initialCard?.effectiveExamples()?.drop(1)?.let { addAll(it) }
                            }
                            val entry = ParsedWordEntry(
                                word = word.trim(),
                                phonetic = prons.firstOrNull()?.phonetic ?: trimmedPhonetic,
                                meaning = meaning.trim(),
                                example = exampleEn.trim(),
                                pronunciations = prons,
                                englishMeaning = englishMeaning.trim(),
                                examples = examples,
                                wordForms = if (wordFormsText.isNotBlank()) WordbookParser.parseWordFormsString(wordFormsText) else emptyList(),
                                collocations = if (collocationsText.isNotBlank()) WordbookParser.parseCollocationsString(collocationsText) else emptyList(),
                                derivatives = initialCard?.derivatives ?: emptyList(),
                                synonyms = initialCard?.synonyms ?: emptyList(),
                                note = note.trim(),
                            )
                            onSave(entry, note.trim())
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1.4f),
                    ) { Text("保存单词") }
                }
            }
        }
    }
}

@Composable
fun QuickSearchDialog(
    books: List<WordBook>,
    settings: AppSettings,
    speechEngine: SpeechEngine,
    onSearch: suspend (String) -> List<WordCard>,
    onLookupRelatedWord: suspend (String) -> WordCard?,
    onScheduleReview: (WordCard) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = WordAppTheme.palette
    var query by remember { mutableStateOf("") }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<List<WordCard>>(emptyList()) }
    var searching by remember { mutableStateOf(true) }
    var detailJumpCard by remember { mutableStateOf<WordCard?>(null) }
    val bookNameMap = remember(books) { books.associate { it.id to it.name } }

    LaunchedEffect(query) {
        searching = true
        if (query.isNotBlank()) delay(110L)
        results = onSearch(query)
        searching = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = palette.surface,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier
                .systemBarsPadding()
                .imePadding()
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.84f),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("离线全局查词（英文 / 中文 / 笔记）") },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Rounded.Clear, contentDescription = "清除")
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭")
                    }
                }

                Spacer(Modifier.height(10.dp))
                if (searching) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = palette.learn,
                        )
                        Text(
                            text = "正在离线检索...",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.muted,
                        )
                    }
                } else {
                    Text(
                        text = "共匹配 ${results.size} 条（全部离线本地检索）",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted,
                    )
                }
                Spacer(Modifier.height(8.dp))

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    items(results, key = { it.id }) { card ->
                        val isExp = expandedId == card.id
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.surfaceSubtle,
                            border = BorderStroke(1.dp, palette.border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { expandedId = if (isExp) null else card.id },
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = card.word,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontFamily = FontFamily.Serif,
                                            color = palette.text,
                                        )
                                        Text(
                                            text = card.meaning,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.muted,
                                            maxLines = if (isExp) 4 else 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(
                                            onClick = {
                                                speechEngine.speakPronunciation(
                                                    word = card.word,
                                                    pron = card.effectivePronunciations().firstOrNull(),
                                                    owner = AudioOwner.PREVIEW,
                                                )
                                            },
                                            modifier = Modifier.size(34.dp),
                                        ) {
                                            Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "发音", tint = palette.learn, modifier = Modifier.size(18.dp))
                                        }
                                        if (card.wordStatus != WordStatus.NEW) {
                                            TextButton(
                                                onClick = { onScheduleReview(card) },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                            ) {
                                                Text("今日复习", style = MaterialTheme.typography.labelMedium)
                                            }
                                        } else {
                                            Text(
                                                text = "未学",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.muted,
                                                modifier = Modifier.padding(horizontal = 8.dp),
                                            )
                                        }
                                    }
                                }

                                if (isExp) {
                                    HorizontalDivider(color = palette.border)
                                    Text(
                                        text = "所属词书：${bookNameMap[card.bookId] ?: "未知"} · ${formatCardStatusLabel(card)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.muted,
                                    )
                                    PhoneticPillsRow(
                                        card = card,
                                        speechEngine = speechEngine,
                                        speechLang = settings.speechLang,
                                        centered = false,
                                        audioOwner = AudioOwner.PREVIEW,
                                    )
                                    WordDetailsSection(
                                        card = card,
                                        settings = settings,
                                        speechEngine = speechEngine,
                                        onLookupRelatedWord = onLookupRelatedWord,
                                        onSelectRelatedWord = { detailJumpCard = it },
                                        compact = true,
                                        audioOwner = AudioOwner.PREVIEW,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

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
                        audioOwner = AudioOwner.PREVIEW,
                    )
                    Text(relCard.meaning, style = MaterialTheme.typography.bodyMedium)
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WalkmanSheet(
    books: List<WordBook>,
    settings: AppSettings,
    speechEngine: SpeechEngine,
    onLoadPlaylist: suspend (String) -> List<WordCard>,
    onDismiss: () -> Unit,
) {
    val palette = WordAppTheme.palette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by WalkmanController.state.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var sourceKey by remember { mutableStateOf("unmastered") }
    var loadingSource by remember { mutableStateOf(false) }
    var selectedSleepPreset by remember { mutableIntStateOf(0) }
    var userAdjustedRate by remember { mutableStateOf(false) }

    val activeBookName = books.firstOrNull { it.id == settings.activeBookId }?.name ?: "当前词书"

    fun applySource(key: String) {
        sourceKey = key
        loadingSource = true
        scope.launch {
            try {
                val title = when (key) {
                    "due" -> "今日到期复习"
                    "hard" -> "全部难词精听"
                    "book_all" -> "$activeBookName · 全部"
                    else -> "$activeBookName · 未掌握"
                }
                val list = onLoadPlaylist(key)
                val targetRate = if (userAdjustedRate || state.playlist.isNotEmpty()) state.rate else settings.speechRate
                WalkmanController.setPlaylist(title, list, targetRate)
            } finally {
                loadingSource = false
            }
        }
    }

    LaunchedEffect(Unit) {
        if (state.playlist.isEmpty()) {
            applySource("unmastered")
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surface,
        dragHandle = { BottomSheetDefaults.DragHandle(color = palette.border) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.Headphones, contentDescription = null, tint = palette.review, modifier = Modifier.size(20.dp))
                        Text("随身磨耳朵电台", style = MaterialTheme.typography.titleLarge, color = palette.text)
                    }
                    Text(
                        text = "${state.title} · 支持锁屏与蓝牙耳机线控",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted,
                    )
                }
                if (state.isPlaying) {
                    TextButton(onClick = { WalkmanController.stop(context) }) {
                        Text("停止后台", color = palette.danger)
                    }
                }
            }

            // Playlist Source Pills
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val sources = listOf(
                    "unmastered" to "未掌握",
                    "due" to "今日到期",
                    "hard" to "难词本",
                    "book_all" to "当前词书全部",
                )
                items(sources) { (key, label) ->
                    val sel = sourceKey == key
                    FilterChip(
                        selected = sel,
                        onClick = { applySource(key) },
                        label = { Text(label) },
                    )
                }
            }

            // Now Playing Card
            val card = state.currentCard
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = palette.surfaceSubtle,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (loadingSource) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(vertical = 12.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = palette.review,
                            )
                            Text("正在加载播单...", style = MaterialTheme.typography.bodyMedium, color = palette.muted)
                        }
                    } else if (card == null) {
                        Text("当前分类暂无可播放单词", style = MaterialTheme.typography.bodyMedium, color = palette.muted)
                    } else {
                        Text(
                            text = "${state.currentIndex + 1} / ${state.playlist.size} · ${state.stageLabel}",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.review,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = card.word,
                            style = MaterialTheme.typography.displaySmall,
                            color = palette.text,
                            textAlign = TextAlign.Center,
                        )
                        PhoneticPillsRow(
                            card = card,
                            speechEngine = speechEngine,
                            speechLang = settings.speechLang,
                            activePronIndex = state.activePronIndex,
                            showSlowButton = false,
                            audioOwner = AudioOwner.PREVIEW,
                        )
                        Text(
                            text = card.meaning,
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.text,
                            textAlign = TextAlign.Center,
                        )
                        val exs = card.effectiveExamples()
                        val curEx = exs.getOrNull(state.activeExampleIndex) ?: exs.firstOrNull()
                        if (curEx != null) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = palette.surface,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = curEx.en,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.text,
                                    )
                                    if (curEx.zh.isNotBlank()) {
                                        Text(
                                            text = curEx.zh,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.muted,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Transport Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = { WalkmanController.updateOptions(shuffle = !state.shuffle) },
                ) {
                    Icon(
                        Icons.Rounded.Shuffle,
                        contentDescription = "随机播放",
                        tint = if (state.shuffle) palette.review else palette.muted,
                    )
                }
                Spacer(Modifier.width(10.dp))
                FilledTonalIconButton(onClick = { WalkmanController.prev(context) }) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "上一词")
                }
                Spacer(Modifier.width(14.dp))
                FilledIconButton(
                    onClick = { WalkmanController.startOrToggle(context) },
                    modifier = Modifier.size(58.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = palette.review,
                        contentColor = palette.onReview,
                    ),
                ) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (state.isPlaying) "暂停" else "播放",
                        tint = palette.onReview,
                        modifier = Modifier.size(30.dp),
                    )
                }
                Spacer(Modifier.width(14.dp))
                FilledTonalIconButton(onClick = { WalkmanController.next(context) }) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "下一词")
                }
                Spacer(Modifier.width(10.dp))
                IconButton(
                    onClick = { WalkmanController.updateOptions(loop = !state.loop) },
                ) {
                    Icon(
                        Icons.Rounded.Repeat,
                        contentDescription = "列表循环",
                        tint = if (state.loop) palette.review else palette.muted,
                    )
                }
            }

            // Fine-grained Radio Controls
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.surfaceSubtle,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("每音标朗读次数", style = MaterialTheme.typography.labelLarge, color = palette.text)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(1, 2, 3).forEach { n ->
                                FilterChip(
                                    selected = state.wordRepeats == n,
                                    onClick = { WalkmanController.updateOptions(wordRepeats = n) },
                                    label = { Text("${n}遍") },
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("连读全部英文例句", style = MaterialTheme.typography.labelLarge, color = palette.text)
                        Switch(
                            checked = state.readExample,
                            onCheckedChange = { WalkmanController.updateOptions(readExample = it) },
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("先想后听（词后留白回忆再读例句）", style = MaterialTheme.typography.labelLarge, color = palette.text)
                        Switch(
                            checked = state.recallPauseBeforeExample,
                            onCheckedChange = { WalkmanController.updateOptions(recallPauseBeforeExample = it) },
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("语速", style = MaterialTheme.typography.labelLarge, color = palette.text)
                        Spacer(Modifier.width(8.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(0.75f to "0.75x", 0.9f to "0.9x", 1.0f to "1.0x", 1.15f to "1.15x").forEach { (r, lbl) ->
                                FilterChip(
                                    selected = kotlin.math.abs(state.rate - r) < 0.04f,
                                    onClick = {
                                        userAdjustedRate = true
                                        WalkmanController.updateOptions(rate = r)
                                    },
                                    label = { Text(lbl) },
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("词间停顿", style = MaterialTheme.typography.labelLarge, color = palette.text)
                        Spacer(Modifier.width(8.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(0.8f to "0.8s", 1.5f to "1.5s", 2.5f to "2.5s").forEach { (sec, lbl) ->
                                FilterChip(
                                    selected = kotlin.math.abs(state.pauseSec - sec) < 0.1f,
                                    onClick = { WalkmanController.updateOptions(pauseSec = sec) },
                                    label = { Text(lbl) },
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val remText = if (state.sleepRemainingSec > 0) {
                            "定时关闭 (${state.sleepRemainingSec / 60}m${state.sleepRemainingSec % 60}s)"
                        } else "定时休眠"
                        val activeSleepChip = if (state.sleepRemainingSec <= 0) {
                            0
                        } else {
                            selectedSleepPreset.takeIf { it > 0 } ?: when {
                                state.sleepRemainingSec <= 15 * 60 -> 15
                                state.sleepRemainingSec <= 30 * 60 -> 30
                                else -> 45
                            }
                        }
                        Text(remText, style = MaterialTheme.typography.labelLarge, color = palette.text)
                        Spacer(Modifier.width(8.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(0 to "关", 15 to "15m", 30 to "30m", 45 to "45m").forEach { (m, lbl) ->
                                FilterChip(
                                    selected = activeSleepChip == m,
                                    onClick = {
                                        selectedSleepPreset = m
                                        WalkmanController.updateOptions(sleepMinutes = m)
                                    },
                                    label = { Text(lbl) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ImportDialog(
    books: List<WordBook>,
    currentWordCount: Int,
    activeBookId: String?,
    onInspectBackup: suspend (String) -> Result<BackupInspection>,
    onImportWords: (targetBookId: String?, newBookName: String?, entries: List<ParsedWordEntry>, overwrite: Boolean, onDone: (Boolean) -> Unit) -> Unit,
    onRestoreBackup: (rawJson: String, onDone: (Boolean) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = WordAppTheme.palette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pastedText by remember { mutableStateOf("") }
    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var pickSeq by remember { mutableIntStateOf(0) }
    var backupRawText by remember { mutableStateOf<String?>(null) }
    var fileName by remember { mutableStateOf<String?>(null) }
    var isParsing by remember { mutableStateOf(false) }
    var isImporting by remember { mutableStateOf(false) }
    var parsed by remember { mutableStateOf<com.beizeng.wordapp.core.ParseResult?>(null) }
    var backupInspection by remember { mutableStateOf<BackupInspection?>(null) }
    var backupError by remember { mutableStateOf<String?>(null) }
    var looksLikeFullBackup by remember { mutableStateOf(false) }
    var confirmBackupReplace by remember { mutableStateOf(false) }

    var createNewBook by remember { mutableStateOf(true) }
    var selectedBookId by remember { mutableStateOf(activeBookId ?: books.firstOrNull()?.id) }
    var newBookName by remember { mutableStateOf("") }
    var overwriteDuplicates by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val resolvedName = withContext(Dispatchers.IO) {
                    var display: String? = null
                    runCatching {
                        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) display = c.getString(0)
                        }
                    }
                    display ?: uri.lastPathSegment?.substringAfterLast('/')
                }
                selectedUri = uri
                fileName = resolvedName
                createNewBook = true
                if (!resolvedName.isNullOrBlank()) {
                    newBookName = resolvedName.substringBeforeLast('.')
                }
                pickSeq++
            }
        }
    }

    // Stream large SAF files directly from InputStream without holding giant raw Strings in RAM (P1-11)!
    LaunchedEffect(selectedUri, pastedText, fileName, pickSeq) {
        val uri = selectedUri
        if (uri == null && pastedText.isBlank()) {
            looksLikeFullBackup = false
            backupRawText = null
            backupInspection = null
            backupError = null
            parsed = null
            isParsing = false
            return@LaunchedEffect
        }
        isParsing = true
        backupRawText = null
        backupInspection = null
        backupError = null

        try {
            if (uri != null) {
                val headProbe = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            val buf = ByteArray(16 * 1024)
                            val n = stream.read(buf).coerceAtLeast(0)
                            WordbookParser.decodeSmart(buf.copyOf(n), isTruncated = n == buf.size)
                        }.orEmpty()
                    }.getOrDefault("")
                }
                val headTrim = headProbe.removePrefix("\uFEFF").trimStart()
                val mightBeBackupObject = headTrim.startsWith("{") && (
                    headTrim == "{}" ||
                        headTrim.contains("\"books\"") ||
                        headTrim.contains("\"dailyLogs\"")
                    )
                if (mightBeBackupObject) {
                    val readRes = withContext(Dispatchers.IO) {
                        readUriBoundedBytes(context, uri, MAX_IMPORT_BACKUP_BYTES)
                            .map { WordbookParser.decodeSmart(it) }
                    }
                    val fullText = readRes.getOrNull()
                    if (fullText == null) {
                        looksLikeFullBackup = true
                        parsed = null
                        backupError = readRes.exceptionOrNull()?.message ?: "无法读取备份文件"
                    } else {
                        val trimmed = fullText.removePrefix("\uFEFF").trim()
                        val hasBackupKeys = trimmed == "{}" || (
                            trimmed.contains("\"books\"") && trimmed.contains("\"dailyLogs\"")
                            )
                        if (hasBackupKeys) {
                            val inspectRes = onInspectBackup(trimmed)
                            if (inspectRes.isSuccess) {
                                looksLikeFullBackup = true
                                parsed = null
                                backupRawText = trimmed
                                backupInspection = inspectRes.getOrNull()
                            } else {
                                val fallback = if (trimmed != "{}" && (trimmed.contains("\"words\"") || trimmed.contains("\"entries\""))) {
                                    withContext(Dispatchers.Default) {
                                        WordbookParser.parseContent(trimmed, fileName)
                                    }
                                } else null
                                if (fallback != null && fallback.error == null && fallback.entries.isNotEmpty()) {
                                    looksLikeFullBackup = false
                                    parsed = fallback
                                } else {
                                    looksLikeFullBackup = true
                                    parsed = null
                                    backupRawText = trimmed
                                    backupError = inspectRes.exceptionOrNull()?.message ?: "备份校验失败"
                                }
                            }
                        } else {
                            looksLikeFullBackup = false
                            parsed = withContext(Dispatchers.Default) {
                                WordbookParser.parseContent(trimmed, fileName)
                            }
                        }
                    }
                } else {
                    looksLikeFullBackup = false
                    parsed = withContext(Dispatchers.IO) {
                        runCatching {
                            context.contentResolver.openInputStream(uri)?.use { stream ->
                                WordbookParser.parseStream(stream, fileName)
                            }
                        }.getOrNull() ?: com.beizeng.wordapp.core.ParseResult(emptyList(), 0, "delimited")
                    }
                }
            } else {
                val trimmed = pastedText.removePrefix("\uFEFF").trim()
                val backupCandidate = trimmed.startsWith("{") && (
                    (trimmed.contains("\"books\"") && trimmed.contains("\"dailyLogs\"")) ||
                        trimmed == "{}"
                    )
                if (backupCandidate) {
                    val inspectRes = onInspectBackup(trimmed)
                    if (inspectRes.isSuccess) {
                        looksLikeFullBackup = true
                        parsed = null
                        backupRawText = trimmed
                        backupInspection = inspectRes.getOrNull()
                    } else {
                        val fallback = if (trimmed != "{}" && (trimmed.contains("\"words\"") || trimmed.contains("\"entries\""))) {
                            withContext(Dispatchers.Default) {
                                WordbookParser.parseContent(trimmed, fileName)
                            }
                        } else null
                        if (fallback != null && fallback.entries.isNotEmpty()) {
                            looksLikeFullBackup = false
                            parsed = fallback
                        } else {
                            looksLikeFullBackup = true
                            parsed = null
                            backupRawText = trimmed
                            backupError = inspectRes.exceptionOrNull()?.message ?: "备份校验失败"
                        }
                    }
                } else {
                    looksLikeFullBackup = false
                    parsed = withContext(Dispatchers.Default) {
                        WordbookParser.parseContent(pastedText, fileName)
                    }
                }
            }
        } finally {
            isParsing = false
        }
    }

    Dialog(
        onDismissRequest = { if (!isImporting) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = palette.surface,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier
                .systemBarsPadding()
                .imePadding()
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.86f),
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("导入本地词书 / 备份", style = MaterialTheme.typography.titleLarge, color = palette.text)
                    IconButton(enabled = !isImporting, onClick = onDismiss) { Icon(Icons.Rounded.Close, contentDescription = "关闭") }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(
                        enabled = !isImporting,
                        onClick = { filePicker.launch(arrayOf("text/*", "application/json", "*/*")) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(fileName?.let { "已选文件：$it（点此更换）" } ?: "从手机选择 CSV / TSV / TXT / JSON 文件")
                    }

                    if (selectedUri != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.learnSoft,
                            border = BorderStroke(1.dp, palette.learn.copy(alpha = 0.3f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "已选择本地文件（流式低内存解析，大词书不卡顿）",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.learn,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    enabled = !isImporting,
                                    onClick = { selectedUri = null; fileName = null },
                                ) {
                                    Text("清除")
                                }
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = pastedText,
                            onValueChange = { pastedText = it },
                            label = { Text("或直接粘贴词表内容（支持 Tab、逗号、竖线或 JSON）") },
                            placeholder = { Text("abandon\t/əˈbændən/\tv. 放弃；抛弃\nresilient, /rɪˈzɪljənt/, adj. 有韧性的") },
                            minLines = 4,
                            maxLines = 7,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    if (isParsing) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(vertical = 8.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text("正在后台解析词表...", style = MaterialTheme.typography.bodyMedium, color = palette.muted)
                        }
                    } else if (looksLikeFullBackup) {
                        val insp = backupInspection
                        val err = backupError
                        if (err != null) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = palette.dangerSoft,
                                border = BorderStroke(1.dp, palette.danger.copy(alpha = 0.35f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("备份文件校验未通过（已拦截防清库）", style = MaterialTheme.typography.titleSmall, color = palette.danger)
                                    Text(err, style = MaterialTheme.typography.bodySmall, color = palette.text)
                                }
                            }
                        } else if (insp != null) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = palette.reviewSoft,
                                border = BorderStroke(1.dp, palette.review.copy(alpha = 0.35f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("倍增词典完整备份校验通过 (v${insp.version})", style = MaterialTheme.typography.titleSmall, color = palette.review)
                                    Text(
                                        text = "将覆盖本机现有 ${books.size} 本词书 / $currentWordCount 词 → 恢复为 ${insp.bookCount} 本词书 / ${insp.wordCount} 词 / ${insp.logCount} 天日志。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.text,
                                    )
                                    insp.warnings.forEach { w ->
                                        Text("注意：$w", style = MaterialTheme.typography.labelSmall, color = palette.warn)
                                    }
                                }
                            }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = createNewBook,
                                onClick = { createNewBook = true },
                                label = { Text("新建词书") },
                            )
                            if (books.isNotEmpty()) {
                                FilterChip(
                                    selected = !createNewBook,
                                    onClick = { createNewBook = false },
                                    label = { Text("导入到已有词书") },
                                )
                            }
                        }

                        if (createNewBook) {
                            OutlinedTextField(
                                value = newBookName,
                                onValueChange = { newBookName = it },
                                label = { Text("新词书名称") },
                                placeholder = { Text("例如：考研英语核心词汇") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(books) { b ->
                                    FilterChip(
                                        selected = selectedBookId == b.id,
                                        onClick = { selectedBookId = b.id },
                                        label = { Text(b.name) },
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("遇到同名单词时覆盖释义", style = MaterialTheme.typography.bodyMedium, color = palette.text)
                            Switch(checked = overwriteDuplicates, onCheckedChange = { overwriteDuplicates = it })
                        }

                        val p = parsed
                        if (p != null) {
                            val parseErr = p.error
                            if (!parseErr.isNullOrBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = palette.dangerSoft,
                                    border = BorderStroke(1.dp, palette.danger.copy(alpha = 0.35f)),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text("词表解析失败", style = MaterialTheme.typography.labelLarge, color = palette.danger)
                                        Text(parseErr, style = MaterialTheme.typography.bodySmall, color = palette.text)
                                    }
                                }
                            } else {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = palette.surfaceSubtle,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = "解析预览：成功识别 ${p.entries.size} 词" +
                                                if (p.skippedCount > 0) "（忽略无效行 ${p.skippedCount}）" else "",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (p.entries.isNotEmpty()) palette.ok else palette.warn,
                                        )
                                        p.entries.take(5).forEach { e ->
                                            Text(
                                                text = "• ${e.word}  ${e.phonetic}  —  ${e.meaning}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = palette.text,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        enabled = !isImporting,
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text("取消") }

                    if (looksLikeFullBackup) {
                        Button(
                            enabled = !isParsing && !isImporting && backupInspection != null && backupError == null,
                            onClick = { confirmBackupReplace = true },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1.5f),
                        ) { Text(if (isImporting) "正在恢复..." else "确认覆盖恢复备份") }
                    } else {
                        Button(
                            enabled = !isParsing && !isImporting && parsed?.error.isNullOrBlank() && (parsed?.entries?.isNotEmpty() == true),
                            onClick = {
                                val list = parsed?.entries ?: return@Button
                                isImporting = true
                                onImportWords(
                                    if (createNewBook) null else selectedBookId,
                                    if (createNewBook) newBookName else null,
                                    list,
                                    overwriteDuplicates,
                                ) { success ->
                                    isImporting = false
                                    if (success) onDismiss()
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1.5f),
                        ) { Text(if (isImporting) "正在写入词库..." else "确认导入 ${parsed?.entries?.size ?: 0} 词") }
                    }
                }
            }
        }
    }

    if (confirmBackupReplace && backupInspection != null && backupRawText != null) {
        val insp = backupInspection!!
        val rawForRestore = backupRawText!!
        AlertDialog(
            onDismissRequest = { confirmBackupReplace = false },
            title = { Text("确认覆盖恢复本地数据？") },
            text = {
                Text("当前本机 ${books.size} 本词书（$currentWordCount 词）将被替换为备份中的 ${insp.bookCount} 本词书（${insp.wordCount} 词、${insp.logCount} 天日志）。此操作不可撤销。")
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = palette.danger),
                    onClick = {
                        confirmBackupReplace = false
                        isImporting = true
                        onRestoreBackup(rawForRestore) { success ->
                            isImporting = false
                            if (success) onDismiss()
                        }
                    },
                ) { Text("确认覆盖恢复") }
            },
            dismissButton = {
                TextButton(onClick = { confirmBackupReplace = false }) { Text("取消") }
            },
        )
    }
}
