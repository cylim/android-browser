package app.jrny.browser.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which names in the sync folder are a device's file or a carrier app's copy of one, and whose (SPEC, "Sync"). */
class SyncFileNameTest {
    private val id = "dc9535bb-0f3e-4a51-9d7c-2b8e4f1a6c30"

    @Test
    fun aDevicesFileIsExactlyItsName() {
        assertEquals(id, SyncFile.deviceOf(SyncFile.nameOf(id)))
    }

    @Test
    fun aCarriersCopyNamesTheSameDevice() {
        listOf(
            "okapi-sync-$id.sync-conflict-20261226-101010-ABCDEFG.json",
            "okapi-sync-$id (1).json",
            "okapi-sync-$id-conflict.json",
        ).forEach { name ->
            assertEquals(name, id, SyncFile.deviceOf(name))
            assertTrue(name, SyncFile.isSyncFile(name))
        }
    }

    @Test
    fun otherNamesAreNoDevicesFile() {
        listOf(
            "okapi-sync-.json",
            "okapi-sync-stranger.json",
            "okapi-sync-${id.uppercase()}.json",
            "okapi-sync-$id.json.tmp",
            ".syncthing.okapi-sync-$id.json.tmp",
            "notes.json",
        ).forEach { name ->
            assertNull(name, SyncFile.deviceOf(name))
            assertFalse(name, SyncFile.isSyncFile(name))
        }
    }

    @Test
    fun aPhonesMarkIsItsOwnForEachBuildAndNamesNothing() {
        val mark = SyncFile.machineOf("9774d56d682e549c", "app.jrny.browser")
        assertEquals(mark, SyncFile.machineOf("9774d56d682e549c", "app.jrny.browser"))
        assertNotEquals(mark, SyncFile.machineOf("9774d56d682e549c", "app.jrny.browser.debug"))
        assertNotEquals(mark, SyncFile.machineOf("1234567890abcdef", "app.jrny.browser"))
        assertFalse(mark.contains("9774d56d682e549c"))
        assertEquals("", SyncFile.machineOf(null, "app.jrny.browser"))
        assertEquals("", SyncFile.machineOf("", "app.jrny.browser"))
    }
}
