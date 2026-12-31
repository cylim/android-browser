package app.jrny.browser.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a sync holds back for the person, and how the merge goes on around it (SPEC, "Sync"). */
class SyncOffersTest {

    private val look = """{"name":"%s","color":"Blue","icon":"Person"}"""
    private val names = mapOf("b" to "Banking", "w" to "Work")
    private val looks = names.map { (id, name) -> SyncKey(id, SyncKey.LOOK) to look.format(name) }.toMap()

    private fun rule(profile: String, pattern: String) = SyncKey(profile, "l" + SyncItems.hash(pattern)) to """{"pattern":"$pattern","createdAt":1}"""

    private fun camera(enabled: Boolean) = SyncKey("w", "s" + SyncItems.hash("https://meet.example\ncamera")) to
        """{"origin":"https://meet.example","setting":"camera","enabled":$enabled}"""

    private fun hold(local: LocalState, ledger: Ledger, remote: RemoteState, stuck: Set<String> = emptySet()) =
        SyncOffers.hold(listOf(remote), local, ledger, "phone", sites = true, rules = true, declined = emptySet(), stuck = stuck)

    private fun merge(local: LocalState, ledger: Ledger, held: Held, now: Long) =
        SyncMerge.merge(local, ledger, held.remotes, "phone", now, history = false, sites = true, rules = true, heldBack = held.newest)

    /** Both devices met, each with its Profiles and [items], and the phone's ledger from then. */
    private fun met(items: Map<SyncKey, String>, at: Long): Ledger =
        Ledger((looks + items).mapValues { Seen(SyncItems.hash(it.value), Stamp(at, "tablet")) }, clock = at, kinds = SyncItems.KINDS)

    /** A rule moved to another Profile elsewhere waits as an offer, and this device's rule for the pattern stays meanwhile. */
    @Test
    fun aRuleMovedElsewhereKeepsTheRuleHereUntilTheOfferIsAdded() {
        val banking = rule("b", "bank.example")
        val work = rule("w", "bank.example")
        val ledger = met(mapOf(banking), 1_000)
        val local = LocalState(looks + banking, names)
        val tablet = RemoteState(
            "tablet",
            (looks.mapValues { it.value to Stamp(1_000, "tablet") } + (work.first to (work.second to Stamp(2_000, "tablet")))),
            mapOf(banking.first to Stamp(2_000, "tablet")),
            names,
        )
        val held = hold(local, ledger, tablet)
        assertEquals(listOf("bank.example"), held.offers.map { it.pattern })
        assertEquals("Work", held.offers.single().profile)
        val merged = merge(local, ledger, held, 3_000)
        assertFalse("the rule here is not deleted", banking.first in merged.changes)
        assertTrue(banking.first in merged.items)
        // Another device's delete of a rule whose pattern waits nowhere goes through as before.
        val gone = hold(local, ledger, tablet.copy(items = looks.mapValues { it.value to Stamp(1_000, "tablet") }))
        assertTrue(banking.first in gone.remotes.single().deleted)
    }

    /** A rule for a pattern a Profile that takes no part holds here can't be added: it isn't offered, and isn't taken. */
    @Test
    fun aRuleForAPatternALockedProfileHoldsIsNotOffered() {
        val work = rule("w", "mail.example")
        val ledger = met(emptyMap(), 1_000)
        val local = LocalState(looks, names)
        val tablet = RemoteState("tablet", looks.mapValues { it.value to Stamp(1_000, "tablet") } + (work.first to (work.second to Stamp(2_000, "tablet"))), emptyMap(), names)
        val held = hold(local, ledger, tablet, stuck = setOf("mail.example"))
        assertTrue(held.offers.isEmpty())
        assertFalse(work.first in held.remotes.single().items)
        assertEquals(1, hold(local, ledger, tablet).offers.size)
    }

    /** A change made here after reading a waiting one is stamped after it, though the other device's clock runs ahead. */
    @Test
    fun aChangeAfterReadingAWaitingOneIsStampedAfterIt() {
        val ahead = 10 * 60 * 1000L
        val (key, allow) = camera(true)
        val (_, block) = camera(false)
        val ledger = met(emptyMap(), 1_000)
        val tablet = RemoteState("tablet", looks.mapValues { it.value to Stamp(1_000, "tablet") } + (key to (allow to Stamp(5_000 + ahead, "tablet"))), emptyMap(), names)
        val local = LocalState(looks, names)
        val first = hold(local, ledger, tablet)
        assertEquals(1, first.offers.size)
        val ledger2 = merge(local, ledger, first, 5_000).ledger
        // The person blocks the camera here instead.
        val blocked = LocalState(looks + (key to block), names)
        val second = hold(blocked, ledger2, tablet)
        val merged = merge(blocked, ledger2, second, 6_000)
        assertTrue(merged.items.getValue(key).second.time > 5_000 + ahead)
    }
}
