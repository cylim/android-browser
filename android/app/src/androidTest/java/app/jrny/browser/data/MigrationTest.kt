package app.jrny.browser.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Upgrades keep every Profile, so nobody loses their sign-ins (ADR 0004). */
@RunWith(AndroidJUnit4::class)
class MigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), JrnyDatabase::class.java)

    @Test
    fun version2AddsTabsAndKeepsProfiles() {
        helper.createDatabase(DB, 1).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0)")
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion) VALUES (2, 'Work', 'Teal', 'Build', 2, 0)")
        }
        helper.runMigrationsAndValidate(DB, 2, true).use { db ->
            db.query("SELECT id, name FROM profiles ORDER BY id").use { rows ->
                val names = buildList { while (rows.moveToNext()) add(rows.getLong(0) to rows.getString(1)) }
                assertEquals(listOf(1L to "Personal", 2L to "Work"), names)
            }
            db.query("SELECT COUNT(*) FROM tabs").use { rows ->
                rows.moveToFirst()
                assertEquals(0, rows.getInt(0))
            }
        }
    }

    @Test
    fun version3AddsHistoryAndBookmarksAndKeepsProfilesAndTabs() {
        helper.createDatabase(DB, 2).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0)")
            db.execSQL("INSERT INTO tabs (id, profileId, url, title, scrollY, lastUsed) VALUES (7, 1, 'https://example.com/', 'Example', 120, 1)")
        }
        helper.runMigrationsAndValidate(DB, 3, true).use { db ->
            db.query("SELECT url, title, scrollY FROM tabs WHERE id = 7").use { rows ->
                rows.moveToFirst()
                assertEquals(Triple("https://example.com/", "Example", 120), Triple(rows.getString(0), rows.getString(1), rows.getInt(2)))
            }
            for (table in listOf("history", "bookmarks")) {
                db.query("SELECT COUNT(*) FROM $table").use { rows ->
                    rows.moveToFirst()
                    assertEquals(0, rows.getInt(0))
                }
            }
        }
    }

    @Test
    fun version4AddsDownloadsAndKeepsHistoryAndBookmarks() {
        helper.createDatabase(DB, 3).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0)")
            db.execSQL("INSERT INTO history (id, profileId, url, title, visitedAt) VALUES (1, 1, 'https://example.com/', 'Example', 5)")
            db.execSQL("INSERT INTO bookmarks (id, profileId, url, title, createdAt) VALUES (1, 1, 'https://example.org/', 'Org', 6)")
        }
        helper.runMigrationsAndValidate(DB, 4, true).use { db ->
            for ((table, expected) in listOf("history" to 1, "bookmarks" to 1, "downloads" to 0)) {
                db.query("SELECT COUNT(*) FROM $table").use { rows ->
                    rows.moveToFirst()
                    assertEquals(table, expected, rows.getInt(0))
                }
            }
        }
    }

    @Test
    fun version5AddsSiteRulesAndKeepsEverythingElse() {
        helper.createDatabase(DB, 4).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0)")
            db.execSQL("INSERT INTO tabs (id, profileId, url, title, scrollY, lastUsed) VALUES (7, 1, 'https://example.com/', 'Example', 120, 1)")
            db.execSQL("INSERT INTO history (id, profileId, url, title, visitedAt) VALUES (1, 1, 'https://example.com/', 'Example', 5)")
            db.execSQL("INSERT INTO bookmarks (id, profileId, url, title, createdAt) VALUES (1, 1, 'https://example.org/', 'Org', 6)")
            db.execSQL("INSERT INTO downloads (id, profileId, downloadId, url, fileName, mimeType, startedAt) VALUES (1, 1, 9, 'https://example.org/a.pdf', 'a.pdf', 'application/pdf', 7)")
        }
        helper.runMigrationsAndValidate(DB, 5, true).use { db ->
            for ((table, expected) in listOf("profiles" to 1, "tabs" to 1, "history" to 1, "bookmarks" to 1, "downloads" to 1, "site_rules" to 0)) {
                db.query("SELECT COUNT(*) FROM $table").use { rows ->
                    rows.moveToFirst()
                    assertEquals(table, expected, rows.getInt(0))
                }
            }
            // A rule goes with its Profile's row.
            db.execSQL("INSERT INTO site_rules (pattern, profileId, createdAt) VALUES ('example.com', 1, 8)")
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("DELETE FROM tabs")
            db.execSQL("DELETE FROM history")
            db.execSQL("DELETE FROM bookmarks")
            db.execSQL("DELETE FROM downloads")
            db.execSQL("DELETE FROM profiles")
            db.query("SELECT COUNT(*) FROM site_rules").use { rows ->
                rows.moveToFirst()
                assertEquals(0, rows.getInt(0))
            }
        }
    }

    @Test
    fun version6AddsFoldersAndKeepsBookmarksTabsAndRules() {
        helper.createDatabase(DB, 5).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0)")
            db.execSQL("INSERT INTO tabs (id, profileId, url, title, scrollY, lastUsed) VALUES (7, 1, 'https://example.com/', 'Example', 120, 1)")
            db.execSQL("INSERT INTO bookmarks (id, profileId, url, title, createdAt) VALUES (1, 1, 'https://example.org/', 'Org', 6)")
            db.execSQL("INSERT INTO bookmarks (id, profileId, url, title, createdAt) VALUES (2, 1, 'https://example.net/', 'Net', 7)")
            db.execSQL("INSERT INTO site_rules (id, pattern, profileId, createdAt) VALUES (1, 'example.com', 1, 8)")
        }
        helper.runMigrationsAndValidate(DB, 6, true).use { db ->
            // Bookmarks from before are at the top level, in the order they were made, and no Tab is pinned.
            db.query("SELECT title, folderId, position FROM bookmarks ORDER BY position, id").use { rows ->
                val kept = buildList { while (rows.moveToNext()) add(Triple(rows.getString(0), rows.isNull(1), rows.getLong(2))) }
                assertEquals(listOf(Triple("Org", true, 0L), Triple("Net", true, 0L)), kept)
            }
            db.query("SELECT url, scrollY, bookmarkId FROM tabs WHERE id = 7").use { rows ->
                rows.moveToFirst()
                assertEquals(Triple("https://example.com/", 120, true), Triple(rows.getString(0), rows.getInt(1), rows.isNull(2)))
            }
            for ((table, expected) in listOf("site_rules" to 1, "folders" to 0)) {
                db.query("SELECT COUNT(*) FROM $table").use { rows ->
                    rows.moveToFirst()
                    assertEquals(table, expected, rows.getInt(0))
                }
            }
        }
    }

    @Test
    fun version7GivesEveryProfileTheMiddleColorStrength() {
        helper.createDatabase(DB, 6).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0)")
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion) VALUES (2, 'Work', 'Teal', 'Build', 2, 0)")
            db.execSQL("INSERT INTO folders (id, profileId, name, position, collapsed, createdAt) VALUES (1, 1, 'Reading', 1, 0, 5)")
        }
        helper.runMigrationsAndValidate(DB, 7, true).use { db ->
            db.query("SELECT name, color, icon, tint FROM profiles ORDER BY id").use { rows ->
                val kept = buildList { while (rows.moveToNext()) add(listOf(rows.getString(0), rows.getString(1), rows.getString(2), rows.getString(3))) }
                assertEquals(listOf(listOf("Personal", "Blue", "Person", "Medium"), listOf("Work", "Teal", "Build", "Medium")), kept)
            }
            db.query("SELECT COUNT(*) FROM folders").use { rows ->
                rows.moveToFirst()
                assertEquals(1, rows.getInt(0))
            }
        }
    }

    @Test
    fun version8AddsSiteSettingsAndKeepsProfiles() {
        helper.createDatabase(DB, 7).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium')")
        }
        helper.runMigrationsAndValidate(DB, 8, true).use { db ->
            db.query("SELECT name FROM profiles").use { rows ->
                rows.moveToFirst()
                assertEquals("Personal", rows.getString(0))
            }
            db.query("SELECT COUNT(*) FROM site_settings").use { rows ->
                rows.moveToFirst()
                assertEquals(0, rows.getInt(0))
            }
        }
    }

    @Test
    fun version9KeepsDownloadsAndLetsOkapiListFilesItSaved() {
        helper.createDatabase(DB, 8).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium')")
            db.execSQL("INSERT INTO downloads (id, profileId, downloadId, url, fileName, mimeType, startedAt) VALUES (1, 1, 42, 'https://example.com/a.zip', 'a.zip', 'application/zip', 5)")
        }
        helper.runMigrationsAndValidate(DB, 9, true).use { db ->
            db.query("SELECT downloadId, fileName, fileUri FROM downloads").use { rows ->
                rows.moveToFirst()
                assertEquals(42L, rows.getLong(0))
                assertEquals("a.zip", rows.getString(1))
                assertEquals(true, rows.isNull(2))
            }
        }
    }

    @Test
    fun version10AddsClosedTabsAndShortcutsAndKeepsTabs() {
        helper.createDatabase(DB, 9).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium')")
            db.execSQL("INSERT INTO tabs (id, profileId, url, title, scrollY, lastUsed) VALUES (3, 1, 'https://example.com/', 'Example', 0, 1)")
        }
        helper.runMigrationsAndValidate(DB, 10, true).use { db ->
            db.query("SELECT url FROM tabs WHERE id = 3").use { rows ->
                rows.moveToFirst()
                assertEquals("https://example.com/", rows.getString(0))
            }
            for (table in listOf("closed_tabs", "shortcuts")) {
                db.query("SELECT COUNT(*) FROM $table").use { rows ->
                    rows.moveToFirst()
                    assertEquals(table, 0, rows.getInt(0))
                }
            }
        }
    }

    @Test
    fun version11KeepsDownloadsAndTheyCantGoOnWhereTheyStopped() {
        helper.createDatabase(DB, 10).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium')")
            db.execSQL(
                "INSERT INTO downloads (id, profileId, downloadId, url, fileName, mimeType, startedAt, fileUri) " +
                    "VALUES (1, 1, 0, 'https://example.com/a.zip', 'a.zip', 'application/zip', 5, 'content://media/external/downloads/9')",
            )
        }
        helper.runMigrationsAndValidate(DB, 11, true).use { db ->
            db.query("SELECT fileName, fileUri, webFile, validator FROM downloads").use { rows ->
                rows.moveToFirst()
                assertEquals("a.zip", rows.getString(0))
                assertEquals("content://media/external/downloads/9", rows.getString(1))
                // Older rows are retried by opening their address.
                assertEquals(0, rows.getInt(2))
                assertEquals(true, rows.isNull(3))
            }
        }
    }

    @Test
    fun version12KeepsTheOrderOfProfilesAndTabs() {
        helper.createDatabase(DB, 11).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium')")
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint) VALUES (2, 'Work', 'Teal', 'Build', 2, 0, 'Medium')")
            db.execSQL("INSERT INTO tabs (id, profileId, url, title, scrollY, lastUsed) VALUES (3, 1, 'https://a.example/', 'A', 0, 1)")
            db.execSQL("INSERT INTO tabs (id, profileId, url, title, scrollY, lastUsed) VALUES (4, 1, 'https://b.example/', 'B', 0, 2)")
        }
        helper.runMigrationsAndValidate(DB, 12, true).use { db ->
            db.query("SELECT name FROM profiles ORDER BY position, id").use { rows ->
                assertEquals(listOf("Personal", "Work"), buildList { while (rows.moveToNext()) add(rows.getString(0)) })
            }
            db.query("SELECT id FROM tabs ORDER BY position, id").use { rows ->
                assertEquals(listOf(3L, 4L), buildList { while (rows.moveToNext()) add(rows.getLong(0)) })
            }
        }
    }

    @Test
    fun version13LeavesEveryProfileUnlocked() {
        helper.createDatabase(DB, 12).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0)")
        }
        helper.runMigrationsAndValidate(DB, 13, true).use { db ->
            db.query("SELECT name, locked FROM profiles").use { rows ->
                rows.moveToFirst()
                assertEquals("Personal" to 0, rows.getString(0) to rows.getInt(1))
            }
        }
    }

    @Test
    fun version14CountsEveryTabAsShownWhenTheAppUpdated() {
        helper.createDatabase(DB, 13).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0, 0)")
            db.execSQL("INSERT INTO tabs (id, profileId, url, title, scrollY, lastUsed, position) VALUES (3, 1, 'https://a.example/', 'A', 0, 1, 0)")
        }
        val before = System.currentTimeMillis() / 1000 * 1000
        helper.runMigrationsAndValidate(DB, 14, true).use { db ->
            db.query("SELECT shownAt FROM tabs WHERE id = 3").use { rows ->
                rows.moveToFirst()
                assertTrue(rows.getLong(0) >= before)
            }
        }
    }

    @Test
    fun version15KeepsSiteSettingsWithNoZoomLevel() {
        helper.createDatabase(DB, 14).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0, 0)")
            db.execSQL("INSERT INTO site_settings (profileId, origin, setting, enabled) VALUES (1, 'https://meet.example', 'camera', 1)")
        }
        helper.runMigrationsAndValidate(DB, 15, true).use { db ->
            db.query("SELECT setting, enabled, level FROM site_settings").use { rows ->
                rows.moveToFirst()
                assertEquals(Triple("camera", 1, true), Triple(rows.getString(0), rows.getInt(1), rows.isNull(2)))
            }
        }
    }

    @Test
    fun version16AddsAnEmptyReadingListAndKeepsProfiles() {
        helper.createDatabase(DB, 15).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0, 0)")
        }
        helper.runMigrationsAndValidate(DB, 16, true).use { db ->
            db.query("SELECT COUNT(*) FROM reading_list").use { rows ->
                rows.moveToFirst()
                assertEquals(0, rows.getInt(0))
            }
            db.query("SELECT name FROM profiles").use { rows ->
                rows.moveToFirst()
                assertEquals("Personal", rows.getString(0))
            }
        }
    }

    @Test
    fun version17LeavesEveryTabOutOfAFolderOpenOrClosed() {
        helper.createDatabase(DB, 16).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0, 0)")
            db.execSQL("INSERT INTO tabs (id, profileId, url, title, scrollY, lastUsed, position) VALUES (3, 1, 'https://a.example/', 'A', 0, 1, 0)")
            db.execSQL("INSERT INTO closed_tabs (id, profileId, tabId, url, title, closedAt, position) VALUES (1, 1, 4, 'https://b.example/', 'B', 5, 1)")
        }
        helper.runMigrationsAndValidate(DB, 17, true).use { db ->
            db.query("SELECT url, folderId FROM tabs").use { rows ->
                rows.moveToFirst()
                assertEquals("https://a.example/" to true, rows.getString(0) to rows.isNull(1))
            }
            db.query("SELECT folderId FROM closed_tabs").use { rows ->
                rows.moveToFirst()
                assertTrue(rows.isNull(0))
            }
        }
    }

    @Test
    fun version18KeepsEveryShortcutAPagesShortcut() {
        helper.createDatabase(DB, 17).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0, 0)")
            db.execSQL("INSERT INTO shortcuts (id, profileId, url, title, createdAt) VALUES ('okapi-1', 1, 'https://a.example/', 'A', 5)")
        }
        helper.runMigrationsAndValidate(DB, 18, true).use { db ->
            db.query("SELECT url, scope, appName, themeColor, backgroundColor FROM shortcuts").use { rows ->
                rows.moveToFirst()
                assertEquals("https://a.example/", rows.getString(0))
                assertTrue((1..4).all(rows::isNull))
            }
        }
    }

    @Test
    fun version19LetsExtensionsBeLimitedAndKeepsProfiles() {
        helper.createDatabase(DB, 18).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0, 0)")
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked) VALUES (2, 'Work', 'Teal', 'Build', 0, 0, 'Medium', 1, 0)")
        }
        helper.runMigrationsAndValidate(DB, 19, true).use { db ->
            db.query("SELECT COUNT(*) FROM profiles").use { rows ->
                rows.moveToFirst()
                assertEquals(2, rows.getInt(0))
            }
            // Every extension works in every Profile until the person chooses.
            for (table in listOf("limited_extensions", "extension_profiles")) {
                db.query("SELECT COUNT(*) FROM $table").use { rows ->
                    rows.moveToFirst()
                    assertEquals(table, 0, rows.getInt(0))
                }
            }
            // A deleted Profile leaves the extension limited to the others.
            db.execSQL("INSERT INTO limited_extensions (extensionId) VALUES ('x@example')")
            db.execSQL("INSERT INTO extension_profiles (extensionId, profileId) VALUES ('x@example', 1), ('x@example', 2)")
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("DELETE FROM profiles WHERE id = 2")
            db.query("SELECT profileId FROM extension_profiles").use { rows ->
                val left = buildList { while (rows.moveToNext()) add(rows.getLong(0)) }
                assertEquals(listOf(1L), left)
            }
        }
    }

    @Test
    fun version20LeavesPushOffInEveryProfileAndHasNoSubscriptions() {
        helper.createDatabase(DB, 19).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0, 0)")
        }
        helper.runMigrationsAndValidate(DB, 20, true).use { db ->
            db.query("SELECT name, push FROM profiles").use { rows ->
                rows.moveToFirst()
                assertEquals("Personal", rows.getString(0))
                assertEquals(0, rows.getInt(1))
            }
            db.query("SELECT COUNT(*) FROM push_subscriptions").use { rows ->
                rows.moveToFirst()
                assertEquals(0, rows.getInt(0))
            }
            // A Profile's subscriptions go with its row.
            db.execSQL(
                "INSERT INTO push_subscriptions (token, profileId, scope, distributor, endpoint, publicKey, privateKey, authSecret, appServerKey, recentSalts) " +
                    "VALUES ('t', 1, 'https://a.example/', 'd.example', NULL, x'04', x'00', x'00', NULL, '')",
            )
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("DELETE FROM profiles WHERE id = 1")
            db.query("SELECT COUNT(*) FROM push_subscriptions").use { rows ->
                rows.moveToFirst()
                assertEquals(0, rows.getInt(0))
            }
        }
    }

    @Test
    fun version21GivesEveryProfileItsOwnStableIdForSync() {
        helper.createDatabase(DB, 20).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked, push) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0, 0, 0)")
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked, push) VALUES (2, 'Work', 'Teal', 'Build', 0, 0, 'Medium', 1, 0, 0)")
        }
        helper.runMigrationsAndValidate(DB, 21, true).use { db ->
            db.query("SELECT name, syncId FROM profiles ORDER BY id").use { rows ->
                val ids = buildList { while (rows.moveToNext()) add(rows.getString(0) to rows.getString(1)) }
                assertEquals(listOf("Personal", "Work"), ids.map { it.first })
                ids.forEach { (_, id) -> assertTrue(id, id.matches(Regex("[0-9a-f]{32}"))) }
                assertEquals(2, ids.map { it.second }.toSet().size)
            }
        }
    }

    @Test
    fun version22LetsEveryKeptVisitBeFoundWhateverItsCase() {
        helper.createDatabase(DB, 21).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked, push, syncId) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0, 0, 0, 'a')")
            db.execSQL("INSERT INTO history (id, profileId, url, title, visitedAt) VALUES (1, 1, 'https://Haber.example.tr/', 'İSTANBUL', 5)")
            db.execSQL("INSERT INTO history (id, profileId, url, title, visitedAt) VALUES (2, 1, 'https://example.ru/', '', 6)")
        }
        helper.runMigrationsAndValidate(DB, 22, true).use { db ->
            db.query("SELECT url, title, visitedAt, search FROM history ORDER BY id").use { rows ->
                val kept = buildList { while (rows.moveToNext()) add(listOf(rows.getString(0), rows.getString(1), rows.getLong(2).toString(), rows.getString(3))) }
                assertEquals(
                    listOf(
                        listOf("https://Haber.example.tr/", "İSTANBUL", "5", "https://haber.example.tr/\nistanbul"),
                        listOf("https://example.ru/", "", "6", "https://example.ru/\n"),
                    ),
                    kept,
                )
            }
        }
    }

    @Test
    fun version23KeepsTheReadingListWithNoCopiesYet() {
        helper.createDatabase(DB, 22).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked, push, syncId) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0, 0, 0, 'a')")
            db.execSQL("INSERT INTO reading_list (id, profileId, url, title, addedAt) VALUES (1, 1, 'https://a.example/', 'A', 5)")
        }
        helper.runMigrationsAndValidate(DB, 23, true).use { db ->
            db.query("SELECT url, title FROM reading_list").use { rows ->
                rows.moveToNext()
                assertEquals("https://a.example/" to "A", rows.getString(0) to rows.getString(1))
            }
            db.query("SELECT * FROM reading_copies").use { assertEquals(0, it.count) }
        }
    }

    @Test
    fun version24KeepsEveryWebAppInAWindowThatFollowsTheDevice() {
        helper.createDatabase(DB, 23).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked, push, syncId) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0, 0, 0, 'a')")
            db.execSQL("INSERT INTO shortcuts (id, profileId, url, title, createdAt, scope, appName) VALUES ('okapi-1', 1, 'https://a.example/', 'A', 5, 'https://a.example/', 'A')")
        }
        helper.runMigrationsAndValidate(DB, 24, true).use { db ->
            db.query("SELECT scope, fullscreen, orientation FROM shortcuts").use { rows ->
                rows.moveToFirst()
                assertEquals("https://a.example/", rows.getString(0))
                assertEquals(0, rows.getInt(1))
                assertTrue(rows.isNull(2))
            }
        }
    }

    @Test
    fun version25KeepsTabsAndTheirBackPagesGoWithThem() {
        helper.createDatabase(DB, 24).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked, push, syncId) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0, 0, 0, 'abc')")
            db.execSQL("INSERT INTO tabs (id, profileId, url, title, scrollY, lastUsed, position, shownAt) VALUES (7, 1, 'https://example.com/', 'Example', 120, 1, 1, 1)")
        }
        helper.runMigrationsAndValidate(DB, 25, true).use { db ->
            db.query("SELECT url FROM tabs WHERE id = 7").use { rows ->
                rows.moveToFirst()
                assertEquals("https://example.com/", rows.getString(0))
            }
            db.execSQL("INSERT INTO tab_pages (tabId, pages) VALUES (7, '{}')")
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("DELETE FROM tabs WHERE id = 7")
            db.query("SELECT COUNT(*) FROM tab_pages").use { rows ->
                rows.moveToFirst()
                assertEquals(0, rows.getInt(0))
            }
        }
    }

    @Test
    fun version26LeavesEveryProfileKeepingItsDataWhenOkapiCloses() {
        helper.createDatabase(DB, 25).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked, push, syncId) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0, 1, 0, 'abc')")
        }
        helper.runMigrationsAndValidate(DB, 26, true).use { db ->
            db.query("SELECT name, locked, clearOnClose FROM profiles").use { rows ->
                rows.moveToFirst()
                assertEquals("Personal", rows.getString(0))
                assertEquals(1, rows.getInt(1))
                assertEquals(0, rows.getInt(2))
            }
        }
    }

    @Test
    fun version27KeepsEveryFolderWithNoColor() {
        helper.createDatabase(DB, 26).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked, push, syncId) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0, 0, 0, 'abc')")
            db.execSQL("INSERT INTO folders (id, profileId, name, position, collapsed, createdAt) VALUES (2, 1, 'Trip', 3, 1, 9)")
        }
        helper.runMigrationsAndValidate(DB, 27, true).use { db ->
            db.query("SELECT name, position, collapsed, color FROM folders WHERE id = 2").use { rows ->
                rows.moveToFirst()
                assertEquals(listOf("Trip", "3", "1"), listOf(rows.getString(0), rows.getLong(1).toString(), rows.getInt(2).toString()))
                assertTrue(rows.isNull(3))
            }
        }
    }

    @Test
    fun version28AddsAnEmptyTableForRemovedBookmarks() {
        helper.createDatabase(DB, 27).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked, push, syncId) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0, 0, 0, 'abc')")
            db.execSQL("INSERT INTO bookmarks (id, profileId, url, title, createdAt, position) VALUES (2, 1, 'https://example.com/', 'Example', 9, 0)")
        }
        helper.runMigrationsAndValidate(DB, 28, true).use { db ->
            db.query("SELECT COUNT(*) FROM removed_bookmarks").use { rows ->
                rows.moveToFirst()
                assertEquals(0, rows.getInt(0))
            }
            db.query("SELECT title FROM bookmarks WHERE id = 2").use { rows ->
                rows.moveToFirst()
                assertEquals("Example", rows.getString(0))
            }
        }
    }

    @Test
    fun version29WorksOutEveryPageOfTheHistoryAndKeepsItInStep() {
        helper.createDatabase(DB, 28).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked, push, syncId) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0, 0, 0, 'abc')")
            db.execSQL("INSERT INTO history (id, profileId, url, title, visitedAt, search) VALUES (1, 1, 'https://example.com/', 'Example', 5, 'https://example.com/\nexample')")
            db.execSQL("INSERT INTO history (id, profileId, url, title, visitedAt, search) VALUES (2, 1, 'https://example.com/', '', 7, 'https://example.com/\n')")
            db.execSQL("INSERT INTO history (id, profileId, url, title, visitedAt, search) VALUES (3, 1, 'https://other.example/', 'Other', 6, 'https://other.example/\nother')")
        }
        helper.runMigrationsAndValidate(DB, 29, true).use { db ->
            fun pages() = db.query("SELECT url, title, search, visits, lastVisited FROM history_pages ORDER BY url").use { rows ->
                buildList { while (rows.moveToNext()) add(listOf(rows.getString(0), rows.getString(1), rows.getString(2), rows.getInt(3).toString(), rows.getLong(4).toString())) }
            }
            assertEquals(
                listOf(
                    listOf("https://example.com/", "Example", "https://example.com/\nexample", "2", "7"),
                    listOf("https://other.example/", "Other", "https://other.example/\nother", "1", "6"),
                ),
                pages(),
            )
            // The migration leaves the triggers in place, so the next visit counts.
            db.execSQL("INSERT INTO history (profileId, url, title, visitedAt, search) VALUES (1, 'https://other.example/', '', 9, 'https://other.example/\n')")
            assertEquals(listOf("https://other.example/", "Other", "https://other.example/\nother", "2", "9"), pages()[1])
        }
    }

    @Test
    fun version30PutsEveryTabInTheFirstWindow() {
        helper.createDatabase(DB, 29).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked, push, syncId) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0, 0, 0, 'abc')")
            db.execSQL("INSERT INTO tabs (id, profileId, url, title, scrollY, lastUsed, position, shownAt) VALUES (7, 1, 'https://example.com/', 'Example', 120, 3, 1, 9)")
        }
        helper.runMigrationsAndValidate(DB, 30, true).use { db ->
            db.query("SELECT url, lastUsed, windowSlot FROM tabs WHERE id = 7").use { rows ->
                rows.moveToFirst()
                assertEquals(listOf("https://example.com/", "3", "0"), listOf(rows.getString(0), rows.getLong(1).toString(), rows.getInt(2).toString()))
            }
        }
    }

    @Test
    fun version31KeepsEveryFolderAtTheTopLevelAndLetsFoldersNest() {
        helper.createDatabase(DB, 30).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked, push, syncId) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0, 0, 0, 'abc')")
            db.execSQL("INSERT INTO folders (id, profileId, name, position, collapsed, createdAt, color) VALUES (2, 1, 'Work', 3, 1, 9, 'Teal')")
            db.execSQL("INSERT INTO folders (id, profileId, name, position, collapsed, createdAt) VALUES (4, 1, 'Clients', 5, 0, 9)")
            db.execSQL("INSERT INTO bookmarks (id, profileId, url, title, createdAt, folderId, position) VALUES (6, 1, 'https://example.com/', 'Example', 9, 2, 7)")
        }
        helper.runMigrationsAndValidate(DB, 31, true).use { db ->
            db.query("SELECT id, name, position, collapsed, color, parentId FROM folders ORDER BY id").use { rows ->
                val folders = buildList { while (rows.moveToNext()) add(listOf(rows.getLong(0), rows.getString(1), rows.getLong(2), rows.getInt(3), rows.getString(4), if (rows.isNull(5)) null else rows.getLong(5))) }
                assertEquals(listOf(listOf(2L, "Work", 3L, 1, "Teal", null), listOf(4L, "Clients", 5L, 0, null, null)), folders)
            }
            db.query("SELECT folderId FROM bookmarks WHERE id = 6").use { rows ->
                rows.moveToFirst()
                assertEquals(2L, rows.getLong(0))
            }
            // Clients goes in Work, and deleting Work's row leaves Clients at the top level, not pointing at nothing.
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("UPDATE folders SET parentId = 2 WHERE id = 4")
            db.execSQL("DELETE FROM folders WHERE id = 2")
            db.query("SELECT parentId FROM folders WHERE id = 4").use { rows ->
                rows.moveToFirst()
                assertTrue(rows.isNull(0))
            }
        }
    }

    @Test
    fun version32AddsAnEmptyTableForDeletedFoldersAndKeepsTheFolders() {
        helper.createDatabase(DB, 31).use { db ->
            db.execSQL("INSERT INTO profiles (id, name, color, icon, activation, pendingDeletion, tint, position, locked, push, syncId) VALUES (1, 'Personal', 'Blue', 'Person', 1, 0, 'Medium', 0, 0, 0, 'abc')")
            db.execSQL("INSERT INTO folders (id, profileId, name, position, collapsed, createdAt, color, parentId) VALUES (2, 1, 'Work', 3, 1, 9, 'Teal', NULL)")
        }
        helper.runMigrationsAndValidate(DB, 32, true).use { db ->
            db.query("SELECT COUNT(*) FROM removed_folders").use { rows ->
                rows.moveToFirst()
                assertEquals(0, rows.getInt(0))
            }
            db.query("SELECT name, color FROM folders WHERE id = 2").use { rows ->
                rows.moveToFirst()
                assertEquals(listOf("Work", "Teal"), listOf(rows.getString(0), rows.getString(1)))
            }
            // A deleted Profile takes its kept Folders with it.
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("INSERT INTO removed_folders (folderId, profileId, name, position, collapsed, createdAt, color, parentId, bookmarks, folders, tabs) VALUES (5, 1, 'Trip', 1, 0, 9, NULL, NULL, '6,7', '', '8')")
            db.execSQL("DELETE FROM profiles WHERE id = 1")
            db.query("SELECT COUNT(*) FROM removed_folders").use { rows ->
                rows.moveToFirst()
                assertEquals(0, rows.getInt(0))
            }
        }
    }

    private companion object {
        const val DB = "migration-test.db"
    }
}
