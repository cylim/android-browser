package app.jrny.browser.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * After any start but the first, uBlock Origin holds a page's requests until its lists are ready
 * (SPEC, "uBlock Origin, installed by default"). A test can't outlive its process, so this runs in
 * two parts, asked for with the argument `okapiRestart`, with `am force-stop app.jrny.browser`
 * between them, as docs/security-observations.md shows. [theBlockerIsReady] waits until uBlock
 * Origin blocks after the install; [theFirstLoadAfterTheStartIsBlocked] runs in the new process
 * and loads one page, once, with no retry. With `okapiBlockerOff` set to `1` the first part turns
 * uBlock Origin off, and the second expects the script to come: the check that the test sees a leak.
 */
@RunWith(AndroidJUnit4::class)
class ContentBlockerRestartTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val arguments = InstrumentationRegistry.getArguments()
    private val blockerOff = arguments.getString("okapiBlockerOff") == "1"

    private fun part(name: String) = assumeTrue(arguments.getString("okapiRestart") == name)

    private fun page(n: Int) = mapOf(
        "/ads$n" to """<title>ads</title><script src="/prebid-library.js?$n"></script><script src="/plain.js?$n"></script>""",
        "/prebid-library.js?$n" to "",
        "/plain.js?$n" to "",
    )

    @Test
    fun theBlockerIsReady() {
        part("1")
        TestServer((1..300).map(::page).fold(emptyMap()) { all, one -> all + one }).use { server ->
            val tab = onMain { Tab(context, WebProfile.of(ProfileId("test-blocker-restart"))) }
            try {
                var n = 0
                do {
                    check(++n <= 300) { "uBlock Origin never blocked" }
                    if (n > 1) Thread.sleep(200)
                    onMain { tab.load(server.url("/ads$n")) }
                    await("the script no list names") { !tab.isLoading && server.requests.any { it.first == "/plain.js?$n" } }
                } while (server.requests.any { it.first == "/prebid-library.js?$n" })
            } finally {
                onMain { tab.destroy() }
            }
        }
        if (blockerOff) {
            val blocker = onMain { Extensions.installed.single { Extensions.isContentBlocker(it.id) } }
            onMain { Extensions.setEnabled(blocker, false) }
            await("uBlock Origin off") { Extensions.installed.none { Extensions.isContentBlocker(it.id) && it.metaData.enabled } }
            // The engine writes its list of extensions a moment later: the stop must come after.
            Thread.sleep(5_000)
        }
    }

    @Test
    fun theFirstLoadAfterTheStartIsBlocked() {
        part("2")
        TestServer(page(1)).use { server ->
            // At once: the process has just started, and the engine with it.
            val tab = onMain { Tab(context, WebProfile.of(ProfileId("test-blocker-restart"))).also { it.load(server.url("/ads1")) } }
            try {
                await("the script no list names", timeoutMs = 30_000) { !tab.isLoading && server.requests.any { it.first == "/plain.js?1" } }
                assertEquals(
                    if (blockerOff) "uBlock Origin was off (${onMain { Extensions.installed.filter { Extensions.isContentBlocker(it.id) }.map { it.metaData.enabled } }}), and the script still didn't come" else "the first load after the start got the blocked script",
                    blockerOff,
                    server.requests.any { it.first == "/prebid-library.js?1" },
                )
            } finally {
                onMain { tab.destroy() }
            }
        }
    }
}
