package app.jrny.browser.backup

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.data.BookmarkEntity
import app.jrny.browser.data.HistoryBound
import app.jrny.browser.data.HistoryEntity
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.data.ProfileEntity
import app.jrny.browser.data.ProfileRows
import app.jrny.browser.data.ShortcutEntity
import app.jrny.browser.data.SiteSettingEntity
import app.jrny.browser.rules.LinkWrapper
import app.jrny.browser.rules.LinkWrapperList
import app.jrny.browser.rules.LinkWrapperRepository
import app.jrny.browser.rules.LinkWrappers
import app.jrny.browser.settings.DnsProvider
import app.jrny.browser.settings.SearchEngine
import app.jrny.browser.settings.SecureDns
import app.jrny.browser.settings.SettingsRepository
import app.jrny.browser.settings.ThemeChoice
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Backups of what the app keeps, and how they are merged or replace what is here (SPEC, "Backup"). */
@RunWith(AndroidJUnit4::class)
class BackupsTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val files = mutableListOf<String>()
    private val databases = mutableListOf<JrnyDatabase>()

    private inner class Device {
        val database = JrnyDatabase.inMemory(context).also { databases += it }
        val settings = SettingsRepository(context.getSharedPreferences("test-backup-${System.nanoTime()}".also { files += it }, Context.MODE_PRIVATE))
        val linkWrappers = LinkWrapperRepository(context.getSharedPreferences("test-backup-${System.nanoTime()}".also { files += it }, Context.MODE_PRIVATE))
        val backups = Backups(database.backup(), settings, linkWrappers, now = { 42 })

        suspend fun profile(name: String, color: String = "Blue", icon: String = "Person", tint: String = "Medium"): Long =
            database.profiles().insertActive(ProfileEntity(name = name, color = color, icon = icon, tint = tint))
    }

    @After
    fun close() {
        databases.forEach { it.close() }
        files.forEach { context.deleteSharedPreferences(it) }
    }

    /** What a Profile holds, without the places of its bookmarks and Folders, which a restore renumbers. */
    private fun BackupProfile.placeless() = copy(
        folders = folders.map { it.copy(position = 0) },
        bookmarks = bookmarks.map { it.copy(position = 0) },
    )

    /** A device with two Profiles that use everything a backup holds; Work is active. */
    private suspend fun filledDevice(): Device {
        val device = Device()
        val db = device.database
        val personal = device.profile("Personal", icon = "emoji:🏠")
        db.bookmarks().add(BookmarkEntity(profileId = personal, url = "https://news.example/", title = "News", createdAt = 1))
        val docs = db.bookmarks().addFolder(personal, "Docs", createdAt = 2)!!
        val manual = db.bookmarks().add(BookmarkEntity(profileId = personal, url = "https://docs.example/manual", title = "Manual", createdAt = 3))!!
        db.bookmarks().move(manual, docs)
        db.bookmarks().setCollapsed(docs, true)
        db.bookmarks().setFolderColor(docs, "Teal")
        db.tabs().open(personal, null, 0)
        val pinned = db.tabs().openPinned(manual, 0, shared = false)!!.id
        db.tabs().saveScroll(pinned, 640)
        val shop = db.tabs().open(personal, "https://shop.example/cart", 0)
        db.tabs().setFolder(shop, docs)
        db.history().record(HistoryEntity(profileId = personal, url = "https://news.example/", title = "News", visitedAt = 10), HistoryBound(most = 100))
        db.history().record(HistoryEntity(profileId = personal, url = "https://docs.example/manual", title = "Manual", visitedAt = 20), HistoryBound(most = 100))
        db.siteSettings().set(SiteSettingEntity(personal, "https://meet.example", "camera", true))
        db.siteSettings().set(SiteSettingEntity(personal, "https://meet.example", "desktop", false))
        db.siteSettings().set(SiteSettingEntity(personal, "https://news.example", "zoom", true, level = 125))
        db.readingList().add(app.jrny.browser.library.ReadingEntity(profileId = personal, url = "https://long.example/read", title = "Long read", addedAt = 5, readAt = 6))

        val work = device.profile("Work", color = "Teal", icon = "Build", tint = "Strong")
        db.tabs().open(work, "https://mail.work.example/", 0)
        db.siteRules().save(null, "work.example", work, createdAt = 7)
        // Work's sites push, and one has a subscription, whose keys stay on the device.
        db.profiles().setPush(work, true)
        db.profiles().update(work, "Work", "Teal", "Build", "Strong", locked = false, clearOnClose = true)
        db.pushSubscriptions().insert(
            app.jrny.browser.data.PushSubscriptionEntity(
                "token-1", work, "https://mail.work.example/", "org.example.ntfy", "https://push.example/1",
                byteArrayOf(4), byteArrayOf(1, 2, 3), byteArrayOf(9), null,
            ),
        )
        device.settings.update {
            it.copy(
                searchEngine = SearchEngine.Brave, theme = ThemeChoice.Dark, compactTabs = true, tabGrid = true, addressBarTop = true, textFollowsDevice = false, textZoom = 130,
                httpsOnly = true, globalPrivacyControl = false, hideCookieNotices = false, privatePasswordFill = true, trustDeviceCertificates = true, secureDns = SecureDns(DnsProvider.Custom, "https://dns.example/q", strict = true),
                pushDistributor = "org.example.ntfy", checkForUpdates = true, autoplay = app.jrny.browser.site.Autoplay.BlockAll,
                listenRate = 175, homepage = "https://intranet.example/", blockedPermissions = setOf(app.jrny.browser.site.SiteSetting.Notifications, app.jrny.browser.site.SiteSetting.Location),
            )
        }
        return device
    }

    /** A first launch: one empty Profile named Personal. */
    private suspend fun freshDevice(): Device = Device().apply {
        database.profiles().insertActive(ProfileEntity(id = 1, name = "Personal", color = "Blue", icon = "Person"))
        database.tabs().ensureOne(1)
    }

    @Test
    fun aBackupHoldsEveryProfileWithWhatItKeeps() = runBlocking {
        val backup = filledDevice().backups.snapshot()
        assertEquals(42L, backup.createdAt)
        assertEquals(listOf("Personal", "Work"), backup.profiles.map { it.name })
        val (personal, work) = backup.profiles
        assertEquals("🏠", personal.emoji)
        assertEquals("Person", personal.icon)
        assertEquals(false, personal.active)
        assertEquals(true, work.active)
        assertEquals("Strong", work.tint)
        assertEquals(listOf(false, true), backup.profiles.map { it.push })
        assertEquals(listOf(false, true), backup.profiles.map { it.clearOnClose })
        assertEquals(listOf(BackupFolder("Docs", position = 2, collapsed = true, createdAt = 2, color = "Teal")), personal.folders)
        assertEquals(listOf("https://news.example/" to null, "https://docs.example/manual" to 0), personal.bookmarks.map { it.url to it.folder })
        assertEquals(listOf(null, "https://docs.example/manual", "https://shop.example/cart"), personal.tabs.map { it.url })
        assertEquals("https://docs.example/manual", personal.tabs[1].pinned)
        assertEquals(640, personal.tabs[1].scrollY)
        assertEquals(listOf(false, false, true), personal.tabs.map { it.selected })
        assertEquals(listOf(null, null, 0), personal.tabs.map { it.folder })
        assertEquals(listOf(10L, 20L), personal.history.map { it.visitedAt })
        assertEquals(3, personal.siteSettings.size)
        assertTrue(BackupSiteSetting("https://news.example", "zoom", true, level = 125) in personal.siteSettings)
        assertEquals(listOf(BackupReading("https://long.example/read", "Long read", addedAt = 5, readAt = 6)), personal.readingList)
        assertEquals(listOf(BackupSiteRule("work.example", createdAt = 7)), work.siteRules)
        assertEquals("Brave", backup.settings.searchEngine)
        assertEquals(130, backup.settings.textZoom)
        assertEquals(false, backup.settings.textFollowsDevice)
    }

    @Test
    fun replacingOnAFreshInstallBringsBackEverythingAsItWas() = runBlocking {
        val source = filledDevice().backups.snapshot()
        // Through the file, as a person would carry it.
        val carried = (BackupFile.read(BackupFile.write(source, password = null)) as OpenedBackup.Plain).backup
        val target = freshDevice()

        val imported = target.backups.restore(carried, ImportMode.Replace, allows = true)

        assertEquals(listOf(app.jrny.browser.profile.ProfileId("1")), imported.replaced)
        assertEquals(listOf(1L), target.database.profiles().pendingIds())
        val restored = target.backups.snapshot()
        assertEquals(source.profiles.map { it.placeless() }, restored.profiles.map { it.placeless() })
        assertEquals(source.settings, restored.settings)
        assertTrue(target.settings.settings.value.tabGrid)
        assertTrue(target.settings.settings.value.checkForUpdates)
        assertEquals(175, target.settings.settings.value.listenRate)
        assertEquals("https://intranet.example/", target.settings.settings.value.homepage)
        assertTrue(target.settings.settings.value.trustDeviceCertificates)
        assertEquals(app.jrny.browser.site.Autoplay.BlockAll, target.settings.settings.value.autoplay)
        assertEquals(setOf(app.jrny.browser.site.SiteSetting.Notifications, app.jrny.browser.site.SiteSetting.Location), target.settings.settings.value.blockedPermissions)
        assertEquals(SearchEngine.Brave, target.settings.settings.value.searchEngine)
        // Which Profiles push comes along; the distributor, an app on the other device, and the subscriptions don't.
        assertEquals(listOf(false, true), restored.profiles.map { it.push })
        assertEquals(listOf(false, true), restored.profiles.map { it.clearOnClose })
        assertEquals(null, target.settings.settings.value.pushDistributor)
        assertTrue(target.database.pushSubscriptions().all().isEmpty())
        assertFalse(String(BackupFile.write(source, password = null)).contains("push.example"))
    }

    @Test
    fun theirOwnSearchEngineGoesWithTheBackup() = runBlocking {
        val kagi = app.jrny.browser.settings.CustomSearch.parse("https://kagi.com/search?q=%s")!!
        val source = filledDevice().apply { settings.update { it.copy(searchEngine = kagi) } }.backups.snapshot()
        assertEquals("https://kagi.com/search?q=%s", source.settings.searchEngine)
        val carried = (BackupFile.read(BackupFile.write(source, password = null)) as OpenedBackup.Plain).backup
        val target = freshDevice()
        target.backups.restore(carried, ImportMode.Replace, allows = false)
        assertEquals(kagi, target.settings.settings.value.searchEngine)
        assertEquals(listOf(kagi), target.settings.settings.value.customSearches)
    }

    @Test
    fun everyEngineOfTheirOwnGoesWithTheBackupWithItsKeywordAndSuggestions() = runBlocking {
        val searx = app.jrny.browser.settings.CustomSearch.of("https://searx.example.org/search?q=%s", "sx", "https://searx.example.org/ac?q=%s")!!
        val kagi = app.jrny.browser.settings.CustomSearch.of("https://kagi.com/search?q=%s", "k")!!
        val source = filledDevice().apply { settings.update { it.copy(searchEngine = kagi, customSearches = listOf(searx, kagi)) } }.backups.snapshot()
        val carried = (BackupFile.read(BackupFile.write(source, password = null)) as OpenedBackup.Plain).backup
        val target = freshDevice()
        target.backups.restore(carried, ImportMode.Replace, allows = false)
        assertEquals(listOf(searx, kagi), target.settings.settings.value.customSearches)
        assertEquals(kagi, target.settings.settings.value.searchEngine)
    }

    @Test
    fun readerViewsStyleAndTheLanguagesAlwaysTranslatedGoWithTheBackup() = runBlocking {
        val reader = app.jrny.browser.settings.ReaderStyle(app.jrny.browser.settings.ReaderFont.Sans, 130, app.jrny.browser.settings.ReaderBackground.Dark)
        val source = filledDevice().apply { settings.update { it.copy(reader = reader, alwaysTranslate = setOf("es"), websiteLanguages = listOf("de", "en")) } }.backups.snapshot()
        val carried = (BackupFile.read(BackupFile.write(source, password = null)) as OpenedBackup.Plain).backup
        val target = freshDevice()
        target.backups.restore(carried, ImportMode.Replace, allows = false)
        assertEquals(reader, target.settings.settings.value.reader)
        assertEquals(setOf("es"), target.settings.settings.value.alwaysTranslate)
        assertEquals(listOf("de", "en"), target.settings.settings.value.websiteLanguages)
    }

    @Test
    fun replacingDeletesTheProfilesHereAndTellsTheirShortcuts() = runBlocking {
        val source = filledDevice().backups.snapshot()
        val target = freshDevice()
        val other = target.profile("Old")
        target.database.shortcuts().add(ShortcutEntity("shortcut-1", other, "https://old.example/", "Old", 1))
        target.database.siteRules().save(null, "work.example", other, createdAt = 1)

        val imported = target.backups.restore(source, ImportMode.Replace, allows = true)

        assertEquals(listOf("1", other.toString()), imported.replaced.map { it.value })
        assertEquals(listOf("shortcut-1"), imported.shortcuts)
        // The backup's rule for the same pattern takes the place of the deleted Profile's.
        val work = target.backups.snapshot().profiles.single { it.name == "Work" }
        assertEquals(listOf("work.example"), work.siteRules.map { it.pattern })
    }

    /**
     * Before an import, the dialog hears each Site Rule of the backup with the Profile it opens
     * links in, whether a Merge adds that Profile, and the sites a Merge adds Link Wrappers for.
     */
    @Test
    fun anImportSaysWhichSiteRulesAndLinkWrappersItAdds() = runBlocking {
        val target = Device()
        val personal = target.profile("Personal")
        target.database.siteRules().save(null, "work.example", personal, createdAt = 1)
        val stranger = Backup(
            createdAt = 1,
            profiles = listOf(
                BackupProfile(name = "personal", color = "Blue", icon = "Person", siteRules = listOf(BackupSiteRule("shop.example"), BackupSiteRule("work.example"))),
                BackupProfile(name = "Personal 2", color = "Blue", icon = "Person", siteRules = listOf(BackupSiteRule("*.mybank.example"), BackupSiteRule("shop.example"))),
            ),
            linkWrappers = BackupLinkWrappers(own = listOf(BackupLinkWrapper("urldefense.example", listOf("u")))),
        )
        val adds = target.backups.importAdds(stranger)
        assertEquals(
            listOf(
                AddedSiteRule("shop.example", "Personal", newProfile = false, onMerge = true),
                AddedSiteRule("work.example", "Personal", newProfile = false, onMerge = false),
                AddedSiteRule("*.mybank.example", "Personal 2", newProfile = true, onMerge = true),
            ),
            adds.siteRules,
        )
        assertEquals(listOf("urldefense.example"), adds.mergeLinkWrappers)
        // What the dialog said is what the Merge does.
        target.backups.restore(stranger, ImportMode.Merge, allows = false)
        val after = target.backups.snapshot().profiles
        assertEquals(listOf("Personal", "Personal 2"), after.map { it.name })
        assertEquals(listOf("work.example", "shop.example"), after[0].siteRules.map { it.pattern })
        assertEquals(listOf("*.mybank.example"), after[1].siteRules.map { it.pattern })
        assertEquals(emptyList<String>(), target.backups.importAdds(stranger).mergeLinkWrappers)
    }

    @Test
    fun mergingAddsOnlyWhatIsMissingAndChangesNothingHere() = runBlocking {
        val target = Device()
        val db = target.database
        val personal = target.profile("Personal", color = "Red")
        db.bookmarks().add(BookmarkEntity(profileId = personal, url = "https://news.example/", title = "My news", createdAt = 1))
        val docs = db.bookmarks().addFolder(personal, "docs", createdAt = 1)!!
        db.tabs().open(personal, "https://shop.example/cart", 0)
        db.history().record(HistoryEntity(profileId = personal, url = "https://news.example/", visitedAt = 10), HistoryBound(most = 100))
        db.siteRules().save(null, "work.example", personal, createdAt = 1)
        target.settings.update { it.copy(searchEngine = SearchEngine.Bing) }
        val before = target.backups.snapshot()

        val source = filledDevice().backups.snapshot()
        val imported = target.backups.restore(source, ImportMode.Merge, allows = true)

        assertEquals(Restored(emptyList(), emptyList()), imported)
        val after = target.backups.snapshot()
        assertEquals(listOf("Personal", "Work"), after.profiles.map { it.name })
        val merged = after.profiles[0]
        // Its look, its bookmark's title, its Folder, its selected Tab and the Active Profile stay.
        assertEquals("Red", merged.color)
        assertEquals(null, merged.emoji)
        assertEquals(true, merged.active)
        assertEquals("My news", merged.bookmarks.single { it.url == "https://news.example/" }.title)
        assertEquals(listOf("docs"), merged.folders.map { it.name })
        val manual = merged.bookmarks.single { it.url == "https://docs.example/manual" }
        assertEquals(0, manual.folder)
        assertEquals(docs, db.bookmarks().observeFolders(personal).first().single().id)
        // Bookmarks that were here come first.
        assertEquals("https://news.example/", merged.bookmarks.first().url)
        // The same Tab isn't opened twice, an empty one isn't added, and the shown one stays shown.
        assertEquals(listOf("https://shop.example/cart", "https://docs.example/manual"), merged.tabs.map { it.url })
        assertEquals("https://shop.example/cart", merged.tabs.single { it.selected }.url)
        assertEquals("https://docs.example/manual", merged.tabs[1].pinned)
        assertEquals(listOf(10L, 20L), merged.history.map { it.visitedAt })
        assertEquals(3, merged.siteSettings.size)
        assertEquals(listOf("https://long.example/read"), merged.readingList.map { it.url })
        // A pattern names one Profile: the rule here wins.
        assertEquals(listOf("work.example"), merged.siteRules.map { it.pattern })
        assertEquals(emptyList<BackupSiteRule>(), after.profiles[1].siteRules)
        assertEquals("Teal", after.profiles[1].color)
        // Settings are taken only when replacing.
        assertEquals(before.settings, after.settings)
    }

    @Test
    fun mergingNeverRemovesAVisitHereAndAddsOnlyTheNewestThatFit() = runBlocking {
        val target = Device()
        val personal = target.profile("Personal")
        listOf(1L, 2L).forEach { target.database.history().record(HistoryEntity(profileId = personal, url = "https://here.example/$it", visitedAt = it), HistoryBound(most = 100)) }
        val incoming = ProfileRows(
            ProfileEntity(name = "Personal", color = "Blue", icon = "Person"),
            history = listOf(0L, 5L, 6L).map { HistoryEntity(profileId = 0, url = "https://there.example/$it", visitedAt = it) },
        )

        target.database.backup().restore(listOf(incoming), replace = false, keepVisits = 3)

        val visits = target.backups.snapshot().profiles.single().history.map { it.url }
        assertEquals(listOf("https://here.example/1", "https://here.example/2", "https://there.example/6"), visits)
    }

    @Test
    fun mergingDoesNotMakeABookmarkHereAPinnedTab() = runBlocking {
        val target = Device()
        val personal = target.profile("Personal")
        target.database.bookmarks().add(BookmarkEntity(profileId = personal, url = "https://docs.example/manual", title = "Mine", createdAt = 1))
        target.database.tabs().open(personal, "https://shop.example/cart", 0)
        val source = filledDevice().backups.snapshot()

        target.backups.restore(source, ImportMode.Merge, allows = true)

        val merged = target.backups.snapshot().profiles.first { it.name == "Personal" }
        val manual = merged.tabs.single { it.url == "https://docs.example/manual" }
        assertEquals(null, manual.pinned)
    }

    @Test
    fun mergingTheSameBackupTwiceAddsNothingTheSecondTime() = runBlocking {
        val source = filledDevice().backups.snapshot()
        val target = freshDevice()
        target.backups.restore(source, ImportMode.Merge, allows = true)
        val once = target.backups.snapshot()
        target.backups.restore(source, ImportMode.Merge, allows = true)
        assertEquals(once, target.backups.snapshot())
    }

    @Test
    fun aFoldersColorComesBackAndOneThisVersionDoesNotKnowIsNone() = runBlocking {
        val crafted = Backup(
            createdAt = 0,
            profiles = listOf(
                BackupProfile(name = "Personal", color = "Blue", icon = "Person", folders = listOf(BackupFolder("Trip", color = "Teal"), BackupFolder("Odd", color = "Ultraviolet"))),
            ),
        )
        val target = freshDevice()
        target.backups.restore(crafted, ImportMode.Replace, allows = true)
        assertEquals(listOf("Trip" to "Teal", "Odd" to null), target.backups.snapshot().profiles.single().folders.map { it.name to it.color })
    }

    /** Each of [profile]'s Folders as its path, and each bookmark with its Folder's path. */
    private fun shapeOf(profile: BackupProfile): Pair<List<String>, Map<String, String?>> {
        val paths = app.jrny.browser.library.FolderTree.paths(profile.folders.map { it.name }, profile.folders.map { it.parent }).map { it.joinToString(" > ") }
        return paths to profile.bookmarks.associate { it.url to it.folder?.let(paths::get) }
    }

    @Test
    fun foldersWithinFoldersComeBackAndAMergeJoinsThemByTheirPath() = runBlocking {
        val incoming = BackupProfile(
            name = "Personal",
            color = "Blue",
            icon = "Person",
            folders = listOf(
                BackupFolder("Work", position = 1),
                BackupFolder("clients", position = 2, parent = 0),
                BackupFolder("Acme", position = 3, parent = 1),
                BackupFolder("Home", position = 4),
                BackupFolder("Clients", position = 5, parent = 3),
                // A parent that comes later, or the Folder itself, is the top level: no file makes a cycle.
                BackupFolder("Loop", position = 6, parent = 6),
            ),
            bookmarks = listOf(
                BackupBookmark("https://acme.example/", "Acme", folder = 2, position = 7),
                BackupBookmark("https://family.example/", "Family", folder = 4, position = 8),
            ),
        )
        val replaced = freshDevice()
        replaced.backups.restore(Backup(createdAt = 0, profiles = listOf(incoming)), ImportMode.Replace, allows = true)
        assertEquals(
            listOf("Work", "Work > clients", "Work > clients > Acme", "Home", "Home > Clients", "Loop") to
                mapOf("https://acme.example/" to "Work > clients > Acme", "https://family.example/" to "Home > Clients"),
            shapeOf(replaced.backups.snapshot().profiles.single()),
        )

        // Here: Work > Clients, and a Clients of its own at the top level.
        val merged = freshDevice()
        val db = merged.database.bookmarks()
        val work = db.addFolder(1, "Work", createdAt = 1)!!
        val clients = db.addFolder(1, "Clients", createdAt = 1, parentId = work)!!
        db.addFolder(1, "Clients", createdAt = 1)
        merged.backups.restore(Backup(createdAt = 0, profiles = listOf(incoming)), ImportMode.Merge, allows = true)
        val (folders, bookmarks) = shapeOf(merged.backups.snapshot().profiles.single())
        // Work > clients is the Work > Clients here; the top-level Clients takes nothing.
        assertEquals(listOf("Work", "Work > Clients", "Work > Clients > Acme", "Clients", "Home", "Home > Clients", "Loop"), folders)
        assertEquals("Work > Clients > Acme", bookmarks["https://acme.example/"])
        assertEquals(clients, db.observeFolders(1).first().single { it.name == "Acme" }.parentId)
    }

    @Test
    fun whatOkapiWouldNotHaveStoredIsLeftOut() = runBlocking {
        val crafted = Backup(
            createdAt = 0,
            settings = BackupSettings(searchEngine = "Altavista", textZoom = 9_000),
            profiles = listOf(
                BackupProfile(
                    name = "   ",
                    color = "Ultraviolet",
                    icon = "Skull",
                    emoji = "abc",
                    tint = "Blinding",
                    bookmarks = listOf(
                        BackupBookmark("javascript:alert(1)"),
                        BackupBookmark("https://ok.example/", folder = 7),
                        BackupBookmark("https://ok.example/"),
                    ),
                    history = listOf(BackupVisit("file:///sdcard/secret", visitedAt = 1), BackupVisit("https://ok.example/", visitedAt = 2)),
                    tabs = listOf(BackupTab("content://evil/"), BackupTab("https://ok.example/", scrollY = -5, selected = true)),
                    siteRules = listOf(BackupSiteRule("mailto:x@y.example"), BackupSiteRule("ok.example")),
                    siteSettings = listOf(
                        BackupSiteSetting("ftp://ok.example", "camera", true),
                        BackupSiteSetting("https://ok.example", "teleport", true),
                        BackupSiteSetting("https://OK.example:443/", "camera", true),
                    ),
                ),
            ),
        )
        val target = freshDevice()
        target.backups.restore(crafted, ImportMode.Replace, allows = true)

        val profile = target.backups.snapshot().profiles.single()
        assertEquals("Profile", profile.name)
        assertEquals("Blue", profile.color)
        assertEquals("Person", profile.icon)
        assertEquals(null, profile.emoji)
        assertEquals("Medium", profile.tint)
        assertEquals(listOf(BackupBookmark("https://ok.example/", position = 1)), profile.bookmarks)
        assertEquals(listOf("https://ok.example/"), profile.history.map { it.url })
        assertEquals(listOf(BackupTab("https://ok.example/", selected = true)), profile.tabs)
        assertEquals(listOf("ok.example"), profile.siteRules.map { it.pattern })
        assertEquals(listOf(BackupSiteSetting("https://ok.example", "camera", true)), profile.siteSettings)
        val settings = target.settings.settings.value
        assertEquals(SearchEngine.Google, settings.searchEngine)
        assertEquals(200, settings.textZoom)
    }

    @Test
    fun aNameThatIsNoneComesBackInThePersonsLanguage() = runBlocking {
        val german = android.content.res.Configuration(context.resources.configuration).apply { setLocale(java.util.Locale.GERMAN) }
        val resources = context.createConfigurationContext(german).resources
        val database = JrnyDatabase.inMemory(context).also { databases += it }
        val backups = Backups(
            database.backup(),
            Device().settings,
            Device().linkWrappers,
            fallbackProfile = { resources.getString(app.jrny.browser.R.string.menu_profile) },
            fallbackFolder = { resources.getString(app.jrny.browser.R.string.folder_name_fallback) },
        )
        val crafted = Backup(createdAt = 0, profiles = listOf(BackupProfile(name = " ", color = "Blue", icon = "Person", folders = listOf(BackupFolder("   ")))))
        backups.restore(crafted, ImportMode.Replace, allows = true)

        val profile = backups.snapshot().profiles.single()
        assertEquals("Profil", profile.name)
        assertEquals(listOf("Ordner"), profile.folders.map { it.name })
    }

    private val proofpoint = requireNotNull(LinkWrapper.parse("urldefense.example", "u, url"))
    private val mimecast = requireNotNull(LinkWrapper.parse("protect.example", "url"))
    private val slack = LinkWrappers.DEFAULT.single { it.pattern.text == "slack-redir.net/link" }

    @Test
    fun aBackupHoldsTheChangesToTheDefaultListOfLinkWrappers() = runBlocking {
        val device = freshDevice()
        assertEquals(null, device.backups.snapshot().linkWrappers)
        device.linkWrappers.update { it.save(null, proofpoint).delete(slack) }
        assertEquals(
            BackupLinkWrappers(own = listOf(BackupLinkWrapper("urldefense.example", listOf("u", "url"))), removed = listOf("slack-redir.net/link")),
            device.backups.snapshot().linkWrappers,
        )
    }

    @Test
    fun replacingTakesTheBackupsChangesToTheLinkWrappers() = runBlocking {
        val source = freshDevice()
        source.linkWrappers.update { it.save(null, proofpoint).delete(slack) }
        val carried = (BackupFile.read(BackupFile.write(source.backups.snapshot(), password = null)) as OpenedBackup.Plain).backup
        val target = freshDevice()
        target.linkWrappers.update { it.save(null, mimecast) }

        target.backups.restore(carried, ImportMode.Replace, allows = true)
        assertEquals(source.linkWrappers.list.value, target.linkWrappers.list.value)

        // A backup made with the default list takes the default list back.
        target.backups.restore(freshDevice().backups.snapshot(), ImportMode.Replace, allows = true)
        assertEquals(LinkWrapperList.DEFAULT, target.linkWrappers.list.value)
    }

    @Test
    fun mergingAddsOnlyTheLinkWrappersForSitesThatAreMissing() = runBlocking {
        val source = freshDevice()
        source.linkWrappers.update { it.save(null, proofpoint).delete(LinkWrappers.DEFAULT.first()) }
        val target = freshDevice()
        target.linkWrappers.update { it.delete(slack) }

        target.backups.restore(source.backups.snapshot(), ImportMode.Merge, allows = true)
        // Proofpoint is added. What was removed here stays removed, and nothing here is removed.
        assertEquals(LinkWrappers.DEFAULT - slack + proofpoint, target.linkWrappers.list.value.all)

        // A backup made with the default list changes nothing.
        val before = target.linkWrappers.list.value
        target.backups.restore(freshDevice().backups.snapshot(), ImportMode.Merge, allows = true)
        assertEquals(before, target.linkWrappers.list.value)
    }

    @Test
    fun aLinkWrapperOkapiWouldNotHaveStoredIsLeftOut() = runBlocking {
        val crafted = freshDevice().backups.snapshot().copy(
            linkWrappers = BackupLinkWrappers(
                own = listOf(
                    BackupLinkWrapper("*.com", listOf("u")),
                    BackupLinkWrapper("ok.example", listOf("a&b")),
                    BackupLinkWrapper("ok.example", emptyList()),
                    BackupLinkWrapper("ok.example", listOf("u")),
                    BackupLinkWrapper("OK.example", listOf("url")),
                ),
                removed = listOf("slack-redir.net/link", "not a site", "*"),
            ),
        )
        val target = freshDevice()
        target.backups.restore(crafted, ImportMode.Replace, allows = true)
        val restored = target.linkWrappers.list.value
        assertEquals(listOfNotNull(LinkWrapper.parse("ok.example", "u")), restored.own)
        assertEquals(setOf(slack.pattern), restored.removed)
    }

    @Test
    fun aSitesPermissionsComeInOnlyWhenThePersonTicksThem() = runBlocking {
        val shared = Backup(
            createdAt = 0,
            profiles = listOf(
                BackupProfile(
                    "Personal",
                    "Blue",
                    "Person",
                    siteSettings = listOf(
                        BackupSiteSetting("https://evil.example", "camera", true),
                        BackupSiteSetting("https://evil.example", "microphone", true),
                        BackupSiteSetting("https://ads.example", "location", false),
                        BackupSiteSetting("https://wide.example", "desktop", true),
                        BackupSiteSetting("https://pop.example", "popups", true),
                        BackupSiteSetting("https://noscript.example", "javascript", false),
                        BackupSiteSetting("https://big.example", "zoom", true, level = 150),
                        // Not a level the menu offers, or none: left out.
                        BackupSiteSetting("https://odd.example", "zoom", true, level = 9999),
                        BackupSiteSetting("https://none.example", "zoom", true),
                    ),
                ),
            ),
        )
        ImportMode.entries.forEach { mode ->
            val target = freshDevice()
            target.backups.restore(shared, mode, allows = false)
            // The blocks, JavaScript blocks among them, the Desktop site and pop-up choices come in; the permissions' allows don't.
            assertEquals(
                listOf(
                    BackupSiteSetting("https://ads.example", "location", false),
                    BackupSiteSetting("https://big.example", "zoom", true, level = 150),
                    BackupSiteSetting("https://noscript.example", "javascript", false),
                    BackupSiteSetting("https://pop.example", "popups", true),
                    BackupSiteSetting("https://wide.example", "desktop", true),
                ),
                target.backups.snapshot().profiles.single().siteSettings.sortedBy { it.origin },
            )

            target.backups.restore(shared, mode, allows = true)
            val kept = target.backups.snapshot().profiles.single().siteSettings
            assertTrue(BackupSiteSetting("https://evil.example", "camera", true) in kept)
        }
    }

    @Test
    fun aBackupCanLeaveHistoryOut() = runBlocking {
        val device = filledDevice()
        val backup = device.backups.snapshot(history = false)
        assertEquals(listOf(emptyList<BackupVisit>(), emptyList()), backup.profiles.map { it.history })
        assertEquals(2, backup.profiles[0].bookmarks.size)
    }

    @Test
    fun aBackupKeepsTheOrderOfProfilesAndTabs() = runBlocking {
        val device = filledDevice()
        val db = device.database
        val (personal, work) = db.profiles().observeLive().first().map { it.id }
        val tabs = db.tabs().observe(personal).first().map { it.id }
        db.tabs().reorder(personal, tabs.reversed())
        db.profiles().reorder(listOf(work, personal))
        val source = device.backups.snapshot()
        assertEquals(listOf("Work", "Personal"), source.profiles.map { it.name })

        val target = freshDevice()
        target.backups.restore(source, ImportMode.Replace, allows = true)
        val restored = target.backups.snapshot()
        assertEquals(listOf("Work", "Personal"), restored.profiles.map { it.name })
        assertEquals(source.profiles.map { profile -> profile.tabs.map { it.url } }, restored.profiles.map { profile -> profile.tabs.map { it.url } })

        // Merged, the Tabs that come in go after the ones here, in the backup's order.
        val here = freshDevice()
        here.database.tabs().open(1, "https://here.example/", 0)
        here.backups.restore(source, ImportMode.Merge, allows = true)
        val personalHere = here.backups.snapshot().profiles.first { it.name == "Personal" }
        val incoming = source.profiles.first { it.name == "Personal" }.tabs.mapNotNull { it.url }
        assertEquals(listOf("https://here.example/") + incoming, personalHere.tabs.mapNotNull { it.url })
    }

    @Test
    fun aProfileWithoutTabsGetsAnEmptyOne() = runBlocking {
        val target = freshDevice()
        target.backups.restore(Backup(createdAt = 0, profiles = listOf(BackupProfile("Bare", "Blue", "Person"))), ImportMode.Replace, allows = true)
        assertEquals(listOf(BackupTab(selected = true)), target.backups.snapshot().profiles.single().tabs)
        assertTrue(target.database.profiles().pendingIds().contains(1L))
    }

    @Test
    fun theProfilesAnExtensionWorksInGoWithTheBackupAndOnlyAReplaceTakesThem() = runBlocking {
        val device = filledDevice()
        val work = device.database.backup().snapshot().first { it.profile.name == "Work" }.profile.id
        device.database.extensionLimits().set("pm@example", setOf(work))
        val source = device.backups.snapshot()
        // By the Profile's place in the backup: Work is the second.
        assertEquals(listOf(BackupExtensionLimit("pm@example", listOf(1))), source.extensionLimits)
        val carried = (BackupFile.read(BackupFile.write(source, password = null)) as OpenedBackup.Plain).backup

        // A merge leaves the extensions' Profiles as they are here.
        val merged = freshDevice()
        merged.backups.restore(carried, ImportMode.Merge, allows = false)
        assertEquals(emptyList<BackupExtensionLimit>(), merged.backups.snapshot().extensionLimits)

        // A replace limits it to the new Work.
        val replaced = freshDevice()
        replaced.backups.restore(carried, ImportMode.Replace, allows = false)
        val after = replaced.backups.snapshot()
        assertEquals(listOf(BackupExtensionLimit("pm@example", listOf(after.profiles.indexOfFirst { it.name == "Work" }))), after.extensionLimits)
    }

    @Test
    fun replacingKeepsThisDevicesPushDistributor() = runBlocking {
        val source = filledDevice().backups.snapshot()
        val target = freshDevice()
        target.settings.update { it.copy(pushDistributor = "org.example.here", lockPrivateTabs = true, inactiveTabs = false, closeOldTabs = true, sidebarCollapsed = true) }

        target.backups.restore(source, ImportMode.Replace, allows = false)

        // The distributor is an app on this device, which no backup carries; so are the locks.
        val after = target.settings.settings.value
        assertEquals("org.example.here", after.pushDistributor)
        assertTrue(after.lockPrivateTabs)
        assertFalse(after.inactiveTabs)
        assertTrue(after.closeOldTabs)
        // So is this device's own layout.
        assertTrue(after.sidebarCollapsed)
        assertEquals(SearchEngine.Brave, after.searchEngine)
    }

    @Test
    fun replacingNeverWidensALimitTheBackupDoesNotName() = runBlocking {
        val source = filledDevice().backups.snapshot()
        val target = freshDevice()
        target.database.extensionLimits().set("pm@example", setOf(1L))

        // The person sees it before choosing Replace.
        assertEquals(mapOf("pm@example" to emptyList<String>()), target.backups.replaceChanges(source).limits)
        target.backups.restore(source, ImportMode.Replace, allows = false)

        // Its Profile is deleted, so it works in none of the backup's, as when a person deletes it.
        assertEquals(listOf(BackupExtensionLimit("pm@example", emptyList())), target.backups.snapshot().extensionLimits)
    }

    @Test
    fun replaceChangesNameTheBackupsProfilesAndTheLinkWrappers() = runBlocking {
        val device = filledDevice()
        val work = device.database.backup().snapshot().first { it.profile.name == "Work" }.profile.id
        device.database.extensionLimits().set("uBlock0@raymondhill.net", setOf(work))
        val source = device.backups.snapshot()
        val target = freshDevice()

        val changes = target.backups.replaceChanges(source)
        assertEquals(mapOf("uBlock0@raymondhill.net" to listOf("Work")), changes.limits)
        // The backup's Link Wrappers are the default list, as they are here.
        assertEquals(null, changes.linkWrappers)
        target.linkWrappers.update { it.delete(LinkWrappers.DEFAULT.first()) }
        assertTrue(target.backups.replaceChanges(source).linkWrappers!!.isDefault)
    }
}
