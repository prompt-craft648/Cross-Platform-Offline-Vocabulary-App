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
 * Pure offline English text normalizer & Piper-IPA phonemizer (P1-09, P1-10):
 * 1. Normalizes typographic quotes/apostrophes, numeric ranges (`1–200` -> `1 to 200`),
 *    dotted acronyms (`U.S.`, `Ph.D.`), decades (`1990s`), ordinals (`1st`/`20th`),
 *    percentages (`3.5%`), comma-grouped decimals (`1,200.5`), billions/trillions (`2,000,000,000`),
 *    and 7+ digit ungrouped integers safely without ever crashing.
 * 2. Recognizes uppercase acronyms, plurals (`APIs`, `CEOs`, `GPUs`, `URLs`), and possessives (`AI's`, `US's`)
 *    BEFORE lowercasing.
 * 3. Selects crisp `-nt` variants for `n't` contractions and `/ˈwiɹ/` for `we're`.
 * 4. Disambiguates heteronyms accurately for clauses, degree adverbs, imperatives (`Record the lecture`),
 *    and distant subjects (`They discussed economic progress` -> noun IPA).
 * 5. Uses phoneme-based `the` rule (`the hour` -> `ði`, `the university` -> `ðə`).
 * 6. Uses voiced/voiceless phonological `-s` / `-ed` inflection rules.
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

    // Uppercase acronyms checked BEFORE lowercasing (including plurals & possessives)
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

    private val dottedAcronymRules = listOf(
        Regex("(?<![A-Za-z])U\\.S\\.A\\.(?='s\\b|s\\b|[^A-Za-z]|$)") to "USA",
        Regex("(?<![A-Za-z])U\\.S\\.(?='s\\b|s\\b|[^A-Za-z]|$)") to "US",
        Regex("(?<![A-Za-z])U\\.K\\.(?='s\\b|s\\b|[^A-Za-z]|$)") to "UK",
        Regex("(?<![A-Za-z])U\\.N\\.(?='s\\b|s\\b|[^A-Za-z]|$)") to "UN",
        Regex("(?<![A-Za-z])E\\.U\\.(?='s\\b|s\\b|[^A-Za-z]|$)") to "EU",
        Regex("(?<![A-Za-z])Ph\\.D\\.?(?='s\\b|s\\b|[^A-Za-z]|$)") to "PhD",
        Regex("(?<![A-Za-z])M\\.B\\.A\\.(?='s\\b|s\\b|[^A-Za-z]|$)") to "MBA",
        Regex("(?<![A-Za-z])A\\.I\\.(?='s\\b|s\\b|[^A-Za-z]|$)") to "AI",
        Regex("(?<![A-Za-z])C\\.E\\.O\\.(?='s\\b|s\\b|[^A-Za-z]|$)") to "CEO",
    )

    private val degreeAdverbs = setOf(
        "strongly", "actively", "publicly", "widely", "firmly", "openly", "really",
        "truly", "always", "often", "frequently", "usually", "rarely", "never",
        "still", "also", "just", "quickly", "carefully", "clearly", "consistently",
        "continuously", "rapidly", "steadily", "significantly", "further", "directly"
    )

    private val auxVerbCues = setOf(
        "to", "will", "would", "can", "could", "should", "must", "may", "might",
        "do", "does", "did", "don't", "doesn't", "didn't", "not", "please"
    )

    // Bare subject cues only trigger verb reading when immediately preceding (modulo degree adverbs)
    private val subjectVerbCues = setOf(
        "they", "we", "you", "i", "scientists", "researchers", "economists",
        "students", "engineers", "experts", "doctors", "teachers", "leaders",
        "companies", "governments", "teams", "people", "critics", "scholars"
    )

    private val imperativeObjectCues = setOf(
        "the", "a", "an", "your", "this", "that", "these", "those",
        "my", "our", "their", "his", "her", "its", "it", "them"
    )

    private val nounCues = setOf(
        "a", "an", "the", "this", "that", "these", "those", "my", "your", "his",
        "her", "its", "our", "their", "good", "steady", "key", "special", "calm",
        "at", "for", "in", "on", "of", "new", "parking", "school", "work", "daily",
        "world", "track", "criminal", "medical", "strong", "clear", "sharp", "major"
    )

    private val nounFollowingCues = setOf(
        "of", "for", "is", "was", "are", "were", "has", "in", "on", "at"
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

    private val numericRangeRegex = Regex("(?<=\\d)\\s*[–—-]\\s*(?=\\d)")
    private val percentRegex = Regex("(\\d+(?:,\\d{3})*(?:\\.\\d+)?)%")
    private val decadeRegex = Regex("\\b((?:1[0-9]|20)[0-9]0|[2-9]0)'?s\\b")
    private val ordinalRegex = Regex("\\b(\\d+(?:,\\d{3})*)(?:st|nd|rd|th)\\b", RegexOption.IGNORE_CASE)
    private val decimalRegex = Regex("\\b(\\d{1,3}(?:,\\d{3})+|\\d+)\\.(\\d+)\\b")
    private val commaIntRegex = Regex("\\b\\d{1,3}(?:,\\d{3})+\\b")
    private val plainIntRegex = Regex("\\b\\d+\\b")
    private val tokenRegex = Regex("[A-Za-z]+(?:[-'][A-Za-z]+)*|[.,!?;:]")

    internal fun setLexiconForTest(entries: Map<String, List<String>>) {
        lexicon = entries
    }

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
     * Normalize typographic punctuation, dotted acronyms, ranges, decades, ordinals,
     * percentages, decimals (including comma-grouped), years, and integers of any size.
     */
    internal fun normalizeEnglishText(raw: String): String {
        var s = raw
            .replace('’', '\'')
            .replace('‘', '\'')
            .replace('“', '"')
            .replace('”', '"')

        // Replace en/em-dash or hyphen between digits (e.g. "1–200") with " to "
        // BEFORE turning remaining sentence dashes into commas!
        s = s.replace(numericRangeRegex, " to ")
        s = s.replace('—', ',').replace('–', ',')

        // Normalize dotted acronyms (U.S., Ph.D., U.S.A., etc.) BEFORE dot tokenization
        for ((regex, replacement) in dottedAcronymRules) {
            s = s.replace(regex, replacement)
        }

        // Percentages: 3.5% -> 3.5 percent, 1,200.5% -> 1,200.5 percent
        s = s.replace(percentRegex) { m ->
            "${m.groupValues[1]} percent"
        }

        // Decades: 1990s -> nineteen nineties, 2000s -> two thousands, 90s -> nineties
        s = s.replace(decadeRegex) { m ->
            val y = m.groupValues[1].toIntOrNull() ?: return@replace m.value
            decadeToEnglishWords(y)
        }

        // Ordinals: 1st, 2nd, 3rd, 20th, 1,000th
        s = s.replace(ordinalRegex) { m ->
            val clean = m.groupValues[1].replace(",", "")
            val n = clean.toLongOrNull() ?: return@replace m.value
            ordinalToEnglishWords(n)
        }

        // Decimals (comma-grouped like 1,200.5 AND ungrouped like 3.05) BEFORE comma-grouped integers!
        s = s.replace(decimalRegex) { m ->
            val whole = numberStringToEnglishWords(m.groupValues[1])
            val frac = m.groupValues[2].map { digitWord(it) }.joinToString(" ")
            "$whole point $frac"
        }

        // Comma-grouped integers: 1,200 -> one thousand two hundred; 2,000,000,000 -> two billion
        s = s.replace(commaIntRegex) { m ->
            numberStringToEnglishWords(m.value)
        }

        // Standalone 4-digit years (1800..2099) & ungrouped integers of any length (including 7+ digits)
        s = s.replace(plainIntRegex) { m ->
            val rawDigits = m.value
            val n = rawDigits.toLongOrNull()
            when {
                n == null -> digitsToEnglishWords(rawDigits)
                rawDigits.length == 4 && n in 1800..2099 -> yearToEnglishWords(n.toInt())
                else -> intToEnglishWords(n)
            }
        }

        return s
    }

    fun sentenceToPiperIpaSync(sentence: String, speechLang: String = "en-US"): String {
        val dict = lexicon.orEmpty()
        val normalized = normalizeEnglishText(sentence)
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

    private fun lookupAcronymIpa(rawToken: String): String? {
        acronymIpa[rawToken]?.let { return it }
        if (rawToken.endsWith("'s") && rawToken.length > 3) {
            val base = rawToken.dropLast(2)
            acronymIpa[base]?.let { return appendPluralSuffix(it) }
        }
        if (rawToken.endsWith("s") && rawToken.length >= 3) {
            val base = rawToken.dropLast(1)
            acronymIpa[base]?.let { return appendPluralSuffix(it) }
        }
        return null
    }

    private fun selectPreferredVariant(word: String, variants: List<String>?): String? {
        if (variants.isNullOrEmpty()) return null
        if (word == "we're") {
            variants.firstOrNull { it.trim().trim('/') == "ˈwiɹ" }?.let { return it }
            variants.firstOrNull { it.contains("wiɹ") || it.contains("wiːɹ") }?.let { return it }
        }
        if (word.endsWith("n't")) {
            variants.firstOrNull { it.trim().trim('/').endsWith("nt") }?.let { return it }
        }
        return variants.firstOrNull()
    }

    private fun lookupWordIpa(
        rawToken: String,
        dict: Map<String, List<String>>,
        tokens: List<String>,
        index: Int,
        isMultiWord: Boolean,
    ): String {
        // 1. Check uppercase acronyms, plurals (`APIs`, `CEOs`), & possessives (`AI's`, `US's`) BEFORE lowercasing
        lookupAcronymIpa(rawToken)?.let { return it }

        val w = rawToken.lowercase()

        // 2. Weak forms for function words in sentences
        if (isMultiWord) {
            sentenceWeakForms[w]?.let { return it }
        }

        // 3. Context-aware heteronym disambiguation
        heteronyms[w]?.let { (nounIpa, verbIpa) ->
            return resolveHeteronym(tokens, index, nounIpa, verbIpa)
        }

        // 4. Direct lexicon hit (preferring crisp -nt contractions and /ˈwiɹ/ for we're)
        selectPreferredVariant(w, dict[w])?.let { return it }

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
        // Walk backwards up to 3 non-adverb words, skipping degree adverbs (e.g. "scientists strongly advocate").
        // Restrict bare subject cues & auxiliary cues to the immediately preceding non-adverb token (checked == 0)
        // so distant subjects like "They discussed economic progress" keep noun IPA!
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
            if (checked == 0 && (low in auxVerbCues || low in subjectVerbCues)) {
                return verbIpa
            }
            if (low in nounCues) return nounIpa
            checked++
            p--
        }

        val next = tokens.getOrNull(index + 1)?.lowercase()
        if (next != null) {
            // Clause-initial imperatives followed by object/determiner cues (e.g. "Record the lecture", "Present your findings")
            if (checked == 0 && next in imperativeObjectCues) {
                return verbIpa
            }
            if (next in nounFollowingCues) {
                return nounIpa
            }
        }
        return nounIpa
    }

    private fun lookupSingleWord(w: String, dict: Map<String, List<String>>): String {
        selectPreferredVariant(w, dict[w])?.let { return it }

        // Possessive 's (e.g. tomorrow's)
        if (w.endsWith("'s") && w.length > 3) {
            val base = w.dropLast(2)
            selectPreferredVariant(base, dict[base])?.let { return appendPluralSuffix(it) }
        }

        // Phonological -s / -es / -ies inflections
        if (w.endsWith("ies") && w.length > 4) {
            val base = w.dropLast(3) + "y"
            selectPreferredVariant(base, dict[base])?.let { return appendPluralSuffix(it) }
        }
        if (w.endsWith("es") && w.length > 3) {
            val base2 = w.dropLast(2)
            selectPreferredVariant(base2, dict[base2])?.let { return appendPluralSuffix(it) }
            val base1 = w.dropLast(1)
            selectPreferredVariant(base1, dict[base1])?.let { return appendPluralSuffix(it) }
        }
        if (w.endsWith("s") && w.length > 2) {
            val base = w.dropLast(1)
            selectPreferredVariant(base, dict[base])?.let { return appendPluralSuffix(it) }
        }

        // Phonological -ed inflections (worked -> t, played -> d, wanted -> ɪd)
        if (w.endsWith("ed") && w.length > 3) {
            val base2 = w.dropLast(2)
            selectPreferredVariant(base2, dict[base2])?.let { return appendPastSuffix(it) }
            val base1 = w.dropLast(1)
            selectPreferredVariant(base1, dict[base1])?.let { return appendPastSuffix(it) }
        }

        if (w.endsWith("ing") && w.length > 4) {
            val base3 = w.dropLast(3)
            selectPreferredVariant(base3, dict[base3])?.let { return "${it.trimEnd('/')}ɪŋ" }
            val baseE = base3 + "e"
            selectPreferredVariant(baseE, dict[baseE])?.let { return "${it.trimEnd('/')}ɪŋ" }
        }
        if (w.endsWith("ly") && w.length > 3) {
            val base = w.dropLast(2)
            selectPreferredVariant(base, dict[base])?.let { return "${it.trimEnd('/')}li" }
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

    private fun digitsToEnglishWords(digits: String): String =
        digits.mapNotNull { ch -> digitWord(ch).takeIf { it.isNotEmpty() } }.joinToString(" ")

    private fun numberStringToEnglishWords(rawDigits: String): String {
        val clean = rawDigits.replace(",", "")
        val n = clean.toLongOrNull() ?: return digitsToEnglishWords(clean)
        return intToEnglishWords(n)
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

    private fun decadeToEnglishWords(year: Int): String {
        val decadeSuffixes = mapOf(
            0 to "hundreds",
            10 to "tens",
            20 to "twenties",
            30 to "thirties",
            40 to "forties",
            50 to "fifties",
            60 to "sixties",
            70 to "seventies",
            80 to "eighties",
            90 to "nineties",
        )
        if (year == 2000) return "two thousands"
        if (year in 20..90 && year % 10 == 0) {
            return decadeSuffixes[year] ?: intToEnglishWords(year.toLong())
        }
        if (year in 1000..2090 && year % 10 == 0) {
            val hi = year / 100
            val lo = year % 100
            val loWord = decadeSuffixes[lo] ?: return "${yearToEnglishWords(year)}s"
            return "${intToEnglishWords(hi.toLong())} $loWord"
        }
        return "${intToEnglishWords(year.toLong())}s"
    }

    private fun ordinalToEnglishWords(num: Long): String {
        val words = intToEnglishWords(num).split(' ').toMutableList()
        if (words.isEmpty()) return ""
        val last = words.last()
        val ordinalLast = when (last) {
            "one" -> "first"
            "two" -> "second"
            "three" -> "third"
            "four" -> "fourth"
            "five" -> "fifth"
            "six" -> "sixth"
            "seven" -> "seventh"
            "eight" -> "eighth"
            "nine" -> "ninth"
            "ten" -> "tenth"
            "eleven" -> "eleventh"
            "twelve" -> "twelfth"
            "twenty" -> "twentieth"
            "thirty" -> "thirtieth"
            "forty" -> "fortieth"
            "fifty" -> "fiftieth"
            "sixty" -> "sixtieth"
            "seventy" -> "seventieth"
            "eighty" -> "eightieth"
            "ninety" -> "ninetieth"
            else -> "${last}th"
        }
        words[words.lastIndex] = ordinalLast
        return words.joinToString(" ")
    }

    private fun intToEnglishWords(num: Long): String {
        if (num == 0L) return "zero"
        if (num < 0L) {
            if (num == Long.MIN_VALUE) return "minus ${digitsToEnglishWords("9223372036854775808")}"
            return "minus ${intToEnglishWords(-num)}"
        }
        // Safely handle values up to 999 trillion; fall back to digit-by-digit beyond that
        if (num >= 1_000_000_000_000_000L) {
            return digitsToEnglishWords(num.toString())
        }

        val ones = arrayOf(
            "", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
            "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"
        )
        val tens = arrayOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")

        fun under1000(n: Int): String {
            val safe = n.coerceIn(0, 999)
            val parts = mutableListOf<String>()
            val h = safe / 100
            val rem = safe % 100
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

        val scales = arrayOf(
            1_000_000_000_000L to "trillion",
            1_000_000_000L to "billion",
            1_000_000L to "million",
            1_000L to "thousand",
        )
        val parts = mutableListOf<String>()
        var v = num
        for ((unit, label) in scales) {
            if (v >= unit) {
                parts += "${under1000((v / unit).toInt())} $label"
                v %= unit
            }
        }
        if (v > 0L) {
            parts += under1000(v.toInt())
        }
        return parts.joinToString(" ")
    }
}
