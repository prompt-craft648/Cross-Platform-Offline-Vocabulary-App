package com.beizeng.wordapp.audio

import android.content.Context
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
 * Uses the bundled 126,000-word open-dict-data American English IPA lexicon (`assets/tts/en_us_ipa.tsv.gz`),
 * context-aware heteronym disambiguation (e.g. "keep a record" vs "to record"),
 * English inflection heuristics (-s/-ed/-ing/-ly), and a lightweight rule-based G2P fallback.
 */
class EnglishIpaPhonemizer(private val context: Context) {

    private val loadMutex = Mutex()

    @Volatile
    private var lexicon: Map<String, String>? = null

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

    // Explicit context-sensitive heteronyms: word -> Pair(noun/adj IPA, verb IPA)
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
        try {
            context.assets.open("tts/en_us_ipa.tsv.gz").use { raw ->
                GZIPInputStream(raw).use { gz ->
                    BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).useLines { lines ->
                        for (line in lines) {
                            val tab = line.indexOf('\t')
                            if (tab <= 0) continue
                            val word = line.substring(0, tab).trim().lowercase()
                            var ipa = line.substring(tab + 1).trim()
                            // Some entries list multiple pronunciations separated by comma; keep the first
                            val comma = ipa.indexOf(',')
                            if (comma > 0) ipa = ipa.substring(0, comma).trim()
                            if (word.isNotEmpty() && ipa.isNotEmpty()) {
                                map[word] = ipa
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // Lexicon asset absent (e.g. unit tests or minimal debug build); fallback rules still work
        }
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

        val out = StringBuilder()
        var prevWord = ""

        for (tok in tokens) {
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
                    .joinToString(" ") { lookupWordIpa(it, dict, "") }
                if (out.isNotEmpty() && out.last() != ' ') out.append(' ')
                out.append(numIpa)
                prevWord = tok
                continue
            }

            val ipa = lookupWordIpa(tok, dict, prevWord)
            if (ipa.isNotEmpty()) {
                if (out.isNotEmpty() && out.last() != ' ') out.append(' ')
                out.append(ipa)
            }
            prevWord = tok.lowercase()
        }

        return IpaToPiperMapper.normalizeToPiperIpa(out.toString())
    }

    private fun lookupWordIpa(rawWord: String, dict: Map<String, String>, prevWord: String): String {
        val w = rawWord.lowercase().replace('’', '\'')

        // Check heteronym context first
        heteronyms[w]?.let { (nounIpa, verbIpa) ->
            return when {
                prevWord in verbCues -> verbIpa
                prevWord in nounCues -> nounIpa
                else -> nounIpa
            }
        }

        dict[w]?.let { return it }

        // Possessive 's
        if (w.endsWith("'s") && w.length > 3) {
            val base = w.dropLast(2)
            dict[base]?.let { return "${it}z" }
        }

        // Common English inflections if base form exists in lexicon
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

        // Lightweight English rule-based G2P fallback for rare/unlisted words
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
