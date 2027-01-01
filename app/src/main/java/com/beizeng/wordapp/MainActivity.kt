package com.beizeng.wordapp

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.beizeng.wordapp.audio.WalkmanController
import com.beizeng.wordapp.model.WordCard
import com.beizeng.wordapp.ui.MainViewModel
import com.beizeng.wordapp.ui.components.ImportDialog
import com.beizeng.wordapp.ui.components.QuickSearchDialog
import com.beizeng.wordapp.ui.components.WalkmanSheet
import com.beizeng.wordapp.ui.components.WordEditDialog
import com.beizeng.wordapp.ui.screens.*
import com.beizeng.wordapp.ui.theme.BeizengWordTheme
import com.beizeng.wordapp.ui.theme.WordAppTheme

private enum class AppTab(val label: String, val icon: ImageVector) {
    DASHBOARD("概览", Icons.Rounded.Home),
    LEARN("学新词", Icons.Rounded.AutoStories),
    REVIEW("复习", Icons.Rounded.Replay),
    BOOKS("词书", Icons.Rounded.MenuBook),
    SETTINGS("设置", Icons.Rounded.Settings),
}

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: MainViewModel = viewModel()
            val state by vm.uiState.collectAsStateWithLifecycle()

            BeizengWordTheme(
                themeId = state.settings.theme,
                fontScaleId = state.settings.fontScale,
            ) {
                val palette = WordAppTheme.palette
                LaunchedEffect(palette.isDark) {
                    enableEdgeToEdge(
                        statusBarStyle = if (palette.isDark) {
                            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                        },
                        navigationBarStyle = if (palette.isDark) {
                            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                        },
                    )
                }

                BeizengWordAppRoot(vm = vm)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BeizengWordAppRoot(vm: MainViewModel) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val walkmanState by WalkmanController.state.collectAsStateWithLifecycle()
    val palette = WordAppTheme.palette
    val context = LocalContext.current

    var currentTab by remember { mutableStateOf(AppTab.DASHBOARD) }
    var reviewHardOnly by remember { mutableStateOf(false) }

    var showSearch by remember { mutableStateOf(false) }
    var showWalkman by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    var editingCard by remember { mutableStateOf<WordCard?>(null) }
    var addingNewWord by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        showWalkman = true
    }

    fun openWalkmanSafely() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            showWalkman = true
        }
    }

    LaunchedEffect(Unit) {
        vm.toastEvents.collect { msg ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message = msg, duration = SnackbarDuration.Short)
        }
    }

    Scaffold(
        containerColor = palette.bg,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = palette.surface,
                    titleContentColor = palette.text,
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "倍增词典",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Surface(
                            shape = CircleShape,
                            color = palette.learnSoft,
                        ) {
                            Text(
                                text = "×${state.settings.intervalMultiplier}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.learn,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { showSearch = true }) {
                        Icon(Icons.Rounded.Search, contentDescription = "全局离线查词", tint = palette.text)
                    }
                    IconButton(onClick = { openWalkmanSafely() }) {
                        Box {
                            Icon(
                                imageVector = Icons.Rounded.Headphones,
                                contentDescription = "随身磨耳朵电台",
                                tint = if (walkmanState.isPlaying) palette.review else palette.text,
                            )
                            if (walkmanState.isPlaying) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(palette.ok),
                                )
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = palette.surface,
                tonalElevation = 0.dp,
            ) {
                AppTab.entries.forEach { tab ->
                    val selected = currentTab == tab
                    val badgeCount = when (tab) {
                        AppTab.LEARN -> state.remainingNewToday
                        AppTab.REVIEW -> state.dueAllCount
                        else -> 0
                    }
                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            if (tab == AppTab.REVIEW) reviewHardOnly = false
                            currentTab = tab
                            vm.refreshToday()
                        },
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (badgeCount > 0) {
                                        Badge(
                                            containerColor = if (tab == AppTab.LEARN) palette.learn else palette.review,
                                            contentColor = Color.White,
                                        ) {
                                            Text(if (badgeCount > 99) "99+" else "$badgeCount")
                                        }
                                    }
                                }
                            ) {
                                Icon(tab.icon, contentDescription = tab.label)
                            }
                        },
                        label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (!state.ready) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(color = palette.learn)
                        Text("正在加载本地词库与离线语音...", style = MaterialTheme.typography.bodyMedium, color = palette.muted)
                    }
                }
            } else {
                when (currentTab) {
                    AppTab.DASHBOARD -> DashboardScreen(
                        state = state,
                        onSelectBook = vm::selectBook,
                        onGoLearn = { currentTab = AppTab.LEARN },
                        onGoReview = { hardOnly ->
                            reviewHardOnly = hardOnly
                            currentTab = AppTab.REVIEW
                        },
                        onOpenWalkman = { openWalkmanSafely() },
                        onOpenImport = { showImport = true },
                        onGoSettings = { currentTab = AppTab.SETTINGS },
                    )

                    AppTab.LEARN -> LearnScreen(
                        state = state,
                        speechEngine = vm.speechEngine,
                        onChangeStudyMode = { mode -> vm.updateSettings { it.copy(studyMode = mode.id) } },
                        onToggleStar = vm::toggleStar,
                        onSaveNote = vm::updateNote,
                        onEditCard = { editingCard = it },
                        onCommitLearnGraduation = vm::commitLearnGraduation,
                        onUndoLearnGraduation = vm::undoLearnGraduation,
                        onGoDashboard = { currentTab = AppTab.DASHBOARD },
                        onGoReview = {
                            reviewHardOnly = false
                            currentTab = AppTab.REVIEW
                        },
                        onGoBooks = { currentTab = AppTab.BOOKS },
                        onShowToast = vm::showToast,
                    )

                    AppTab.REVIEW -> ReviewScreen(
                        state = state,
                        initialHardOnly = reviewHardOnly,
                        speechEngine = vm.speechEngine,
                        onChangeStudyMode = { mode -> vm.updateSettings { it.copy(studyMode = mode.id) } },
                        onToggleStar = vm::toggleStar,
                        onSaveNote = vm::updateNote,
                        onEditCard = { editingCard = it },
                        onCommitReviewRating = vm::commitReviewRating,
                        onUndoReviewRating = vm::undoReviewRating,
                        onGoDashboard = { currentTab = AppTab.DASHBOARD },
                        onGoLearn = { currentTab = AppTab.LEARN },
                        onShowToast = vm::showToast,
                    )

                    AppTab.BOOKS -> BooksScreen(
                        state = state,
                        speechEngine = vm.speechEngine,
                        onSelectBook = vm::selectBook,
                        onCreateBook = vm::createBook,
                        onInstallBuiltInPack = vm::installBuiltInPack,
                        onRenameBook = vm::renameBook,
                        onResetBookProgress = vm::resetBookProgress,
                        onDeleteBook = vm::deleteBook,
                        onOpenAddWord = { addingNewWord = true },
                        onOpenEditWord = { editingCard = it },
                        onToggleStar = vm::toggleStar,
                        onDeleteWord = vm::deleteWord,
                        onBulkDelete = vm::bulkDeleteWords,
                        onBulkMove = vm::bulkMoveWords,
                        onBulkReset = vm::bulkResetWords,
                        onBulkStar = vm::bulkStarWords,
                        onOpenImport = { showImport = true },
                        onOpenWalkmanWithWords = { title, words ->
                            vm.prepareWalkmanPlaylist(title, words)
                            openWalkmanSafely()
                        },
                        onExportBookJson = vm::exportBookJson,
                        onShowToast = vm::showToast,
                    )

                    AppTab.SETTINGS -> SettingsScreen(
                        state = state,
                        speechEngine = vm.speechEngine,
                        onUpdateSettings = vm::updateSettings,
                        onExportBackupJson = vm::exportBackupJson,
                        onRestoreBackupJson = { raw -> vm.restoreBackupJson(raw) },
                        onShowToast = vm::showToast,
                    )
                }
            }
        }
    }

    // Overlays & Modals
    if (showSearch) {
        QuickSearchDialog(
            books = state.books,
            words = state.words,
            settings = state.settings,
            speechEngine = vm.speechEngine,
            onScheduleReview = vm::scheduleForTodayReview,
            onDismiss = { showSearch = false },
        )
    }

    if (showWalkman) {
        WalkmanSheet(
            books = state.books,
            allWords = state.words,
            activeBookWords = state.activeBookWords,
            todayKey = state.todayKey,
            settings = state.settings,
            speechEngine = vm.speechEngine,
            onDismiss = { showWalkman = false },
        )
    }

    if (showImport) {
        ImportDialog(
            books = state.books,
            activeBookId = state.activeBook?.id,
            onImportWords = { targetBookId, newBookName, entries, overwrite ->
                vm.importWords(targetBookId, newBookName, entries, overwrite) {
                    showImport = false
                }
            },
            onRestoreBackup = { raw ->
                vm.restoreBackupJson(raw) { showImport = false }
            },
            onDismiss = { showImport = false },
        )
    }

    if (addingNewWord && state.activeBook != null) {
        WordEditDialog(
            initialCard = null,
            speechLang = state.settings.speechLang,
            onDismiss = { addingNewWord = false },
            onSave = { entry, note ->
                vm.addWord(state.activeBook!!.id, entry)
                if (note.isNotBlank()) vm.showToast("已添加单词（如需添加笔记请在卡片中保存）")
                addingNewWord = false
            },
        )
    }

    editingCard?.let { card ->
        WordEditDialog(
            initialCard = card,
            speechLang = state.settings.speechLang,
            onDismiss = { editingCard = null },
            onSave = { entry, note ->
                val updated = card.copy(
                    word = entry.word,
                    phonetic = entry.phonetic,
                    meaning = entry.meaning,
                    example = entry.example,
                    pronunciations = entry.pronunciations,
                    englishMeaning = entry.englishMeaning,
                    examples = entry.examples,
                    wordForms = entry.wordForms,
                    collocations = entry.collocations,
                    derivatives = entry.derivatives,
                    synonyms = entry.synonyms,
                    note = note,
                )
                vm.saveWord(updated)
                vm.showToast("单词已更新")
                editingCard = null
            },
        )
    }
}
