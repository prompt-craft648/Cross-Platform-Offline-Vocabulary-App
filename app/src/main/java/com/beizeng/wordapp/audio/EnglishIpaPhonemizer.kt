package com.beizeng.wordapp.audio

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream

/**
 * 100% offline English word & sentence to Piper-IPA phonemizer.
 *
 * Uses:
 * 1. Natural connected-speech weak forms for English function words ("a" -> "ə", "to" -> "tə",
 *    "the" -> "ðə", "of" -> "əv", "for" -> "fɚ", etc.) so sentences flow smoothly without
 *    choppy word-by-word stress punching.
 * 2. Context-aware heteronym disambiguation ("keep a record" vs "to record").
 * 3. Bundled 126,000-word open-dict-data American English IPA lexicon (`assets/tts/en_us_ipa.tsv.gz`).
 * 4. English inflection & lightweight rule-based G2P fallback.
 */
class EnglishIpaPhonemizer(private val context: Context) {

    private val loadMutex = Mutex()

    @Volatile
    private var lexicon: Map<String, String>? = null

    /**
     * Natural unstressed weak forms used inside multi-word sentences.
     * Prevents isolated dictionary entries (e.g. a -> /ˈeɪ/, of -> /ˈəv/, the -> /ˈðə/)
     * from creating choppy, staccato sentence rhythm in Piper VITS.
     */
    private val sentenceWeakForms = mapOf(
        "a" to "ə",
        "an" to "ən",
        "the" to "ðə",
        "to" to "tə",
        "of" to "əv",
        "for" to "fɚ",
        "from" to "fɹəm",
        "and" to "ənd",
        "or" to "ɚ",
        "but" to "bət",
        "in" to "ɪn",
        "on" to "ɑn",
        "at" to "ət",
        "by" to "baɪ",
        "with" to "wɪð",
        "as" to "əz",
        "is" to "ɪz",
        "are" to "ɑɹ",
        "am" to "əm",
        "was" to "wəz",
        "were" to "wɚ",
        "be" to "bi",
        "been" to "bɪn",
        "have" to "həv",
        "has" to "həz",
        "had" to "həd",
        "do" to "du",
        "does" to "dəz",
        "did" to "dɪd",
        "will" to "wɪl",
        "would" to "wʊd",
        "can" to "kən",
        "could" to "kʊd",
        "should" to "ʃʊd",
        "shall" to "ʃəl",
        "may" to "meɪ",
        "might" to "maɪt",
        "must" to "məst",
        "that" to "ðət",
        "this" to "ðɪs",
        "these" to "ðiːz",
        "those" to "ðoʊz",
        "it" to "ɪt",
        "its" to "ɪts",
        "he" to "hi",
        "him" to "hɪm",
        "his" to "hɪz",
        "she" to "ʃi",
        "her" to "hɚ",
        "we" to "wi",
        "us" to "əs",
        "our" to "aʊɚ",
        "they" to "ðeɪ",
        "them" to "ðəm",
        "their" to "ðɛɹ",
        "you" to "ju",
        "your" to "jɚ",
        "my" to "maɪ",
        "me" to "mi",
        "i" to "aɪ",
        "so" to "soʊ",
        "if" to "ɪf",
        "than" to "ðən",
        "then" to "ðɛn",
        "who" to "hu",
        "whom" to "hum",
        "whose" to "huz",
        "which" to "wɪtʃ",
        "what" to "wʌt",
        "when" to "wɛn",
        "where" to "wɛɹ",
        "how" to "haʊ",
        "into" to "ɪntə",
        "onto" to "ɑntə",
        "upon" to "əpˈɑn",
        "about" to "əbˈaʊt",
        "there" to "ðɛɹ",
        "some" to "səm",
        "any" to "ɛni",
        "all" to "ɔːl",
        "each" to "iːtʃ",
        "more" to "mɔːɹ",
        "most" to "moʊst",
        "not" to "nɑt",
        "no" to "noʊ",
        "up" to "ʌp",
        "out" to "aʊt",
        "off" to "ɔːf",
        "over" to "oʊvɚ",
        "under" to "ʌndɚ",
        "through" to "θɹu",
    )

    private val verbCues = setOf(
        "to", "will", "would", "can", "could", "should", "must", "may", "might",
        "do", "does", "did", "don't", "doesn't", "didn't", "not", "please",
        "they", "we", "you", "i", "economists", "students", "scientists", "engineers"
    )

    private val nounCues = setOf(
        "a", "an", "the", "this", "that", "these", "those", "my", "your", "his",
        "her", "its", "our", "their", "good", "steady", "key", "special", "calm",
        "at", "for", "in", "on", "of", "new", "parking", "school", "work", "daily"
    )

    private val heteronyms = mapOf(
        "record" to ("ˈrekərd" to "rɪˈkɔːrd"),
        "present" to ("ˈpreznt" to "prɪˈzent"),
        "project" to ("ˈprɑːdʒekt" to "prəˈdʒekt"),
        "conduct" to ("ˈkɑːndʌkt" to "kənˈdʌkt"),
        "progress" to ("ˈprɑːɡres" to "prəˈɡres"),
        "attribute" to ("ˈætrɪbjuːt" to "əˈtrɪbjuːt"),
        "permit" to ("ˈpɜːrmɪt" to "pərˈmɪt"),
        "advocate" to ("ˈædvəkət" to "ˈædvəkeɪt"),
        "elaborate" to ("ɪˈlæbərət" to "ɪˈlæbəreɪt"),
        "object" to ("ˈɑːbdʒekt" to "əbˈdʒekt"),
        "contract" to ("ˈkɑːntrækt" to "kənˈtrækt"),
        "produce" to ("ˈprɑːduːs" to "prəˈduːs"),
        "conflict" to ("ˈkɑːnflɪkt" to "kənˈflɪkt"),
        "contrast" to ("ˈkɑːntræst" to "kənˈtræst"),
        "increase" to ("ˈɪnkriːs" to "ɪnˈkriːs"),
        "decrease" to ("ˈdiːkriːs" to "dɪˈkriːs"),
    )

    suspend fun ensureLoaded() {
        if (lexicon != null) return
        loadMutex.withLock {
            if (lexicon != null) return
            lexicon = withContext(Dispatchers.IO) { loadBundledLexicon() }
        }
    }

    private fun loadBundledLexicon(): Map<String, String> {
        val map = HashMap<String, String>(130_000)
        val t0 = System.currentTimeMillis()
        fun parseStream(reader: BufferedReader) {
            reader.useLines { lines ->
                for (line in lines) {
                    val tab = line.indexOf('\t')
                    if (tab <= 0) continue
                    val word = line.substring(0, tab).trim().lowercase()
                    var ipa = line.substring(tab + 1).trim()
                    val comma = ipa.indexOf(',')
                    if (comma > 0) ipa = ipa.substring(0, comma).trim()
                    if (word.isNotEmpty() && ipa.isNotEmpty()) {
                        map[word] = ipa
                    }
                }
            }
        }
        // Android AAPT2 strips .gz from assets/*.gz at APK build time, storing plain tts/en_us_ipa.tsv
        try {
            context.assets.open("tts/en_us_ipa.tsv").use { raw ->
                BufferedReader(InputStreamReader(raw, Charsets.UTF_8)).use { parseStream(it) }
            }
        } catch (_: Exception) {
            try {
                context.assets.open("tts/en_us_ipa.tsv.gz").use { raw ->
                    GZIPInputStream(raw).use { gz ->
                        BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).use { parseStream(it) }
                    }
                }
            } catch (e: Exception) {
                Log.w("PiperTTS", "US IPA lexicon asset not found: ${e.message}")
            }
        }
        Log.i("PiperTTS", "Loaded US IPA lexicon: ${map.size} words in ${System.currentTimeMillis() - t0}ms")
        return map
    }

    suspend fun sentenceToPiperIpa(sentence: String): String {
        ensureLoaded()
        return sentenceToPiperIpaSync(sentence)
    }

    fun sentenceToPiperIpaSync(sentence: String): String {
        val dict = lexicon.orEmpty()
        val tokenRegex = Regex("[A-Za-z]+(?:'[A-Za-z]+)?|[.,!?;:—–-]|\\d+")
        val tokens = tokenRegex.findAll(sentence).map { it.value }.toList()
        if (tokens.isEmpty()) return ""

        val wordTokenCount = tokens.count { it.length > 1 || it[0].isLetterOrDigit() }
        val isMultiWord = wordTokenCount >= 2

        val out = StringBuilder()
        var prevWord = ""

        for (i in tokens.indices) {
            val tok = tokens[i]
            if (tok.length == 1 && tok[0] in ".,!?;:-—–") {
                val p = when (tok[0]) {
                    '—', '–' -> ','
                    else -> tok[0]
                }
                out.append(p).append(' ')
                if (p == '.' || p == '!' || p == '?') prevWord = ""
                continue
            }

            if (tok.all { it.isDigit() }) {
                val numIpa = numberToWords(tok).split(' ')
                    .joinToString(" ") { lookupWordIpa(it, dict, "", isMultiWord, null) }
                if (out.isNotEmpty() && out.last() != ' ') out.append(' ')
                out.append(numIpa)
                prevWord = tok
                continue
            }

            val nextWord = tokens.getOrNull(i + 1)?.lowercase()?.takeIf { it.firstOrNull()?.isLetter() == true }
            val ipa = lookupWordIpa(tok, dict, prevWord, isMultiWord, nextWord)
            if (ipa.isNotEmpty()) {
                if (out.isNotEmpty() && out.last() != ' ') out.append(' ')
                out.append(ipa)
            }
            prevWord = tok.lowercase()
        }

        return IpaToPiperMapper.normalizeToPiperIpa(out.toString())
    }

    private fun lookupWordIpa(
        rawWord: String,
        dict: Map<String, String>,
        prevWord: String,
        isMultiWord: Boolean,
        nextWord: String?,
    ): String {
        val w = rawWord.lowercase().replace('’', '\'')

        // Use natural connected-speech weak forms inside sentences
        if (isMultiWord) {
            if (w == "the" && nextWord != null && nextWord.firstOrNull()?.let { it in "aeiou" } == true) {
                return "ði"
            }
            sentenceWeakForms[w]?.let { return it }
        }

        // Context-aware heteronym disambiguation
        heteronyms[w]?.let { (nounIpa, verbIpa) ->
            return when {
                prevWord in verbCues -> verbIpa
                prevWord in nounCues -> nounIpa
                else -> nounIpa
            }
        }

        dict[w]?.let { return it }

        if (w.endsWith("'s") && w.length > 3) {
            val base = w.dropLast(2)
            dict[base]?.let { return "${it}z" }
        }
        if (w.endsWith("ies") && w.length > 4) {
            dict[w.dropLast(3) + "y"]?.let { return "${it}z" }
        }
        if (w.endsWith("es") && w.length > 3) {
            dict[w.dropLast(2)]?.let { return "${it}ɪz" }
        }
        if (w.endsWith("s") && w.length > 2) {
            dict[w.dropLast(1)]?.let { return "${it}z" }
        }
        if (w.endsWith("ed") && w.length > 3) {
            dict[w.dropLast(2)]?.let { return "${it}d" }
            dict[w.dropLast(1)]?.let { return "${it}d" }
        }
        if (w.endsWith("ing") && w.length > 4) {
            dict[w.dropLast(3)]?.let { return "${it}ɪŋ" }
            dict[w.dropLast(3) + "e"]?.let { return "${it}ɪŋ" }
        }
        if (w.endsWith("ly") && w.length > 3) {
            dict[w.dropLast(2)]?.let { return "${it}li" }
        }

        return fallbackRuleG2p(w)
    }

    private fun fallbackRuleG2p(word: String): String {
        val sb = StringBuilder()
        var i = 0
        val n = word.length
        while (i < n) {
            val rem = word.substring(i)
            when {
                rem.startsWith("tion") -> { sb.append("ʃən"); i += 4 }
                rem.startsWith("sion") -> { sb.append("ʒən"); i += 4 }
                rem.startsWith("igh") -> { sb.append("aɪ"); i += 3 }
                rem.startsWith("tch") -> { sb.append("tʃ"); i += 3 }
                rem.startsWith("sh") -> { sb.append("ʃ"); i += 2 }
                rem.startsWith("ch") -> { sb.append("tʃ"); i += 2 }
                rem.startsWith("th") -> { sb.append("θ"); i += 2 }
                rem.startsWith("ph") -> { sb.append("f"); i += 2 }
                rem.startsWith("ng") -> { sb.append("ŋ"); i += 2 }
                rem.startsWith("qu") -> { sb.append("kw"); i += 2 }
                rem.startsWith("ee") || rem.startsWith("ea") -> { sb.append("iː"); i += 2 }
                rem.startsWith("oo") -> { sb.append("uː"); i += 2 }
                rem.startsWith("ou") || rem.startsWith("ow") -> { sb.append("aʊ"); i += 2 }
                rem.startsWith("ai") || rem.startsWith("ay") -> { sb.append("eɪ"); i += 2 }
                rem.startsWith("oi") || rem.startsWith("oy") -> { sb.append("ɔɪ"); i += 2 }
                rem.startsWith("er") || rem.startsWith("ir") || rem.startsWith("ur") -> { sb.append("ɚ"); i += 2 }
                rem.startsWith("ar") -> { sb.append("ɑːɹ"); i += 2 }
                rem.startsWith("or") -> { sb.append("ɔːɹ"); i += 2 }
                rem.startsWith("ck") -> { sb.append("k"); i += 2 }
                else -> {
                    val ch = word[i]
                    sb.append(
                        when (ch) {
                            'a' -> "æ"
                            'e' -> if (i == n - 1 && n > 2) "" else "ɛ"
                            'i' -> "ɪ"
                            'o' -> "ɑː"
                            'u' -> "ʌ"
                            'y' -> if (i == 0) "j" else "i"
                            'c' -> if (i + 1 < n && word[i + 1] in "eiy") "s" else "k"
                            'g' -> "ɡ"
                            'j' -> "dʒ"
                            'q' -> "k"
                            'r' -> "ɹ"
                            'x' -> "ks"
                            '\'' -> ""
                            else -> ch.toString()
                        }
                    )
                    i++
                }
            }
        }
        return sb.toString()
    }

    private fun numberToWords(digits: String): String {
        val map = mapOf(
            '0' to "zero", '1' to "one", '2' to "two", '3' to "three", '4' to "four",
            '5' to "five", '6' to "six", '7' to "seven", '8' to "eight", '9' to "nine"
        )
        return digits.mapNotNull { map[it] }.joinToString(" ")
    }
}
