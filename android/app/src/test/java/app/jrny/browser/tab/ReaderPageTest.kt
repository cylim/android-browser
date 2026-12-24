package app.jrny.browser.tab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The page Okapi writes around an article for Reader view (SPEC, "Reader view"). */
class ReaderPageTest {
    private val colors = ReaderLook("#ffffff", "#000000", "#444444", "#0000ff")

    @Test
    fun thePageHoldsItselfToItsPolicyBeforeAnythingElse() {
        val page = ReaderPage.html(Article(title = "T", html = "<p>x</p>"), "https://example.com/a", colors)
        val head = page.substringBefore("<meta charset")
        assertTrue(head.contains("default-src 'none'; img-src https: data:;"))
        assertFalse(page.substringAfter("Content-Security-Policy").contains("script-src"))
    }

    @Test
    fun anHttpPageMayShowItsOwnHttpImages() {
        assertTrue(ReaderPage.policy("http://example.com/").contains("img-src http: https: data:"))
        assertTrue(ReaderPage.policy("https://example.com/").contains("img-src https: data:;"))
    }

    @Test
    fun theTitleBylineAndSiteAreTextNotMarkup() {
        val article = Article(
            title = "</title><script>alert(1)</script>",
            byline = "<img src=x onerror=alert(1)>",
            siteName = "\"><b>",
            html = "<p>x</p>",
        )
        val page = ReaderPage.html(article, "https://example.com/", colors)
        assertFalse(page.contains("<script>"))
        assertFalse(page.contains("<img src=x"))
        assertFalse(page.contains("\"><b>"))
        assertTrue(page.contains("&lt;/title&gt;&lt;script&gt;"))
    }

    @Test
    fun onlyAKnownLanguageAndDirectionAndOnlyColorsGoIn() {
        val page = ReaderPage.html(Article(lang = "en\" onload=\"x", dir = "rtl\"", html = "<p>x</p>"), "https://example.com/", colors.copy(text = "red;}</style><script>"))
        assertTrue(page.startsWith("<!DOCTYPE html><html dir=\"ltr\"><head>"))
        assertFalse(page.contains("</style><script>"))
    }

    @Test
    fun theReadersFontAndSizeAreThePersons() {
        val serif = ReaderPage.html(Article(html = "<p>x</p>"), "https://example.com/", colors)
        assertTrue(serif.contains("font: 18px/1.6 serif;"))
        val sans = ReaderPage.html(Article(html = "<p>x</p>"), "https://example.com/", colors.copy(sans = true, size = 150))
        assertTrue(sans.contains("font: 27px/1.6 sans-serif;"))
        assertTrue(sans.contains("font: bold 42px/1.25 sans-serif;"))
        // A size beyond the range, as a hand-made backup could hold, stays within it.
        assertTrue(ReaderPage.html(Article(html = "<p>x</p>"), "https://example.com/", colors.copy(size = 9_000)).contains("font: 36px/1.6 serif;"))
    }

    @Test
    fun anAnswerWithoutAnArticleIsNone() {
        assertNull(Article.parse("null"))
        assertNull(Article.parse("{\"title\":\"x\",\"html\":\" \"}"))
        assertNull(Article.parse("not json"))
        assertEquals("x", Article.parse("{\"title\":\"x\",\"html\":\"<p>a</p>\",\"other\":1}")?.title)
    }
}
