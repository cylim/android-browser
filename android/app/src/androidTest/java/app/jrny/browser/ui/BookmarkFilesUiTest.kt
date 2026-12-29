package app.jrny.browser.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.jrny.browser.backup.BackupFailure
import app.jrny.browser.backup.BackupStep
import app.jrny.browser.backup.BookmarkSummary
import app.jrny.browser.ui.theme.JrnyTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The dialogs of a bookmark file (SPEC, "Bookmark files"): what an import adds, its "Undo", and its failures. */
@RunWith(AndroidJUnit4::class)
class BookmarkFilesUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val asked = mutableListOf<String>()
    private var step: BackupStep? by mutableStateOf(null)

    private fun show(shown: BackupStep) {
        step = shown
        compose.setContent {
            JrnyTheme {
                BackupStepDialog(
                    BackupUi(
                        step = step,
                        importBookmarks = { inFolder -> asked += if (inFolder) "import in folder" else "import" },
                        undoBookmarks = { asked += "undo" },
                        dismiss = { step = null },
                    ),
                )
            }
        }
    }

    @Test
    fun theDialogSaysWhatComesIntoWhichProfileAndWhatIsLeftOutBeforeAnythingChanges() {
        show(BackupStep.BookmarksReady(BookmarkSummary("Personal", bookmarks = 312, folders = 14, already = 5, notWeb = 3, overLimit = 0)))
        compose.onNodeWithText("312 new bookmarks come into Personal.").assertExists()
        compose.onNodeWithText("New Folders: 14").assertExists()
        compose.onNodeWithText("Bookmarked in Personal already, so left as they are: 5").assertExists()
        compose.onNodeWithText("Left out, as they aren't web addresses Okapi keeps: 3").assertExists()
        compose.onNodeWithText("Left out, as a Profile holds at most 10,000 bookmarks and 1,000 Folders", substring = true).assertDoesNotExist()
        assertEquals(emptyList<String>(), asked)
        compose.onNodeWithTag("confirm-import-bookmarks").performClick()
        assertEquals(listOf("import"), asked)
    }

    @Test
    fun aLargeFileGoesInANewFolderAtFirstAndThePersonCanTurnThatOff() {
        show(BackupStep.BookmarksReady(BookmarkSummary("Personal", 300, 2, 0, 0, 0, newFolder = "Imported bookmarks 2", foldersInIt = 3, inFolder = true)))
        compose.onNodeWithTag("bookmarks-in-folder").assertIsOn().assertTextContains("Put them in a new Folder").assertTextContains("Imported bookmarks 2")
        // The count of new Folders follows the choice.
        compose.onNodeWithText("New Folders: 3").assertExists()
        compose.onNodeWithTag("bookmarks-in-folder").performClick().assertIsOff()
        compose.onNodeWithText("New Folders: 2").assertExists()
        compose.onNodeWithTag("bookmarks-in-folder").performClick()
        compose.onNodeWithTag("confirm-import-bookmarks").performClick()
        assertEquals(listOf("import in folder"), asked)
    }

    @Test
    fun aSmallFileKeepsItsPlacesAtFirst() {
        show(BackupStep.BookmarksReady(BookmarkSummary("Personal", 5, 0, 0, 0, 0, newFolder = "Imported bookmarks", foldersInIt = 1, inFolder = false)))
        compose.onNodeWithTag("bookmarks-in-folder").assertIsOff()
        compose.onNodeWithTag("confirm-import-bookmarks").performClick()
        assertEquals(listOf("import"), asked)
    }

    @Test
    fun theChoiceOutlivesARebuiltWindow() {
        val restore = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        step = BackupStep.BookmarksReady(BookmarkSummary("Personal", 300, 0, 0, 0, 0, newFolder = "Imported bookmarks", foldersInIt = 1, inFolder = true))
        restore.setContent { JrnyTheme { BackupStepDialog(BackupUi(step = step, importBookmarks = { asked += if (it) "import in folder" else "import" })) } }
        compose.onNodeWithTag("bookmarks-in-folder").performClick().assertIsOff()
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("bookmarks-in-folder").assertIsOff()
    }

    @Test
    fun aFileThatAddsNothingOffersNoImport() {
        show(BackupStep.BookmarksReady(BookmarkSummary("Work", bookmarks = 0, folders = 0, already = 40, notWeb = 0, overLimit = 2)))
        compose.onNodeWithText("0 new bookmarks come into Work.").assertExists()
        compose.onNodeWithText("Left out, as a Profile holds at most 10,000 bookmarks and 1,000 Folders: 2").assertExists()
        compose.onNodeWithTag("confirm-import-bookmarks").assertDoesNotExist()
        // Nothing comes, so where it would go isn't said, and the one answer is OK.
        compose.onNodeWithText("They come after the bookmarks here", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Cancel").assertDoesNotExist()
        compose.onNodeWithTag("import-bookmarks-ok").performClick()
        compose.onNodeWithTag("import-bookmarks-dialog").assertDoesNotExist()
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun anImportOffersUndoAndSaysWhenItIsUndone() {
        show(BackupStep.BookmarksImported("Personal"))
        compose.onNodeWithText("The new bookmarks and Folders are at the end of Personal's bookmarks. Undo takes them out again.").assertExists()
        compose.onNodeWithTag("backup-undo").performClick()
        assertEquals(listOf("undo"), asked)

        step = BackupStep.BookmarksUndone
        compose.onNodeWithText("The import is undone: the bookmarks and Folders it added are gone.").assertExists()
        compose.onNodeWithTag("backup-undo").assertDoesNotExist()
    }

    /** Put in a new Folder, the import says which, so the bookmarks aren't looked for in the Tab list. */
    @Test
    fun anImportIntoANewFolderNamesTheFolder() {
        show(BackupStep.BookmarksImported("Personal", "Imported bookmarks"))
        compose.onNodeWithText("The new bookmarks are in the Folder Imported bookmarks, at the end of Personal's bookmarks. Undo takes them out again.").assertExists()
    }

    @Test
    fun aFileThatIsntABookmarkFileOrIsTooLargeIsNamedSo() {
        show(BackupStep.Failed(BackupFailure.NoBookmarks))
        compose.onNodeWithText("Import bookmarks").assertExists()
        compose.onNodeWithText("This file holds no bookmarks. Choose the HTML file another browser exports.").assertExists()
        step = BackupStep.Failed(BackupFailure.BookmarksTooLarge)
        compose.onNodeWithText("This file is larger than 64 MB, more than any bookmark file holds.").assertExists()
        step = BackupStep.Failed(BackupFailure.CantWriteBookmarks)
        compose.onNodeWithText("Export bookmarks").assertExists()
        compose.onNodeWithText("The bookmarks couldn't be saved there.").assertExists()
    }
}
