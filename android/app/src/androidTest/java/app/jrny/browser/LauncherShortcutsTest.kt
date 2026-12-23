package app.jrny.browser

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.pm.ShortcutManager
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.titled
import app.jrny.browser.shortcut.LauncherShortcuts
import app.jrny.browser.shortcut.NewTabActivity
import app.jrny.browser.shortcut.SearchWidget
import app.jrny.browser.tab.SavedTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** New Tab and New Private Tab from the launcher, and the search widget (SPEC, "Launcher shortcuts and search widget"). */
@RunWith(AndroidJUnit4::class)
class LauncherShortcutsTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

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
}
