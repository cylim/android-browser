package app.jrny.browser.profile

import app.jrny.browser.tab.firstWindow

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.JrnyApplication
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.tab.Tab
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * "Clear when Okapi closes" after Android really ends the app (SPEC, "Clear when Okapi closes"):
 * [aProfileIsReadyToClear] leaves a Profile with the switch on, a cookie, a visit and a Tab, the
 * process is then killed with `am force-stop`, and [theNextStartClearedItBeforeAnyPageLoaded] runs
 * in the new process, whose start did the clearing. Both run only when asked for with the argument
 * `okapiKill`, in that order, as docs/security-observations.md shows: on its own each would fail.
 */
@RunWith(AndroidJUnit4::class)
class ClearOnCloseKillTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = context.applicationContext as JrnyApplication
    private val repositories = app.repositories

    private fun phase(name: String) = assumeTrue(InstrumentationRegistry.getArguments().getString("okapiKill") == name)

    private fun personal() = runBlocking { repositories.profiles.activeProfile.filterNotNull().first() }

    @Test
    fun aProfileIsReadyToClear() {
        phase("1")
        TestServer(mapOf("/set" to "set-cookie:kill=1", "/echo" to "echo-cookies")).use { server ->
            val profile = personal()
            runBlocking {
                repositories.profiles.update(profile.copy(clearOnClose = true))
                repositories.history.record(profile.id, server.url("/set"))
                repositories.tabs.openBehind(firstWindow(profile.id), server.url("/set"))
            }
            val tab = onMain { Tab(context, WebProfile.of(profile.id)) }
            try {
                onMain { tab.load(server.url("/set")) }
                await("the cookie is set") { tab.title == "cookie set" }
                onMain { tab.load(server.url("/echo")) }
                await("the page heard it") { tab.title == "cookies: kill=1" }
                // The engine writes cookies to its database a moment later, and the kill comes next.
                Thread.sleep(3_000)
            } finally {
                onMain { tab.destroy() }
            }
        }
    }

    @Test
    fun theNextStartClearedItBeforeAnyPageLoaded() {
        phase("2")
        // Cookies belong to the host, whatever the port, so this server's page gets them too.
        TestServer(mapOf("/echo" to "echo-cookies")).use { server ->
            val profile = personal()
            try {
                // The first page of the Profile waits for the clear that the start began.
                val tab = onMain { Tab(context, WebProfile.of(profile.id)) }
                try {
                    onMain { tab.load(server.url("/echo")) }
                    await("the page asked", 30_000) { !tab.isLoading && tab.title.startsWith("cookies:") }
                    assertEquals("cookies:", onMain { tab.title.trim() })
                } finally {
                    onMain { tab.destroy() }
                }
                assertEquals(emptyList<Any>(), runBlocking { repositories.history.visits(profile.id).first() })
                assertEquals(listOf(null), runBlocking { repositories.tabs.tabs(firstWindow(profile.id)).first() }.map { it.url })
            } finally {
                runBlocking { repositories.profiles.update(profile.copy(clearOnClose = false)) }
            }
        }
    }
}
