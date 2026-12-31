package app.jrny.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TextFragmentTest {
    @Test
    fun aShortSelectionGoesWholeWithItsSpacesOneAndItsSignsEncoded() {
        assertEquals(
            "https://example.com/a?id=7#:~:text=The%20okapi%2C%20a%20giraffe%2Dlike%20animal%20%26%20%C3%BCber",
            TextFragment.link("https://example.com/a?id=7&fbclid=x#top", "  The okapi,\n a giraffe-like   animal & über "),
        )
    }

    @Test
    fun aLongSelectionGoesByItsFirstAndLastWords() {
        val text = "The okapi lives in the rainforests of the Democratic Republic of the Congo and eats leaves buds and fruit every day"
        assertEquals(
            "https://example.com/#:~:text=The%20okapi%20lives,fruit%20every%20day",
            TextFragment.link("https://example.com/", text),
        )
    }

    @Test
    fun onlyAWebPageWithSomethingSelectedHasOne() {
        assertNull(TextFragment.link("about:blank", "text"))
        assertNull(TextFragment.link("https://example.com/", " \n "))
    }
}
