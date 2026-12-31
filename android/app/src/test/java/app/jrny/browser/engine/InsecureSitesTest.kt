package app.jrny.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Test

/** The engine names a session context as GeckoView's `StorageController` does. */
class InsecureSitesTest {
    @Test
    fun aContextIsNamedByItsBytesInHex() {
        // "jrny" is 6a 72 6e 79.
        assertEquals("gvctx6a726e79", InsecureSites.engineContextId("jrny"))
        assertEquals("gvctx" + "jrny-profile-1".toByteArray().joinToString("") { "%02x".format(it) }, InsecureSites.engineContextId("jrny-profile-1"))
    }
}
