package app.jrny.browser.tab

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a Tab keeps of its page when its Profile's history is cleared (SPEC, "Clear browsing data"). */
class ShownPageOnlyTest {

    private fun page(url: String) = """{"url":"$url","title":"T $url","ID":3}"""

    @Test
    fun keepsOnlyTheShownPageWithWhatWasTypedAndTheScroll() {
        val state = """{"history":{"entries":[${page("https://a.example/")},${page("https://b.example/")},${page("https://c.example/")}],"index":2,"requestedIndex":3},""" +
            """"formdata":{"url":"https://b.example/","id":{"note":"half typed"}},"scrolldata":{"scroll":"0,1500"}}"""
        val kept = Json.parseToJsonElement(ShownPageOnly.of(state)!!).jsonObject
        val history = kept["history"]!!.jsonObject
        assertEquals(listOf("https://b.example/"), history["entries"]!!.jsonArray.map { it.jsonObject["url"]!!.jsonPrimitive.content })
        assertEquals(1, history["index"]!!.jsonPrimitive.int)
        assertNull(history["requestedIndex"])
        assertTrue(kept["formdata"].toString().contains("half typed"))
        assertTrue(kept["scrolldata"].toString().contains("1500"))
    }

    @Test
    fun nothingForAStateWithoutAShownPage() {
        assertNull(ShownPageOnly.of("""{"history":{"entries":[],"index":1}}"""))
        assertNull(ShownPageOnly.of("not a state"))
    }
}
