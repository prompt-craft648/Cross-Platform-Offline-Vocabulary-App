package com.beizeng.wordapp.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.beizeng.wordapp.WordAppApplication
import com.beizeng.wordapp.audio.SpeechEngine
import com.beizeng.wordapp.audio.SpeechEngineStatus
import com.beizeng.wordapp.audio.WalkmanController
import com.beizeng.wordapp.core.DateUtil
import com.beizeng.wordapp.core.ForecastDay
import com.beizeng.wordapp.data.BuiltInBookPack
import com.beizeng.wordapp.data.WordRepository
import com.beizeng.wordapp.data.db.WordListItemRow
import com.beizeng.wordapp.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.ZonedDateTime

data class BookPagingQuery(
    val bookId: String,
    val filterKey: String,
    val sortKey: String,
    val searchQuery: String,
)

/**
 * Ultra-lightweight UI state (P0-03): ZERO `words: List<WordCard>` in global state!
 * Even with 30,000+ words in SQLite, grading a card only updates tiny SQL aggregates and the 3-card deck.
 */
data class MainUiState(
    val ready: Boolean = false,
    val todayKey: String = DateUtil.todayKey(),
    val books: List<WordBook> = emptyList(),
    val bookSummaries: Map<String, BookWordSummary> = emptyMap(),
    val globalStats: GlobalWordStats = GlobalWordStats(),
    val forecast: List<ForecastDay> = emptyList(),
    val dailyLogs: List<DailyLog> = emptyList(),
    val learnSession: PersistedStudySession? = null,
    val reviewSession: PersistedStudySession? = null,
    val settings: AppSettings = AppSettings(),
    val speechStatus: SpeechEngineStatus = SpeechEngineStatus(),
    val builtInPacks: List<BuiltInBookPack> = emptyList(),
) {
    val activeBook: WordBook?
        get() = books.firstOrNull { it.id == settings.activeBookId } ?: books.firstOrNull()

    val activeBookSummary: BookWordSummary
        get() = activeBook?.let { bookSummaries[it.id] } ?: BookWordSummary(bookId = activeBook?.id.orEmpty())

    val todayLog: DailyLog
        get() = dailyLogs.firstOrNull { it.date == todayKey } ?: DailyLog(todayKey)

    val unseenActiveCount: Int
        get() = activeBookSummary.newCount

    val remainingNewToday: Int
        get() = maxOf(0, minOf(settings.dailyNewLimit - todayLog.newLearned, unseenActiveCount))

    val dueActiveCount: Int
        get() = activeBookSummary.dueCount

    val dueAllCount: Int
        get() = globalStats.dueAllCount

    val hardWordsCount: Int
        get() = globalStats.hardWordsCount

    val totalWordCount: Int
        get() = globalStats.totalCount

    val activeLearnRemainingCount: Int
        get() = learnSession
            ?.takeIf { it.dateKey == todayKey && it.bookId == activeBook?.id && it.items.isNotEmpty() }
            ?.items?.size ?: 0

    val activeReviewRemainingCount: Int
        get() = reviewSession
            ?.takeIf {
                it.dateKey == todayKey &&
                    it.items.isNotEmpty() &&
                    (it.scope != "ACTIVE_BOOK" || it.bookId == activeBook?.id)
            }
            ?.items?.size ?: 0
}

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as WordAppApplication
    private val repo = app.repository
    val speechEngine: SpeechEngine = app.speechEngine

    private val _todayKey = MutableStateFlow(DateUtil.todayKey())
    private val _ready = MutableStateFlow(false)
    private val _builtInPacks = MutableStateFlow<List<BuiltInBookPack>>(emptyList())
    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    private val writeQueue = Channel<suspend () -> Unit>(capacity = Channel.UNLIMITED)

    private val _bookPagingQuery = MutableStateFlow<BookPagingQuery?>(null)

    /**
     * Single non-leaking Paging 3 stream (P1-01): switching books, filters, sorts, or search
     * cancels the previous PagingSource automatically via flatMapLatest!
     */
    val bookWordsPagingFlow: Flow<PagingData<WordListItemRow>> = _bookPagingQuery
        .flatMapLatest { q ->
            if (q == null || q.bookId.isBlank()) {
                flowOf(PagingData.empty())
            } else {
                repo.pagingBookWords(q.bookId, q.filterKey, q.sortKey, q.searchQuery)
            }
        }
        .cachedIn(viewModelScope)

    private val globalStatsFlow: Flow<GlobalWordStats> = _todayKey.flatMapLatest { repo.observeGlobalStats(it) }
    private val bookSummariesFlow: Flow<Map<String, BookWordSummary>> = _todayKey.flatMapLatest { repo.observeBookSummaries(it) }
    private val forecastFlow: Flow<List<ForecastDay>> = _todayKey.flatMapLatest { repo.observeForecast(it, 7) }
    private val learnSessionFlow: Flow<PersistedStudySession?> = repo.observeStudySession("learn")
    private val reviewSessionsFlow: Flow<List<PersistedStudySession>> = repo.observeReviewSessions()

    val uiState: StateFlow<MainUiState> = combine(
        _ready,
        _todayKey,
        repo.booksFlow,
        bookSummariesFlow,
        globalStatsFlow,
        forecastFlow,
        repo.dailyLogsFlow,
        learnSessionFlow,
        reviewSessionsFlow,
        repo.settingsFlow,
        speechEngine.status,
        _builtInPacks,
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        val todayKey = arr[1] as String
        @Suppress("UNCHECKED_CAST")
        val books = arr[2] as List<WordBook>
        @Suppress("UNCHECKED_CAST")
        val reviewSessions = arr[8] as List<PersistedStudySession>
        val settings = arr[9] as AppSettings
        val activeBook = books.firstOrNull { it.id == settings.activeBookId } ?: books.firstOrNull()
        val activeReviewSession = WordRepository.pickLatestActiveReviewSession(
            sessions = reviewSessions,
            todayKey = todayKey,
            activeBookId = activeBook?.id,
        )
        @Suppress("UNCHECKED_CAST")
        MainUiState(
            ready = arr[0] as Boolean,
            todayKey = todayKey,
            books = books,
            bookSummaries = arr[3] as Map<String, BookWordSummary>,
            globalStats = arr[4] as GlobalWordStats,
            forecast = arr[5] as List<ForecastDay>,
            dailyLogs = arr[6] as List<DailyLog>,
            learnSession = arr[7] as PersistedStudySession?,
            reviewSession = activeReviewSession,
            settings = settings,
            speechStatus = arr[10] as SpeechEngineStatus,
            builtInPacks = arr[11] as List<BuiltInBookPack>,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = MainUiState(),
    )

    init {
        viewModelScope.launch {
            try {
                repo.ensureInitialized()
                _builtInPacks.value = repo.getBuiltInPacks()
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                showToast("初始化异常：${err.message ?: "请重启应用"}")
            } finally {
                _ready.value = true
            }
            for (action in writeQueue) {
                try {
                    action()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Throwable) {
                    showToast("操作失败：${err.message ?: "请重试"}")
                }
            }
        }
        viewModelScope.launch {
            repo.settingsFlow.collect { s ->
                speechEngine.updateSettings(s)
            }
        }
        // Lightweight midnight rollover ticker (P1-06): keeps todayKey fresh across 00:00
        viewModelScope.launch {
            while (isActive) {
                val now = ZonedDateTime.now()
                val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
                val waitMs = (Duration.between(now, nextMidnight).toMillis() + 500L).coerceAtLeast(1_000L)
                delay(waitMs)
                syncTodayKey()
            }
        }
    }

    private fun enqueueWrite(block: suspend () -> Unit) {
        writeQueue.trySend(block)
    }

    private suspend fun awaitPendingWrites() {
        val barrier = CompletableDeferred<Unit>()
        if (writeQueue.trySend { barrier.complete(Unit) }.isSuccess) {
            barrier.await()
        }
    }

    private fun syncTodayKey(): String {
        val nowKey = DateUtil.todayKey()
        if (_todayKey.value != nowKey) _todayKey.value = nowKey
        return nowKey
    }

    fun refreshToday() {
        syncTodayKey()
        speechEngine.refreshStatus()
    }

    fun retryNeuralSpeech() {
        speechEngine.retryInitialize()
        showToast("正在重新初始化离线 IPA 神经语音引擎...")
    }

    fun showToast(msg: String) {
        _toastEvents.tryEmit(msg)
    }

    // --- Paging 3 & On-Demand Queries (P0-03, P1-01, P1-13) ---

    fun setBookPagingQuery(
        bookId: String,
        filterKey: String,
        sortKey: String,
        searchQuery: String,
    ) {
        val next = if (bookId.isBlank()) null else BookPagingQuery(bookId, filterKey, sortKey, searchQuery)
        if (_bookPagingQuery.value != next) {
            _bookPagingQuery.value = next
        }
    }

    fun observeWordById(wordId: String): Flow<WordCard?> =
        repo.observeWordById(wordId)

    fun observeDeckCards(ids: List<String>): Flow<Map<String, WordCard>> =
        repo.observeWordsByIds(ids)

    suspend fun getWordById(wordId: String): WordCard? = repo.getWordById(wordId)

    suspend fun getWordsByIds(ids: List<String>): List<WordCard> = repo.getWordsByIds(ids)

    suspend fun findWordByExactText(wordText: String): WordCard? = repo.findWordByExactText(wordText)

    suspend fun searchWords(query: String): List<WordCard> = repo.searchWords(query)

    suspend fun loadQuizChoices(target: WordCard): List<WordCard> = repo.sampleQuizChoices(target, 4)

    suspend fun loadNewWordsForLearn(bookId: String, order: LearnOrder, limit: Int): List<WordCard> =
        repo.getNewWordsForSession(bookId, order, limit)

    suspend fun loadDueWordsForReview(
        scope: String,
        activeBookId: String?,
        todayKey: String,
        order: ReviewOrder,
        limit: Int,
    ): List<WordCard> = repo.getDueWordsForSession(scope, activeBookId, todayKey, order, limit)

    suspend fun getFilteredBookWordIds(
        bookId: String,
        filterKey: String,
        sortKey: String,
        searchQuery: String,
    ): List<String> = repo.getFilteredBookWordIds(bookId, filterKey, sortKey, searchQuery)

    suspend fun getFilteredBookWordsForRadio(
        bookId: String,
        filterKey: String,
        sortKey: String,
        searchQuery: String,
    ): List<WordCard> = repo.getFilteredBookWordsForRadio(bookId, filterKey, sortKey, searchQuery)

    suspend fun loadWalkmanPlaylist(sourceKey: String): List<WordCard> {
        val today = syncTodayKey()
        val st = uiState.value
        return repo.getWalkmanPlaylist(sourceKey, st.activeBook?.id, today)
    }

    // --- Study Session Persistence (P0-07, P1-01, P1-02) ---

    suspend fun getStudySession(sessionKey: String): PersistedStudySession? {
        awaitPendingWrites()
        return repo.getStudySession(sessionKey)
    }

    suspend fun getLatestActiveReviewSession(
        todayKey: String,
        activeBookId: String?,
    ): PersistedStudySession? {
        awaitPendingWrites()
        return repo.getLatestActiveReviewSession(todayKey, activeBookId)
    }

    fun saveStudySession(session: PersistedStudySession) {
        enqueueWrite { repo.saveStudySession(session) }
    }

    fun clearStudySession(sessionKey: String) {
        enqueueWrite { repo.clearStudySession(sessionKey) }
    }

    // --- Settings & Book Mutations ---

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        enqueueWrite { repo.updateSettings(transform) }
    }

    fun selectBook(bookId: String) {
        updateSettings { it.copy(activeBookId = bookId) }
    }

    fun createBook(name: String, description: String = "") {
        if (name.isBlank()) return
        enqueueWrite {
            repo.createBook(name.trim(), description.trim())
            showToast("已创建词书「${name.trim()}」")
        }
    }

    fun installBuiltInPack(pack: BuiltInBookPack) {
        enqueueWrite {
            repo.installBuiltInPack(pack)
            showToast("已离线导入「${pack.name}」（${pack.items.size} 词）")
        }
    }

    fun renameBook(bookId: String, newName: String) {
        if (newName.isBlank()) return
        enqueueWrite {
            repo.renameBook(bookId, newName.trim())
            showToast("词书名称已更新")
        }
    }

    fun resetBookProgress(bookId: String) {
        enqueueWrite {
            repo.resetBookProgress(bookId)
            showToast("已重置该词书的学习进度")
        }
    }

    fun deleteBook(bookId: String) {
        enqueueWrite {
            repo.deleteBook(bookId)
            showToast("词书已删除")
        }
    }

    fun addWord(bookId: String, entry: ParsedWordEntry) {
        enqueueWrite {
            repo.addWord(bookId, entry)
            showToast("已添加单词「${entry.word}」")
        }
    }

    fun saveEditedWord(card: WordCard) {
        enqueueWrite {
            val saved = repo.saveEditedWord(card)
            if (saved) {
                showToast("单词已更新")
            } else {
                showToast("该单词已不存在，未保存修改")
            }
        }
    }

    fun toggleStar(card: WordCard) {
        enqueueWrite {
            val next = !card.starred
            repo.setWordStarred(card.id, next)
            showToast(if (next) "已加入难词收藏" else "已移出难词收藏")
        }
    }

    fun updateNote(card: WordCard, note: String) {
        enqueueWrite {
            repo.setWordNote(card.id, note)
            showToast("记忆笔记已保存")
        }
    }

    fun scheduleForTodayReview(card: WordCard) {
        enqueueWrite {
            val today = DateUtil.todayKey()
            _todayKey.value = today
            val ok = repo.scheduleLearnedWordForTodayReview(card.id, today)
            if (ok) {
                showToast("已将「${card.word}」加入今日复习队列")
            } else {
                showToast("「${card.word}」尚未学过，请先在「学新词」模块学习")
            }
        }
    }

    fun deleteWord(wordId: String) {
        enqueueWrite {
            repo.deleteWord(wordId)
            showToast("单词已删除")
        }
    }

    fun bulkDeleteWords(bookId: String, ids: List<String>) {
        enqueueWrite {
            repo.bulkDeleteWords(bookId, ids)
            showToast("已批量删除 ${ids.size} 个单词")
        }
    }

    fun bulkMoveWords(sourceBookId: String, ids: List<String>, targetBookId: String) {
        enqueueWrite {
            repo.bulkMoveWords(sourceBookId, ids, targetBookId)
            showToast("已移动 ${ids.size} 个单词")
        }
    }

    fun bulkResetWords(bookId: String, ids: List<String>) {
        enqueueWrite {
            repo.bulkResetWords(bookId, ids)
            showToast("已重置 ${ids.size} 个单词进度")
        }
    }

    fun bulkStarWords(bookId: String, ids: List<String>, starred: Boolean) {
        enqueueWrite {
            repo.bulkStarWords(bookId, ids, starred)
            showToast(if (starred) "已标记 ${ids.size} 词为难词" else "已取消 ${ids.size} 词难词标记")
        }
    }

    fun commitLearnGraduation(
        wordId: String,
        action: String,
        dateKey: String,
        masteryThresholdDays: Int,
        studySecondsDelta: Int,
        onCommitted: (WordCard?) -> Unit,
    ) {
        enqueueWrite {
            syncTodayKey()
            val prev = repo.commitLearnGraduationAtomic(
                wordId = wordId,
                action = action,
                dateKey = dateKey,
                masteryThresholdDays = masteryThresholdDays,
                studySecondsDelta = studySecondsDelta,
            )
            onCommitted(prev)
        }
    }

    fun undoLearnGraduation(
        previousCard: WordCard,
        originalDateKey: String,
        studySecondsDelta: Int,
    ) {
        enqueueWrite {
            repo.undoLearnGraduationAtomic(previousCard, originalDateKey, studySecondsDelta)
        }
    }

    fun commitReviewAttempt(
        wordId: String,
        rating: ReviewRating,
        attemptType: ReviewAttemptType,
        dateKey: String,
        multiplier: Double,
        masteryThresholdDays: Int,
        studySecondsDelta: Int,
        onCommitted: (WordCard?, Boolean) -> Unit,
    ) {
        enqueueWrite {
            syncTodayKey()
            val (prev, shouldRequeue) = repo.commitReviewAttemptAtomic(
                wordId = wordId,
                rating = rating,
                attemptType = attemptType,
                dateKey = dateKey,
                multiplier = multiplier,
                masteryThresholdDays = masteryThresholdDays,
                studySecondsDelta = studySecondsDelta,
            )
            onCommitted(prev, shouldRequeue)
        }
    }

    fun undoReviewAttempt(
        previousCard: WordCard,
        rating: ReviewRating,
        mutatedSchedule: Boolean,
        originalDateKey: String,
        studySecondsDelta: Int,
    ) {
        enqueueWrite {
            repo.undoReviewAttemptAtomic(previousCard, rating, mutatedSchedule, originalDateKey, studySecondsDelta)
        }
    }

    fun importWords(
        targetBookId: String?,
        newBookName: String?,
        entries: List<ParsedWordEntry>,
        overwriteDuplicates: Boolean,
        onComplete: (Boolean) -> Unit = {},
    ) {
        enqueueWrite {
            try {
                val (added, updated, skipped) = repo.importEntries(
                    targetBookId = targetBookId,
                    newBookName = newBookName,
                    entries = entries,
                    overwriteDuplicates = overwriteDuplicates,
                )
                val summary = buildString {
                    append("导入完成：新增 $added 词")
                    if (updated > 0) append("，覆盖 $updated 词")
                    if (skipped > 0) append("，跳过重复 $skipped 词")
                }
                showToast(summary)
                onComplete(true)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                showToast("导入失败：${e.message ?: "请检查文件格式"}")
                onComplete(false)
            }
        }
    }

    suspend fun buildBackupJson(): String = repo.buildBackupJson()

    fun markBackupCompleted() {
        enqueueWrite { repo.markBackupCompleted() }
    }

    suspend fun exportBookJson(bookId: String): String = repo.exportBookJson(bookId)

    suspend fun exportBookCsv(bookId: String, hardOnly: Boolean = false): String =
        repo.exportBookCsv(bookId, uiState.value.settings.speechLang, hardOnly)

    suspend fun inspectBackupJson(rawJson: String): Result<BackupInspection> =
        repo.inspectBackupJson(rawJson).map { it.first }

    fun restoreBackupJson(rawJson: String, onFinished: (Boolean) -> Unit = {}) {
        enqueueWrite {
            try {
                val payload = repo.restoreBackupJson(rawJson)
                showToast("备份已恢复：${payload.books.size} 本词书、${payload.words.size} 个单词")
                onFinished(true)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                showToast("恢复已拦截：${e.message ?: "备份格式无效"}")
                onFinished(false)
            }
        }
    }

    fun prepareWalkmanPlaylist(title: String, words: List<WordCard>) {
        WalkmanController.setPlaylist(
            title = title,
            words = words,
            defaultRate = uiState.value.settings.speechRate,
        )
    }
}
