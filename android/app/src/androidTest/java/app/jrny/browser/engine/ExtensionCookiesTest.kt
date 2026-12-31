package app.jrny.browser.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.runInPage
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What Okapi tells about an extension with the cookies permission holds (SPEC, "Extensions"): it
 * reads every Profile's cookies, sign-ins included, and its removals don't reach them. The debug
 * build's own extension has that permission for this test (`src/debug/assets/okapi`).
 */
@RunWith(AndroidJUnit4::class)
class ExtensionCookiesTest {

    private var tab: Tab? = null

    @After
    fun destroyTab() {
        onMain { tab?.destroy() }
    }

    @Test
    fun anExtensionReadsAProfilesSignInCookieButCantRemoveIt() {
        val cookie = "okapi_sid=${System.nanoTime()}"
        TestServer(mapOf("/set" to "set-cookie:$cookie; HttpOnly", "/echo" to "echo-cookies")).use { server ->
            val page = onMain {
                Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-extension-cookies"))).also { tab = it }
            }
            onMain { page.load(server.url("/set")) }
            await("cookie set") { !page.isLoading && page.title == "cookie set" }

            // cookies.getAll({}), the call most extensions make, from the extension's background page.
            val read = runInPage(page, "browser.runtime.sendMessage({ type: 'test-cookies' })").orEmpty()
            assertTrue("the extension didn't get the Profile's cookie: $read", read.contains(cookie))

            runInPage(page, "browser.runtime.sendMessage({ type: 'test-remove-cookie', url: location.href, name: 'okapi_sid' })")
            onMain { page.load(server.url("/echo")) }
            await("cookies echoed") { !page.isLoading && page.title.startsWith("cookies:") }
            val sent = onMain { page.title }
            assertTrue("the extension removed the Profile's cookie: $sent", sent.contains(cookie))
        }
    }
}
