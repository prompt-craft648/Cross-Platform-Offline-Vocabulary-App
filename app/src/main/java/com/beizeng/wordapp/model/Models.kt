package com.beizeng.wordapp.model

import kotlinx.serialization.Serializable

@Serializable
enum class WordStatus(val wire: String) {
    NEW("new"),
    LEARNING("learning"),
    REVIEW("review"),
    MASTERED("mastered");

    companion object {
        fun fromWire(value: String?): WordStatus = when (value?.lowercase()) {
            "learning" -> LEARNING
            "review" -> REVIEW
            "mastered" -> MASTERED
            else -> NEW
        }
    }
}

enum class ReviewRating { FORGOT, FUZZY, KNOWN }

enum class ReviewAttemptType {
    /** First formal scheduled review today — updates long-term interval & stats. */
    DUE,
    /** Same-session retry after FORGOT/FUZZY — never re-multiplies long-term interval. */
    RETRY,
    /** Voluntary hard-word or post-session drill — never alters formal SRS schedule. */
    DRILL,
}

@Serializable
data class ReviewSessionItem(
    val wordId: String,
    val attemptType: ReviewAttemptType = ReviewAttemptType.DUE,
)

@Serializable
data class PersistedSessionItem(
    val wordId: String,
    val stage: Int = 0,
    val attemptType: ReviewAttemptType = ReviewAttemptType.DUE,
)

data class PersistedStudySession(
    val sessionKey: String, // "learn" | "review"
    val bookId: String?,
    val scope: String,
    val dateKey: String,
    val initialCount: Int,
    val completedCount: Int,
    val items: List<PersistedSessionItem>,
    val missedWordIds: Set<String>,
    val startedAt: Long,
    val updatedAt: Long,
)

data class BookWordSummary(
    val bookId: String,
    val totalCount: Int = 0,
    val newCount: Int = 0,
    val learningCount: Int = 0,
    val reviewCount: Int = 0,
    val masteredCount: Int = 0,
    val dueCount: Int = 0,
)

data class GlobalWordStats(
    val totalCount: Int = 0,
    val learnedCount: Int = 0,
    val masteredCount: Int = 0,
    val dueAllCount: Int = 0,
    val hardWordsCount: Int = 0,
    val notesCount: Int = 0,
)

enum class LearnOutcome { REMEMBER, AGAIN, KNOWN_ALREADY }

enum class StudyMode(val id: String, val label: String) {
    EN_TO_ZH("en-to-zh", "看词想义"),
    QUIZ("quiz", "四选一"),
    LISTEN("listen", "听音辨词"),
    ZH_TO_EN("zh-to-en", "看义想词"),
    SPELL("spell", "拼写默写");

    companion object {
        fun fromId(id: String?): StudyMode = entries.firstOrNull { it.id == id } ?: EN_TO_ZH
    }
}

enum class ThemePreset(val id: String, val label: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "暖白纸张"),
    SEPIA("sepia", "羊皮纸护眼"),
    DARK("dark", "深炭黑夜"),
    FOREST("forest", "静谧墨绿");

    companion object {
        fun fromId(id: String?): ThemePreset = entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

enum class LearnOrder(val id: String, val label: String) {
    SEQUENTIAL("sequential", "按词书原序"),
    RANDOM("random", "随机乱序"),
    SHORT_FIRST("short-first", "短词优先");

    companion object {
        fun fromId(id: String?): LearnOrder = entries.firstOrNull { it.id == id } ?: SEQUENTIAL
    }
}

enum class ReviewOrder(val id: String, val label: String) {
    OVERDUE_FIRST("overdue-first", "到期最早优先"),
    HARD_FIRST("hard-first", "难词易忘优先"),
    RANDOM("random", "随机打乱");

    companion object {
        fun fromId(id: String?): ReviewOrder = entries.firstOrNull { it.id == id } ?: OVERDUE_FIRST
    }
}

enum class FontScale(val id: String, val label: String, val factor: Float) {
    NORMAL("normal", "标准字号", 1.0f),
    LARGE("large", "大号舒适 (+10%)", 1.1f),
    XLARGE("xlarge", "超大护眼 (+20%)", 1.2f);

    companion object {
        fun fromId(id: String?): FontScale = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

@Serializable
data class PronunciationEntry(
    val pos: String? = null,
    val phonetic: String = "",
    val phoneticUS: String? = null,
    val phoneticUK: String? = null,
) {
    fun displayIpa(speechLang: String = "en-US"): String {
        return if (speechLang == "en-GB") {
            phoneticUK?.takeIf { it.isNotBlank() }
                ?: phonetic.takeIf { it.isNotBlank() }
                ?: phoneticUS.orEmpty()
        } else {
            phoneticUS?.takeIf { it.isNotBlank() }
                ?: phonetic.takeIf { it.isNotBlank() }
                ?: phoneticUK.orEmpty()
        }
    }

    fun hasDualAccent(): Boolean =
        !phoneticUS.isNullOrBlank() && !phoneticUK.isNullOrBlank() && phoneticUS != phoneticUK
}

@Serializable
data class ExampleSentence(
    val en: String = "",
    val zh: String = "",
)

@Serializable
data class WordFormEntry(
    val label: String = "",
    val form: String = "",
)

@Serializable
data class CollocationEntry(
    val phrase: String = "",
    val meaning: String = "",
)

@Serializable
data class RelatedWordEntry(
    val word: String = "",
    val pos: String? = null,
    val meaning: String = "",
)

data class LearnSessionItem(
    val wordId: String,
    val stage: Int = 0,
)

@Serializable
data class WordBook(
    val id: String,
    val name: String,
    val description: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class WordCard(
    val id: String,
    val bookId: String,
    val word: String,
    val phonetic: String = "",
    val meaning: String,
    val example: String = "",
    val pronunciations: List<PronunciationEntry> = emptyList(),
    val englishMeaning: String = "",
    val examples: List<ExampleSentence> = emptyList(),
    val wordForms: List<WordFormEntry> = emptyList(),
    val collocations: List<CollocationEntry> = emptyList(),
    val derivatives: List<RelatedWordEntry> = emptyList(),
    val synonyms: List<RelatedWordEntry> = emptyList(),
    val starred: Boolean = false,
    val note: String = "",
    val status: String = "new",
    val intervalDays: Int = 0,
    val reps: Int = 0,
    val lapses: Int = 0,
    val nextReviewDate: String? = null,
    val learnedDate: String? = null,
    val lastReviewedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val wordStatus: WordStatus
        get() = WordStatus.fromWire(status)

    fun effectivePronunciations(): List<PronunciationEntry> {
        if (pronunciations.isNotEmpty()) return pronunciations
        return if (phonetic.isNotBlank()) listOf(PronunciationEntry(phonetic = phonetic)) else emptyList()
    }

    fun effectiveExamples(): List<ExampleSentence> {
        if (examples.isNotEmpty()) return examples
        return if (example.isNotBlank()) listOf(ExampleSentence(en = example, zh = "")) else emptyList()
    }

    fun formattedPhonetics(speechLang: String = "en-US", separator: String = " / "): String {
        val list = effectivePronunciations()
        if (list.isEmpty()) return ""
        return list.joinToString(separator) { p ->
            val ipa = p.displayIpa(speechLang)
            if (!p.pos.isNullOrBlank()) "${p.pos} $ipa" else ipa
        }
    }
}

@Serializable
data class DailyLog(
    val date: String,
    val newLearned: Int = 0,
    val reviewed: Int = 0,
    val forgot: Int = 0,
    val fuzzy: Int = 0,
    val known: Int = 0,
    val studySeconds: Int = 0,
)

@Serializable
data class AppSettings(
    val activeBookId: String? = null,
    val dailyNewLimit: Int = 20,
    val dailyReviewLimit: Int = 100,
    val intervalMultiplier: Double = 1.5,
    val masteryThresholdDays: Int = 18,
    val learnRepeats: Int = 3,
    val showChineseFirst: Boolean = true,
    val autoSpeak: Boolean = false,
    val speechLang: String = "en-US",
    val speechRate: Float = 0.95f,
    val useNeuralVoice: Boolean = true,
    val bluetoothKeepAlive: Boolean = true,
    val bluetoothPreRollMs: Int = 300,
    val theme: String = "system",
    val studyMode: String = "en-to-zh",
    val learnOrder: String = "sequential",
    val reviewOrder: String = "overdue-first",
    val soundEffects: Boolean = true,
    val fontScale: String = "normal",
    val hideExampleZhByDefault: Boolean = false,
    val lastBackupAt: Long? = null,
)

@Serializable
data class BackupPayload(
    val version: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val settings: AppSettings = AppSettings(),
    val books: List<WordBook> = emptyList(),
    val words: List<WordCard> = emptyList(),
    val dailyLogs: List<DailyLog> = emptyList(),
)

data class BackupInspection(
    val version: Int,
    val bookCount: Int,
    val wordCount: Int,
    val logCount: Int,
    val exportedAt: Long = 0L,
    val warnings: List<String> = emptyList(),
)

data class ParsedWordEntry(
    val word: String,
    val phonetic: String = "",
    val meaning: String,
    val example: String = "",
    val pronunciations: List<PronunciationEntry> = emptyList(),
    val englishMeaning: String = "",
    val examples: List<ExampleSentence> = emptyList(),
    val wordForms: List<WordFormEntry> = emptyList(),
    val collocations: List<CollocationEntry> = emptyList(),
    val derivatives: List<RelatedWordEntry> = emptyList(),
    val synonyms: List<RelatedWordEntry> = emptyList(),
    val note: String = "",
)
