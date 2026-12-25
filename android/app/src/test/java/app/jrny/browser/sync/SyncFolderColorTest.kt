package app.jrny.browser.sync

import app.jrny.browser.backup.BackupFolder
import app.jrny.browser.backup.BackupProfile
import app.jrny.browser.data.SyncChange
import org.junit.Assert.assertEquals
import org.junit.Test

/** A Folder's color goes to the other devices with the Folder (SPEC, "Sync"). */
class SyncFolderColorTest {

    private val profile = BackupProfile(
        id = "p1",
        name = "Personal",
        color = "Blue",
        icon = "Person",
        folders = listOf(BackupFolder("Trip", position = 1, color = "Teal"), BackupFolder("Plain", position = 2)),
    )

    @Test
    fun aFoldersColorIsWrittenAndReadBack() {
        val items = SyncItems.of(profile, history = false)
        val read = SyncItems.profile("p1", items.map { (key, value) -> key.kind to value })!!
        assertEquals(listOf("Trip" to "Teal", "Plain" to null), read.folders.map { it.name to it.color })
        val trip = items.entries.single { it.key.kind == SyncItems.FOLDER && "Trip" in it.value }
        assertEquals(SyncChange.Folder("p1", "Trip", 1, "Teal"), SyncItems.change(trip.key, trip.value, null))
    }

    @Test
    fun aColorThisVersionDoesNotKnowArrivesAsNone() {
        val odd = SyncItems.of(profile.copy(folders = listOf(BackupFolder("Odd", color = "Ultraviolet"))), history = false).entries.single { it.key.kind == SyncItems.FOLDER }
        assertEquals(SyncChange.Folder("p1", "Odd", 0, null), SyncItems.change(odd.key, odd.value, null))
    }
}
