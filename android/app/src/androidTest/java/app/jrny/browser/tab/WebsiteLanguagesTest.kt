package app.jrny.browser.tab

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.runInPage
import app.jrny.browser.TestServer
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.pageSettings
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.settings.Settings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Settings → General → "Languages for websites" (SPEC, "Languages for websites"): what sites are asked for. */
@RunWith(AndroidJUnit4::class)
class WebsiteLanguagesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tabs = mutableListOf<Tab>()

    @After
    fun cleanUp() = onMain {
        tabs.forEach(Tab::destroy)
        languages(emptyList())
    }

    @Test
    fun sitesAreAskedForTheChosenLanguagesInOrderAndForTheDevicesOnesAgainAfter() {
        TestServer(mapOf("/" to "<title>languages</title>"), loopback = true).use { server ->
            val device = open(WebProfile.of(ProfileId("test-languages")), server.url("/"))
            val deviceList = languagesOf(device)

            onMain { languages(listOf("es", "de")) }
            val chosen = open(WebProfile.of(ProfileId("test-languages")), server.url("/"))
            assertEquals("es,de", languagesOf(chosen))
            val header = server.headers.last().second.single { it.startsWith("Accept-Language:", ignoreCase = true) }
            assertTrue(header, header.substringAfter(':').trim().startsWith("es,de"))
            // What a Private Tab is asked, recorded for SPEC.
            val private = open(WebProfile.privateOf(ProfileId("test-languages"), 1), server.url("/"))
            assertEquals("es,de", languagesOf(private))

            onMain { languages(emptyList()) }
            val again = open(WebProfile.of(ProfileId("test-languages")), server.url("/"))
            assertEquals(deviceList, languagesOf(again))
        }
    }

    /** The page's navigator.languages, joined with commas. */
    private fun languagesOf(tab: Tab): String = runInPage(tab, "navigator.languages.join(',')")!!.trim('"')

    private fun open(profile: WebProfile, url: String): Tab {
        val tab = onMain { Tab(context, profile).also { tabs += it; it.load(url) } }
        await("loaded $url") { !tab.isLoading && tab.title.isNotEmpty() }
        return tab
    }

    private fun languages(list: List<String>) =
        Engine.applyPageSettings(context, Settings(websiteLanguages = list).pageSettings(deviceDark = false))
}
