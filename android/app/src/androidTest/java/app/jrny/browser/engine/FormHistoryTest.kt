package app.jrny.browser.engine

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.runInPage
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.BrowserWindow
import app.jrny.browser.ui.TabsUi
import app.jrny.browser.ui.TestProfiles
import app.jrny.browser.ui.TestTabs
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoView
import java.io.File

/**
 * What a person types into a page's form stays out of the engine's form history, which would keep
 * every Profile's entries in one file for 180 days (SPEC, "Data protection").
 */
@RunWith(AndroidJUnit4::class)
class FormHistoryTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var tab: Tab? = null
    private val engineFiles get() = File(compose.activity.filesDir, "mozilla")

    @After
    fun destroyTab() {
        tab?.let { compose.runOnUiThread { it.destroy() } }
    }

    private fun formHistoryHolds(value: String): Boolean = engineFiles.walkTopDown()
        .filter { it.isFile && it.name.startsWith("formhistory.sqlite") }
        .any { String(it.readBytes(), Charsets.ISO_8859_1).contains(value) }

    private fun geckoView(view: android.view.View): GeckoView? = when (view) {
        is GeckoView -> view
        is android.view.ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { geckoView(view.getChildAt(it)) }
        else -> null
    }

    @Test
    fun aValueTypedIntoAFormIsNotKept() {
        // The engine keeps only what a person typed, not what a script set, so this types it.
        val value = "okapiform${System.nanoTime()}"
        val form = "<title>form</title><form id='form' action='/done'><input id='q' name='q' autocomplete='on'></form>"
        TestServer(mapOf("/form" to form, "/done?q=$value" to "<title>sent</title>")).use { server ->
            val page = compose.runOnUiThread { Tab(compose.activity, WebProfile.of(ProfileId("test-form-history"))).also { tab = it } }
            compose.setContent {
                val saved = TestTabs.tab(1, "form", server.url("/form"), selected = true)
                JrnyTheme { BrowserWindow(page, TabsUi(all = listOf(saved), selected = saved, select = {}, close = {}, open = {}), TestProfiles.ui()) }
            }
            compose.runOnUiThread { page.load(server.url("/form")) }
            await("form loaded") { !page.isLoading && page.title == "form" }
            compose.runOnUiThread { geckoView(compose.activity.window.decorView)!!.requestFocus() }
            runInPage(page, "document.getElementById('q').focus()")
            compose.waitForIdle()
            // The engine drops keys sent while it opens its input connection to the field, so a
            // try that loses some is emptied and typed again.
            val field = "document.getElementById('q').value"
            var typed = false
            for (attempt in 1..4) {
                runInPage(page, "$field = ''")
                InstrumentationRegistry.getInstrumentation().sendStringSync(value)
                val deadline = System.currentTimeMillis() + 5_000
                while (!typed && System.currentTimeMillis() < deadline) {
                    typed = runInPage(page, field) == "\"$value\""
                    if (!typed) Thread.sleep(200)
                }
                if (typed) break
            }
            check(typed) { "The keys didn't reach the field" }
            runInPage(page, "document.getElementById('form').requestSubmit()")
            await("sent") { !page.isLoading && page.title == "sent" }
        }
        // FormHistory writes a few moments after the form is sent.
        Thread.sleep(5_000)
        assertFalse("the typed value is in the engine's form history", formHistoryHolds(value))
    }

    @Test
    fun formHistoryKeptBeforeIsDeletedAtStart() {
        val folder = File(engineFiles, "test-form-history.default").apply { mkdirs() }
        val files = listOf("formhistory.sqlite", "formhistory.sqlite-wal", "formhistory.sqlite.corrupt").map { File(folder, it).apply { writeText("x") } }
        val other = File(folder, "cookies-test.sqlite").apply { writeText("x") }
        Engine.deleteFormHistory(compose.activity)
        assertEquals(emptyList<File>(), files.filter(File::exists))
        assertTrue("another file of the engine's was deleted", other.exists())
        folder.deleteRecursively()
    }
}
