package com.beizeng.wordapp.core

import com.beizeng.wordapp.model.AppSettings
import com.beizeng.wordapp.model.BackupInspection
import com.beizeng.wordapp.model.BackupPayload
import com.beizeng.wordapp.model.FontScale
import com.beizeng.wordapp.model.LearnOrder
import com.beizeng.wordapp.model.ReviewOrder
import com.beizeng.wordapp.model.StudyMode
import com.beizeng.wordapp.model.ThemePreset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import java.time.LocalDate

/**
 * Pure JVM strict backup validator (P0-01, P0-08, P1-05).
 * Explicitly rejects `{}` empty JSON objects, unknown versions, duplicate IDs,
 * orphan words, blank meanings, invalid statuses/dates/negatives, and empty backups overwriting non-empty DBs.
 * Normalizes word statuses to strict lowercase wire values and sanitizes AppSettings bounds.
 */
object BackupValidator {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
        allowSpecialFloatingPointValues = true
    }

    private val validStatuses = setOf("new", "learning", "review", "mastered")
    private val isoDateRegex = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    private fun requireIsoDate(value: String, errorMsg: String) {
        require(isoDateRegex.matches(value)) { errorMsg }
        runCatching { LocalDate.parse(value) }.getOrElse {
            throw IllegalArgumentException(errorMsg)
        }
    }

    private fun sanitizeSettings(
        s: AppSettings,
        bookIds: Set<String>,
        fallbackBookId: String?,
    ): AppSettings {
        val safeActiveBookId = s.activeBookId?.takeIf { it in bookIds } ?: fallbackBookId
        val safeRate = if (s.speechRate.isFinite()) s.speechRate.coerceIn(0.6f, 1.4f) else 0.95f
        val safeMult = if (s.intervalMultiplier.isFinite()) s.intervalMultiplier.coerceIn(1.1, 3.0) else 1.5
        return s.copy(
            activeBookId = safeActiveBookId,
            dailyNewLimit = s.dailyNewLimit.coerceIn(1, 500),
            dailyReviewLimit = s.dailyReviewLimit.coerceIn(1, 2000),
            intervalMultiplier = safeMult,
            masteryThresholdDays = s.masteryThresholdDays.coerceIn(1, 3650),
            learnRepeats = s.learnRepeats.coerceIn(1, 10),
            speechLang = if (s.speechLang == "en-GB") "en-GB" else "en-US",
            speechRate = safeRate,
            bluetoothPreRollMs = s.bluetoothPreRollMs.coerceIn(0, 2000),
            theme = ThemePreset.fromId(s.theme).id,
            studyMode = StudyMode.fromId(s.studyMode).id,
            learnOrder = LearnOrder.fromId(s.learnOrder).id,
            reviewOrder = ReviewOrder.fromId(s.reviewOrder).id,
            fontScale = FontScale.fromId(s.fontScale).id,
        )
    }

    fun validate(
        rawJson: String,
        currentWordCount: Int,
        currentBookCount: Int,
    ): Result<Pair<BackupInspection, BackupPayload>> = runCatching {
        val trimmed = rawJson.removePrefix("\uFEFF").trim()
        require(trimmed.startsWith("{")) { "备份文件必须是一个 JSON 对象" }
        val root = json.parseToJsonElement(trimmed) as? JsonObject
            ?: throw IllegalArgumentException("无法解析 JSON 对象")

        require("version" in root) { "缺少必填字段 version，不是有效的倍增词典备份" }
        require("books" in root && root["books"] is JsonArray) { "缺少必填数组字段 books" }
        require("words" in root && root["words"] is JsonArray) { "缺少必填数组字段 words" }
        require("dailyLogs" in root && root["dailyLogs"] is JsonArray) { "缺少必填数组字段 dailyLogs" }

        val verPrim = root["version"] as? JsonPrimitive
        val parsedVer = verPrim?.content?.toIntOrNull()
            ?: throw IllegalArgumentException("version 字段格式非法")
        require(parsedVer == 1) { "不支持的备份版本：v$parsedVer" }

        // Single-pass decode directly from the parsed JsonObject tree
        val payload = json.decodeFromJsonElement<BackupPayload>(root)
        require(payload.version == 1) { "不支持的备份版本：v${payload.version}" }

        // Duplicate & blank ID / content checks
        require(payload.books.all { it.id.isNotBlank() && it.name.isNotBlank() }) { "存在空的词书 ID 或名称" }
        require(payload.books.distinctBy { it.id }.size == payload.books.size) { "备份中包含重复的词书 ID" }
        require(payload.words.all { it.id.isNotBlank() && it.word.isNotBlank() && it.meaning.isNotBlank() }) {
            "存在空的单词 ID、词头或释义"
        }
        require(payload.words.distinctBy { it.id }.size == payload.words.size) { "备份中包含重复的单词 ID" }
        require(payload.dailyLogs.distinctBy { it.date }.size == payload.dailyLogs.size) { "备份中包含重复的日期日志" }

        // Foreign-key integrity (no orphan words)
        val bookIds = payload.books.map { it.id }.toSet()
        require(payload.words.all { it.bookId in bookIds }) { "存在找不到所属词书的孤儿单词" }

        // Field sanity checks & strict lowercase status normalization (P0-08, P1-05)
        val normalizedWords = payload.words.map { w ->
            val normStatus = w.status.trim().lowercase()
            require(normStatus in validStatuses) { "单词「${w.word}」状态值非法：${w.status}" }
            require(w.intervalDays in 0..36500) { "单词「${w.word}」复习间隔超出合理范围" }
            require(w.reps >= 0 && w.lapses >= 0) { "单词「${w.word}」复习或遗忘次数不能为负" }
            w.nextReviewDate?.let { d ->
                requireIsoDate(d, "单词「${w.word}」复习日期格式非法：$d")
            }
            w.learnedDate?.let { d ->
                requireIsoDate(d, "单词「${w.word}」初学日期格式非法：$d")
            }
            if (normStatus != w.status) w.copy(status = normStatus) else w
        }
        for (l in payload.dailyLogs) {
            requireIsoDate(l.date, "学习日志日期格式非法：${l.date}")
            require(
                l.newLearned >= 0 && l.reviewed >= 0 && l.forgot >= 0 &&
                    l.fuzzy >= 0 && l.known >= 0 && l.studySeconds >= 0
            ) {
                "学习日志 ${l.date} 包含非法负值"
            }
        }

        // Refuse empty backup overwriting non-empty database
        if (payload.books.isEmpty() && payload.words.isEmpty() && payload.dailyLogs.isEmpty() &&
            (currentWordCount > 0 || currentBookCount > 0)
        ) {
            throw IllegalArgumentException("备份文件内容为空，已拦截以防清空当前本地词库")
        }

        val sanitizedPayload = payload.copy(
            settings = sanitizeSettings(payload.settings, bookIds, payload.books.firstOrNull()?.id),
            words = normalizedWords,
        )

        val warnings = buildList {
            if (currentWordCount > 0 && sanitizedPayload.words.size < currentWordCount) {
                add("备份词数（${sanitizedPayload.words.size}）少于当前本机词数（$currentWordCount），恢复将覆盖现有数据")
            }
        }

        BackupInspection(
            version = sanitizedPayload.version,
            bookCount = sanitizedPayload.books.size,
            wordCount = sanitizedPayload.words.size,
            logCount = sanitizedPayload.dailyLogs.size,
            exportedAt = sanitizedPayload.exportedAt,
            warnings = warnings,
        ) to sanitizedPayload
    }
}
