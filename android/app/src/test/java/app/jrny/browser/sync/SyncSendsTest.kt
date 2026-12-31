package app.jrny.browser.sync

import org.junit.Assert.assertEquals
import org.junit.Test

class SyncSendsTest {

    private fun device(id: String, opened: Set<String>) =
        OtherDevice(RemoteState(id, emptyMap(), emptyMap(), emptyMap()), id, 0, emptyMap(), opened = opened)

    @Test
    fun aSentTabStaysUntilItsOwnDeviceOpensItOrTwoWeeksPass() {
        val now = 100L * 24 * 60 * 60 * 1000
        val toTablet = SentTab("a", to = "tablet", profile = "p", url = "https://a.example/", sentAt = now - 1000)
        val toLaptop = SentTab("b", to = "laptop", profile = "p", url = "https://b.example/", sentAt = now - 1000)
        val old = SentTab("c", to = "laptop", profile = "p", url = "https://c.example/", sentAt = now - SyncSends.KEEP_MS)
        val sends = SyncSends(pending = listOf(toTablet, toLaptop, old))

        // Another device that says it opened "b" can't take it from the laptop.
        val left = sends.after(listOf(device("tablet", setOf("a", "b"))), now)
        assertEquals(listOf(toLaptop), left.pending)
    }

    @Test
    fun anOpenedIdIsRememberedForLongerThanASenderKeepsIt() {
        val now = 100L * 24 * 60 * 60 * 1000
        val sends = SyncSends(opened = mapOf("recent" to now - SyncSends.KEEP_MS - 1, "gone" to now - 2 * SyncSends.KEEP_MS))
        assertEquals(setOf("recent"), sends.after(emptyList(), now).opened.keys)
    }
}
