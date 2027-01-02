package com.beizeng.wordapp

import com.beizeng.wordapp.core.WordbookParser
import com.beizeng.wordapp.model.PronunciationEntry
import com.beizeng.wordapp.model.WordCard
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.nio.charset.Charset

class WordbookParserTest {

    @Test
    fun parseContent_handlesTsvAndMultiPronunciations() {
        val raw = "word\tphonetic\tmeaning\texample\n" +
            "record\tn. /ˈrekərd/; v. /rɪˈkɔːrd/\tn. 纪录；v. 记录\tThey broke the record."
        val res = WordbookParser.parseContent(raw, "words.tsv")
        assertEquals(1, res.entries.size)
        val e = res.entries.first()
        assertEquals("record", e.word)
        assertEquals(2, e.pronunciations.size)
        assertEquals("n.", e.pronunciations[0].pos)
        assertEquals("/ˈrekərd/", e.pronunciations[0].phonetic)
        assertEquals("v.", e.pronunciations[1].pos)
        assertEquals("/rɪˈkɔːrd/", e.pronunciations[1].phonetic)
    }

    @Test
    fun parseContent_handlesQuotedCsvAndJson() {
        val csv = "word,meaning\n\"resilient\",\"adj. 有韧性的, 能迅速恢复的\""
        val resCsv = WordbookParser.parseContent(csv, "test.csv")
        assertEquals(1, resCsv.entries.size)
        assertEquals("adj. 有韧性的, 能迅速恢复的", resCsv.entries.first().meaning)

        val json = """[{"word":"present","pronunciations":[{"pos":"n.","phoneticUS":"/ˈpreznt/","phoneticUK":"/ˈpreznt/"},{"pos":"v.","phoneticUS":"/prɪˈzent/"}],"meaning":"n. 礼物；v. 呈现"}]"""
        val resJson = WordbookParser.parseContent(json, "rich.json")
        assertEquals("json", resJson.detectedFormat)
        assertEquals(1, resJson.entries.size)
        assertEquals(2, resJson.entries.first().pronunciations.size)
    }

    @Test
    fun decodeSmart_handlesGbkFallback() {
        val gbkBytes = "abandon\t放弃".toByteArray(Charset.forName("GB18030"))
        val decoded = WordbookParser.decodeSmart(gbkBytes)
        assertEquals("abandon\t放弃", decoded)
    }

    @Test
    fun exportWordsToCsv_roundTripsProperlyIncludingNote() {
        val card = WordCard(
            id = "w1",
            bookId = "b1",
            word = "record",
            meaning = "n. 纪录；v. 记录",
            pronunciations = listOf(
                PronunciationEntry("n.", "/ˈrekərd/", "/ˈrekərd/", "/ˈrekɔːd/"),
                PronunciationEntry("v.", "/rɪˈkɔːrd/", "/rɪˈkɔːrd/", "/rɪˈkɔːd/"),
            ),
            note = "名动异音：名词重音在前，动词重音在后",
            starred = true,
        )
        val csv = WordbookParser.exportWordsToCsv(listOf(card), "en-US")
        val reparsed = WordbookParser.parseContent(csv, "export.csv")
        assertEquals(1, reparsed.entries.size)
        assertEquals(2, reparsed.entries.first().pronunciations.size)
        assertEquals("名动异音：名词重音在前，动词重音在后", reparsed.entries.first().note)
    }

    @Test
    fun parseStream_handlesMultiLineQuotedCsvAndStreamingJsonArray() {
        val multiLineCsv = "word,meaning,example\n\"resilient\",\"adj. 有韧性的\n能迅速恢复的\",\"She is \"\"very\"\" resilient.\""
        val resCsv = WordbookParser.parseStream(multiLineCsv.byteInputStream(Charsets.UTF_8), "multiline.csv")
        assertEquals(1, resCsv.entries.size)
        assertEquals("resilient", resCsv.entries[0].word)
        assertTrue(resCsv.entries[0].meaning.contains("\n"))
        assertEquals("She is \"very\" resilient.", resCsv.entries[0].example)

        val streamJson = """
            [
              {"word":"advocate","meaning":"v. 提倡；n. 提倡者","pronunciations":[{"pos":"v.","phoneticUS":"/ˈædvəkeɪt/"}]},
              {"word":"mitigate","meaning":"v. 缓解","note":"记住 miti- 温柔"}
            ]
        """.trimIndent()
        val resJson = WordbookParser.parseStream(streamJson.byteInputStream(Charsets.UTF_8), "large.json")
        assertEquals("json", resJson.detectedFormat)
        assertEquals(2, resJson.entries.size)
        assertEquals("记住 miti- 温柔", resJson.entries[1].note)
    }

    @Test
    fun parseStream_largeUtf8ChineseSplitMidCharAt32KB_neverMisclassifiesAsGb18030() {
        // P0-02 regression: test BOTH 1-byte and 2-byte mid-UTF-8-char splits at exact 32KB (32768) boundary,
        // including a chunked InputStream returning 512 bytes per read().
        for (splitBytes in listOf(1, 2)) {
            val sb = StringBuilder("word,meaning\n")
            val rowTemplate = "w0001,中文释义测试词条\n"
            while (sb.toString().toByteArray(Charsets.UTF_8).size < 32 * 1024 - 64) {
                sb.append(rowTemplate)
            }
            val currentLen = sb.toString().toByteArray(Charsets.UTF_8).size
            // Place ',' at (32768 - splitBytes - 1), so '中' (E4 B8 AD) starts at (32768 - splitBytes)
            // leaving exactly 1 byte (E4) or 2 bytes (E4 B8) at the end of the 32KB probe.
            val fillerLen = (32 * 1024 - splitBytes - 1) - currentLen
            assertTrue("Expected positive filler length", fillerLen > 0)
            sb.append("a".repeat(fillerLen)).append(",中文字段不会被切碎乱码\n")
            sb.append("tailword,末尾词条正常解码\n")

            val utf8Bytes = sb.toString().toByteArray(Charsets.UTF_8)
            assertTrue("Test payload must exceed 32KB", utf8Bytes.size > 32 * 1024)

            // Verify naive UTF-8 decode of exact 32KB prefix WOULD produce U+FFFD (reproducing P0-02)
            val slice = utf8Bytes.copyOf(32 * 1024)
            assertTrue("32KB slice must split '中' mid-character", slice.toString(Charsets.UTF_8).endsWith("\uFFFD"))

            // Fixed detectCharset with isTruncated=true MUST classify it as UTF-8
            assertEquals(Charsets.UTF_8, WordbookParser.detectCharset(slice, isTruncated = true))

            // Stream through a chunked stream (max 512 bytes per read) to verify loop probe filling
            val chunkedStream = object : FilterInputStream(ByteArrayInputStream(utf8Bytes)) {
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    return super.read(b, off, minOf(len, 512))
                }
            }
            val res = WordbookParser.parseStream(chunkedStream, "large_utf8_$splitBytes.csv")
            assertNull(res.error)
            assertTrue(res.entries.size > 100)
            assertEquals("中文字段不会被切碎乱码", res.entries[res.entries.size - 2].meaning)
            assertEquals("末尾词条正常解码", res.entries.last().meaning)
        }
    }

    @Test
    fun parseStream_gb18030JsonArray_decodesCleanlyWithoutMojibake() {
        // P0-03 regression: GB18030 JSON array must NOT be fed raw to UTF-8 decodeToSequence
        val rawJson = """[{"word":"resilient","meaning":"adj. 有韧性的；能迅速恢复的","note":"重要高频词"}]"""
        val gbBytes = rawJson.toByteArray(Charset.forName("GB18030"))
        assertEquals(Charset.forName("GB18030"), WordbookParser.detectCharset(gbBytes, isTruncated = false))

        val res = WordbookParser.parseStream(ByteArrayInputStream(gbBytes), "gb18030_words.json")
        assertNull(res.error)
        assertEquals("json", res.detectedFormat)
        assertEquals(1, res.entries.size)
        assertEquals("adj. 有韧性的；能迅速恢复的", res.entries.first().meaning)
        assertEquals("重要高频词", res.entries.first().note)
    }

    @Test
    fun parseStream_corruptTruncatedJsonArray_surfacesErrorInsteadOfPartialImport() {
        // P0-03 regression: mid-stream JSON syntax error must NOT silently return partial entries
        val brokenJson = """[{"word":"alpha","meaning":"阿尔法"},{"word":"beta","meaning":"""
        val res = WordbookParser.parseStream(brokenJson.byteInputStream(Charsets.UTF_8), "truncated.json")
        assertTrue("Truncated JSON must not silently return partial entries", res.entries.isEmpty())
        assertNotNull("Truncated JSON must report parse error", res.error)
    }

    @Test
    fun parseContent_exactHeaderPriorityPreventsEnglishMeaningAndExampleZhCollisions() {
        // P1-07 regression: englishMeaning before meaning, and 例句翻译 before 例句
        val csv = "word,englishMeaning,meaning,例句翻译,例句,笔记\n" +
            "mitigate,to make less severe,v. 缓解；减轻,这能缓解风险。,This helps mitigate risk.,核心动词"
        val res = WordbookParser.parseContent(csv, "headers.csv")
        assertEquals(1, res.entries.size)
        val e = res.entries.first()
        assertEquals("mitigate", e.word)
        assertEquals("to make less severe", e.englishMeaning)
        assertEquals("v. 缓解；减轻", e.meaning)
        assertEquals("This helps mitigate risk.", e.example)
        assertEquals(1, e.examples.size)
        assertEquals("This helps mitigate risk.", e.examples[0].en)
        assertEquals("这能缓解风险。", e.examples[0].zh)
        assertEquals("核心动词", e.note)
    }

    @Test
    fun parseContent_unquotedInchQuoteInCsvDoesNotSwallowSubsequentRows() {
        // P1-07 regression: RFC-4180 only enters quoted mode at field start
        val csv = "word,meaning,example\n" +
            "monitor,n. 显示器,A 12\" screen monitor.\n" +
            "keyboard,n. 键盘,Mechanical keyboard.\n" +
            "mouse,n. 鼠标,Wireless mouse."
        val res = WordbookParser.parseContent(csv, "hardware.csv")
        assertEquals(3, res.entries.size)
        assertEquals("monitor", res.entries[0].word)
        assertEquals("A 12\" screen monitor.", res.entries[0].example)
        assertEquals("keyboard", res.entries[1].word)
        assertEquals("mouse", res.entries[2].word)
    }

    @Test
    fun parseContent_honorsCsvExtensionHintOverInnerPipesAndDashes() {
        val csv = "word,meaning\n" +
            "abandon,v. 放弃 | 抛弃 - 离开\n" +
            "retain,v. 保留 | 保持 - 记住"
        val res = WordbookParser.parseContent(csv, "deck.csv")
        assertEquals("comma", res.detectedDelimiter)
        assertEquals(2, res.entries.size)
        assertEquals("v. 放弃 | 抛弃 - 离开", res.entries[0].meaning)
    }
}
