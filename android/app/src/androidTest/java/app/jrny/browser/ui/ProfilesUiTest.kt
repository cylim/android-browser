package app.jrny.browser.ui

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertHasClickAction

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.then
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.titled
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.profile.ProfileIcon
import app.jrny.browser.profile.ProfileLook
import app.jrny.browser.profile.ProfileTint
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.Tab
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.assert
import androidx.compose.ui.semantics.SemanticsProperties
import org.junit.runner.RunWith

/** Switching, creating and editing Profiles in both layouts, without a database. */
@RunWith(AndroidJUnit4::class)
class ProfilesUiTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var tab: Tab
    private val switched = mutableListOf<Profile>()
    private val edited = mutableListOf<Profile?>()
    private val reordered = mutableListOf<List<Profile>>()

    @Before
    fun createTab() {
        compose.runOnUiThread {
            tab = Tab(InstrumentationRegistry.getInstrumentation().targetContext, WebProfile.of(ProfileId("test-profiles-ui")))
            tab.load(titled("one"))
        }
        compose.waitUntil(15_000) { !tab.isLoading && tab.title == "one navigate" }
    }

    @After
    fun destroyTab() {
        if (::tab.isInitialized) compose.runOnUiThread { tab.destroy() }
    }

    private fun show(size: DpSize, active: Profile = TestProfiles.personal) = compose.setContent {
        DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
            JrnyTheme { BrowserWindow(tab, TestTabs.ui(), TestProfiles.ui(active = active, switched = switched, edited = edited, reordered = reordered)) }
        }
    }

    @Test
    fun theSidebarSwitcherListsTheProfilesAndSwitches() {
        show(TABLET_LANDSCAPE)
        compose.onNodeWithTag("profile-switcher").assertExists()
        compose.onNodeWithText("Personal").assertExists()
        compose.onNodeWithTag("profile-switcher").performClick()
        compose.onNodeWithTag("profile-row-test-1").assertIsSelected()
        compose.onNodeWithTag("profile-row-test-2").performClick()
        assertEquals(listOf(TestProfiles.work), switched)
        compose.onNodeWithTag("profile-list").assertDoesNotExist()
    }

    @Test
    fun aProfileMovesUpFromItsRowsMenuInEitherLayout() {
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("profile-avatar").performClick()
        compose.onNodeWithTag("profile-row-test-2").performTouchInput { longClick() }
        compose.onNodeWithTag("profile-down").assertDoesNotExist()
        compose.onNodeWithTag("profile-up").performClick()
        assertEquals(listOf(listOf(TestProfiles.work, TestProfiles.personal)), reordered)
        // Choosing it from the menu switched nothing.
        assertEquals(emptyList<Profile>(), switched)
    }

    @Test
    fun aProfileOpensInANewWindowFromItsRowsMenuAndTheOtherWindowsProfileSaysWhereItIs() {
        val opened = mutableListOf<Profile>()
        var elsewhere by mutableStateOf<ProfileId?>(null)
        val bank = Profile(ProfileId("test-3"), "Bank", ProfileColor.Green, ProfileIcon.Person)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(TABLET_LANDSCAPE)) {
                JrnyTheme {
                    val profiles = TestProfiles.ui(all = listOf(TestProfiles.personal, TestProfiles.work, bank), switched = switched)
                    BrowserWindow(tab, TestTabs.ui(), ProfilesUi(profiles.all, profiles.active, 0, profiles.switchTo, profiles.edit, elsewhere = elsewhere, openInWindow = { opened += it }))
                }
            }
        }
        compose.onNodeWithTag("profile-switcher").performClick()
        // The row under "New Profile" names the first other Profile, which it opens, as Ctrl+N does.
        compose.onNodeWithTag("profile-new-window").assert(androidx.compose.ui.test.hasText("Work"))
        compose.onNodeWithTag("profile-row-test-2").performTouchInput { longClick() }
        compose.onNodeWithTag("profile-open-window").assertTextEquals("Open in new window").performClick()
        assertEquals(listOf(TestProfiles.work), opened)
        compose.onNodeWithTag("profile-switcher").performClick()
        compose.onNodeWithTag("profile-new-window").performClick()
        assertEquals(listOf(TestProfiles.work, TestProfiles.work), opened)
        opened.removeAt(1)
        assertEquals(emptyList<Profile>(), switched)

        // Work now shows in the other window: its row says so, and the Bank's item opens it there.
        elsewhere = TestProfiles.work.id
        compose.onNodeWithTag("profile-switcher").performClick()
        compose.onNodeWithTag("profile-elsewhere-test-2", useUnmergedTree = true).assertTextEquals("In the other window")
        // Neither the shown Profile's row nor the other window's has the item.
        compose.onNodeWithTag("profile-row-test-1").performTouchInput { longClick() }
        compose.onNodeWithTag("profile-down").assertExists()
        compose.onNodeWithTag("profile-open-window").assertDoesNotExist()
        compose.onNodeWithTag("profile-down").performClick()
        compose.onNodeWithTag("profile-row-test-2").performTouchInput { longClick() }
        compose.onNodeWithTag("profile-up").assertExists()
        compose.onNodeWithTag("profile-open-window").assertDoesNotExist()
        compose.onNodeWithTag("profile-up").performClick()
        compose.onNodeWithTag("profile-row-test-3").performTouchInput { longClick() }
        compose.onNodeWithTag("profile-open-window").assertTextEquals("Open in the other window").performClick()
        assertEquals(listOf(TestProfiles.work, bank), opened)
    }

    @Test
    fun aPersonWithOneProfileOpensItInANewWindowFromItsRowsMenu() {
        val opened = mutableListOf<Profile>()
        var elsewhere by mutableStateOf<ProfileId?>(null)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(TABLET_LANDSCAPE)) {
                JrnyTheme {
                    val profiles = TestProfiles.ui(all = listOf(TestProfiles.personal), switched = switched)
                    BrowserWindow(tab, TestTabs.ui(), ProfilesUi(profiles.all, profiles.active, 0, profiles.switchTo, profiles.edit, elsewhere = elsewhere, openInWindow = { opened += it }))
                }
            }
        }
        compose.onNodeWithTag("profile-switcher").performClick()
        // Shown without a hold too, under "New Profile", with the Profile it opens.
        compose.onNodeWithTag("profile-new-window").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithTag("profile-new-window").performClick()
        assertEquals(listOf(TestProfiles.personal), opened)
        compose.onNodeWithTag("profile-switcher").performClick()
        compose.onNodeWithTag("profile-row-test-1").performTouchInput { longClick() }
        compose.onNodeWithTag("profile-open-window").assertTextEquals("Open in new window").performClick()
        assertEquals(listOf(TestProfiles.personal, TestProfiles.personal), opened)
        assertEquals(emptyList<Profile>(), switched)

        // Both windows show it now: its row says the other window has it too, whose Tabs are
        // listed only there, and its item brings that window to the front. The row under
        // "New Profile" goes, as no third window opens.
        elsewhere = TestProfiles.personal.id
        compose.onNodeWithTag("profile-switcher").performClick()
        compose.onNodeWithTag("profile-elsewhere-test-1", useUnmergedTree = true).assertTextEquals("In the other window")
        compose.onNodeWithTag("profile-new-window").assertDoesNotExist()
        compose.onNodeWithTag("profile-row-test-1").performTouchInput { longClick() }
        compose.onNodeWithTag("profile-open-window").assertTextEquals("Open in the other window").performClick()
        assertEquals(listOf(TestProfiles.personal, TestProfiles.personal, TestProfiles.personal), opened)
    }

    /** Once the other window is off the screen, Work's row says where it is without pointing at a window the person can't see. */
    @Test
    fun theOtherWindowsProfileSaysItsWindowIsOffTheScreenAndBackClosesTheMenu() {
        var onScreen by mutableStateOf(true)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(TABLET_LANDSCAPE)) {
                JrnyTheme {
                    val profiles = TestProfiles.ui(switched = switched)
                    BrowserWindow(tab, TestTabs.ui(), ProfilesUi(profiles.all, profiles.active, 0, profiles.switchTo, profiles.edit, elsewhere = TestProfiles.work.id, elsewhereOnScreen = onScreen))
                }
            }
        }
        compose.onNodeWithTag("profile-switcher").performClick()
        compose.onNodeWithTag("profile-elsewhere-test-2", useUnmergedTree = true).assertTextEquals("In the other window")
        onScreen = false
        compose.onNodeWithTag("profile-elsewhere-test-2", useUnmergedTree = true).assertTextEquals("In a window that isn't on screen")
        // Back closes the menu, as a tap beside it does.
        androidx.test.espresso.Espresso.pressBack()
        compose.onNodeWithTag("profile-list").assertDoesNotExist()
        assertEquals(emptyList<Profile>(), switched)
    }

    @Test
    fun theRailsAvatarOpensTheSameMenu() {
        show(TABLET_LANDSCAPE)
        compose.onNodeWithContentDescription("Hide sidebar").performClick()
        compose.onNodeWithTag("sidebar-rail").assertExists()
        compose.onNodeWithTag("profile-avatar").performClick()
        compose.onNodeWithTag("profile-row-test-2").performClick()
        assertEquals(listOf(TestProfiles.work), switched)
    }

    @Test
    fun theBottomBarsAvatarOpensTheProfileSheet() {
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("profile-avatar").performClick()
        compose.onNodeWithTag("profile-sheet").assertExists()
        compose.onNodeWithTag("profile-row-test-2").performClick()
        assertEquals(listOf(TestProfiles.work), switched)
    }

    @Test
    fun theProfileSheetOutlivesARebuiltWindow() {
        val restore = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        restore.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(PHONE_PORTRAIT)) {
                JrnyTheme { BrowserWindow(tab, TestTabs.ui(), TestProfiles.ui(switched = switched)) }
            }
        }
        compose.onNodeWithTag("profile-avatar").performClick()
        compose.onNodeWithTag("profile-sheet").assertExists()
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("profile-list").assertExists()
    }

    @Test
    fun newProfileAndEditOpenTheEditor() {
        show(PHONE_PORTRAIT)
        compose.onNodeWithTag("profile-avatar").performClick()
        compose.onNodeWithTag("new-profile").performClick()
        compose.onNodeWithTag("profile-avatar").performClick()
        compose.onNodeWithContentDescription("Edit Work").performClick()
        assertEquals(listOf(null, TestProfiles.work), edited)
    }

    @Test
    fun swipingAcrossTheTabAreaSwitchesProfiles() {
        show(TABLET_LANDSCAPE)
        compose.onNodeWithTag("sidebar-tabs").performTouchInput { swipeLeft() }
        assertEquals(listOf(TestProfiles.work), switched)
    }

    @Test
    fun swipingPastTheEndDoesNothing() {
        show(TABLET_LANDSCAPE)
        compose.onNodeWithTag("sidebar-tabs").performTouchInput { swipeRight() }
        assertEquals(emptyList<Profile>(), switched)
    }

    @Test
    fun theEditorsButtonsStayAboveTheKeyboard() {
        compose.setContent {
            JrnyTheme {
                ProfileEditorDialog(null, canDelete = false, onSave = { _, _, _ -> }, onDelete = {}, onDismiss = {})
            }
        }
        // Typing a name brings up the keyboard, which on a landscape tablet takes half the screen.
        compose.onNodeWithTag("profile-name-field").performClick()
        compose.waitForIdle()
        val button = compose.onNodeWithTag("save-profile").fetchSemanticsNode()
        val window = (button.root as ViewRootForTest).view.rootView
        var keyboard = 0
        // Not every test device shows a keyboard. Where one shows, give it time to come up.
        runCatching {
            compose.waitUntil(3_000) {
                keyboard = ViewCompat.getRootWindowInsets(window)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
                keyboard > 0
            }
        }
        assumeTrue("no on-screen keyboard on this device", keyboard > 0)

        // The keyboard slides in, and the dialog follows it up.
        fun createEndsAt() = compose.onNodeWithTag("save-profile").fetchSemanticsNode().boundsInWindow.bottom
        fun keyboardStartsAt() = window.height - (ViewCompat.getRootWindowInsets(window)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0)
        runCatching { compose.waitUntil(5_000) { createEndsAt() <= keyboardStartsAt() } }
        assertTrue("Create ends at ${createEndsAt()}, the keyboard starts at ${keyboardStartsAt()}", createEndsAt() <= keyboardStartsAt())
        // The dialog made room without giving up what matters: the button and the name being
        // typed are both still on screen, inside the window.
        compose.onNodeWithTag("save-profile").assertIsDisplayed()
        compose.onNodeWithTag("profile-name-field").assertIsDisplayed()
        assertTrue(compose.onNodeWithTag("profile-name-field").fetchSemanticsNode().boundsInWindow.top >= 0f)
        // And it didn't collapse: counting the keyboard's height twice would leave it no room at all.
        val dialog = compose.onNodeWithTag("profile-editor").fetchSemanticsNode().boundsInWindow
        assertTrue("the dialog is only ${dialog.height}px tall", dialog.height >= 160 * window.resources.displayMetrics.density)
    }

    /**
     * Taps [tag], scrolled to first when it is in the dialog's scrolling part, once it has stopped
     * moving. Typing opens the keyboard, and the dialog moves to make room for it; a tap sent
     * meanwhile lands where the button was.
     */
    private fun clickWhenStill(tag: String, scroll: Boolean = false) {
        val node = compose.onNodeWithTag(tag)
        if (scroll) node.performScrollTo()
        var last = node.fetchSemanticsNode().boundsInWindow
        compose.waitUntil(5_000) {
            Thread.sleep(150)
            val now = node.fetchSemanticsNode().boundsInWindow
            (now == last).also { last = now }
        }
        node.performClick()
    }

    @Test
    fun theEditorCreatesAProfileWithItsNameColorAndIcon() {
        var saved: Pair<String, ProfileLook>? = null
        compose.setContent {
            JrnyTheme {
                ProfileEditorDialog(null, canDelete = false, onSave = { name, look, _ -> saved = name to look }, onDelete = {}, onDismiss = {})
            }
        }
        compose.onNodeWithTag("save-profile").assertIsNotEnabled()
        // A new Profile says what it keeps apart, and that sites can still link the two.
        compose.onNodeWithTag("new-profile-linkable").assertTextContains("one device and one network", substring = true)
        // Each choice is named in words, not by its name in the code, and is a 48dp target.
        compose.onNodeWithTag("icon-Favorite").assertContentDescriptionEquals("Icon: Heart").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("icon-ShoppingCart").assertContentDescriptionEquals("Icon: Shopping cart")
        compose.onNodeWithTag("color-Slate").assertContentDescriptionEquals("Color: Slate")
        // A screen reader hears the colors, the icons and the emoji each as one group, with each choice's place in it.
        listOf("color-Slate", "icon-Star").forEach { tag ->
            compose.onNodeWithTag(tag).onParent().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
        }
        // The look first: typing opens the keyboard, and the dialog moves to make room for it.
        compose.onNodeWithTag("color-Amber").performScrollTo().performClick()
        compose.onNodeWithTag("icon-Star").performScrollTo().performClick()
        compose.onNodeWithTag("profile-name-field").performTextReplacement("  School ")
        compose.onNodeWithTag("save-profile").assertIsEnabled()
        clickWhenStill("save-profile")
        assertEquals("School" to ProfileLook(ProfileColor.Amber, ProfileIcon.Star), saved)
    }

    /**
     * On a phone the editor's choices go on below the dialog's fold: a line over the buttons says
     * so until the last switch is in view, and a line under the title once the top has scrolled away.
     */
    @Test
    fun aLineShowsWhereTheEditorsChoicesGoOnPastItsEdge() {
        compose.setContent {
            JrnyTheme {
                ProfileEditorDialog(null, canDelete = false, onSave = { _, _, _ -> }, onDelete = {}, onDismiss = {})
            }
        }
        compose.onNodeWithTag("profile-editor-above").assertDoesNotExist()
        // A tablet has room for every choice at once: no line is needed there.
        if (compose.onAllNodesWithTag("profile-editor-more").fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithTag("profile-lock").assertIsDisplayed()
            return
        }
        compose.onNodeWithTag("profile-lock").assertIsNotDisplayed()
        compose.onNodeWithTag("profile-clear-on-close").performScrollTo()
        compose.waitForIdle()
        compose.onNodeWithTag("profile-editor-more").assertDoesNotExist()
        compose.onNodeWithTag("profile-editor-above").assertIsDisplayed()
    }

    /** The avatar's icons and emoji come right under the name, so a phone shows them without scrolling. */
    @Test
    fun theEditorShowsTheEmojiWithoutScrolling() {
        compose.setContent {
            JrnyTheme {
                ProfileEditorDialog(null, canDelete = false, onSave = { _, _, _ -> }, onDelete = {}, onDismiss = {})
            }
        }
        // This checks the editor without the keyboard. Once on Android 12 the name field got the
        // keyboard without a tap, and a Pixel 5 then has no room for the emoji row above it.
        compose.waitForIdle()
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("icon-Person").assertIsDisplayed()
        compose.onNodeWithTag("emoji-🏠").assertIsDisplayed()
        // Unclipped: the colors may be below the fold, where the clipped bounds are empty.
        val icon = compose.onNodeWithTag("icon-Person").getUnclippedBoundsInRoot().top
        val emoji = compose.onNodeWithTag("emoji-🏠").getUnclippedBoundsInRoot().top
        val color = compose.onNodeWithTag("color-Blue").getUnclippedBoundsInRoot().top
        assertTrue("icons at $icon, then emoji at $emoji, then colors at $color", icon < emoji && emoji < color)
        compose.assertSpokenInOrder("Name", "Icon", "Emoji", "Or type any emoji", "Color", "Lock")
    }

    @Test
    fun clearWhenOkapiClosesIsOffAtFirstAndWarnsOfTheSignOutOnceOn() {
        var saved: ProfileSwitches? = null
        compose.setContent {
            JrnyTheme {
                ProfileEditorDialog(TestProfiles.work, canDelete = true, onSave = { _, _, switches -> saved = switches }, onDelete = {}, onDismiss = {})
            }
        }
        compose.onNodeWithTag("profile-clear-on-close").performScrollTo().assertIsOff()
        compose.onNodeWithTag("profile-clear-on-close-warning", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("profile-clear-on-close").performClick().assertIsOn()
        compose.onNodeWithText("Each time, you'll be signed out of every site in this Profile.", useUnmergedTree = true).assertExists()
        clickWhenStill("save-profile")
        assertEquals(ProfileSwitches(locked = false, clearOnClose = true), saved)
    }

    @Test
    fun theStrengthsShowTheirWholeNamesAtTwiceTheFontSizeInEveryLanguage() {
        var language by mutableStateOf("en")
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.FontScale(2f) then DeviceConfigurationOverride.Locales(androidx.compose.ui.text.intl.LocaleList(language)),
            ) {
                JrnyTheme {
                    ProfileEditorDialog(TestProfiles.work, canDelete = true, onSave = { _, _, _ -> }, onDelete = {}, onDismiss = {})
                }
            }
        }
        val cut = mutableListOf<String>()
        for (each in listOf("en", "ar", "de", "es", "fr", "hi", "id", "it", "ja", "ko", "nl", "pl", "pt-BR", "ru", "tr", "vi", "zh-CN", "zh-TW")) {
            compose.runOnIdle { language = each }
            compose.waitForIdle()
            compose.onNodeWithTag("tint-Medium").performScrollTo()
            val heights = ProfileTint.entries.map { tint ->
                val chip = compose.onNodeWithTag("tint-${tint.name}").fetchSemanticsNode()
                val text = compose.onNode(hasAnyAncestor(hasTestTag("tint-${tint.name}")) and hasTextLayout(), useUnmergedTree = true).fetchSemanticsNode()
                val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                text.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
                val layout = results.single()
                val inside = chip.boundsInRoot.contains(text.boundsInRoot.topLeft) && chip.boundsInRoot.contains(text.boundsInRoot.bottomRight - androidx.compose.ui.geometry.Offset(1f, 1f))
                // Its longest word fits inside the chip's padding, and no line ends in an ellipsis.
                val room = chip.boundsInRoot.width - with(compose.density) { 16.dp.toPx() }
                val longestWord = layout.multiParagraph.intrinsics.minIntrinsicWidth
                if (longestWord > room || (0 until layout.lineCount).any(layout::isLineEllipsized) || !inside) {
                    cut += "$each ${tint.name}: a word needs ${longestWord.toInt()} px, has ${room.toInt()}"
                }
                chip.boundsInRoot.height
            }
            // The three grow alike.
            if (heights.toSet().size != 1) cut += "$each heights $heights"
        }
        assertTrue("cut off: $cut", cut.isEmpty())
    }

    private fun hasTextLayout() = androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult)

    @Test
    fun theEditorSetsAnEmojiAndHowStronglyTheColorShows() {
        var saved: Pair<String, ProfileLook>? = null
        compose.setContent {
            JrnyTheme {
                ProfileEditorDialog(TestProfiles.work, canDelete = true, onSave = { name, look, _ -> saved = name to look }, onDelete = {}, onDismiss = {})
            }
        }
        // Made already: the editor doesn't say again what a new Profile does.
        compose.onNodeWithTag("new-profile-linkable").assertDoesNotExist()
        // As it is: its icon, and the middle strength.
        compose.onNodeWithTag("icon-Build").performScrollTo().assertIsSelected()
        compose.onNodeWithTag("tint-Medium").performScrollTo().assertIsSelected()

        compose.onNodeWithTag("tint-Strong").performClick()
        compose.onNodeWithTag("emoji-🚀").performScrollTo().performClick()
        compose.onNodeWithTag("emoji-🚀").assertIsSelected()
        // An emoji takes the icon's place, so no icon is the chosen one.
        compose.onNodeWithTag("icon-Build").performScrollTo().assertIsNotSelected()
        compose.onNodeWithTag("save-profile").performClick()
        assertEquals("Work" to ProfileLook(ProfileColor.Teal, ProfileIcon.Build, "🚀", ProfileTint.Strong), saved)

        // Any emoji can be typed. Only the first counts, and plain text is not one.
        compose.onNodeWithTag("profile-emoji-field").performScrollTo().performTextReplacement("🦊🐻")
        compose.onNodeWithTag("emoji-🚀").performScrollTo().assertIsNotSelected()
        clickWhenStill("save-profile")
        assertEquals("🦊", saved?.second?.emoji)
        compose.onNodeWithTag("profile-emoji-field").performScrollTo().performTextReplacement("fox")
        compose.onNodeWithText("That isn't an emoji.", substring = true).assertExists()
        clickWhenStill("save-profile")
        assertEquals("🦊", saved?.second?.emoji)

        // Choosing an icon gives the emoji up, and clears what was typed for one.
        clickWhenStill("icon-Star", scroll = true)
        clickWhenStill("save-profile")
        assertEquals("Work" to ProfileLook(ProfileColor.Teal, ProfileIcon.Star, null, ProfileTint.Strong), saved)
    }

    @Test
    fun deletingAsksFirstAndTheLastProfileCantBeDeleted() {
        var deleted = 0
        var canDelete by mutableStateOf(false)
        compose.setContent {
            JrnyTheme {
                ProfileEditorDialog(TestProfiles.work, canDelete = canDelete, onSave = { _, _, _ -> }, onDelete = { deleted++ }, onDismiss = {})
            }
        }
        compose.onNodeWithTag("delete-profile").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("The last Profile can't be deleted.").assertExists()

        canDelete = true
        compose.onNodeWithTag("delete-profile").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithText("Delete Work?").assertExists()
        // It names what goes with the Profile, beyond its Accounts and Tabs.
        compose.onNodeWithText("bookmarks and Folders, history, reading list, list of downloads, Site Rules and Site settings", substring = true).assertExists()
        assertEquals(0, deleted)
        compose.onNodeWithTag("confirm-delete").performClick()
        assertEquals(1, deleted)
    }

    private companion object {
        val PHONE_PORTRAIT = DpSize(411.dp, 891.dp)
        val TABLET_LANDSCAPE = DpSize(1280.dp, 800.dp)
    }
}
