package com.beizeng.wordapp

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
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
import kotlinx.coroutines.flow.collectLatest

private enum class AppTab(val label: String, val icon: ImageVector) {
    DASHBOARD("概览", Icons.Rounded.Home),
    LEARN("学新词", Icons.Rounded.AutoStories),
    REVIEW("复习", Icons.Rounded.Replay),
    BOOKS("词书", Icons.AutoMirrored.Rounded.MenuBook),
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

@Composable
private fun BeizengWordAppRoot(vm: MainViewModel) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val walkmanState by WalkmanController.state.collectAsStateWithLifecycle()
    val palette = WordAppTheme.palette
    val context = LocalContext.current

    var currentTabName by rememberSaveable { mutableStateOf(AppTab.DASHBOARD.name) }
    val currentTab = AppTab.entries.firstOrNull { it.name == currentTabName } ?: AppTab.DASHBOARD
    var reviewHardOnly by rememberSaveable { mutableStateOf(false) }

    BackHandler(enabled = currentTab != AppTab.DASHBOARD) {
        currentTabName = AppTab.DASHBOARD.name
    }

    var showSearch by remember { mutableStateOf(false) }
    var showWalkman by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    var editingCard by remember { mutableStateOf<WordCard?>(null) }
    var addingNewWord by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.refreshToday()
    }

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
        vm.toastEvents.collectLatest { msg ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message = msg, duration = SnackbarDuration.Short)
        }
    }

    Scaffold(
        containerColor = palette.bg,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            Column {
                HorizontalDivider(thickness = 0.5.dp, color = palette.border.copy(alpha = 0.7f))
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
                                currentTabName = tab.name
                                vm.refreshToday()
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = when (tab) {
                                    AppTab.REVIEW -> palette.review
                                    else -> palette.learn
                                },
                                selectedTextColor = when (tab) {
                                    AppTab.REVIEW -> palette.review
                                    else -> palette.learn
                                },
                                indicatorColor = when (tab) {
                                    AppTab.REVIEW -> palette.reviewSoft
                                    else -> palette.learnSoft
                                },
                                unselectedIconColor = palette.muted,
                                unselectedTextColor = palette.muted,
                            ),
                            icon = {
                                BadgedBox(
                                    badge = {
                                        if (badgeCount > 0) {
                                            Badge(
                                                containerColor = if (tab == AppTab.LEARN) palette.learn else palette.review,
                                                contentColor = if (tab == AppTab.LEARN) palette.onLearn else palette.onReview,
                                            ) {
                                                Text(if (badgeCount > 99) "99+" else "$badgeCount")
                                            }
                                        }
                                    }
                                ) {
                                    Icon(tab.icon, contentDescription = tab.label, modifier = Modifier.size(22.dp))
                                }
                            },
                            label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
        ) {
            if (!state.ready) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(color = palette.learn, strokeWidth = 2.5.dp)
                        Text("正在加载词库与离线语音...", style = MaterialTheme.typography.bodySmall, color = palette.muted)
                    }
                }
            } else {
                when (currentTab) {
                    AppTab.DASHBOARD -> DashboardScreen(
                        state = state,
                        walkmanPlaying = walkmanState.isPlaying,
                        onSelectBook = vm::selectBook,
                        onGoLearn = { currentTabName = AppTab.LEARN.name },
                        onGoReview = { hardOnly ->
                            reviewHardOnly = hardOnly
                            currentTabName = AppTab.REVIEW.name
                        },
                        onOpenSearch = { showSearch = true },
                        onOpenWalkman = { openWalkmanSafely() },
                        onOpenImport = { showImport = true },
                        onGoSettings = { currentTabName = AppTab.SETTINGS.name },
                    )

                    AppTab.LEARN -> LearnScreen(
                        state = state,
                        speechEngine = vm.speechEngine,
                        onObserveDeckCards = vm::observeDeckCards,
                        onLoadWordsByIds = vm::getWordsByIds,
                        onLoadNewWords = vm::loadNewWordsForLearn,
                        onLoadQuizChoices = vm::loadQuizChoices,
                        onLookupRelatedWord = vm::findWordByExactText,
                        onLoadPersistedSession = { vm.getStudySession("learn") },
                        onSavePersistedSession = vm::saveStudySession,
                        onClearPersistedSession = { vm.clearStudySession("learn") },
                        onChangeStudyMode = { mode -> vm.updateSettings { it.copy(studyMode = mode.id) } },
                        onToggleStar = vm::toggleStar,
                        onSaveNote = vm::updateNote,
                        onEditCard = { editingCard = it },
                        onCommitLearnGraduation = vm::commitLearnGraduation,
                        onUndoLearnGraduation = vm::undoLearnGraduation,
                        onGoDashboard = { currentTabName = AppTab.DASHBOARD.name },
                        onGoReview = {
                            reviewHardOnly = false
                            currentTabName = AppTab.REVIEW.name
                        },
                        onGoBooks = { currentTabName = AppTab.BOOKS.name },
                        onShowToast = vm::showToast,
                    )

                    AppTab.REVIEW -> ReviewScreen(
                        state = state,
                        initialHardOnly = reviewHardOnly,
                        speechEngine = vm.speechEngine,
                        onObserveDeckCards = vm::observeDeckCards,
                        onLoadWordsByIds = vm::getWordsByIds,
                        onLoadDueWords = vm::loadDueWordsForReview,
                        onLoadQuizChoices = vm::loadQuizChoices,
                        onLookupRelatedWord = vm::findWordByExactText,
                        onLoadPersistedSession = vm::getStudySession,
                        onLoadLatestReviewSession = vm::getLatestActiveReviewSession,
                        onSavePersistedSession = vm::saveStudySession,
                        onClearPersistedSession = vm::clearStudySession,
                        onChangeStudyMode = { mode -> vm.updateSettings { it.copy(studyMode = mode.id) } },
                        onToggleStar = vm::toggleStar,
                        onSaveNote = vm::updateNote,
                        onEditCard = { editingCard = it },
                        onCommitReviewAttempt = vm::commitReviewAttempt,
                        onUndoReviewAttempt = vm::undoReviewAttempt,
                        onGoDashboard = { currentTabName = AppTab.DASHBOARD.name },
                        onGoLearn = { currentTabName = AppTab.LEARN.name },
                        onShowToast = vm::showToast,
                    )

                    AppTab.BOOKS -> BooksScreen(
                        state = state,
                        speechEngine = vm.speechEngine,
                        pagingFlow = vm.bookWordsPagingFlow,
                        onQueryChanged = vm::setBookPagingQuery,
                        onObserveWordById = vm::observeWordById,
                        onLoadWordDetail = vm::getWordById,
                        onLookupRelatedWord = vm::findWordByExactText,
                        onGetFilteredWordIds = vm::getFilteredBookWordIds,
                        onGetFilteredWordsForRadio = vm::getFilteredBookWordsForRadio,
                        onSelectBook = vm::selectBook,
                        onCreateBook = vm::createBook,
                        onInstallBuiltInPack = vm::installBuiltInPack,
                        onRenameBook = vm::renameBook,
                        onResetBookProgress = vm::resetBookProgress,
                        onDeleteBook = vm::deleteBook,
                        onOpenAddWord = { if (state.activeBook != null) addingNewWord = true },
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
                        onExportBookCsv = vm::exportBookCsv,
                        onShowToast = vm::showToast,
                    )

                    AppTab.SETTINGS -> SettingsScreen(
                        state = state,
                        speechEngine = vm.speechEngine,
                        onUpdateSettings = vm::updateSettings,
                        onBuildBackupJson = vm::buildBackupJson,
                        onMarkBackupCompleted = vm::markBackupCompleted,
                        onInspectBackupJson = vm::inspectBackupJson,
                        onRestoreBackupJson = vm::restoreBackupJson,
                        onRetryNeuralSpeech = vm::retryNeuralSpeech,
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
            settings = state.settings,
            speechEngine = vm.speechEngine,
            onSearch = vm::searchWords,
            onLookupRelatedWord = vm::findWordByExactText,
            onScheduleReview = vm::scheduleForTodayReview,
            onDismiss = { showSearch = false },
        )
    }

    if (showWalkman) {
        WalkmanSheet(
            books = state.books,
            settings = state.settings,
            speechEngine = vm.speechEngine,
            onLoadPlaylist = vm::loadWalkmanPlaylist,
            onDismiss = { showWalkman = false },
        )
    }

    if (showImport) {
        ImportDialog(
            books = state.books,
            currentWordCount = state.totalWordCount,
            activeBookId = state.activeBook?.id,
            onInspectBackup = vm::inspectBackupJson,
            onImportWords = { targetBookId, newBookName, entries, overwrite, onDone ->
                vm.importWords(targetBookId, newBookName, entries, overwrite) { ok ->
                    onDone(ok)
                    if (ok) showImport = false
                }
            },
            onRestoreBackup = { raw, onDone ->
                vm.restoreBackupJson(raw) { ok ->
                    onDone(ok)
                    if (ok) showImport = false
                }
            },
            onDismiss = { showImport = false },
        )
    }

    val activeBook = state.activeBook
    if (addingNewWord && activeBook != null) {
        WordEditDialog(
            initialCard = null,
            speechLang = state.settings.speechLang,
            onDismiss = { addingNewWord = false },
            onSave = { entry, _ ->
                vm.addWord(activeBook.id, entry)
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
                vm.saveEditedWord(updated)
                editingCard = null
            },
        )
    }
}
