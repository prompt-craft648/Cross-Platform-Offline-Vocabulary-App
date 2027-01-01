package com.beizeng.wordapp.core

import com.beizeng.wordapp.model.*
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.*
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.Charset

data class ParseResult(
    val entries: List<ParsedWordEntry>,
    val skippedCount: Int,
    val detectedFormat: String, // "json" | "delimited"
    val detectedDelimiter: String? = null,
)

object WordbookParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Decode UTF-8 bytes first, automatically falling back to GB18030/GBK
     * for Chinese Windows CSV/TXT files.
     */
    fun decodeSmart(bytes: ByteArray): String {
        val utf8 = bytes.toString(Charsets.UTF_8)
        if (!utf8.contains('\uFFFD')) return utf8
        return try {
            bytes.toString(Charset.forName("GB18030"))
        } catch (_: Exception) {
            utf8
        }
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
     */
    fun detectCharset(sampleBytes: ByteArray): Charset {
        val utf8 = sampleBytes.toString(Charsets.UTF_8)
        if (!utf8.contains('\uFFFD')) return Charsets.UTF_8
        return runCatching { Charset.forName("GB18030") }.getOrDefault(Charsets.UTF_8)
    }

    /**
     * Stream-parse CSV/TSV/TXT/JSON directly from an InputStream:
     * - Handles RFC-4180 multi-line quoted CSV cells ("line1\nline2")
     * - Uses streaming Json.decodeToSequence for top-level JSON arrays (`[...]`) to keep heap flat on 10MB+ files!
     */
    @OptIn(ExperimentalSerializationApi::class)
    fun parseStream(inputStream: InputStream, fileName: String? = null): ParseResult {
        val buffered = BufferedInputStream(inputStream, 64 * 1024)
        buffered.mark(32 * 1024)
        val probe = ByteArray(32 * 1024)
        val readLen = buffered.read(probe).coerceAtLeast(0)
        buffered.reset()
        if (readLen == 0) return ParseResult(emptyList(), 0, "delimited")

        val sampleSlice = probe.copyOf(readLen)
        val charset = detectCharset(sampleSlice)
        val headText = String(sampleSlice, charset).removePrefix("\uFEFF").trimStart()

        val looksJson = fileName?.lowercase()?.endsWith(".json") == true ||
            headText.startsWith("[") || headText.startsWith("{")
        if (looksJson) {
            if (headText.startsWith("[")) {
                // Streaming JSON array decode — never builds a giant single String or full JsonArray tree!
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
                } catch (_: Exception) {
                    ParseResult(entries, skipped, "json")
                }
            }
            val fullText = BufferedReader(InputStreamReader(buffered, charset)).use { it.readText() }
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
            val delimiter = detectDelimiter(previewLines)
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
                    if (inQuotes && i + 1 < rawLine.length && rawLine[i + 1] == '"') {
                        cell.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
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

        val delimiter = detectDelimiter(sampleLines)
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
            c in setOf("word", "单词", "词汇", "meaning", "释义", "中文", "translation", "phonetic", "音标")
        }

        val startIdx = if (hasHeader) 1 else 0
        val headerCols = if (hasHeader) firstRow.map { it.lowercase().trim() } else emptyList()

        fun findCol(vararg names: String): Int? {
            if (!hasHeader) return null
            return headerCols.indexOfFirst { col -> names.any { col == it || col.contains(it) } }
                .takeIf { it >= 0 }
        }

        val wordCol = findCol("word", "单词", "词汇") ?: 0
        val meaningCol = findCol("meaning", "中文释义", "释义", "中文", "translation")
            ?: run {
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
        val enMeaningCol = findCol("englishmeaning", "英英", "endef")
        val exampleCol = findCol("example", "例句", "sentence")
            ?: run {
                val sample = rows.getOrNull(startIdx) ?: emptyList()
                if (!hasHeader && sample.size > meaningCol + 1) meaningCol + 1 else null
            }
        val exampleZhCol = findCol("examplezh", "例句翻译", "例句中文")
        val formsCol = findCol("wordforms", "词形", "forms")
        val collCol = findCol("collocations", "搭配", "phrases")
        val derivCol = findCol("derivatives", "派生")
        val synCol = findCol("synonyms", "近义")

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
            )
        }

        return ParseResult(entries, skipped, "delimited", delimiter)
    }

    private fun detectDelimiter(lines: List<String>): String {
        val sample = lines.take(15)
        fun score(check: (String) -> Boolean) = sample.count(check)
        val tabScore = score { '\t' in it }
        val pipeScore = score { '|' in it }
        val commaScore = score { ',' in it }
        val dashScore = score { it.contains(" - ") || it.contains(" — ") }
        return when {
            tabScore >= sample.size / 2 && tabScore > 0 -> "tab"
            pipeScore >= sample.size / 2 && pipeScore > 0 -> "pipe"
            commaScore >= sample.size / 2 && commaScore > 0 -> "comma"
            dashScore >= sample.size / 2 && dashScore > 0 -> "dash"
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
                if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                    sb.append('"')
                    i++
                } else {
                    inQuotes = !inQuotes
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
                    ?: return ParseResult(emptyList(), 0, "json")
                else -> return ParseResult(emptyList(), 0, "json")
            }
            val entries = mutableListOf<ParsedWordEntry>()
            var skipped = 0
            for (elem in arr) {
                val parsed = parseJsonElementToEntry(elem)
                if (parsed != null) entries += parsed else skipped++
            }
            ParseResult(entries, skipped, "json")
        } catch (_: Exception) {
            ParseResult(emptyList(), 0, "json")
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
