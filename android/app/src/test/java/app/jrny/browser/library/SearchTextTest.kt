package app.jrny.browser.library

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchTextTest {

    /** A pasted paragraph searches by its first words, so no query takes more arguments than SQLite allows. */
    @Test
    fun aLongSearchCountsEachWordOnceAndOnlyTheFirstOnes() {
        val paragraph = (1..1_200).joinToString(" ") { "word$it" }
        assertEquals((1..SearchText.MAX_WORDS).map { "word$it" }, SearchText.words(paragraph))
        assertEquals(listOf("okapi", "github"), SearchText.words("Okapi github OKAPI  github"))
    }
}
