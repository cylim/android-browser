package app.jrny.browser.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.library.HistoryRange
import app.jrny.browser.BrowsingData
import app.jrny.browser.library.Visit
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.tab.ClosedTab
import app.jrny.browser.tab.TabId
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** "Recently closed" in the history, and Clear browsing data (SPEC, "Reopen closed Tab", "Clear browsing data"). */
@RunWith(AndroidJUnit4::class)
class TabsAndDataUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val closed = ClosedTab(1, ProfileId("1"), TabId(5), "https://example.com/closed", "Closed page")
    private val reopened = mutableListOf<ClosedTab>()
    private val cleared = mutableListOf<Pair<Set<BrowsingData>, HistoryRange>>()

    @Test
    fun recentlyClosedSitsAboveTheHistoryAndReopens() {
        compose.setContent {
            JrnyTheme {
                LibraryPanel(
                    panel = Panel.History,
                    library = LibraryUi(
                        visits = listOf(Visit(1, "https://example.com/seen", "Seen page", 5)),
                        recentlyClosed = listOf(closed),
                        reopenClosed = { reopened += it },
                    ),
                    profileName = "Personal",
                    onOpen = {},
                    onClose = {},
                )
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Recently closed").fetchSemanticsNodes().isNotEmpty() }
        // Recently closed has a heading, and so has the day of the visit.
        assertEquals(2, compose.onAllNodesWithTag("history-heading").fetchSemanticsNodes().size)
        compose.onNodeWithText("Seen page").assertExists()
        compose.onNodeWithText("Closed page").performClick()
        assertEquals(listOf(closed), reopened)
    }

    @Test
    fun clearBrowsingDataAsksWhatAndWarnsAboutSignOutsAndTheSharedCache() {
        compose.setContent {
            JrnyTheme {
                SettingsPanel(SettingsUi(clearBrowsingData = { chosen, range -> cleared += chosen to range }), onClose = {}, profileName = "Work")
            }
        }
        compose.onNodeWithTag("setting-clear-data").performScrollTo().performClick()
        compose.onNodeWithText("Clear browsing data of Work?").assertExists()
        // Cached files are checked at first, and the engine clears them for every Profile.
        compose.onNodeWithText("Cached images and files are cleared in every Profile.").assertExists()
        compose.onNodeWithTag("clear-cookies-warning").assertDoesNotExist()
        // History is checked at first: it says what the open pages lose as they load again.
        compose.onNodeWithTag("clear-history-pages-note").performScrollTo().assertTextContains("without their Back and Forward pages", substring = true)
        compose.onNodeWithTag("clear-History").performScrollTo().performClick()
        compose.onNodeWithTag("clear-history-pages-note").assertDoesNotExist()
        compose.onNodeWithTag("clear-History").performScrollTo().performClick()
        compose.onNodeWithTag("clear-Cookies").performScrollTo().performClick()
        compose.onNodeWithTag("clear-cookies-warning").assertExists()
        // From all time at first. With a shorter time, it says what the time leaves out.
        compose.onNodeWithTag("clear-range-note").assertDoesNotExist()
        // The boxes above scrolled the dialog down: on a shorter screen the times are out of view.
        compose.onNodeWithTag("range-LastHour").performScrollTo().performClick()
        compose.onNodeWithText("The time applies only to history, recently closed Tabs and the list of downloads. The engine clears the rest from all time.").performScrollTo().assertExists()
        compose.onNodeWithTag("clear-Downloads").performScrollTo().assertTextContains("stay on the device", substring = true).performClick()
        compose.onNodeWithTag("confirm-clear-data").performClick()
        assertEquals(listOf(setOf(BrowsingData.History, BrowsingData.Cache, BrowsingData.Cookies, BrowsingData.Downloads) to HistoryRange.LastHour), cleared)
    }
}
