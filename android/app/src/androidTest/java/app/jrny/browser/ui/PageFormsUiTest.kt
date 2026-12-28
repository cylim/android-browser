package app.jrny.browser.ui

import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A page's form fields and the questions the engine asks about leaving or sending a form again,
 * answered in the browser window (SPEC, "Page dialogs"). Each page writes the value its field got
 * into its title.
 */
@RunWith(AndroidJUnit4::class)
class PageFormsUiTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var tab: Tab
    private var server: TestServer? = null

    @Before
    fun createTab() {
        compose.runOnUiThread { tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-page-forms"))) }
    }

    @After
    fun destroy() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
        server?.close()
    }

    private fun show() = compose.setContent {
        DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(PHONE_PORTRAIT)) {
            JrnyTheme {
                val shown = SavedTab(TabId(1), TestProfiles.personal.id, tab.url, "", 0, selected = true)
                BrowserWindow(tab, TestTabs.ui(all = listOf(shown)), TestProfiles.ui())
            }
        }
    }

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    /** Shows [pages] and loads the first, whose title is "ready" once it has loaded. */
    private fun open(pages: Map<String, String>) {
        val started = TestServer(pages).also { server = it }
        show()
        compose.runOnUiThread { tab.load(started.url(pages.keys.first())) }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "ready" }
    }

    /** A field over the whole page, so a tap in the middle lands on it. */
    private fun field(html: String) =
        "<title>ready</title><style>body{margin:0}.f{position:fixed;inset:0;width:100%;height:100%;font-size:32px}</style>$html"

    /** Taps the field until [tag]'s dialog shows: a page that has only just loaded may not take touches yet. */
    private fun tapFor(tag: String) {
        repeat(5) {
            if (!exists(tag)) {
                compose.waitForIdle()
                TestPages.tapPage(tab)
                runCatching { compose.waitUntil(3_000) { exists(tag) } }
            }
        }
        compose.waitUntil(5_000) { exists(tag) }
    }

    @Test
    fun aListWithGroupsSendsEveryItemTicked() {
        open(
            mapOf(
                "/page" to field(
                    "<select class=f multiple onchange=\"document.title=[].map.call(selectedOptions,function(o){return o.value}).join(',')\">" +
                        "<optgroup label=Fruit><option value=apple>Apple<option value=pear selected>Pear</optgroup>" +
                        "<optgroup label=Greens><option value=kale>Kale</optgroup></select>",
                ),
            ),
        )
        tapFor("page-choice")
        // The groups are headings, not items.
        compose.onNodeWithText("Fruit").assertExists()
        compose.onNodeWithText("Apple").performClick()
        compose.onNodeWithText("Pear").performClick()
        compose.onNodeWithText("Kale").performClick()
        compose.onNodeWithText("OK").performClick()
        compose.waitUntil(10_000) { tab.title == "apple,kale" }
    }

    @Test
    fun aDateFieldGetsTheDayChosenInItsOwnFormat() {
        open(mapOf("/page" to field("<input class=f type=date value=2026-12-01 onchange='document.title=value'>")))
        tapFor("page-date")
        // The picker opens at the field's month.
        compose.onNode(hasText("December 15, 2026", substring = true) and hasClickAction()).performClick()
        compose.onNodeWithText("OK").performClick()
        compose.waitUntil(10_000) { tab.title == "2026-12-15" }
    }

    @Test
    fun aDateFieldsMinAndMaxLimitWhatCanBePicked() {
        open(mapOf("/page" to field("<input class=f type=date value=2026-12-10 min=2026-12-08 max=2026-12-20 onchange='document.title=value'>")))
        tapFor("page-date")
        compose.onNode(hasText("December 7, 2026", substring = true) and hasClickAction()).assertIsNotEnabled()
        compose.onNode(hasText("December 21, 2026", substring = true) and hasClickAction()).assertIsNotEnabled()
        compose.onNode(hasText("December 20, 2026", substring = true) and hasClickAction()).performClick()
        compose.onNodeWithText("OK").performClick()
        compose.waitUntil(10_000) { tab.title == "2026-12-20" }
    }

    @Test
    fun aWeekFieldOpensAtItsWeek() {
        open(mapOf("/page" to field("<input class=f type=week value=2026-W40 onchange='document.title=value'>")))
        tapFor("page-date")
        // Week 40 of 2026 starts on Monday 28 September, and the picker opens at its month, with that day chosen.
        compose.onNode(hasText("September 28, 2026", substring = true) and hasClickAction()).assertIsSelected()
        // A day of the week before is week 39. The same week again would change nothing, and the page would hear nothing.
        compose.onNode(hasText("September 23, 2026", substring = true) and hasClickAction()).performClick()
        compose.onNodeWithText("OK").performClick()
        compose.waitUntil(10_000) { tab.title == "2026-W39" }
    }

    @Test
    fun aTimeOutsideTheFieldsLimitsCantBeConfirmed() {
        open(mapOf("/page" to field("<input class=f type=time value=09:00 min=13:00 max=18:00 onchange='document.title=value'>")))
        tapFor("page-time")
        compose.onNodeWithText("OK").assertIsNotEnabled()
    }

    @Test
    fun aColorFieldGetsTheCodeTyped() {
        open(mapOf("/page" to field("<input class=f type=color value='#000000' onchange='document.title=value'>")))
        tapFor("page-color")
        compose.onNodeWithText("#000000").performTextReplacement("#1A73E8")
        compose.onNodeWithText("OK").performClick()
        compose.waitUntil(10_000) { tab.title == "#1a73e8" }
    }

    @Test
    fun leavingAPageThatAsksFirstWaitsForTheAnswer() {
        open(
            mapOf(
                "/page" to field("<input class=f onclick=\"document.title='used'\"><script>onbeforeunload=function(e){e.preventDefault();return ''}</script>"),
                "/next" to "<title>next</title>",
            ),
        )
        // A page may ask only once the person has used it.
        repeat(5) {
            if (tab.title != "used") {
                compose.waitForIdle()
                TestPages.tapPage(tab)
                runCatching { compose.waitUntil(3_000) { tab.title == "used" } }
            }
        }
        val next = server!!.url("/next")
        compose.runOnUiThread { tab.load(next) }
        compose.waitUntil(10_000) { exists("page-leave") }
        compose.onNodeWithText("Stay").performClick()
        Thread.sleep(1_000)
        assertEquals("used", tab.title)

        compose.runOnUiThread { tab.load(next) }
        compose.waitUntil(10_000) { exists("page-leave") }
        compose.onNodeWithText("Leave").performClick()
        compose.waitUntil(15_000) { tab.title == "next" }
    }

    @Test
    fun reloadingASentFormAsksBeforeSendingItAgain() {
        open(
            mapOf(
                "/page" to "<title>ready</title><form method=post action=/sent><input name=a value=1></form>",
                "/sent" to "<title>sent</title>",
            ),
        )
        TestPages.runInPage(tab, "document.forms[0].submit()")
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "sent" }
        fun sends() = server!!.requests.count { it.first == "/sent" }
        assertEquals(1, sends())

        compose.runOnUiThread { tab.reload() }
        compose.waitUntil(10_000) { exists("page-resend") }
        compose.onNodeWithText("Cancel").performClick()
        Thread.sleep(1_000)
        assertEquals(1, sends())

        compose.runOnUiThread { tab.reload() }
        compose.waitUntil(10_000) { exists("page-resend") }
        compose.onNodeWithTag("page-resend").assertExists()
        compose.onNodeWithText(InstrumentationRegistry.getInstrumentation().targetContext.getString(app.jrny.browser.R.string.resend)).performClick()
        compose.waitUntil(15_000) { sends() == 2 }
    }

    private companion object {
        val PHONE_PORTRAIT = DpSize(411.dp, 891.dp)
    }
}
