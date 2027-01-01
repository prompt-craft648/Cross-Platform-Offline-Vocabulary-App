package com.beizeng.wordapp.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.beizeng.wordapp.audio.SpeechEngine
import com.beizeng.wordapp.core.SrsEngine
import com.beizeng.wordapp.core.WordbookParser
import com.beizeng.wordapp.data.BuiltInBookPack
import com.beizeng.wordapp.model.WordBook
import com.beizeng.wordapp.model.WordCard
import com.beizeng.wordapp.model.WordStatus
import com.beizeng.wordapp.ui.MainUiState
import com.beizeng.wordapp.ui.components.PhoneticPillsRow
import com.beizeng.wordapp.ui.components.WordDetailsSection
import com.beizeng.wordapp.ui.components.formatCardStatusLabel
import com.beizeng.wordapp.ui.theme.WordAppTheme
import kotlinx.coroutines.launch

private enum class WordFilter(val label: String) {
    ALL("全部"),
    NEW("未学"),
    LEARNING("学习中"),
    REVIEW("复习中"),
    MASTERED("已掌握"),
    HARD("难词"),
}

private enum class WordSort(val label: String) {
    CREATED("原序"),
    ALPHA("A-Z"),
    INTERVAL("间隔短优先"),
    LAPSES("易错优先"),
}

@Composable
fun BooksScreen(
    state: MainUiState,
    speechEngine: SpeechEngine,
    onSelectBook: (String) -> Unit,
    onCreateBook: (String, String) -> Unit,
    onInstallBuiltInPack: (BuiltInBookPack) -> Unit,
    onRenameBook: (String, String) -> Unit,
    onResetBookProgress: (String) -> Unit,
    onDeleteBook: (String) -> Unit,
    onOpenAddWord: () -> Unit,
    onOpenEditWord: (WordCard) -> Unit,
    onToggleStar: (WordCard) -> Unit,
    onDeleteWord: (String) -> Unit,
    onBulkDelete: (List<String>) -> Unit,
    onBulkMove: (List<String>, String) -> Unit,
    onBulkReset: (List<String>) -> Unit,
    onBulkStar: (List<String>, Boolean) -> Unit,
    onOpenImport: () -> Unit,
    onOpenWalkmanWithWords: (String, List<WordCard>) -> Unit,
    onExportBookJson: suspend (String) -> String,
    onShowToast: (String) -> Unit,
) {
    val palette = WordAppTheme.palette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var storeExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(WordFilter.ALL) }
    var sort by remember { mutableStateOf(WordSort.CREATED) }
    var expandedWordId by remember { mutableStateOf<String?>(null) }

    var batchMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    var showCreateBookDialog by remember { mutableStateOf(false) }
    var renamingBook by remember { mutableStateOf<WordBook?>(null) }
    var confirmDeleteBook by remember { mutableStateOf<WordBook?>(null) }
    var confirmResetBook by remember { mutableStateOf<WordBook?>(null) }
    var showMoveDialog by remember { mutableStateOf(false) }

    var pendingExportText by remember { mutableStateOf<String?>(null) }
    val exportCsvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val payload = pendingExportText
        if (uri != null && payload != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            }.onSuccess { onShowToast("CSV 词表已导出") }.onFailure { onShowToast("导出失败：${it.message}") }
        }
        pendingExportText = null
    }
    val exportJsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val payload = pendingExportText
        if (uri != null && payload != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            }.onSuccess { onShowToast("JSON 词书已导出") }.onFailure { onShowToast("导出失败：${it.message}") }
        }
        pendingExportText = null
    }

    val filteredWords = remember(state.activeBookWords, searchQuery, filter, sort) {
        val q = searchQuery.trim().lowercase()
        val base = state.activeBookWords.filter { card ->
            val matchFilter = when (filter) {
                WordFilter.ALL -> true
                WordFilter.NEW -> card.wordStatus == WordStatus.NEW
                WordFilter.LEARNING -> card.wordStatus == WordStatus.LEARNING
                WordFilter.REVIEW -> card.wordStatus == WordStatus.REVIEW
                WordFilter.MASTERED -> card.wordStatus == WordStatus.MASTERED
                WordFilter.HARD -> SrsEngine.isHardWord(card)
            }
            val matchQuery = q.isEmpty() ||
                card.word.lowercase().contains(q) ||
                card.meaning.lowercase().contains(q) ||
                card.note.lowercase().contains(q)
            matchFilter && matchQuery
        }
        when (sort) {
            WordSort.CREATED -> base.sortedBy { it.createdAt }
            WordSort.ALPHA -> base.sortedBy { it.word.lowercase() }
            WordSort.INTERVAL -> base.sortedBy { it.intervalDays }
            WordSort.LAPSES -> base.sortedByDescending { it.lapses }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header + Top Actions
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("我的词书", style = MaterialTheme.typography.headlineSmall, color = palette.text)
                    Text("${state.books.size} 本词书 · 共 ${state.words.size} 个离线单词", style = MaterialTheme.typography.labelSmall, color = palette.muted)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = onOpenImport, shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("导入")
                    }
                    Button(onClick = { showCreateBookDialog = true }, shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("新建")
                    }
                }
            }
        }

        // Collapsible Built-in Offline Pack Store
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { storeExpanded = !storeExpanded },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = palette.learn, modifier = Modifier.size(19.dp))
                            Column {
                                Text("内置离线精品词库（4 套 · 110 词）", style = MaterialTheme.typography.titleSmall, color = palette.text)
                                Text("含美式/英式双音标、双词性例句、词形搭配派生", style = MaterialTheme.typography.labelSmall, color = palette.muted)
                            }
                        }
                        Icon(
                            imageVector = if (storeExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = palette.muted,
                        )
                    }

                    AnimatedVisibility(visible = storeExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            state.builtInPacks.forEach { pack ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = palette.surfaceSubtle,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text("${pack.name} (${pack.items.size}词)", style = MaterialTheme.typography.titleSmall, color = palette.text)
                                            Text(pack.description, style = MaterialTheme.typography.labelSmall, color = palette.muted)
                                        }
                                        FilledTonalButton(
                                            onClick = { onInstallBuiltInPack(pack) },
                                            shape = RoundedCornerShape(10.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        ) {
                                            Text("导入", style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Book Cards Carousel
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(state.books, key = { it.id }) { book ->
                    val bWords = state.words.filter { it.bookId == book.id }
                    val isSelected = book.id == state.activeBook?.id
                    val total = bWords.size.coerceAtLeast(1).toFloat()
                    val mCnt = bWords.count { it.wordStatus == WordStatus.MASTERED }
                    val rCnt = bWords.count { it.wordStatus == WordStatus.REVIEW }
                    val lCnt = bWords.count { it.wordStatus == WordStatus.LEARNING }
                    var menuOpen by remember { mutableStateOf(false) }

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isSelected) palette.learnSoft else palette.surface,
                        border = BorderStroke(if (isSelected) 1.6.dp else 1.dp, if (isSelected) palette.learn else palette.border),
                        modifier = Modifier
                            .width(232.dp)
                            .clickable { onSelectBook(book.id) },
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = book.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (isSelected) palette.learn else palette.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Box {
                                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(26.dp)) {
                                        Icon(Icons.Rounded.Tune, contentDescription = "词书操作", tint = palette.muted, modifier = Modifier.size(16.dp))
                                    }
                                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                        DropdownMenuItem(
                                            text = { Text("重命名") },
                                            onClick = { menuOpen = false; renamingBook = book },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("导出为 CSV") },
                                            onClick = {
                                                menuOpen = false
                                                pendingExportText = WordbookParser.exportWordsToCsv(bWords, state.settings.speechLang)
                                                exportCsvLauncher.launch("${book.name}.csv")
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("导出为完整 JSON") },
                                            onClick = {
                                                menuOpen = false
                                                scope.launch {
                                                    pendingExportText = onExportBookJson(book.id)
                                                    exportJsonLauncher.launch("${book.name}.json")
                                                }
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("导出难词 CSV") },
                                            onClick = {
                                                menuOpen = false
                                                val hards = bWords.filter { SrsEngine.isHardWord(it) }
                                                if (hards.isEmpty()) {
                                                    onShowToast("该词书暂无难词")
                                                } else {
                                                    pendingExportText = WordbookParser.exportWordsToCsv(hards, state.settings.speechLang)
                                                    exportCsvLauncher.launch("${book.name}-难词.csv")
                                                }
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("重置学习进度") },
                                            onClick = { menuOpen = false; confirmResetBook = book },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("删除词书", color = palette.danger) },
                                            onClick = { menuOpen = false; confirmDeleteBook = book },
                                        )
                                    }
                                }
                            }
                            Text(
                                text = "共 ${bWords.size} 词 · 掌握 $mCnt · 复习 ${rCnt + lCnt}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.muted,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(palette.border),
                            ) {
                                if (mCnt > 0) Box(Modifier.fillMaxHeight().weight(mCnt / total).background(palette.ok))
                                if (rCnt > 0) Box(Modifier.fillMaxHeight().weight(rCnt / total).background(palette.review))
                                if (lCnt > 0) Box(Modifier.fillMaxHeight().weight(lCnt / total).background(palette.learn))
                            }
                        }
                    }
                }
            }
        }

        // Active Book Search & Controls
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("在「${state.activeBook?.name.orEmpty()}」中搜索单词或释义...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Rounded.Clear, contentDescription = "清除")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(WordFilter.entries) { f ->
                        FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LazyRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(WordSort.entries) { s ->
                            AssistChip(
                                onClick = { sort = s },
                                label = {
                                    Text(
                                        s.label,
                                        color = if (sort == s) palette.learn else palette.muted,
                                        fontWeight = if (sort == s) FontWeight.Bold else FontWeight.Normal,
                                    )
                                },
                            )
                        }
                    }
                }

                // Quick action row for active filtered words
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalButton(
                        onClick = onOpenAddWord,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("加词", style = MaterialTheme.typography.labelMedium)
                    }
                    FilledTonalButton(
                        onClick = {
                            if (filteredWords.isEmpty()) onShowToast("当前筛选结果为空")
                            else onOpenWalkmanWithWords("${state.activeBook?.name.orEmpty()} (${filteredWords.size}词)", filteredWords)
                        },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Rounded.Headphones, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("听本列表", style = MaterialTheme.typography.labelMedium)
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        onClick = {
                            batchMode = !batchMode
                            selectedIds = emptySet()
                        },
                    ) {
                        Text(if (batchMode) "退出批量" else "批量管理 (${filteredWords.size})")
                    }
                }

                AnimatedVisibility(visible = batchMode) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.learnSoft,
                        border = BorderStroke(1.dp, palette.learn.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("已选 ${selectedIds.size} / ${filteredWords.size} 词", style = MaterialTheme.typography.labelLarge, color = palette.learn)
                                Row {
                                    TextButton(onClick = { selectedIds = filteredWords.map { it.id }.toSet() }) { Text("全选") }
                                    TextButton(onClick = { selectedIds = emptySet() }) { Text("清空") }
                                }
                            }
                            if (selectedIds.isNotEmpty()) {
                                val ids = selectedIds.toList()
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    item {
                                        AssistChip(onClick = { onBulkStar(ids, true) }, label = { Text("标为难词") })
                                    }
                                    item {
                                        AssistChip(onClick = { onBulkStar(ids, false) }, label = { Text("取消难词") })
                                    }
                                    if (state.books.size > 1) {
                                        item {
                                            AssistChip(onClick = { showMoveDialog = true }, label = { Text("移动到词书") })
                                        }
                                    }
                                    item {
                                        AssistChip(onClick = { onBulkReset(ids); selectedIds = emptySet() }, label = { Text("重置进度") })
                                    }
                                    item {
                                        AssistChip(
                                            onClick = { onBulkDelete(ids); selectedIds = emptySet() },
                                            label = { Text("删除", color = palette.danger) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Words List
        if (filteredWords.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "暂无匹配单词，可以切换筛选条件或点击上方导入/添加单词。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.muted,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
        } else {
            items(filteredWords, key = { it.id }) { card ->
                val isExpanded = expandedWordId == card.id
                val isChecked = card.id in selectedIds
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.surface,
                    border = BorderStroke(1.dp, if (isChecked) palette.learn else palette.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (batchMode) {
                                selectedIds = if (isChecked) selectedIds - card.id else selectedIds + card.id
                            } else {
                                expandedWordId = if (isExpanded) null else card.id
                            }
                        },
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (batchMode) {
                                Icon(
                                    imageVector = if (isChecked) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                                    contentDescription = null,
                                    tint = if (isChecked) palette.learn else palette.muted,
                                )
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = card.word,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontFamily = FontFamily.Serif,
                                        color = palette.text,
                                    )
                                    val firstIpa = card.effectivePronunciations().firstOrNull()?.displayIpa(state.settings.speechLang).orEmpty()
                                    if (firstIpa.isNotBlank()) {
                                        Text(firstIpa, style = MaterialTheme.typography.labelSmall, color = palette.muted, maxLines = 1)
                                    }
                                    if (card.starred) {
                                        Icon(Icons.Rounded.Star, contentDescription = null, tint = palette.warn, modifier = Modifier.size(14.dp))
                                    }
                                }
                                Text(
                                    text = card.meaning,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.muted,
                                    maxLines = if (isExpanded) 5 else 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            IconButton(
                                onClick = {
                                    speechEngine.speakPronunciation(card.word, card.effectivePronunciations().firstOrNull())
                                },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(Icons.Rounded.VolumeUp, contentDescription = "发音", tint = palette.learn, modifier = Modifier.size(19.dp))
                            }
                        }

                        if (isExpanded && !batchMode) {
                            HorizontalDivider(color = palette.border)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(formatCardStatusLabel(card), style = MaterialTheme.typography.labelSmall, color = palette.review)
                                Row {
                                    TextButton(onClick = { onToggleStar(card) }) { Text(if (card.starred) "取消难词" else "标难词") }
                                    TextButton(onClick = { onOpenEditWord(card) }) { Text("编辑") }
                                    TextButton(onClick = { onDeleteWord(card.id) }) { Text("删除", color = palette.danger) }
                                }
                            }
                            PhoneticPillsRow(
                                card = card,
                                speechEngine = speechEngine,
                                speechLang = state.settings.speechLang,
                                centered = false,
                            )
                            WordDetailsSection(
                                card = card,
                                settings = state.settings,
                                speechEngine = speechEngine,
                                allWords = state.words,
                                compact = true,
                            )
                        }
                    }
                }
            }
        }
    }

    // Create Book Dialog
    if (showCreateBookDialog) {
        var name by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateBookDialog = false },
            title = { Text("新建本地词书") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("词书名称 *") }, singleLine = true)
                    OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("简介（选填）") })
                }
            },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank(),
                    onClick = {
                        onCreateBook(name, desc)
                        showCreateBookDialog = false
                    },
                ) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { showCreateBookDialog = false }) { Text("取消") } },
        )
    }

    // Rename Book Dialog
    renamingBook?.let { b ->
        var name by remember(b.id) { mutableStateOf(b.name) }
        AlertDialog(
            onDismissRequest = { renamingBook = null },
            title = { Text("重命名词书") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("新名称") }) },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank(),
                    onClick = {
                        onRenameBook(b.id, name)
                        renamingBook = null
                    },
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renamingBook = null }) { Text("取消") } },
        )
    }

    // Confirm Reset Progress
    confirmResetBook?.let { b ->
        AlertDialog(
            onDismissRequest = { confirmResetBook = null },
            title = { Text("重置「${b.name}」进度？") },
            text = { Text("该词书内所有单词都将恢复为未学状态，词条本身不会被删除。") },
            confirmButton = {
                Button(onClick = { onResetBookProgress(b.id); confirmResetBook = null }) { Text("确认重置") }
            },
            dismissButton = { TextButton(onClick = { confirmResetBook = null }) { Text("取消") } },
        )
    }

    // Confirm Delete Book
    confirmDeleteBook?.let { b ->
        AlertDialog(
            onDismissRequest = { confirmDeleteBook = null },
            title = { Text("删除词书「${b.name}」？") },
            text = { Text("词书及其中的所有单词将被永久删除，无法恢复。") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = palette.danger),
                    onClick = { onDeleteBook(b.id); confirmDeleteBook = null },
                ) { Text("确认删除") }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteBook = null }) { Text("取消") } },
        )
    }

    // Bulk Move Dialog
    if (showMoveDialog) {
        AlertDialog(
            onDismissRequest = { showMoveDialog = false },
            title = { Text("移动已选 ${selectedIds.size} 个单词到...") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    state.books.filter { it.id != state.activeBook?.id }.forEach { target ->
                        OutlinedButton(
                            onClick = {
                                onBulkMove(selectedIds.toList(), target.id)
                                selectedIds = emptySet()
                                showMoveDialog = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(target.name)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showMoveDialog = false }) { Text("取消") } },
        )
    }
}
