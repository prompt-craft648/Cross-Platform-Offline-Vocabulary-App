package com.beizeng.wordapp

import com.beizeng.wordapp.audio.IpaToPiperMapper
import org.junit.Assert.*
import org.junit.Test

class IpaToPiperMapperTest {

    @Test
    fun heteronymRecord_mapsToDistinctDirectIpaWithoutPrefixes() {
        val nounIpa = IpaToPiperMapper.normalizeToPiperIpa("/ˈrekərd/")
        val verbIpa = IpaToPiperMapper.normalizeToPiperIpa("/rɪˈkɔːrd/")

        assertEquals("ɹˈɛkɚd", nounIpa)
        assertEquals("ɹɪkˈɔːɹd", verbIpa)
        assertNotEquals(nounIpa, verbIpa)
        // Must NOT contain any synthetic "to" / "a" word prefixes
        assertFalse(nounIpa.contains(" "))
        assertFalse(verbIpa.contains(" "))
    }

    @Test
    fun heteronymPairs_relocateStressBeforeNucleusVowel() {
        assertEquals("pɹˈɛznt", IpaToPiperMapper.normalizeToPiperIpa("/ˈpreznt/"))
        assertEquals("pɹɪzˈɛnt", IpaToPiperMapper.normalizeToPiperIpa("/prɪˈzent/"))

        assertEquals("pɹˈɑːdʒɛkt", IpaToPiperMapper.normalizeToPiperIpa("/ˈprɑːdʒekt/"))
        assertEquals("pɹədʒˈɛkt", IpaToPiperMapper.normalizeToPiperIpa("/prəˈdʒekt/"))

        assertEquals("pˈɜːɹmɪt", IpaToPiperMapper.normalizeToPiperIpa("/ˈpɜːrmɪt/"))
        assertEquals("pɚmˈɪt", IpaToPiperMapper.normalizeToPiperIpa("/pərˈmɪt/"))
        // Unstressed ɝ stays ɚ (e.g. lecture), stressed ˈɝ becomes ˈɜːɹ
        assertEquals("lˈɛktʃɚ", IpaToPiperMapper.normalizeToPiperIpa("/ˈlɛktʃɝ/"))
        assertEquals("fˈɜːɹst", IpaToPiperMapper.normalizeToPiperIpa("/ˈfɝst/"))
    }

    @Test
    fun toTokenIds_interleavesPadAndWrapsBosEos() {
        val map = mapOf(
            "_" to listOf(0),
            "^" to listOf(1),
            "$" to listOf(2),
            "ɹ" to listOf(88),
            "ˈ" to listOf(120),
            "ɛ" to listOf(61),
            "k" to listOf(23),
        )
        val ids = IpaToPiperMapper.toTokenIds("ɹˈɛk", map)
        assertArrayEquals(longArrayOf(1, 0, 88, 0, 120, 0, 61, 0, 23, 0, 2), ids)
    }
}
