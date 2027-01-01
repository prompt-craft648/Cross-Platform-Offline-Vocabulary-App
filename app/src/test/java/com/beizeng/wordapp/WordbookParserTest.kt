package com.beizeng.wordapp

import com.beizeng.wordapp.core.WordbookParser
import com.beizeng.wordapp.model.PronunciationEntry
import com.beizeng.wordapp.model.WordCard
import org.junit.Assert.*
import org.junit.Test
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
    fun exportWordsToCsv_roundTripsProperly() {
        val card = WordCard(
            id = "w1",
            bookId = "b1",
            word = "record",
            meaning = "n. 纪录；v. 记录",
            pronunciations = listOf(
                PronunciationEntry("n.", "/ˈrekərd/", "/ˈrekərd/", "/ˈrekɔːd/"),
                PronunciationEntry("v.", "/rɪˈkɔːrd/", "/rɪˈkɔːrd/", "/rɪˈkɔːd/"),
            ),
            starred = true,
        )
        val csv = WordbookParser.exportWordsToCsv(listOf(card), "en-US")
        val reparsed = WordbookParser.parseContent(csv, "export.csv")
        assertEquals(1, reparsed.entries.size)
        assertEquals(2, reparsed.entries.first().pronunciations.size)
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
}
