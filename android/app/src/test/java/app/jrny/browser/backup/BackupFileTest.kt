package app.jrny.browser.backup

import app.jrny.browser.settings.SearchEngine
import app.jrny.browser.settings.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Writing and reading backup files, plain and encrypted (SPEC, "Backup"). */
class BackupFileTest {

    /** Far below the real work factor, so the tests are quick. */
    private val iterations = 1_000

    private val backup = Backup(
        createdAt = 1_700_000_000_000,
        settings = BackupSettings(searchEngine = "DuckDuckGo", textZoom = 120),
        profiles = listOf(
            BackupProfile(
                name = "Work",
                color = "Teal",
                icon = "Build",
                active = true,
                folders = listOf(BackupFolder("Docs", position = 1)),
                bookmarks = listOf(BackupBookmark("https://example.com/secret-page", "Secret", folder = 0, position = 2)),
                history = listOf(BackupVisit("https://example.com/visited", "Visited", visitedAt = 5)),
                tabs = listOf(BackupTab("https://example.com/open", "Open", selected = true)),
                siteRules = listOf(BackupSiteRule("example.com")),
                siteSettings = listOf(BackupSiteSetting("https://example.com", "camera", true)),
            ),
        ),
    )

    private fun problemOf(block: () -> Unit): BackupProblem? = try {
        block()
        null
    } catch (e: BackupException) {
        e.problem
    }

    @Test
    fun aPlainBackupIsReadableJsonAndReadsBackTheSame() {
        val bytes = BackupFile.write(backup, password = null)
        val text = bytes.toString(Charsets.UTF_8)
        assertTrue(text.startsWith("{"))
        assertTrue(text.contains("\"format\":\"okapi-backup\""))
        assertTrue(text.contains("https://example.com/secret-page"))
        assertEquals(OpenedBackup.Plain(backup), BackupFile.read(bytes))
    }

    @Test
    fun theLinkWrappersOfOnesOwnGoInTheFileAndABackupWithoutThemHoldsTheDefaultList() {
        val own = backup.copy(
            linkWrappers = BackupLinkWrappers(own = listOf(BackupLinkWrapper("urldefense.example", listOf("u", "url"))), removed = listOf("l.instagram.com")),
        )
        assertEquals(OpenedBackup.Plain(own), BackupFile.read(BackupFile.write(own, password = null)))

        // A file from before Link Wrappers.
        val older = """{"format":"okapi-backup","version":1,"createdAt":1,"profiles":[{"name":"Work","color":"Teal","icon":"Build"}]}"""
        val read = BackupFile.read(older.toByteArray()) as OpenedBackup.Plain
        assertEquals(null, read.backup.linkWrappers)
    }

    @Test
    fun anEncryptedBackupHidesItsContentAndOpensWithItsPassword() {
        val bytes = BackupFile.write(backup, "correct horse".toCharArray(), iterations)
        val text = bytes.toString(Charsets.UTF_8)
        assertTrue(text.contains("\"format\":\"okapi-backup-encrypted\""))
        assertFalse(text.contains("example.com"))
        assertFalse(text.contains("Work"))
        val opened = BackupFile.read(bytes)
        assertTrue(opened is OpenedBackup.Locked)
        assertEquals(backup, BackupFile.unlock(opened as OpenedBackup.Locked, "correct horse".toCharArray()))
    }

    @Test
    fun twoEncryptionsOfTheSameBackupDiffer() {
        val password = "correct horse"
        val first = BackupFile.write(backup, password.toCharArray(), iterations).toString(Charsets.UTF_8)
        val second = BackupFile.write(backup, password.toCharArray(), iterations).toString(Charsets.UTF_8)
        assertTrue(first != second)
    }

    @Test
    fun aWrongPasswordIsTold() {
        val locked = BackupFile.read(BackupFile.write(backup, "correct horse".toCharArray(), iterations)) as OpenedBackup.Locked
        assertEquals(BackupProblem.WrongPassword, problemOf { BackupFile.unlock(locked, "wrong horse".toCharArray()) })
    }

    @Test
    fun aChangedFileFailsLikeAWrongPassword() {
        val text = BackupFile.write(backup, "correct horse".toCharArray(), iterations).toString(Charsets.UTF_8)
        // The iteration count is bound to the ciphertext: changing it doesn't open the file.
        val changedHeader = text.replace("\"iterations\":$iterations", "\"iterations\":${iterations + 1}")
        val locked = BackupFile.read(changedHeader.toByteArray()) as OpenedBackup.Locked
        assertEquals(BackupProblem.WrongPassword, problemOf { BackupFile.unlock(locked, "correct horse".toCharArray()) })

        val data = Regex("\"data\":\"([^\"]+)\"").find(text)!!.groupValues[1]
        val flipped = (if (data[10] == 'A') 'B' else 'A').toString()
        val changedData = text.replace(data, data.substring(0, 10) + flipped + data.substring(11))
        val lockedData = BackupFile.read(changedData.toByteArray()) as OpenedBackup.Locked
        assertEquals(BackupProblem.WrongPassword, problemOf { BackupFile.unlock(lockedData, "correct horse".toCharArray()) })
    }

    @Test
    fun aBackupTooLargeWithAllItsHistoryKeepsTheNewestVisitsThatFitAcrossProfiles() {
        // 20,000 visits of about 1 KB each: some 20 MB, over the 16 MB a file may hold.
        val title = "t".repeat(1_000)
        fun visits(from: Int) = (from until 20_000 step 2).map { BackupVisit("https://example.com/$it", title, visitedAt = it.toLong()) }
        val large = backup.copy(profiles = listOf(backup.profiles[0].copy(history = visits(0)), backup.profiles[0].copy(name = "Home", active = false, history = visits(1))))
        assertFalse(BackupFile.fits(large, encrypted = false))

        for (encrypted in listOf(false, true)) {
            val (kept, leftOut) = BackupFile.newestVisitsThatFit(large, encrypted, iterations)!!
            assertTrue(BackupFile.fits(kept, encrypted, iterations))
            val visits = kept.profiles.flatMap { it.history }
            assertEquals(20_000, visits.size + leftOut)
            assertTrue("some left out: $leftOut", leftOut in 1 until 20_000)
            // The newest stay, from both Profiles: every one left out is older than every one kept.
            val newest = (20_000 - visits.size until 20_000).map(Int::toLong).toSet()
            assertEquals(newest, visits.map { it.visitedAt }.toSet())
            assertTrue(kept.profiles.all { it.history.isNotEmpty() })
            // Within a percent, 200 visits, of all that fits.
            val since = 20_000L - visits.size - 200
            val more = large.copy(profiles = large.profiles.map { profile -> profile.copy(history = profile.history.filter { it.visitedAt >= since }) })
            assertFalse(BackupFile.fits(more, encrypted, iterations))
            // Everything else came along.
            assertEquals(large.profiles.map { it.copy(history = emptyList()) }, kept.profiles.map { it.copy(history = emptyList()) })
        }
        // A backup that fits is written whole.
        assertEquals(backup to 0, BackupFile.newestVisitsThatFit(backup, encrypted = true, iterations))
    }

    @Test
    fun aLargeFileThatIsNoBackupIsToldWithoutFillingTheMemory() {
        // 8 million numbers would be a tree of several hundred MB; unit tests run with 256 MB.
        val zeros = "0,".repeat(BackupFile.MAX_BYTES / 2 - 16)
        val file = "{\"a\":[${zeros}0]}".toByteArray()
        assertEquals(BackupProblem.NotABackup, problemOf { BackupFile.read(file) })
    }

    @Test
    fun whatIsNotABackupIsTold() {
        assertEquals(BackupProblem.NotABackup, problemOf { BackupFile.read("not json".toByteArray()) })
        assertEquals(BackupProblem.NotABackup, problemOf { BackupFile.read("[1,2]".toByteArray()) })
        assertEquals(BackupProblem.NotABackup, problemOf { BackupFile.read("{\"format\":\"something\",\"version\":1}".toByteArray()) })
        // A backup has at least one Profile.
        assertEquals(BackupProblem.NotABackup, problemOf { BackupFile.read("{\"format\":\"okapi-backup\",\"version\":1,\"createdAt\":0,\"profiles\":[]}".toByteArray()) })
        assertEquals(BackupProblem.NotABackup, problemOf { BackupFile.read("{\"format\":\"okapi-backup\",\"version\":1,\"createdAt\":0,\"profiles\":3}".toByteArray()) })
    }

    @Test
    fun aBackupFromALaterVersionIsTold() {
        val later = BackupFile.write(backup.copy(version = Backup.VERSION + 1), password = null)
        assertEquals(BackupProblem.TooNew, problemOf { BackupFile.read(later) })
    }

    @Test
    fun aVersionBelowOneIsNoBackup() {
        listOf(0, -1).forEach { version ->
            val plain = BackupFile.write(backup.copy(version = version), password = null)
            assertEquals(BackupProblem.NotABackup, problemOf { BackupFile.read(plain) })
            val sealed = BackupFile.write(backup.copy(version = version), "correct horse".toCharArray(), iterations)
            val locked = BackupFile.read(sealed) as OpenedBackup.Locked
            assertEquals(BackupProblem.NotABackup, problemOf { BackupFile.unlock(locked, "correct horse".toCharArray()) })
        }
    }

    @Test
    fun noFileIsWrittenThatReadingWouldRefuse() {
        val longPage = "https://example.com/" + "a".repeat(2_000)
        val huge = backup.copy(profiles = listOf(backup.profiles[0].copy(history = List(9_000) { BackupVisit(longPage, visitedAt = it.toLong()) })))
        assertEquals(BackupProblem.TooLarge, problemOf { BackupFile.write(huge, password = null) })
        assertEquals(BackupProblem.TooLarge, problemOf { BackupFile.write(huge, "correct horse".toCharArray(), iterations) })
    }

    @Test
    fun fieldsALaterVersionAddsAreIgnored() {
        val text = BackupFile.write(backup, password = null).toString(Charsets.UTF_8).replaceFirst("{", "{\"addedLater\":{\"x\":1},")
        assertEquals(OpenedBackup.Plain(backup), BackupFile.read(text.toByteArray()))
    }

    @Test
    fun anEncryptedFileThatAsksForEndlessWorkIsRefused() {
        val text = BackupFile.write(backup, "correct horse".toCharArray(), iterations).toString(Charsets.UTF_8)
        val greedy = text.replace("\"iterations\":$iterations", "\"iterations\":2000000000")
        assertEquals(BackupProblem.NotABackup, problemOf { BackupFile.read(greedy.toByteArray()) })
    }

    @Test
    fun anEncryptedFileThatAsksForMoreThanThreeTimesTheWorkIsRefused() {
        val text = BackupFile.write(backup, "correct horse".toCharArray(), iterations).toString(Charsets.UTF_8)
        val slow = text.replace("\"iterations\":$iterations", "\"iterations\":2000001")
        assertEquals(BackupProblem.NotABackup, problemOf { BackupFile.read(slow.toByteArray()) })
        val enough = text.replace("\"iterations\":$iterations", "\"iterations\":2000000")
        assertTrue(BackupFile.read(enough.toByteArray()) is OpenedBackup.Locked)
    }

    @Test
    fun aBackupWithMoreThanOkapiKeepsIsRefusedAndNeverSaved() {
        val profile = backup.profiles[0]
        val crowded = listOf(
            backup.copy(profiles = List(BackupLimits.PROFILES + 1) { profile.copy(name = "P$it") }),
            backup.copy(profiles = listOf(profile.copy(tabs = List(BackupLimits.TABS + 1) { BackupTab() }))),
            backup.copy(profiles = listOf(profile.copy(bookmarks = List(BackupLimits.BOOKMARKS + 1) { BackupBookmark("https://e.example/$it") }))),
            backup.copy(profiles = listOf(profile.copy(folders = List(BackupLimits.FOLDERS + 1) { BackupFolder("F$it") }))),
            backup.copy(profiles = listOf(profile.copy(siteRules = List(BackupLimits.SITE_RULES + 1) { BackupSiteRule("e$it.example") }))),
            backup.copy(profiles = listOf(profile.copy(siteSettings = List(BackupLimits.SITE_SETTINGS + 1) { BackupSiteSetting("https://e$it.example", "camera", false) }))),
            backup.copy(linkWrappers = BackupLinkWrappers(removed = List(BackupLimits.LINK_WRAPPERS + 1) { "e$it.example" })),
        )
        crowded.forEach { crafted ->
            assertEquals(BackupProblem.TooLarge, problemOf { BackupFile.write(crafted, password = null) })
            // Written by hand, as a crafted file would be.
            val text = kotlinx.serialization.json.Json { encodeDefaults = true }.encodeToString(Backup.serializer(), crafted)
            assertEquals(BackupProblem.TooLarge, problemOf { BackupFile.read(text.toByteArray()) })
        }
        val full = backup.copy(profiles = List(BackupLimits.PROFILES) { profile.copy(name = "P$it") })
        assertTrue(BackupFile.read(BackupFile.write(full, password = null)) is OpenedBackup.Plain)
    }

    @Test
    fun aFileLargerThanAnyBackupIsRefusedUnread() {
        assertEquals(BackupProblem.TooLarge, problemOf { BackupFile.read(ByteArray(BackupFile.MAX_BYTES + 1)) })
    }

    @Test
    fun theSummarySaysWhatTheBackupHolds() {
        val withEmptyTab = backup.copy(profiles = backup.profiles.map { it.copy(tabs = it.tabs + BackupTab()) })
        assertEquals(
            BackupSummary(listOf("Work"), bookmarks = 1, visits = 1, tabs = 1, allowedSites = listOf("example.com"), settings = Settings(searchEngine = SearchEngine.DuckDuckGo, textZoom = 120)),
            withEmptyTab.summary,
        )
    }

    @Test
    fun theSummaryNamesOnlyTheSitesGivenAPermissionOnce() {
        val sites = listOf(
            BackupSiteSetting("https://cam.example", "camera", true),
            BackupSiteSetting("https://cam.example", "microphone", true),
            BackupSiteSetting("https://blocked.example", "camera", false),
            BackupSiteSetting("https://desktop.example", "desktop", true),
            BackupSiteSetting("https://unknown.example", "teleport", true),
            BackupSiteSetting("https://where.example:8443", "location", true),
        )
        val summary = backup.copy(profiles = listOf(backup.profiles[0].copy(siteSettings = sites))).summary
        assertEquals(listOf("cam.example", "where.example"), summary.allowedSites)
    }

    @Test
    fun theRealWorkFactorIsUsedByDefault() {
        val text = BackupFile.write(backup, "correct horse".toCharArray()).toString(Charsets.UTF_8)
        if (!text.contains("\"iterations\":${BackupFile.ITERATIONS}")) fail(text.take(200))
    }

    /**
     * What an encrypted backup holds with history (SPEC, "Backup"): a Profile's whole history,
     * 50,000 visits, with 100-character addresses and 40-character titles, fits, and so does a
     * second Profile with 10,000 more; two Profiles with full histories don't, and the export says
     * to leave history out.
     */
    @Test
    fun aFullHistoryOfOneProfileFitsAnEncryptedBackupAndTwoDont() {
        fun profile(name: String, visits: Int) = BackupProfile(
            name = name,
            color = "Teal",
            icon = "Build",
            history = (1..visits).map { i ->
                val url = "https://www.example.com/articles/" + "$name-$i-".padEnd(100 - 33, 'a')
                BackupVisit(url.take(100), "Title $i".padEnd(40, 't'), visitedAt = 1_700_000_000_000 + i)
            },
        )
        val full = profile("one", app.jrny.browser.library.HistoryRepository.MAX_VISITS)
        assertEquals(100, full.history.first().url.length)
        assertTrue(BackupFile.fitsEncrypted(Backup(createdAt = 1, settings = BackupSettings(), profiles = listOf(full, profile("two", 10_000)))))
        assertFalse(BackupFile.fitsEncrypted(Backup(createdAt = 1, settings = BackupSettings(), profiles = listOf(full, profile("two", app.jrny.browser.library.HistoryRepository.MAX_VISITS)))))
    }
}
