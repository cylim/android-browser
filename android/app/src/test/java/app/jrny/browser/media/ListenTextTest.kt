package app.jrny.browser.media

import app.jrny.browser.tab.Article
import app.jrny.browser.tab.ReaderLook
import app.jrny.browser.tab.ReaderPage
import app.jrny.browser.tab.Said
import app.jrny.browser.ui.nextRate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** What Listen reads of an article, and in which pieces (SPEC, "Listen"). */
class ListenTextTest {
    @Test
    fun aParagraphIsSaidASentenceAtATime() {
        assertEquals(
            listOf("Okapis live in the Congo.", "They eat leaves!", "Do they?"),
            Listen.sentencesOf("Okapis live in the Congo. They eat leaves! Do they?", Locale.ENGLISH, 4000),
        )
        assertEquals(listOf("オカピはコンゴにいる。", "葉を食べる。"), Listen.sentencesOf("オカピはコンゴにいる。葉を食べる。", Locale.JAPANESE, 4000))
    }

    @Test
    fun aSentenceLongerThanTheEngineTakesIsCutAtASpace() {
        val pieces = Listen.sentencesOf("word ".repeat(30).trim(), Locale.ENGLISH, 22)
        assertTrue(pieces.all { it.length <= 22 })
        assertEquals("word ".repeat(30).trim(), pieces.joinToString(" "))
    }

    @Test
    fun theTitleIsSaidFirstAndOnlyParagraphsThePageCanMarkAreKept() {
        val answer = """{"title":"Okapis","html":"<p id=\"a\">x</p>","say":[{"id":"a","text":"First."},{"id":"x\" onload=\"y","text":"Bad id."},{"id":"b","text":"  "}]}"""
        val article = Article.parse(answer)!!
        assertEquals(listOf(Said("a", "First.")), article.say)
        assertEquals(listOf(Said(ReaderPage.TITLE_ID, "Okapis"), Said("a", "First.")), article.spoken())
        // A reading list's copy from before Listen has nothing to say.
        assertEquals(emptyList<Said>(), Article(title = "Okapis", html = "<p>x</p>").spoken())
    }

    @Test
    fun theReaderPageMarksTheParagraphSaidWithoutAScript() {
        val page = ReaderPage.html(Article(title = "Okapis", html = "<p>x</p>"), "https://example.com/", ReaderLook("#ffffff", "#000000", "#444444", "#0000ff"))
        assertTrue(page.contains("<h1 class=\"title\" id=\"okapi-title\">"))
        assertTrue(page.contains(":target {"))
    }

    @Test
    fun theSpeedGoesRoundTheRates() {
        assertEquals(125, nextRate(100))
        assertEquals(75, nextRate(200))
        assertEquals(75, nextRate(42))
    }
}
