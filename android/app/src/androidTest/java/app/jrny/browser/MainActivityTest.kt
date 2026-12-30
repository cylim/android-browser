package app.jrny.browser

import android.os.Build
import android.view.WindowManager
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.printToString
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.titled
import app.jrny.browser.library.allFolders
import app.jrny.browser.profile.Lock
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.tab.PrivateTabs
import app.jrny.browser.tab.Tab
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The real activity: what survives recreation, and what reaches disk when the app goes to the background. */
@RunWith(AndroidJUnit4::class)
class MainActivityTest {

    @get:Rule
    val compose = patientActivityRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    /** The Active Profile's selected Tab, once the database has said which it is. */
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

    @Test
    fun theAddressComesBackAfterRecreationWithoutOpeningTheKeyboard() {
        val one = titled("one")
        val before = tab()
        compose.runOnUiThread { before.load(one) }
        await("loaded") { !before.isLoading && before.url == one && before.title == "one navigate" }

        compose.activityRule.scenario.recreate()

        val after = tab()
        assertTrue("a new Tab after recreation", after !== before)
        // The engine gives the restored Tab its address once it has read the saved state.
        await("the address back") { after.url == one }
        await("reloaded") { !after.isLoading && after.title == "one navigate" }
        // A restored Tab has an address, so the field doesn't grab focus and open the keyboard.
        compose.onNodeWithTag("address").assertIsNotFocused()
    }

    @Test
    fun aNewProfilesDraftOutlivesARebuiltWindow() {
        tab()
        compose.onNodeWithTag("profile-avatar", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("new-profile").performClick()
        compose.onNodeWithTag("profile-name-field").performTextInput("Trip")
        // The colors sit below the icons and emoji, under the keyboard: a person closes it and scrolls.
        closeKeyboard()
        compose.onNodeWithTag("color-Purple").performScrollTo().performClick()
        compose.onNodeWithTag("color-Purple").assertIsSelected()

        compose.activityRule.scenario.recreate()

        tab()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("profile-editor").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("profile-name-field").assert(hasText("Trip"))
        compose.onNodeWithTag("color-Purple").assertIsSelected()
    }

    @Test
    fun leavingTheAppCoversALockedProfile() {
        tab()
        var browser: BrowserState? = null
        compose.activityRule.scenario.onActivity { browser = it.browser }
        val profile = browser!!.activeProfile.value!!
        compose.runOnUiThread { browser!!.update(profile.copy(locked = true)) }
        try {
            await("lock saved") { browser!!.activeProfile.value?.locked == true }
            compose.onNodeWithTag("locked-screen").assertDoesNotExist()

            // The person leaves the app and comes back: onStop closed the lock (SPEC, "Locks").
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            compose.onNodeWithTag("locked-screen").assertExists()
        } finally {
            compose.runOnUiThread {
                browser!!.unlock(setOf(Lock.Profile(profile.id)))
                browser!!.update(profile.copy(locked = false))
            }
            await("lock off") { browser!!.activeProfile.value?.locked == false }
        }
    }

    @Test
    fun androidsMemoryWarningLeavesOnlyTheTabOnScreenLive() {
        tab()
        var browser: BrowserState? = null
        compose.activityRule.scenario.onActivity { browser = it.browser }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // The app's limit comes from this device's memory.
        assertEquals(LiveTabLimit.forDevice(context), TestPages.onMain { browser!!.liveTabLimit })
        val profile = TestPages.onMain { browser!!.activeProfile.value!! }
        val first = TestPages.onMain { browser!!.active.value!!.selected.id }
        compose.runOnUiThread { browser!!.openTab(profile) }
        await("the new Tab shown") { browser!!.active.value?.selected?.id != first }
        compose.waitForIdle()
        await("two Tabs live") { browser!!.liveTabCount == 2 }
        val second = TestPages.onMain { browser!!.active.value!!.selected.id }
        try {
            // As Android sends it, through the system. Android refuses a background level for the app in front.
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            val said = android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("am send-trim-memory ${context.packageName} RUNNING_CRITICAL")).readBytes().decodeToString()
            await("only the Tab on screen live, after: $said") { browser!!.liveTabCount == 1 }
            assertTrue(TestPages.onMain { browser!!.isLive(second) })
            assertFalse(TestPages.onMain { browser!!.isLive(first) })
        } finally {
            compose.runOnUiThread { browser!!.closeTab(second) }
        }
    }

    /** Whether the recent apps may show a preview of the window. */
    private fun preview(): Boolean {
        var preview = false
        // Android 12 has no way to leave out only the preview: the window is secure instead.
        compose.activityRule.scenario.onActivity {
            preview = if (Build.VERSION.SDK_INT >= 33) it.recentsPreview else it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE == 0
        }
        return preview
    }

    @Test
    fun aLockedProfileStaysOutOfTheRecentAppsPreviewsAfterItsPrivateTabs() {
        tab()
        var browser: BrowserState? = null
        compose.activityRule.scenario.onActivity { browser = it.browser }
        val profile = browser!!.activeProfile.value!!
        compose.runOnUiThread { browser!!.update(profile.copy(locked = true)) }
        try {
            await("lock saved") { browser!!.activeProfile.value?.locked == true }
            compose.runOnUiThread { browser!!.openPrivateTab(profile) }
            await("Private Tab shown") { browser!!.active.value?.selected?.isPrivate == true }
            compose.waitForIdle()
            assertFalse(preview())
            // The Private Tab's protection ends, the lock's goes on.
            compose.runOnUiThread { browser!!.leavePrivateTabs(profile) }
            await("Private Tabs left") { browser!!.active.value?.selected?.isPrivate == false }
            compose.waitForIdle()
            assertFalse(preview())
        } finally {
            compose.runOnUiThread {
                browser!!.closeAllPrivateTabs()
                browser!!.unlock(setOf(Lock.Profile(profile.id)))
                browser!!.update(profile.copy(locked = false))
            }
            await("lock off") { browser!!.activeProfile.value?.locked == false }
        }
        compose.waitForIdle()
        compose.waitUntil("the preview is back", 15_000) { preview() }
    }

    @Test
    fun aLockedProfileIsKeptOutOfTheRecentAppsPreviews() {
        tab()
        var browser: BrowserState? = null
        compose.activityRule.scenario.onActivity { browser = it.browser }
        val profile = browser!!.activeProfile.value!!
        assertTrue(preview())
        compose.runOnUiThread { browser!!.update(profile.copy(locked = true)) }
        try {
            await("lock saved") { browser!!.activeProfile.value?.locked == true }
            // Already while it shows: Android takes the preview as the person leaves.
            compose.waitForIdle()
            compose.waitUntil("no preview", 15_000) { !preview() }
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            compose.onNodeWithTag("locked-screen").assertExists()
            assertFalse(preview())

            // Another Profile, without a lock, has its preview again, once the window has read its Tabs.
            compose.runOnUiThread { browser!!.create("Work", app.jrny.browser.profile.ProfileLook()) }
            await("Work active") { browser!!.activeProfile.value?.name == "Work" }
            compose.waitForIdle()
            compose.waitUntil("the preview is back", 15_000) { preview() }
        } finally {
            compose.runOnUiThread {
                browser!!.unlock(setOf(Lock.Profile(profile.id)))
                browser!!.update(profile.copy(locked = false))
            }
            await("lock off") { browser!!.profiles.value.none { it.locked } }
            // The app's own database outlives the test: Work goes again.
            compose.runOnUiThread { browser!!.profiles.value.filter { it.name == "Work" }.forEach { browser!!.delete(it) } }
            await("Work deleted") { browser!!.profiles.value.none { it.name == "Work" } }
        }
    }

    @Test
    fun aRetryWhoseKeyThisRunDidNotMakeOpensDownloads() {
        tab()
        compose.onNodeWithTag("close-panel").assertDoesNotExist()
        // As after Android ended the app: the notification's key is from another run.
        val retry = android.content.Intent(app.jrny.browser.download.DownloadNotifications.ACTION_RETRY)
            .putExtra(app.jrny.browser.download.DownloadNotifications.EXTRA_RETRY, "a key from another run")
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        context.startActivity(retry.setClass(context, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        // The intent pauses the window for a moment, and it then has no nodes at all.
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("close-panel").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }
        assertTrue(compose.onAllNodesWithText("Downloads").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun aWindowOpenedAgainFromPictureInPictureCoversALockedProfile() {
        tab()
        var browser: BrowserState? = null
        compose.activityRule.scenario.onActivity { browser = it.browser }
        val profile = browser!!.activeProfile.value!!
        compose.runOnUiThread { browser!!.update(profile.copy(locked = true)) }
        // The window hears that it floats a moment after Android says so.
        val heard = java.util.concurrent.atomic.AtomicBoolean(false)
        compose.activityRule.scenario.onActivity { it.addOnPictureInPictureModeChangedListener { info -> if (info.isInPictureInPictureMode) heard.set(true) } }
        fun floating(): Boolean {
            var floating = false
            compose.activityRule.scenario.onActivity { floating = it.isInPictureInPictureMode }
            return floating && heard.get()
        }
        try {
            await("lock saved") { browser!!.activeProfile.value?.locked == true }
            // The person leaves while a video plays: the window floats, paused but never stopped.
            compose.activityRule.scenario.onActivity { it.enterPictureInPictureMode(android.app.PictureInPictureParams.Builder().build()) }
            await("floating") { floating() }
            // The floating window still shows the page: nothing covers it.
            fun covered() = TestPages.onMain { browser!!.covering(browser!!.active.value!!) }
            assertEquals(emptySet<Lock>(), covered())
            // The person opens it again. A test can't tap Android's floating window, so it gives the
            // activity the call Android makes then.
            compose.activityRule.scenario.onActivity { it.onPictureInPictureModeChanged(false, it.resources.configuration) }
            assertEquals(setOf(Lock.Profile(profile.id)), covered())
        } finally {
            compose.runOnUiThread {
                browser!!.unlock(setOf(Lock.Profile(profile.id)))
                browser!!.update(profile.copy(locked = false))
            }
            await("lock off") { browser!!.activeProfile.value?.locked == false }
        }
    }

    /**
     * The "Undo" for an unpinned bookmark outlives a rebuilt window, and brings back its name and
     * Folder. The removed bookmark is kept on disk only while the offer lasts.
     */
    @Test
    fun theUndoForAnUnpinOutlivesARebuiltWindow() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repositories = (context.applicationContext as JrnyApplication).repositories
        fun browser(): BrowserState? {
            var found: BrowserState? = null
            compose.activityRule.scenario.onActivity { found = it.browser }
            return found
        }
        compose.waitUntil(15_000) { browser()?.active?.value != null }
        val profile = TestPages.onMain { browser()!!.active.value!!.profile.id }
        val url = "https://unpin-undo.example.com/"
        var folder = 0L
        val bookmark = kotlinx.coroutines.runBlocking {
            repositories.bookmarks.add(profile, url, "Named by me")
            folder = repositories.bookmarks.addFolder(profile, "Trip")!!
            val added = repositories.bookmarks.bookmarks(profile).first { all -> all.any { it.url == url } }.first { it.url == url }
            repositories.bookmarks.move(added, app.jrny.browser.library.Folder(folder, "Trip"))
            added.copy(folderId = folder)
        }
        fun kept(): Int = context.getDatabasePath("jrny.db").let { file ->
            android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery("SELECT COUNT(*) FROM removed_bookmarks", null).use { it.moveToFirst(); it.getInt(0) }
            }
        }
        try {
            compose.activityRule.scenario.onActivity { it.browser!!.deleteBookmark(bookmark, asPin = true) }
            compose.waitUntil(10_000) { browser()?.justUnpinned?.row?.id == bookmark.id }
            assertEquals("kept while the Undo is on offer", 1, kept())

            compose.activityRule.scenario.recreate()

            compose.waitUntil(10_000) { browser()?.justUnpinned?.row?.id == bookmark.id }
            assertTrue(browser()!!.justUnpinnedAsPin)
            compose.activityRule.scenario.onActivity { it.browser!!.undoUnpin() }
            val back = kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.withTimeout(10_000) { repositories.bookmarks.bookmarks(profile).first { all -> all.any { it.url == url } }.first { it.url == url } }
            }
            assertEquals("Named by me", back.title)
            assertEquals(folder, back.folderId)
            compose.waitUntil(10_000) { kept() == 0 }
        } finally {
            kotlinx.coroutines.runBlocking {
                repositories.bookmarks.remove(profile, url)
                repositories.bookmarks.deleteFolder(app.jrny.browser.library.Folder(folder, "Trip"))
            }
            compose.activityRule.scenario.onActivity { it.browser!!.endUndo() }
        }
    }

    /**
     * The "Undo" for a deleted Folder outlives a rebuilt window, and puts the Folder back in its
     * parent with its color and the Folder and bookmark it held, as its bar says.
     */
    @Test
    fun theUndoForADeletedFolderOutlivesARebuiltWindow() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repositories = (context.applicationContext as JrnyApplication).repositories
        fun browser(): BrowserState? {
            var found: BrowserState? = null
            compose.activityRule.scenario.onActivity { found = it.browser }
            return found
        }
        compose.waitUntil(15_000) { browser()?.active?.value != null }
        val profile = TestPages.onMain { browser()!!.active.value!!.profile.id }
        val url = "https://folder-undo.example.com/"
        val bookmarks = repositories.bookmarks
        var travel = 0L
        var japan = 0L
        var kyoto = 0L
        fun folders() = kotlinx.coroutines.runBlocking { bookmarks.pinned(profile).first().allFolders() }
        kotlinx.coroutines.runBlocking {
            travel = bookmarks.addFolder(profile, "Travel")!!
            japan = bookmarks.addFolder(profile, "Japan", app.jrny.browser.library.Folder(travel, "Travel"))!!
            kyoto = bookmarks.addFolder(profile, "Kyoto", app.jrny.browser.library.Folder(japan, "Japan"))!!
            bookmarks.setFolderColor(app.jrny.browser.library.Folder(japan, "Japan"), app.jrny.browser.profile.ProfileColor.Teal)
            bookmarks.add(profile, url, "Temple")
            val added = bookmarks.bookmarks(profile).first { all -> all.any { it.url == url } }.first { it.url == url }
            bookmarks.move(added, app.jrny.browser.library.Folder(japan, "Japan"))
        }
        fun kept(): Int = context.getDatabasePath("jrny.db").let { file ->
            android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery("SELECT COUNT(*) FROM removed_folders", null).use { it.moveToFirst(); it.getInt(0) }
            }
        }
        try {
            val shown = folders().single { it.id == japan }
            compose.activityRule.scenario.onActivity { it.browser!!.deleteFolder(shown) }
            compose.waitUntil(10_000) { browser()?.justDeletedFolder?.row?.id == japan }
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("folder-deleted-prompt").fetchSemanticsNodes().isNotEmpty() }
            assertEquals("kept while the Undo is on offer", 1, kept())
            assertEquals(travel, folders().single { it.id == kyoto }.parentId)

            compose.activityRule.scenario.recreate()

            compose.waitUntil(10_000) { browser()?.justDeletedFolder?.row?.id == japan }
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("folder-deleted-prompt").fetchSemanticsNodes().isNotEmpty() }
            compose.activityRule.scenario.onActivity { it.browser!!.undoDeleteFolder() }
            compose.waitUntil(10_000) { folders().any { it.id == japan } }
            val back = folders().single { it.id == japan }
            assertEquals("Japan", back.name)
            assertEquals(app.jrny.browser.profile.ProfileColor.Teal, back.color)
            assertEquals(travel, back.parentId)
            assertEquals(japan, folders().single { it.id == kyoto }.parentId)
            assertEquals(japan, kotlinx.coroutines.runBlocking { bookmarks.bookmarks(profile).first().single { it.url == url }.folderId })
            compose.waitUntil(10_000) { kept() == 0 }
        } finally {
            kotlinx.coroutines.runBlocking {
                bookmarks.remove(profile, url)
                listOf(kyoto, japan, travel).forEach { id -> folders().firstOrNull { it.id == id }?.let { bookmarks.deleteFolder(it) } }
            }
            compose.activityRule.scenario.onActivity { it.browser!!.endUndo() }
        }
    }

    /** Android rebuilds the window while the process lives ("Don't keep activities"): the "Undo" for a closed Tab is still offered. */
    @Test
    fun theUndoForAClosedTabOutlivesARebuiltWindow() = TestServer(mapOf("/closed" to "<title>closed</title>")).use { server ->
        // A data: page is never remembered as closed, so the page comes from a server. Its path is
        // its own: the next test's server may get the same port, and the Tab left here loads again.
        val one = server.url("/closed")
        val first = tab()
        compose.runOnUiThread { first.load(one) }
        await("loaded") { !first.isLoading && first.title == "closed" }
        var closedId = 0L
        compose.activityRule.scenario.onActivity { activity ->
            val browser = activity.browser!!
            val selected = browser.active.value!!.selected
            browser.openTab(browser.active.value!!.profile)
            browser.closeTab(selected.id)
        }
        compose.waitUntil(10_000) {
            var closed = emptyList<app.jrny.browser.tab.ClosedTab>()
            compose.activityRule.scenario.onActivity { closed = it.browser!!.justClosed }
            closed.singleOrNull()?.url == one && run { closedId = closed.single().id; true }
        }

        compose.activityRule.scenario.recreate()

        compose.waitUntil(10_000) {
            var ids = emptyList<Long>()
            compose.activityRule.scenario.onActivity { ids = it.browser!!.justClosed.map { closed -> closed.id } }
            ids == listOf(closedId)
        }
        // The new window shows nothing until it has read its Profile, which can come after the Undo.
        // A failure prints the whole tree.
        runCatching { compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("tab-closed-prompt")).fetchSemanticsNodes().isNotEmpty() } }.onFailure {
            throw AssertionError("No Undo offer after the rebuild. The window shows:\n" + compose.onAllNodes(isRoot(), useUnmergedTree = true).printToString(maxDepth = 60), it)
        }
        compose.activityRule.scenario.onActivity { it.browser!!.undoClose() }
        compose.waitUntil(10_000) {
            var url: String? = null
            compose.activityRule.scenario.onActivity { activity -> url = activity.browser!!.active.value?.selected?.url }
            url == one
        }
        // The next test finds one Tab, as before this one.
        compose.activityRule.scenario.onActivity { activity ->
            val browser = activity.browser!!
            browser.active.value!!.tabs.filter { it.url.isNullOrEmpty() }.forEach { browser.closeTab(it.id, remember = false) }
        }
        compose.waitUntil(10_000) {
            var tabs = 0
            compose.activityRule.scenario.onActivity { tabs = it.browser!!.active.value?.tabs?.size ?: 0 }
            tabs == 1
        }
    }

    @Test
    fun privateTabsOutliveARebuiltWindowAndEndWhenTheWindowIsClosed() {
        tab()
        var profile: ProfileId? = null
        var privateTabs: PrivateTabs? = null
        compose.activityRule.scenario.onActivity { activity ->
            val browser = activity.browser!!
            profile = browser.active.value!!.profile.id
            privateTabs = (activity.application as JrnyApplication).privateTabs
            browser.openPrivateTab(browser.active.value!!.profile)
        }
        assertEquals(1, privateTabs!!.current(profile!!)!!.tabs.size)

        // Android rebuilds the window: the Private Tab is still there.
        compose.activityRule.scenario.recreate()
        assertEquals(1, privateTabs!!.current(profile!!)!!.tabs.size)

        // The person closes the window: it ends, though this process lives on.
        compose.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED)
        assertEquals(null, privateTabs!!.current(profile!!))
    }

    @Test
    fun changingTheTextSizeKeepsTheWindowAndItsPages() = TestServer(mapOf("/one" to "<title>one</title>", "/two" to "<title>two</title>")).use { server ->
        val tab = tab()
        compose.runOnUiThread { tab.load(server.url("/one")) }
        await("one") { !tab.isLoading && tab.title == "one" }
        compose.runOnUiThread { tab.load(server.url("/two")) }
        await("two") { !tab.isLoading && tab.title == "two" && tab.canGoBack }
        var before: MainActivity? = null
        compose.activityRule.scenario.onActivity { before = it }
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        // Read to its end, so the command is done before the next one starts.
        fun shell(command: String) =
            android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes() }
        try {
            shell("settings put system font_scale 1.3")
            await("text size changed") {
                var scale = 0f
                compose.activityRule.scenario.onActivity { scale = it.resources.configuration.fontScale }
                scale == 1.3f
            }
        } finally {
            shell("settings put system font_scale 1.0")
        }
        var after: MainActivity? = null
        compose.activityRule.scenario.onActivity { after = it }
        assertTrue("the same window", after === before)
        // The same live page, its history and all.
        assertTrue(tab() === tab)
        assertTrue(tab.canGoBack)
        assertEquals("two", tab.title)
    }
}
