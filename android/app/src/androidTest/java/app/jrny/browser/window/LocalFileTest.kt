package app.jrny.browser.window

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import app.jrny.browser.JrnyApplication
import app.jrny.browser.LeavesTabsAsFound
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.profile.Profile
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A PDF or an HTML file that another app, [TestFileApp], opens in Okapi (SPEC, "Files from other
 * apps"): it shows apart from every Profile, loads nothing from the web, runs no script and keeps
 * nothing, and a link the person taps opens as a Private Tab.
 */
@RunWith(AndroidJUnit4::class)
class LocalFileTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    // A tapped link opens a Private Tab in the browser window, which keeps no Tab; no window of this class is left when the rule runs.
    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { error("a file window test has no browser window of its own") }

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = context.applicationContext as JrnyApplication
    private lateinit var personal: Profile

    @Before
    fun setUp() {
        personal = runBlocking { app.repositories.profiles.activeProfile.filterNotNull().first() }
    }

    @After
    fun tearDown() {
        onMain {
            app.privateTabs.closeAll(personal.id)
            // The file window is behind the browser window once a tapped link opened there.
            listOf(Stage.RESUMED, Stage.PAUSED, Stage.STARTED, Stage.STOPPED).forEach { stage ->
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage)
                    .filter { it is LocalFileActivity || it is MainActivity }.forEach(Activity::finish)
            }
        }
        // The next test's window must not be taken for this one's.
        await("this test's file window is gone") {
            listOf(Stage.RESUMED, Stage.PAUSED, Stage.STARTED, Stage.STOPPED, Stage.CREATED).none { stage ->
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage).any { it is LocalFileActivity }
            }
        }
    }

    private fun fileWindow(): LocalFileActivity? =
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<LocalFileActivity>().firstOrNull()

    private fun open(name: String, type: String, bytes: ByteArray): PageWindowState {
        val before = onMain { fileWindow() }
        TestFileApp.open(context, TestFileApp.fileOf(name, type, bytes))
        await("the file's window shows a page", 20_000) { fileWindow()?.takeIf { it !== before }?.pages?.tab?.url != null }
        return onMain { fileWindow()!!.pages!! }
    }

    @Test
    fun anHtmlFileShowsApartFromTheProfileLoadingAndRunningNothing() {
        TestServer(mapOf("/profile" to "set-cookie:profile=1")).use { server ->
            val tabsBefore = runBlocking { app.repositories.tabs.tabsOfProfile(personal.id).first() }.size
            val html = """
                <!doctype html><html><head><title>Local page</title>
                <link rel="stylesheet" href="${server.url("/style")}">
                <link rel="preconnect" href="${server.url("/")}"><link rel="dns-prefetch" href="${server.url("/")}">
                <link rel="prefetch" href="${server.url("/prefetch")}"><link rel="preload" as="image" href="${server.url("/preload")}">
                <script src="${server.url("/script")}"></script>
                <script>document.title = 'ran'</script>
                </head><body onload="document.title = 'ran'">
                <img src="${server.url("/pixel")}"><iframe src="${server.url("/frame")}"></iframe>
                <form action="${server.url("/form")}"><input name="q"></form>
                <meta http-equiv="refresh" content="0; url=${server.url("/refresh")}">
                <p>Hello</p></body></html>
            """.trimIndent()
            val window = open("saved.html", "text/html", html.toByteArray())
            await("the file's title shows") { window.tab.title == "Local page" }
            compose.onNodeWithTag("window-title").assertIsDisplayed()
            compose.onNodeWithTag("file-note").assertIsDisplayed()
            TestPages.settle(compose, 3_000)
            assertEquals("Local page", onMain { window.tab.title })
            // Not one request reached the web: no style, script, image, frame or refresh.
            assertEquals(emptyList<Pair<String, String>>(), server.requests.toList())
            // Nor a connection without a request, as a preconnect opens.
            assertEquals(0, server.connections.get())
            assertTrue(window.private && window.store.isPrivate)
            assertTrue(onMain { fileWindow()!!.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0 })
            onMain { fileWindow()!!.finish() }
            await("the window closed") { fileWindow() == null }
            // Nothing of it is kept: no visit, no Tab.
            val visits = runBlocking { app.repositories.history.visits(personal.id).first() }
            assertFalse(visits.any { it.url.startsWith("data:") || it.url.startsWith("content:") || it.title == "Local page" })
            assertEquals(tabsBefore, runBlocking { app.repositories.tabs.tabsOfProfile(personal.id).first() }.size)
        }
    }

    @Test
    fun aWebLinkTappedInTheFileOpensAsAPrivateTab() {
        TestServer(mapOf("/next" to "<title>Next</title>")).use { server ->
            val html = "<title>Links</title><a href=\"${server.url("/next")}\" style=\"position:fixed;inset:0;display:block\">Next</a>"
            val window = open("links.html", "text/html", html.toByteArray())
            // Through the rule: its clock drives the window's frames, and the page's view is placed only once it ticks.
            compose.waitUntil(15_000) { onMain { window.tab.title == "Links" && pageView() != null } }
            fun openedNow() = app.privateTabs.current(personal.id)?.tabs?.any { it.url == server.url("/next") } == true
            fun opened() = onMain { openedNow() }
            // A data: page has no content script to tell when touches reach it, and the engine may
            // drop a tap in the first moments after a load (TestPages.tapPage), so it taps again.
            repeat(5) {
                if (!opened()) {
                    Thread.sleep(500)
                    tapPage()
                    runCatching { await("a Private Tab of the Profile opens the link", 4_000) { openedNow() } }
                }
            }
            assertTrue("no Private Tab opened the link", opened())
            // The file's window itself never left the file.
            assertTrue(onMain { window.tab.url }!!.startsWith("data:text/html"))
        }
    }

    @Test
    fun aPdfOpensInTheEnginesViewer() {
        val window = open("letter.pdf", "application/pdf", pdf("Hello PDF"))
        assertTrue(onMain { window.tab.url }!!.startsWith("content://${TestFileApp.AUTHORITY}/letter.pdf"))
        // pdf.js names its page by the document's title and the file's name once it has read the file.
        await("the engine's viewer read the PDF", 20_000) { window.tab.title == "Hello PDF - letter.pdf" }
        assertNull(onMain { window.tab.download })
        assertTrue(window.private)
    }

    @Test
    fun aFileOfOkapisOwnIsNeverShown() {
        // Another app can name a file Okapi keeps, through Okapi's own provider; it opens nothing.
        val own = Uri.parse("content://${context.packageName}.files/cache/anything.html")
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(own, "text/html").setClass(context, LocalFileActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        TestPages.settle(compose, 2_000)
        assertNull(onMain { fileWindow()?.pages })
    }

    /**
     * The file window's page view, found by its tag. Walked by hand: `findViewWithTag` skips a
     * view group that is a root namespace, and Compose's view holders sometimes are.
     */
    private fun pageView(): android.view.View? {
        fun find(v: android.view.View): android.view.View? =
            if (v.tag == "page-view") v else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        return fileWindow()?.window?.decorView?.let(::find)?.takeIf { it.width > 0 }
    }

    /** Taps the middle of the file's page, as a person would. */
    private fun tapPage() = onMain {
        val view = pageView()!!
        val down = android.os.SystemClock.uptimeMillis()
        for ((action, time) in listOf(android.view.MotionEvent.ACTION_DOWN to down, android.view.MotionEvent.ACTION_UP to down + 50)) {
            val event = android.view.MotionEvent.obtain(down, time, action, view.width / 2f, view.height / 2f, 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            view.dispatchTouchEvent(event)
            event.recycle()
        }
    }

    /** A one-page PDF whose title is [title], with a correct table of its objects. */
    private fun pdf(title: String): ByteArray {
        val objects = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] /Contents 4 0 R /Resources << >> >>",
            "<< /Length 0 >>\nstream\n\nendstream",
            "<< /Title ($title) >>",
        )
        val out = StringBuilder("%PDF-1.4\n")
        val offsets = objects.mapIndexed { i, body ->
            val at = out.length
            out.append("${i + 1} 0 obj\n$body\nendobj\n")
            at
        }
        val xref = out.length
        out.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { out.append(String.format("%010d 00000 n \n", it)) }
        out.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R /Info 5 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return out.toString().toByteArray(Charsets.ISO_8859_1)
    }
}
