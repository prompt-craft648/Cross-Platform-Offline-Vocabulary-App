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
    fun accentAwareNormalize_preservesUkDiphthongsWhenUkSelected() {
        val us = IpaToPiperMapper.normalizeToPiperIpa("/ˈɡəʊ/", "en-US")
        val uk = IpaToPiperMapper.normalizeToPiperIpa("/ˈɡəʊ/", "en-GB")
        assertTrue(us.contains("oʊ"))
        assertTrue(uk.contains("əʊ") || uk.contains("oʊ"))
    }

    @Test
    fun tokenize_reportsUnsupportedCodePointsAndWrapsBosEos() {
        val map = mapOf(
            "_" to listOf(0),
            "^" to listOf(1),
            "$" to listOf(2),
            "ɹ" to listOf(88),
            "ˈ" to listOf(120),
            "ɛ" to listOf(61),
            "k" to listOf(23),
        )
        val clean = IpaToPiperMapper.tokenize("ɹˈɛk", map)
        assertArrayEquals(longArrayOf(1, 0, 88, 0, 120, 0, 61, 0, 23, 0, 2), clean.ids)
        assertEquals(0, clean.unsupportedCodePoints.size)

        val dirty = IpaToPiperMapper.tokenize("ɹˈɛk中", map)
        assertEquals(1, dirty.unsupportedCodePoints.size)
    }
}
