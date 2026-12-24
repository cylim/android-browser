package app.jrny.browser.tab

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Two Profiles share no connection and no HTTP sign-in, even to the same site at the same time
 * (SPEC, "Profiles"). The engine keys both by the Tab's session context, which Tab sets from
 * its Profile.
 */
@RunWith(AndroidJUnit4::class)
class ProfileNetworkTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tabs = mutableListOf<Tab>()

    @After
    fun cleanUp() = onMain { tabs.forEach(Tab::destroy) }

    private fun tab(name: String): Tab = onMain {
        Tab(context, WebProfile.of(ProfileId("test-network-$name-${System.nanoTime()}"))).also { tabs += it }
    }

    private fun load(tab: Tab, url: String, title: String) {
        onMain { tab.load(url) }
        await("$title loaded") { !tab.isLoading && tab.title == title }
    }

    @Test
    fun aProfileNeverReusesAnotherProfilesConnection() {
        val pages = (1..3).flatMap { listOf("/a$it" to "<title>a$it</title>", "/b$it" to "<title>b$it</title>") }.toMap()
        // The server keeps each connection open, so the engine would reuse one if it could.
        TestServer(pages, keepAlive = true).use { server ->
            val a = tab("a")
            val b = tab("b")
            // Back and forth within moments, while the other Profile's connections are still open.
            for (i in 1..3) {
                load(a, server.url("/a$i"), "a$i")
                load(b, server.url("/b$i"), "b$i")
            }
            val portsOf = { prefix: String -> server.ports.filter { it.first.startsWith(prefix) }.map { it.second }.toSet() }
            val shared = portsOf("/a") intersect portsOf("/b")
            assertTrue("Both Profiles came on the connections from ports $shared: ${server.ports}", shared.isEmpty())
        }
    }

    @Test
    fun anHttpSignInInOneProfileIsntSentFromAnother() {
        val secret = "auth:ana:s3cret:<title>secret page</title>"
        TestServer(mapOf("/basic" to secret, "/basic?again" to "auth:ana:s3cret:<title>again</title>")).use { server ->
            val a = tab("a")
            onMain { a.load(server.url("/basic")) }
            await("A asked to sign in") { a.httpAuth != null }
            onMain { a.httpAuth!!.signIn("ana", "s3cret") }
            await("A signed in") { a.title == "secret page" }
            // The engine now sends A's sign-in by itself, so the second load asks nothing.
            load(a, server.url("/basic?again"), "again")
            assertTrue(server.authorizations.last { it.first == "/basic?again" }.second.isNotEmpty())

            val before = server.authorizations.size
            val b = tab("b")
            onMain { b.load(server.url("/basic")) }
            // B gets its own question, and its requests carried no sign-in.
            await("B asked to sign in") { b.httpAuth != null }
            // Only B asks for /basic now. A's icon request may still come, with A's sign-in.
            val fromB = server.authorizations.drop(before).filter { it.first == "/basic" }
            assertTrue("B asked for the page", fromB.isNotEmpty())
            assertEquals(emptyList<String>(), fromB.map { it.second }.filter { it.isNotEmpty() })
            onMain { b.httpAuth!!.cancel() }
            await("B refused") { b.title == "unauthorized" }
        }
    }
}
