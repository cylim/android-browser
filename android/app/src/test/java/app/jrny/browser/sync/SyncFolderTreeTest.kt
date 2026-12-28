package app.jrny.browser.sync

import app.jrny.browser.backup.Backup
import app.jrny.browser.backup.BackupBookmark
import app.jrny.browser.backup.BackupFile
import app.jrny.browser.backup.BackupFolder
import app.jrny.browser.backup.BackupProfile
import app.jrny.browser.data.SyncChange
import app.jrny.browser.library.FolderTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Folders within Folders in sync files and backups, each known by its path (ADR 0021). */
class SyncFolderTreeTest {

    private fun profileOf(folders: List<BackupFolder>, bookmarks: List<BackupBookmark> = emptyList()) =
        BackupProfile(id = "p1", name = "Personal", color = "Blue", icon = "Person", folders = folders, bookmarks = bookmarks)

    // Work > Clients > Acme, and Home > Clients: two Folders called Clients.
    private val nested = profileOf(
        listOf(
            BackupFolder("Work", position = 1),
            BackupFolder("Clients", position = 2, parent = 0),
            BackupFolder("Acme", position = 3, parent = 1, color = "Teal"),
            BackupFolder("Home", position = 4),
            BackupFolder("Clients", position = 5, parent = 3),
        ),
        listOf(
            BackupBookmark("https://acme.example/", "Acme", folder = 2, position = 6),
            BackupBookmark("https://family.example/", "Family", folder = 4, position = 7),
            BackupBookmark("https://top.example/", "Top", position = 8),
        ),
    )

    private fun values(items: Map<SyncKey, String>) = items.map { (key, value) -> key.kind to value }

    @Test
    fun aTopLevelFoldersAndItsBookmarksKeysAndValuesAreAsBefore() {
        val items = SyncItems.of(profileOf(listOf(BackupFolder("Trip", position = 1)), listOf(BackupBookmark("https://a.example/", "A", 9, folder = 0, position = 2))), history = false)
        assertEquals("""{"name":"Trip","position":1}""", items[SyncKey("p1", "f" + SyncItems.hash("trip"))])
        assertEquals("""{"url":"https://a.example/","title":"A","createdAt":9,"folder":"trip","position":2}""", items[SyncKey("p1", "b" + SyncItems.hash("https://a.example/"))])
    }

    @Test
    fun foldersOfOneNameInTwoParentsAreTwoAndComeBackInTheirPlaces() {
        val items = SyncItems.of(nested, history = false)
        assertEquals(5, items.keys.count { it.kind == SyncItems.FOLDER })
        assertTrue(SyncKey("p1", "f" + SyncItems.hash("work\nclients\nacme")) in items)
        val read = SyncItems.profile("p1", values(items))!!
        assertEquals(items, SyncItems.of(read, history = false))
        val paths = FolderTree.paths(read.folders.map { it.name }, read.folders.map { it.parent })
        assertEquals(listOf("Work", "Clients", "Acme"), paths[read.bookmarks.single { it.title == "Acme" }.folder!!])
        assertEquals(listOf("Home", "Clients"), paths[read.bookmarks.single { it.title == "Family" }.folder!!])
        assertNull(read.bookmarks.single { it.title == "Top" }.folder)
    }

    @Test
    fun aFolderWhoseParentWentKeepsItsPathAndThePartsComeBackEmpty() {
        val items = SyncItems.of(nested, history = false).filterKeys { it.kind != SyncItems.FOLDER || it.thing == "f" + SyncItems.hash("work\nclients\nacme") }
        val read = SyncItems.profile("p1", values(items))!!
        assertEquals(listOf("Work" to null, "Clients" to 0, "Acme" to 1), read.folders.map { it.name to it.parent })
        assertEquals("Teal", read.folders[2].color)
    }

    @Test
    fun aChangeNamesTheFoldersPathAndATooDeepOneIsNoFolder() {
        val items = SyncItems.of(nested, history = false)
        val acme = items.entries.single { it.key.thing == "f" + SyncItems.hash("work\nclients\nacme") }
        assertEquals(SyncChange.Folder("p1", "Acme", 3, "Teal", listOf("Work", "Clients")), SyncItems.change(acme.key, acme.value, null))
        assertEquals(SyncChange.FolderGone("p1", "Acme", listOf("Work", "Clients")), SyncItems.change(acme.key, null, acme.value))
        val bookmark = items.entries.single { it.value.contains("acme.example") }
        assertEquals(SyncChange.Bookmark("p1", "https://acme.example/", "Acme", 0, "acme", 6, listOf("work", "clients")), SyncItems.change(bookmark.key, bookmark.value, null))

        val deep = """{"name":"I","parents":["A","B","C","D","E","F","G","H"]}"""
        assertNull(SyncItems.change(SyncKey("p1", "fdeep"), deep, null))
        assertEquals(emptyList<BackupFolder>(), SyncItems.profile("p1", listOf(SyncKey.LOOK[0] to """{"name":"P","color":"Blue","icon":"Person"}""", 'f' to deep))!!.folders)
    }

    @Test
    fun onlyAFileWithAFolderInAFolderIsVersionTwo() {
        fun version(profile: BackupProfile) = String(BackupFile.write(Backup(createdAt = 1, profiles = listOf(profile)), password = null)).let { Regex("\"version\":(\\d)").find(it)!!.groupValues[1].toInt() }
        assertEquals(1, version(profileOf(listOf(BackupFolder("Trip")))))
        assertEquals(2, version(nested))
        val back = BackupFile.read(BackupFile.write(Backup(createdAt = 1, profiles = listOf(nested)), password = null)).let { (it as app.jrny.browser.backup.OpenedBackup.Plain).backup }
        assertEquals(nested.folders, back.profiles.single().folders)
    }

    /** One device: the Profile it holds, its ledger and the file it last wrote. */
    private inner class Device(val id: String) {
        var profile = profileOf(emptyList())
        var ledger = Ledger()
        var file: RemoteState? = null

        fun sync(others: List<Device>, now: Long) {
            val items = SyncItems.of(profile, history = false)
            val outcome = SyncMerge.merge(LocalState(items, mapOf("p1" to "Personal")), ledger, others.mapNotNull { it.file }, id, now, history = false)
            val after = items.toMutableMap()
            outcome.changes.forEach { (key, value) -> if (value == null) after -= key else after[key] = value }
            // What the device holds afterwards is the tree those things make, as SyncDao makes it.
            profile = SyncItems.profile("p1", values(after))!!
            ledger = outcome.ledger
            file = SyncFile.read(SyncFile.write(id, id, outcome.items, outcome.deleted, emptyMap(), now))!!.state
        }
    }

    /** A Profile's Folders by a stable number while a device changes them, and back to a file's list. */
    private class Tree(profile: BackupProfile) {
        val folders = profile.folders.withIndex().associateTo(LinkedHashMap()) { (index, folder) -> index to folder }
        val bookmarks = profile.bookmarks.associateTo(LinkedHashMap()) { it.url to it }
        var next = folders.size

        fun parents(): Map<Long, Long?> = folders.mapValues { it.value.parent?.toLong() }.mapKeys { it.key.toLong() }

        fun toProfile(base: BackupProfile): BackupProfile {
            val byParent = folders.entries.groupBy { it.value.parent }
            val order = ArrayList<Int>()
            fun under(parent: Int?) {
                byParent[parent].orEmpty().sortedBy { it.value.position }.forEach { order += it.key; under(it.key) }
            }
            under(null)
            val index = order.withIndex().associate { (place, id) -> id to place }
            return base.copy(
                folders = order.map { id -> folders.getValue(id).let { it.copy(parent = it.parent?.let(index::getValue)) } },
                bookmarks = bookmarks.values.map { it.copy(folder = it.folder?.let(index::getValue)) },
            )
        }
    }

    /**
     * Two devices add, move and delete Folders and bookmarks in random orders between syncs. Once both
     * have synced, they hold the same things, and every tree either holds is whole: each parent before
     * its Folders, none deeper than 8, one Folder to a path, every bookmark's Folder there.
     */
    @Test
    fun noOrderOfChangesAndSyncsOnTwoDevicesBreaksTheTree() {
        val random = Random(14)
        val names = listOf("Work", "work", "Clients", "Home")
        var time = 1_000_000L
        var nestedRounds = 0
        repeat(60) {
            val a = Device("a")
            val b = Device("b")
            var position = 1L
            repeat(40) {
                val device = if (random.nextBoolean()) a else b
                val tree = Tree(device.profile)
                val ids = tree.folders.keys.toList()
                val some = ids.randomOrNull(random)?.takeIf { random.nextInt(4) > 0 }
                when (random.nextInt(6)) {
                    0, 1 -> if (some == null || FolderTree.depth(tree.parents(), some.toLong()) < FolderTree.MAX_DEPTH) {
                        tree.folders[tree.next++] = BackupFolder(names.random(random), position++, parent = some)
                    }
                    2 -> ids.randomOrNull(random)?.let { id ->
                        if (FolderTree.canMove(tree.parents(), id.toLong(), some?.toLong())) tree.folders[id] = tree.folders.getValue(id).copy(parent = some, position = position++)
                    }
                    3 -> ids.randomOrNull(random)?.let { id ->
                        val up = tree.folders.remove(id)!!.parent
                        tree.folders.replaceAll { _, folder -> if (folder.parent == id) folder.copy(parent = up) else folder }
                        tree.bookmarks.replaceAll { _, bookmark -> if (bookmark.folder == id) bookmark.copy(folder = up) else bookmark }
                    }
                    4 -> "https://site${random.nextInt(8)}.example/".let { url -> tree.bookmarks[url] = BackupBookmark(url, url, folder = some, position = position++) }
                    else -> tree.bookmarks.keys.randomOrNull(random)?.let { tree.bookmarks.remove(it) }
                }
                device.profile = tree.toProfile(device.profile)
                if (random.nextInt(3) == 0) {
                    device.sync(listOf(a, b), time++)
                    whole(device.profile)
                }
            }
            repeat(2) {
                a.sync(listOf(b), time++)
                b.sync(listOf(a), time++)
            }
            assertEquals(SyncItems.of(a.profile, history = false), SyncItems.of(b.profile, history = false))
            if (a.profile.folders.any { it.parent != null }) nestedRounds++
            whole(a.profile)
            whole(b.profile)
        }
        assertTrue("the devices made Folders within Folders in $nestedRounds rounds", nestedRounds > 20)
    }

    private fun whole(profile: BackupProfile) {
        val parents = profile.folders.map { it.parent }
        assertEquals("each parent comes first", FolderTree.parents(parents), parents)
        val paths = FolderTree.paths(profile.folders.map { it.name }, parents)
        assertTrue("none deeper than 8", paths.all { it.size <= FolderTree.MAX_DEPTH })
        assertEquals("one Folder to a path", paths.size, paths.map(FolderTree::key).toSet().size)
        assertTrue("each bookmark's Folder is there", profile.bookmarks.all { it.folder == null || it.folder in profile.folders.indices })
    }
}
