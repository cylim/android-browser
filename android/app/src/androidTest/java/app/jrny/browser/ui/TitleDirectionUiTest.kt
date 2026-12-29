package app.jrny.browser.ui

import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.then
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.library.Bookmark
import app.jrny.browser.library.Visit
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * In a right-to-left window a title keeps its own direction: "/v/p1" doesn't read "v/p1/", and an
 * Arabic title still reads right to left.
 */
@RunWith(AndroidJUnit4::class)
class TitleDirectionUiTest {
    @get:Rule
    val compose = createComposeRule()

    private fun direction(text: String): ResolvedTextDirection {
        val node = compose.onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.single().getParagraphDirection(0)
    }

    private fun panel(panel: Panel, library: LibraryUi) {
        compose.setContent {
            // As an Arabic device has it: the window's direction comes from its language.
            DeviceConfigurationOverride(DeviceConfigurationOverride.Locales(LocaleList("ar"))) {
                JrnyTheme {
                    assertEquals(LayoutDirection.Rtl, LocalLayoutDirection.current)
                    LibraryPanel(panel = panel, library = library, profileName = "Personal", onOpen = {}, onClose = {}, pins = PinsUi())
                }
            }
        }
    }

    @Test
    fun aHistoryTitleKeepsItsOwnDirection() {
        panel(Panel.History, LibraryUi(visits = listOf(Visit(1, "https://example.com/v/p1", "/v/p1", visitedAt = 2), Visit(2, "https://example.com/ar", "صفحة عربية", visitedAt = 1))))
        assertEquals(ResolvedTextDirection.Ltr, direction("/v/p1"))
        assertEquals(ResolvedTextDirection.Rtl, direction("صفحة عربية"))
    }

    @Test
    fun aBookmarkTitleKeepsItsOwnDirection() {
        panel(Panel.Bookmarks, LibraryUi(bookmarks = listOf(Bookmark(1, "https://example.com/v/p1", "/v/p1"))))
        assertEquals(ResolvedTextDirection.Ltr, direction("/v/p1"))
    }

    @Test
    fun aTabTitleKeepsItsOwnDirectionInTheTabOverview() {
        val tab = compose.runOnUiThread { app.jrny.browser.tab.Tab(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext, app.jrny.browser.profile.WebProfile.of(app.jrny.browser.profile.ProfileId("test-title-direction"))) }
        try {
            val page = TestTabs.tab(1, "/v/p1", "http://127.0.0.1/v/p1", selected = true)
            val other = TestTabs.tab(2, "/v/p2", "http://127.0.0.1/v/p2")
            compose.setContent {
                DeviceConfigurationOverride(DeviceConfigurationOverride.Locales(LocaleList("ar")) then DeviceConfigurationOverride.ForcedSize(androidx.compose.ui.unit.DpSize(411.dp, 891.dp))) {
                    JrnyTheme { BrowserWindow(tab, TestTabs.ui(listOf(page, other)), TestProfiles.ui()) }
                }
            }
            compose.onNodeWithTag("tab-count").performClick()
            compose.waitForIdle()
            assertEquals(ResolvedTextDirection.Ltr, direction("/v/p2"))
        } finally {
            compose.runOnUiThread { tab.destroy() }
        }
    }
}
