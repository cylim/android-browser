package app.jrny.browser.tab

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Reader view (SPEC, "Reader view") with a hostile article: one that tries every way an article's
 * HTML could run a script, load something or leave the reader page. Each try asks [TestServer]
 * for a path that starts with `/hostile`, so a request for one means the try worked.
 */
@RunWith(AndroidJUnit4::class)
class ReaderViewTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val words = "Okapis live in the rainforest of the Congo, and they eat leaves, fruit and fungi. ".repeat(12)
    private val hostile = """
        <p>$words</p>
        <script>fetch('/hostile-script')</script>
        <p><img src="/picture.png" alt="An okapi" onload="fetch('/hostile-onload')" srcset="/hostile-srcset 2x"></p>
        <p>$words <a href="javascript:fetch('/hostile-javascript-link')">a link that runs</a>
           and <a href="/elsewhere" onclick="fetch('/hostile-onclick')">a link</a>.</p>
        <svg><image href="/hostile-svg"></image><script>fetch('/hostile-svg-script')</script></svg>
        <iframe src="/hostile-frame"></iframe>
        <object data="/hostile-object"></object>
        <form action="/hostile-form"><input name="q"><button>Send</button></form>
        <style>@import url(/hostile-import); p { background: url(/hostile-css) }</style>
        <div style="background-image: url(/hostile-style)"><p>$words</p></div>
        <video src="/hostile-video" autoplay></video>
        <math><mtext><a href="/hostile-mathml">x</a></mtext></math>
        <p>$words</p>
    """.trimIndent()
    private val server = TestServer(
        mapOf(
            "/article" to "<html><head><title>Okapis &lt;/title&gt;&lt;script&gt;</title>" +
                "<meta name=\"author\" content=\"&lt;img src=/hostile-byline onerror=fetch('/hostile-byline')&gt;\"></head>" +
                "<body><nav>Home | News</nav><article><h1>Okapis</h1>$hostile</article><footer>Footer</footer></body></html>",
            "/plain" to "<title>Not an article</title><p>Hello</p>",
            "/nested" to "<html><head><title>Nested</title></head><body><article><h1>Okapis</h1><p>$words</p>" +
                "<ul><li>Leaves first. <p>Fruit second.</p> Fungi last.</li></ul>" +
                "<blockquote>The forest giraffe <b>hides</b> well.<p>$words</p></blockquote><p>$words</p></article></body></html>",
            "/picture.png" to "not really a picture",
        ),
    )
    private val tabs = mutableListOf<Tab>()

    private fun tab(profile: WebProfile): Tab = onMain { Tab(context, profile).also(tabs::add) }

    @After
    fun cleanUp() {
        onMain { tabs.forEach(Tab::destroy) }
        server.close()
    }

    private val colors = ReaderLook("#ffffff", "#000000", "#444444", "#0000ff")

    /** Loads the article in [tab], opens Reader view, and gives what the page asked the server for meanwhile. */
    private fun openReader(tab: Tab): List<String> {
        val address = server.url("/article")
        onMain { tab.load(address) }
        await("the page has an article", timeoutMs = 20_000) { tab.readerable }
        // What the page itself asked for doesn't count: only what Reader view asks for.
        Thread.sleep(500)
        server.requests.clear()
        var failed = false
        onMain { tab.openReader(colors) { failed = true } }
        await("Reader view shows", timeoutMs = 10_000) { tab.reader != null || failed }
        assertFalse("the page has an article", failed)
        await("the article's picture is asked for", timeoutMs = 10_000) { server.requests.any { it.first == "/picture.png" || it.first.startsWith("/hostile") } }
        Thread.sleep(2_000)
        assertEquals("the address stays the page's", address, onMain { tab.url })
        return server.requests.map { it.first }
    }

    @Test
    fun aHostileArticleRunsAndLoadsNothingButItsPicture() {
        val tab = tab(WebProfile.of(ProfileId("test-reader-${System.nanoTime()}")))
        val asked = openReader(tab)
        assertEquals(listOf<String>(), asked.filter { it.startsWith("/hostile") })
        val article = onMain { tab.reader!!.article!! }
        for (gone in listOf("<script", "onload", "onclick", "onerror", "javascript:", "<iframe", "<object", "<form", "<input", "<style", "style=", "<svg", "<math", "<video", "srcset")) {
            assertFalse("$gone is cleaned out", article.html.contains(gone, ignoreCase = true))
        }
        assertTrue(article.html.contains("rainforest"))
        assertTrue(article.html.contains(server.url("/elsewhere")))
        // The page's title and byline are text, never markup, on the reader page.
        val page = ReaderPage.html(article, server.url("/article"), colors)
        assertFalse(page.contains("<script"))
        assertFalse(page.contains("<img src=/hostile"))
    }

    /** Listen reads every word of the article: the text of a list item or a quote that holds a paragraph too, in order. */
    @Test
    fun listenSaysTheTextOfAnElementThatHoldsAnotherParagraph() {
        val tab = tab(WebProfile.of(ProfileId("test-reader-${System.nanoTime()}")))
        onMain { tab.load(server.url("/nested")) }
        await("the page has an article", timeoutMs = 20_000) { tab.readerable }
        onMain { tab.openReader(colors) {} }
        await("Reader view shows", timeoutMs = 10_000) { tab.reader?.article != null }
        val said = onMain { tab.reader!!.article!!.say.map { it.text } }
        val nested = said.filter { it.length < 60 && it != "Okapis" }
        assertEquals(listOf("Leaves first.", "Fruit second.", "Fungi last.", "The forest giraffe hides well."), nested)
        // Each piece has an id the reader page can mark, and the page holds it.
        val article = onMain { tab.reader!!.article!! }
        article.say.forEach { assertTrue(it.id, article.html.contains("id=\"${it.id}\"")) }
    }

    @Test
    fun backClosesReaderViewAndLeavesThePageAsItWas() {
        val tab = tab(WebProfile.of(ProfileId("test-reader-${System.nanoTime()}")))
        openReader(tab)
        val title = onMain { tab.title }
        onMain { tab.goBack() }
        assertNull(onMain { tab.reader })
        assertEquals(server.url("/article"), onMain { tab.url })
        assertEquals(title, onMain { tab.title })
        assertTrue("the page is still there to open it again", onMain { tab.readerable })
    }

    @Test
    fun aNewPageClosesReaderView() {
        val tab = tab(WebProfile.of(ProfileId("test-reader-${System.nanoTime()}")))
        openReader(tab)
        onMain { tab.load(server.url("/plain")) }
        assertNull(onMain { tab.reader })
        await("the new page loaded") { tab.title == "Not an article" && !tab.isLoading }
        Thread.sleep(1_000)
        assertFalse("a page without an article offers no Reader view", onMain { tab.readerable })
    }

    @Test
    fun worksInAPrivateTab() {
        val tab = tab(WebProfile.privateOf(ProfileId("test-reader-${System.nanoTime()}"), 1))
        val asked = openReader(tab)
        assertEquals(listOf<String>(), asked.filter { it.startsWith("/hostile") })
        assertNotNull(onMain { tab.reader })
    }
}
