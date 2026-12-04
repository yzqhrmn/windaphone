package rocks.gorjan.gokixp.wp81.keyboard.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Autocorrect in languages built from endings, where a word missing from the list is far more
 * often a real word with endings than a typo.
 */
class CarefulCorrectionTest {

    private fun typed(word: String) = Composer().apply { append(word) }

    @Test
    fun editDistanceCountsOneSlipAsOne() {
        assertEquals(0, Composer.editDistance("salam", "salam"))
        assertEquals(1, Composer.editDistance("salm", "salam"))
        assertEquals(1, Composer.editDistance("slaam", "salam"))
        assertEquals(1, Composer.editDistance("salan", "salam"))
        assertEquals(2, Composer.editDistance("testmany", "testimony"))
    }

    @Test
    fun ordinaryLanguagesCorrectAsBefore() {
        assertTrue(typed("testmany").shouldAutocorrect("testimony", typedIsAWord = false))
    }

    @Test
    fun carefulLanguagesOnlyFixOneSlip() {
        assertTrue(typed("salan").shouldAutocorrect("salam", false, careful = true))
        assertFalse(typed("salamlr").shouldAutocorrect("salamlar", false, careful = true, stemKnown = true))
        assertFalse(typed("kitablarimiz").shouldAutocorrect("kitablarımız", false, careful = true, stemKnown = true))
        assertFalse(typed("privetik").shouldAutocorrect("привет", false, careful = true))
    }

    @Test
    fun aWordFromTheListIsNeverCorrected() {
        assertFalse(typed("salam").shouldAutocorrect("salamı", typedIsAWord = true, careful = true))
    }
}
