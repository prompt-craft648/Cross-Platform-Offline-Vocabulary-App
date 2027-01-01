package com.beizeng.wordapp.audio

/**
 * Normalizes textbook American/British IPA or open-dict-data IPA into the exact
 * eSpeak-NG `en-us` IPA phoneme string expected by Piper VITS (`en_US-lessac-medium.onnx`).
 *
 * Crucially:
 * 1. Converts ASCII `r` -> `ɹ` (U+0279 American approximant) and `g` -> `ɡ` (U+0261).
 * 2. Distinguishes stressed `ˈɝ` -> `ˈɜːɹ` vs unstressed `ɝ` -> `ɚ` (so words like
 *    `lecture` /ˈlɛktʃɝ/ stay natural `lˈɛktʃɚ` instead of stretched `ɜːɹ`).
 * 3. Preserves native dark-L `ɫ` (supported directly by Piper's phoneme_id_map).
 * 4. Relocates primary/secondary stress marks (`ˈ` / `ˌ`) immediately before the
 *    stressed syllable's nucleus vowel (`ˈrekərd` -> `ɹˈɛkɚd`, `rɪˈkɔːrd` -> `ɹɪkˈɔːɹd`).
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
            .replace("\u0361", "")
            .replace("\u035C", "")
            .replace("'", "ˈ")

        // Normalize ASCII g -> IPA ɡ and common textbook/UK equivalents
        s = s.replace('g', 'ɡ')
            .replace("ɜːr", "ɜːɹ")
            .replace("ɜr", "ɜːɹ")
            .replace("ər", "ɚ")
            .replace("əɹ", "ɚ")
            .replace("əʊ", "oʊ")
            .replace("ɒ", "ɑː")
            .replace("r", "ɹ")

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

        // Collapse duplicate spaces and clean space before punctuation
        val collapsed = sb.toString()
            .replace(Regex("\\s+([.,!?;:])"), "$1")
            .replace(Regex("\\s{2,}"), " ")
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
