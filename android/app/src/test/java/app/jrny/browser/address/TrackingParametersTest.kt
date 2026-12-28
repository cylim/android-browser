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

    @Test
    fun `a share button's id goes from its own site's links`() {
        assertEquals("https://youtu.be/dQw4w9WgXcQ", strip("https://youtu.be/dQw4w9WgXcQ?si=Hk3oX6cE9u5cBq2M"))
        // The video and its start time stay.
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42", strip("https://www.youtube.com/watch?v=dQw4w9WgXcQ&si=Hk3oX6cE9u5cBq2M&t=42"))
        assertEquals("https://music.youtube.com/watch?v=lYBUbBu4W08", strip("https://music.youtube.com/watch?v=lYBUbBu4W08&si=r7Y0Pq2LhT9aZcVb"))
        assertEquals("https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT", strip("https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT?si=8f2a7c1d9e4b4a6f"))
        assertEquals("https://www.instagram.com/reel/C1a2b3c4d5e/", strip("https://www.instagram.com/reel/C1a2b3c4d5e/?igsh=MWNvdTd3a3FiZzE2Ng=="))
        assertEquals("https://www.instagram.com/p/C1a2b3c4d5e/?img_index=2", strip("https://www.instagram.com/p/C1a2b3c4d5e/?img_index=2&igshid=MzRlODBiNWFlZA%3D%3D"))
        assertEquals("https://x.com/okapi/status/1871234567890123456", strip("https://x.com/okapi/status/1871234567890123456?s=46&t=AbCdEfGhIjKlMnOpQrStUv"))
        assertEquals("https://twitter.com/okapi/status/1?lang=en", strip("https://twitter.com/okapi/status/1?ref_src=twsrc%5Etfw&lang=en"))
    }

    @Test
    fun `the same names stay on other sites`() {
        assertEquals("https://example.com/search?si=1&t=2&s=3", strip("https://example.com/search?si=1&t=2&s=3"))
        assertEquals("https://notyoutube.com/?si=1", strip("https://notyoutube.com/?si=1"))
        assertEquals("https://www.google.com/search?q=okapi&si=AKbGX_x", strip("https://www.google.com/search?q=okapi&si=AKbGX_x"))
    }

    @Test
    fun `the ids brave and firefox strip go, and names that only look like them stay`() {
        for (name in listOf("srsltid", "_gl", "__hstc", "__hssc", "__hsfp", "irclickid", "ysclid", "ymclid", "mtm_cid", "pk_cid", "_branch_match_id", "bsft_clkid", "sfmc_id", "et_rid", "oft_id", "hsCtaTracking", "guce_referrer_sig", "vero_conv")) {
            assertEquals(name, "https://shop.example/item?id=7", strip("https://shop.example/item?id=7&$name=abc"))
        }
        // A page's own parameter whose name is close stays: Google's country, a page number, a campaign tag.
        assertEquals("https://www.google.com/search?q=okapi&gl=de&hl=en", strip("https://www.google.com/search?q=okapi&gl=de&hl=en&srsltid=AfmBOo"))
        assertEquals("https://example.com/list?page=2&utm_campaign=winter&mtm_campaign=winter", strip("https://example.com/list?page=2&utm_campaign=winter&mtm_campaign=winter&pk_cid=9"))
        // X's `a` goes from X's links only; elsewhere `a` is the page's own.
        assertEquals("https://x.com/okapi/status/1", strip("https://x.com/okapi/status/1?a=1&s=20"))
        assertEquals("https://example.com/?a=1", strip("https://example.com/?a=1"))
    }
}
