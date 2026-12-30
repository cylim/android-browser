package app.jrny.browser.ui

import app.jrny.browser.TestPages.settle
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import app.jrny.browser.patientComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.ShortcutRequests
import app.jrny.browser.tab.Tab
import app.jrny.browser.BrowserServices
import app.jrny.browser.BrowserState
import app.jrny.browser.FakeDownloader
import app.jrny.browser.Repositories
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.runInPage
import app.jrny.browser.TestPages.titled
import app.jrny.browser.Shortcut
import app.jrny.browser.TestServer
import app.jrny.browser.run
import app.jrny.browser.backup.ImportMode
import app.jrny.browser.engine.Engine
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.icons.SiteIconStore
import app.jrny.browser.profile.Lock
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileLook
import app.jrny.browser.rules.LinkWrapperRepository
import app.jrny.browser.rules.SitePattern
import app.jrny.browser.settings.SearchSuggestions
import app.jrny.browser.settings.Suggestion
import app.jrny.browser.settings.SettingsRepository
import app.jrny.browser.tab.PrivateTabs
import app.jrny.browser.ui.theme.JrnyTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The locks (SPEC, "Locks") with the real window, BrowserState and engine, and an authenticator
 * that answers as told: what a locked Profile or Private Tab shows, and that no way leads past it.
 */
@RunWith(AndroidJUnit4::class)
class LocksUiTest {

    @get:Rule
    val compose = patientComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val database = JrnyDatabase.inMemory(context)
    private val repositories = Repositories(database)
    private val settingsFile = "test-locks-${System.nanoTime()}"
    private val settings = SettingsRepository(context.getSharedPreferences(settingsFile, Context.MODE_PRIVATE))
    private val linkWrappers = LinkWrapperRepository(context.getSharedPreferences(settingsFile, Context.MODE_PRIVATE))
    private val iconFolder = java.io.File(context.cacheDir, "test-locks-icons-${System.nanoTime()}")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** What the services do for as long as they live: it ends before the database closes. */
    private val servicesScope = kotlinx.coroutines.MainScope()
    private lateinit var browser: BrowserState

    /** Answers "yes" while [grants], and counts how often it was asked. */
    private val authenticator = object : Authenticator {
        var grants = true
        var asked = 0
        override val available = true
        override fun ask(title: String, onUnlocked: () -> Unit) {
            asked++
            if (grants) onUnlocked()
        }
    }

    @Before
    fun start() {
        runBlocking { repositories.profiles.ensureFirstProfile("Personal") }
        val services = BrowserServices(context, repositories, FakeDownloader(), PrivateTabs(), settings, linkWrappers, SearchSuggestions { _, _ -> emptyList() }, SiteIconStore(iconFolder), scope = servicesScope)
        browser = onMain { BrowserState(context, services, scope) }
        compose.setContent {
            CompositionLocalProvider(LocalAuthenticator provides authenticator) {
                JrnyTheme { BrowserScreen(browser) }
            }
        }
    }

    @After
    fun close() {
        onMain { browser.destroy() }
        runBlocking { listOf(scope, servicesScope).forEach { it.coroutineContext.job.cancelAndJoin() } }
        database.close()
        context.deleteSharedPreferences(settingsFile)
        iconFolder.deleteRecursively()
    }

    private fun active(): Profile {
        await("active Profile") { browser.active.value != null }
        return onMain { browser.activeProfile.value!! }
    }

    /** Turns the Active Profile's lock on and leaves the app, as onStop does. */
    private fun lockActiveAndLeave(): Profile {
        val profile = active()
        onMain { browser.update(profile.copy(locked = true)) }
        await("lock saved") { browser.activeProfile.value?.locked == true }
        onMain { browser.lockAll() }
        compose.waitForIdle()
        return browser.activeProfile.value!!
    }

    private fun loadInSelected(name: String) {
        await("Tab shown") { browser.active.value != null }
        val tab = onMain { browser.tabFor(browser.active.value!!.selected) }
        onMain { tab.load(titled(name)) }
        await("$name loaded") { !tab.isLoading && tab.title == "$name navigate" }
    }

    @Test
    fun aLockedProfileShowsNothingOfItUntilItIsUnlocked() {
        loadInSelected("secret")
        // Turning the lock on doesn't cover the Profile the person is looking at.
        val profile = lockActiveAndLeave()
        compose.onNodeWithTag("locked-screen").assertExists()
        compose.onNodeWithText("Personal is locked").assertExists()
        compose.onNodeWithText("secret", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("tab-list").assertDoesNotExist()
        compose.onNodeWithTag("address").assertDoesNotExist()

        authenticator.grants = false
        compose.onNodeWithTag("unlock").performClick()
        compose.onNodeWithTag("locked-screen").assertExists()

        authenticator.grants = true
        compose.onNodeWithTag("unlock").performClick()
        compose.onNodeWithTag("locked-screen").assertDoesNotExist()
        assertEquals(emptySet<Lock>(), browser.locksBefore(profile))
    }

    @Test
    fun aTapOnALockedProfilesRecordingNoticeMeetsTheLock() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.CAMERA)
        if (android.os.Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        TestServer(mapOf("/cam" to app.jrny.browser.media.RecordingTest.CAMERA_PAGE), loopback = true).use { server ->
            val personal = active()
            runBlocking { repositories.siteSettings.set(personal.id, app.jrny.browser.site.SiteOrigin.of(server.url("/"))!!, app.jrny.browser.site.SiteSetting.Camera, true) }
            await("Tab shown") { browser.active.value != null }
            val tab = onMain { browser.tabFor(browser.active.value!!.selected) }
            onMain { tab.load(server.url("/cam")) }
            compose.waitUntil(20_000) { tab.permissionAsk != null || tab.title == "recording" }
            onMain {
                tab.permissionAsk?.grant()
                tab.closePermissionAsk()
            }
            compose.waitUntil(20_000) { tab.title == "recording" }
            val manager = context.getSystemService(android.app.NotificationManager::class.java)
            await("its notice") { manager.activeNotifications.any { it.id == app.jrny.browser.media.Recording.ID } }
            try {
                // The lock closes once the person leaves. The page on screen keeps recording, and its notice stays.
                lockActiveAndLeave()
                authenticator.grants = false
                assertEquals(setOf(app.jrny.browser.media.RecordingDevice.Camera), onMain { tab.recording })

                // The notice's tap shows the recording Tab's Profile behind its lock, not its page.
                val key = manager.activeNotifications.single { it.id == app.jrny.browser.media.Recording.ID }.tag
                onMain { browser.showTab(app.jrny.browser.media.Recording.tabFor(key)!!) }
                await("Personal shows") { browser.activeProfile.value?.id == personal.id }
                compose.waitForIdle()
                compose.onNodeWithTag("locked-screen").assertExists()
                compose.onNodeWithText("Personal is locked").assertExists()
                compose.onNodeWithTag("address").assertDoesNotExist()
                compose.onNodeWithTag("tab-list").assertDoesNotExist()

                // Once another Profile shows, the locked Profile's Tab unloads: nothing records behind the lock.
                onMain { browser.create("Work", ProfileLook()) }
                await("Work active") { browser.activeProfile.value?.name == "Work" }
                compose.waitUntil(20_000) { manager.activeNotifications.none { it.id == app.jrny.browser.media.Recording.ID } }
            } finally {
                onMain { runCatching { tab.stopRecording() } }
            }
        }
    }

    @Test
    fun anIncomingLinkToALockedProfileWaitsForTheUnlock() {
        TestServer(mapOf("/page" to "<title>linked</title>")).use { server ->
            lockActiveAndLeave()
            onMain { browser.openIncomingLink(server.url("/page")) }
            await("link opened") { browser.active.value?.selected?.url == server.url("/page") }
            settle(compose, 2_000)
            // The engine may hold a first load for seconds, so the Tab not being live is what shows that nothing loads.
            assertFalse("the locked Profile's Tab was made live", onMain { browser.isLive(browser.active.value!!.selected.id) })
            assertTrue(server.requests.none { it.first == "/page" })

            compose.onNodeWithTag("unlock").performClick()
            compose.onNodeWithTag("locked-screen").assertDoesNotExist()
            // The engine may hold the first request until the content blocker's lists are read.
            await("link loaded", timeoutMs = 60_000) { server.requests.any { it.first == "/page" } }
        }
    }

    @Test
    fun aTabMovedOrOpenedIntoALockedProfileShowsOnlyAfterTheUnlock(): Unit = app.jrny.browser.TestServer(mapOf("/work" to "<title>work navigate</title>")).use { server ->
        val personal = lockActiveAndLeave()
        authenticator.grants = false
        onMain { browser.create("Work", ProfileLook()) }
        await("Work active") { browser.activeProfile.value?.name == "Work" }
        // The window follows the Active Profile a moment later.
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("locked-screen").fetchSemanticsNodes().isEmpty() }
        // Only a web page moves.
        val tab = onMain { browser.tabFor(browser.active.value!!.selected) }
        onMain { tab.load(server.url("/work")) }
        await("work loaded") { !tab.isLoading && tab.title == "work navigate" }

        onMain { browser.moveTab(browser.active.value!!.selected, personal) }
        await("Personal active") { browser.activeProfile.value?.id == personal.id }
        compose.onNodeWithTag("locked-screen").assertExists()

        // Switching away needs no unlock, and Open in Profile back into it is covered again.
        // The sheet's Open in new window row names Work too, so the row is found by its tag.
        val work = browser.profiles.value.first { it.name == "Work" }
        compose.onNodeWithTag("profile-row-${work.id.value}").performClick()
        await("Work active") { browser.activeProfile.value?.name == "Work" }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("locked-screen").fetchSemanticsNodes().isEmpty() }
        onMain { browser.openLinkInProfile(personal, "https://example.com/") }
        await("Personal active") { browser.activeProfile.value?.id == personal.id }
        compose.onNodeWithTag("locked-screen").assertExists()
    }

    @Test
    fun deletingExportingReplacingOrTurningTheLockOffNeedsTheUnlock() {
        val personal = lockActiveAndLeave()
        onMain { browser.create("Work", ProfileLook()) }
        await("Work active") { browser.activeProfile.value?.name == "Work" }

        onMain {
            browser.delete(personal)
            browser.update(personal.copy(locked = false))
            browser.exportBackup(Uri.parse("content://test/backup"), password = null, history = true)
            browser.importBackup(ImportMode.Replace, allows = false)
        }
        settle(compose, 500)
        assertEquals(listOf("Personal", "Work"), browser.profiles.value.map { it.name })
        assertTrue(browser.profiles.value.first().locked)
        assertNull(browser.backupStep)

        onMain { browser.unlock(browser.locksBefore(personal)) }
        onMain { browser.delete(personal) }
        await("Personal deleted") { browser.profiles.value.map { it.name } == listOf("Work") }
    }

    @Test
    fun lockedPrivateTabsAreCoveredAndTheOtherTabsStayOpen() {
        val profile = active()
        loadInSelected("normal")
        onMain { browser.setLockPrivateTabs(true) }
        onMain { browser.openPrivateTab(profile) }
        await("private shown") { browser.active.value?.selected?.isPrivate == true }
        compose.onNodeWithTag("locked-screen").assertDoesNotExist()

        onMain { browser.lockAll() }
        compose.onNodeWithText("Private Tabs are locked").assertExists()
        // The setting can't be turned off to get past it.
        onMain { browser.setLockPrivateTabs(false) }
        assertTrue(browser.settings.value.lockPrivateTabs)

        compose.onNodeWithTag("leave-private").performClick()
        await("normal shown") { browser.active.value?.selected?.isPrivate == false }
        compose.onNodeWithTag("locked-screen").assertDoesNotExist()

        onMain { browser.unlock(browser.locksBeforePrivateLockOff()) }
        onMain { browser.setLockPrivateTabs(false) }
        assertTrue(!browser.settings.value.lockPrivateTabs)
    }

    @Test
    fun aSiteRuleSendsALinkIntoALockedProfileWhereItWaits() {
        TestServer(mapOf("/page" to "<title>linked</title>")).use { server ->
            val personal = lockActiveAndLeave()
            onMain { browser.create("Work", ProfileLook()) }
            await("Work active") { browser.activeProfile.value?.name == "Work" }
            onMain { browser.saveSiteRule(null, SitePattern.forSiteOf(server.url("/"))!!, personal) }
            await("rule saved") { browser.siteRules.value.size == 1 }

            onMain { browser.openIncomingLink(server.url("/page")) }
            await("link opened in Personal") { browser.active.value?.let { it.profile.id == personal.id && it.selected.url == server.url("/page") } == true }
            compose.onNodeWithTag("locked-screen").assertExists()
            compose.onNodeWithText("linked", substring = true).assertDoesNotExist()
            settle(compose, 2_000)
            assertFalse("the locked Profile's Tab was made live", onMain { browser.isLive(browser.active.value!!.selected.id) })
            assertTrue(server.requests.none { it.first == "/page" })
        }
    }

    @Test
    fun siteRulesHideALockedProfilesRulesAndReplacingOneNeedsTheUnlock() {
        val personal = lockActiveAndLeave()
        onMain { browser.create("Work", ProfileLook()) }
        await("Work active") { browser.activeProfile.value?.name == "Work" }
        val work = active()
        assertTrue(work.id != personal.id)
        onMain {
            browser.saveSiteRule(null, SitePattern.parse("myclinic.example")!!, personal)
            browser.saveSiteRule(null, SitePattern.parse("news.example")!!, work)
        }
        await("rules saved") { browser.siteRules.value.size == 2 }
        authenticator.grants = false
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithTag("menu-settings").performScrollTo().performClick()
        compose.onNodeWithTag("setting-site-rules").performScrollTo().performClick()
        compose.onNodeWithText("news.example").assertExists()
        compose.onNodeWithText("myclinic.example", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("site-rules-locked").assertExists()

        // Check a link names the Profile it would wait in, as the lock would, but not the rule.
        compose.onNodeWithTag("check-link").performTextInput("https://myclinic.example/visit")
        compose.onNodeWithTag("check-link-answer", useUnmergedTree = true).assertTextContains("Personal", substring = true)
        compose.onNodeWithTag("check-link-answer", useUnmergedTree = true).assert(hasText("myclinic", substring = true).not())
        compose.onNodeWithTag("check-link").performTextClearance()

        // A rule that would take the locked Profile's site elsewhere waits for the unlock.
        compose.onNodeWithTag("add-site-rule").performClick()
        compose.onNodeWithTag("rule-site-field").performTextInput("myclinic.example")
        compose.onNodeWithTag("rule-site-explanation", useUnmergedTree = true).assertTextContains("Personal", substring = true)
        compose.onNodeWithTag("save-site-rule").performClick()
        compose.waitForIdle()
        assertEquals(1, authenticator.asked)
        assertEquals(personal.id, browser.siteRules.value.single { it.pattern.text == "myclinic.example" }.profileId)
        compose.onNodeWithTag("site-rule-editor").assertExists()
        compose.onNodeWithText("Cancel").performClick()

        // After the unlock the rule shows like any other.
        authenticator.grants = true
        compose.onNodeWithTag("site-rules-unlock").performClick()
        compose.onNodeWithText("myclinic.example").assertExists()
        compose.onNodeWithTag("site-rules-locked").assertDoesNotExist()
    }

    @Test
    fun keyboardShortcutsDoNothingBehindTheCover() {
        TestServer(mapOf("/page" to "<title>linked</title>")).use { server ->
            lockActiveAndLeave()
            // A link that waits behind the cover: its Tab isn't live, and its page isn't loaded.
            onMain { browser.openIncomingLink(server.url("/page")) }
            await("link opened") { browser.active.value?.selected?.url == server.url("/page") }
            val before = browser.active.value!!
            val printed = mutableListOf<Tab>()
            val focus = ShortcutRequests(print = { printed += it })

            onMain { Shortcut.entries.forEach { browser.run(it, focus) } }
            compose.waitForIdle()
            Thread.sleep(2_000)
            assertEquals(before.tabs.map { it.id }, browser.active.value!!.tabs.map { it.id })
            assertEquals(before.selected.id, browser.active.value!!.selected.id)
            assertEquals(0, focus.address.intValue)
            assertEquals(null, focus.panel.value)
            assertTrue(printed.isEmpty())
            assertTrue(server.requests.none { it.first == "/page" })
            compose.onNodeWithTag("locked-screen").assertExists()
        }
    }

    @Test
    fun keyboardShortcutsLeaveALockedPrivateTabAlone() {
        val profile = active()
        onMain { browser.setLockPrivateTabs(true) }
        onMain { browser.openPrivateTab(profile) }
        await("private shown") { browser.active.value?.selected?.isPrivate == true }
        onMain { browser.lockAll() }
        compose.onNodeWithText("Private Tabs are locked").assertExists()
        val before = browser.active.value!!

        onMain { listOf(Shortcut.CloseTab, Shortcut.NextTab, Shortcut.NewTab).forEach { browser.run(it, ShortcutRequests()) } }
        compose.waitForIdle()
        assertEquals(before.tabs.map { it.id }, browser.active.value!!.tabs.map { it.id })
        assertEquals(before.selected.id, browser.active.value!!.selected.id)
        compose.onNodeWithText("Private Tabs are locked").assertExists()
    }

    @Test
    fun noSuggestionNamesALockedPrivateTab() {
        val profile = active()
        loadInSelected("normal")
        onMain { browser.setLockPrivateTabs(true) }
        onMain { browser.openPrivateTab(profile) }
        await("private shown") { browser.active.value?.selected?.isPrivate == true }
        val private = onMain { browser.tabFor(browser.active.value!!.selected) }
        onMain { private.load(titled("secret")) }
        await("secret loaded") { !private.isLoading && private.title == "secret navigate" }
        onMain { browser.lockAll() }
        compose.onNodeWithTag("leave-private").performClick()
        await("normal shown") { browser.active.value?.selected?.isPrivate == false }

        val normal = browser.active.value!!.selected
        val offered = runBlocking { browser.suggest(normal, "secret") }
        assertTrue(offered.none { it.kind == Suggestion.Kind.OpenTab })
        assertTrue(offered.none { "secret" in it.text || it.url?.contains("secret") == true })
    }

    /**
     * What an extension with the tabs permission lists: the address and title of every live Tab,
     * one per line, as the debug build's own extension answers tabs.query({}) (`src/debug/assets/okapi`).
     * It asks from the selected Tab, which shows [server]'s page, where the extension's script runs.
     */
    private fun tabsAnExtensionLists(server: TestServer): String {
        await("Tab shown") { browser.active.value?.let { !it.selected.isPrivate } == true }
        // The window draws it, and so tells BrowserState which Tab is on screen.
        compose.waitForIdle()
        val tab = onMain { browser.tabFor(browser.active.value!!.selected) }
        if (onMain { tab.url } != server.url("/ask")) onMain { tab.load(server.url("/ask")) }
        await("asking page loaded") { !tab.isLoading && tab.url == server.url("/ask") && tab.title == "ask" }
        return runInPage(tab, "browser.runtime.sendMessage({ type: 'test-tabs' })").orEmpty()
    }

    @Test
    fun anExtensionListsNoTabOfALockedProfileOnceThePersonLeaves() = TestServer(mapOf("/ask" to "<title>ask</title>")).use { server ->
        loadInSelected("secret")
        val personal = active()
        onMain { browser.update(personal.copy(locked = true)) }
        await("lock saved") { browser.profiles.value.first().locked }
        onMain { browser.create("Work", ProfileLook()) }
        await("Work active") { browser.activeProfile.value?.name == "Work" }
        // Unlocked, Personal's Tab stays live, and an extension sees it: the test can tell.
        tabsAnExtensionLists(server).let { assertTrue("the extension can't see other Profiles: $it", it.contains("secret navigate")) }

        onMain { browser.lockAll() }
        val listed = tabsAnExtensionLists(server)
        assertTrue("the extension listed nothing: $listed", listed.contains(server.url("/ask")))
        assertFalse("the extension listed a locked Profile's Tab: $listed", listed.contains("secret"))
    }

    @Test
    fun theCoveredTabStaysLiveUntilThePersonSwitchesAway() = TestServer(mapOf("/ask" to "<title>ask</title>")).use { server ->
        loadInSelected("secret")
        compose.waitForIdle()
        val secret = browser.active.value!!.selected.id
        lockActiveAndLeave()
        // Its page waits for the unlock as it was, a sign-in form's text included.
        assertTrue(browser.isLive(secret))

        authenticator.grants = false
        onMain { browser.create("Work", ProfileLook()) }
        await("Work active") { browser.activeProfile.value?.name == "Work" }
        val listed = tabsAnExtensionLists(server)
        assertFalse("still live, of ${browser.liveTabCount}", browser.isLive(secret))
        assertFalse("the extension listed a locked Profile's Tab: $listed", listed.contains("secret"))
    }

    @Test
    fun anExtensionListsNoLockedPrivateTabOnceTheOtherTabsShow() = TestServer(mapOf("/ask" to "<title>ask</title>")).use { server ->
        // As uBlock Origin, which Okapi lets run in Private Tabs.
        bridgeInPrivateTabs(true)
        try {
            privateTabsListed(server)
        } finally {
            bridgeInPrivateTabs(false)
        }
    }

    /** Lets the debug build's own extension run in Private Tabs, or not. */
    private fun bridgeInPrivateTabs(allowed: Boolean) {
        val done = CountDownLatch(1)
        onMain {
            Engine.withBridge { bridge ->
                Engine.runtime(context).webExtensionController.setAllowedInPrivateBrowsing(bridge, allowed).accept({ done.countDown() }, { done.countDown() })
            }
        }
        assertTrue("the extension's private access didn't change", done.await(15, TimeUnit.SECONDS))
    }

    private fun privateTabsListed(server: TestServer) {
        val profile = active()
        loadInSelected("normal")
        onMain { browser.setLockPrivateTabs(true) }
        onMain { browser.openPrivateTab(profile) }
        await("private shown") { browser.active.value?.selected?.isPrivate == true }
        loadInSelected("hidden")
        val hidden = browser.active.value!!.selected.id
        // Not yet locked, the Private Tab stays live, and an extension that runs in Private Tabs sees it.
        onMain { browser.leavePrivateTabs(profile) }
        tabsAnExtensionLists(server).let { assertTrue("the extension can't see Private Tabs: $it", it.contains("hidden navigate")) }
        onMain { browser.selectTab(profile, hidden) }
        await("private shown") { browser.active.value?.selected?.id == hidden }
        compose.waitForIdle()

        onMain { browser.lockAll() }
        assertTrue(browser.isLive(hidden))

        compose.onNodeWithTag("leave-private").performClick()
        val listed = tabsAnExtensionLists(server)
        assertFalse("the extension listed a locked Private Tab: $listed", listed.contains("hidden"))
        assertFalse(browser.isLive(hidden))
        // What holds the Private Tabs' sign-ins for the unlock shows no page.
        val others = lines(listed).filterNot { it.startsWith(server.url("/ask")) }
        assertTrue("the extension listed a page besides the asking one: $listed", others.all { it.substringBefore(' ') == "about:blank" })

        // Once the last Private Tab closes, nothing private is open.
        onMain { browser.closeTab(hidden) }
        var after = tabsAnExtensionLists(server)
        // The engine ends the closed Tabs' sessions in its own time.
        repeat(20) {
            if (lines(after).size > 1) {
                Thread.sleep(250)
                after = tabsAnExtensionLists(server)
            }
        }
        assertEquals("the extension listed more than the asking page: $after", listOf(server.url("/ask")), lines(after).map { it.substringBefore(' ') })
    }

    /** The lines of the extension's answer, a JSON string. */
    private fun lines(answer: String): List<String> = (org.json.JSONTokener(answer).nextValue() as String).lines()
}
