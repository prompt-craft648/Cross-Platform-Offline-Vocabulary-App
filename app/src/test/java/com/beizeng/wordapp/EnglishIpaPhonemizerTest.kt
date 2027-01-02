package com.beizeng.wordapp

import com.beizeng.wordapp.audio.EnglishIpaPhonemizer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EnglishIpaPhonemizerTest {

    private val phonemizer = EnglishIpaPhonemizer(context = null)

    @Test
    fun heteronymDisambiguation_handlesDegreeAdverbsNounContextAndImperatives() = runBlocking {
        // "Scientists strongly advocate..." -> verb /ˈædvəkeɪt/ (contains eɪt)
        val verbSentence = phonemizer.sentenceToPiperIpa("Scientists strongly advocate active recall.")
        // "She is a strong advocate for..." -> noun /ˈædvəkət/ (contains kət, NOT eɪt)
        val nounSentence = phonemizer.sentenceToPiperIpa("She is a strong advocate for reform.")

        assertTrue("Expected verb IPA with eɪt in: $verbSentence", verbSentence.contains("eɪt"))
        assertTrue("Expected noun IPA with kət in: $nounSentence", nounSentence.contains("kət"))

        // P1-10: Distant subject "They" across "discussed economic" must keep noun IPA for "progress"
        val progressNoun = phonemizer.sentenceToPiperIpa("They discussed economic progress.")
        assertTrue("Expected noun IPA pɹˈɑːɡɹɛs in: $progressNoun", progressNoun.contains("pɹˈɑːɡɹɛs"))
        assertFalse("Must NOT use verb IPA pɹəɡɹˈɛs in: $progressNoun", progressNoun.contains("pɹəɡɹˈɛs"))

        // P1-10: Clause-initial imperative followed by determiner/object cue -> verb IPA!
        val recordVerb = phonemizer.sentenceToPiperIpa("Record the lecture.")
        assertTrue("Expected verb IPA ɹɪkˈɔːɹd in: $recordVerb", recordVerb.contains("ɹɪkˈɔːɹd"))
        assertFalse("Must NOT use noun IPA ɹˈɛkɚd in: $recordVerb", recordVerb.contains("ɹˈɛkɚd"))

        val presentVerb = phonemizer.sentenceToPiperIpa("Present your findings.")
        assertTrue("Expected verb IPA pɹɪzˈɛnt in: $presentVerb", presentVerb.contains("pɹɪzˈɛnt"))

        val permitVerb = phonemizer.sentenceToPiperIpa("Permit them to enter.")
        assertTrue("Expected verb IPA pɚmˈɪt in: $permitVerb", permitVerb.contains("pɚmˈɪt"))
    }

    @Test
    fun typographicApostrophe_keepsPossessiveIntact() = runBlocking {
        val curly = phonemizer.sentenceToPiperIpa("tomorrow’s exam")
        val straight = phonemizer.sentenceToPiperIpa("tomorrow's exam")
        assertEquals(straight, curly)
        assertFalse("Must not split possessive into separate 's' letter", curly.contains(" ɛs"))
    }

    @Test
    fun acronyms_recognizedBeforeLowercasingIncludingPluralsPossessivesAndDottedForms() = runBlocking {
        val ai = phonemizer.sentenceToPiperIpa("AI changes IT and US jobs.")
        val ceo = phonemizer.sentenceToPiperIpa("The CEO has a PhD.")

        assertTrue("Expected AI -> ˌeɪ ˈaɪ in: $ai", ai.contains("ˌeɪ") && ai.contains("ˈaɪ"))
        assertTrue("Expected US -> jˌuː ˈɛs in: $ai", ai.contains("jˌuː") && ai.contains("ˈɛs"))
        assertTrue("Expected CEO in: $ceo", ceo.contains("sˌiː") && ceo.contains("ˌiː"))
        assertTrue("Expected PhD in: $ceo", ceo.contains("pˌiː") && ceo.contains("ˌeɪtʃ"))

        // P1-10: Plurals, possessives, and dotted forms
        val apis = phonemizer.sentenceToPiperIpa("APIs and GPUs")
        assertTrue("Expected APIs -> ˌeɪ pˌiː ˈaɪz in: $apis", apis.contains("ˌeɪ pˌiː ˈaɪz"))
        assertTrue("Expected GPUs -> dʒˌiː pˌiː jˈuːz in: $apis", apis.contains("dʒˌiː pˌiː jˈuːz"))

        val ceosUrls = phonemizer.sentenceToPiperIpa("CEOs share URLs.")
        assertTrue("Expected CEOs -> sˌiː ˌiː ˈoʊz in: $ceosUrls", ceosUrls.contains("sˌiː ˌiː ˈoʊz"))
        assertTrue("Expected URLs -> jˌuː ˌɑːɹ ˈɛlz in: $ceosUrls", ceosUrls.contains("jˌuː ˌɑːɹ ˈɛlz"))

        val possessives = phonemizer.sentenceToPiperIpa("AI's impact on US's policy.")
        assertTrue("Expected AI's -> ˌeɪ ˈaɪz in: $possessives", possessives.contains("ˌeɪ ˈaɪz"))
        assertTrue("Expected US's -> jˌuː ˈɛsɪz in: $possessives", possessives.contains("jˌuː ˈɛsɪz"))

        val dotted = phonemizer.sentenceToPiperIpa("A U.S. Ph.D. researcher.")
        assertTrue("Expected U.S. -> jˌuː ˈɛs in: $dotted", dotted.contains("jˌuː ˈɛs"))
        assertTrue("Expected Ph.D. -> pˌiː ˌeɪtʃ dˈiː in: $dotted", dotted.contains("pˌiː ˌeɪtʃ dˈiː"))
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
    fun billionsTrillionsRangesDecimalsOrdinalsDecades_normalizeSafelyWithoutCrash() = runBlocking {
        // P1-09: 2,000,000,000 must NEVER throw ArrayIndexOutOfBoundsException
        val twoBillionText = phonemizer.normalizeEnglishText("Over 2,000,000,000 users joined.")
        assertTrue("Expected 'two billion' in: $twoBillionText", twoBillionText.contains("two billion"))
        val twoBillionIpa = phonemizer.sentenceToPiperIpa("Over 2,000,000,000 users joined.")
        assertFalse(twoBillionIpa.any { it.isDigit() })

        val trillionText = phonemizer.normalizeEnglishText("Budget hit 1,500,000,000,000 dollars.")
        assertTrue("Expected 'one trillion five hundred billion' in: $trillionText", trillionText.contains("one trillion five hundred billion"))

        // Huge number beyond trillions safely falls back to digits without crashing
        val hugeText = phonemizer.normalizeEnglishText("Code 12345678901234567890.")
        assertFalse("Must normalize all digits safely: $hugeText", hugeText.any { it.isDigit() })

        // En-dash numeric range 1–200 -> "one to two hundred" (NOT "1,200"!)
        val rangeText = phonemizer.normalizeEnglishText("Read pages 1–200 tonight.")
        assertTrue("Expected 'one to two hundred' in: $rangeText", rangeText.contains("one to two hundred"))
        assertFalse("Must not turn 1–200 into thousand: $rangeText", rangeText.contains("thousand"))

        // Comma-grouped decimal 1,200.5 matched BEFORE comma-grouped integer
        val commaDecimal = phonemizer.normalizeEnglishText("Total reached 1,200.5 meters.")
        assertTrue("Expected 'one thousand two hundred point five' in: $commaDecimal", commaDecimal.contains("one thousand two hundred point five"))

        // Decades & ordinals & 7+ digit ungrouped integers
        val decade = phonemizer.normalizeEnglishText("Born in the 1990s.")
        assertTrue("Expected 'nineteen nineties' in: $decade", decade.contains("nineteen nineties"))

        val ordinals = phonemizer.normalizeEnglishText("1st, 2nd, 3rd, and 20th century.")
        assertTrue("Expected first/second/third/twentieth in: $ordinals",
            ordinals.contains("first") &&
                ordinals.contains("second") &&
                ordinals.contains("third") &&
                ordinals.contains("twentieth")
        )

        val ungroupedLarge = phonemizer.normalizeEnglishText("Population reached 20000000.")
        assertTrue("Expected 'twenty million' in: $ungroupedLarge", ungroupedLarge.contains("twenty million"))
    }

    @Test
    fun contractionLexiconPreference_selectsNtVariantAndWeReWiR() = runBlocking {
        val custom = EnglishIpaPhonemizer(context = null)
        custom.setLexiconForTest(
            mapOf(
                "don't" to listOf("/ˈdoʊn/", "/ˈdoʊnt/"),
                "doesn't" to listOf("/ˈdəzən/", "/ˈdəzənt/"),
                "didn't" to listOf("/ˈdɪdən/", "/ˈdɪdənt/", "/ˈdɪdnt/"),
                "isn't" to listOf("/ˈɪzən/", "/ˈɪzənt/"),
                "haven't" to listOf("/ˈhævən/", "/ˈhævənt/"),
                "hadn't" to listOf("/ˈhædən/", "/ˈhædənt/"),
                "couldn't" to listOf("/ˈkʊdən/", "/ˈkʊdənt/"),
                "we're" to listOf("/ˈwɝ/", "/ˈwiɹ/", "/ˈwɪɹ/"),
            )
        )

        assertTrue(custom.sentenceToPiperIpa("don't").endsWith("nt"))
        assertTrue(custom.sentenceToPiperIpa("doesn't").endsWith("nt"))
        assertTrue(custom.sentenceToPiperIpa("didn't").endsWith("nt"))
        assertTrue(custom.sentenceToPiperIpa("isn't").endsWith("nt"))
        assertTrue(custom.sentenceToPiperIpa("haven't").endsWith("nt"))
        assertTrue(custom.sentenceToPiperIpa("hadn't").endsWith("nt"))
        assertTrue(custom.sentenceToPiperIpa("couldn't").endsWith("nt"))

        val weRe = custom.sentenceToPiperIpa("we're")
        assertEquals("wˈiɹ", weRe)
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
