package com.beizeng.wordapp.core

import com.beizeng.wordapp.model.BackupInspection
import com.beizeng.wordapp.model.BackupPayload
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate

/**
 * Pure JVM strict backup validator (P0-01).
 * Explicitly rejects `{}` empty JSON objects, unknown versions, duplicate IDs,
 * orphan words, invalid statuses/dates/negatives, and empty backups overwriting non-empty DBs.
 */
object BackupValidator {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    private val validStatuses = setOf("new", "learning", "review", "mastered")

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

        val payload = json.decodeFromString<BackupPayload>(trimmed)
        require(payload.version == 1) { "不支持的备份版本：v${payload.version}" }

        // Duplicate & blank ID checks
        require(payload.books.all { it.id.isNotBlank() && it.name.isNotBlank() }) { "存在空的词书 ID 或名称" }
        require(payload.books.distinctBy { it.id }.size == payload.books.size) { "备份中包含重复的词书 ID" }
        require(payload.words.all { it.id.isNotBlank() && it.word.isNotBlank() }) { "存在空的单词 ID 或词头" }
        require(payload.words.distinctBy { it.id }.size == payload.words.size) { "备份中包含重复的单词 ID" }
        require(payload.dailyLogs.distinctBy { it.date }.size == payload.dailyLogs.size) { "备份中包含重复的日期日志" }

        // Foreign-key integrity (no orphan words)
        val bookIds = payload.books.map { it.id }.toSet()
        require(payload.words.all { it.bookId in bookIds }) { "存在找不到所属词书的孤儿单词" }

        // Field sanity checks
        for (w in payload.words) {
            require(w.status.lowercase() in validStatuses) { "单词「${w.word}」状态值非法：${w.status}" }
            require(w.intervalDays in 0..36500) { "单词「${w.word}」复习间隔超出合理范围" }
            require(w.reps >= 0 && w.lapses >= 0) { "单词「${w.word}」复习或遗忘次数不能为负" }
            w.nextReviewDate?.let { d ->
                runCatching { LocalDate.parse(d) }.getOrElse {
                    throw IllegalArgumentException("单词「${w.word}」复习日期格式非法：$d")
                }
            }
            w.learnedDate?.let { d ->
                runCatching { LocalDate.parse(d) }.getOrElse {
                    throw IllegalArgumentException("单词「${w.word}」初学日期格式非法：$d")
                }
            }
        }
        for (l in payload.dailyLogs) {
            runCatching { LocalDate.parse(l.date) }.getOrElse {
                throw IllegalArgumentException("学习日志日期格式非法：${l.date}")
            }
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

        val warnings = buildList {
            if (currentWordCount > 0 && payload.words.size < currentWordCount) {
                add("备份词数（${payload.words.size}）少于当前本机词数（$currentWordCount），恢复将覆盖现有数据")
            }
        }

        BackupInspection(
            version = payload.version,
            bookCount = payload.books.size,
            wordCount = payload.words.size,
            logCount = payload.dailyLogs.size,
            exportedAt = payload.exportedAt,
            warnings = warnings,
        ) to payload
    }
}
