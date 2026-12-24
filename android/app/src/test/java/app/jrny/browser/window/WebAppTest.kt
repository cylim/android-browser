package app.jrny.browser.window

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebAppTest {
    private fun app(
        start: String? = "https://mail.example/app/inbox",
        scope: String? = "https://mail.example/app/",
        display: String? = "standalone",
        icons: List<WebApp.Icon> = emptyList(),
        page: String = "https://mail.example/app/inbox?x=1",
    ) = WebApp.of(page, start, scope, "Mail", "M", display, "#ff123456", "#ffffffff", icons)

    @Test
    fun onlyAManifestThatAsksForItsOwnWindowIsAWebApp() {
        assertNull(app(display = "browser"))
        assertNull(app(display = null))
        assertEquals("Mail", app(display = "standalone")!!.name)
        assertEquals("Mail", app(display = "minimal-ui")!!.name)
    }

    @Test
    fun itsScopeIsTheAddressesUnderIt() {
        val app = app()!!
        assertTrue(app.inScope("https://mail.example/app/"))
        assertTrue(app.inScope("https://mail.example/app/thread/1?q=2"))
        assertFalse(app.inScope("https://mail.example/other"))
        assertFalse(app.inScope("http://mail.example/app/"))
        assertFalse(app.inScope("https://evil.example/app/"))
        assertFalse(app.inScope(null))
    }

    @Test
    fun aStartOrScopeOnAnotherSiteIsNotTaken() {
        // A start elsewhere falls back to the page that named the manifest.
        assertEquals("https://mail.example/app/inbox?x=1", app(start = "https://evil.example/")!!.start)
        // A scope elsewhere, or one the start isn't in, becomes the start's folder.
        assertEquals("https://mail.example/app/", app(scope = "https://evil.example/")!!.scope)
        assertEquals("https://mail.example/app/", app(scope = "https://mail.example/other/")!!.scope)
    }

    @Test
    fun aManifestCantStartElsewhereOrHideAnotherSitesAddress() {
        // A start that runs script, or that drops to http or another port, is not the site's.
        val page = "https://mail.example/app/inbox?x=1"
        assertEquals(page, app(start = "javascript:alert(document.cookie)")!!.start)
        assertEquals(page, app(start = "http://mail.example/app/inbox")!!.start)
        assertEquals(page, app(start = "https://mail.example:8443/app/inbox")!!.start)
        assertEquals(page, app(start = "https://mail.example@evil.example/app/")!!.start)
        // The window hides the address only on the app's own origin, however the address is written.
        val app = app()!!
        assertFalse(app.inScope("https://mail.example:8443/app/"))
        assertFalse(app.inScope("https://mail.example@evil.example/app/"))
        assertFalse(app.inScope("https://mail.example.evil.example/app/"))
        assertFalse(app.inScope("data:text/html,https://mail.example/app/"))
        assertFalse(app.inScope("javascript:'https://mail.example/app/'"))
    }

    @Test
    fun colorsAreOpaqueAndOnlyHex() {
        // GeckoView hands a manifest's colors over as #AARRGGBB.
        assertEquals(0xFF123456.toInt(), WebApp.color("#80123456"))
        assertEquals(0xFF123456.toInt(), WebApp.color("#123456"))
        assertNull(WebApp.color("red"))
        assertNull(WebApp.color("#fff"))
        assertNull(WebApp.color("#zzzzzz"))
        assertNull(WebApp.color("#-12345"))
        assertNull(WebApp.color(null))
    }

    @Test
    fun theIconIsThePlainOneOfTheSiteClosestTo192() {
        val icons = listOf(
            WebApp.Icon("https://mail.example/48.png", listOf(48), true),
            WebApp.Icon("https://mail.example/512.png", listOf(512), true),
            WebApp.Icon("https://mail.example/192-mask.png", listOf(192), false),
            WebApp.Icon("https://cdn.evil.example/192.png", listOf(192), true),
            WebApp.Icon("https://mail.example/256.png", listOf(256), true),
        )
        assertEquals("https://mail.example/256.png", app(icons = icons)!!.icon)
        assertNull(app()!!.icon)
    }

    @Test
    fun aLongNameIsCut() {
        val app = WebApp.of("https://a.example/", null, null, "x".repeat(200), null, "standalone", null, null)!!
        assertEquals(WebApp.MAX_NAME, app.name.length)
        assertEquals("https://a.example/", app.scope)
    }
}
