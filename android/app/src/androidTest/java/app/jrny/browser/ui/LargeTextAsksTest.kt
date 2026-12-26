package app.jrny.browser.ui

import app.jrny.browser.LeavesTabsAsFound
import android.Manifest
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestServer
import app.jrny.browser.tab.Tab
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A site's asks at twice the font size on a phone turned on its side, the shortest window a person
 * reads them in: no text is cut off, what doesn't fit scrolls, and every answer can be tapped.
 * The real window, at Android's own text size, as the person sets it.
 */
@RunWith(AndroidJUnit4::class)
class LargeTextAsksTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    // Read to its end, so the command is done before the next one starts.
    private fun shell(command: String) =
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }

    @Before
    fun largeTextOnItsSide() {
        // Android's own prompt is a system dialog a test can't answer, so the app already has the camera.
        instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, Manifest.permission.CAMERA)
        shell("settings put system font_scale 2.0")
        compose.activityRule.scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        await("large text on its side", timeoutMs = 15_000) {
            var ready = false
            compose.activityRule.scenario.onActivity {
                val config = it.resources.configuration
                ready = config.fontScale == 2f && config.orientation == Configuration.ORIENTATION_LANDSCAPE
            }
            ready
        }
    }

    @After
    fun back() {
        shell("settings put system font_scale 1.0")
        compose.activityRule.scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        // Android applies it a moment later. The next test's window must not open at 2.0.
        await("Android's font size is back") {
            var back = false
            compose.activityRule.scenario.onActivity { back = it.resources.configuration.fontScale == 1f }
            back
        }
    }

    private fun tab(): Tab {
        var tab: Tab? = null
        compose.waitUntil(10_000) {
            compose.activityRule.scenario.onActivity { activity ->
                val browser = activity.browser!!
                tab = browser.active.value?.selected?.let(browser::tabFor)
            }
            tab != null
        }
        return tab!!
    }

    private fun load(tab: Tab, url: String, title: String) {
        compose.runOnUiThread { tab.load(url) }
        await("$title loaded") { !tab.isLoading && tab.title == title }
    }

    /** Taps the middle of the page, as a person would: the frame asks only on a tap. */
    private fun tapPage() = compose.onNodeWithTag("page").performTouchInput { click() }

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    /** No text of the dialog [tag] is cut off, and each of its [buttons] shows, before and after its text scrolls. */
    private fun assertWhole(tag: String, buttons: List<String>) {
        compose.waitForIdle()
        val texts = compose.onAllNodes(hasAnyAncestor(hasTestTag(tag)) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult))
            .fetchSemanticsNodes()
        assertTrue("no text in $tag", texts.isNotEmpty())
        texts.forEach { node ->
            val layouts = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val layout = layouts.single()
            assertFalse("cut off: ${layout.layoutInput.text}", layout.didOverflowHeight)
        }
        // The ask's own words scroll: each can be brought into view, and then shows.
        val words = compose.onAllNodes(hasAnyAncestor(hasScrollAction() and hasAnyAncestor(hasTestTag(tag))) and hasText("", substring = true))
            .fetchSemanticsNodes()
        assertTrue("nothing scrolls in $tag", words.size >= 2)
        words.forEach { node ->
            compose.onNode(SemanticsMatcher("node ${node.id}") { it.id == node.id }).performScrollTo().assertIsDisplayed()
        }
        buttons.forEach { compose.onNodeWithTag(it).assertIsDisplayed() }
        compose.onNode(hasScrollAction() and hasAnyAncestor(hasTestTag(tag))).performTouchInput { swipeUp() }
        buttons.forEach { compose.onNodeWithTag(it).assertIsDisplayed() }
    }

    @Test
    fun thePermissionAskScrollsAndKeepsItsAnswers() = TestServer(
        mapOf(
            "/page" to "<title>asking</title><script>navigator.mediaDevices.getUserMedia({video:true})" +
                ".then(function(s){s.getTracks().forEach(function(t){t.stop()});document.title='granted'}," +
                "function(e){document.title='denied '+e.name})</script>",
        ),
        loopback = true,
    ).use { server ->
        val tab = tab()
        compose.runOnUiThread { tab.load(server.url("/page")) }
        compose.waitUntil(15_000) { exists("permission-dialog") }
        assertWhole("permission-dialog", listOf("permission-allow-once", "permission-always", "permission-block"))
        compose.onNodeWithTag("permission-block").performClick()
        await("refused") { tab.title == "denied NotAllowedError" }
    }

    @Test
    fun theStorageAccessAskScrollsAndKeepsItsAnswers() = TestServer(
        mapOf(
            "/page" to "<title>page</title><script>onmessage=function(e){document.title=e.data}</script>" +
                "<iframe id=f style='position:fixed;inset:0;width:100%;height:100%;border:0'></iframe>" +
                "<script>f.src=location.href.replace('127.0.0.1','localhost').replace('/page','/frame')</script>",
            "/frame" to "<body style='margin:0;height:100vh' onclick=\"document.requestStorageAccess()" +
                ".then(function(){parent.postMessage('granted','*')},function(){parent.postMessage('denied','*')})\">tap</body>",
            "/first" to "<title>first</title><body style='height:100vh'>first</body>",
        ),
        loopback = true,
    ).use { server ->
        val tab = tab()
        // The engine asks only for a site the person has used as a page of its own.
        load(tab, server.url("/first").replace("127.0.0.1", "localhost"), "first")
        tapPage()
        Thread.sleep(500)
        load(tab, server.url("/page"), "page")
        Thread.sleep(1_000)
        tapPage()
        compose.waitUntil(15_000) { exists("storage-access-dialog") }
        assertWhole("storage-access-dialog", listOf("storage-access-allow", "storage-access-block"))
        compose.onNodeWithTag("storage-access-block").performClick()
        await("refused") { tab.title == "denied" }
    }
}
