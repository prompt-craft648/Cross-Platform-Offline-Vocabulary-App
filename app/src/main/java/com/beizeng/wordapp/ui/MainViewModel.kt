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
    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    private val builtInPacks: List<BuiltInBookPack> = repo.getBuiltInPacks()

    val uiState: StateFlow<MainUiState> = combine(
        _ready,
        _todayKey,
        repo.booksFlow,
        repo.wordsFlow,
        repo.dailyLogsFlow,
        repo.settingsFlow,
        speechEngine.status,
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
            builtInPacks = builtInPacks,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = MainUiState(builtInPacks = builtInPacks),
    )

    init {
        viewModelScope.launch {
            repo.ensureInitialized()
            _ready.value = true
        }
        viewModelScope.launch {
            repo.settingsFlow.collect { s ->
                speechEngine.updateSettings(s)
            }
        }
    }

    fun refreshToday() {
        val nowKey = DateUtil.todayKey()
        if (_todayKey.value != nowKey) _todayKey.value = nowKey
        speechEngine.refreshStatus()
    }

    fun showToast(msg: String) {
        _toastEvents.tryEmit(msg)
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            repo.updateSettings(transform)
        }
    }

    fun selectBook(bookId: String) {
        updateSettings { it.copy(activeBookId = bookId) }
    }

    fun createBook(name: String, description: String = "") {
        if (name.isBlank()) return
        viewModelScope.launch {
            repo.createBook(name.trim(), description.trim())
            showToast("已创建词书「${name.trim()}」")
        }
    }

    fun installBuiltInPack(pack: BuiltInBookPack) {
        viewModelScope.launch {
            repo.installBuiltInPack(pack)
            showToast("已离线导入「${pack.name}」（${pack.items.size} 词）")
        }
    }

    fun renameBook(bookId: String, newName: String) {
        if (newName.isBlank()) return
        viewModelScope.launch {
            repo.renameBook(bookId, newName.trim())
            showToast("词书名称已更新")
        }
    }

    fun resetBookProgress(bookId: String) {
        viewModelScope.launch {
            repo.resetBookProgress(bookId)
            showToast("已重置该词书的学习进度")
        }
    }

    fun deleteBook(bookId: String) {
        viewModelScope.launch {
            repo.deleteBook(bookId)
            showToast("词书已删除")
        }
    }

    fun addWord(bookId: String, entry: ParsedWordEntry) {
        viewModelScope.launch {
            repo.addWord(bookId, entry)
            showToast("已添加单词「${entry.word}」")
        }
    }

    fun saveWord(card: WordCard) {
        viewModelScope.launch {
            repo.saveWord(card)
        }
    }

    fun toggleStar(card: WordCard) {
        viewModelScope.launch {
            val next = card.copy(starred = !card.starred)
            repo.saveWord(next)
            showToast(if (next.starred) "已加入难词本" else "已移出难词本")
        }
    }

    fun updateNote(card: WordCard, note: String) {
        viewModelScope.launch {
            repo.saveWord(card.copy(note = note.trim()))
            showToast("记忆笔记已保存")
        }
    }

    fun scheduleForTodayReview(card: WordCard) {
        viewModelScope.launch {
            val today = _todayKey.value
            val updated = card.copy(
                status = if (card.wordStatus == WordStatus.NEW) WordStatus.LEARNING.wire else card.status,
                intervalDays = maxOf(1, card.intervalDays),
                learnedDate = card.learnedDate ?: today,
                nextReviewDate = today,
            )
            repo.saveWord(updated)
            showToast("已将「${card.word}」加入今日复习队列")
        }
    }

    fun deleteWord(wordId: String) {
        viewModelScope.launch {
            repo.deleteWord(wordId)
            showToast("单词已删除")
        }
    }

    fun bulkDeleteWords(ids: List<String>) {
        viewModelScope.launch {
            repo.bulkDeleteWords(ids)
            showToast("已批量删除 ${ids.size} 个单词")
        }
    }

    fun bulkMoveWords(ids: List<String>, targetBookId: String) {
        viewModelScope.launch {
            repo.bulkMoveWords(ids, targetBookId)
            showToast("已移动 ${ids.size} 个单词")
        }
    }

    fun bulkResetWords(ids: List<String>) {
        viewModelScope.launch {
            repo.bulkResetWords(ids)
            showToast("已重置 ${ids.size} 个单词进度")
        }
    }

    fun bulkStarWords(ids: List<String>, starred: Boolean) {
        viewModelScope.launch {
            repo.bulkStarWords(ids, starred)
            showToast(if (starred) "已标记 ${ids.size} 词为难词" else "已取消 ${ids.size} 词难词标记")
        }
    }

    fun commitLearnGraduation(
        updatedCard: WordCard,
        studySecondsDelta: Int,
    ) {
        viewModelScope.launch {
            repo.commitCardAndLog(
                card = updatedCard,
                dateKey = _todayKey.value,
                newLearnedDelta = 1,
                studySecondsDelta = studySecondsDelta,
            )
        }
    }

    fun undoLearnGraduation(
        previousCard: WordCard,
        studySecondsDelta: Int,
    ) {
        viewModelScope.launch {
            repo.commitCardAndLog(
                card = previousCard,
                dateKey = _todayKey.value,
                newLearnedDelta = -1,
                studySecondsDelta = -studySecondsDelta,
            )
        }
    }

    fun commitReviewRating(
        updatedCard: WordCard,
        rating: ReviewRating,
        studySecondsDelta: Int,
    ) {
        viewModelScope.launch {
            repo.commitCardAndLog(
                card = updatedCard,
                dateKey = _todayKey.value,
                reviewedDelta = 1,
                forgotDelta = if (rating == ReviewRating.FORGOT) 1 else 0,
                fuzzyDelta = if (rating == ReviewRating.FUZZY) 1 else 0,
                knownDelta = if (rating == ReviewRating.KNOWN) 1 else 0,
                studySecondsDelta = studySecondsDelta,
            )
        }
    }

    fun undoReviewRating(
        previousCard: WordCard,
        rating: ReviewRating,
        studySecondsDelta: Int,
    ) {
        viewModelScope.launch {
            repo.commitCardAndLog(
                card = previousCard,
                dateKey = _todayKey.value,
                reviewedDelta = -1,
                forgotDelta = if (rating == ReviewRating.FORGOT) -1 else 0,
                fuzzyDelta = if (rating == ReviewRating.FUZZY) -1 else 0,
                knownDelta = if (rating == ReviewRating.KNOWN) -1 else 0,
                studySecondsDelta = -studySecondsDelta,
            )
        }
    }

    fun importWords(
        targetBookId: String?,
        newBookName: String?,
        entries: List<ParsedWordEntry>,
        overwriteDuplicates: Boolean,
        onComplete: () -> Unit = {},
    ) {
        viewModelScope.launch {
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
            onComplete()
        }
    }

    suspend fun exportBackupJson(): String = repo.exportBackupJson()

    suspend fun exportBookJson(bookId: String): String = repo.exportBookJson(bookId)

    fun restoreBackupJson(rawJson: String, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                val payload = repo.restoreBackupJson(rawJson)
                showToast("备份已恢复：${payload.books.size} 本词书、${payload.words.size} 个单词")
                onSuccess()
            } catch (e: Exception) {
                showToast("恢复失败：${e.message ?: "备份格式无效"}")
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
