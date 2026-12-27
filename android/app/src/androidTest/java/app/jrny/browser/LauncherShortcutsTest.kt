package app.jrny.browser

import app.jrny.browser.TestPages.settle
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.pm.ShortcutManager
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.titled
import app.jrny.browser.profile.Lock
import app.jrny.browser.shortcut.HomeShortcuts
import app.jrny.browser.shortcut.LauncherShortcuts
import app.jrny.browser.shortcut.NewTabActivity
import app.jrny.browser.shortcut.SearchWidget
import app.jrny.browser.tab.SavedTab
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** New Tab and New Private Tab from the launcher, and the search widget (SPEC, "Launcher shortcuts and search widget"). */
@RunWith(AndroidJUnit4::class)
class LauncherShortcutsTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule(order = 1)
    val tabsAsFound = LeavesTabsAsFound { compose.activityRule.scenario }

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun browser(): BrowserState {
        var browser: BrowserState? = null
        compose.activityRule.scenario.onActivity { browser = it.browser }
        compose.waitUntil(10_000) { browser!!.active.value != null }
        return browser!!
    }

    private fun tabs(): List<SavedTab> = browser().active.value!!.tabs

    /** Sends [action] the way the launcher starts a shortcut: to its activity, clearing that activity's task. */
    private fun send(action: String) {
        context.startActivity(
            Intent(action).setClass(context, NewTabActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
    }

    /** The selected Tab shows a web page, so the next New Tab can't reuse it. */
    private fun showAPage() {
        val page = titled("shortcut")
        val browser = browser()
        val tab = compose.runOnUiThread { browser.tabFor(browser.active.value!!.selected).also { it.load(page) } }
        await("loaded") { !tab.isLoading && tab.url == page }
    }

    @Test
    fun newTabOpensAnEmptyTabReadyToTypeAndReusesOneThatIsStillEmpty() {
        showAPage()
        val before = tabs().map { it.id }

        send(LauncherShortcuts.ACTION_NEW_TAB)
        compose.waitUntil(10_000) { tabs().size == before.size + 1 }
        val opened = tabs().single { it.id !in before }
        compose.waitUntil(5_000) { browser().active.value!!.selected.id == opened.id }
        compose.waitForIdle()
        compose.onNodeWithTag("address").assertIsFocused()

        // Again, from the empty Tab: no second empty Tab.
        send(LauncherShortcuts.ACTION_NEW_TAB)
        compose.waitForIdle()
        Thread.sleep(500)
        assertEquals(before.size + 1, tabs().size)
        compose.onNodeWithTag("address").assertIsFocused()
    }

    @Test
    fun newPrivateTabOpensAPrivateTabReadyToType() {
        browser()
        send(LauncherShortcuts.ACTION_NEW_PRIVATE_TAB)
        compose.waitUntil(10_000) { browser().active.value!!.selected.isPrivate }
        compose.waitForIdle()
        compose.onNodeWithTag("address").assertIsFocused()
        compose.onNodeWithTag("private-mark", useUnmergedTree = true).assertExists()
    }

    @Test
    fun newPrivateTabOpensFromTheHomeScreenToo() {
        browser()
        // Okapi is in the background, as when the person is on the Home screen.
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        send(LauncherShortcuts.ACTION_NEW_PRIVATE_TAB)
        compose.waitUntil(10_000) { browser().active.value!!.selected.isPrivate }
        // The same window, so the Private Tabs opened before are still there.
        send(LauncherShortcuts.ACTION_NEW_PRIVATE_TAB)
        compose.waitUntil(10_000) { browser().let { b -> b.active.value!!.tabs.count { it.isPrivate } == 2 } }
    }

    /** The widget's own buttons: a New Private Tab, and voice search only where a recognizer is. */
    @Test
    fun theSearchWidgetsButtonsOpenAPrivateTabAndVoiceSearch() {
        browser()
        var widget: android.view.View? = null
        compose.runOnUiThread { widget = SearchWidget.views(context).apply(context, android.widget.FrameLayout(context)) }
        val voice = widget!!.findViewById<android.view.View>(R.id.widget_voice)
        assertEquals(app.jrny.browser.ui.VoiceSearch.available(context), voice.visibility == android.view.View.VISIBLE)
        assertEquals("Voice search", voice.contentDescription)
        val private = widget!!.findViewById<android.view.View>(R.id.widget_private)
        assertEquals("New Private Tab", private.contentDescription)
        compose.runOnUiThread { private.performClick() }
        compose.waitUntil(10_000) { browser().active.value!!.selected.isPrivate }
    }

    /** What the recognizer heard is searched for in a new Tab, as typed into the address field. */
    @Test
    fun theSearchWidgetsVoiceSearchSearchesTheWordsInANewTab() {
        val before = tabs().map { it.id }
        val heard = Intent().putStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS, arrayListOf("okapi walk"))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        // Stands in for the device's recognizer, which a test can't speak to.
        val recognizer = instrumentation.addMonitor(
            android.content.IntentFilter(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH),
            android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_OK, heard),
            true,
        )
        try {
            send(LauncherShortcuts.ACTION_VOICE_SEARCH)
            compose.waitUntil(10_000) { tabs().any { it.id !in before } }
            assertEquals(1, recognizer.hits)
            val opened = tabs().single { it.id !in before }.url.orEmpty()
            assertTrue(opened, opened.contains("okapi") && opened.contains("walk"))
            assertFalse(browser().active.value!!.selected.isPrivate)
        } finally {
            instrumentation.removeMonitor(recognizer)
        }
    }

    @Test
    fun theLauncherOffersBothShortcutsAndTheSearchWidget() {
        val shortcuts = context.getSystemService(ShortcutManager::class.java).manifestShortcuts
        assertEquals(
            listOf("new_tab" to LauncherShortcuts.ACTION_NEW_TAB, "new_private_tab" to LauncherShortcuts.ACTION_NEW_PRIVATE_TAB),
            shortcuts.sortedBy { it.rank }.map { it.id to it.intent?.action },
        )
        // Both, and the widget, land in an activity whose task isn't the browser window's.
        assertEquals(listOf(NewTabActivity::class.java.name), (shortcuts.map { it.intent } + LauncherShortcuts.newTab(context)).map { it?.component?.className }.distinct())
        val widgets = AppWidgetManager.getInstance(context).getInstalledProvidersForPackage(context.packageName, null)
        assertTrue(widgets.any { it.provider.className == SearchWidget::class.java.name })
    }

    @Test
    fun newTabIntoALockedProfileLoadsNothingBehindTheCover() = TestServer(mapOf("/page" to "<title>linked</title>")).use { server ->
        val browser = browser()
        val profile = browser.activeProfile.value!!
        compose.runOnUiThread { browser.update(profile.copy(locked = true)) }
        try {
            await("lock saved") { browser.activeProfile.value?.locked == true }
            // The person left the app, and a link came in: it waits behind the cover, unloaded.
            compose.runOnUiThread {
                browser.lockAll()
                browser.openIncomingLink(server.url("/page"))
            }
            await("link opened") { browser.active.value?.selected?.url == server.url("/page") }
            val before = tabs().map { it.id }

            // The search widget sends the same New Tab.
            send(LauncherShortcuts.ACTION_NEW_TAB)
            compose.waitUntil(10_000) { tabs().size == before.size + 1 }
            settle(compose, 2_000)
            compose.onNodeWithTag("locked-screen").assertExists()
            assertTrue(server.requests.none { it.first == "/page" })
        } finally {
            compose.runOnUiThread {
                browser.unlock(setOf(Lock.Profile(profile.id)))
                browser.update(profile.copy(locked = false))
            }
            await("lock off") { browser.activeProfile.value?.locked == false }
        }
    }

    /**
     * A Home Screen Shortcut into a locked Profile, and a tap on a notification, as a download's
     * or the media controls' opens the app: the cover shows and the shortcut's page waits for the
     * unlock (SPEC, "Locks").
     */
    @Test
    fun aHomeScreenShortcutOrANotificationIntoALockedProfileLoadsNothingBehindTheCover() = TestServer(mapOf("/page" to "<title>linked</title>")).use { server ->
        val browser = browser()
        val profile = browser.activeProfile.value!!
        val app = context.applicationContext as JrnyApplication
        val shortcut = runBlocking { app.repositories.shortcuts.add(profile.id, server.url("/page"), "linked") }!!
        compose.runOnUiThread { browser.update(profile.copy(locked = true)) }
        try {
            await("lock saved") { browser.activeProfile.value?.locked == true }
            compose.runOnUiThread { browser.lockAll() }
            context.startActivity(
                Intent(context, MainActivity::class.java).setAction(HomeShortcuts.ACTION_OPEN)
                    .putExtra(HomeShortcuts.EXTRA_ID, shortcut.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            await("shortcut opened") { browser.active.value?.selected?.url == server.url("/page") }
            context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            settle(compose, 2_000)
            compose.onNodeWithTag("locked-screen").assertExists()
            compose.onNodeWithText("linked", substring = true).assertDoesNotExist()
            assertTrue(server.requests.none { it.first == "/page" })
            assertFalse(browser.isLive(browser.active.value!!.selected.id))
        } finally {
            compose.runOnUiThread {
                browser.unlock(setOf(Lock.Profile(profile.id)))
                browser.update(profile.copy(locked = false))
            }
            await("lock off") { browser.activeProfile.value?.locked == false }
            runBlocking { app.repositories.shortcuts.remove(shortcut) }
        }
    }

}
