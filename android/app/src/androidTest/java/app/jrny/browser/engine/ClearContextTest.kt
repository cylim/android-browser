package app.jrny.browser.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A wipe of a Profile's store answers every caller, also when the built-in extension never
 * answers: GeckoView's own clearDataForSessionContext then does it (SPEC, "Clear browsing data").
 */
@RunWith(AndroidJUnit4::class)
class ClearContextTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tabs = mutableListOf<Tab>()

    @After
    fun cleanUp() = onMain { tabs.forEach(Tab::destroy) }

    /** Ends [tab]'s page before a wipe, as the browser does, so the page can't write back what it holds. */
    private fun hold(tab: Tab) {
        val held = java.util.concurrent.CountDownLatch(1)
        onMain { tab.holdForWipe { held.countDown() } }
        org.junit.Assert.assertTrue("the page ended", held.await(10, java.util.concurrent.TimeUnit.SECONDS))
    }

    private fun load(tab: Tab, url: String, title: (String) -> Boolean) {
        onMain { tab.load(url) }
        await("loaded $url", timeoutMs = 20_000) { !tab.isLoading && title(tab.title.trim()) }
    }

    @Test
    fun anExtensionThatNeverAnswersStillGetsTheStoreWipedAndTheCallerAnsweredOnce() {
        TestServer(mapOf("/set" to "set-cookie:jrny_clear=a", "/echo" to "echo-cookies")).use { server ->
            val profile = WebProfile.of(ProfileId("test-clear-silent-${System.nanoTime()}"))
            val tab = onMain { Tab(context, profile).also(tabs::add) }
            load(tab, server.url("/set")) { it == "cookie set" }
            load(tab, server.url("/echo")) { it.startsWith("cookies:") }
            assertEquals("cookies: jrny_clear=a", onMain { tab.title.trim() })

            hold(tab)
            val answers = CopyOnWriteArrayList<Boolean>()
            var late: ((Boolean) -> Unit)? = null
            // As the browser does after a wipe of cookies, the page loads again from the site as
            // soon as the caller is answered: the engine's cache still has it signed in.
            val answered = { finished: Boolean ->
                answers += finished
                tab.resumeAfterWipe(signedOut = true)
            }
            onMain { Engine.clearContext(context, profile.name, done = answered, wipe = { _, then -> late = then }, waitMs = 1_000) }
            await("the caller is answered", timeoutMs = 10_000) { answers.isNotEmpty() }
            assertEquals(listOf(false), answers.toList())
            // GeckoView's own call, handed over just before, wiped the store first: the site gets no cookie.
            await("loaded again signed out", timeoutMs = 20_000) { tab.title.trim() == "cookies:" }
            // An answer that comes after all reaches the caller no second time.
            onMain { late?.invoke(true) }
            Thread.sleep(500)
            assertEquals(listOf(false), answers.toList())
        }
    }

    @Test
    fun theExtensionsWipeAnswersOnceItHasFinished() {
        TestServer(mapOf("/set" to "set-cookie:jrny_clear=b", "/echo" to "echo-cookies")).use { server ->
            val profile = WebProfile.of(ProfileId("test-clear-answer-${System.nanoTime()}"))
            val tab = onMain { Tab(context, profile).also(tabs::add) }
            load(tab, server.url("/set")) { it == "cookie set" }
            load(tab, server.url("/echo")) { it.startsWith("cookies:") }
            assertEquals("cookies: jrny_clear=b", onMain { tab.title.trim() })
            hold(tab)
            val answers = CopyOnWriteArrayList<Boolean>()
            onMain { Engine.clearContext(context, profile.name, done = { answers += it }) }
            await("the caller is answered", timeoutMs = 20_000) { answers.isNotEmpty() }
            assertEquals(listOf(true), answers.toList())
            // The page loads again from the site once it is done, and the site gets no cookie.
            onMain { tab.resumeAfterWipe(signedOut = true) }
            await("loaded again signed out", timeoutMs = 20_000) { tab.title.trim() == "cookies:" }
        }
    }
}
