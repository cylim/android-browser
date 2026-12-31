package app.jrny.browser.sync

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.backup.Backup
import app.jrny.browser.backup.BackupFile
import app.jrny.browser.backup.Backups
import app.jrny.browser.data.BookmarkEntity
import app.jrny.browser.data.HistoryBound
import app.jrny.browser.data.HistoryEntity
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.data.ProfileEntity
import app.jrny.browser.data.SiteSettingEntity
import app.jrny.browser.library.ReadingEntity
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.rules.LinkWrapperRepository
import app.jrny.browser.settings.SettingsRepository
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Two devices, each with its own database, sync through one folder (SPEC, "Sync"; ADR 0014). The
 * folder is a directory on this device in place of one the person picks.
 */
@RunWith(AndroidJUnit4::class)
class SyncTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(context.cacheDir, "sync-test-${System.nanoTime()}")
    private val shared = File(root, "folder").apply { mkdirs() }
    private val scope = MainScope()
    private val devices = mutableListOf<Device>()
    private var clock = 1_800_000_000_000L

    private inner class Device(val name: String, val folder: File = shared, val iterations: Int = 1_000, val machine: String = "") {
        val database = JrnyDatabase.inMemory(context)
        private val prefs = "sync-test-$name-${System.nanoTime()}"
        val store = SyncStore(context.getSharedPreferences(prefs, Context.MODE_PRIVATE), File(root, name), keyAlias = "okapi-sync-test-$name")
        val backups = Backups(
            database.backup(),
            SettingsRepository(context.getSharedPreferences("$prefs-settings", Context.MODE_PRIVATE)),
            LinkWrapperRepository(context.getSharedPreferences("$prefs-wrappers", Context.MODE_PRIVATE)),
        )
        /** How many other devices' files this device read. */
        var reads = 0

        var sync = newSync()

        /** As when Android ends the app: what the last sync read in memory is gone. */
        fun restart() {
            sync = newSync()
        }

        private fun newSync(): Sync {
            val folder = { path: String ->
                val local = LocalFolder(File(path))
                object : SyncFolder by local {
                    override fun read(entry: SyncEntry): ByteArray? = local.read(entry).also { reads++ }
                }
            }
            return Sync(
                store, database.sync(), backups, folderOf = folder, scope,
                openTab = { profile, url, title -> database.tabs().openBehind(profile.value.toLong(), url, 0, title = title) != null },
                now = { clock += 1_000; clock }, iterations = iterations, machine = machine,
            )
        }

        init {
            devices += this
        }

        fun close() {
            database.close()
            store.clear()
            context.deleteSharedPreferences(prefs)
            context.deleteSharedPreferences("$prefs-settings")
            context.deleteSharedPreferences("$prefs-wrappers")
        }

        suspend fun profile(name: String): Long = database.profiles().insertActive(ProfileEntity(name = name, color = "Blue", icon = "Person"))

        suspend fun start(passphrase: String = PASSPHRASE, history: Boolean = false) = sync.start(folder.path, passphrase.toCharArray(), name, history)

        suspend fun profiles() = database.profiles().observeLive().first()

        suspend fun only(name: String) = profiles().single { it.name.equals(name, ignoreCase = true) }

        suspend fun bookmarks(profile: Long) = database.bookmarks().observe(profile).first()
    }

    @After
    fun close() {
        // Its last query ends before the databases close.
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        devices.forEach { it.close() }
        root.deleteRecursively()
    }

    /**
     * With Site settings and Site Rules included on both devices, a site's block comes in at once,
     * while a Site Rule and a permission allowed wait for the person, as an import names them.
     * Added, they come in; declined, they aren't offered again and stay on the device that has
     * them. A block another device removes stays here. A locked Profile's stay out, and a device
     * that leaves them out deletes none of them.
     */
    @Test
    fun siteSettingsAndRulesSyncOnceIncludedAndWhatLoosensWaitsForThePerson() = runBlocking {
        val phone = Device("phone")
        val work = phone.profile("Work")
        val bank = phone.database.profiles().insertActive(ProfileEntity(name = "Bank", color = "Blue", icon = "Person", locked = true))
        val settings = phone.database.siteSettings()
        settings.set(SiteSettingEntity(work, "https://ads.example", "javascript", enabled = false))
        settings.set(SiteSettingEntity(work, "https://maps.example", "location", enabled = true))
        settings.set(SiteSettingEntity(bank, "https://bank.example", "camera", enabled = true))
        phone.database.siteRules().save(null, "mail.example", work, createdAt = 1)
        phone.database.siteRules().save(null, "bank.example", bank, createdAt = 2)
        assertEquals(SyncStart.Started, phone.sync.start(shared.path, PASSPHRASE.toCharArray(), "phone", history = false, sites = true, rules = true))

        // An older device, or one that leaves them out, takes none and deletes none.
        val old = Device("old")
        old.profile("Work")
        assertEquals(SyncStart.Started, old.start())
        phone.sync.syncNow()
        old.sync.syncNow()
        assertTrue(old.database.siteRules().all().isEmpty())
        assertEquals(2, settings.observe(work).first().size)
        assertEquals(2, phone.database.siteRules().all().size)

        val tablet = Device("tablet")
        tablet.profile("Work")
        assertEquals(SyncStart.Started, tablet.sync.start(shared.path, PASSPHRASE.toCharArray(), "tablet", history = false, sites = true, rules = true))
        val tabletWork = tablet.only("work").id
        // The block came in; the allow and the rule wait.
        assertEquals(listOf("https://ads.example" to false), tablet.database.siteSettings().observe(tabletWork).first().map { it.origin to it.enabled })
        assertTrue(tablet.database.siteRules().all().isEmpty())
        val offered = tablet.sync.offers.value
        assertEquals(setOf("mail.example"), offered.mapNotNull { it.pattern }.toSet())
        assertEquals(listOf("https://maps.example"), offered.mapNotNull { it.setting?.origin })
        assertTrue("the locked Profile's stay out", offered.none { it.pattern == "bank.example" || it.setting?.origin == "https://bank.example" })
        assertTrue(offered.all { it.profile.equals("Work", ignoreCase = true) })

        tablet.sync.addOffers()
        assertEquals(listOf("mail.example"), tablet.database.siteRules().all().map { it.pattern })
        assertEquals(setOf("https://ads.example", "https://maps.example"), tablet.database.siteSettings().observe(tabletWork).first().map { it.origin }.toSet())
        assertTrue(tablet.sync.offers.value.isEmpty())

        // A new allow from the phone is declined, and isn't offered again; the phone keeps it.
        settings.set(SiteSettingEntity(work, "https://video.example", "popups", enabled = true))
        phone.sync.syncNow()
        tablet.sync.syncNow()
        assertEquals(listOf("https://video.example"), tablet.sync.offers.value.mapNotNull { it.setting?.origin })
        tablet.sync.declineOffers()
        tablet.sync.syncNow()
        assertTrue(tablet.sync.offers.value.isEmpty())
        phone.sync.syncNow()
        assertTrue(settings.observe(work).first().any { it.origin == "https://video.example" })

        // The phone removes its block: the tablet keeps it.
        settings.delete(work, "https://ads.example", "javascript")
        phone.sync.syncNow()
        tablet.sync.syncNow()
        assertEquals(false, tablet.database.siteSettings().get(tabletWork, "https://ads.example", "javascript"))
    }

    @Test
    fun bookmarksFoldersAndTheReadingListReachTheOtherDeviceAndProfilesOfOneNameJoin() = runBlocking {
        val phone = Device("phone")
        val work = phone.profile("Work")
        val docs = phone.database.bookmarks().addFolder(work, "Docs", createdAt = 1)!!
        val manual = phone.database.bookmarks().add(BookmarkEntity(profileId = work, url = "https://docs.example/manual", title = "Manual", createdAt = 2))!!
        phone.database.bookmarks().move(manual, docs)
        phone.database.readingList().add(ReadingEntity(profileId = work, url = "https://long.example/read", title = "Long read", addedAt = 3))
        phone.database.tabs().open(work, "https://mail.example/inbox", 0)
        phone.database.history().record(HistoryEntity(profileId = work, url = "https://docs.example/manual", title = "Manual", visitedAt = 4), HistoryBound(most = 100))
        assertEquals(SyncStart.Started, phone.start())

        // The tablet never met the phone, and has a Profile of the same name with its own bookmark.
        val tablet = Device("tablet")
        val tabletWork = tablet.profile("work")
        tablet.database.bookmarks().add(BookmarkEntity(profileId = tabletWork, url = "https://news.example/", title = "News", createdAt = 5))
        assertEquals(SyncStart.Started, tablet.start())
        phone.sync.syncNow()

        for (device in listOf(phone, tablet)) {
            val profile = device.only("work")
            assertEquals(device.name, 1, device.profiles().count { it.name.equals("work", ignoreCase = true) })
            assertEquals(device.name, setOf("https://docs.example/manual", "https://news.example/"), device.bookmarks(profile.id).map { it.url }.toSet())
            val folder = device.database.bookmarks().observeFolders(profile.id).first().single()
            assertEquals("Docs", folder.name)
            assertEquals(folder.id, device.bookmarks(profile.id).single { it.url == "https://docs.example/manual" }.folderId)
            assertEquals(listOf("https://long.example/read"), device.database.readingList().observe(profile.id).first().map { it.row.url })
        }
        assertEquals(phone.only("work").syncId, tablet.only("work").syncId)
        // History stays out unless chosen.
        assertTrue(tablet.database.history().observe(tablet.only("work").id, 10).first().isEmpty())
        // The phone's open Tab shows on the tablet, under the phone's name.
        val shown = tablet.sync.otherTabs.value[ProfileId(tablet.only("work").id.toString())].orEmpty()
        assertEquals(listOf("phone"), shown.map { it.device })
        assertEquals(listOf("https://mail.example/inbox"), shown.single().tabs.map { it.url })
        // The file is an encrypted backup: no address in it can be read.
        val file = shared.listFiles()!!.first { it.name == SyncFile.nameOf(phone.store.config!!.device) }.readText()
        assertFalse(file.contains("docs.example"))
        assertTrue(BackupFile.read(file.toByteArray()) is app.jrny.browser.backup.OpenedBackup.Locked)
    }

    /** Each of [profile]'s Folders on [device] as its path, after checking that no Folder is within itself. */
    private suspend fun tree(device: Device, profile: Long): List<String> {
        val folders = device.database.bookmarks().observeFolders(profile).first().associateBy { it.id }
        return folders.values.map { folder ->
            val path = generateSequence(folder) { it.parentId?.let(folders::get) }.take(app.jrny.browser.library.FolderTree.MAX_DEPTH + 1).toList()
            assertTrue("${folder.name} is within itself", path.size <= app.jrny.browser.library.FolderTree.MAX_DEPTH && path.last().parentId == null)
            path.asReversed().joinToString(" > ") { it.name }
        }.sorted()
    }

    @Test
    fun foldersWithinFoldersReachTheOtherDeviceAndCrossedMovesMakeNoCycle() = runBlocking {
        val phone = Device("phone")
        val personal = phone.profile("Personal")
        val marks = phone.database.bookmarks()
        val work = marks.addFolder(personal, "Work", createdAt = 1)!!
        val clients = marks.addFolder(personal, "Clients", createdAt = 1, parentId = work)!!
        marks.move(marks.add(BookmarkEntity(profileId = personal, url = "https://acme.example/", title = "Acme", createdAt = 2))!!, clients)
        val home = marks.addFolder(personal, "Home", createdAt = 1)!!
        assertEquals(SyncStart.Started, phone.start())
        val tablet = Device("tablet")
        tablet.profile("Personal")
        assertEquals(SyncStart.Started, tablet.start())
        val there = tablet.only("Personal").id
        assertEquals(listOf("Home", "Work", "Work > Clients"), tree(tablet, there))
        val tabletFolders = tablet.database.bookmarks().observeFolders(there).first()
        fun on(device: Device, profile: Long, url: String) = runBlocking {
            val folders = device.database.bookmarks().observeFolders(profile).first().associateBy { it.id }
            device.bookmarks(profile).single { it.url == url }.folderId?.let(folders::get)?.name
        }
        assertEquals("Clients", on(tablet, there, "https://acme.example/"))

        // Before either syncs again, the phone puts Home in Work > Clients and the tablet puts Work in Home.
        assertTrue(marks.moveFolder(home, clients))
        assertTrue(tablet.database.bookmarks().moveFolder(tabletFolders.single { it.name == "Work" }.id, tabletFolders.single { it.name == "Home" }.id))
        repeat(2) {
            phone.sync.syncNow()
            tablet.sync.syncNow()
        }
        // Both end the same, with no Folder within itself and one Folder to a path: each move kept
        // its own path, and the parents each path needs stayed.
        val both = listOf("Home", "Home > Work", "Home > Work > Clients", "Work", "Work > Clients", "Work > Clients > Home")
        assertEquals(both, tree(phone, personal))
        assertEquals(both, tree(tablet, there))
        assertEquals("Clients", on(phone, personal, "https://acme.example/"))

        // A Folder deleted on one device goes on the other, with its bookmark going to its parent.
        val inner = phone.database.bookmarks().observeFolders(personal).first().single { it.name == "Clients" && it.id != clients }
        marks.deleteFolder(inner.id)
        repeat(2) {
            phone.sync.syncNow()
            tablet.sync.syncNow()
        }
        val after = listOf("Home", "Home > Work", "Work", "Work > Clients", "Work > Clients > Home")
        assertEquals(after, tree(phone, personal))
        assertEquals(after, tree(tablet, there))
        assertEquals("Work", on(tablet, there, "https://acme.example/"))
    }

    @Test
    fun aDeleteReachesTheOtherDeviceAndALaterEditBringsItBack() = runBlocking {
        val phone = Device("phone")
        val work = phone.profile("Work")
        phone.database.bookmarks().add(BookmarkEntity(profileId = work, url = "https://news.example/", title = "News", createdAt = 1))
        phone.start()
        val tablet = Device("tablet")
        tablet.start()
        val tabletWork = tablet.only("Work").id
        assertEquals(1, tablet.bookmarks(tabletWork).size)

        phone.database.bookmarks().remove(work, "https://news.example/")
        phone.sync.syncNow()
        tablet.sync.syncNow()
        assertTrue(tablet.bookmarks(tabletWork).isEmpty())
        // The deleted page's address isn't kept in the file, only a hash of it.
        val file = BackupFile.unlock(
            BackupFile.read(File(shared, SyncFile.nameOf(phone.store.config!!.device)).readBytes()) as app.jrny.browser.backup.OpenedBackup.Locked,
            PASSPHRASE.toCharArray(),
        )
        assertEquals(1, file.sync!!.deleted.size)
        assertFalse(file.toString().contains("news.example"))

        // Added again on the tablet, later: it comes back on the phone.
        tablet.database.bookmarks().add(BookmarkEntity(profileId = tabletWork, url = "https://news.example/", title = "News again", createdAt = 9))
        tablet.sync.syncNow()
        phone.sync.syncNow()
        assertEquals(listOf("News again"), phone.bookmarks(work).map { it.title })
    }

    @Test
    fun aWrongPassphraseIsRefusedAndADamagedFileDeletesNothing() = runBlocking {
        val phone = Device("phone")
        val work = phone.profile("Work")
        phone.database.bookmarks().add(BookmarkEntity(profileId = work, url = "https://news.example/", title = "News", createdAt = 1))
        phone.start()
        val tablet = Device("tablet")
        assertEquals(SyncStart.WrongPassphrase, tablet.start(passphrase = "another passphrase"))
        assertNull(tablet.store.config)
        assertEquals(SyncStart.Started, tablet.start())
        assertEquals(1, tablet.bookmarks(tablet.only("Work").id).size)

        // The phone's file is half written, as a carrier app may leave it.
        val phoneFile = File(shared, SyncFile.nameOf(phone.store.config!!.device))
        phoneFile.writeBytes(phoneFile.readBytes().copyOf(phoneFile.length().toInt() / 2))
        tablet.sync.syncNow()
        assertEquals(1, tablet.bookmarks(tablet.only("Work").id).size)
        assertEquals(1, tablet.sync.status.value.unreadable)
        assertNull(tablet.sync.status.value.problem)
    }

    @Test
    fun aFolderFloodedBeforeTheFirstJoinCantPassForAWrongPassphrase() = runBlocking {
        val phone = Device("phone")
        phone.database.bookmarks().add(BookmarkEntity(profileId = phone.profile("Work"), url = "https://news.example/", title = "News", createdAt = 1))
        phone.start()
        // Someone else who can write to the folder fills it with newer files, under another passphrase.
        val stranger = BackupFile.write(Backup(createdAt = 0, profiles = emptyList()), "another passphrase".toCharArray(), iterations = 1_000)
        val strangers = (0 until Sync.MAX_FILES).map { n ->
            File(shared, SyncFile.nameOf(java.util.UUID.randomUUID().toString())).apply { writeBytes(stranger) }.also { it.setLastModified(System.currentTimeMillis() + 60_000) }
        }
        // The right passphrase isn't called wrong: the phone's file is there, unread.
        val tablet = Device("tablet")
        assertEquals(SyncStart.FolderCrowded, tablet.start())
        assertNull(tablet.store.config)
        // A wrong one isn't let through either.
        assertEquals(SyncStart.FolderCrowded, tablet.start(passphrase = "a third passphrase"))
        assertNull(tablet.store.config)
        // Once the files the person doesn't know are gone, the right passphrase joins.
        strangers.forEach { it.delete() }
        assertEquals(SyncStart.Started, tablet.start())
        assertEquals(1, tablet.bookmarks(tablet.only("Work").id).size)
    }

    @Test
    fun aFolderFullOfStrangeFilesCostsOneSyncLittleAndHidesNoDevice() = runBlocking {
        val phone = Device("phone")
        val work = phone.profile("Work")
        phone.database.bookmarks().add(BookmarkEntity(profileId = work, url = "https://news.example/", title = "News", createdAt = 1))
        phone.start()
        val tablet = Device("tablet")
        tablet.start()
        assertEquals(1, tablet.bookmarks(tablet.only("Work").id).size)

        // Someone else who can write to the folder fills it with newer files.
        val stranger = BackupFile.write(Backup(createdAt = 0, profiles = emptyList()), "another passphrase".toCharArray(), iterations = 1_000)
        repeat(Sync.MAX_FILES * 3) { n ->
            File(shared, SyncFile.nameOf(java.util.UUID.randomUUID().toString())).apply { writeBytes(stranger) }.setLastModified(System.currentTimeMillis() + 60_000)
        }
        // One opens with the passphrase but asks for more work than any device's file does.
        val greedy = Device("greedy", iterations = BackupFile.ITERATIONS + 1)
        greedy.database.bookmarks().add(BookmarkEntity(profileId = greedy.profile("Work"), url = "https://greedy.example/", title = "Greedy", createdAt = 2))
        greedy.start()
        phone.database.bookmarks().add(BookmarkEntity(profileId = work, url = "https://mail.example/", title = "Mail", createdAt = 3))
        phone.sync.syncNow()
        // And as copies of the phone's file, under its id, as a carrier app names them, which the
        // phone itself would remove at its next sync.
        val phoneName = SyncFile.nameOf(phone.store.config!!.device).removeSuffix(".json")
        repeat(Sync.MAX_FILES) { n ->
            File(shared, "$phoneName.sync-conflict-20261226-1010$n-ABCDEFG.json").apply { writeBytes(stranger) }.setLastModified(System.currentTimeMillis() + 60_000)
        }

        tablet.restart()
        tablet.reads = 0
        tablet.sync.syncNow()
        // The phone, which the tablet merged before, is read before the newest strangers.
        assertEquals(setOf("https://news.example/", "https://mail.example/"), tablet.bookmarks(tablet.only("Work").id).map { it.url }.toSet())
        assertTrue("Read ${tablet.reads} files", tablet.reads <= Sync.MAX_FILES)
        assertNull(tablet.sync.status.value.problem)
        assertEquals(1, tablet.sync.status.value.devices)
    }

    @Test
    fun aProfileWithALockIsNeitherWrittenNorChanged() = aHeldProfileIsNeitherWrittenNorChanged(locked = true, clearOnClose = false)

    @Test
    fun aProfileClearedWhenOkapiClosesIsNeitherWrittenNorChanged() = aHeldProfileIsNeitherWrittenNorChanged(locked = false, clearOnClose = true)

    private fun aHeldProfileIsNeitherWrittenNorChanged(locked: Boolean, clearOnClose: Boolean) = runBlocking {
        val phone = Device("phone")
        val work = phone.profile("Work")
        phone.database.bookmarks().add(BookmarkEntity(profileId = work, url = "https://news.example/", title = "News", createdAt = 1))
        phone.start()
        val tablet = Device("tablet")
        tablet.start()
        val tabletWork = tablet.only("Work")
        tablet.database.profiles().update(tabletWork.id, tabletWork.name, tabletWork.color, tabletWork.icon, tabletWork.tint, locked, clearOnClose)
        tablet.database.tabs().open(tabletWork.id, "https://secret.example/", 0)
        tablet.database.bookmarks().add(BookmarkEntity(profileId = tabletWork.id, url = "https://private.example/", title = "Private", createdAt = 2))
        phone.database.bookmarks().add(BookmarkEntity(profileId = work, url = "https://later.example/", title = "Later", createdAt = 3))
        phone.sync.syncNow()
        tablet.sync.syncNow()
        phone.sync.syncNow()

        assertEquals(setOf("https://news.example/", "https://private.example/"), tablet.bookmarks(tabletWork.id).map { it.url }.toSet())
        assertEquals(setOf("https://news.example/", "https://later.example/"), phone.bookmarks(work).map { it.url }.toSet())
        assertTrue(phone.sync.otherTabs.value.isEmpty())
        val tabletFile = BackupFile.unlock(
            BackupFile.read(File(shared, SyncFile.nameOf(tablet.store.config!!.device)).readBytes()) as app.jrny.browser.backup.OpenedBackup.Locked,
            PASSPHRASE.toCharArray(),
            sync = true,
        )
        assertTrue(tabletFile.profiles.none { it.name == "Work" })
    }

    @Test
    fun aRemovedFolderStopsSyncAndChangesNothing() = runBlocking {
        val own = File(root, "own").apply { mkdirs() }
        val phone = Device("phone", folder = own)
        val work = phone.profile("Work")
        phone.database.bookmarks().add(BookmarkEntity(profileId = work, url = "https://news.example/", title = "News", createdAt = 1))
        phone.start()
        own.deleteRecursively()
        phone.sync.syncNow()
        assertEquals(SyncProblem.FolderGone, phone.sync.status.value.problem)
        assertEquals(1, phone.bookmarks(work).size)
    }

    @Test
    fun thePassphraseIsKeptUnderAKeystoreKeyAndHistoryComesWhenChosen() = runBlocking {
        val phone = Device("phone")
        val work = phone.profile("Work")
        phone.database.history().record(HistoryEntity(profileId = work, url = "https://docs.example/", title = "Docs", visitedAt = 4), HistoryBound(most = 100))
        phone.start(history = true)
        assertEquals(PASSPHRASE, phone.store.passphrase()?.concatToString())
        val prefsFile = File(context.dataDir, "shared_prefs").listFiles()!!.filter { it.name.startsWith("sync-test-phone") }
        assertTrue(prefsFile.isNotEmpty())
        prefsFile.forEach { assertFalse(it.readText().contains(PASSPHRASE)) }

        val tablet = Device("tablet")
        tablet.start(history = true)
        val visits = tablet.database.history().observe(tablet.only("Work").id, 10).first()
        assertEquals(listOf("https://docs.example/"), visits.map { it.url })
    }

    @Test
    fun visitsClearedWhenOkapiClosesStayOnTheOtherDeviceAndComeBackOnceTheSwitchIsOff() = runBlocking {
        val phone = Device("phone")
        val work = phone.profile("Work")
        phone.database.history().record(HistoryEntity(profileId = work, url = "https://docs.example/", title = "Docs", visitedAt = 4), HistoryBound(most = 100))
        phone.start(history = true)
        val tablet = Device("tablet")
        tablet.start(history = true)
        val tabletWork = tablet.only("Work")
        suspend fun visits(device: Device, profile: Long) = device.database.history().observe(profile, 10).first().map { it.url }
        assertEquals(listOf("https://docs.example/"), visits(tablet, tabletWork.id))

        // The phone's Work clears when Okapi closes, and Okapi closes.
        val phoneWork = phone.only("Work")
        phone.database.profiles().update(phoneWork.id, phoneWork.name, phoneWork.color, phoneWork.icon, phoneWork.tint, false, true)
        phone.sync.syncNow()
        phone.database.history().clear(work, Long.MIN_VALUE)
        phone.sync.syncNow()
        // Turned off, it catches up and sends no delete.
        phone.database.profiles().update(phoneWork.id, phoneWork.name, phoneWork.color, phoneWork.icon, phoneWork.tint, false, false)
        phone.sync.syncNow()
        tablet.sync.syncNow()
        phone.sync.syncNow()
        assertEquals(listOf("https://docs.example/"), visits(tablet, tabletWork.id))
        assertEquals(listOf("https://docs.example/"), visits(phone, work))
    }

    @Test
    fun aSentTabOpensOnceOnTheOtherDeviceAndWaitsThereWhileItsProfileIsLocked() = runBlocking {
        val phone = Device("phone")
        val work = phone.profile("Work")
        assertEquals(SyncStart.Started, phone.start())
        val tablet = Device("tablet")
        tablet.profile("Work")
        assertEquals(SyncStart.Started, tablet.start())
        phone.sync.syncNow()
        val tabletId = tablet.store.config!!.device
        assertEquals(listOf(tabletId to "tablet"), phone.sync.devices.value.map { it.id to it.name })

        fun tabs(device: Device) = runBlocking { device.database.tabs().observe(device.only("work").id).first().map { it.url } }
        val before = tabs(tablet)
        // An older phone may send a tracking id along; the Tab opens without it.
        assertTrue(phone.sync.send(ProfileId(work.toString()), "https://shop.example/cart?fbclid=1", "Cart", tabletId))
        phone.sync.syncNow()
        // The address travels encrypted.
        val file = shared.listFiles()!!.first { it.name == SyncFile.nameOf(phone.store.config!!.device) }.readText()
        assertFalse(file.contains("shop.example"))

        // While the tablet's Work has its lock on, the Tab waits.
        val tabletWork = tablet.only("work")
        tablet.database.profiles().update(tabletWork.id, tabletWork.name, tabletWork.color, tabletWork.icon, tabletWork.tint, locked = true, clearOnClose = false)
        tablet.sync.syncNow()
        assertEquals(before, tabs(tablet))
        tablet.database.profiles().update(tabletWork.id, tabletWork.name, tabletWork.color, tabletWork.icon, tabletWork.tint, locked = false, clearOnClose = false)
        tablet.sync.syncNow()
        assertEquals(before + "https://shop.example/cart", tabs(tablet))

        // It opens once, even after the app restarts, and the phone lets it go once the tablet says so.
        tablet.restart()
        tablet.sync.syncNow()
        assertEquals(before + "https://shop.example/cart", tabs(tablet))
        phone.sync.syncNow()
        assertTrue(phone.store.sends().pending.isEmpty())
        tablet.sync.syncNow()
        assertEquals(before + "https://shop.example/cart", tabs(tablet))
    }

    /**
     * The tablet forgets an opened Tab 28 days later. A sender's file that was never written
     * again, or an old copy of it put back, still lists the Tab then, and it doesn't open again.
     */
    @Test
    fun aSentTabStillListedAfterTheReceiverForgotItDoesntOpenAgain() = runBlocking {
        val phone = Device("phone")
        val work = phone.profile("Work")
        assertEquals(SyncStart.Started, phone.start())
        val tablet = Device("tablet")
        tablet.profile("Work")
        assertEquals(SyncStart.Started, tablet.start())
        phone.sync.syncNow()
        val tabletId = tablet.store.config!!.device
        assertTrue(phone.sync.send(ProfileId(work.toString()), "https://shop.example/cart", "Cart", tabletId))
        phone.sync.syncNow()

        fun tabs() = runBlocking { tablet.database.tabs().observe(tablet.only("work").id).first().map { it.url } }
        tablet.sync.syncNow()
        val opened = tabs()
        assertEquals(1, opened.count { it == "https://shop.example/cart" })

        // The phone stays away, so its file keeps the Tab. The tablet syncs on, past 28 days.
        clock += 29L * 24 * 60 * 60 * 1000
        tablet.sync.syncNow()
        assertTrue("the tablet still remembers the Tab", tablet.store.sends().opened.isEmpty())
        tablet.sync.syncNow()
        assertEquals("the Tab opened again", opened, tabs())
    }

    @Test
    fun nothingIsSentFromAProfileWithALock() = runBlocking {
        val phone = Device("phone")
        val work = phone.profile("Work")
        assertEquals(SyncStart.Started, phone.start())
        val row = phone.only("work")
        phone.database.profiles().update(row.id, row.name, row.color, row.icon, row.tint, locked = true, clearOnClose = false)
        assertFalse(phone.sync.send(ProfileId(work.toString()), "https://shop.example/cart", "Cart", "another-device"))
        assertTrue(phone.store.sends().pending.isEmpty())
    }

    /**
     * A carrier app keeps two versions of the phone's file, as Syncthing does after a conflict:
     * the older under the file's name, the newer as a copy. Both are the phone, and the tablet
     * merges both. A copy of a device's own file is removed by that device, which wrote it.
     */
    @Test
    fun aCarriersCopyOfAFileIsTheSameDeviceAndLosesNothing() = runBlocking {
        val phone = Device("phone")
        val work = phone.profile("Work")
        phone.database.bookmarks().add(BookmarkEntity(profileId = work, url = "https://news.example/", title = "News", createdAt = 1))
        phone.database.tabs().openBehind(work, "https://open.example/", 0)
        assertEquals(SyncStart.Started, phone.start())
        val phoneId = phone.store.config!!.device
        val phoneFile = File(shared, SyncFile.nameOf(phoneId))
        val older = phoneFile.readBytes()
        phone.database.bookmarks().add(BookmarkEntity(profileId = work, url = "https://mail.example/", title = "Mail", createdAt = 2))
        phone.sync.syncNow()
        File(shared, SyncFile.nameOf(phoneId).removeSuffix(".json") + ".sync-conflict-20261226-101010-ABCDEFG.json").writeBytes(phoneFile.readBytes())
        phoneFile.writeBytes(older)

        val tablet = Device("tablet")
        tablet.profile("Work")
        assertEquals(SyncStart.Started, tablet.start())
        val tabletId = tablet.store.config!!.device
        val tabletCopy = File(shared, "okapi-sync-$tabletId (1).json").apply { writeBytes(File(shared, SyncFile.nameOf(tabletId)).readBytes()) }
        tablet.sync.syncNow()
        assertEquals(setOf("https://news.example/", "https://mail.example/"), tablet.bookmarks(tablet.only("Work").id).map { it.url }.toSet())
        assertEquals(listOf(phoneId), tablet.sync.devices.value.map { it.id })
        assertEquals("one heading for the phone", 1, tablet.sync.otherTabs.value.values.flatten().size)
        assertEquals(0, tablet.sync.status.value.unreadable)
        assertFalse("the tablet kept the copy of its own file", tabletCopy.exists())

        phone.sync.syncNow()
        assertEquals(0, phone.sync.status.value.unreadable)
        assertEquals(setOf(SyncFile.nameOf(phoneId), SyncFile.nameOf(tabletId)), shared.list()!!.toSet())
    }

    /**
     * The phone's data is cleared, and sync is turned on again: a new device id. Its old file
     * carries the phone's mark, so the phone takes what it held, opens a Tab sent to it, with the
     * sent title, and removes it. Neither device then offers the old one.
     */
    @Test
    fun aPhoneWhoseDataWasClearedKnowsItsOldFileAndTakesItsTabs() = runBlocking {
        val phone = Device("phone", machine = "phone-mark")
        phone.database.bookmarks().add(BookmarkEntity(profileId = phone.profile("Work"), url = "https://news.example/", title = "News", createdAt = 1))
        assertEquals(SyncStart.Started, phone.start())
        val oldId = phone.store.config!!.device
        val tablet = Device("tablet", machine = "tablet-mark")
        val tabletWork = tablet.profile("Work")
        assertEquals(SyncStart.Started, tablet.start())
        assertTrue(tablet.sync.send(ProfileId(tabletWork.toString()), "https://shop.example/cart", "Cart", oldId))
        tablet.sync.syncNow()

        val again = Device("phone-again", machine = "phone-mark")
        val work = again.profile("Work")
        assertEquals(SyncStart.Started, again.start())
        val newId = again.store.config!!.device
        assertTrue(newId != oldId)
        assertEquals(setOf("https://news.example/"), again.bookmarks(again.only("Work").id).map { it.url }.toSet())
        val opened = again.database.tabs().observe(work).first().single { it.url == "https://shop.example/cart" }
        assertEquals("Cart", opened.title)
        assertEquals(listOf(tablet.store.config!!.device), again.sync.devices.value.map { it.id })
        assertFalse("the old file stayed", File(shared, SyncFile.nameOf(oldId)).exists())

        tablet.sync.syncNow()
        assertEquals(listOf(newId), tablet.sync.devices.value.map { it.id })
    }

    @Test
    fun aDeviceThatNoLongerSyncsCanBeRemovedAndWhatItBroughtStays() = runBlocking {
        val phone = Device("phone")
        val work = phone.profile("Work")
        phone.database.bookmarks().add(BookmarkEntity(profileId = work, url = "https://news.example/", title = "News", createdAt = 1))
        phone.database.tabs().openBehind(work, "https://open.example/", 0)
        assertEquals(SyncStart.Started, phone.start())
        val phoneId = phone.store.config!!.device
        val tablet = Device("tablet")
        assertEquals(SyncStart.Started, tablet.start())
        val seen = tablet.sync.devices.value.single()
        assertEquals(phoneId, seen.id)
        // When the phone last wrote its file, by the phone's clock, which the test's runs.
        assertTrue("last synced ${seen.lastSynced}", seen.lastSynced in 1_800_000_000_000L..clock)

        tablet.sync.remove(phoneId)
        assertFalse(File(shared, SyncFile.nameOf(phoneId)).exists())
        assertTrue(tablet.sync.devices.value.isEmpty())
        assertTrue(tablet.sync.otherTabs.value.isEmpty())
        assertEquals(1, tablet.bookmarks(tablet.only("Work").id).size)
    }

    private companion object {
        const val PASSPHRASE = "correct horse battery"
    }
}
