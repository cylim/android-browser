package app.jrny.browser.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.R
import app.jrny.browser.library.AddressChange
import app.jrny.browser.library.Bookmark
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What is typed into a dialog outlives a window Android rebuilds only while [LocalKeepDrafts]
 * allows: never for a locked Profile or while a Private Tab shows, as Android holds it outside
 * the app (SPEC, "Profiles"). Checked on the typed text itself, not on whether a dialog shows.
 */
@RunWith(AndroidJUnit4::class)
class DialogDraftsUiTest {
    @get:Rule
    val compose = createComposeRule()

    private fun nameAfterRebuild(keep: Boolean) {
        val restore = StateRestorationTester(compose)
        restore.setContent {
            CompositionLocalProvider(LocalKeepDrafts provides keep) {
                JrnyTheme { NameDialog(R.string.new_folder, R.string.folder_name, "", R.string.create, 60, onConfirm = {}, onDismiss = {}) }
            }
        }
        compose.onNodeWithTag("name-field").performTextReplacement("Research")
        restore.emulateSavedInstanceStateRestore()
    }

    private fun addressAfterRebuild(keep: Boolean) {
        val restore = StateRestorationTester(compose)
        val bookmark = Bookmark(1, "https://docs.example.com/", "Docs")
        restore.setContent {
            CompositionLocalProvider(LocalKeepDrafts provides keep) {
                JrnyTheme { BookmarkAddressDialog(bookmark, setAddress = { _, _ -> AddressChange.Done }, onDone = {}) }
            }
        }
        compose.onNodeWithTag("address-field").performTextReplacement("https://private.example.com/secret")
        restore.emulateSavedInstanceStateRestore()
    }

    @Test
    fun aFolderNameIsKeptOnlyWhereDraftsMayBe() {
        nameAfterRebuild(keep = true)
        compose.onNodeWithTag("name-field").assertTextContains("Research")
    }

    @Test
    fun aFolderNameTypedWhereDraftsMayNotBeIsGoneAfterARebuild() {
        nameAfterRebuild(keep = false)
        compose.onNodeWithTag("name-field").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
    }

    @Test
    fun aBookmarkAddressIsKeptOnlyWhereDraftsMayBe() {
        addressAfterRebuild(keep = true)
        compose.onNodeWithTag("address-field").assertTextContains("https://private.example.com/secret")
    }

    @Test
    fun aBookmarkAddressTypedWhereDraftsMayNotBeIsGoneAfterARebuild() {
        addressAfterRebuild(keep = false)
        compose.onNodeWithTag("address-field").assertTextContains("https://docs.example.com/")
    }
}
