package com.beizeng.wordapp.audio

data class TokenizationResult(
    val ids: LongArray,
    val unsupportedCodePoints: Set<Int> = emptySet(),
)

/**
 * Normalizes textbook American/British IPA or open-dict-data IPA into the exact
 * eSpeak-NG `en-us` IPA phoneme string expected by Piper VITS (`en_US-lessac-medium.onnx`).
 */
object IpaToPiperMapper {

    private val vowelNucleusChars = setOf(
        'a', 'e', 'i', 'o', 'u',
        'ɑ', 'æ', 'ɐ', 'ɒ', 'ɔ', 'ə', 'ɚ', 'ɛ', 'ɜ', 'ɝ', 'ɪ', 'ʊ', 'ʌ', 'ᵻ'
    )

    // Safe typographic / transcription markers that can be ignored without flagging an error
    private val ignorableCodePoints = setOf(
        '.'.code, '·'.code, '‿'.code, 'ˈ'.code, 'ˌ'.code,
        0x0361, 0x035C, 0x0329, 0x032F, 0x02D0
    )

    private val secondaryStressCommaRegex = Regex(",(?=[^\\s])")
    private val vowelLengthColonRegex = Regex("([aeiouɑæɔəɛɜɪʊʌ]):(?=[^\\s])")
    private val spaceBeforePunctRegex = Regex("\\s+([.,!?;:])")
    private val multiSpaceRegex = Regex("\\s{2,}")

    fun normalizeToPiperIpa(rawIpa: String, speechLang: String = "en-US"): String {
        if (rawIpa.isBlank()) return ""

        // P1-08:
        // 1. Convert ASCII ':' after a vowel to IPA length mark 'ː' ONLY when followed by non-whitespace
        //    (so word-final "/bi:/" before '/' and mid-word "ɔ:r" convert, while sentence colons
        //    followed by whitespace or EOL remain ':').
        // 2. Strip slashes, brackets, tie-bars, and optional-phoneme parentheses like "/ˈrekɔː(r)d/".
        // 3. Normalize ASCII & typographic stress marks (' ’ ‘ ′ ʹ) to 'ˈ', and ASCII ',' immediately
        //    followed by non-whitespace IPA (e.g. ",ɪntəlˈɛktʃuəl") to secondary stress 'ˌ' BEFORE
        //    relocating stress marks, while leaving sentence commas (", ") intact.
        var s = rawIpa.trim()
            .replace(vowelLengthColonRegex, "$1ː")
            .replace("/", "")
            .replace("[", "")
            .replace("]", "")
            .replace("(", "")
            .replace(")", "")
            .replace("\u0361", "")
            .replace("\u035C", "")
            .replace("\u0329", "")
            .replace("'", "ˈ")
            .replace("\u2019", "ˈ")
            .replace("\u2018", "ˈ")
            .replace("\u2032", "ˈ")
            .replace("\u02B9", "ˈ")
            .replace(secondaryStressCommaRegex, "ˌ")

        s = s.replace('g', 'ɡ')
            .replace("ɜːr", "ɜːɹ")
            .replace("ɜr", "ɜːɹ")
            .replace("ər", "ɚ")
            .replace("əɹ", "ɚ")
            .replace("r", "ɹ")

        // Only coerce UK diphthongs when rendering in US mode; in UK mode keep closer vowels
        // while keeping every phoneme inside Piper's supported phoneme_id_map
        s = if (speechLang == "en-GB") {
            s.replace("ɒ", "ɔ")
        } else {
            s.replace("əʊ", "oʊ")
                .replace("ɒ", "ɑː")
        }

        // Replace textbook 'e' with 'ɛ' unless it starts the diphthong 'eɪ'
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == 'e' && (i + 1 >= s.length || s[i + 1] != 'ɪ')) {
                sb.append('ɛ')
            } else {
                sb.append(ch)
            }
            i++
        }

        val collapsed = sb.toString()
            .replace(spaceBeforePunctRegex, "$1")
            .replace(multiSpaceRegex, " ")
            .trim()

        // First relocate stress marks right before the nucleus vowel, THEN distinguish
        // stressed ˈɝ (first -> fˈɜːɹst) vs unstressed ɝ (lecture -> lˈɛktʃɚ)
        return relocateStressBeforeVowel(collapsed)
            .replace("ˈɝː", "ˈɜːɹ")
            .replace("ˈɝ", "ˈɜːɹ")
            .replace("ˌɝː", "ˌɜːɹ")
            .replace("ˌɝ", "ˌɜːɹ")
            .replace("ɝː", "ɚ")
            .replace("ɝ", "ɚ")
    }

    internal fun relocateStressBeforeVowel(ipa: String): String {
        val out = StringBuilder(ipa.length)
        var i = 0
        while (i < ipa.length) {
            val ch = ipa[i]
            if (ch == 'ˈ' || ch == 'ˌ') {
                var j = i + 1
                while (
                    j < ipa.length &&
                    j - i <= 4 &&
                    ipa[j] !in vowelNucleusChars &&
                    ipa[j] != ' ' &&
                    ipa[j] != 'ˈ' &&
                    ipa[j] != 'ˌ'
                ) {
                    j++
                }
                if (j < ipa.length && ipa[j] in vowelNucleusChars) {
                    out.append(ipa, i + 1, j)
                    out.append(ch)
                    i = j
                    continue
                }
            }
            out.append(ch)
            i++
        }
        return out.toString()
    }

    fun tokenize(
        piperIpa: String,
        phonemeIdMap: Map<String, List<Int>>,
    ): TokenizationResult {
        val padId = phonemeIdMap["_"]?.firstOrNull()?.toLong() ?: 0L
        val bosId = phonemeIdMap["^"]?.firstOrNull()?.toLong() ?: 1L
        val eosId = phonemeIdMap["$"]?.firstOrNull()?.toLong() ?: 2L

        val ids = ArrayList<Long>(piperIpa.length * 2 + 4)
        val unsupported = LinkedHashSet<Int>()
        ids.add(bosId)
        ids.add(padId)

        var idx = 0
        while (idx < piperIpa.length) {
            val cp = piperIpa.codePointAt(idx)
            val charStr = String(Character.toChars(cp))
            idx += Character.charCount(cp)

            val mapped = phonemeIdMap[charStr]
            if (mapped != null) {
                for (id in mapped) {
                    ids.add(id.toLong())
                    ids.add(padId)
                }
            } else if (cp !in ignorableCodePoints && !Character.isWhitespace(cp)) {
                unsupported.add(cp)
            }
        }

        ids.add(eosId)
        return TokenizationResult(ids.toLongArray(), unsupported)
    }

    fun toTokenIds(
        piperIpa: String,
        phonemeIdMap: Map<String, List<Int>>,
    ): LongArray = tokenize(piperIpa, phonemeIdMap).ids
}
