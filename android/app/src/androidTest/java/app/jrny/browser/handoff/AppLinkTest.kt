package app.jrny.browser.handoff

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith

/** How a link for another app is read: only the link goes, and an intent for a web page stays a web link. */
@RunWith(AndroidJUnit4::class)
class AppLinkTest {

    @Test
    fun aPhoneLinkIsForAnotherApp() {
        val link = AppLink.of("tel:+15550100")!!
        assertEquals("tel", link.scheme)
        assertTrue(link.openable)
        assertNull(link.webAddress)
    }

    @Test
    fun aWebLinkThatAnAppOpensIsOfferedForItAndOneOnlyBrowsersOpenIsNot() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        approve()
        val link = AppLink.forWeb(context, "https://$SITE/video")!!
        assertEquals("Test link app", link.appName(context))
        assertTrue(link.openable)
        assertNull(AppLink.forWeb(context, "https://example.com/"))
    }

    @Test
    fun aWebPageIsNoLinkForAnotherApp() {
        assertNull(AppLink.of("https://example.com/"))
        assertNull(AppLink.of("data:text/plain,hi"))
    }

    @Test
    fun anIntentForAWebPageThatNamesNoAppIsAWebLink() {
        val link = AppLink.of("intent://example.com:8080/path?q=1#Intent;scheme=https;end")!!
        assertEquals("https://example.com:8080/path?q=1", link.webAddress)
    }

    @Test
    fun anIntentKeepsItsWebFallbackAndNothingElseOfThePages() {
        val link = AppLink.of(
            "intent://open/item#Intent;scheme=myapp;package=com.example.app;component=com.example.app/.Secret;" +
                "S.browser_fallback_url=https%3A%2F%2Fexample.com%2Fitem;S.token=abc;end",
        )!!
        assertEquals("https://example.com/item", link.fallback)
        assertNull(link.webAddress)
        assertTrue(link.openable)
    }

    @Test
    fun anIntentForAFileOpensInNoApp() {
        val file = AppLink.of("intent:///sdcard/x#Intent;scheme=file;action=android.intent.action.VIEW;end")!!
        assertFalse(file.openable)
        assertFalse(AppLink.of("intent://media/external/x#Intent;scheme=content;end")!!.openable)
        // What Android would have thrown when the person tapped Open: the app crashed.
        assertFalse(file.open(InstrumentationRegistry.getInstrumentation().targetContext))
    }

    @Test
    fun aFallbackThatIsntAWebPageIsIgnored() {
        val link = AppLink.of("intent://x#Intent;scheme=myapp;S.browser_fallback_url=javascript%3Aalert(1);end")!!
        assertNull(link.fallback)
    }
}
