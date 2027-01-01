package com.beizeng.wordapp.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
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
    INTERVAL("间隔短"),
    LAPSES("易错"),
}

@OptIn(ExperimentalMaterial3Api::class)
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

    var showBookShelfSheet by remember { mutableStateOf(false) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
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

    Column(modifier = Modifier.fillMaxSize()) {
        // Ultra-compact Header: Book Switcher Sheet Trigger + Utility Icons
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { showBookShelfSheet = true }
                    .padding(vertical = 4.dp),
            ) {
                Text(
                    text = state.activeBook?.name ?: "选择词书",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    text = "${state.activeBookWords.size}",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.learn,
                )
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "切换或管理词书",
                    tint = palette.muted,
                    modifier = Modifier.size(20.dp),
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onOpenImport, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Rounded.FileUpload, contentDescription = "导入词书", tint = palette.text, modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onOpenAddWord, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Rounded.Add, contentDescription = "手动添加单词", tint = palette.text, modifier = Modifier.size(22.dp))
                }
                IconButton(
                    onClick = {
                        if (filteredWords.isEmpty()) onShowToast("当前列表为空")
                        else onOpenWalkmanWithWords("${state.activeBook?.name.orEmpty()} (${filteredWords.size}词)", filteredWords)
                    },
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(Icons.Rounded.Headphones, contentDescription = "听本列表", tint = palette.review, modifier = Modifier.size(20.dp))
                }
                IconButton(
                    onClick = {
                        batchMode = !batchMode
                        selectedIds = emptySet()
                    },
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        imageVector = if (batchMode) Icons.Rounded.Close else Icons.Rounded.CheckBox,
                        contentDescription = "批量管理",
                        tint = if (batchMode) palette.learn else palette.muted,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        // Slim Search Bar + Sort Trigger
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.surface,
                modifier = Modifier.weight(1f),
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜索单词或释义...", style = MaterialTheme.typography.bodyMedium) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp), tint = palette.muted) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Rounded.Clear, contentDescription = "清除", modifier = Modifier.size(18.dp))
                            }
                        }
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedBorderColor = palette.border.copy(alpha = 0.4f),
                        focusedBorderColor = palette.learn,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Box {
                FilledTonalIconButton(
                    onClick = { sortMenuExpanded = true },
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = "排序", modifier = Modifier.size(20.dp))
                }
                DropdownMenu(expanded = sortMenuExpanded, onDismissRequest = { sortMenuExpanded = false }) {
                    WordSort.entries.forEach { s ->
                        DropdownMenuItem(
                            text = { Text(s.label, fontWeight = if (sort == s) FontWeight.Bold else FontWeight.Normal) },
                            trailingIcon = { if (sort == s) Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            onClick = { sort = s; sortMenuExpanded = false },
                        )
                    }
                }
            }
        }

        // Single Compact Filter Strip
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(WordFilter.entries) { f ->
                val sel = filter == f
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (sel) palette.learnSoft else palette.surface,
                    modifier = Modifier.clickable { filter = f },
                ) {
                    Text(
                        text = f.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                        color = if (sel) palette.learn else palette.muted,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }

        // Batch Actions Strip (only when batch mode is toggled)
        AnimatedVisibility(visible = batchMode) {
            Surface(
                color = palette.learnSoft,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("已选 ${selectedIds.size}/${filteredWords.size}", style = MaterialTheme.typography.labelMedium, color = palette.learn, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        TextButton(onClick = { selectedIds = filteredWords.map { it.id }.toSet() }) { Text("全选") }
                        if (selectedIds.isNotEmpty()) {
                            val ids = selectedIds.toList()
                            TextButton(onClick = { onBulkStar(ids, true) }) { Text("难词") }
                            if (state.books.size > 1) {
                                TextButton(onClick = { showMoveDialog = true }) { Text("移动") }
                            }
                            TextButton(onClick = { onBulkReset(ids); selectedIds = emptySet() }) { Text("重置") }
                            TextButton(onClick = { onBulkDelete(ids); selectedIds = emptySet() }) { Text("删除", color = palette.danger) }
                        }
                    }
                }
            }
        }

        // Word List — starts immediately in top 25% of screen!
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (filteredWords.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("暂无匹配单词", style = MaterialTheme.typography.bodyMedium, color = palette.muted)
                    }
                }
            } else {
                items(filteredWords, key = { it.id }) { card ->
                    val isExpanded = expandedWordId == card.id
                    val isChecked = card.id in selectedIds
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isChecked) palette.learnSoft else palette.surface,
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
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                        modifier = Modifier.size(20.dp),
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
                                            Icon(Icons.Rounded.Star, contentDescription = null, tint = palette.warn, modifier = Modifier.size(13.dp))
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
                                    Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "发音", tint = palette.learn, modifier = Modifier.size(18.dp))
                                }
                            }

                            if (isExpanded && !batchMode) {
                                HorizontalDivider(thickness = 0.5.dp, color = palette.border)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(formatCardStatusLabel(card), style = MaterialTheme.typography.labelSmall, color = palette.review)
                                    Row {
                                        TextButton(onClick = { onToggleStar(card) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                            Text(if (card.starred) "取消难词" else "标难词")
                                        }
                                        TextButton(onClick = { onOpenEditWord(card) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                            Text("编辑")
                                        }
                                        TextButton(onClick = { onDeleteWord(card.id) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                            Text("删除", color = palette.danger)
                                        }
                                    }
                                }
                                PhoneticPillsRow(card = card, speechEngine = speechEngine, speechLang = state.settings.speechLang, centered = false)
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
    }

    // Book Switcher + Built-in Packs ModalBottomSheet (keeps main list super clean!)
    if (showBookShelfSheet) {
        ModalBottomSheet(
            onDismissRequest = { showBookShelfSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = palette.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("我的词书 (${state.books.size})", style = MaterialTheme.typography.titleLarge, color = palette.text)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = { showBookShelfSheet = false; onOpenImport() }) { Text("导入文件") }
                        FilledTonalButton(
                            onClick = { showBookShelfSheet = false; showCreateBookDialog = true },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) { Text("+ 新建") }
                    }
                }

                state.books.forEach { book ->
                    val bWords = state.words.filter { it.bookId == book.id }
                    val isSelected = book.id == state.activeBook?.id
                    val total = bWords.size.coerceAtLeast(1).toFloat()
                    val mCnt = bWords.count { it.wordStatus == WordStatus.MASTERED }
                    val rCnt = bWords.count { it.wordStatus == WordStatus.REVIEW || it.wordStatus == WordStatus.LEARNING }
                    var menuOpen by remember { mutableStateOf(false) }

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSelected) palette.learnSoft else palette.surfaceSubtle,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectBook(book.id)
                                showBookShelfSheet = false
                            },
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = book.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (isSelected) palette.learn else palette.text,
                                    )
                                    Text(
                                        text = "共 ${bWords.size} 词 · 掌握 $mCnt · 在学 $rCnt",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.muted,
                                    )
                                }
                                Box {
                                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Rounded.Tune, contentDescription = "词书管理", tint = palette.muted, modifier = Modifier.size(18.dp))
                                    }
                                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                        DropdownMenuItem(text = { Text("重命名") }, onClick = { menuOpen = false; renamingBook = book })
                                        DropdownMenuItem(
                                            text = { Text("导出 CSV") },
                                            onClick = {
                                                menuOpen = false
                                                pendingExportText = WordbookParser.exportWordsToCsv(bWords, state.settings.speechLang)
                                                exportCsvLauncher.launch("${book.name}.csv")
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("导出完整 JSON") },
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
                                                if (hards.isEmpty()) onShowToast("该词书暂无难词")
                                                else {
                                                    pendingExportText = WordbookParser.exportWordsToCsv(hards, state.settings.speechLang)
                                                    exportCsvLauncher.launch("${book.name}-难词.csv")
                                                }
                                            },
                                        )
                                        DropdownMenuItem(text = { Text("重置学习进度") }, onClick = { menuOpen = false; confirmResetBook = book })
                                        DropdownMenuItem(text = { Text("删除词书", color = palette.danger) }, onClick = { menuOpen = false; confirmDeleteBook = book })
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(palette.border),
                            ) {
                                if (mCnt > 0) Box(Modifier.fillMaxHeight().weight(mCnt / total).background(palette.ok))
                                if (rCnt > 0) Box(Modifier.fillMaxHeight().weight(rCnt / total).background(palette.learn))
                            }
                        }
                    }
                }

                HorizontalDivider(thickness = 0.5.dp, color = palette.border)
                Text("内置离线精品词库（一键导入）", style = MaterialTheme.typography.titleSmall, color = palette.muted)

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
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${pack.name} (${pack.items.size}词)", style = MaterialTheme.typography.titleSmall, color = palette.text)
                                Text(pack.description, style = MaterialTheme.typography.labelSmall, color = palette.muted)
                            }
                            TextButton(onClick = {
                                onInstallBuiltInPack(pack)
                                showBookShelfSheet = false
                            }) { Text("导入") }
                        }
                    }
                }
            }
        }
    }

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
                Button(enabled = name.isNotBlank(), onClick = { onCreateBook(name, desc); showCreateBookDialog = false }) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { showCreateBookDialog = false }) { Text("取消") } },
        )
    }

    renamingBook?.let { b ->
        var name by remember(b.id) { mutableStateOf(b.name) }
        AlertDialog(
            onDismissRequest = { renamingBook = null },
            title = { Text("重命名词书") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("新名称") }) },
            confirmButton = {
                Button(enabled = name.isNotBlank(), onClick = { onRenameBook(b.id, name); renamingBook = null }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renamingBook = null }) { Text("取消") } },
        )
    }

    confirmResetBook?.let { b ->
        AlertDialog(
            onDismissRequest = { confirmResetBook = null },
            title = { Text("重置「${b.name}」进度？") },
            text = { Text("词书内所有单词将恢复为未学状态，词条本身不会被删除。") },
            confirmButton = { Button(onClick = { onResetBookProgress(b.id); confirmResetBook = null }) { Text("确认重置") } },
            dismissButton = { TextButton(onClick = { confirmResetBook = null }) { Text("取消") } },
        )
    }

    confirmDeleteBook?.let { b ->
        AlertDialog(
            onDismissRequest = { confirmDeleteBook = null },
            title = { Text("删除词书「${b.name}」？") },
            text = { Text("词书及其中单词将被永久删除。") },
            confirmButton = {
                Button(colors = ButtonDefaults.buttonColors(containerColor = palette.danger), onClick = { onDeleteBook(b.id); confirmDeleteBook = null }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteBook = null }) { Text("取消") } },
        )
    }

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
                        ) { Text(target.name) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showMoveDialog = false }) { Text("取消") } },
        )
    }
}
