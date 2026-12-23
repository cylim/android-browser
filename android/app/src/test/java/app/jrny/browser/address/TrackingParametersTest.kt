package app.jrny.browser.address

import org.junit.Assert.assertEquals
import org.junit.Test

class TrackingParametersTest {
    private fun strip(address: String) = TrackingParameters.strip(address)

    @Test
    fun `click ids go and everything else stays as written`() {
        assertEquals("https://shop.example/item?id=7&color=red%20blue", strip("https://shop.example/item?fbclid=IwAR0&id=7&gclid=abc&color=red%20blue"))
        assertEquals("https://news.example/a?utm_source=mail", strip("https://news.example/a?utm_source=mail&mc_eid=123"))
    }

    @Test
    fun `a name matches whatever its case`() {
        assertEquals("https://example.com/", strip("https://example.com/?FBCLID=1&MsClkId=2"))
    }

    @Test
    fun `an emptied query goes with its question mark, and the fragment stays`() {
        assertEquals("https://example.com/page#top", strip("https://example.com/page?gclid=1#top"))
    }

    @Test
    fun `an address without them is untouched`() {
        assertEquals("https://example.com/?q=fbclid", strip("https://example.com/?q=fbclid"))
        assertEquals("https://example.com/#?gclid=1", strip("https://example.com/#?gclid=1"))
        assertEquals("https://example.com/a", strip("https://example.com/a"))
        assertEquals("https://example.com/?a&&b", strip("https://example.com/?a&&b"))
    }
}
