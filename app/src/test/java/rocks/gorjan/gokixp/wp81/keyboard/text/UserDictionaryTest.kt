package rocks.gorjan.gokixp.wp81.keyboard.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What the keyboard learns, how it is shared out by language, and how a backup merges back. */
class UserDictionaryTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun fresh(name: String = "d.txt") = UserDictionary.openAt(folder.root.resolve(name))

    @Test
    fun wordsAreMatchedToTheirAlphabet() {
        assertTrue(UserDictionary.fits("привет", "ru"))
        assertFalse(UserDictionary.fits("salam", "ru"))
        assertTrue(UserDictionary.fits("salam", "az"))
        assertTrue(UserDictionary.fits("hello", "en"))
        assertFalse(UserDictionary.fits("привет", "az"))
    }

    @Test
    fun theSharedFileIsSplitByAlphabet() {
        val old = fresh("old.txt")
        repeat(3) { old.learn("привет") }
        old.learn("salam")
        old.learnPair("salam", "necəsən")
        old.learnPair("привет", "как")

        val ru = fresh("ru.txt").apply { seedFrom(old, "ru") }
        val az = fresh("az.txt").apply { seedFrom(old, "az") }

        assertTrue(ru.knows("привет"))
        assertFalse(ru.knows("salam"))
        assertEquals("как", ru.following("привет").first().first)
        assertTrue(az.knows("salam"))
        assertFalse(az.knows("привет"))
        assertEquals("necəsən", az.following("salam").first().first)
    }

    @Test
    fun loadingABackupTwiceDoesNotDoubleIt() {
        val source = fresh("a.txt")
        repeat(4) { source.learn("salam") }
        source.learnPair("salam", "dostum")
        val exported = source.exportLearned()

        val target = fresh("b.txt")
        target.learn("salam")
        target.mergeLearned(exported)
        target.mergeLearned(exported)

        val count = target.allWords().first { it.first == "salam" }.second
        assertEquals(4, count)
        assertEquals("dostum", target.following("salam").first().first)
    }

    @Test
    fun aBinnedWordStaysBinnedThroughABackup() {
        val source = fresh("a.txt")
        source.learn("fod")
        source.forgetWord("fod")
        val target = fresh("b.txt")
        target.mergeLearned(mapOf("words" to mapOf("fod" to 3)) + source.exportLearned().filterKeys { it == "blocked" })
        assertFalse(target.knows("fod"))
    }
}
