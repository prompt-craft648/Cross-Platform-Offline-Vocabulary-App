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
 * Pure offline English text normalizer & Piper-IPA phonemizer:
 * 1. Normalizes typographic quotes/apostrophes BEFORE tokenization (`tomorrow’s` stays intact!)
 * 2. Normalizes years (2027), percentages (3.5%), decimals (3.05), comma numbers (1,200)
 * 3. Recognizes uppercase acronyms (`AI`, `CEO`, `PhD`, `US`, `IT`, `NASA`) BEFORE lowercasing
 * 4. Disambiguates heteronyms with a multi-token context window skipping degree adverbs
 *    (`Cognitive scientists strongly advocate...` -> verb `/ˈædvəkeɪt/`!)
 * 5. Uses phoneme-based `the` rule (`the hour` -> `ði`, `the university` -> `ðə`)
 * 6. Uses voiced/voiceless phonological `-s` / `-ed` inflection rules
 */
class EnglishIpaPhonemizer(private val context: Context?) {

    private val loadMutex = Mutex()

    @Volatile
    private var lexicon: Map<String, List<String>>? = null

    private val sentenceWeakForms = mapOf(
        "a" to "ə", "an" to "ən", "the" to "ðə", "to" to "tə", "of" to "əv",
        "for" to "fɚ", "from" to "fɹəm", "and" to "ənd", "or" to "ɚ", "but" to "bət",
        "in" to "ɪn", "on" to "ɑn", "at" to "ət", "by" to "baɪ", "with" to "wɪð",
        "as" to "əz", "is" to "ɪz", "are" to "ɑɹ", "am" to "əm", "was" to "wəz",
        "were" to "wɚ", "be" to "bi", "been" to "bɪn", "have" to "həv", "has" to "həz",
        "had" to "həd", "do" to "du", "does" to "dəz", "did" to "dɪd", "will" to "wɪl",
        "would" to "wʊd", "can" to "kən", "could" to "kʊd", "should" to "ʃʊd",
        "shall" to "ʃəl", "may" to "meɪ", "might" to "maɪt", "must" to "məst",
        "that" to "ðət", "this" to "ðɪs", "these" to "ðiːz", "those" to "ðoʊz",
        "it" to "ɪt", "its" to "ɪts", "he" to "hi", "him" to "hɪm", "his" to "hɪz",
        "she" to "ʃi", "her" to "hɚ", "we" to "wi", "us" to "əs", "our" to "aʊɚ",
        "they" to "ðeɪ", "them" to "ðəm", "their" to "ðɛɹ", "you" to "ju",
        "your" to "jɚ", "my" to "maɪ", "me" to "mi", "i" to "aɪ", "so" to "soʊ",
        "if" to "ɪf", "than" to "ðən", "then" to "ðɛn", "who" to "hu", "whom" to "hum",
        "whose" to "huz", "which" to "wɪtʃ", "what" to "wʌt", "when" to "wɛn",
        "where" to "wɛɹ", "how" to "haʊ", "into" to "ɪntə", "onto" to "ɑntə",
        "upon" to "əpˈɑn", "about" to "əbˈaʊt", "there" to "ðɛɹ", "some" to "səm",
        "any" to "ɛni", "all" to "ɔːl", "each" to "iːtʃ", "more" to "mɔːɹ",
        "most" to "moʊst", "not" to "nɑt", "no" to "noʊ", "up" to "ʌp", "out" to "aʊt",
        "off" to "ɔːf", "over" to "oʊvɚ", "under" to "ʌndɚ", "through" to "θɹu",
    )

    // Uppercase acronyms checked BEFORE lowercasing
    private val acronymIpa = mapOf(
        "AI" to "ˌeɪ ˈaɪ",
        "CEO" to "ˌsiː ˌiː ˈoʊ",
        "CFO" to "ˌsiː ˌɛf ˈoʊ",
        "CTO" to "ˌsiː ˌtiː ˈoʊ",
        "PhD" to "ˌpiː ˌeɪtʃ ˈdiː",
        "US" to "ˌjuː ˈɛs",
        "USA" to "ˌjuː ˌɛs ˈeɪ",
        "UK" to "ˌjuː ˈkeɪ",
        "UN" to "ˌjuː ˈɛn",
        "EU" to "ˌiː ˈjuː",
        "IT" to "ˌaɪ ˈtiː",
        "GDP" to "ˌdʒiː ˌdiː ˈpiː",
        "API" to "ˌeɪ ˌpiː ˈaɪ",
        "URL" to "ˌjuː ˌɑːɹ ˈɛl",
        "CPU" to "ˌsiː ˌpiː ˈjuː",
        "GPU" to "ˌdʒiː ˌpiː ˈjuː",
        "DNA" to "ˌdiː ˌɛn ˈeɪ",
        "RNA" to "ˌɑːɹ ˌɛn ˈeɪ",
        "DIY" to "ˌdiː ˌaɪ ˈwaɪ",
        "MBA" to "ˌɛm ˌbiː ˈeɪ",
        "HR" to "ˌeɪtʃ ˈɑːɹ",
        "PR" to "ˌpiː ˈɑːɹ",
        "TV" to "ˌtiː ˈviː",
        "VIP" to "ˌviː ˌaɪ ˈpiː",
        "NASA" to "ˈnæsə",
        "NATO" to "ˈneɪtoʊ",
        "UNESCO" to "juːˈnɛskoʊ",
    )

    private val degreeAdverbs = setOf(
        "strongly", "actively", "publicly", "widely", "firmly", "openly", "really",
        "truly", "always", "often", "frequently", "usually", "rarely", "never",
        "still", "also", "just", "quickly", "carefully", "clearly", "consistently",
        "continuously", "rapidly", "steadily", "significantly", "further", "directly"
    )

    private val verbCues = setOf(
        "to", "will", "would", "can", "could", "should", "must", "may", "might",
        "do", "does", "did", "don't", "doesn't", "didn't", "not", "please",
        "they", "we", "you", "i", "scientists", "researchers", "economists",
        "students", "engineers", "experts", "doctors", "teachers", "leaders",
        "companies", "governments", "teams", "people", "critics", "scholars"
    )

    private val nounCues = setOf(
        "a", "an", "the", "this", "that", "these", "those", "my", "your", "his",
        "her", "its", "our", "their", "good", "steady", "key", "special", "calm",
        "at", "for", "in", "on", "of", "new", "parking", "school", "work", "daily",
        "world", "track", "criminal", "medical", "strong", "clear", "sharp", "major"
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
        "moderate" to ("ˈmɑːdərət" to "ˈmɑːdəreɪt"),
        "separate" to ("ˈsepərət" to "ˈsepəreɪt"),
        "estimate" to ("ˈestɪmət" to "ˈestɪmeɪt"),
    )

    private val vowelPhonemeStarts = setOf(
        'a', 'e', 'i', 'o', 'u', 'ɑ', 'æ', 'ɐ', 'ɒ', 'ɔ', 'ə', 'ɚ', 'ɛ', 'ɜ', 'ɝ', 'ɪ', 'ʊ', 'ʌ'
    )

    suspend fun ensureLoaded() {
        if (lexicon != null) return
        loadMutex.withLock {
            if (lexicon != null) return
            lexicon = withContext(Dispatchers.IO) { loadBundledLexicon() }
        }
    }

    private fun loadBundledLexicon(): Map<String, List<String>> {
        val ctx = context ?: return emptyMap()
        val map = HashMap<String, List<String>>(130_000)
        val t0 = System.currentTimeMillis()
        fun parseStream(reader: BufferedReader) {
            reader.useLines { lines ->
                for (line in lines) {
                    val tab = line.indexOf('\t')
                    if (tab <= 0) continue
                    val word = line.substring(0, tab).trim().lowercase()
                    val variants = line.substring(tab + 1)
                        .split(',')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                    if (word.isNotEmpty() && variants.isNotEmpty()) {
                        map[word] = variants
                    }
                }
            }
        }
        try {
            ctx.assets.open("tts/en_us_ipa.tsv").use { raw ->
                BufferedReader(InputStreamReader(raw, Charsets.UTF_8)).use { parseStream(it) }
            }
        } catch (_: Exception) {
            try {
                ctx.assets.open("tts/en_us_ipa.tsv.gz").use { raw ->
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

    suspend fun sentenceToPiperIpa(sentence: String, speechLang: String = "en-US"): String {
        ensureLoaded()
        return sentenceToPiperIpaSync(sentence, speechLang)
    }

    /**
     * Normalize typographic punctuation, years, decimals, percentages, and grouped numbers
     * into natural spoken English tokens before IPA lookup.
     */
    internal fun normalizeEnglishText(raw: String): String {
        var s = raw
            .replace('’', '\'')
            .replace('‘', '\'')
            .replace('“', '"')
            .replace('”', '"')
            .replace('—', ',')
            .replace('–', ',')

        // Percentages: 3.5% -> 3.5 percent
        s = s.replace(Regex("(\\d+(?:,\\d{3})*(?:\\.\\d+)?)%")) { m ->
            "${m.groupValues[1]} percent"
        }

        // Comma-grouped integers: 1,200 -> one thousand two hundred
        s = s.replace(Regex("\\b\\d{1,3}(?:,\\d{3})+\\b")) { m ->
            intToEnglishWords(m.value.replace(",", "").toLongOrNull() ?: 0L)
        }

        // Decimals: 3.05 -> three point zero five
        s = s.replace(Regex("\\b(\\d+)\\.(\\d+)\\b")) { m ->
            val whole = intToEnglishWords(m.groupValues[1].toLongOrNull() ?: 0L)
            val frac = m.groupValues[2].map { digitWord(it) }.joinToString(" ")
            "$whole point $frac"
        }

        // Standalone 4-digit years (1800..2099) & integers
        s = s.replace(Regex("\\b\\d{1,6}\\b")) { m ->
            val n = m.value.toLongOrNull() ?: return@replace m.value
            if (n in 1800..2099) yearToEnglishWords(n.toInt())
            else intToEnglishWords(n)
        }

        return s
    }

    fun sentenceToPiperIpaSync(sentence: String, speechLang: String = "en-US"): String {
        val dict = lexicon.orEmpty()
        val normalized = normalizeEnglishText(sentence)
        val tokenRegex = Regex("[A-Za-z]+(?:[-'][A-Za-z]+)*|[.,!?;:]")
        val tokens = tokenRegex.findAll(normalized).map { it.value }.toList()
        if (tokens.isEmpty()) return ""

        val wordTokenCount = tokens.count { it[0].isLetter() }
        val isMultiWord = wordTokenCount >= 2

        // First pass: resolve each token to its raw IPA (deferring "the" until next phoneme is known)
        val resolved = arrayOfNulls<String>(tokens.size)
        for (i in tokens.indices) {
            val tok = tokens[i]
            if (tok.length == 1 && tok[0] in ".,!?;:") {
                resolved[i] = tok
            } else if (isMultiWord && tok.equals("the", ignoreCase = true)) {
                resolved[i] = "__THE__"
            } else {
                resolved[i] = lookupWordIpa(tok, dict, tokens, i, isMultiWord)
            }
        }

        // Second pass: resolve "the" by actual FIRST PHONEME of the following word (`the hour` -> ði, `the university` -> ðə)
        for (i in resolved.indices) {
            if (resolved[i] == "__THE__") {
                val nextIpa = (i + 1 until resolved.size)
                    .mapNotNull { resolved[it] }
                    .firstOrNull { it.isNotEmpty() && it[0] !in ".,!?;:" }
                val firstPhoneme = nextIpa?.firstOrNull { it !in "/[]ˈˌ " }
                resolved[i] = if (firstPhoneme != null && firstPhoneme in vowelPhonemeStarts) "ði" else "ðə"
            }
        }

        val out = StringBuilder()
        for (part in resolved) {
            if (part.isNullOrEmpty()) continue
            if (part.length == 1 && part[0] in ".,!?;:") {
                out.append(part).append(' ')
            } else {
                if (out.isNotEmpty() && out.last() != ' ') out.append(' ')
                out.append(part)
            }
        }

        return IpaToPiperMapper.normalizeToPiperIpa(out.toString(), speechLang)
    }

    private fun lookupWordIpa(
        rawToken: String,
        dict: Map<String, List<String>>,
        tokens: List<String>,
        index: Int,
        isMultiWord: Boolean,
    ): String {
        // 1. Check uppercase acronyms BEFORE lowercasing (US vs us, IT vs it, AI, CEO, PhD)
        acronymIpa[rawToken]?.let { return it }

        val w = rawToken.lowercase()

        // 2. Weak forms for function words in sentences
        if (isMultiWord) {
            sentenceWeakForms[w]?.let { return it }
        }

        // 3. Context-aware heteronym disambiguation (scans back 2-3 tokens skipping degree adverbs!)
        heteronyms[w]?.let { (nounIpa, verbIpa) ->
            return resolveHeteronym(tokens, index, nounIpa, verbIpa)
        }

        // 4. Direct lexicon hit (also matches whole hyphenated compounds like "long-term")
        dict[w]?.firstOrNull()?.let { return it }

        // 5. Hyphenated compound split if whole compound wasn't listed
        if ('-' in w) {
            val parts = w.split('-').filter { it.isNotEmpty() }
            if (parts.size >= 2) {
                return parts.joinToString(" ") { p -> lookupSingleWord(p, dict) }
            }
        }

        return lookupSingleWord(w, dict)
    }

    private fun resolveHeteronym(
        tokens: List<String>,
        index: Int,
        nounIpa: String,
        verbIpa: String,
    ): String {
        // Walk backwards up to 3 words, skipping degree adverbs (e.g. "scientists strongly advocate")
        var checked = 0
        var p = index - 1
        while (p >= 0 && checked < 3) {
            val prev = tokens[p]
            if (prev.length == 1 && prev[0] in ".,!?;:") break
            val low = prev.lowercase()
            if (low in degreeAdverbs) {
                p--
                continue
            }
            if (low in verbCues) return verbIpa
            if (low in nounCues) return nounIpa
            checked++
            p--
        }
        // Check following token: e.g. "advocate spaced", "permit students", "record the" vs "record of"
        val next = tokens.getOrNull(index + 1)?.lowercase()
        if (next != null && next in setOf("of", "for", "is", "was", "are", "were", "has", "in", "on", "at")) {
            return nounIpa
        }
        return nounIpa
    }

    private fun lookupSingleWord(w: String, dict: Map<String, List<String>>): String {
        dict[w]?.firstOrNull()?.let { return it }

        // Possessive 's (e.g. tomorrow's)
        if (w.endsWith("'s") && w.length > 3) {
            val base = w.dropLast(2)
            dict[base]?.firstOrNull()?.let { return appendPluralSuffix(it) }
        }

        // Phonological -s / -es / -ies inflections
        if (w.endsWith("ies") && w.length > 4) {
            dict[w.dropLast(3) + "y"]?.firstOrNull()?.let { return appendPluralSuffix(it) }
        }
        if (w.endsWith("es") && w.length > 3) {
            dict[w.dropLast(2)]?.firstOrNull()?.let { return appendPluralSuffix(it) }
            dict[w.dropLast(1)]?.firstOrNull()?.let { return appendPluralSuffix(it) }
        }
        if (w.endsWith("s") && w.length > 2) {
            dict[w.dropLast(1)]?.firstOrNull()?.let { return appendPluralSuffix(it) }
        }

        // Phonological -ed inflections (worked -> t, played -> d, wanted -> ɪd)
        if (w.endsWith("ed") && w.length > 3) {
            dict[w.dropLast(2)]?.firstOrNull()?.let { return appendPastSuffix(it) }
            dict[w.dropLast(1)]?.firstOrNull()?.let { return appendPastSuffix(it) }
        }

        if (w.endsWith("ing") && w.length > 4) {
            dict[w.dropLast(3)]?.firstOrNull()?.let { return "${it.trimEnd('/')}ɪŋ" }
            dict[w.dropLast(3) + "e"]?.firstOrNull()?.let { return "${it.trimEnd('/')}ɪŋ" }
        }
        if (w.endsWith("ly") && w.length > 3) {
            dict[w.dropLast(2)]?.firstOrNull()?.let { return "${it.trimEnd('/')}li" }
        }

        return fallbackRuleG2p(w)
    }

    private fun appendPluralSuffix(baseIpa: String): String {
        val clean = baseIpa.trim().trim('/')
        val last = clean.lastOrNull() ?: return clean
        val suffix = when {
            last in setOf('s', 'z', 'ʃ', 'ʒ') -> "ɪz"
            clean.endsWith("tʃ") || clean.endsWith("dʒ") -> "ɪz"
            last in setOf('p', 't', 'k', 'f', 'θ') -> "s"
            else -> "z"
        }
        return "$clean$suffix"
    }

    private fun appendPastSuffix(baseIpa: String): String {
        val clean = baseIpa.trim().trim('/')
        val last = clean.lastOrNull() ?: return clean
        val suffix = when {
            last == 't' || last == 'd' -> "ɪd"
            last in setOf('p', 'k', 'f', 's', 'ʃ', 'θ') || clean.endsWith("tʃ") -> "t"
            else -> "d"
        }
        return "$clean$suffix"
    }

    private fun fallbackRuleG2p(word: String): String {
        // Common silent-h & /j/-initial words when lexicon isn't loaded
        when (word) {
            "hour" -> return "ˈaʊɚ"
            "hours" -> return "ˈaʊɚz"
            "honest" -> return "ˈɑːnɪst"
            "honor", "honour" -> return "ˈɑːnɚ"
            "heir" -> return "ˈɛɹ"
            "university" -> return "ˌjuːnəˈvɜːɹsəti"
            "useful" -> return "ˈjuːsfəl"
            "european" -> return "ˌjʊɹəˈpiːən"
        }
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

    private fun digitWord(c: Char): String = when (c) {
        '0' -> "zero"; '1' -> "one"; '2' -> "two"; '3' -> "three"; '4' -> "four"
        '5' -> "five"; '6' -> "six"; '7' -> "seven"; '8' -> "eight"; '9' -> "nine"
        else -> ""
    }

    private fun yearToEnglishWords(year: Int): String {
        if (year in 2000..2009) {
            return if (year == 2000) "two thousand" else "two thousand ${intToEnglishWords((year - 2000).toLong())}"
        }
        val hi = year / 100
        val lo = year % 100
        return when {
            lo == 0 -> "${intToEnglishWords(hi.toLong())} hundred"
            lo < 10 -> "${intToEnglishWords(hi.toLong())} oh ${intToEnglishWords(lo.toLong())}"
            else -> "${intToEnglishWords(hi.toLong())} ${intToEnglishWords(lo.toLong())}"
        }
    }

    private fun intToEnglishWords(num: Long): String {
        if (num == 0L) return "zero"
        val ones = arrayOf(
            "", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
            "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"
        )
        val tens = arrayOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")

        fun under1000(n: Int): String {
            val parts = mutableListOf<String>()
            val h = n / 100
            val rem = n % 100
            if (h > 0) parts += "${ones[h]} hundred"
            if (rem >= 20) {
                val t = tens[rem / 10]
                val o = ones[rem % 10]
                parts += if (o.isNotEmpty()) "$t $o" else t
            } else if (rem > 0) {
                parts += ones[rem]
            }
            return parts.joinToString(" ")
        }

        val parts = mutableListOf<String>()
        var v = num
        if (v >= 1_000_000) {
            parts += "${under1000((v / 1_000_000).toInt())} million"
            v %= 1_000_000
        }
        if (v >= 1_000) {
            parts += "${under1000((v / 1_000).toInt())} thousand"
            v %= 1_000
        }
        if (v > 0) {
            parts += under1000(v.toInt())
        }
        return parts.joinToString(" ")
    }
}
