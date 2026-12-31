package app.jrny.browser.handoff

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** How a link for another app is read: only the link goes, and an intent for a web page stays a web link. */
@RunWith(AndroidJUnit4::class)
class AppLinkTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun aPhoneLinkIsForAnotherApp() {
        val link = AppLink.of(context, "tel:+15550100")!!
        assertEquals("tel", link.scheme)
        assertTrue(link.openable)
        assertNull(link.webAddress)
    }

    @Test
    fun aWebLinkThatAnAppOpensIsOfferedForItAndOneOnlyBrowsersOpenIsNot() {
        approve()
        val link = AppLink.forWeb(context, "https://$SITE/video")!!
        assertEquals("Test link app", link.appName(context))
        assertTrue(link.openable)
        assertNull(AppLink.forWeb(context, "https://example.com/"))
    }

    /**
     * Android shows Okapi an app only for the schemes its manifest lists. The test app is always
     * visible to the app it tests, so this checks the naming, not the list: an unlisted scheme
     * names the test app too.
     */
    @Test
    fun aLinkForAListedSchemeNamesItsApp() {
        assertEquals("Test link app", AppLink.of(context, "zoommtg://zoom.us/join?confno=123")!!.appName(context))
    }

    /**
     * A link for a scheme Okapi lists that no app on the device opens offers no Open, so the bar
     * says at once that no app can open it. The emulator has no Signal app.
     */
    @Test
    fun aLinkForAListedSchemeThatNoAppOpensIsNotOpenable() {
        val signal = Intent(Intent.ACTION_VIEW, Uri.parse("sgnl://signal.me/#p/+15550100")).addCategory(Intent.CATEGORY_BROWSABLE)
        assumeTrue(context.packageManager.queryIntentActivities(signal, PackageManager.MATCH_DEFAULT_ONLY).isEmpty())
        assertFalse(AppLink.of(context, "sgnl://signal.me/#p/+15550100")!!.openable)
        // One the test app opens stays openable.
        assertTrue(AppLink.of(context, "zoommtg://zoom.us/join?confno=123")!!.openable)
    }

    @Test
    fun aWebPageIsNoLinkForAnotherApp() {
        assertNull(AppLink.of(context, "https://example.com/"))
        assertNull(AppLink.of(context, "data:text/plain,hi"))
    }

    @Test
    fun anIntentForAWebPageThatNamesNoAppIsAWebLink() {
        val link = AppLink.of(context, "intent://example.com:8080/path?q=1#Intent;scheme=https;end")!!
        assertEquals("https://example.com:8080/path?q=1", link.webAddress)
    }

    @Test
    fun anIntentForAWebPageThatNamesOkapiIsAWebLinkThatStaysInTheTab() {
        // Handed over, it would come back through LinkActivity as an Incoming Link: out of a
        // Private Tab, or into the Profile a Site Rule names.
        val link = AppLink.of(context, "intent://example.com/a#Intent;scheme=https;package=${context.packageName};end")!!
        assertEquals("https://example.com/a", link.webAddress)
    }

    @Test
    fun anIntentForAWebPageThatNamesAnotherBrowserIsAWebLink() {
        val other = context.packageManager
            .queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse("https://okapi.invalid/")).addCategory(Intent.CATEGORY_BROWSABLE), PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }
            .firstOrNull { it != context.packageName }
        assumeTrue("another browser is installed", other != null)
        val link = AppLink.of(context, "intent://example.com/a#Intent;scheme=https;package=$other;end")!!
        assertEquals("https://example.com/a", link.webAddress)
    }

    @Test
    fun anIntentForAWebPageThatNamesAnAppGoesToThatApp() {
        val link = AppLink.of(context, "intent://$SITE/video#Intent;scheme=https;package=${context.packageName}.test;end")!!
        assertNull(link.webAddress)
        assertTrue(link.openable)
    }

    @Test
    fun anIntentKeepsItsWebFallbackAndNothingElseOfThePages() {
        val link = AppLink.of(
            context,
            "intent://open/item#Intent;scheme=myapp;package=com.example.app;component=com.example.app/.Secret;" +
                "S.browser_fallback_url=https%3A%2F%2Fexample.com%2Fitem;S.token=abc;end",
        )!!
        assertEquals("https://example.com/item", link.fallback)
        assertNull(link.webAddress)
        assertTrue(link.openable)
    }

    @Test
    fun anIntentForAFileOpensInNoApp() {
        val file = AppLink.of(context, "intent:///sdcard/x#Intent;scheme=file;action=android.intent.action.VIEW;end")!!
        assertFalse(file.openable)
        assertFalse(AppLink.of(context, "intent://media/external/x#Intent;scheme=content;end")!!.openable)
        // What Android would have thrown when the person tapped Open: the app crashed.
        assertFalse(file.open(context))
    }

    @Test
    fun aFallbackThatIsntAWebPageIsIgnored() {
        val link = AppLink.of(context, "intent://x#Intent;scheme=myapp;S.browser_fallback_url=javascript%3Aalert(1);end")!!
        assertNull(link.fallback)
    }

    @Test
    fun aLinkForAnAppThatIsntThereOffersItsPageInAnAppStoreWhenThereIsOne() {
        val link = AppLink.of(context, "intent://x#Intent;scheme=okapitest;package=com.example.notinstalled;end")!!
        val store = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.example.notinstalled")).addCategory(Intent.CATEGORY_BROWSABLE)
        val hasStore = context.packageManager.queryIntentActivities(store, PackageManager.MATCH_DEFAULT_ONLY).isNotEmpty()
        val none = link.unopenable(context)
        assertFalse(none.openable)
        assertEquals(hasStore, none.inStore)
        // A link that names no app has no page in a store.
        assertFalse(AppLink.of(context, "intent://x#Intent;scheme=okapitest;end")!!.unopenable(context).inStore)
    }
}
