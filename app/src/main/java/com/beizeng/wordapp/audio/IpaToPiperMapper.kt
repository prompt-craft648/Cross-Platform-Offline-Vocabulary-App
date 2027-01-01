package com.beizeng.wordapp.audio

/**
 * Normalizes textbook American/British IPA or open-dict-data IPA into the exact
 * eSpeak-NG `en-us` IPA phoneme string expected by Piper VITS (`en_US-lessac-medium.onnx`).
 *
 * Crucially:
 * 1. Converts ASCII `r` -> `ɹ` (U+0279 American approximant) and `g` -> `ɡ` (U+0261).
 * 2. Converts `ər` -> `ɚ`, `ɜːr` -> `ɜːɹ`, `e` (not `eɪ`) -> `ɛ`.
 * 3. Moves primary/secondary stress marks (`ˈ` / `ˌ`) from syllable onset to right
 *    before the stressed syllable's nucleus vowel (e.g. `ˈrekərd` -> `ɹˈɛkɚd`,
 *    `rɪˈkɔːrd` -> `ɹɪkˈɔːɹd`) — matching eSpeak-NG's exact Piper training convention!
 */
object IpaToPiperMapper {

    private val vowelNucleusChars = setOf(
        'a', 'e', 'i', 'o', 'u',
        'ɑ', 'æ', 'ɐ', 'ɒ', 'ɔ', 'ə', 'ɚ', 'ɛ', 'ɜ', 'ɝ', 'ɪ', 'ʊ', 'ʌ', 'ᵻ'
    )

    fun normalizeToPiperIpa(rawIpa: String): String {
        if (rawIpa.isBlank()) return ""

        // Strip slashes/brackets and tie-bars
        var s = rawIpa.trim()
            .replace("/", "")
            .replace("[", "")
            .replace("]", "")
            .replace("\u0361", "") // combining double inverted breve tie-bar
            .replace("\u035C", "")
            .replace("'", "ˈ")
            .replace("ː", "ː")

        // Normalize ASCII g -> IPA ɡ
        s = s.replace('g', 'ɡ')

        // Normalize rhotic & UK diphthongs into American eSpeak-NG equivalents
        s = s
            .replace("ɜːr", "ɜːɹ")
            .replace("ɜr", "ɜːɹ")
            .replace("ɝː", "ɜːɹ")
            .replace("ɝ", "ɜːɹ")
            .replace("ər", "ɚ")
            .replace("əɹ", "ɚ")
            .replace("əʊ", "oʊ")
            .replace("ɒ", "ɑː")
            .replace("r", "ɹ")
            .replace("ɫ", "l")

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

        return relocateStressBeforeVowel(sb.toString())
    }

    /**
     * In eSpeak-NG IPA (used to train Piper VITS), stress markers (`ˈ` / `ˌ`) sit
     * immediately BEFORE the stressed vowel rather than before the onset consonant cluster.
     * Example: `ˈpɹɑːdʒɛkt` -> `pɹˈɑːdʒɛkt`, `ɹɪˈkɔːɹd` -> `ɹɪkˈɔːɹd`.
     */
    internal fun relocateStressBeforeVowel(ipa: String): String {
        val out = StringBuilder(ipa.length)
        var i = 0
        while (i < ipa.length) {
            val ch = ipa[i]
            if (ch == 'ˈ' || ch == 'ˌ') {
                // Scan forward through onset consonants (at most 3 chars) until we hit a vowel
                var j = i + 1
                while (j < ipa.length && j - i <= 4 && ipa[j] !in vowelNucleusChars && ipa[j] != ' ' && ipa[j] != 'ˈ' && ipa[j] != 'ˌ') {
                    j++
                }
                if (j < ipa.length && ipa[j] in vowelNucleusChars) {
                    // Emit onset consonants first, then stress mark, then continue at vowel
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

    /**
     * Convert a Piper-normalized IPA string into the interleaved LongArray tensor expected by Piper ONNX:
     * [BOS, 0, id1, 0, id2, 0, ..., EOS]
     */
    fun toTokenIds(
        piperIpa: String,
        phonemeIdMap: Map<String, List<Int>>,
    ): LongArray {
        val padId = phonemeIdMap["_"]?.firstOrNull()?.toLong() ?: 0L
        val bosId = phonemeIdMap["^"]?.firstOrNull()?.toLong() ?: 1L
        val eosId = phonemeIdMap["$"]?.firstOrNull()?.toLong() ?: 2L

        val ids = ArrayList<Long>(piperIpa.length * 2 + 4)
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
            }
        }

        ids.add(eosId)
        return ids.toLongArray()
    }
}
