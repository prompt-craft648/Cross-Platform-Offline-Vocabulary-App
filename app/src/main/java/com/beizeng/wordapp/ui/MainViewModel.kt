package com.beizeng.wordapp.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.beizeng.wordapp.WordAppApplication
import com.beizeng.wordapp.audio.SpeechEngine
import com.beizeng.wordapp.audio.SpeechEngineStatus
import com.beizeng.wordapp.audio.WalkmanController
import com.beizeng.wordapp.core.DateUtil
import com.beizeng.wordapp.core.SrsEngine
import com.beizeng.wordapp.data.BuiltInBookPack
import com.beizeng.wordapp.model.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class MainUiState(
    val ready: Boolean = false,
    val todayKey: String = DateUtil.todayKey(),
    val books: List<WordBook> = emptyList(),
    val words: List<WordCard> = emptyList(),
    val dailyLogs: List<DailyLog> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val speechStatus: SpeechEngineStatus = SpeechEngineStatus(),
    val builtInPacks: List<BuiltInBookPack> = emptyList(),
) {
    val activeBook: WordBook?
        get() = books.firstOrNull { it.id == settings.activeBookId } ?: books.firstOrNull()

    val activeBookWords: List<WordCard>
        get() = activeBook?.let { b -> words.filter { it.bookId == b.id } } ?: emptyList()

    val todayLog: DailyLog
        get() = dailyLogs.firstOrNull { it.date == todayKey } ?: DailyLog(todayKey)

    val unseenActiveCount: Int
        get() = activeBookWords.count { it.wordStatus == WordStatus.NEW }

    val remainingNewToday: Int
        get() = maxOf(0, minOf(settings.dailyNewLimit - todayLog.newLearned, unseenActiveCount))

    val dueActiveCount: Int
        get() = activeBookWords.count { SrsEngine.isDueForReview(it, todayKey) }

    val dueAllCount: Int
        get() = words.count { SrsEngine.isDueForReview(it, todayKey) }

    val hardWordsCount: Int
        get() = words.count { SrsEngine.isHardWord(it) }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as WordAppApplication
    private val repo = app.repository
    val speechEngine: SpeechEngine = app.speechEngine

    private val _todayKey = MutableStateFlow(DateUtil.todayKey())
    private val _ready = MutableStateFlow(false)
    private val _builtInPacks = MutableStateFlow<List<BuiltInBookPack>>(emptyList())
    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    // Single-consumer serialized write queue prevents concurrent grade/undo/star/note races (P0-06)
    private val writeQueue = Channel<suspend () -> Unit>(capacity = Channel.UNLIMITED)

    val uiState: StateFlow<MainUiState> = combine(
        _ready,
        _todayKey,
        repo.booksFlow,
        repo.wordsFlow,
        repo.dailyLogsFlow,
        repo.settingsFlow,
        speechEngine.status,
        _builtInPacks,
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        MainUiState(
            ready = arr[0] as Boolean,
            todayKey = arr[1] as String,
            books = arr[2] as List<WordBook>,
            words = arr[3] as List<WordCard>,
            dailyLogs = arr[4] as List<DailyLog>,
            settings = arr[5] as AppSettings,
            speechStatus = arr[6] as SpeechEngineStatus,
            builtInPacks = arr[7] as List<BuiltInBookPack>,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = MainUiState(),
    )

    init {
        viewModelScope.launch {
            for (action in writeQueue) {
                runCatching { action() }.onFailure { err ->
                    showToast("操作失败：${err.message ?: "请重试"}")
                }
            }
        }
        viewModelScope.launch {
            repo.ensureInitialized()
            _builtInPacks.value = repo.getBuiltInPacks()
            _ready.value = true
        }
        viewModelScope.launch {
            repo.settingsFlow.collect { s ->
                speechEngine.updateSettings(s)
            }
        }
    }

    private fun enqueueWrite(block: suspend () -> Unit) {
        writeQueue.trySend(block)
    }

    fun refreshToday() {
        val nowKey = DateUtil.todayKey()
        if (_todayKey.value != nowKey) _todayKey.value = nowKey
        speechEngine.refreshStatus()
    }

    fun retryNeuralSpeech() {
        speechEngine.retryInitialize()
        showToast("正在重新初始化离线 IPA 神经语音引擎...")
    }

    fun showToast(msg: String) {
        _toastEvents.tryEmit(msg)
    }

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
            repo.saveEditedWord(card)
            showToast("单词已更新")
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
        viewModelScope.launch {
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

    suspend fun inspectBackupJson(rawJson: String): Result<BackupInspection> =
        repo.inspectBackupJson(rawJson).map { it.first }

    fun restoreBackupJson(rawJson: String, onFinished: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            try {
                val payload = repo.restoreBackupJson(rawJson)
                showToast("备份已恢复：${payload.books.size} 本词书、${payload.words.size} 个单词")
                onFinished(true)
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
