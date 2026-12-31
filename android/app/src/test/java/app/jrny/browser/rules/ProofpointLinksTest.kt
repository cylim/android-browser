package app.jrny.browser.rules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProofpointLinksTest {
    private val defaults = LinkWrappers(LinkWrappers.DEFAULT)

    /** Links and the address Proofpoint's own decoder reads from each, in pairs. */
    private val cases: List<Pair<String, String>> =
        javaClass.getResourceAsStream("/rules/proofpoint-links.txt")!!.bufferedReader().readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .chunked(2) { (link, address) -> link to address }

    @Test
    fun `v1, v2 and v3 links read as Proofpoint's own decoder reads them`() {
        assertEquals(7, cases.size)
        for ((link, address) in cases) {
            assertEquals(link, address, ProofpointLinks.carried(link))
            // Site Rules see through them, as through any Link Wrapper.
            assertEquals(link, address, defaults.unwrap(link))
        }
    }

    @Test
    fun `a URL Defense link around another wrapper is read through both`() {
        val safeLink = "https://eur01.safelinks.protection.outlook.com/?url=https%3A%2F%2Fgithub.com%2Forg&data=x"
        val link = "https://urldefense.com/v3/__" + safeLink + "__;!!abc!def$"
        assertEquals("https://github.com/org", defaults.unwrap(link))
    }

    @Test
    fun `a link that breaks the format carries nothing`() {
        for (link in listOf(
            // A table too short for its stars, a run letter that isn't one, a table that isn't base64url.
            "https://urldefense.com/v3/__https://example.com/a*b*c__;Kw!!x$",
            "https://urldefense.com/v3/__https://example.com/a**!__;KysrKys!!x$",
            "https://urldefense.com/v3/__https://example.com/a*__;K+w!!x$",
            "https://urldefense.com/v3/__https://example.com/a*__;Kw",
            // No address, an address that isn't a web page, a bad escape.
            "https://urldefense.com/v3/____;!!x$",
            "https://urldefense.com/v3/__javascript:alert(1)__;!!x$",
            "https://urldefense.com/v3/__data:text/html,hi__;!!x$",
            "https://urldefense.com/v3/__https://example.com/%zz__;!!x$",
            "https://urldefense.proofpoint.com/v2/url?u=javascript-3Aalert-281-29&d=x",
            "https://urldefense.proofpoint.com/v2/url?u=http-3A__a.example&u=http-3A__b.example&d=x",
            "https://urldefense.proofpoint.com/v2/url?d=x",
            "https://urldefense.proofpoint.com/v2/url?u=http-3A__a.example-2&d=x",
            "https://urldefense.proofpoint.com/v4/url?u=http-3A__a.example&d=x",
            // Only Proofpoint's own hosts, over https.
            "http://urldefense.com/v3/__https://example.com__;!!x$",
            "https://urldefense.com.evil.example/v3/__https://example.com__;!!x$",
            "https://evil.example/urldefense.com/v3/__https://example.com__;!!x$",
            "https://urldefense.proofpoint.com.evil.example/v2/url?u=http-3A__a.example&d=x",
            // A browser reads `\` as `/` and drops tabs and line breaks: these load evil.example.
            "https://evil.example\\@urldefense.com/v3/__https://bank.example__;!!x$",
            "https://evil.example\\urldefense.com/v3/__https://bank.example__;!!x$",
            "https://evil.example\t\\@urldefense.com/v3/__https://bank.example__;!!x$",
            "https://evil.example\\\n@urldefense.com/v3/__https://bank.example__;!!x$",
            "https://evil.example@urldefense.com/v3/__https://bank.example__;!!x$",
        )) {
            assertNull(link, ProofpointLinks.carried(link))
            assertNull(link, defaults.unwrap(link))
        }
    }

    @Test
    fun `only the path is read, never the fragment`() {
        assertNull(ProofpointLinks.carried("https://urldefense.com/v3/#/v3/__https://example.com__;!!x$"))
    }

    @Test
    fun `a URL Defense link stays as it came, since Proofpoint signs it`() {
        val link = "https://urldefense.com/v3/__https://example.com/?utm_source=x__;!!abc!def$?utm_source=mail"
        assertEquals(link, defaults.withoutTracking(link))
    }

    @Test
    fun `Barracuda's Link Protection is read through its a parameter`() {
        assertEquals(
            "https://github.com/org/repo?tab=1",
            defaults.unwrap("https://linkprotect.cudasvc.com/url?a=https%3a%2f%2fgithub.com%2forg%2frepo%3ftab%3d1&c=E,1,abc&typo=1"),
        )
    }
}
