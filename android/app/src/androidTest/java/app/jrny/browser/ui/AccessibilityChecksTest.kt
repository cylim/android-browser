package app.jrny.browser.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.titled
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.settings.Settings
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.theme.JrnyTheme
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityViewCheckResult
import com.google.android.apps.common.testing.accessibility.framework.checks.TouchTargetSizeCheck
import com.google.android.apps.common.testing.accessibility.framework.integrations.espresso.AccessibilityValidator
import org.hamcrest.Description
import org.hamcrest.TypeSafeMatcher
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Google's Accessibility Test Framework checks the browser's screens at normal and 200% text:
 * touch targets, labels, contrast and the rest it knows. Each screen is checked as it shows: the
 * window with a page, the page menu, Settings, History, Bookmarks and Downloads. A failure names
 * the view and what is wrong with it.
 *
 * The window takes the device's own size, since the checks measure the screen's real pixels: a
 * forced size would scale them. Run it on the phone for the Bottom Bar layout and on the tablet
 * for the Sidebar layout. Compose runs the checks on Android 14 and later.
 */
@SdkSuppress(minSdkVersion = 34)
@RunWith(AndroidJUnit4::class)
class AccessibilityChecksTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var tab: Tab
    private var settings by mutableStateOf(Settings())
    private var grid by mutableStateOf(false)

    /** Ten Tabs, so the Tab Overview's list and grid have rows and cards to check. */
    private val tenTabs = (1L..10L).map { TestTabs.tab(it, "Page $it", "https://site$it.example.com/", selected = it == 1L) }

    /**
     * The whole touch areas of the controls that show only in part, cut by the edge of what
     * scrolls: the checks measure what shows, so they would take it for a small target. It is
     * checked whole once it scrolls into view. An area is the control's size, widened to 48dp
     * where Material widens the touch target of a control at least 40dp in size.
     */
    private var cut: List<androidx.compose.ui.geometry.Rect> = emptyList()

    private val cutByScrolling = object : TypeSafeMatcher<AccessibilityViewCheckResult>() {
        override fun describeTo(description: Description) {
            description.appendText("a touch target cut by the edge of what scrolls")
        }

        override fun matchesSafely(result: AccessibilityViewCheckResult): Boolean {
            val bounds = result.element?.boundsInScreen ?: return false
            return result.sourceCheckClass == TouchTargetSizeCheck::class.java && cut.any {
                it.left - 2 <= bounds.left && it.top - 2 <= bounds.top && bounds.right <= it.right + 2 && bounds.bottom <= it.bottom + 2
            }
        }
    }

    @Before
    fun createTab() {
        compose.enableAccessibilityChecks(AccessibilityValidator().setRunChecksFromRootView(true).setSuppressingResultMatcher(cutByScrolling))
        compose.runOnUiThread {
            tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-accessibility")))
            // With a page, so the address field doesn't take focus and open the keyboard by itself.
            tab.load(titled("start"))
        }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "start navigate" }
    }

    @After
    fun destroyTab() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
    }

    private fun show(fontScale: Float) = compose.setContent {
        DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(fontScale)) {
            JrnyTheme(settings.theme) {
                BrowserWindow(
                    tab,
                    TestTabs.ui(tenTabs, grid = grid, setGrid = { grid = it }),
                    TestProfiles.ui(),
                    settings = SettingsUi(settings, update = { change -> settings = change(settings) }, version = "1.2.3"),
                )
            }
        }
    }

    /** Checks what is on screen, which [screen] names in a failure. */
    private fun check(screen: String) {
        compose.waitForIdle()
        // The test's window fills the screen, so its coordinates are the screen's.
        val density = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        cut = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes()
            .filter { it.size.height > it.boundsInWindow.height + 1 || it.size.width > it.boundsInWindow.width + 1 }
            .map {
                val whole = androidx.compose.ui.geometry.Rect(it.positionInWindow, it.size.toSize())
                if (whole.minDimension < 40 * density) whole else whole.inflate(maxOf(0f, (48 * density - whole.minDimension) / 2))
            }
        try {
            compose.onRoot().tryPerformAccessibilityChecks()
        } catch (e: Throwable) {
            throw AssertionError("On $screen: ${e.message}", e)
        }
    }

    /** Checks the window, the Tab Overview's list, grid and selection where the layout has one, then the page menu and each panel it leads to. */
    private fun walk(fontScale: Float) {
        show(fontScale)
        check("the window")
        if (compose.onAllNodes(androidx.compose.ui.test.hasTestTag("tab-count")).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithTag("tab-count").performClick()
            check("the Tab Overview")
            compose.onNodeWithTag("overview-menu").performClick()
            check("the Tab Overview's menu")
            compose.onNodeWithTag("select-tabs").performClick()
            check("the Tab Overview, selecting")
            compose.onNodeWithTag("end-selection").performClick()
            compose.onNodeWithTag("tab-grid-toggle").performClick()
            check("the Tab Overview's grid")
            compose.onNodeWithTag("tab-card-2").performTouchInput { longClick() }
            check("a grid card's menu")
            Espresso.pressBack()
            compose.onNodeWithTag("tab-grid-toggle").performClick()
            compose.onNodeWithTag("close-overview").performClick()
            compose.waitForIdle()
        } else {
            compose.onNodeWithTag("tab-row-2").performTouchInput { longClick() }
            compose.onNodeWithTag("tab-select").performClick()
            check("the Sidebar, selecting")
            compose.onNodeWithTag("end-selection").performClick()
        }
        for ((item, panel) in listOf("menu-settings" to "Settings", "menu-history" to "History", "menu-bookmarks" to "Bookmarks", "menu-downloads" to "Downloads")) {
            compose.onNodeWithTag("page-menu").performClick()
            check("the page menu")
            compose.onNodeWithTag(item).performScrollTo().performClick()
            compose.onNodeWithTag("panel-$panel").assertExists()
            check(panel)
            // The checks see only what is on screen, so the panel scrolls through, a screen at a time.
            repeat(SCROLLS) { step ->
                compose.onNodeWithTag("panel-$panel").performTouchInput { swipeUp() }
                check("$panel, scrolled ${step + 1} times")
            }
            Espresso.pressBack()
            compose.waitForIdle()
        }
    }

    @Test
    fun theScreensPassTheChecks() = walk(1f)

    @Test
    fun theScreensPassTheChecksAt200PercentText() = walk(2f)

    private companion object {
        /** Enough to reach the end of Settings at 200% text on a phone. */
        const val SCROLLS = 12
    }
}
