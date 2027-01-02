package com.beizeng.wordapp.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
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
import androidx.paging.LoadState
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.beizeng.wordapp.audio.AudioOwner
import com.beizeng.wordapp.audio.SpeechEngine
import com.beizeng.wordapp.data.BuiltInBookPack
import com.beizeng.wordapp.data.db.WordListItemRow
import com.beizeng.wordapp.model.WordBook
import com.beizeng.wordapp.model.WordCard
import com.beizeng.wordapp.ui.MainUiState
import com.beizeng.wordapp.ui.components.PhoneticPillsRow
import com.beizeng.wordapp.ui.components.WordDetailsSection
import com.beizeng.wordapp.ui.components.formatCardStatusLabel
import com.beizeng.wordapp.ui.theme.WordAppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class WordFilter(val label: String) {
    ALL("全部"),
    NEW("未学"),
    LEARNING("学习中"),
    REVIEW("复习中"),
    MASTERED("已掌握"),
    HARD("难词/收藏"),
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
    pagingFlow: Flow<PagingData<WordListItemRow>>,
    onQueryChanged: (bookId: String, filterKey: String, sortKey: String, query: String) -> Unit,
    onObserveWordById: (String) -> Flow<WordCard?>,
    onLoadWordDetail: suspend (String) -> WordCard?,
    onLookupRelatedWord: suspend (String) -> WordCard?,
    onGetFilteredWordIds: suspend (bookId: String, filterKey: String, sortKey: String, query: String) -> List<String>,
    onGetFilteredWordsForRadio: suspend (bookId: String, filterKey: String, sortKey: String, query: String) -> List<WordCard>,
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
    onBulkDelete: (bookId: String, ids: List<String>) -> Unit,
    onBulkMove: (sourceBookId: String, ids: List<String>, targetBookId: String) -> Unit,
    onBulkReset: (bookId: String, ids: List<String>) -> Unit,
    onBulkStar: (bookId: String, ids: List<String>, starred: Boolean) -> Unit,
    onOpenImport: () -> Unit,
    onOpenWalkmanWithWords: (String, List<WordCard>) -> Unit,
    onExportBookJson: suspend (String) -> String,
    onExportBookCsv: suspend (bookId: String, hardOnly: Boolean) -> String,
    onShowToast: (String) -> Unit,
) {
    val palette = WordAppTheme.palette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showBookShelfSheet by remember { mutableStateOf(false) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var debouncedQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(WordFilter.ALL) }
    var sort by remember { mutableStateOf(WordSort.CREATED) }

    var expandedWordId by remember { mutableStateOf<String?>(null) }
    var detailJumpCard by remember { mutableStateOf<WordCard?>(null) }

    val activeBookId = state.activeBook?.id
    val activeBookName = state.activeBook?.name.orEmpty()
    val activeBookTotal = state.activeBookSummary.totalCount

    LaunchedEffect(searchQuery) {
        delay(120L)
        debouncedQuery = searchQuery
    }

    // Reactive Room Flow for the single expanded row — edits & stars reflect immediately!
    val expandedDetail by remember(expandedWordId) {
        val id = expandedWordId
        if (id != null) onObserveWordById(id) else flowOf(null)
    }.collectAsState(initial = null)

    var batchMode by remember(activeBookId) { mutableStateOf(false) }
    var selectedIds by remember(activeBookId, filter, debouncedQuery) {
        mutableStateOf<Set<String>>(emptySet())
    }

    BackHandler(enabled = batchMode) {
        batchMode = false
        selectedIds = emptySet()
    }

    var showCreateBookDialog by remember { mutableStateOf(false) }
    var renamingBook by remember { mutableStateOf<WordBook?>(null) }
    var confirmDeleteBook by remember { mutableStateOf<WordBook?>(null) }
    var confirmResetBook by remember { mutableStateOf<WordBook?>(null) }
    var confirmBulkDelete by remember { mutableStateOf(false) }
    var confirmBulkReset by remember { mutableStateOf(false) }
    var showMoveDialog by remember { mutableStateOf(false) }

    var pendingExportText by remember { mutableStateOf<String?>(null) }
    val exportCsvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val payload = pendingExportText
        pendingExportText = null
        if (uri != null && payload != null) {
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                            ?: error("无法写入目标文件")
                    }
                }
                res.onSuccess { onShowToast("CSV 词表已导出") }
                    .onFailure { onShowToast("导出失败：${it.message}") }
            }
        }
    }
    val exportJsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val payload = pendingExportText
        pendingExportText = null
        if (uri != null && payload != null) {
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                            ?: error("无法写入目标文件")
                    }
                }
                res.onSuccess { onShowToast("JSON 词书已导出") }
                    .onFailure { onShowToast("导出失败：${it.message}") }
            }
        }
    }

    // Single non-leaking Room Paging 3 flow owned by ViewModel — updates reactively on query changes!
    LaunchedEffect(activeBookId, filter, sort, debouncedQuery) {
        onQueryChanged(activeBookId.orEmpty(), filter.name, sort.name, debouncedQuery)
    }
    val pagingItems = pagingFlow.collectAsLazyPagingItems()

    Column(modifier = Modifier.fillMaxSize()) {
        // Ultra-compact Header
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
                    text = "$activeBookTotal",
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
                IconButton(
                    enabled = activeBookId != null,
                    onClick = onOpenAddWord,
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        Icons.Rounded.Add,
                        contentDescription = "手动添加单词",
                        tint = if (activeBookId != null) palette.text else palette.muted.copy(alpha = 0.4f),
                        modifier = Modifier.size(22.dp),
                    )
                }
                IconButton(
                    onClick = {
                        if (activeBookId == null) return@IconButton
                        scope.launch {
                            val list = onGetFilteredWordsForRadio(activeBookId, filter.name, sort.name, debouncedQuery)
                            if (list.isEmpty()) onShowToast("当前列表为空")
                            else onOpenWalkmanWithWords("$activeBookName (${list.size}词)", list)
                        }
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

        // Compact Filter Strip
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

        // Batch Actions Strip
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
                    Text(
                        text = "已选 ${selectedIds.size} 词",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.learn,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        TextButton(onClick = {
                            if (activeBookId == null) return@TextButton
                            if (selectedIds.isNotEmpty()) {
                                selectedIds = emptySet()
                            } else {
                                scope.launch {
                                    selectedIds = onGetFilteredWordIds(activeBookId, filter.name, sort.name, debouncedQuery).toSet()
                                }
                            }
                        }) { Text(if (selectedIds.isNotEmpty()) "清空" else "全选筛选") }

                        if (selectedIds.isNotEmpty() && activeBookId != null) {
                            val ids = selectedIds.toList()
                            TextButton(onClick = { onBulkStar(activeBookId, ids, true) }) { Text("难词") }
                            if (state.books.size > 1) {
                                TextButton(onClick = { showMoveDialog = true }) { Text("移动") }
                            }
                            TextButton(onClick = { confirmBulkReset = true }) { Text("重置") }
                            TextButton(onClick = { confirmBulkDelete = true }) { Text("删除", color = palette.danger) }
                        }
                    }
                }
            }
        }

        // Paged Word List (zero JSON decode on scroll!)
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (pagingItems.loadState.refresh is LoadState.NotLoading && pagingItems.itemCount == 0) {
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("暂无匹配单词", style = MaterialTheme.typography.bodyMedium, color = palette.muted)
                    }
                }
            } else {
                items(
                    count = pagingItems.itemCount,
                    key = pagingItems.itemKey { it.id },
                ) { index ->
                    val row = pagingItems[index] ?: return@items
                    val isExpanded = expandedWordId == row.id
                    val isChecked = row.id in selectedIds
                    val detailCard = if (isExpanded && expandedDetail?.id == row.id) expandedDetail else null

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isChecked) palette.learnSoft else palette.surface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (batchMode) {
                                    selectedIds = if (isChecked) selectedIds - row.id else selectedIds + row.id
                                } else {
                                    expandedWordId = if (isExpanded) null else row.id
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
                                            text = row.word,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontFamily = FontFamily.Serif,
                                            color = palette.text,
                                        )
                                        if (row.phonetic.isNotBlank()) {
                                            Text(row.phonetic, style = MaterialTheme.typography.labelSmall, color = palette.muted, maxLines = 1)
                                        }
                                        if (row.starred) {
                                            Icon(Icons.Rounded.Star, contentDescription = null, tint = palette.warn, modifier = Modifier.size(13.dp))
                                        }
                                    }
                                    Text(
                                        text = row.meaning,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.muted,
                                        maxLines = if (isExpanded) 5 else 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            val full = onLoadWordDetail(row.id)
                                            speechEngine.speakPronunciation(
                                                word = row.word,
                                                pron = full?.effectivePronunciations()?.firstOrNull(),
                                                owner = AudioOwner.PREVIEW,
                                            )
                                        }
                                    },
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "发音", tint = palette.learn, modifier = Modifier.size(18.dp))
                                }
                            }

                            if (isExpanded && !batchMode) {
                                HorizontalDivider(thickness = 0.5.dp, color = palette.border)
                                if (detailCard == null) {
                                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(formatCardStatusLabel(detailCard), style = MaterialTheme.typography.labelSmall, color = palette.review)
                                        Row {
                                            TextButton(
                                                onClick = { onToggleStar(detailCard) },
                                                contentPadding = PaddingValues(horizontal = 8.dp),
                                            ) {
                                                Text(if (detailCard.starred) "取消收藏" else "标难词")
                                            }
                                            TextButton(onClick = { onOpenEditWord(detailCard) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                                Text("编辑")
                                            }
                                            TextButton(
                                                onClick = {
                                                    onDeleteWord(detailCard.id)
                                                    expandedWordId = null
                                                },
                                                contentPadding = PaddingValues(horizontal = 8.dp),
                                            ) {
                                                Text("删除", color = palette.danger)
                                            }
                                        }
                                    }
                                    PhoneticPillsRow(
                                        card = detailCard,
                                        speechEngine = speechEngine,
                                        speechLang = state.settings.speechLang,
                                        centered = false,
                                        audioOwner = AudioOwner.PREVIEW,
                                    )
                                    WordDetailsSection(
                                        card = detailCard,
                                        settings = state.settings,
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

    // Book Switcher + Built-in Packs ModalBottomSheet (powered by O(1) SQL BookWordSummary!)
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
                    val sum = state.bookSummaries[book.id]
                    val totalInt = sum?.totalCount ?: 0
                    val isSelected = book.id == state.activeBook?.id
                    val total = totalInt.coerceAtLeast(1).toFloat()
                    val mCnt = sum?.masteredCount ?: 0
                    val rCnt = (sum?.reviewCount ?: 0) + (sum?.learningCount ?: 0)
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
                                        text = "共 $totalInt 词 · 掌握 $mCnt · 在学 $rCnt",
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
                                                scope.launch {
                                                    val csv = onExportBookCsv(book.id, false)
                                                    if (csv.isBlank()) onShowToast("该词书为空")
                                                    else {
                                                        pendingExportText = csv
                                                        exportCsvLauncher.launch("${book.name}.csv")
                                                    }
                                                }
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
                                                scope.launch {
                                                    val csv = onExportBookCsv(book.id, true)
                                                    if (csv.isBlank()) onShowToast("该词书暂无难词或收藏")
                                                    else {
                                                        pendingExportText = csv
                                                        exportCsvLauncher.launch("${book.name}-难词.csv")
                                                    }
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

    if (confirmBulkDelete && activeBookId != null) {
        val count = selectedIds.size
        AlertDialog(
            onDismissRequest = { confirmBulkDelete = false },
            title = { Text("批量删除 $count 个单词？") },
            text = { Text("将从词书「$activeBookName」中永久删除已选的 $count 个单词及其学习记录，此操作不可撤销。") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = palette.danger),
                    onClick = {
                        onBulkDelete(activeBookId, selectedIds.toList())
                        selectedIds = emptySet()
                        confirmBulkDelete = false
                    },
                ) { Text("确认删除") }
            },
            dismissButton = { TextButton(onClick = { confirmBulkDelete = false }) { Text("取消") } },
        )
    }

    if (confirmBulkReset && activeBookId != null) {
        val count = selectedIds.size
        AlertDialog(
            onDismissRequest = { confirmBulkReset = false },
            title = { Text("重置 $count 个单词进度？") },
            text = { Text("词书「$activeBookName」中已选的 $count 个单词将恢复为未学状态，词条本身不会被删除。") },
            confirmButton = {
                Button(
                    onClick = {
                        onBulkReset(activeBookId, selectedIds.toList())
                        selectedIds = emptySet()
                        confirmBulkReset = false
                    },
                ) { Text("确认重置") }
            },
            dismissButton = { TextButton(onClick = { confirmBulkReset = false }) { Text("取消") } },
        )
    }

    if (showMoveDialog && activeBookId != null) {
        AlertDialog(
            onDismissRequest = { showMoveDialog = false },
            title = { Text("移动已选 ${selectedIds.size} 个单词到...") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    state.books.filter { it.id != activeBookId }.forEach { target ->
                        OutlinedButton(
                            onClick = {
                                onBulkMove(activeBookId, selectedIds.toList(), target.id)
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
                        speechLang = state.settings.speechLang,
                        centered = false,
                        audioOwner = AudioOwner.PREVIEW,
                    )
                    Text(relCard.meaning, style = MaterialTheme.typography.bodyMedium)
                }
            },
        )
    }
}
