package app.jrny.browser.address

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TrackingParameters against the copies of Brave's and Firefox's lists in
 * `src/test/resources/tracking`, which `android/refresh-tracking-lists.sh` downloads again. A
 * name either list strips and Okapi doesn't fails here, and the message names it.
 */
class TrackingListsTest {
    private fun read(name: String) = Json.parseToJsonElement(javaClass.getResource("/tracking/$name")!!.readText())

    private fun JsonArray.strings() = map { it.jsonPrimitive.content }

    private val names = TrackingParameters.NAMES.toSet()

    /** The host a Brave include or exclude pattern names, or null for the pattern of every site. */
    private fun host(pattern: String) = pattern.substringAfter("://").substringBefore('/').removePrefix("*.").takeUnless { it == "*" }

    @Test
    fun `the copies say the day they were read`() {
        val day = javaClass.getResource("/tracking/read-on.txt")!!.readText().trim()
        assertTrue(day, Regex("""\d{4}-\d{2}-\d{2}""").matches(day))
    }

    @Test
    fun `every name of Brave's lists goes where Brave strips it`() {
        val entries = read("brave-query-filter.json").jsonArray.map { it.jsonObject }
        assertTrue(entries.isNotEmpty())
        for (entry in entries) {
            val params = entry.getValue("params").jsonArray.strings().map { it.lowercase() }
            val hosts = entry.getValue("include").jsonArray.strings().map(::host)
            for (host in hosts) {
                val kept = if (host == null) names else names + TrackingParameters.SITE_NAMES[host].orEmpty()
                assertEquals("Brave strips these on ${host ?: "every site"}", emptyList<String>(), params - kept)
            }
            // A site Brave leaves alone is one Okapi leaves alone.
            for (host in entry.getValue("exclude").jsonArray.strings().mapNotNull(::host)) {
                assertTrue("Brave keeps parameters on $host", host in TrackingParameters.KEPT_ON)
            }
        }
    }

    @Test
    fun `every name of Firefox's list goes, and the sites it allows keep them`() {
        val records = read("firefox-query-stripping.json").jsonObject.getValue("changes").jsonArray.map { it as JsonObject }
        assertTrue(records.isNotEmpty())
        val strip = records.flatMap { it["stripList"]?.jsonArray?.strings().orEmpty() }.map { it.lowercase() }
        val allow = records.flatMap { it["allowList"]?.jsonArray?.strings().orEmpty() }
        assertTrue(strip.isNotEmpty())
        assertEquals("Firefox strips these", emptyList<String>(), strip - names)
        assertEquals("Firefox keeps parameters on these", emptyList<String>(), allow - TrackingParameters.KEPT_ON)
    }

    @Test
    fun `a link of a site Firefox allows keeps its click id`() {
        val ad = "https://www.googleadservices.com/pagead/aclk?sa=L&gclid=abc&adurl=https://shop.example/"
        assertEquals(ad, TrackingParameters.strip(ad))
        assertEquals("https://shop.example/", TrackingParameters.strip("https://shop.example/?gclid=abc"))
    }

    @Test
    fun `a restarted load sends its referrer only to its own origin, and never against the page's markup`() {
        assertTrue(TrackingParameters.keepsReferrer("https://shop.example/a", "https://shop.example/b?gclid=1", null))
        assertTrue(TrackingParameters.keepsReferrer("https://shop.example/a", "https://shop.example/b", "origin"))
        assertEquals(false, TrackingParameters.keepsReferrer("https://shop.example/a", "https://other.example/b", null))
        assertEquals(false, TrackingParameters.keepsReferrer("https://shop.example/a", "https://shop.example/b", " No-Referrer "))
        assertEquals(false, TrackingParameters.keepsReferrer("https://shop.example/a", "https://shop.example/b", "never"))
        assertEquals(false, TrackingParameters.keepsReferrer(null, "https://shop.example/b", null))
    }
}
