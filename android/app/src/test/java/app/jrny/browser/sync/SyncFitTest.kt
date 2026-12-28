package app.jrny.browser.sync

import app.jrny.browser.backup.BackupFile
import app.jrny.browser.backup.BackupVisit
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Past the size of a sync file, the newest visits go in it and the rest stays on the device (SPEC, "Sync"). */
class SyncFitTest {
    private val stamp = Stamp(1, "a")
    private val look = SyncKey("p1", SyncKey.LOOK) to ("""{"name":"Personal","color":"Blue","icon":"Person"}""" to stamp)

    private fun visit(at: Long, url: String = "https://example.com/$at") =
        SyncKey("p1", "v" + SyncItems.hash("$url\n$at")) to (Json.encodeToString(BackupVisit.serializer(), BackupVisit(url, "Page $at", at)) to stamp)

    @Test
    fun everythingGoesWhileItFits() {
        val items = mapOf(look, visit(1), visit(2))
        assertEquals(items to 0, SyncFit.newestVisits(items) { true })
    }

    @Test
    fun theNewestVisitsThatFitGoAndTheOldestStay() {
        val items = (1L..1_000L).map { visit(it) }.toMap() + look
        // A stand-in limit: room for 300 visits.
        val (written, left) = SyncFit.newestVisits(items) { it.keys.count { key -> key.kind == SyncMerge.VISIT } <= 300 }!!
        val kept = written.values.mapNotNull { SyncItems.visitedAt(it.first) }
        assertTrue("the Profile's look goes", look.first in written)
        assertTrue("about 300 visits go: ${kept.size}", kept.size in 290..300)
        assertEquals(1_000 - kept.size, left)
        assertEquals("the newest", (1_001L - kept.size..1_000L).toList(), kept.sorted())
    }

    @Test
    fun nothingIsWrittenWhenEvenNoVisitFits() {
        assertNull(SyncFit.newestVisits(mapOf(look, visit(1))) { false })
    }

    @Test
    fun theRealFileOfOldVisitsPastSixteenMegabytesKeepsTheNewestUnderIt() {
        val long = "https://example.com/" + "x".repeat(1_500)
        val items = (1L..14_000L).map { visit(it, "$long$it") }.toMap() + look
        fun file(of: Map<SyncKey, Pair<String, Stamp>>) = SyncFile.write("a", "Phone", of, emptyMap(), emptyMap(), 0)
        assertTrue("the test's history is too large to sync whole", !BackupFile.fitsEncrypted(file(items), 1))
        val (written, left) = SyncFit.newestVisits(items) { BackupFile.fitsEncrypted(file(it), 1) }!!
        assertTrue(left > 0)
        val bytes = BackupFile.write(file(written), "passphrase".toCharArray(), 1)
        assertTrue("${bytes.size} bytes", bytes.size <= BackupFile.MAX_BYTES)
        // The estimate stays within a percent of the limit, so few visits are left out for nothing.
        assertTrue("${bytes.size} bytes", bytes.size > BackupFile.MAX_BYTES * 0.98)
        assertEquals(14_000L, written.values.mapNotNull { SyncItems.visitedAt(it.first) }.max())
    }
}
