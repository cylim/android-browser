package app.jrny.browser.ui

import android.provider.DocumentsContract
import android.view.KeyEvent
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestFolders
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * What a page's folder field gets when the folder can't go (SPEC, "File upload"). The folder comes
 * as Android's folder picker hands it over, a tree address, from a debug build's provider
 * ([TestFolders]). A folder on the device's own storage needs the picker's grant, which a test
 * can't give, so the question and the upload were walked by hand.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 30)
class FolderUploadTest {
    @get:Rule
    val compose = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val folders = File(context.cacheDir, TestFolders.FOLDER)
    private lateinit var tab: Tab
    private lateinit var server: TestServer

    @Before
    fun start() {
        folders.deleteRecursively()
        server = TestServer(
            mapOf(
                "/page" to "<title>upload</title><input id=f type=file webkitdirectory style='position:fixed;inset:0;width:100%;height:100%'>" +
                    "<script>f.onchange = async () => { const got = []; for (const file of f.files) got.push(file.webkitRelativePath + '=' + await file.text());" +
                    " document.title = 'got ' + got.sort().join(' ') }; f.oncancel = () => { document.title = 'none' }</script>",
            ),
        )
        compose.runOnUiThread { tab = Tab(context, WebProfile.of(ProfileId("test-folder-upload"))) }
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(411.dp, 891.dp))) {
                JrnyTheme {
                    val shown = SavedTab(TabId(1), TestProfiles.personal.id, tab.url, "", 0, selected = true)
                    BrowserWindow(tab, TestTabs.ui(all = listOf(shown)), TestProfiles.ui())
                }
            }
        }
    }

    @After
    fun stop() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
        if (::server.isInitialized) server.close()
        folders.deleteRecursively()
    }

    /** A folder of [files], by their paths in it, under the provider's folders. */
    private fun folder(name: String, files: Map<String, String>): android.net.Uri {
        files.forEach { (path, text) -> File(File(folders, name), path).apply { parentFile!!.mkdirs() }.writeText(text) }
        return DocumentsContract.buildTreeDocumentUri("${context.packageName}.testfolders", name)
    }

    /**
     * Opens the page's folder field with a tap, answers it with [tree] while Android's folder picker
     * is open, then closes the picker. The picker's own "nothing chosen" comes back when it closes,
     * and the field must already be answered then, or that answer would win and the page get none.
     */
    private fun pickFolder(tree: android.net.Uri) {
        compose.runOnUiThread { tab.load(server.url("/page")) }
        compose.waitUntil(15_000) { tab.title == "upload" && !tab.isLoading }
        compose.waitForIdle()
        app.jrny.browser.TestPages.tapPage(tab)
        compose.waitUntil(15_000) { tab.fileChooser?.folder == true }
        // Android's folder picker opened over the test's window: the test closes it and answers in its place.
        // Android may report no active window for a moment. That isn't the picker, and a Back sent
        // then would go to the test's own window, so only another app's window counts as the picker.
        val shown = { instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString() }
        val picker = { shown().let { it != null && it != context.packageName } }
        val until = System.currentTimeMillis() + 5_000
        while (!picker() && System.currentTimeMillis() < until) Thread.sleep(200)
        compose.runOnUiThread { tab.answerFileChooser(listOf(tree)) }
        // The picker opens in the folder picked last, and Back goes up one folder at a time first.
        repeat(10) {
            if (picker()) {
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                Thread.sleep(1_000)
            }
        }
        val back = System.currentTimeMillis() + 5_000
        while (shown() != context.packageName && System.currentTimeMillis() < back) Thread.sleep(200)
        assertTrue("the folder picker stays open over ${shown()}", shown() == context.packageName)
    }

    @Test
    fun aFolderFromAnotherAppIsntHandedOverAndNothingAsks() {
        // GeckoView 162 resolves only the device's own storage: this provider's folder would reach the page as none.
        val tree = folder("trip", mapOf("a.txt" to "one", "photos/b.txt" to "two"))
        pickFolder(tree)
        compose.waitUntil(15_000) { tab.fileChooser == null }
        Thread.sleep(3_000)
        assertTrue("the page got ${tab.title}", !tab.title.startsWith("got"))
        assertTrue("it asked to upload it", tab.prompt == null)
    }

    /**
     * A folder that fits asks first, saying how many files go, and the page gets nothing before
     * "Upload": "Cancel" leaves it with none. Here this test provider counts as the device's storage.
     */
    @Test
    fun aFolderThatFitsAsksWithItsFileCountAndThePageGetsNothingBeforeUpload() {
        val tree = folder("trip", mapOf("a.txt" to "one", "photos/b.txt" to "two"))
        val before = app.jrny.browser.tab.FolderUpload.storages
        app.jrny.browser.tab.FolderUpload.storages = before + tree.authority!!
        try {
            pickFolder(tree)
            compose.waitUntil(15_000) { tab.prompt is app.jrny.browser.tab.PagePrompt.FolderUpload }
            compose.onNodeWithTag("page-folder-upload").assertExists()
            compose.onNodeWithText("That is 2 files.", substring = true).assertExists()
            Thread.sleep(1_000)
            assertTrue("the page got ${tab.title}", !tab.title.startsWith("got"))
            compose.onNodeWithText("Cancel").performClick()
            compose.waitUntil(15_000) { tab.prompt == null }
            Thread.sleep(2_000)
            assertTrue("the page got ${tab.title}", !tab.title.startsWith("got"))
        } finally {
            app.jrny.browser.tab.FolderUpload.storages = before
        }
    }

    @Test
    fun aFolderOfMoreThanAThousandFilesIsntHandedOver() {
        val tree = folder("big", (1..1_001).associate { "f$it.txt" to "x" })
        pickFolder(tree)
        compose.waitUntil(15_000) { tab.fileChooser == null }
        Thread.sleep(3_000)
        assertTrue("the page got ${tab.title}", !tab.title.startsWith("got"))
        assertTrue("it asked to upload it", tab.prompt == null)
    }
}
