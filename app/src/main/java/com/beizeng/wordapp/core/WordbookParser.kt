package com.beizeng.wordapp.core

import com.beizeng.wordapp.model.*
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.*
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

data class ParseResult(
    val entries: List<ParsedWordEntry>,
    val skippedCount: Int,
    val detectedFormat: String, // "json" | "delimited"
    val detectedDelimiter: String? = null,
    val error: String? = null,
)

object WordbookParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Decode UTF-8 bytes first, automatically falling back to GB18030/GBK
     * for Chinese Windows CSV/TXT files.
     */
    fun decodeSmart(bytes: ByteArray, isTruncated: Boolean = false): String {
        val charset = detectCharset(bytes, isTruncated = isTruncated)
        if (charset == Charsets.UTF_8 && isTruncated) {
            val trimmedLen = trimTrailingIncompleteUtf8Length(bytes)
            return String(bytes, 0, trimmedLen, Charsets.UTF_8)
        }
        return String(bytes, charset)
    }

    /**
     * If a UTF-8 buffer was truncated mid-character at an arbitrary byte boundary (e.g. 32KB),
     * return the safe prefix length excluding the 1..3 trailing incomplete bytes.
     */
    private fun trimTrailingIncompleteUtf8Length(bytes: ByteArray): Int {
        if (bytes.isEmpty()) return 0
        var idx = bytes.size - 1
        var contCount = 0
        while (idx >= 0 && contCount < 3 && (bytes[idx].toInt() and 0xC0) == 0x80) {
            idx--
            contCount++
        }
        if (idx < 0) return bytes.size
        val lead = bytes[idx].toInt() and 0xFF
        val expectedLen = when {
            (lead and 0x80) == 0x00 -> 1
            (lead and 0xE0) == 0xC0 -> 2
            (lead and 0xF0) == 0xE0 -> 3
            (lead and 0xF8) == 0xF0 -> 4
            else -> return bytes.size
        }
        val actualLen = bytes.size - idx
        return if (actualLen < expectedLen) idx else bytes.size
    }

    private fun splitMulti(raw: String): List<String> =
        raw.split(Regex("[;；\\n]+")).map { it.trim() }.filter { it.isNotEmpty() }

    private val pronRegex = Regex(
        "^(?:(n\\./v\\.|v\\./n\\.|n\\./adj\\.|n\\.|v\\.|vt\\.|vi\\.|adj\\.|adv\\.|prep\\.|conj\\.|pron\\.|num\\.|art\\.|int\\.|abbr\\.)\\s*)?(/.*?/|\\[.*?]|.+)$",
        RegexOption.IGNORE_CASE
    )

    fun parsePronunciationsString(raw: String): List<PronunciationEntry> {
        return splitMulti(raw).mapNotNull { part ->
            val m = pronRegex.find(part) ?: return@mapNotNull null
            val pos = m.groupValues[1].trim().ifEmpty { null }
            val ipa = m.groupValues[2].trim().ifEmpty { part }
            if (ipa.isNotEmpty()) PronunciationEntry(pos = pos, phonetic = ipa, phoneticUS = ipa) else null
        }
    }

    fun parseWordFormsString(raw: String): List<WordFormEntry> {
        return splitMulti(raw).mapNotNull { part ->
            val idx = part.indexOfAny(charArrayOf(':', '：', '='))
            if (idx > 0) {
                val label = part.substring(0, idx).trim()
                val form = part.substring(idx + 1).trim()
                if (label.isNotEmpty() && form.isNotEmpty()) WordFormEntry(label, form) else null
            } else {
                WordFormEntry("变形", part)
            }
        }
    }

    fun parseCollocationsString(raw: String): List<CollocationEntry> {
        return splitMulti(raw).mapNotNull { part ->
            val idx = part.indexOfAny(charArrayOf('=', ':', '：'))
            if (idx > 0) {
                val phrase = part.substring(0, idx).trim()
                val meaning = part.substring(idx + 1).trim()
                if (phrase.isNotEmpty()) CollocationEntry(phrase, meaning) else null
            } else {
                CollocationEntry(part, "")
            }
        }
    }

    private val relatedRegex = Regex("^([a-zA-Z][a-zA-Z\\-'\\s]*?)\\s*(?:\\(([^)]+)\\))?\\s*(.*)$")

    fun parseRelatedWordsString(raw: String): List<RelatedWordEntry> {
        return splitMulti(raw).mapNotNull { part ->
            val eqIdx = part.indexOf('=')
            if (eqIdx > 0) {
                val w = part.substring(0, eqIdx).trim()
                val m = part.substring(eqIdx + 1).trim()
                return@mapNotNull if (w.isNotEmpty()) RelatedWordEntry(word = w, meaning = m) else null
            }
            val match = relatedRegex.find(part)
            if (match != null) {
                val w = match.groupValues[1].trim()
                val pos = match.groupValues[2].trim().ifEmpty { null }
                val m = match.groupValues[3].trim()
                if (w.isNotEmpty()) RelatedWordEntry(word = w, pos = pos, meaning = m) else null
            } else {
                RelatedWordEntry(word = part, meaning = "")
            }
        }
    }

    /**
     * Detect UTF-8 vs GB18030 on a small sample prefix (max 32 KB) so 10MB+ files can be
     * streamed directly through BufferedReader without loading the entire file into RAM (P1-11).
     * When [isTruncated] is true, an incomplete trailing multi-byte UTF-8 sequence at the 32KB
     * boundary is treated as UNDERFLOW rather than malformed input (P0-02).
     */
    fun detectCharset(sampleBytes: ByteArray, isTruncated: Boolean = false): Charset {
        if (sampleBytes.isEmpty()) return Charsets.UTF_8
        // UTF-8 BOM (EF BB BF) is an unambiguous UTF-8 signal
        if (sampleBytes.size >= 3 &&
            (sampleBytes[0].toInt() and 0xFF) == 0xEF &&
            (sampleBytes[1].toInt() and 0xFF) == 0xBB &&
            (sampleBytes[2].toInt() and 0xFF) == 0xBF
        ) {
            return Charsets.UTF_8
        }
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val inBuf = ByteBuffer.wrap(sampleBytes)
        val outBuf = CharBuffer.allocate(sampleBytes.size.coerceAtLeast(16))
        val res = decoder.decode(inBuf, outBuf, !isTruncated)
        if (res.isUnderflow) {
            if (!isTruncated) {
                if (!decoder.flush(outBuf).isError) return Charsets.UTF_8
            } else if (inBuf.remaining() <= 3) {
                return Charsets.UTF_8
            }
        }
        return runCatching { Charset.forName("GB18030") }.getOrDefault(Charsets.UTF_8)
    }

    /**
     * Stream-parse CSV/TSV/TXT/JSON directly from an InputStream:
     * - Handles RFC-4180 multi-line quoted CSV cells ("line1\nline2")
     * - Uses streaming Json.decodeToSequence for UTF-8 top-level JSON arrays (`[...]`) to keep heap flat on 10MB+ files!
     * - Properly decodes non-UTF-8 (GB18030) JSON via InputStreamReader and surfaces syntax errors instead of silent partial lists (P0-03).
     */
    @OptIn(ExperimentalSerializationApi::class)
    fun parseStream(inputStream: InputStream, fileName: String? = null): ParseResult {
        val probeSize = 32 * 1024
        val buffered = BufferedInputStream(inputStream, 64 * 1024)
        buffered.mark(probeSize + 1)
        val probe = ByteArray(probeSize)
        var readLen = 0
        while (readLen < probeSize) {
            val n = buffered.read(probe, readLen, probeSize - readLen)
            if (n <= 0) break
            readLen += n
        }
        val isTruncated = if (readLen == probeSize) {
            buffered.read() != -1
        } else {
            false
        }
        buffered.reset()
        if (readLen == 0) return ParseResult(emptyList(), 0, "delimited")

        val sampleSlice = probe.copyOf(readLen)
        val charset = detectCharset(sampleSlice, isTruncated = isTruncated)
        val headText = if (charset == Charsets.UTF_8 && isTruncated) {
            val safeLen = trimTrailingIncompleteUtf8Length(sampleSlice)
            String(sampleSlice, 0, safeLen, Charsets.UTF_8)
        } else {
            String(sampleSlice, charset)
        }.removePrefix("\uFEFF").trimStart()

        val looksJson = fileName?.lowercase()?.endsWith(".json") == true ||
            headText.startsWith("[") || headText.startsWith("{")
        if (looksJson) {
            if (headText.startsWith("[") && charset == Charsets.UTF_8) {
                // Streaming UTF-8 JSON array decode — never builds a giant single String or full JsonArray tree!
                val entries = mutableListOf<ParsedWordEntry>()
                var skipped = 0
                return try {
                    // Skip UTF-8 BOM if present
                    buffered.mark(4)
                    val b0 = buffered.read(); val b1 = buffered.read(); val b2 = buffered.read()
                    if (!(b0 == 0xEF && b1 == 0xBB && b2 == 0xBF)) {
                        buffered.reset()
                    }
                    json.decodeToSequence<JsonElement>(buffered, DecodeSequenceMode.ARRAY_WRAPPED).forEach { elem ->
                        val parsed = parseJsonElementToEntry(elem)
                        if (parsed != null) entries += parsed else skipped++
                    }
                    ParseResult(entries, skipped, "json")
                } catch (e: Exception) {
                    ParseResult(
                        entries = emptyList(),
                        skippedCount = skipped,
                        detectedFormat = "json",
                        error = "JSON 解析中断（文件可能损坏或截断）：${e.message ?: "语法错误"}",
                    )
                }
            }
            val fullText = BufferedReader(InputStreamReader(buffered, charset), 64 * 1024).use { it.readText() }
            return parseJson(fullText.removePrefix("\uFEFF").trim())
        }

        // Streaming RFC-4180 delimited parser (supports multi-line quoted CSV records!)
        return BufferedReader(InputStreamReader(buffered, charset), 64 * 1024).use { reader ->
            val previewLines = mutableListOf<String>()
            val allLines = mutableListOf<String>()
            var firstLine = true
            while (true) {
                val rawLine = reader.readLine() ?: break
                val cleaned = if (firstLine) rawLine.removePrefix("\uFEFF") else rawLine
                firstLine = false
                allLines += cleaned
                val t = cleaned.trim()
                if (previewLines.size < 15 && t.isNotEmpty() && !t.startsWith("#") && !t.startsWith("//")) {
                    previewLines += t
                }
            }
            if (previewLines.isEmpty()) return ParseResult(emptyList(), 0, "delimited")
            val delimiter = detectDelimiter(previewLines, fileName)
            val rows = if (delimiter == "comma") {
                parseMultiLineCsvRecords(allLines)
            } else {
                allLines.map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }
                    .map { splitLine(it, delimiter) }
            }
            parseRowsToResult(rows, delimiter)
        }
    }

    /**
     * RFC-4180 state machine supporting embedded newlines inside quoted CSV fields.
     * Enters quoted mode ONLY at the start of an empty/whitespace-only field so an unquoted
     * quote character inside a field (e.g. `12"`) never swallows the rest of the file (P1-07).
     */
    internal fun parseMultiLineCsvRecords(lines: List<String>): List<List<String>> {
        val records = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false

        for (rawLine in lines) {
            if (!inQuotes) {
                val t = rawLine.trim()
                if (t.isEmpty() || t.startsWith("#") || t.startsWith("//")) continue
            } else {
                cell.append('\n')
            }
            var i = 0
            while (i < rawLine.length) {
                val ch = rawLine[i]
                if (ch == '"') {
                    if (inQuotes) {
                        if (i + 1 < rawLine.length && rawLine[i + 1] == '"') {
                            cell.append('"')
                            i++
                        } else {
                            inQuotes = false
                        }
                    } else if (cell.isBlank()) {
                        cell.clear()
                        inQuotes = true
                    } else {
                        cell.append('"')
                    }
                } else if (ch == ',' && !inQuotes) {
                    currentRow += cell.toString().trim()
                    cell.clear()
                } else {
                    cell.append(ch)
                }
                i++
            }
            if (!inQuotes) {
                currentRow += cell.toString().trim()
                cell.clear()
                if (currentRow.any { it.isNotEmpty() }) {
                    records += currentRow.toList()
                }
                currentRow.clear()
            }
        }
        if (currentRow.isNotEmpty() || cell.isNotEmpty()) {
            currentRow += cell.toString().trim()
            if (currentRow.any { it.isNotEmpty() }) records += currentRow.toList()
        }
        return records
    }

    fun parseContent(raw: String, fileName: String? = null): ParseResult {
        val text = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace("\r", "\n").trim()
        if (text.isEmpty()) return ParseResult(emptyList(), 0, "delimited")

        val looksJson = fileName?.lowercase()?.endsWith(".json") == true ||
            text.startsWith("[") || text.startsWith("{")
        if (looksJson) {
            return parseJson(text)
        }

        val rawLines = text.lines()
        val sampleLines = rawLines
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }
        if (sampleLines.isEmpty()) return ParseResult(emptyList(), 0, "delimited")

        val delimiter = detectDelimiter(sampleLines, fileName)
        val rows = if (delimiter == "comma") {
            parseMultiLineCsvRecords(rawLines)
        } else {
            sampleLines.map { splitLine(it, delimiter) }
        }
        return parseRowsToResult(rows, delimiter)
    }

    private fun parseRowsToResult(rows: List<List<String>>, delimiter: String): ParseResult {
        if (rows.isEmpty()) return ParseResult(emptyList(), 0, "delimited", delimiter)
        val firstRow = rows.first()
        val hasHeader = firstRow.any { cell ->
            val c = cell.lowercase().trim()
            c in setOf("word", "单词", "词汇", "meaning", "中文释义", "释义", "中文", "translation", "phonetic", "音标", "englishmeaning")
        }

        val startIdx = if (hasHeader) 1 else 0
        val headerCols = if (hasHeader) firstRow.map { it.lowercase().trim() } else emptyList()

        fun findCol(vararg names: String, exclude: Set<Int> = emptySet()): Int? {
            if (!hasHeader) return null
            // Exact header match ALWAYS wins over substring match (P1-07: prevents "englishmeaning" stealing "meaning")
            for (name in names) {
                val exactIdx = headerCols.indexOfFirst { it == name }
                if (exactIdx >= 0 && exactIdx !in exclude) return exactIdx
            }
            for (name in names) {
                val subIdx = headerCols.withIndex().indexOfFirst { (idx, col) ->
                    idx !in exclude && col.contains(name)
                }
                if (subIdx >= 0) return subIdx
            }
            return null
        }

        val wordCol = findCol("word", "单词", "词汇") ?: 0
        val enMeaningCol = findCol("englishmeaning", "english_meaning", "英英释义", "英英", "endef")
        val exampleZhCol = findCol("examplezh", "example_zh", "例句翻译", "例句中文")
        val meaningCol = findCol(
            "meaning", "中文释义", "释义", "中文", "translation",
            exclude = setOfNotNull(enMeaningCol, exampleZhCol),
        ) ?: run {
            val sample = rows.getOrNull(startIdx) ?: emptyList()
            val col1 = sample.getOrNull(1).orEmpty().trim()
            if (sample.size >= 3 && (col1.startsWith("/") || col1.startsWith("["))) 2 else 1
        }
        val phoneticCol = findCol("phonetic", "音标", "ipa")
            ?: run {
                val sample = rows.getOrNull(startIdx) ?: emptyList()
                val col1 = sample.getOrNull(1).orEmpty().trim()
                if (meaningCol == 2 && (col1.startsWith("/") || col1.startsWith("["))) 1 else null
            }
        val exampleCol = findCol(
            "example", "例句", "sentence",
            exclude = setOfNotNull(exampleZhCol),
        ) ?: run {
            val sample = rows.getOrNull(startIdx) ?: emptyList()
            if (!hasHeader && sample.size > meaningCol + 1) meaningCol + 1 else null
        }
        val formsCol = findCol("wordforms", "词形", "forms")
        val collCol = findCol("collocations", "搭配", "phrases")
        val derivCol = findCol("derivatives", "派生")
        val synCol = findCol("synonyms", "近义")
        val noteCol = findCol("note", "笔记", "备注")

        val entries = mutableListOf<ParsedWordEntry>()
        var skipped = 0

        for (i in startIdx until rows.size) {
            val row = rows[i]
            val word = row.getOrNull(wordCol)?.trim().orEmpty()
            val meaning = row.getOrNull(meaningCol)?.trim().orEmpty()
            if (word.isEmpty() || meaning.isEmpty()) {
                skipped++
                continue
            }
            val phonRaw = phoneticCol?.let { row.getOrNull(it)?.trim() }.orEmpty()
            val prons = if (phonRaw.isNotEmpty()) parsePronunciationsString(phonRaw) else emptyList()
            val enDef = enMeaningCol?.let { row.getOrNull(it)?.trim() }.orEmpty()
            val exEn = exampleCol?.let { row.getOrNull(it)?.trim() }.orEmpty()
            val exZh = exampleZhCol?.let { row.getOrNull(it)?.trim() }.orEmpty()
            val examples = if (exEn.isNotEmpty()) listOf(ExampleSentence(exEn, exZh)) else emptyList()
            val note = noteCol?.let { row.getOrNull(it)?.trim() }.orEmpty()

            entries += ParsedWordEntry(
                word = word,
                phonetic = prons.firstOrNull()?.phonetic ?: phonRaw,
                meaning = meaning,
                example = exEn,
                pronunciations = prons,
                englishMeaning = enDef,
                examples = examples,
                wordForms = formsCol?.let { row.getOrNull(it)?.trim() }?.takeIf { it.isNotEmpty() }
                    ?.let { parseWordFormsString(it) } ?: emptyList(),
                collocations = collCol?.let { row.getOrNull(it)?.trim() }?.takeIf { it.isNotEmpty() }
                    ?.let { parseCollocationsString(it) } ?: emptyList(),
                derivatives = derivCol?.let { row.getOrNull(it)?.trim() }?.takeIf { it.isNotEmpty() }
                    ?.let { parseRelatedWordsString(it) } ?: emptyList(),
                synonyms = synCol?.let { row.getOrNull(it)?.trim() }?.takeIf { it.isNotEmpty() }
                    ?.let { parseRelatedWordsString(it) } ?: emptyList(),
                note = note,
            )
        }

        return ParseResult(entries, skipped, "delimited", delimiter)
    }

    private fun detectDelimiter(lines: List<String>, fileName: String? = null): String {
        val sample = lines.take(15)
        val half = maxOf(1, sample.size / 2)
        fun score(check: (String) -> Boolean) = sample.count(check)
        val tabScore = score { '\t' in it }
        val pipeScore = score { '|' in it }
        val commaScore = score { ',' in it }
        val dashScore = score { it.contains(" - ") || it.contains(" — ") }

        val ext = fileName?.lowercase()?.substringAfterLast('.', "")
        if (ext == "tsv" && tabScore > 0) return "tab"
        if (ext == "csv" && commaScore > 0 && tabScore < half) return "comma"

        return when {
            tabScore >= half -> "tab"
            pipeScore >= half -> "pipe"
            commaScore >= half -> "comma"
            dashScore >= half -> "dash"
            else -> "space"
        }
    }

    private fun splitLine(line: String, delimiter: String): List<String> = when (delimiter) {
        "tab" -> line.split('\t').map { it.trim() }
        "pipe" -> line.split('|').map { it.trim() }
        "dash" -> line.split(Regex("\\s+[-—–]\\s+"), limit = 2).map { it.trim() }
        "space" -> line.split(Regex("\\s+"), limit = 2).map { it.trim() }
        else -> parseCsvRow(line)
    }

    private fun parseCsvRow(line: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (ch == '"') {
                if (inQuotes) {
                    if (i + 1 < line.length && line[i + 1] == '"') {
                        sb.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else if (sb.isBlank()) {
                    sb.clear()
                    inQuotes = true
                } else {
                    sb.append('"')
                }
            } else if (ch == ',' && !inQuotes) {
                out += sb.toString().trim()
                sb.clear()
            } else {
                sb.append(ch)
            }
            i++
        }
        out += sb.toString().trim()
        return out
    }

    private fun parseJson(text: String): ParseResult {
        return try {
            val root = json.parseToJsonElement(text)
            val arr = when (root) {
                is JsonArray -> root
                is JsonObject -> (root["words"] ?: root["entries"] ?: root["list"] ?: root["data"]) as? JsonArray
                    ?: return ParseResult(emptyList(), 0, "json", error = "JSON 对象缺少 words/entries/list/data 词表数组")
                else -> return ParseResult(emptyList(), 0, "json", error = "JSON 顶层必须是数组或词表对象")
            }
            val entries = mutableListOf<ParsedWordEntry>()
            var skipped = 0
            for (elem in arr) {
                val parsed = parseJsonElementToEntry(elem)
                if (parsed != null) entries += parsed else skipped++
            }
            ParseResult(entries, skipped, "json")
        } catch (e: Exception) {
            ParseResult(
                entries = emptyList(),
                skippedCount = 0,
                detectedFormat = "json",
                error = "JSON 解析失败：${e.message ?: "语法错误"}",
            )
        }
    }

    private fun parseJsonElementToEntry(elem: JsonElement): ParsedWordEntry? {
        val obj = elem as? JsonObject ?: return null
        val word = obj.str("word", "headWord", "term", "english").trim()
        val meaning = obj.str("meaning", "translation", "zh", "cn", "definition").trim()
        if (word.isEmpty() || meaning.isEmpty()) return null

        val prons = mutableListOf<PronunciationEntry>()
        (obj["pronunciations"] as? JsonArray)?.forEach { pEl ->
            val po = pEl as? JsonObject ?: return@forEach
            val ph = po.str("phonetic", "ipa", "phoneticUS", "phoneticUK").trim()
            if (ph.isNotEmpty()) {
                prons += PronunciationEntry(
                    pos = po.str("pos").trim().ifEmpty { null },
                    phonetic = ph,
                    phoneticUS = po.str("phoneticUS", "usphone").trim().ifEmpty { null },
                    phoneticUK = po.str("phoneticUK", "ukphone").trim().ifEmpty { null },
                )
            }
        }
        if (prons.isEmpty()) {
            val us = obj.str("usphone", "phoneticUS").trim()
            val uk = obj.str("ukphone", "phoneticUK").trim()
            val p = obj.str("phonetic", "ipa").trim()
            if (us.isNotEmpty() || uk.isNotEmpty()) {
                prons += PronunciationEntry(
                    phonetic = us.ifEmpty { uk },
                    phoneticUS = us.ifEmpty { null },
                    phoneticUK = uk.ifEmpty { null },
                )
            } else if (p.isNotEmpty()) {
                prons += parsePronunciationsString(p)
            }
        }

        val examples = mutableListOf<ExampleSentence>()
        (obj["examples"] as? JsonArray)?.forEach { exEl ->
            val eo = exEl as? JsonObject ?: return@forEach
            val en = eo.str("en", "sentence").trim()
            val zh = eo.str("zh", "cn", "translation").trim()
            if (en.isNotEmpty()) examples += ExampleSentence(en, zh)
        }
        if (examples.isEmpty()) {
            val en = obj.str("example", "sentence").trim()
            val zh = obj.str("exampleZh", "sentenceZh").trim()
            if (en.isNotEmpty()) examples += ExampleSentence(en, zh)
        }

        val wordForms = (obj["wordForms"] as? JsonArray)?.mapNotNull { el ->
            val fo = el as? JsonObject ?: return@mapNotNull null
            val label = fo.str("label").trim()
            val form = fo.str("form").trim()
            if (form.isNotEmpty()) WordFormEntry(label.ifEmpty { "变形" }, form) else null
        } ?: emptyList()

        val collocations = (obj["collocations"] as? JsonArray)?.mapNotNull { el ->
            val co = el as? JsonObject ?: return@mapNotNull null
            val phrase = co.str("phrase").trim()
            val m = co.str("meaning").trim()
            if (phrase.isNotEmpty()) CollocationEntry(phrase, m) else null
        } ?: emptyList()

        val derivatives = (obj["derivatives"] as? JsonArray)?.mapNotNull { el ->
            val ro = el as? JsonObject ?: return@mapNotNull null
            val rw = ro.str("word").trim()
            if (rw.isNotEmpty()) RelatedWordEntry(rw, ro.str("pos").trim().ifEmpty { null }, ro.str("meaning").trim()) else null
        } ?: emptyList()

        val synonyms = (obj["synonyms"] as? JsonArray)?.mapNotNull { el ->
            val ro = el as? JsonObject ?: return@mapNotNull null
            val rw = ro.str("word").trim()
            if (rw.isNotEmpty()) RelatedWordEntry(rw, ro.str("pos").trim().ifEmpty { null }, ro.str("meaning").trim()) else null
        } ?: emptyList()

        return ParsedWordEntry(
            word = word,
            phonetic = prons.firstOrNull()?.phonetic.orEmpty(),
            meaning = meaning,
            example = examples.firstOrNull()?.en.orEmpty(),
            pronunciations = prons,
            englishMeaning = obj.str("englishMeaning", "enDef").trim(),
            examples = examples,
            wordForms = wordForms,
            collocations = collocations,
            derivatives = derivatives,
            synonyms = synonyms,
            note = obj.str("note").trim(),
        )
    }

    private fun JsonObject.str(vararg keys: String): String {
        for (k in keys) {
            val v = this[k]
            if (v is JsonPrimitive && v.isString && v.content.isNotBlank()) {
                return v.content
            }
        }
        return ""
    }

    private fun escapeCsv(value: String): String {
        return if (value.any { it == '"' || it == ',' || it == '\n' || it == '\r' }) {
            "\"${value.replace("\"", "\"\"")}\""
        } else {
            value
        }
    }

    fun exportWordsToCsv(words: List<WordCard>, speechLang: String = "en-US"): String {
        val header = "word,phonetic,meaning,englishMeaning,example,exampleZh,wordForms,collocations,derivatives,synonyms,note,starred"
        val sb = StringBuilder(header).append('\n')
        for (w in words) {
            val ex = w.effectiveExamples().firstOrNull()
            val row = listOf(
                w.word,
                w.formattedPhonetics(speechLang, "; "),
                w.meaning,
                w.englishMeaning,
                ex?.en.orEmpty(),
                ex?.zh.orEmpty(),
                w.wordForms.joinToString("; ") { "${it.label}:${it.form}" },
                w.collocations.joinToString("; ") { if (it.meaning.isNotBlank()) "${it.phrase}=${it.meaning}" else it.phrase },
                w.derivatives.joinToString("; ") { "${it.word}${it.pos?.let { p -> " ($p)" }.orEmpty()} ${it.meaning}".trim() },
                w.synonyms.joinToString("; ") { "${it.word}${it.pos?.let { p -> " ($p)" }.orEmpty()} ${it.meaning}".trim() },
                w.note,
                if (w.starred) "1" else "0",
            ).joinToString(",") { escapeCsv(it) }
            sb.append(row).append('\n')
        }
        return sb.toString()
    }
}
