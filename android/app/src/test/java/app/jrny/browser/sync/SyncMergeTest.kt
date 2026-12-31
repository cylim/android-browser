package app.jrny.browser.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The merge of devices' sync files, as a pure function, over many orders of events (ADR 0014). */
class SyncMergeTest {

    private fun look(name: String) = """{"name":"$name","color":"Blue","icon":"Person"}"""

    /** One device: what it holds, its ledger, the file it last wrote, and its clock's offset. */
    private inner class Device(val id: String, var skew: Long = 0) {
        val items = mutableMapOf<SyncKey, String>()
        val held = mutableMapOf<String, String>()
        val clearing = mutableSetOf<String>()
        var ledger = Ledger()
        var file: RemoteState? = null
        var history = true
        var sites = true
        var rules = true

        fun profile(profile: String, name: String) {
            items[SyncKey(profile, SyncKey.LOOK)] = look(name)
        }

        fun names(): Map<String, String> =
            items.filterKeys { it.thing == SyncKey.LOOK }.map { (key, value) -> key.profile to SyncItems.nameOf(value)!! }.toMap()

        /** Drops a Profile here, as deleting it does. */
        fun deleteProfile(profile: String) {
            items.keys.removeAll { it.profile == profile }
        }

        fun sync(others: List<Device>, now: Long) {
            val outcome = SyncMerge.merge(
                LocalState(
                    items.filterKeys { it.profile !in held },
                    names().filterKeys { it !in held },
                    held,
                    clearing,
                    items.keys.filterTo(HashSet()) { it.profile in clearing && it.kind == SyncMerge.VISIT },
                ),
                ledger,
                others.mapNotNull { it.file },
                id,
                now + skew,
                history,
                sites,
                rules,
            )
            val renamed = items.mapKeys { it.key.mapped(outcome.renames) }
            items.clear()
            items += renamed
            outcome.changes.forEach { (key, value) -> if (value == null) items -= key else items[key] = value }
            ledger = outcome.ledger
            val names = outcome.items.filterKeys { it.thing == SyncKey.LOOK }.map { (key, value) -> key.profile to SyncItems.nameOf(value.first)!! }.toMap()
            file = RemoteState(id, outcome.items, outcome.deleted, names)
        }

        /** What it holds of the Profiles it syncs, with each Profile named by its name. */
        fun shown(): Map<String, String> {
            val names = names()
            return items.filterKeys { it.profile !in held }.mapKeys { (key, _) -> "${names[key.profile]}/${key.thing}" }
        }
    }

    private var time = 1_000_000L

    private fun tick(): Long {
        time += 1_000
        return time
    }

    private fun Device.sync(vararg others: Device) = sync(others.toList(), tick())

    private fun all(vararg devices: Device) {
        repeat(2) { devices.forEach { device -> device.sync(devices.filter { it !== device }, tick()) } }
    }

    private val bookmark = SyncKey("p1", "b1")

    @Test
    fun aBookmarkAddedOnOneDeviceReachesTheOther() {
        val a = Device("a").apply { profile("p1", "Work"); items[bookmark] = "news" }
        val b = Device("b")
        all(a, b)
        assertEquals("news", b.items[bookmark])
        assertEquals(a.shown(), b.shown())
    }

    @Test
    fun aDeleteReachesTheOtherDevice() {
        val a = Device("a").apply { profile("p1", "Work"); items[bookmark] = "news" }
        val b = Device("b")
        all(a, b)
        a.items -= bookmark
        all(a, b)
        assertNull(b.items[bookmark])
        assertTrue(bookmark in checkNotNull(a.file).deleted)
    }

    @Test
    fun anEditAfterADeleteBringsTheThingBack() {
        val a = Device("a").apply { profile("p1", "Work"); items[bookmark] = "news" }
        val b = Device("b")
        all(a, b)
        a.items -= bookmark
        a.sync(b)
        // b edits later, before it reads a's delete.
        b.items[bookmark] = "news, renamed"
        b.sync(a)
        a.sync(b)
        assertEquals("news, renamed", a.items[bookmark])
        assertEquals("news, renamed", b.items[bookmark])
    }

    @Test
    fun aDeleteAfterAnEditRemovesTheThing() {
        val a = Device("a").apply { profile("p1", "Work"); items[bookmark] = "news" }
        val b = Device("b")
        all(a, b)
        b.items[bookmark] = "news, renamed"
        b.sync(a)
        a.items -= bookmark
        a.sync(b)
        b.sync(a)
        assertNull(a.items[bookmark])
        assertNull(b.items[bookmark])
    }

    @Test
    fun aChangeMadeAfterReadingAnotherWinsEvenWithAClockBehind() {
        val a = Device("a", skew = -3_600_000).apply { profile("p1", "Work"); items[bookmark] = "news" }
        val b = Device("b", skew = 3_600_000)
        all(a, b)
        b.items[bookmark] = "from b"
        b.sync(a)
        a.sync(b)
        // a's clock is two hours behind b's, but a has read b's change.
        a.items[bookmark] = "from a, after b"
        a.sync(b)
        b.sync(a)
        assertEquals("from a, after b", b.items[bookmark])
        assertEquals("from a, after b", a.items[bookmark])
    }

    @Test
    fun aMissingFileDeletesNothing() {
        val a = Device("a").apply { profile("p1", "Work"); items[bookmark] = "news" }
        val b = Device("b")
        all(a, b)
        // a's file is gone or couldn't be opened: b reads no file at all.
        b.sync(emptyList(), tick())
        assertEquals("news", b.items[bookmark])
        assertTrue(checkNotNull(b.file).deleted.isEmpty())
    }

    @Test
    fun twoDevicesThatNeverMetJoinTheirProfilesOfTheSameName() {
        val a = Device("a").apply { profile("zz", "Work"); items[SyncKey("zz", "b1")] = "from a" }
        val b = Device("b").apply { profile("aa", "work"); items[SyncKey("aa", "b2")] = "from b" }
        all(a, b)
        assertEquals(setOf("aa"), a.names().keys)
        assertEquals(setOf("aa"), b.names().keys)
        assertEquals(setOf("b1", "b2", SyncKey.LOOK), a.items.keys.map { it.thing }.toSet())
        assertEquals(a.items, b.items)
    }

    @Test
    fun threeDevicesThatNeverMetKeepOneProfileOfTheName() {
        val a = Device("a").apply { profile("m", "Work"); items[SyncKey("m", "b1")] = "1" }
        val b = Device("b").apply { profile("z", "Work"); items[SyncKey("z", "b2")] = "2" }
        val c = Device("c").apply { profile("q", "Home") }
        // c reads both files for the first time in one sync.
        a.sync(b)
        b.sync(a)
        c.sync(a, b)
        all(a, b, c)
        listOf(a, b, c).forEach { device -> assertEquals(device.id, setOf("Work", "Home"), device.names().values.toSet()) }
        assertEquals(1, c.names().values.count { it == "Work" })
        assertEquals(a.items, b.items)
        assertEquals(a.items, c.items)
    }

    @Test
    fun twoProfilesOfTheSameNameOnOneDeviceStayTwo() {
        val a = Device("a").apply { profile("p1", "Work"); profile("p2", "Work") }
        val b = Device("b")
        all(a, b)
        assertEquals(2, b.names().size)
    }

    @Test
    fun aProfileWithALockIsNeitherWrittenNorChanged() {
        val a = Device("a").apply { profile("p1", "Work"); items[bookmark] = "news" }
        val b = Device("b")
        all(a, b)
        b.held["p1"] = "Work"
        a.items[bookmark] = "changed on a"
        a.items -= SyncKey("p1", "b9")
        all(a, b)
        assertEquals("news", b.items[bookmark])
        assertTrue(checkNotNull(b.file).items.keys.none { it.profile == "p1" })
        assertTrue(checkNotNull(b.file).deleted.keys.none { it.profile == "p1" })
        // Unlocked, it catches up.
        b.held.clear()
        all(a, b)
        assertEquals("changed on a", b.items[bookmark])
    }

    @Test
    fun visitsClearedWhenOkapiClosedComeBackAndAreNotDeletedElsewhere() {
        val visit = SyncKey("p1", "v1")
        val a = Device("a").apply { profile("p1", "Work"); items[bookmark] = "news"; items[visit] = "page" }
        val b = Device("b")
        all(a, b)
        assertEquals("page", b.items[visit])
        // "Clear when Okapi closes" on b: held from Sync, and its visits go each time Okapi closes.
        b.held["p1"] = "Work"
        b.clearing += "p1"
        all(a, b)
        b.items -= visit
        all(a, b)
        b.held.clear()
        b.clearing.clear()
        all(a, b)
        assertEquals("page", a.items[visit])
        assertEquals("page", b.items[visit])
        assertEquals("news", b.items[bookmark])
        // The tombstones that were not sent keep nothing back: a delete on a reaches b.
        a.items -= visit
        all(a, b)
        assertNull(b.items[visit])
    }

    @Test
    fun aVisitNotClearedYetGoesWithAnotherDevicesDeleteWhenTheSwitchGoesOff() {
        val visit = SyncKey("p1", "v1")
        val a = Device("a").apply { profile("p1", "Work"); items[visit] = "page" }
        val b = Device("b")
        all(a, b)
        b.held["p1"] = "Work"
        b.clearing += "p1"
        all(a, b)
        // a deletes the visit while b is held, and b turns the switch off before Okapi closes.
        a.items -= visit
        all(a, b)
        b.held.clear()
        b.clearing.clear()
        all(a, b)
        all(a, b)
        assertNull(b.items[visit])
        assertNull(a.items[visit])
    }

    @Test
    fun aProfileThatClearsWhenOkapiClosesIsHeldForMoreThanTheTombstonesLast() {
        val visit = SyncKey("p1", "v1")
        val gone = SyncKey("p1", "v2")
        val a = Device("a").apply { profile("p1", "Work"); items[visit] = "page"; items[gone] = "old page" }
        val b = Device("b")
        all(a, b)
        // A delete made after the visit was seen, whose tombstone would be forgotten while b is held.
        a.items -= gone
        all(a, b)
        b.held["p1"] = "Work"
        b.clearing += "p1"
        all(a, b)
        b.items -= visit
        time += SyncMerge.TOMBSTONE_MS * 2
        all(a, b)
        b.held.clear()
        b.clearing.clear()
        all(a, b)
        assertEquals("page", a.items[visit])
        assertEquals("page", b.items[visit])
    }

    @Test
    fun aNewProfileNamedLikeOneWithALockWaits() {
        val a = Device("a").apply { profile("p1", "Work") }
        val b = Device("b").apply { profile("p2", "Work"); held["p2"] = "Work" }
        all(a, b)
        assertEquals(setOf("p2"), b.items.keys.map { it.profile }.toSet())
        b.held.clear()
        all(a, b)
        assertEquals(1, b.names().size)
        assertEquals(a.items, b.items)
    }

    @Test
    fun aProfileDeletedOnOneDeviceStaysOnTheOthersAndDoesNotComeBack() {
        val a = Device("a").apply { profile("p1", "Work"); items[bookmark] = "news"; profile("p2", "Home") }
        val b = Device("b")
        all(a, b)
        a.deleteProfile("p1")
        all(a, b)
        assertEquals("news", b.items[bookmark])
        assertTrue(a.items.keys.none { it.profile == "p1" })
        assertTrue("p1" in a.ledger.left)
    }

    @Test
    fun visitsStayOutWhileHistoryIsOff() {
        val visit = SyncKey("p1", "v1")
        val a = Device("a").apply { profile("p1", "Work"); items[visit] = "page"; history = false }
        val b = Device("b")
        all(a, b)
        assertNull(b.items[visit])
        a.history = true
        all(a, b)
        assertEquals("page", b.items[visit])
    }

    @Test
    fun aTombstoneIsForgottenAfter90Days() {
        val a = Device("a").apply { profile("p1", "Work"); items[bookmark] = "news" }
        val b = Device("b")
        all(a, b)
        a.items -= bookmark
        a.sync(b)
        assertTrue(bookmark in checkNotNull(a.file).deleted)
        b.sync(a)
        time += SyncMerge.TOMBSTONE_MS + 1
        a.sync(b)
        assertFalse(bookmark in checkNotNull(a.file).deleted)
    }

    @Test
    fun aTombstoneStaysWhileAFileHoldsTheThingFromBefore() {
        val a = Device("a").apply { profile("p1", "Work"); items[bookmark] = "news" }
        val b = Device("b")
        all(a, b)
        a.items -= bookmark
        a.sync(b)
        time += SyncMerge.TOMBSTONE_MS + 1
        a.sync(b)
        assertTrue(bookmark in checkNotNull(a.file).deleted)
        b.sync(a)
        assertNull(b.items[bookmark])
    }

    @Test
    fun aDeviceAwayForMonthsBringsNoDeletedThingBack() {
        val a = Device("a").apply { profile("p1", "Work"); items[bookmark] = "news" }
        val b = Device("b")
        val c = Device("c")
        all(a, b, c)
        a.items -= bookmark
        a.sync(b, c)
        b.sync(a, c)
        assertNull(b.items[bookmark])
        // c stays off for longer than a tombstone lasts; its file, still in the folder, holds the bookmark.
        time += SyncMerge.TOMBSTONE_MS + 1
        repeat(2) {
            a.sync(b, c)
            b.sync(a, c)
        }
        assertNull(a.items[bookmark])
        assertNull(b.items[bookmark])
        c.sync(a, b)
        all(a, b, c)
        assertNull(a.items[bookmark])
        assertNull(c.items[bookmark])
    }

    @Test
    fun anOlderCopyOfAFileBringsNoDeletedThingBack() {
        val a = Device("a").apply { profile("p1", "Work"); items[bookmark] = "news" }
        val b = Device("b")
        all(a, b)
        val old = checkNotNull(b.file)
        b.items -= bookmark
        all(a, b)
        assertNull(a.items[bookmark])
        // The carrier app puts back b's file from before the delete.
        b.file = old
        a.sync(b)
        assertNull(a.items[bookmark])
        // Put back after the tombstone is forgotten, it brings nothing back either.
        b.file = null
        b.sync(a)
        time += SyncMerge.TOMBSTONE_MS + 1
        all(a, b)
        assertFalse(bookmark in checkNotNull(a.file).deleted)
        b.file = old
        a.sync(b)
        assertNull(a.items[bookmark])
    }

    @Test
    fun aDeviceJoiningAFolderAddsWhatIsMissingAndChangesNothingElsewhere() {
        val a = Device("a").apply { profile("p1", "Work"); items[bookmark] = "renamed on a" }
        all(a)
        // b has the same Profile from an old backup, with the bookmark's old title.
        val b = Device("b").apply { profile("p1", "Work"); items[bookmark] = "old title"; items[SyncKey("p1", "b2")] = "only on b" }
        all(a, b)
        assertEquals("renamed on a", b.items[bookmark])
        assertEquals("only on b", a.items[SyncKey("p1", "b2")])
    }

    @Test
    fun theOrderOfTheFilesDoesNotChangeTheResult() {
        val random = Random(7)
        repeat(200) {
            val devices = (1..3).map { Device("d$it") }
            devices.forEach { device ->
                device.profile("p", "Work")
                repeat(4) { device.items[SyncKey("p", "b${random.nextInt(6)}")] = "v${random.nextInt(100)}" }
                device.sync(emptyList(), tick() + random.nextLong(-5_000, 5_000))
                if (random.nextBoolean()) device.items -= SyncKey("p", "b${random.nextInt(6)}")
                device.sync(emptyList(), tick() + random.nextLong(-5_000, 5_000))
            }
            val reader = Device("r")
            val files = devices.mapNotNull { it.file }
            val one = SyncMerge.merge(LocalState(emptyMap(), emptyMap()), Ledger(), files, "r", tick(), true)
            val other = SyncMerge.merge(LocalState(emptyMap(), emptyMap()), Ledger(), files.shuffled(random), "r", time, true)
            assertEquals(one.changes, other.changes)
            assertEquals(one.items, other.items)
            assertTrue(reader.items.isEmpty())
        }
    }

    /**
     * Devices edit, delete, sync in random orders with clocks apart, and sometimes miss a file.
     * Once they stop editing and each has read the others, they all hold the same.
     */
    @Test
    fun devicesConvergeInAnyOrderOfEvents() {
        repeat(300) { seed ->
            val random = Random(seed)
            val devices = (1..random.nextInt(2, 5)).map { Device("d$it", skew = random.nextLong(-600_000, 600_000)) }
            val profiles = listOf("Work", "Home", "Kids")
            devices.forEach { device ->
                profiles.shuffled(random).take(random.nextInt(1, 3)).forEach { name -> device.profile("$name-${device.id}", name) }
            }
            repeat(random.nextInt(5, 30)) {
                val device = devices.random(random)
                val profile = device.names().keys.randomOrNull(random) ?: return@repeat
                val thing = SyncKey(profile, "b${random.nextInt(8)}")
                when (random.nextInt(4)) {
                    0, 1 -> device.items[thing] = "v${random.nextInt(1000)}"
                    2 -> device.items -= thing
                    else -> {
                        // Reads only some of the others: a file not yet carried, or half written.
                        val others = devices.filter { it !== device && random.nextBoolean() }
                        device.sync(others, tick())
                    }
                }
            }
            all(*devices.toTypedArray())
            val first = devices.first().shown()
            devices.forEach { assertEquals("seed $seed, ${it.id}", first, it.shown()) }
            // Each name is one Profile everywhere, since no device had two of one name.
            devices.forEach { device -> assertEquals("seed $seed", device.names().values.toSet().size, device.names().size) }
        }
    }

    /**
     * Site settings and Site Rules sync only where the person included them. A device that left
     * them out takes none, and deletes none of the others' for missing.
     */
    @Test
    fun siteSettingsAndRulesSyncOnlyWhereIncluded() {
        val a = Device("a")
        val b = Device("b").apply { sites = false; rules = false }
        a.profile("p", "Work")
        b.profile("p", "Work")
        val block = SyncKey("p", "s" + SyncItems.hash("https://a.example\njavascript"))
        val rule = SyncKey("p", "l" + SyncItems.hash("mail.example"))
        a.items[block] = """{"origin":"https://a.example","setting":"javascript","enabled":false}"""
        a.items[rule] = """{"pattern":"mail.example","createdAt":1}"""
        a.sync(listOf(b), 1_000)
        b.sync(listOf(a), 2_000)
        assertFalse(block in b.items || rule in b.items)
        a.sync(listOf(b), 3_000)
        assertTrue("nothing deleted for missing on b", block in a.items && rule in a.items)
        b.sites = true
        b.sync(listOf(a), 4_000)
        assertTrue(block in b.items)
        assertFalse(rule in b.items)
    }

    /**
     * A device that includes Site settings again, or for the first time long after it began to
     * sync, takes the other devices' values for the sites both hold, and changes none of theirs.
     */
    @Test
    fun aKindIncludedAgainTakesTheOtherDevicesValues() {
        val a = Device("a")
        val b = Device("b")
        val c = Device("c").apply { sites = false }
        listOf(a, b, c).forEach { it.profile("p", "Work") }
        val zoom = SyncKey("p", "s" + SyncItems.hash("https://news.example\nzoom"))
        val at120 = """{"origin":"https://news.example","setting":"zoom","enabled":true,"level":1.2}"""
        val at150 = """{"origin":"https://news.example","setting":"zoom","enabled":true,"level":1.5}"""
        a.items[zoom] = at120
        b.items[zoom] = at120
        c.items[zoom] = at120
        all(a, b, c)
        b.sites = false
        b.sync(a, c)
        a.items[zoom] = at150
        a.sync(b, c)
        b.sites = true
        c.sites = true
        b.sync(a, c)
        c.sync(a, b)
        assertEquals(at150, b.items[zoom])
        assertEquals(at150, c.items[zoom])
        all(a, b, c)
        assertEquals(at150, a.items[zoom])
    }

    /** A thing of a kind a later version brings is neither taken nor deleted here, so an older device never wipes it. */
    @Test
    fun aKindFromALaterVersionIsLeftAlone() {
        val a = Device("a")
        val b = Device("b")
        a.profile("p", "Work")
        b.profile("p", "Work")
        a.sync(emptyList(), 1_000)
        val later = SyncKey("p", "z" + SyncItems.hash("thing"))
        a.file = a.file!!.copy(items = a.file!!.items + (later to ("{}" to Stamp(1_500, "a"))))
        b.sync(listOf(a), 2_000)
        assertFalse(later in b.items)
        b.sync(listOf(a), 3_000)
        assertFalse("no tombstone for it", later in b.file!!.deleted)
    }

    /** What lets a site do more waits for the person; a block, and a delete that keeps a block, don't. */
    @Test
    fun onlyWhatLetsASiteDoMoreWaits() {
        val site = SyncKey("p", "s1")
        val rule = SyncKey("p", "l1")
        val allow = """{"origin":"https://a.example","setting":"camera","enabled":true}"""
        val block = """{"origin":"https://a.example","setting":"camera","enabled":false}"""
        val popups = """{"origin":"https://a.example","setting":"popups","enabled":true}"""
        val desktop = """{"origin":"https://a.example","setting":"desktop","enabled":true}"""
        assertTrue(SyncItems.loosens(site, allow, null))
        assertTrue(SyncItems.loosens(site, allow, block))
        assertTrue(SyncItems.loosens(site, popups, null))
        assertFalse(SyncItems.loosens(site, allow, allow))
        assertFalse(SyncItems.loosens(site, block, allow))
        assertFalse(SyncItems.loosens(site, desktop, null))
        assertTrue(SyncItems.loosens(rule, """{"pattern":"mail.example"}""", null))
        assertFalse(SyncItems.loosens(rule, """{"pattern":"mail.example"}""", """{"pattern":"mail.example"}"""))
        // The same rule, made at another time on each device, is nothing to offer.
        assertFalse(SyncItems.loosens(rule, """{"pattern":"mail.example","createdAt":2}""", """{"pattern":"mail.example","createdAt":1}"""))
        assertTrue(SyncItems.unblocks(site, block))
        assertFalse(SyncItems.unblocks(site, allow))
    }
}
