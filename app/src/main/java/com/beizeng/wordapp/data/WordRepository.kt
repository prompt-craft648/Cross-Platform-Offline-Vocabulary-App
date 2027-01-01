package com.beizeng.wordapp.data

import android.content.Context
import androidx.room.withTransaction
import com.beizeng.wordapp.core.DateUtil
import com.beizeng.wordapp.data.db.*
import com.beizeng.wordapp.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import kotlin.math.max

class WordRepository(
    private val context: Context,
    private val db: AppDatabase,
    private val settingsRepo: SettingsRepository,
) {
    private val dao = db.wordDao()
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    val booksFlow: Flow<List<WordBook>> = dao.observeBooks().map { list -> list.map { it.toModel() } }
    val wordsFlow: Flow<List<WordCard>> = dao.observeAllWords().map { list -> list.map { it.toModel() } }
    val dailyLogsFlow: Flow<List<DailyLog>> = dao.observeDailyLogs().map { list -> list.map { it.toModel() } }
    val settingsFlow: Flow<AppSettings> = settingsRepo.settingsFlow

    fun getBuiltInPacks(): List<BuiltInBookPack> = BuiltInPackLoader.loadPacks(context)

    suspend fun ensureInitialized() = withContext(Dispatchers.IO) {
        if (!settingsRepo.isStarterSeeded()) {
            val packs = BuiltInPackLoader.loadPacks(context)
            val starter = packs.firstOrNull()
            if (starter != null) {
                val book = installBuiltInPack(starter)
                settingsRepo.updateSettings { it.copy(activeBookId = book.id) }
            }
            settingsRepo.markStarterSeeded()
        } else {
            val books = dao.getAllBooks()
            val cur = settingsRepo.getSettings()
            if (books.isNotEmpty() && (cur.activeBookId == null || books.none { it.id == cur.activeBookId })) {
                settingsRepo.updateSettings { it.copy(activeBookId = books.first().id) }
            }
        }
    }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings): AppSettings =
        settingsRepo.updateSettings(transform)

    suspend fun createBook(name: String, description: String = ""): WordBook = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val book = WordBook(
            id = "book-${UUID.randomUUID()}",
            name = name.trim(),
            description = description,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsertBook(WordBookEntity.fromModel(book))
        settingsRepo.updateSettings { it.copy(activeBookId = book.id) }
        book
    }

    suspend fun installBuiltInPack(pack: BuiltInBookPack): WordBook = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val bookId = "book-${UUID.randomUUID()}"
        val book = WordBook(
            id = bookId,
            name = pack.name,
            description = pack.description,
            createdAt = now,
            updatedAt = now,
        )
        val cards = pack.items.mapIndexed { idx, item ->
            WordCard(
                id = "word-${UUID.randomUUID()}",
                bookId = bookId,
                word = item.word,
                phonetic = item.pronunciations.firstOrNull()?.phonetic.orEmpty(),
                meaning = item.meaning,
                example = item.examples.firstOrNull()?.en.orEmpty(),
                pronunciations = item.pronunciations,
                englishMeaning = item.englishMeaning,
                examples = item.examples,
                wordForms = item.wordForms,
                collocations = item.collocations,
                derivatives = item.derivatives,
                synonyms = item.synonyms,
                createdAt = now + idx,
            )
        }
        db.withTransaction {
            dao.upsertBook(WordBookEntity.fromModel(book))
            dao.upsertWords(cards.map { WordCardEntity.fromModel(it) })
        }
        settingsRepo.updateSettings { it.copy(activeBookId = bookId) }
        book
    }

    suspend fun renameBook(bookId: String, newName: String) = withContext(Dispatchers.IO) {
        val existing = dao.getAllBooks().firstOrNull { it.id == bookId } ?: return@withContext
        dao.upsertBook(existing.copy(name = newName.trim(), updatedAt = System.currentTimeMillis()))
    }

    suspend fun resetBookProgress(bookId: String) = withContext(Dispatchers.IO) {
        dao.resetBookProgress(bookId)
    }

    suspend fun deleteBook(bookId: String) = withContext(Dispatchers.IO) {
        db.withTransaction {
            dao.deleteWordsByBook(bookId)
            dao.deleteBookById(bookId)
        }
        val remaining = dao.getAllBooks()
        val cur = settingsRepo.getSettings()
        if (cur.activeBookId == bookId) {
            settingsRepo.updateSettings { it.copy(activeBookId = remaining.firstOrNull()?.id) }
        }
    }

    suspend fun addWord(bookId: String, entry: ParsedWordEntry): WordCard = withContext(Dispatchers.IO) {
        val card = WordCard(
            id = "word-${UUID.randomUUID()}",
            bookId = bookId,
            word = entry.word.trim(),
            phonetic = entry.pronunciations.firstOrNull()?.phonetic ?: entry.phonetic,
            meaning = entry.meaning.trim(),
            example = entry.examples.firstOrNull()?.en ?: entry.example,
            pronunciations = entry.pronunciations,
            englishMeaning = entry.englishMeaning,
            examples = entry.examples,
            wordForms = entry.wordForms,
            collocations = entry.collocations,
            derivatives = entry.derivatives,
            synonyms = entry.synonyms,
            createdAt = System.currentTimeMillis(),
        )
        dao.upsertWord(WordCardEntity.fromModel(card))
        card
    }

    suspend fun saveWord(card: WordCard) = withContext(Dispatchers.IO) {
        dao.upsertWord(WordCardEntity.fromModel(card))
    }

    suspend fun deleteWord(wordId: String) = withContext(Dispatchers.IO) {
        dao.deleteWordById(wordId)
    }

    suspend fun bulkDeleteWords(wordIds: List<String>) = withContext(Dispatchers.IO) {
        if (wordIds.isNotEmpty()) dao.deleteWordsByIds(wordIds)
    }

    suspend fun bulkMoveWords(wordIds: List<String>, targetBookId: String) = withContext(Dispatchers.IO) {
        if (wordIds.isNotEmpty()) dao.moveWordsToBook(wordIds, targetBookId)
    }

    suspend fun bulkResetWords(wordIds: List<String>) = withContext(Dispatchers.IO) {
        if (wordIds.isNotEmpty()) dao.resetWordsProgress(wordIds)
    }

    suspend fun bulkStarWords(wordIds: List<String>, starred: Boolean) = withContext(Dispatchers.IO) {
        if (wordIds.isNotEmpty()) dao.updateWordsStarred(wordIds, starred)
    }

    suspend fun commitCardAndLog(
        card: WordCard,
        dateKey: String,
        newLearnedDelta: Int = 0,
        reviewedDelta: Int = 0,
        forgotDelta: Int = 0,
        fuzzyDelta: Int = 0,
        knownDelta: Int = 0,
        studySecondsDelta: Int = 0,
    ) = withContext(Dispatchers.IO) {
        db.withTransaction {
            dao.upsertWord(WordCardEntity.fromModel(card))
            val hasLog = newLearnedDelta != 0 || reviewedDelta != 0 || forgotDelta != 0 ||
                fuzzyDelta != 0 || knownDelta != 0 || studySecondsDelta != 0
            if (hasLog) {
                val cur = dao.getDailyLog(dateKey)
                val next = DailyLogEntity(
                    date = dateKey,
                    newLearned = max(0, (cur?.newLearned ?: 0) + newLearnedDelta),
                    reviewed = max(0, (cur?.reviewed ?: 0) + reviewedDelta),
                    forgot = max(0, (cur?.forgot ?: 0) + forgotDelta),
                    fuzzy = max(0, (cur?.fuzzy ?: 0) + fuzzyDelta),
                    known = max(0, (cur?.known ?: 0) + knownDelta),
                    studySeconds = max(0, (cur?.studySeconds ?: 0) + studySecondsDelta),
                )
                dao.upsertDailyLog(next)
            }
        }
    }

    suspend fun importEntries(
        targetBookId: String?,
        newBookName: String?,
        entries: List<ParsedWordEntry>,
        overwriteDuplicates: Boolean,
    ): Triple<Int, Int, Int> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val bookId = if (targetBookId != null) {
            targetBookId
        } else {
            val b = createBook(newBookName?.trim().orEmpty().ifEmpty { "导入词书-${DateUtil.todayKey()}" }, "导入于 ${DateUtil.todayKey()}")
            b.id
        }

        val existingMap = dao.getWordsByBook(bookId)
            .associateBy { it.word.lowercase() }
            .toMutableMap()

        val toUpsert = mutableListOf<WordCardEntity>()
        var added = 0
        var updated = 0
        var skipped = 0

        entries.forEachIndexed { idx, entry ->
            val key = entry.word.lowercase()
            val prev = existingMap[key]?.toModel()
            if (prev != null) {
                if (overwriteDuplicates) {
                    val merged = prev.copy(
                        word = entry.word,
                        phonetic = entry.phonetic.ifBlank { prev.phonetic },
                        meaning = entry.meaning,
                        example = entry.example.ifBlank { prev.example },
                        pronunciations = entry.pronunciations.ifEmpty { prev.pronunciations },
                        englishMeaning = entry.englishMeaning.ifBlank { prev.englishMeaning },
                        examples = entry.examples.ifEmpty { prev.examples },
                        wordForms = entry.wordForms.ifEmpty { prev.wordForms },
                        collocations = entry.collocations.ifEmpty { prev.collocations },
                        derivatives = entry.derivatives.ifEmpty { prev.derivatives },
                        synonyms = entry.synonyms.ifEmpty { prev.synonyms },
                    )
                    val ent = WordCardEntity.fromModel(merged)
                    existingMap[key] = ent
                    toUpsert += ent
                    updated++
                } else {
                    skipped++
                }
            } else {
                val fresh = WordCard(
                    id = "word-${UUID.randomUUID()}",
                    bookId = bookId,
                    word = entry.word,
                    phonetic = entry.pronunciations.firstOrNull()?.phonetic ?: entry.phonetic,
                    meaning = entry.meaning,
                    example = entry.examples.firstOrNull()?.en ?: entry.example,
                    pronunciations = entry.pronunciations,
                    englishMeaning = entry.englishMeaning,
                    examples = entry.examples,
                    wordForms = entry.wordForms,
                    collocations = entry.collocations,
                    derivatives = entry.derivatives,
                    synonyms = entry.synonyms,
                    createdAt = now + idx,
                )
                val ent = WordCardEntity.fromModel(fresh)
                existingMap[key] = ent
                toUpsert += ent
                added++
            }
        }

        if (toUpsert.isNotEmpty()) {
            db.withTransaction {
                toUpsert.chunked(400).forEach { chunk ->
                    dao.upsertWords(chunk)
                }
            }
        }
        settingsRepo.updateSettings { it.copy(activeBookId = bookId) }
        Triple(added, updated, skipped)
    }

    suspend fun exportBackupJson(): String = withContext(Dispatchers.IO) {
        val nextSettings = settingsRepo.updateSettings { it.copy(lastBackupAt = System.currentTimeMillis()) }
        val payload = BackupPayload(
            version = 1,
            exportedAt = System.currentTimeMillis(),
            settings = nextSettings,
            books = dao.getAllBooks().map { it.toModel() },
            words = dao.getAllWords().map { it.toModel() },
            dailyLogs = dao.getAllDailyLogs().map { it.toModel() },
        )
        json.encodeToString(payload)
    }

    suspend fun exportBookJson(bookId: String): String = withContext(Dispatchers.IO) {
        val list = dao.getWordsByBook(bookId).map { w ->
            val m = w.toModel()
            BuiltInRichItem(
                word = m.word,
                pronunciations = m.pronunciations,
                meaning = m.meaning,
                englishMeaning = m.englishMeaning,
                examples = m.examples,
                wordForms = m.wordForms,
                collocations = m.collocations,
                derivatives = m.derivatives,
                synonyms = m.synonyms,
            )
        }
        json.encodeToString(list)
    }

    suspend fun restoreBackupJson(rawJson: String): BackupPayload = withContext(Dispatchers.IO) {
        val payload = json.decodeFromString<BackupPayload>(rawJson)
        require(payload.version == 1) { "不支持的备份文件版本" }
        db.withTransaction {
            dao.clearBooks()
            dao.clearWords()
            dao.clearDailyLogs()
            dao.upsertBooks(payload.books.map { WordBookEntity.fromModel(it) })
            dao.upsertWords(payload.words.map { WordCardEntity.fromModel(it) })
            dao.upsertDailyLogs(payload.dailyLogs.map { DailyLogEntity.fromModel(it) })
        }
        settingsRepo.replaceSettings(payload.settings)
        payload
    }
}
