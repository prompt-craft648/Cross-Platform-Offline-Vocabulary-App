package com.beizeng.wordapp

import com.beizeng.wordapp.audio.EnglishIpaPhonemizer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EnglishIpaPhonemizerTest {

    private val phonemizer = EnglishIpaPhonemizer(context = null)

    @Test
    fun heteronymDisambiguation_handlesDegreeAdverbsAndNounContext() = runBlocking {
        // "Cognitive scientists strongly advocate..." -> verb /ˈædvəkeɪt/ (contains eɪt)
        val verbSentence = phonemizer.sentenceToPiperIpa("Scientists strongly advocate active recall.")
        // "She is a strong advocate for..." -> noun /ˈædvəkət/ (contains kət, NOT eɪt)
        val nounSentence = phonemizer.sentenceToPiperIpa("She is a strong advocate for reform.")

        assertTrue("Expected verb IPA with eɪt in: $verbSentence", verbSentence.contains("eɪt"))
        assertTrue("Expected noun IPA with kət in: $nounSentence", nounSentence.contains("kət"))
    }

    @Test
    fun typographicApostrophe_keepsPossessiveIntact() = runBlocking {
        val curly = phonemizer.sentenceToPiperIpa("tomorrow’s exam")
        val straight = phonemizer.sentenceToPiperIpa("tomorrow's exam")
        assertEquals(straight, curly)
        assertFalse("Must not split possessive into separate 's' letter", curly.contains(" ɛs"))
    }

    @Test
    fun acronyms_recognizedBeforeLowercasing() = runBlocking {
        val ai = phonemizer.sentenceToPiperIpa("AI changes IT and US jobs.")
        val ceo = phonemizer.sentenceToPiperIpa("The CEO has a PhD.")

        assertTrue("Expected AI -> ˌeɪ ˈaɪ in: $ai", ai.contains("ˌeɪ") && ai.contains("ˈaɪ"))
        assertTrue("Expected US -> jˌuː ˈɛs in: $ai", ai.contains("jˌuː") && ai.contains("ˈɛs"))
        assertTrue("Expected CEO in: $ceo", ceo.contains("sˌiː") && ceo.contains("ˌiː"))
        assertTrue("Expected PhD in: $ceo", ceo.contains("pˌiː") && ceo.contains("ˌeɪtʃ"))
    }

    @Test
    fun numbersYearsPercentagesAndDecimals_normalizeBeforePhonemizing() = runBlocking {
        val year = phonemizer.sentenceToPiperIpa("In 2027, growth reached 3.5%.")
        val thousands = phonemizer.sentenceToPiperIpa("Over 1,200 students attended.")

        assertFalse("Digits must be normalized out: $year", year.any { it.isDigit() })
        assertFalse("Percent symbol must be normalized out: $year", year.contains('%'))
        assertFalse("Digits must be normalized out: $thousands", thousands.any { it.isDigit() })
        assertTrue("Expected non-empty IPA for year/percentage", year.length > 20)
    }

    @Test
    fun theRule_usesPhonemeInsteadOfRawSpellingLetter() = runBlocking {
        // "the hour" starts with vowel phoneme /aʊ/ -> ði
        val theHour = phonemizer.sentenceToPiperIpa("the hour")
        // "the university" starts with consonant /j/ -> ðə
        val theUni = phonemizer.sentenceToPiperIpa("the university")

        assertTrue("Expected ði before hour: $theHour", theHour.startsWith("ði "))
        assertTrue("Expected ðə before university: $theUni", theUni.startsWith("ðə "))
    }
}
