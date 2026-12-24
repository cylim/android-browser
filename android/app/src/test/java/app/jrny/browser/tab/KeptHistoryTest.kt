package app.jrny.browser.tab

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a Tab keeps on disk of its Back and Forward pages: addresses, never page content (SPEC, "Tabs"). */
class KeptHistoryTest {

    private fun page(url: String, extra: String = "") =
        """{"url":"$url","title":"T $url","triggeringPrincipal_base64":"p","ID":3,"docshellUUID":"{u}"$extra}"""

    private fun state(pages: List<String>, index: Int, extra: String = "") =
        """{"history":{"entries":[${pages.joinToString(",")}],"index":$index,"requestedIndex":0,"fromIdx":-1}$extra}"""

    private fun urls(kept: String) = Json.parseToJsonElement(kept).jsonObject["history"]!!.jsonObject["entries"]!!.jsonArray
        .map { it.jsonObject["url"]!!.jsonPrimitive.content }

    private fun index(kept: String) = Json.parseToJsonElement(kept).jsonObject["history"]!!.jsonObject["index"]!!.jsonPrimitive.int

    @Test
    fun keepsTheAddressesAndTheCurrentPage() {
        val kept = KeptHistory.of(state(listOf(page("https://a.example/"), page("https://b.example/"), page("https://c.example/")), index = 2))!!
        assertEquals(listOf("https://a.example/", "https://b.example/", "https://c.example/"), urls(kept))
        assertEquals(2, index(kept))
        assertTrue(kept.contains("T https://b.example/"))
    }

    @Test
    fun leavesOutFormsScrollingPageStateAndFrames() {
        val secret = "hunter2-typed"
        val kept = KeptHistory.of(
            state(
                listOf(
                    page(
                        "https://a.example/",
                        ""","structuredCloneState":"$secret","structuredCloneVersion":8,"srcdocData":"<p>$secret</p>","isSrcdocEntry":true,""" +
                            """"presState":[{"stateKey":"k","scroll":"0,9"}],"wireframe":{"x":"$secret"},"cacheKey":7,""" +
                            """"children":[{"url":"https://frame.example/$secret","title":"f"}]""",
                    ),
                ),
                index = 1,
                extra = ""","formdata":{"id":{"q":"$secret"}},"scrolldata":{"scroll":"0,400"}""",
            ),
        )!!
        assertFalse(kept, kept.contains(secret))
        for (key in listOf("formdata", "scrolldata", "structuredCloneState", "srcdocData", "presState", "wireframe", "children", "cacheKey", "requestedIndex", "fromIdx")) {
            assertFalse(key, kept.contains("\"$key\""))
        }
        assertTrue(kept.contains("triggeringPrincipal_base64"))
    }

    @Test
    fun pagesThatArentWebPagesAreLeftOut() {
        val pages = listOf(page("https://a.example/"), page("data:text/html,<p>mine</p>"), page("https://c.example/"))
        val kept = KeptHistory.of(state(pages, index = 3))!!
        assertEquals(listOf("https://a.example/", "https://c.example/"), urls(kept))
        assertEquals(2, index(kept))
        // A current page that isn't a web page keeps nothing.
        assertNull(KeptHistory.of(state(pages, index = 2)))
    }

    @Test
    fun keepsAtMostFiftyPagesMostlyBehind() {
        val pages = (0 until 120).map { page("https://a.example/$it") }
        val kept = KeptHistory.of(state(pages, index = 61))!!
        val urls = urls(kept)
        assertEquals(KeptHistory.MAX_PAGES, urls.size)
        assertEquals("https://a.example/60", urls[index(kept) - 1])
        assertEquals("https://a.example/70", urls.last())
    }

    @Test
    fun aTabOfLongAddressesKeepsFewerPagesNearestTheCurrent() {
        val long = "x".repeat(5_000)
        val pages = (0 until 20).map { page("https://a.example/$it?$long") }
        val kept = KeptHistory.of(state(pages, index = 15))!!
        assertTrue(kept.length <= KeptHistory.MAX_CHARS)
        val urls = urls(kept)
        assertTrue(urls.size in 2..7)
        assertEquals("https://a.example/14?$long", urls[index(kept) - 1])
        // One page longer than the limit keeps nothing.
        assertNull(KeptHistory.of(state(listOf(page("https://a.example/?" + "y".repeat(KeptHistory.MAX_CHARS))), index = 1)))
    }

    @Test
    fun anythingElseKeepsNothing() {
        assertNull(KeptHistory.of("not json"))
        assertNull(KeptHistory.of("{}"))
        assertNull(KeptHistory.of("""{"history":{"entries":[]}}"""))
        assertNull(KeptHistory.of(state(listOf(page("https://a.example/")), index = 4)))
    }
}
