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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A frame an extension puts into a page, as a password manager draws its menu or uBlock Origin
 * its element picker, loads (SPEC, "Extensions"). A page that frames an extension's address by
 * itself is refused, though the extension lets pages load it. With the debug build's own test
 * extension (`src/debug/assets/frame-test`).
 */
@RunWith(AndroidJUnit4::class)
class ExtensionFramesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var tab: Tab
    private lateinit var server: TestServer

    @Before
    fun install() {
        val done = CountDownLatch(1)
        onMain { Engine.runtime(context).webExtensionController.installBuiltIn(LOCATION).accept({ done.countDown() }, { done.countDown() }) }
        assertTrue("not installed", done.await(30, TimeUnit.SECONDS))
        await("listed", 30_000) { Extensions.installed.any { it.id == ID } }
        val base = onMain { Extensions.installed.first { it.id == ID }.metaData.baseUrl }
        val frame = "${base}frame.html"
        server = TestServer(
            mapOf(
                "/extension" to "<title>okapi-frame-test</title><body>$TELL_TITLE",
                "/hidden" to "<title>okapi-frame-hidden</title><body>$TELL_TITLE$SETTLE",
                "/page" to "<title>waiting</title><body>$TELL_TITLE<iframe src=\"$frame\"></iframe>$SETTLE",
                // Each frame passes its own frame's message on.
                "/nested" to "<title>waiting</title><body>$TELL_TITLE<iframe src=\"/inner\"></iframe>$SETTLE",
                "/inner" to "<script>onmessage = e => parent.postMessage(e.data, '*')</script><iframe src=\"$frame\"></iframe>",
                "/srcdoc" to "<title>waiting</title><body>$TELL_TITLE<iframe srcdoc=\"" +
                    "<script>onmessage = e => parent.postMessage(e.data, '*')</script><iframe src='$frame'></iframe>\"></iframe>$SETTLE",
                "/after" to "<title>after</title>",
            ),
            loopback = true,
        )
        tab = onMain { Tab(context, WebProfile.of(ProfileId("test-extension-frames-${System.nanoTime()}"))) }
    }

    @After
    fun uninstall() {
        onMain { tab.destroy() }
        server.close()
        val done = CountDownLatch(1)
        onMain {
            Engine.runtime(context).webExtensionController.list().accept({ all ->
                val found = all.orEmpty().firstOrNull { it.id == ID }
                if (found == null) done.countDown() else Engine.runtime(context).webExtensionController.uninstall(found).accept({ done.countDown() }, { done.countDown() })
            }, { done.countDown() })
        }
        done.await(30, TimeUnit.SECONDS)
    }

    @Test
    fun aFrameTheExtensionPutsIntoThePageLoads() {
        onMain { tab.load(server.url("/extension")) }
        await("the extension's frame loaded", 20_000) { tab.title == LOADED }
    }

    @Test
    fun aPageCantFrameAnExtensionsAddressByItself() {
        onMain { tab.load(server.url("/page")) }
        settles("/page")
    }

    /** Nor from a frame of its own, from its site or written in the page. */
    @Test
    fun aPagesFrameCantFrameAnExtensionsAddress() {
        for (path in listOf("/nested", "/srcdoc")) {
            onMain { tab.load(server.url(path)) }
            settles(path)
        }
    }

    /** The extension may put into a page only what it lets pages load. */
    @Test
    fun anExtensionCantFrameWhatItKeepsFromPages() {
        onMain { tab.load(server.url("/hidden")) }
        settles("/hidden")
    }

    /** The page's other frame has loaded and two seconds more have passed, with no message from the extension's frame. */
    private fun settles(path: String) {
        await("$path settled", 20_000) { tab.url == server.url(path) && (tab.title == "after" || tab.title == LOADED) }
        assertEquals(path, "after", onMain { tab.title })
    }

    private companion object {
        const val ID = "frame-test@okapi.jrny.app"
        const val LOCATION = "resource://android/assets/frame-test/"
        const val LOADED = "extension-frame-loaded"

        /** The page takes the frame's message as its title. */
        const val TELL_TITLE = "<script>onmessage = e => { document.title = e.data }</script>"

        /** Titles the page "after" two seconds after its own frame loaded, unless a message came first. */
        const val SETTLE = "<iframe src=\"/after\" onload=\"setTimeout(() => { if (document.title == 'waiting' || document.title.startsWith('okapi-')) document.title = 'after' }, 2000)\"></iframe>"
    }
}
