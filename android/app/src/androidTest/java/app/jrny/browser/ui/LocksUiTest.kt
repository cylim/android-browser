package app.jrny.browser.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.AddressFocusRequests
import app.jrny.browser.BrowserServices
import app.jrny.browser.BrowserState
import app.jrny.browser.FakeDownloader
import app.jrny.browser.Repositories
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.titled
import app.jrny.browser.Shortcut
import app.jrny.browser.TestServer
import app.jrny.browser.run
import app.jrny.browser.backup.ImportMode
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The locks (SPEC, "Locks") with the real window, BrowserState and engine, and an authenticator
 * that answers as told: what a locked Profile or Private Tab shows, and that no way leads past it.
 */
@RunWith(AndroidJUnit4::class)
class LocksUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val database = JrnyDatabase.inMemory(context)
    private val repositories = Repositories(database)
    private val settingsFile = "test-locks-${System.nanoTime()}"
    private val settings = SettingsRepository(context.getSharedPreferences(settingsFile, Context.MODE_PRIVATE))
    private val linkWrappers = LinkWrapperRepository(context.getSharedPreferences(settingsFile, Context.MODE_PRIVATE))
    private val iconFolder = java.io.File(context.cacheDir, "test-locks-icons-${System.nanoTime()}")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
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
        val services = BrowserServices(repositories, FakeDownloader(), PrivateTabs(), settings, linkWrappers, SearchSuggestions { _, _ -> emptyList() }, SiteIconStore(iconFolder))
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
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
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
    fun anIncomingLinkToALockedProfileWaitsForTheUnlock() {
        TestServer(mapOf("/page" to "<title>linked</title>")).use { server ->
            lockActiveAndLeave()
            onMain { browser.openIncomingLink(server.url("/page")) }
            await("link opened") { browser.active.value?.selected?.url == server.url("/page") }
            Thread.sleep(2_000)
            assertTrue(server.requests.none { it.first == "/page" })

            compose.onNodeWithTag("unlock").performClick()
            compose.onNodeWithTag("locked-screen").assertDoesNotExist()
            // The engine may hold the first request until the content blocker's lists are read.
            await("link loaded", timeoutMs = 60_000) { server.requests.any { it.first == "/page" } }
        }
    }

    @Test
    fun aTabMovedOrOpenedIntoALockedProfileShowsOnlyAfterTheUnlock() {
        val personal = lockActiveAndLeave()
        authenticator.grants = false
        onMain { browser.create("Work", ProfileLook()) }
        await("Work active") { browser.activeProfile.value?.name == "Work" }
        compose.onNodeWithTag("locked-screen").assertDoesNotExist()
        loadInSelected("work")

        onMain { browser.moveTab(browser.active.value!!.selected, personal) }
        await("Personal active") { browser.activeProfile.value?.id == personal.id }
        compose.onNodeWithTag("locked-screen").assertExists()

        // Switching away needs no unlock, and Open in Profile back into it is covered again.
        compose.onNodeWithText("Work").performClick()
        await("Work active") { browser.activeProfile.value?.name == "Work" }
        compose.onNodeWithTag("locked-screen").assertDoesNotExist()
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
        compose.waitForIdle()
        Thread.sleep(500)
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
            Thread.sleep(2_000)
            assertTrue(server.requests.none { it.first == "/page" })
        }
    }

    @Test
    fun keyboardShortcutsDoNothingBehindTheCover() {
        TestServer(mapOf("/page" to "<title>linked</title>")).use { server ->
            lockActiveAndLeave()
            // A link that waits behind the cover: its Tab isn't live, and its page isn't loaded.
            onMain { browser.openIncomingLink(server.url("/page")) }
            await("link opened") { browser.active.value?.selected?.url == server.url("/page") }
            val before = browser.active.value!!
            val focus = AddressFocusRequests()

            onMain { Shortcut.entries.forEach { browser.run(it, focus) } }
            compose.waitForIdle()
            Thread.sleep(2_000)
            assertEquals(before.tabs.map { it.id }, browser.active.value!!.tabs.map { it.id })
            assertEquals(before.selected.id, browser.active.value!!.selected.id)
            assertEquals(0, focus.count.intValue)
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

        onMain { listOf(Shortcut.CloseTab, Shortcut.NextTab, Shortcut.NewTab).forEach { browser.run(it, AddressFocusRequests()) } }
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
}
