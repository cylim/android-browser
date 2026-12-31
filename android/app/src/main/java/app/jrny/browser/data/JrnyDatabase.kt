package app.jrny.browser.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery
import app.jrny.browser.library.BookmarkFile
import app.jrny.browser.library.BookmarkImport
import app.jrny.browser.library.FolderTree
import app.jrny.browser.library.SearchText
import kotlinx.coroutines.flow.Flow

/**
 * One row per Profile. A deleted Profile stays as a row with [pendingDeletion] until its web data
 * is wiped at the next cold start (ADR 0006), then the row goes. The id is AUTOINCREMENT, so an id
 * is never reused, even after a delete: it names the Profile's web data store (ADR 0004).
 *
 * The Active Profile is the live one with the highest [activation], a counter that grows each
 * time a Profile becomes active, so there is always exactly one and nothing else to keep in sync.
 */
@Entity(tableName = "profiles")
data class ProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val color: String,
    val icon: String,
    val activation: Long = 0,
    val pendingDeletion: Boolean = false,
    /** How strongly the Profile's color tints the browser: a `ProfileTint` name. */
    @ColumnInfo(defaultValue = "Medium") val tint: String = "Medium",
    /** Its place in the Profile list: lower comes first, then the older Profile. */
    @ColumnInfo(defaultValue = "0") val position: Long = 0,
    /** Whether it opens only with the person's fingerprint, face or screen lock (SPEC, "Locks"). */
    @ColumnInfo(defaultValue = "0") val locked: Boolean = false,
    /** Whether its sites may push notifications while none of their pages is open (SPEC, "Push"). */
    @ColumnInfo(defaultValue = "0") val push: Boolean = false,
    /** Whether its Tabs close and its web data and history go each time Okapi closes (SPEC, "Clear when Okapi closes"). */
    @ColumnInfo(defaultValue = "0") val clearOnClose: Boolean = false,
    /**
     * Its stable id, random and the same on every device that syncs it (ADR 0014). Backups carry
     * it; it names no web data, which [id] does.
     */
    @ColumnInfo(defaultValue = "") val syncId: String = newSyncId(),
)

/** A new Profile's [ProfileEntity.syncId]: 16 random bytes in hex, as version 21 gives the Profiles it finds. */
fun newSyncId(): String = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

@Dao
abstract class ProfileDao {
    /** Live Profiles in the order the switcher shows them in, which the person can change. */
    @Query("SELECT * FROM profiles WHERE pendingDeletion = 0 ORDER BY position, id")
    abstract fun observeLive(): Flow<List<ProfileEntity>>

    @Query("SELECT * FROM profiles WHERE pendingDeletion = 0 ORDER BY activation DESC LIMIT 1")
    abstract fun observeActive(): Flow<ProfileEntity?>

    @Query("SELECT COUNT(*) FROM profiles WHERE pendingDeletion = 1")
    abstract fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM profiles")
    abstract suspend fun countAll(): Int

    @Query("SELECT COUNT(*) FROM profiles WHERE pendingDeletion = 0")
    abstract suspend fun countLive(): Int

    @Query("SELECT id FROM profiles WHERE pendingDeletion = 1")
    abstract suspend fun pendingIds(): List<Long>

    @Query("SELECT id FROM profiles WHERE pendingDeletion = 0")
    abstract suspend fun liveIds(): List<Long>

    @Query("SELECT COALESCE(MAX(activation), 0) FROM profiles")
    protected abstract suspend fun maxActivation(): Long

    @Query("SELECT COALESCE(MAX(position), 0) + 1 FROM profiles")
    abstract suspend fun nextPosition(): Long

    @Query("UPDATE profiles SET position = :position WHERE id = :id")
    protected abstract suspend fun setPosition(id: Long, position: Long)

    @Insert
    protected abstract suspend fun insertRow(profile: ProfileEntity): Long

    @Query("UPDATE profiles SET name = :name, color = :color, icon = :icon, tint = :tint, locked = :locked, clearOnClose = :clearOnClose WHERE id = :id AND pendingDeletion = 0")
    abstract suspend fun update(id: Long, name: String, color: String, icon: String, tint: String, locked: Boolean, clearOnClose: Boolean)

    @Query("SELECT id FROM profiles WHERE pendingDeletion = 0 AND clearOnClose = 1")
    abstract suspend fun clearOnCloseIds(): List<Long>

    @Query("UPDATE profiles SET push = :push WHERE id = :id AND pendingDeletion = 0")
    abstract suspend fun setPush(id: Long, push: Boolean)

    @Query("UPDATE profiles SET activation = :activation WHERE id = :id AND pendingDeletion = 0")
    protected abstract suspend fun setActivation(id: Long, activation: Long)

    @Query("UPDATE profiles SET pendingDeletion = 1 WHERE id = :id")
    protected abstract suspend fun markPending(id: Long)

    @Query("DELETE FROM tabs WHERE profileId = :id")
    protected abstract suspend fun deleteTabs(id: Long)

    @Query("DELETE FROM history WHERE profileId = :id")
    protected abstract suspend fun deleteHistory(id: Long)

    @Query("DELETE FROM bookmarks WHERE profileId = :id")
    protected abstract suspend fun deleteBookmarks(id: Long)

    @Query("DELETE FROM downloads WHERE profileId = :id")
    protected abstract suspend fun deleteDownloads(id: Long)

    @Query("DELETE FROM site_rules WHERE profileId = :id")
    protected abstract suspend fun deleteSiteRules(id: Long)

    @Query("DELETE FROM folders WHERE profileId = :id")
    protected abstract suspend fun deleteFolders(id: Long)

    @Query("DELETE FROM site_settings WHERE profileId = :id")
    protected abstract suspend fun deleteSiteSettings(id: Long)

    @Query("DELETE FROM closed_tabs WHERE profileId = :id")
    protected abstract suspend fun deleteClosedTabs(id: Long)

    @Query("DELETE FROM shortcuts WHERE profileId = :id")
    protected abstract suspend fun deleteShortcuts(id: Long)

    @Query("DELETE FROM removed_bookmarks WHERE profileId = :id")
    protected abstract suspend fun deleteRemovedBookmarks(id: Long)

    @Query("DELETE FROM removed_folders WHERE profileId = :id")
    protected abstract suspend fun deleteRemovedFolders(id: Long)

    @Query("DELETE FROM reading_list WHERE profileId = :id")
    protected abstract suspend fun deleteReadingList(id: Long)

    @Query("DELETE FROM profiles WHERE id = :id AND pendingDeletion = 1")
    abstract suspend fun purge(id: Long)

    /** Inserts [profile] as the Active Profile, at the end of the list, and returns its id. */
    @Transaction
    open suspend fun insertActive(profile: ProfileEntity): Long =
        insertRow(profile.copy(activation = maxActivation() + 1, position = nextPosition()))

    /** Gives the Profiles [ids] new places, in the order given. */
    @Transaction
    open suspend fun reorder(ids: List<Long>) {
        var position = nextPosition()
        ids.forEach { setPosition(it, position++) }
    }

    @Transaction
    open suspend fun activate(id: Long) = setActivation(id, maxActivation() + 1)

    /**
     * Marks [id] for deletion unless it's the last live Profile, and removes its Tabs, history,
     * bookmarks, Folders, reading list and list of downloads at once, so no address from it outlives it on disk. The
     * downloaded files are the person's own and stay. The Site Rules that sent links to it go
     * too: those links open in the Active Profile again, and so do its Site settings. Returns whether it did.
     */
    @Transaction
    open suspend fun markPendingUnlessLast(id: Long): Boolean {
        if (countLive() <= 1) return false
        markPending(id)
        deleteTabs(id)
        deleteHistory(id)
        deleteBookmarks(id)
        deleteFolders(id)
        deleteDownloads(id)
        deleteSiteRules(id)
        deleteSiteSettings(id)
        deleteReadingList(id)
        deleteClosedTabs(id)
        deleteShortcuts(id)
        deleteRemovedBookmarks(id)
        deleteRemovedFolders(id)
        return true
    }
}

/**
 * One row per open Tab, so Tabs come back after Android kills the app (SPEC, "Tabs"). Only what's
 * needed to reload the page is kept: its address, title and scroll position, never its content.
 *
 * A window's selected Tab is the Tab with the highest [lastUsed] among those it lists, a counter
 * shared by all Tabs that grows each time a Tab is selected, so each window has one and nothing
 * else to keep in sync. While both windows show a Profile, each lists those of its [windowSlot].
 */
@Entity(
    tableName = "tabs",
    foreignKeys = [
        ForeignKey(entity = ProfileEntity::class, parentColumns = ["id"], childColumns = ["profileId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("profileId")],
)
data class TabEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: Long,
    /** Null for a new Tab that hasn't loaded anything. */
    val url: String? = null,
    val title: String = "",
    /** The page's vertical scroll position, in pixels. */
    val scrollY: Int = 0,
    val lastUsed: Long = 0,
    /**
     * The bookmark this Tab is the open Pinned Tab of, or null for an ordinary Tab (SPEC, "Pinned
     * Tabs"). A bookmark has at most one. Not a foreign key: the DAOs clear it when the bookmark goes.
     */
    val bookmarkId: Long? = null,
    /** Its place in the Tab list: lower comes first, then the older Tab. */
    @ColumnInfo(defaultValue = "0") val position: Long = 0,
    /** When it was last shown, or opened, in milliseconds since the epoch: Inactive Tabs go by it (SPEC, "Inactive Tabs"). */
    @ColumnInfo(defaultValue = "0") val shownAt: Long = System.currentTimeMillis(),
    /**
     * The Folder this ordinary Tab is grouped in, or null (SPEC, "Tabs in Folders"). Not a foreign
     * key: deleting the Folder clears it, and its Tabs stay open.
     */
    val folderId: Long? = null,
    /**
     * The browser window this Tab belongs to, as a [app.jrny.browser.tab.WindowSlot.column]: 0 for
     * the first, 1 for the second. It counts only while both windows show the Profile (ADR 0018).
     * The device's own layout, so a backup and sync leave it out.
     */
    @ColumnInfo(defaultValue = "0") val windowSlot: Int = 0,
)

/** A Tab shown, and the window it belongs to, as a [TabEntity.windowSlot]. */
data class ShownTab(val id: Long, val slot: Int)

/** The first window's [TabEntity.windowSlot], where a Tab goes when no window asked for it. */
const val WINDOW_FIRST = 0

/** A Tab closed together with others ([TabDao.closeAllRemembering]): the page it is remembered by, or a null [url] for none. */
data class ClosingTab(val id: Long, val url: String?, val title: String)

/** A Tab a Move takes to another Profile ([TabDao.move]): its address, and with a [title] it is remembered as closed. */
data class MovingTab(val id: Long, val url: String, val title: String?)

/**
 * What a Move did with one Tab: the Tab it opened, and the original as Recently closed remembers
 * it, or null. A Pinned Tab moved names its bookmark instead, which keeps it.
 */
data class MovedTab(val id: Long, val closed: ClosedTabEntity?, val bookmarkId: Long? = null)

@Dao
abstract class TabDao {
    /** A Profile's Tabs in the order the Tab list shows them in, which the person can change. */
    @Query("SELECT * FROM tabs WHERE profileId = :profileId ORDER BY position, id")
    abstract fun observe(profileId: Long): Flow<List<TabEntity>>

    /** A Profile's Tabs that belong to the window [slot], in the Tab list's order (ADR 0018). */
    @Query("SELECT * FROM tabs WHERE profileId = :profileId AND windowSlot = :slot ORDER BY position, id")
    abstract fun observeIn(profileId: Long, slot: Int): Flow<List<TabEntity>>

    @Query("SELECT * FROM tabs WHERE id = :id")
    abstract suspend fun get(id: Long): TabEntity?

    @Query("UPDATE tabs SET url = :url, title = :title WHERE id = :id")
    abstract suspend fun savePage(id: Long, url: String?, title: String)

    @Query("UPDATE tabs SET scrollY = :scrollY WHERE id = :id")
    abstract suspend fun saveScroll(id: Long, scrollY: Int)

    @Query("UPDATE tabs SET shownAt = :shownAt WHERE id = :id")
    abstract suspend fun setShownAt(id: Long, shownAt: Long)

    /** Groups the Tab in a Folder of its own Profile, or takes it out with null. */
    @Query("UPDATE tabs SET folderId = (SELECT id FROM folders WHERE id = :folderId AND profileId = tabs.profileId) WHERE id = :id")
    abstract suspend fun setFolder(id: Long, folderId: Long?)

    @Query("SELECT COALESCE(MAX(lastUsed), 0) FROM tabs")
    protected abstract suspend fun maxLastUsed(): Long

    @Query("SELECT COUNT(*) FROM tabs WHERE profileId = :profileId")
    protected abstract suspend fun count(profileId: Long): Int

    @Query("SELECT COUNT(*) FROM tabs WHERE profileId = :profileId AND windowSlot = :slot")
    protected abstract suspend fun countIn(profileId: Long, slot: Int): Int

    /** The place after every Tab [profileId] has. */
    @Query("SELECT COALESCE(MAX(position), 0) + 1 FROM tabs WHERE profileId = :profileId")
    abstract suspend fun nextPosition(profileId: Long): Long

    @Query("UPDATE tabs SET position = :position WHERE id = :id AND profileId = :profileId")
    protected abstract suspend fun setPosition(profileId: Long, id: Long, position: Long)

    /**
     * Puts [profileId]'s Tabs [ids] in the order given, in the places they hold now: every Tab not
     * named keeps its place among them, such as an Inactive Tab the list hides or a Tab opened
     * meanwhile. The whole order is read and written in one step, so nothing written meanwhile is
     * lost, and Tabs that share a place are told apart as the list tells them.
     */
    @Transaction
    open suspend fun reorder(profileId: Long, ids: List<Long>) {
        val order = orderedIds(profileId)
        val named = ids.distinct().filter { it in order }
        val namedSet = named.toSet()
        val slots = order.indices.filter { order[it] in namedSet }
        val placed = order.toMutableList()
        slots.zip(named).forEach { (slot, id) -> placed[slot] = id }
        placed.forEachIndexed { index, id -> setPosition(profileId, id, index + 1L) }
    }

    @Insert
    protected abstract suspend fun insertRow(tab: TabEntity): Long

    @Query("UPDATE tabs SET lastUsed = :lastUsed WHERE id = :id")
    protected abstract suspend fun setLastUsed(id: Long, lastUsed: Long)

    @Query("UPDATE tabs SET lastUsed = :lastUsed, windowSlot = :slot WHERE id = :id")
    protected abstract suspend fun setLastUsedIn(id: Long, lastUsed: Long, slot: Int)

    @Query("DELETE FROM tabs WHERE id = :id")
    protected abstract suspend fun deleteRow(id: Long)

    @Query("SELECT * FROM bookmarks WHERE id = :id")
    protected abstract suspend fun bookmark(id: Long): BookmarkEntity?

    @Query("SELECT id FROM tabs WHERE bookmarkId = :bookmarkId LIMIT 1")
    protected abstract suspend fun tabOf(bookmarkId: Long): Long?

    /**
     * Shows the bookmark [bookmarkId] as a Pinned Tab in the window [slot]: its open Tab is
     * selected, and a closed one gets a new Tab that loads the bookmark's address. While both
     * windows show the Profile ([shared]) and the open Tab is the other window's, it stays there,
     * and the other window is to show it. Returns the Tab and its window, or null when the
     * bookmark is gone.
     */
    @Transaction
    open suspend fun openPinned(bookmarkId: Long, slot: Int, shared: Boolean): ShownTab? {
        val pinned = bookmark(bookmarkId) ?: return null
        tabOf(bookmarkId)?.let { open ->
            listedElsewhere(open, slot, shared)?.let { return it }
            selectIn(open, slot)
            return ShownTab(open, slot)
        }
        val id = insertRow(
            TabEntity(
                profileId = pinned.profileId,
                url = pinned.url,
                title = pinned.title,
                lastUsed = maxLastUsed() + 1,
                bookmarkId = bookmarkId,
                position = nextPosition(pinned.profileId),
                windowSlot = slot,
            ),
        )
        return ShownTab(id, slot)
    }

    /** [id] as the other window lists it, while both windows show its Profile and it is that window's; else null. */
    private suspend fun listedElsewhere(id: Long, slot: Int, shared: Boolean): ShownTab? =
        get(id)?.takeIf { shared && it.windowSlot != slot }?.let { ShownTab(id, it.windowSlot) }

    @Query("UPDATE tabs SET url = :url, title = :title, scrollY = 0, bookmarkId = :bookmarkId WHERE id = :id")
    protected abstract suspend fun becomePinned(id: Long, url: String, title: String, bookmarkId: Long)

    /**
     * Shows the bookmark [bookmarkId] as a Pinned Tab from the Start Page of the Tab [tabId]: a
     * closed one takes that Tab, which loads the bookmark's address, so no empty Tab is left
     * behind. An open one is selected, and [tabId] closes, unless the other window lists it
     * while both show the Profile ([shared]): then [tabId] stays and the other window is to show
     * it. Returns the Tab that shows the bookmark and its window, or null when the bookmark is
     * gone or belongs to another Profile. When [tabId] is gone, the bookmark opens as
     * [openPinned] opens it in [slot].
     */
    @Transaction
    open suspend fun openPinnedIn(tabId: Long, bookmarkId: Long, slot: Int, shared: Boolean): ShownTab? {
        val pinned = bookmark(bookmarkId) ?: return null
        val here = get(tabId) ?: return openPinned(bookmarkId, slot, shared)
        if (here.profileId != pinned.profileId) return null
        val open = tabOf(bookmarkId)
        if (open != null && open != tabId) {
            // The other window shows it, and this Tab stays.
            listedElsewhere(open, here.windowSlot, shared)?.let { return it }
            selectIn(open, here.windowSlot)
            deleteRow(tabId)
            return ShownTab(open, here.windowSlot)
        }
        becomePinned(tabId, pinned.url, pinned.title, bookmarkId)
        selectIn(tabId, here.windowSlot)
        return ShownTab(tabId, here.windowSlot)
    }

    @Query(
        "UPDATE profiles SET activation = (SELECT COALESCE(MAX(activation), 0) + 1 FROM profiles) " +
            "WHERE id = :profileId AND pendingDeletion = 0",
    )
    protected abstract suspend fun activateProfile(profileId: Long): Int

    @Query("SELECT EXISTS(SELECT 1 FROM tabs WHERE id = :id)")
    protected abstract suspend fun exists(id: Long): Boolean

    @Insert
    protected abstract suspend fun insertClosed(row: ClosedTabEntity): Long

    @Query("SELECT * FROM closed_tabs WHERE id = :id")
    protected abstract suspend fun closedRow(id: Long): ClosedTabEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM folders WHERE id = :folderId AND profileId = :profileId)")
    protected abstract suspend fun hasFolder(profileId: Long, folderId: Long): Boolean

    @Query("DELETE FROM closed_tabs WHERE id = :id")
    protected abstract suspend fun deleteClosed(id: Long)

    /** Keeps only [profileId]'s latest [keep] closed Tabs, by the order they were added, and those [held]. */
    @Query(
        "DELETE FROM closed_tabs WHERE profileId = :profileId AND id NOT IN (:held) AND id NOT IN " +
            "(SELECT id FROM closed_tabs WHERE profileId = :profileId ORDER BY id DESC LIMIT :keep)",
    )
    protected abstract suspend fun trimClosed(profileId: Long, keep: Int, held: List<Long>)

    /** Keeps [profileId]'s latest [keep] closed Tabs and those an "Undo" offer holds ([UndoHolds]). */
    private suspend fun trimClosed(profileId: Long, keep: Int) = trimClosed(profileId, keep, UndoHolds.ids())

    /**
     * Closes [id] and remembers it as closed, showing [url] titled [title], in one step: after a
     * kill the Tab is either still open or on the Recently closed list, never both or neither.
     * Returns the closed row, or null when the Tab or its Profile is gone (it still closes).
     */
    @Transaction
    open suspend fun closeRemembering(id: Long, url: String, title: String, closedAt: Long): ClosedTabEntity? {
        val closed = remember(id, url, title, closedAt) ?: return null
        trimClosed(closed.profileId, ClosedTabDao.KEEP)
        return closed
    }

    /**
     * Closes [tabs] together, as one action, and remembers those with a page, in one step. The
     * list keeps all of them, past its 10, until [ClosedTabDao.trim] runs, so "Undo" can bring
     * every one back (SPEC, "Reopen closed Tab"). Returns the closed rows, in the order of [tabs].
     */
    @Transaction
    open suspend fun closeAllRemembering(tabs: List<ClosingTab>, closedAt: Long): List<ClosedTabEntity> {
        val closed = tabs.mapNotNull { tab ->
            if (tab.url == null) {
                close(tab.id)
                null
            } else {
                remember(tab.id, tab.url, tab.title, closedAt)
            }
        }
        closed.groupingBy { it.profileId }.eachCount().forEach { (profile, count) -> trimClosed(profile, maxOf(ClosedTabDao.KEEP, count)) }
        return closed
    }

    private suspend fun remember(id: Long, url: String, title: String, closedAt: Long): ClosedTabEntity? {
        val row = get(id) ?: return null
        close(id)
        if (!profileIsLive(row.profileId)) return null
        val closed = ClosedTabEntity(profileId = row.profileId, tabId = id, url = url, title = title, closedAt = closedAt, position = row.position, folderId = row.folderId)
        return closed.copy(id = insertClosed(closed))
    }

    /**
     * Opens the closed Tab [closedId] again and takes it off the list, in one step: in its old
     * place when [atEnd] is false, with its old id when that is free, else at the end. Returns the
     * Tab's id, or null when the row is gone (already reopened or cleared) or its Profile is.
     */
    @Transaction
    open suspend fun reopenClosed(closedId: Long, atEnd: Boolean, slot: Int): Long? = reopen(closedId, atEnd, select = true, slot)

    /**
     * "Undo" for Tabs closed together: opens every one of [closedIds] again in its old place and
     * takes it off the list, in one step. Only [shown], the one that was on screen, is selected;
     * with none, the Tab shown now stays. Returns the reopened Tabs' ids.
     */
    @Transaction
    open suspend fun reopenAllClosed(closedIds: List<Long>, shown: Long?, slot: Int): List<Long> =
        closedIds.mapNotNull { reopen(it, atEnd = false, select = it == shown, slot) }

    /** Reopens [closedId] in the window [slot], the one that asked. */
    private suspend fun reopen(closedId: Long, atEnd: Boolean, select: Boolean, slot: Int): Long? {
        val closed = closedRow(closedId) ?: return null
        if (!profileIsLive(closed.profileId)) return null
        // Back in its Folder, if that is still there (SPEC, "Tabs in Folders").
        val folderId = closed.folderId?.takeIf { hasFolder(closed.profileId, it) }
        // The empty Tab a Profile's last close left gives its place back (SPEC, "Reopen closed Tab").
        val emptyOne = onlyEmptyTab(closed.profileId, after = closed.tabId, slot)
        // Unselected, it counts as the least recently used.
        val row = TabEntity(profileId = closed.profileId, url = closed.url, title = closed.title, lastUsed = if (select) maxLastUsed() + 1 else 0, folderId = folderId, windowSlot = slot)
        val id = insertRow(
            when {
                atEnd -> row.copy(position = nextPosition(closed.profileId))
                exists(closed.tabId) -> row.copy(position = closed.position)
                else -> row.copy(id = closed.tabId, position = closed.position)
            },
        )
        deleteClosed(closedId)
        emptyOne?.let { deleteRow(it) }
        return id
    }

    /**
     * [profileId]'s Tab in the window [slot] when that window has only one, that one shows no page
     * and no bookmark, and it opened after the Tab [after]: the empty Tab that Tab's close or Move
     * left, not one the person had.
     */
    @Query(
        "SELECT id FROM tabs WHERE profileId = :profileId AND windowSlot = :slot AND id > :after AND url IS NULL AND bookmarkId IS NULL " +
            "AND (SELECT COUNT(*) FROM tabs WHERE profileId = :profileId AND windowSlot = :slot) = 1",
    )
    protected abstract suspend fun onlyEmptyTab(profileId: Long, after: Long, slot: Int): Long?

    /** Opens a Tab at the end of [profileId]'s list, in the window [slot], selects it, and returns its id. */
    @Transaction
    open suspend fun open(profileId: Long, url: String?, slot: Int): Long =
        insertRow(TabEntity(profileId = profileId, url = url, lastUsed = maxLastUsed() + 1, position = nextPosition(profileId), windowSlot = slot))

    /** Selects [id] without changing its window, for a restored backup. */
    @Transaction
    open suspend fun select(id: Long) = setLastUsed(id, maxLastUsed() + 1)

    /** Selects [id] in the window [slot], which it belongs to from now on (ADR 0018). */
    @Transaction
    open suspend fun selectIn(id: Long, slot: Int) = setLastUsedIn(id, maxLastUsed() + 1, slot)

    @Query("UPDATE tabs SET windowSlot = :to WHERE profileId = :profileId AND windowSlot != :to")
    protected abstract suspend fun moveAllTo(profileId: Long, to: Int)

    @Query("UPDATE tabs SET windowSlot = :to WHERE profileId = :profileId AND windowSlot = :from")
    protected abstract suspend fun moveSlot(profileId: Long, from: Int, to: Int)

    @Query("SELECT id FROM tabs WHERE profileId = :profileId AND windowSlot = :slot ORDER BY lastUsed DESC LIMIT 1")
    protected abstract suspend fun selectedIn(profileId: Long, slot: Int): Long?

    /**
     * The window [slot] starts to show [profileId], which the other window shows, in one step:
     * every Tab of the Profile belongs to the other window, whose selected Tab stays selected, so
     * the person there sees no change, and this window gets a new empty Tab of its own, selected
     * (ADR 0018). Returns that Tab, or null when the Profile is gone.
     */
    @Transaction
    open suspend fun join(profileId: Long, slot: Int, other: Int): Long? {
        if (!profileIsLive(profileId)) return null
        // The other window shows its own Tab used last, or the Profile's while it has none of its own.
        val kept = selectedIn(profileId, other) ?: selectedOf(profileId)
        moveAllTo(profileId, other)
        kept?.let { selectIn(it, other) }
        return open(profileId, null, slot)
    }

    @Query("SELECT id FROM tabs WHERE profileId = :profileId ORDER BY lastUsed DESC LIMIT 1")
    protected abstract suspend fun selectedOf(profileId: Long): Long?

    /**
     * The window [from] no longer shows [profileId], which the window [to] goes on showing: [from]'s
     * Tabs belong to [to] now, in one step, and [to]'s selected Tab stays selected. Nothing closes.
     */
    @Transaction
    open suspend fun handOver(profileId: Long, from: Int, to: Int) {
        val kept = selectedIn(profileId, to)
        moveSlot(profileId, from, to)
        kept?.let { selectIn(it, to) }
    }

    /** Opens an empty Tab in the window [slot] if [profileId] has none there, while the Profile is live. */
    @Transaction
    open suspend fun ensureOneIn(profileId: Long, slot: Int) {
        if (profileIsLive(profileId) && countIn(profileId, slot) == 0) open(profileId, null, slot)
    }

    /**
     * Opens [url] as a new Tab at the end of [profileId]'s list without selecting it: the shown
     * Tab stays (SPEC, "Link and image menu"). Opened from the Tab [openerId], it joins the
     * opener's Folder, at its end. It shows [title] until its page loads. It counts as the least
     * recently used. Returns its id, or null when the Profile is gone.
     */
    @Transaction
    open suspend fun openBehind(profileId: Long, url: String, slot: Int, openerId: Long? = null, title: String = ""): Long? {
        if (!profileIsLive(profileId)) return null
        val opener = openerId?.let { get(it) }?.takeIf { it.profileId == profileId }
        // In the opener's window, which shows it.
        return insertRow(TabEntity(profileId = profileId, url = url, title = title, lastUsed = 0, position = nextPosition(profileId), folderId = opener?.let { folderOf(it) }, windowSlot = opener?.windowSlot ?: slot))
    }

    /** The Folder [tab] is listed in: its own, or its bookmark's for a Pinned Tab. */
    private suspend fun folderOf(tab: TabEntity): Long? =
        (tab.folderId ?: tab.bookmarkId?.let { bookmark(it)?.folderId })?.takeIf { hasFolder(tab.profileId, it) }

    /** [profileId]'s Tab ids in the order the Tab list shows them in. */
    @Query("SELECT id FROM tabs WHERE profileId = :profileId ORDER BY position, id")
    protected abstract suspend fun orderedIds(profileId: Long): List<Long>

    /**
     * Opens [url], or nothing, as a new Tab right after [openerId] in its Profile's list and in
     * its Folder, and selects it: the window [openerId]'s page opened. Returns its id, or null
     * when the opener or its Profile is gone. [opened] gets the id before anyone can see the Tab.
     */
    @Transaction
    open suspend fun openNextTo(openerId: Long, url: String?, opened: (Long) -> Unit = {}): Long? {
        val opener = get(openerId) ?: return null
        if (!profileIsLive(opener.profileId)) return null
        val folderId = folderOf(opener)
        val id = insertRow(TabEntity(profileId = opener.profileId, url = url, lastUsed = maxLastUsed() + 1, folderId = folderId, windowSlot = opener.windowSlot))
        val ids = orderedIds(opener.profileId) - id
        val after = ids.indexOf(openerId) + 1
        reorder(opener.profileId, ids.take(after) + id + ids.drop(after))
        opened(id)
        return id
    }

    /**
     * Opens an empty Tab in [profileId] if it has none, so every Profile always has one. A Profile
     * being deleted gets none: its Tab list empties as it goes, and a Tab opened then would be left
     * behind until the next cold start.
     */
    @Transaction
    open suspend fun ensureOne(profileId: Long, slot: Int = WINDOW_FIRST) {
        if (profileIsLive(profileId) && count(profileId) == 0) open(profileId, null, slot)
    }

    @Query("SELECT EXISTS(SELECT 1 FROM profiles WHERE id = :profileId AND pendingDeletion = 0)")
    protected abstract suspend fun profileIsLive(profileId: Long): Boolean

    /**
     * Opens [url] as a new Tab in [profileId], unless that Profile has been deleted: a deleted
     * Profile's Tabs are gone, and a late one would keep its address on disk. Returns the Tab's
     * id, or null when the Profile is gone.
     */
    @Transaction
    open suspend fun openInLive(profileId: Long, url: String, slot: Int): Long? =
        if (profileIsLive(profileId)) open(profileId, url, slot) else null

    /**
     * Opens [url] as a new Tab in [profileId] and makes that Profile the Active Profile, in one
     * step, so the window never shows one without the other. Returns the Tab's id, or null when
     * the Profile is gone. [opened] gets the id before anyone can see the Tab.
     */
    @Transaction
    open suspend fun openAndActivate(profileId: Long, url: String, slot: Int, opened: (Long) -> Unit = {}): Long? {
        if (activateProfile(profileId) == 0) return null
        return open(profileId, url, slot).also(opened)
    }

    /**
     * Moves [tabs] to [profileId], each carrying only its address: each original Tab closes, and
     * a new Tab in the target Profile, which becomes the Active Profile, loads the address afresh
     * (ADR 0003). Title, scroll position and history stay behind. A Tab with a [MovingTab.title]
     * goes on its Profile's Recently closed list in the same step, so "Undo" can bring it back and
     * a kill leaves it either open or on the list. A Tab that is gone or already there is passed
     * over, and nothing moves when the Profile is gone. Returns what moved, in the order of [tabs].
     */
    @Transaction
    open suspend fun move(tabs: List<MovingTab>, profileId: Long, closedAt: Long, slot: Int): List<MovedTab> {
        val moved = tabs.mapNotNull { tab ->
            val row = get(tab.id) ?: return@mapNotNull null
            if (row.profileId == profileId) return@mapNotNull null
            val to = openAndActivate(profileId, tab.url, slot) ?: return@mapNotNull null
            val closed = if (tab.title != null) {
                remember(tab.id, tab.url, tab.title, closedAt)
            } else {
                close(tab.id)
                null
            }
            MovedTab(to, closed, row.bookmarkId.takeIf { closed == null })
        }
        // Moved together, they stay on the list together until "Undo" is no longer offered.
        moved.mapNotNull { it.closed }.groupingBy { it.profileId }.eachCount().forEach { (profile, count) -> trimClosed(profile, maxOf(ClosedTabDao.KEEP, count)) }
        return moved
    }

    /**
     * "Undo" for a Move, in one step: [profileId], where the Tabs were, becomes the Active Profile
     * again, the Tabs the Move opened, [movedIds], close, and the originals, [closedIds], open
     * again in their places. Only [shownClosed], the one that was on screen, is selected. The two
     * lists go in pairs: a moved Tab whose original is no longer on the list, as after Clear
     * browsing data, stays open where it went. Returns the reopened Tabs' ids, none when the
     * Profile is gone. The Tabs a moved Pinned Tab opened, [pinnedCopies] with its bookmark,
     * close while the bookmark is still there to keep the page, as a Pinned Tab closes.
     */
    @Transaction
    open suspend fun undoMove(profileId: Long, movedIds: List<Long>, closedIds: List<Long>, shownClosed: Long?, slot: Int, pinnedCopies: List<Pair<Long, Long>> = emptyList()): List<Long> {
        if (activateProfile(profileId) == 0) return emptyList()
        pinnedCopies.forEach { (moved, bookmarkId) -> if (bookmark(bookmarkId) != null) close(moved) }
        return movedIds.zip(closedIds).mapNotNull { (moved, closed) ->
            reopen(closed, atEnd = false, select = closed == shownClosed, slot)?.also { close(moved) }
        }
    }

    /**
     * Closes [id]. The Profile's most recently used remaining Tab becomes its selected Tab, and
     * closing its last Tab leaves an empty one.
     */
    @Transaction
    open suspend fun close(id: Long) {
        val row = get(id) ?: return
        deleteRow(id)
        ensureOne(row.profileId, row.windowSlot)
    }

    @Query("DELETE FROM tabs WHERE profileId = :profileId")
    protected abstract suspend fun deleteAllRows(profileId: Long)

    /** Closes every Tab of [profileId], remembering none, and leaves one empty Tab. */
    @Transaction
    open suspend fun closeAll(profileId: Long) {
        deleteAllRows(profileId)
        ensureOne(profileId)
    }
}

/** Where a visit is in the history's order: its time, then its id. */
data class VisitKey(val id: Long, val visitedAt: Long) {
    /** Whether this visit comes before the one at [at] with [atId] in the newest-first order. */
    fun newerThan(at: Long, atId: Long) = visitedAt > at || (visitedAt == at && id > atId)
}

/** One visit's id and address. */
data class VisitAddress(val id: Long, val url: String)

/** One row per page visit, kept per Profile (SPEC, "Browsing features"). */
@Entity(
    tableName = "history",
    foreignKeys = [
        ForeignKey(entity = ProfileEntity::class, parentColumns = ["id"], childColumns = ["profileId"], onDelete = ForeignKey.CASCADE),
    ],
    // The second index finds the visits of one page, for HistoryPages' triggers.
    indices = [Index("profileId", "visitedAt"), Index("profileId", "url", "visitedAt")],
)
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: Long,
    val url: String,
    val title: String = "",
    /** When the page was visited, in milliseconds since the epoch. */
    val visitedAt: Long,
    /** Its address and title as searches compare them ([SearchText.ofVisit]). Kept with the title. */
    @ColumnInfo(defaultValue = "") val search: String = SearchText.ofVisit(url, title),
)

@Dao
abstract class HistoryDao {
    /** A Profile's most recent visits, newest first. */
    @Query("SELECT * FROM history WHERE profileId = :profileId ORDER BY visitedAt DESC, id DESC LIMIT :limit")
    abstract fun observe(profileId: Long, limit: Int): Flow<List<HistoryEntity>>

    /**
     * A Profile's visits whose address or title contains each of [words], text folded by
     * [SearchText], in any order, newest first. SQLite's LIKE can't be trusted with case: it
     * leaves "İ" apart from "i". No words match every visit.
     */
    fun search(profileId: Long, words: List<String>, limit: Int): Flow<List<HistoryEntity>> =
        observeRows(visitQuery("SELECT * FROM history", profileId, words, "", emptyList(), "LIMIT ?", listOf(limit)))

    /**
     * Up to [limit] of the visits [search] would give that come after the visit at [at] with
     * [id] in its order, as the history panel reads its older pages: by where the last page
     * ended, not by an offset, and without the search column.
     */
    suspend fun searchBefore(profileId: Long, words: List<String>, at: Long, id: Long, limit: Int): List<app.jrny.browser.library.Visit> =
        visits(visitQuery(VISIT_COLUMNS, profileId, words, "AND visitedAt <= ? AND (visitedAt < ? OR id < ?)", listOf(at, at, id), "LIMIT ?", listOf(limit)))

    /** The visits [search] would give from the visit at [at] with [id] on, the newest end, read again on each write. */
    fun searchFrom(profileId: Long, words: List<String>, at: Long, id: Long): Flow<List<app.jrny.browser.library.Visit>> =
        observeVisits(visitQuery(VISIT_COLUMNS, profileId, words, "AND visitedAt >= ? AND (visitedAt > ? OR id >= ?)", listOf(at, at, id), "", emptyList()))

    @RawQuery(observedEntities = [HistoryEntity::class])
    protected abstract fun observeRows(query: SupportSQLiteQuery): Flow<List<HistoryEntity>>

    @RawQuery(observedEntities = [HistoryEntity::class])
    protected abstract fun observeVisits(query: SupportSQLiteQuery): Flow<List<app.jrny.browser.library.Visit>>

    @RawQuery
    protected abstract suspend fun visits(query: SupportSQLiteQuery): List<app.jrny.browser.library.Visit>

    @RawQuery
    protected abstract suspend fun keys(query: SupportSQLiteQuery): List<VisitKey>

    @RawQuery
    protected abstract suspend fun pages(query: SupportSQLiteQuery): List<VisitedPage>

    /** [select] of [profileId]'s visits that hold every one of [words], then [where] and [limit], newest first. */
    private fun visitQuery(select: String, profileId: Long, words: List<String>, where: String, whereArgs: List<Any>, limit: String, limitArgs: List<Any>) =
        SimpleSQLiteQuery(
            "$select WHERE profileId = ? ${eachWord(words)} $where ORDER BY visitedAt DESC, id DESC $limit",
            (listOf<Any>(profileId) + words + whereArgs + limitArgs).toTypedArray(),
        )

    /**
     * A sum that changes when a visit from [from] to [to] comes, goes or changes its time, read
     * from the index alone: the history panel looks at its older pages again only then.
     */
    @Query("SELECT COUNT(*) || ' ' || TOTAL(id) || ' ' || TOTAL(visitedAt) FROM history WHERE profileId = :profileId AND visitedAt BETWEEN :from AND :to")
    abstract fun changesBetween(profileId: Long, from: Long, to: Long): Flow<String>

    /** Which visits there are from [from] to [to], read from the index alone. */
    @Query("SELECT id, visitedAt FROM history WHERE profileId = :profileId AND visitedAt BETWEEN :from AND :to")
    abstract suspend fun keysBetween(profileId: Long, from: Long, to: Long): List<VisitKey>

    /** Which visits there are from [from] to [to] that [search] would give for [words]. */
    suspend fun keysMatchingBetween(profileId: Long, words: List<String>, from: Long, to: Long): List<VisitKey> =
        keys(SimpleSQLiteQuery("SELECT id, visitedAt FROM history WHERE profileId = ? AND visitedAt BETWEEN ? AND ? ${eachWord(words)}", (listOf<Any>(profileId, from, to) + words).toTypedArray()))

    /**
     * Every visit of a Profile's latest [pages] distinct pages, newest first. Two addresses that
     * differ only after `#` are one page. The pages are looked for among the 200 addresses
     * visited last, so a visit reads a few rows, not every page: grouping the whole history took
     * 40 ms at 50,000 visits on a laptop, on each visit.
     */
    @Query(
        "WITH recent AS (SELECT url, $PAGE AS page, lastVisited FROM history_pages WHERE profileId = :profileId " +
            "ORDER BY lastVisited DESC LIMIT 200), " +
            "kept AS (SELECT page FROM recent GROUP BY page ORDER BY MAX(lastVisited) DESC LIMIT :pages) " +
            "SELECT * FROM history WHERE profileId = :profileId AND url IN (SELECT url FROM recent WHERE page IN kept) " +
            // The + keeps SQLite from walking every visit in time order to save a sort of a few rows.
            "ORDER BY +visitedAt DESC, id DESC",
    )
    abstract fun recentPages(profileId: Long, pages: Int): Flow<List<HistoryEntity>>

    @Insert
    protected abstract suspend fun insertRow(visit: HistoryEntity): Long

    /** Deletes the Profile's oldest visits beyond [bound]. */
    suspend fun trim(profileId: Long, bound: HistoryBound) = trim(profileId, bound.since, bound.least, bound.most)

    /**
     * Deletes the oldest visits past the latest [most], and those before [since] past the latest
     * [least]. It counts the visits on the index and reads only those that go: keeping the newest
     * by id, as before, read every kept row on each visit.
     */
    @Query(
        "DELETE FROM history WHERE id IN (SELECT id FROM history WHERE profileId = :profileId ORDER BY visitedAt, id " +
            "LIMIT max(0, (SELECT COUNT(*) FROM history WHERE profileId = :profileId) - :most)) " +
            "OR id IN (SELECT id FROM history WHERE profileId = :profileId AND visitedAt < :since ORDER BY visitedAt, id " +
            "LIMIT max(0, (SELECT COUNT(*) FROM history WHERE profileId = :profileId) - :least))",
    )
    protected abstract suspend fun trim(profileId: Long, since: Long, least: Int, most: Int)

    /** Gives the Profile's latest visit of [url] its page title, once the page has reported it. */
    suspend fun setTitle(profileId: Long, url: String, title: String) = setTitle(profileId, url, title, SearchText.ofVisit(url, title))

    @Query(
        "UPDATE history SET title = :title, search = :search WHERE id = " +
            "(SELECT id FROM history WHERE profileId = :profileId AND url = :url ORDER BY visitedAt DESC, id DESC LIMIT 1)",
    )
    protected abstract suspend fun setTitle(profileId: Long, url: String, title: String, search: String)

    /**
     * The pages of [profileId]'s whole history whose address or latest title contains each of
     * [words], text folded by [SearchText], in any order, each page once ([HistoryPageEntity]).
     * Those whose site starts with the first word come first, then those where it starts a word,
     * so inline completion follows what is typed first, then the most used at [now]: their visits
     * and how lately, a rough match for [app.jrny.browser.library.PageRanking.frecency], which
     * SQLite can't compute without log and pow. At most [limit].
     */
    suspend fun matching(profileId: Long, words: List<String>, now: Long, limit: Int): List<VisitedPage> {
        val first = words.firstOrNull() ?: return emptyList()
        // ?1 is the Profile, ?2 the first word, ?3 the time; the other words follow.
        val others = words.drop(1).indices.joinToString("") { " AND instr(search, ?${it + 4}) > 0" }
        return pages(
            SimpleSQLiteQuery(
                "SELECT url, title, visits, lastVisited FROM (SELECT url, title, visits, lastVisited, " +
                    "(instr(search, 'http://' || ?2) = 1 OR instr(search, 'https://' || ?2) = 1 " +
                    "OR instr(search, 'http://www.' || ?2) = 1 OR instr(search, 'https://www.' || ?2) = 1) AS siteFirst, " +
                    "(instr(search, '.' || ?2) > 0 OR instr(search, char(10) || ?2) > 0 " +
                    "OR instr(search, ' ' || ?2) > 0) AS wordFirst " +
                    "FROM history_pages WHERE profileId = ?1 AND instr(search, ?2) > 0$others) " +
                    "ORDER BY siteFirst DESC, wordFirst DESC, " +
                    "(visits + 1) * 1.0 / (1 + max(0, ?3 - lastVisited) / $MONTH_MS) DESC, lastVisited DESC LIMIT $limit",
                (listOf<Any>(profileId, first, now) + words.drop(1)).toTypedArray(),
            ),
        )
    }

    @Query("DELETE FROM history WHERE id IN (:ids)")
    protected abstract suspend fun deleteSome(ids: List<Long>)

    /** Deletes the visits of [ids], a few hundred to a statement, as SQLite takes at most 999 arguments. */
    @Transaction
    open suspend fun delete(ids: List<Long>) = ids.chunked(500).forEach { deleteSome(it) }

    /** Deletes [profileId]'s visits since [since], in milliseconds since the epoch. */
    @Query("DELETE FROM history WHERE profileId = :profileId AND visitedAt >= :since")
    abstract suspend fun clear(profileId: Long, since: Long)

    /** Whether [profileId] visited a page at [origin], such as `https://example.com`: its scheme, host and port. */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM history_pages WHERE profileId = :profileId AND (url = :origin OR " +
            "substr(url, 1, length(:origin) + 1) IN (:origin || '/', :origin || '?', :origin || '#')))",
    )
    abstract suspend fun visited(profileId: Long, origin: String): Boolean

    /** Which of [urls] [profileId] has visited. */
    @Query("SELECT url FROM history_pages WHERE profileId = :profileId AND url IN (:urls)")
    abstract suspend fun visitedOf(profileId: Long, urls: List<String>): List<String>

    /** Each address [profileId] has visited, once. */
    @Query("SELECT url FROM history_pages WHERE profileId = :profileId")
    abstract suspend fun pageAddresses(profileId: Long): List<String>

    /** The address of each of [profileId]'s visits, to find a site's in Kotlin, which knows its subdomains. */
    @Query("SELECT id, url FROM history WHERE profileId = :profileId")
    abstract suspend fun addresses(profileId: Long): List<VisitAddress>

    /** Deletes every visit [profileId] made to [page], an address without its fragment, under any fragment. */
    @Query("DELETE FROM history WHERE profileId = :profileId AND $PAGE = :page")
    abstract suspend fun deletePage(profileId: Long, page: String)

    @Query("SELECT * FROM history WHERE profileId = :profileId ORDER BY visitedAt DESC, id DESC LIMIT 1")
    protected abstract suspend fun latest(profileId: Long): HistoryEntity?

    @Query("UPDATE history SET visitedAt = :visitedAt WHERE id = :id")
    abstract suspend fun setVisitedAt(id: Long, visitedAt: Long)

    /**
     * Records a visit and drops the Profile's oldest visits beyond [keep]. Visiting the address
     * of the Profile's latest visit again only moves that visit's time. Returns what was written,
     * so it can be taken back, or null for a Profile that is gone.
     */
    @Transaction
    open suspend fun record(visit: HistoryEntity, keep: HistoryBound): RecordedVisit? {
        if (!profileIsLive(visit.profileId)) return null
        val latest = latest(visit.profileId)
        if (latest != null && latest.url == visit.url) {
            setVisitedAt(latest.id, visit.visitedAt)
            return RecordedVisit(latest.id, previousVisitedAt = latest.visitedAt)
        }
        val id = insertRow(visit)
        trim(visit.profileId, keep)
        return RecordedVisit(id, previousVisitedAt = null)
    }

    @Query("SELECT EXISTS(SELECT 1 FROM profiles WHERE id = :profileId AND pendingDeletion = 0)")
    protected abstract suspend fun profileIsLive(profileId: Long): Boolean
}

/** 30 days in milliseconds, as SQL. */
private const val MONTH_MS = "2592000000.0"

/** The visits' columns the history panel reads, without the search column. */
private const val VISIT_COLUMNS = "SELECT id, url, title, visitedAt FROM history"

/** A condition that each of [words] is in a row's search column, one bound argument each. */
private fun eachWord(words: List<String>): String = words.joinToString("") { "AND instr(search, ?) > 0 " }

/** A visit's address without its fragment, in SQL: the page it is of. */
private const val PAGE = "(CASE WHEN instr(url, '#') > 0 THEN substr(url, 1, instr(url, '#') - 1) ELSE url END)"

/**
 * How many visits a Profile keeps: every visit since [since], in milliseconds since the epoch, and
 * at least its latest [least] whatever their age, but never more than its latest [most].
 */
data class HistoryBound(val most: Int, val least: Int = most, val since: Long = Long.MIN_VALUE)

/** A page of a Profile's history, with every visit to its address counted ([HistoryDao.matching]). */
data class VisitedPage(val url: String, val title: String, val visits: Int, val lastVisited: Long)

/**
 * What [HistoryDao.record] wrote: a new row, or, with [previousVisitedAt], only a new time on the
 * row the Profile's latest visit already had.
 */
data class RecordedVisit(val id: Long, val previousVisitedAt: Long?)

/**
 * One row per bookmarked address, kept per Profile. An address is bookmarked at most once in a
 * Profile. The Sidebar lists a Profile's bookmarks as its Pinned Tabs (SPEC, "Pinned Tabs").
 */
@Entity(
    tableName = "bookmarks",
    foreignKeys = [
        ForeignKey(entity = ProfileEntity::class, parentColumns = ["id"], childColumns = ["profileId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["profileId", "url"], unique = true)],
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: Long,
    val url: String,
    val title: String = "",
    val createdAt: Long,
    /** The Folder it is in, or null at the top level. Not a foreign key: [BookmarkDao] keeps it right. */
    val folderId: Long? = null,
    /**
     * Its place: lower comes first, among the Profile's top-level bookmarks and Folders, or inside
     * its Folder. One counter per Profile gives every new or moved item the next number.
     */
    @ColumnInfo(defaultValue = "0") val position: Long = 0,
)

/**
 * One row per Folder, a named group of a Profile's bookmarks, open Tabs and other Folders (ADR 0021).
 * Its [parentId] is a foreign key that becomes null when that row goes, so no Folder is ever left
 * without its parent.
 */
@Entity(
    tableName = "folders",
    foreignKeys = [
        ForeignKey(entity = ProfileEntity::class, parentColumns = ["id"], childColumns = ["profileId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = FolderEntity::class, parentColumns = ["id"], childColumns = ["parentId"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("profileId"), Index("parentId")],
)
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: Long,
    val name: String,
    /** Its place among what its parent holds, or among the Profile's top-level bookmarks and Folders. */
    val position: Long = 0,
    /** Whether the Sidebar hides its bookmarks. */
    val collapsed: Boolean = false,
    val createdAt: Long,
    /** The `ProfileColor` its rows and cards are marked with, or null for none. */
    val color: String? = null,
    /**
     * The Folder it is in, of the same Profile, or null at the top level. Only [BookmarkDao.moveFolder]
     * changes it, so no Folder is ever within itself.
     */
    @ColumnInfo(defaultValue = "NULL") val parentId: Long? = null,
)

/** A Folder and its parent: what the rules of the tree need ([FolderTree]). */
data class FolderLink(val id: Long, val parentId: Long?)

/** A bookmark as it was when it was removed, with the Tab that showed it as its Pinned Tab: what "Undo" puts back. */
data class RemovedBookmark(val row: BookmarkEntity, val pinnedTab: Long?)

/**
 * A bookmark just removed, kept only while its "Undo" is on offer, so the offer outlives a window
 * Android rebuilds (SPEC, "Pinned Tabs"). The row goes when the offer ends, and every row goes
 * when Okapi starts, as Recently closed keeps a closed Tab's address for its own Undo.
 */
@Entity(
    tableName = "removed_bookmarks",
    foreignKeys = [
        ForeignKey(entity = ProfileEntity::class, parentColumns = ["id"], childColumns = ["profileId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["profileId"])],
)
data class RemovedBookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookmarkId: Long,
    val profileId: Long,
    val url: String,
    val title: String,
    val createdAt: Long,
    val folderId: Long?,
    val position: Long,
    /** The Tab that showed it as its Pinned Tab, if one did. */
    val pinnedTab: Long?,
)

/**
 * A Folder as it was when it was deleted, with what it handed to its parent: the ids of its
 * bookmarks, Folders and open Tabs. What "Undo" puts back (SPEC, "Tabs in Folders").
 */
data class RemovedFolder(val row: FolderEntity, val bookmarks: List<Long>, val folders: List<Long>, val tabs: List<Long>)

/**
 * A Folder just deleted, kept only while its "Undo" is on offer, as [RemovedBookmarkEntity] keeps a
 * bookmark, so the offer outlives a window Android rebuilds. The ids of what it held are kept as
 * text, separated by commas.
 */
@Entity(
    tableName = "removed_folders",
    foreignKeys = [
        ForeignKey(entity = ProfileEntity::class, parentColumns = ["id"], childColumns = ["profileId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["profileId"])],
)
data class RemovedFolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val folderId: Long,
    val profileId: Long,
    val name: String,
    val position: Long,
    val collapsed: Boolean,
    val createdAt: Long,
    val color: String?,
    val parentId: Long?,
    val bookmarks: String,
    val folders: String,
    val tabs: String,
)

@Dao
abstract class BookmarkDao {
    /** A Profile's bookmarks, in their order. */
    @Query("SELECT * FROM bookmarks WHERE profileId = :profileId ORDER BY position, id")
    abstract fun observe(profileId: Long): Flow<List<BookmarkEntity>>

    /** A Profile's Folders, in their order. */
    @Query("SELECT * FROM folders WHERE profileId = :profileId ORDER BY position, id")
    abstract fun observeFolders(profileId: Long): Flow<List<FolderEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertRow(bookmark: BookmarkEntity): Long

    @Insert
    protected abstract suspend fun insertFolder(folder: FolderEntity): Long

    @Query("SELECT * FROM bookmarks WHERE id = :id")
    protected abstract suspend fun get(id: Long): BookmarkEntity?

    @Query("SELECT * FROM bookmarks WHERE profileId = :profileId AND url = :url")
    protected abstract suspend fun find(profileId: Long, url: String): BookmarkEntity?

    @Query("SELECT * FROM folders WHERE id = :id")
    protected abstract suspend fun folder(id: Long): FolderEntity?

    @Query("SELECT * FROM tabs WHERE id = :id")
    protected abstract suspend fun tab(id: Long): TabEntity?

    @Query("DELETE FROM bookmarks WHERE id = :id")
    protected abstract suspend fun deleteRow(id: Long)

    @Query("DELETE FROM folders WHERE id = :id")
    protected abstract suspend fun deleteFolderRow(id: Long)

    /** The Tab that showed the bookmark becomes an ordinary Tab. */
    @Query("UPDATE tabs SET bookmarkId = NULL WHERE bookmarkId = :bookmarkId")
    protected abstract suspend fun unpinTabs(bookmarkId: Long)

    @Query("UPDATE tabs SET bookmarkId = :bookmarkId WHERE id = :tabId")
    protected abstract suspend fun setTabBookmark(tabId: Long, bookmarkId: Long)

    @Query("UPDATE bookmarks SET title = :title WHERE id = :id")
    abstract suspend fun rename(id: Long, title: String)

    /** Gives bookmark [id] the address [url]. Throws when its Profile already has a bookmark of [url]. */
    @Query("UPDATE bookmarks SET url = :url WHERE id = :id")
    abstract suspend fun setUrl(id: Long, url: String)

    @Query("UPDATE bookmarks SET folderId = :folderId, position = :position WHERE id = :id")
    protected abstract suspend fun place(id: Long, folderId: Long?, position: Long)

    @Query("UPDATE bookmarks SET folderId = :to WHERE folderId = :folderId")
    protected abstract suspend fun moveBookmarksOut(folderId: Long, to: Long?)

    /** The Folder's open Tabs stay open, in its parent or as ordinary Tabs. */
    @Query("UPDATE tabs SET folderId = :to WHERE folderId = :folderId")
    protected abstract suspend fun moveTabsOut(folderId: Long, to: Long?)

    @Query("UPDATE folders SET parentId = :to WHERE parentId = :folderId")
    protected abstract suspend fun moveFoldersOut(folderId: Long, to: Long?)

    @Query("UPDATE folders SET parentId = :parentId, position = :position WHERE id = :id")
    protected abstract suspend fun placeFolder(id: Long, parentId: Long?, position: Long)

    /** Each of the Profile's Folders with its parent. */
    @Query("SELECT id, parentId FROM folders WHERE profileId = :profileId")
    protected abstract suspend fun linksOf(profileId: Long): List<FolderLink>

    private suspend fun treeOf(profileId: Long): Map<Long, Long?> = linksOf(profileId).associate { it.id to it.parentId }

    @Query("UPDATE folders SET name = :name WHERE id = :id")
    abstract suspend fun renameFolder(id: Long, name: String)

    @Query("UPDATE folders SET collapsed = :collapsed WHERE id = :id")
    abstract suspend fun setCollapsed(id: Long, collapsed: Boolean)

    @Query("UPDATE folders SET color = :color WHERE id = :id")
    abstract suspend fun setFolderColor(id: Long, color: String?)

    @Query("UPDATE bookmarks SET position = :position WHERE id = :id AND profileId = :profileId")
    protected abstract suspend fun setPosition(profileId: Long, id: Long, position: Long)

    @Query("UPDATE folders SET position = :position WHERE id = :id AND profileId = :profileId")
    protected abstract suspend fun setFolderPosition(profileId: Long, id: Long, position: Long)

    /** The next place in [profileId]'s order, after every bookmark and Folder it has. */
    @Query(
        "SELECT 1 + MAX(" +
            "COALESCE((SELECT MAX(position) FROM bookmarks WHERE profileId = :profileId), 0), " +
            "COALESCE((SELECT MAX(position) FROM folders WHERE profileId = :profileId), 0))",
    )
    protected abstract suspend fun nextPosition(profileId: Long): Long

    @Query("SELECT EXISTS(SELECT 1 FROM bookmarks WHERE profileId = :profileId AND url = :url)")
    protected abstract suspend fun has(profileId: Long, url: String): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM profiles WHERE id = :profileId AND pendingDeletion = 0)")
    protected abstract suspend fun profileIsLive(profileId: Long): Boolean

    /**
     * Bookmarks the address at the end of the Profile's top level, unless the Profile already has
     * it, or is gone. Returns the bookmark's id either way, or null for a Profile that is gone.
     */
    @Transaction
    open suspend fun add(bookmark: BookmarkEntity): Long? {
        if (!profileIsLive(bookmark.profileId)) return null
        find(bookmark.profileId, bookmark.url)?.let { return it.id }
        return insertRow(bookmark.copy(position = nextPosition(bookmark.profileId)))
    }

    @Query("SELECT id FROM tabs WHERE bookmarkId = :bookmarkId LIMIT 1")
    protected abstract suspend fun pinnedTabOf(bookmarkId: Long): Long?

    /**
     * Removes the bookmark. A Tab that showed it as a Pinned Tab stays open as an ordinary Tab.
     * Returns what was removed, for [restore], or null when it was gone already.
     */
    @Transaction
    open suspend fun delete(id: Long): RemovedBookmark? {
        val row = get(id) ?: return null
        val tab = pinnedTabOf(id)
        unpinTabs(id)
        deleteRow(id)
        return RemovedBookmark(row, tab)
    }

    /**
     * Puts back a bookmark that [delete] removed: its id, name, place and Folder, and its Pinned
     * Tab if that Tab is still open and pinned to nothing else. Nothing comes back when its Profile
     * is gone or has bookmarked the address again. A Folder deleted since leaves it at the top
     * level. Returns whether it came back.
     */
    @Transaction
    open suspend fun restore(removed: RemovedBookmark): Boolean {
        val row = removed.row
        if (!profileIsLive(row.profileId) || has(row.profileId, row.url)) return false
        if (insertRow(row.copy(folderId = row.folderId?.takeIf { folder(it) != null })) == -1L) return false
        removed.pinnedTab?.let { tab(it) }?.takeIf { it.profileId == row.profileId && it.bookmarkId == null }?.let { setTabBookmark(it.id, row.id) }
        return true
    }

    @Insert
    protected abstract suspend fun insertRemoved(row: RemovedBookmarkEntity): Long

    @Query("SELECT * FROM removed_bookmarks WHERE id = :id")
    protected abstract suspend fun removedRow(id: Long): RemovedBookmarkEntity?

    /** Keeps [removed] while its "Undo" is on offer. Returns the row's id. */
    open suspend fun keepRemoved(removed: RemovedBookmark): Long = removed.row.let { row ->
        insertRemoved(RemovedBookmarkEntity(0, row.id, row.profileId, row.url, row.title, row.createdAt, row.folderId, row.position, removed.pinnedTab))
    }

    /** The bookmark [keepRemoved] kept as [id], or null once it is forgotten. */
    open suspend fun removed(id: Long): RemovedBookmark? = removedRow(id)?.let {
        RemovedBookmark(BookmarkEntity(it.bookmarkId, it.profileId, it.url, it.title, it.createdAt, it.folderId, it.position), it.pinnedTab)
    }

    @Query("DELETE FROM removed_bookmarks WHERE id = :id")
    abstract suspend fun forgetRemoved(id: Long)

    @Query("DELETE FROM removed_bookmarks")
    abstract suspend fun forgetAllRemoved()

    /** Removes each bookmark of [ids] in one step, and returns what [restoreAll] needs for those still there. */
    @Transaction
    open suspend fun deleteAll(ids: List<Long>): List<RemovedBookmark> = ids.mapNotNull { delete(it) }

    /** Puts back each of [removed] in one step, as [restore] does one. Returns how many came back. */
    @Transaction
    open suspend fun restoreAll(removed: List<RemovedBookmark>): Int = removed.count { restore(it) }

    /** Removes the Profile's bookmark of [url], and returns what [restore] needs, or null when it had none. */
    @Transaction
    open suspend fun remove(profileId: Long, url: String): RemovedBookmark? = find(profileId, url)?.let { delete(it.id) }

    /**
     * Removes the Profile's bookmark of that address if it has one, and adds it otherwise, decided
     * by what is in the table now. A newly added bookmark takes the Tab [pinTabId], if that is a
     * Tab of the same Profile, as its Pinned Tab, in the same step: two quick toggles can't leave
     * the second one's removal undone by the first one's pinning. A removal hands [onRemoved]
     * what [restore] needs. Returns whether the address is bookmarked afterwards.
     */
    @Transaction
    open suspend fun toggle(bookmark: BookmarkEntity, pinTabId: Long? = null, onRemoved: (RemovedBookmark) -> Unit = {}): Boolean {
        if (has(bookmark.profileId, bookmark.url)) {
            remove(bookmark.profileId, bookmark.url)?.let(onRemoved)
            return false
        }
        val id = add(bookmark) ?: return false
        if (pinTabId != null && tab(pinTabId)?.profileId == bookmark.profileId) setTabBookmark(pinTabId, id)
        return true
    }

    /**
     * Pins the Tab [tabId]: bookmarks [bookmark]'s address in the Tab's Profile, unless it is
     * bookmarked already, and makes the Tab that bookmark's Pinned Tab. A bookmark has one Pinned
     * Tab, so a Tab that showed it before becomes an ordinary Tab, and so does this Tab for a
     * bookmark it showed before. Returns the bookmark's id, or null when the Tab is gone.
     */
    @Transaction
    open suspend fun pin(tabId: Long, bookmark: BookmarkEntity): Long? {
        val tab = tab(tabId) ?: return null
        val id = add(bookmark.copy(profileId = tab.profileId)) ?: return null
        unpinTabs(id)
        setTabBookmark(tabId, id)
        return id
    }

    /** Moves the bookmark into [folderId], or to the top level with null, at the end. */
    @Transaction
    open suspend fun move(id: Long, folderId: Long?) {
        val bookmark = get(id) ?: return
        // A Folder of another Profile, or one that is gone, takes nothing.
        if (folderId != null && folder(folderId)?.profileId != bookmark.profileId) return
        place(id, folderId, nextPosition(bookmark.profileId))
    }

    /**
     * Adds an empty Folder at the end of [parentId], a Folder of the same Profile, or of the top
     * level with null. Null for a Profile that is gone, or a parent that is gone, of another
     * Profile or already [FolderTree.MAX_DEPTH] deep.
     */
    @Transaction
    open suspend fun addFolder(profileId: Long, name: String, createdAt: Long, parentId: Long? = null): Long? {
        if (!profileIsLive(profileId)) return null
        if (parentId != null && (folder(parentId)?.profileId != profileId || FolderTree.depth(treeOf(profileId), parentId) >= FolderTree.MAX_DEPTH)) return null
        return insertFolder(FolderEntity(profileId = profileId, name = name, position = nextPosition(profileId), createdAt = createdAt, parentId = parentId))
    }

    /**
     * Moves Folder [id], with all it holds, to the end of [parentId], or of the top level with null.
     * The only change of a Folder's parent there is: [FolderTree.canMove] refuses a Folder of another
     * Profile, a move into the Folder itself or a Folder inside it, and one that makes the tree
     * too deep. Returns whether it moved.
     */
    @Transaction
    open suspend fun moveFolder(id: Long, parentId: Long?): Boolean {
        val folder = folder(id) ?: return false
        val tree = treeOf(folder.profileId)
        if (!FolderTree.canMove(tree, id, parentId)) return false
        placeFolder(id, parentId, nextPosition(folder.profileId))
        return true
    }

    @Query("SELECT id FROM bookmarks WHERE folderId = :folderId")
    protected abstract suspend fun bookmarksIn(folderId: Long): List<Long>

    @Query("SELECT id FROM tabs WHERE folderId = :folderId")
    protected abstract suspend fun tabsIn(folderId: Long): List<Long>

    @Query("SELECT id FROM folders WHERE parentId = :folderId")
    protected abstract suspend fun foldersIn(folderId: Long): List<Long>

    /**
     * Deletes the Folder. What it holds, its bookmarks, open Tabs and Folders, goes to its own
     * parent, or to the top level, and keeps its place in the order. Returns what was deleted and
     * what it held, for [restoreFolder], or null when it was gone already.
     */
    @Transaction
    open suspend fun deleteFolder(id: Long): RemovedFolder? {
        val row = folder(id) ?: return null
        val removed = RemovedFolder(row, bookmarksIn(id), foldersIn(id), tabsIn(id))
        val to = row.parentId
        moveBookmarksOut(id, to)
        moveTabsOut(id, to)
        moveFoldersOut(id, to)
        deleteFolderRow(id)
        return removed
    }

    @Insert
    protected abstract suspend fun insertFolderRow(folder: FolderEntity): Long

    @Query("UPDATE bookmarks SET folderId = :folderId WHERE id IN (:ids) AND profileId = :profileId AND folderId IS :was")
    protected abstract suspend fun moveBookmarksBack(profileId: Long, ids: List<Long>, was: Long?, folderId: Long)

    @Query("UPDATE tabs SET folderId = :folderId WHERE id IN (:ids) AND profileId = :profileId AND folderId IS :was")
    protected abstract suspend fun moveTabsBack(profileId: Long, ids: List<Long>, was: Long?, folderId: Long)

    @Query("UPDATE folders SET parentId = :parentId WHERE id = :id")
    protected abstract suspend fun setParent(id: Long, parentId: Long)

    /**
     * Puts back a Folder that [deleteFolder] deleted, in one step: its id, name, color, place and
     * whether it was collapsed, in its parent, or at the top level when that parent is gone or
     * now too deep. Of what it held, only what is still where the delete put it comes back into
     * it; what the person moved since stays. A Folder comes back only where [FolderTree.canMove]
     * allows. Nothing comes back when its Profile is gone or the Folder is there already.
     * Returns whether it came back.
     */
    @Transaction
    open suspend fun restoreFolder(removed: RemovedFolder): Boolean {
        val row = removed.row
        if (!profileIsLive(row.profileId) || folder(row.id) != null) return false
        val tree = treeOf(row.profileId)
        val parent = row.parentId?.takeIf { folder(it)?.profileId == row.profileId && FolderTree.depth(tree, it) < FolderTree.MAX_DEPTH }
        insertFolderRow(row.copy(parentId = parent))
        removed.bookmarks.chunked(500).forEach { moveBookmarksBack(row.profileId, it, row.parentId, row.id) }
        removed.tabs.chunked(500).forEach { moveTabsBack(row.profileId, it, row.parentId, row.id) }
        val now = treeOf(row.profileId)
        removed.folders.filter { now.containsKey(it) && now[it] == row.parentId && FolderTree.canMove(now, it, row.id) }.forEach { setParent(it, row.id) }
        return true
    }

    @Insert
    protected abstract suspend fun insertRemovedFolder(row: RemovedFolderEntity): Long

    @Query("SELECT * FROM removed_folders WHERE id = :id")
    protected abstract suspend fun removedFolderRow(id: Long): RemovedFolderEntity?

    /** Keeps [removed] while its "Undo" is on offer. Returns the row's id. */
    open suspend fun keepRemovedFolder(removed: RemovedFolder): Long = removed.row.let { row ->
        insertRemovedFolder(
            RemovedFolderEntity(
                0, row.id, row.profileId, row.name, row.position, row.collapsed, row.createdAt, row.color, row.parentId,
                removed.bookmarks.joinToString(","), removed.folders.joinToString(","), removed.tabs.joinToString(","),
            ),
        )
    }

    /** The Folder [keepRemovedFolder] kept as [id], or null once it is forgotten. */
    open suspend fun removedFolder(id: Long): RemovedFolder? = removedFolderRow(id)?.let {
        fun ids(text: String) = text.split(',').mapNotNull(String::toLongOrNull)
        RemovedFolder(
            FolderEntity(it.folderId, it.profileId, it.name, it.position, it.collapsed, it.createdAt, it.color, it.parentId),
            ids(it.bookmarks), ids(it.folders), ids(it.tabs),
        )
    }

    @Query("DELETE FROM removed_folders WHERE id = :id")
    abstract suspend fun forgetRemovedFolder(id: Long)

    @Query("DELETE FROM removed_folders")
    abstract suspend fun forgetAllRemovedFolders()

    @Query("SELECT url FROM bookmarks WHERE profileId = :profileId")
    protected abstract suspend fun urls(profileId: Long): List<String>

    @Query("SELECT * FROM folders WHERE profileId = :profileId")
    protected abstract suspend fun foldersOf(profileId: Long): List<FolderEntity>

    /** The ids of the Profile's Folders by the keys of their paths ([FolderTree.key]); the first of two at one path. */
    private suspend fun folderKeys(profileId: Long): MutableMap<String, Long> {
        val rows = foldersOf(profileId).sortedBy { it.id }
        val byId = rows.associateBy { it.id }
        val keys = HashMap<String, Long>()
        rows.forEach { folder ->
            val path = generateSequence(folder) { it.parentId?.let(byId::get) }.take(FolderTree.MAX_DEPTH).map { it.name }.toList().asReversed()
            keys.putIfAbsent(FolderTree.key(path), folder.id)
        }
        return keys
    }

    /** What [file] would add to the Profile now, or null for a Profile that is gone (SPEC, "Bookmark files"). */
    @Transaction
    open suspend fun planImport(profileId: Long, file: BookmarkFile, into: String? = null): BookmarkImport? {
        if (!profileIsLive(profileId)) return null
        return BookmarkImport.plan(file, urls(profileId).toSet(), folderKeys(profileId).keys, into)
    }

    /**
     * Adds what [file] holds and the Profile doesn't, in one step: after the Profile's own
     * bookmarks and Folders, in the file's order, each with the file's date or else [now]. A
     * Folder the Profile has at a path, ignoring case, takes the file's bookmarks there, at its
     * end, and a new Folder goes inside the one it is in. With [into], all of it goes in a new
     * collapsed Folder of that name ([BookmarkImport.freeName]). Returns what was added, or null
     * for a Profile that is gone.
     */
    @Transaction
    open suspend fun importFile(profileId: Long, file: BookmarkFile, now: Long, into: String? = null): ImportedBookmarks? {
        if (!profileIsLive(profileId)) return null
        val folders = folderKeys(profileId)
        val plan = BookmarkImport.plan(file, urls(profileId).toSet(), folders.keys.toSet(), into)
        var position = nextPosition(profileId)
        val bookmarks = ArrayList<Long>()
        val added = ArrayList<Long>()
        plan.steps.forEach { step ->
            when (step) {
                is BookmarkImport.Step.NewFolder -> {
                    // The plan names a parent before its Folders, so its id is known.
                    val parent = step.parent?.let(folders::get)
                    val id = insertFolder(FolderEntity(profileId = profileId, name = step.name, position = position++, collapsed = step.collapsed, createdAt = step.addedAt ?: now, parentId = parent))
                    folders[step.key] = id
                    added += id
                }
                is BookmarkImport.Step.NewBookmark -> {
                    val row = BookmarkEntity(
                        profileId = profileId,
                        url = step.url,
                        title = step.title,
                        createdAt = step.addedAt ?: now,
                        folderId = step.folder?.let(folders::get),
                        position = position++,
                    )
                    insertRow(row).takeIf { it > 0 }?.let(bookmarks::add)
                }
            }
        }
        return ImportedBookmarks(plan, bookmarks, added)
    }

    /**
     * Undoes [importFile]: the bookmarks and Folders it added go, in one step, whatever was done with
     * them since. A Tab that showed one as its Pinned Tab, or that was put in one of the Folders,
     * stays open as an ordinary Tab.
     */
    @Transaction
    open suspend fun undoImport(imported: ImportedBookmarks) {
        imported.bookmarks.forEach { id ->
            unpinTabs(id)
            deleteRow(id)
        }
        // The deepest first, so none of them is left inside another.
        imported.folders.asReversed().forEach { deleteFolder(it) }
    }

    /**
     * Gives the listed bookmarks and Folders of [profileId] new places, in the order given: the
     * new order of the Profile's top level, or of one Folder's bookmarks.
     */
    @Transaction
    open suspend fun reorder(profileId: Long, order: List<Placed>) {
        var position = nextPosition(profileId)
        order.forEach { item ->
            if (item.folder) setFolderPosition(profileId, item.id, position++) else setPosition(profileId, item.id, position++)
        }
    }
}

/** A bookmark or a Folder ([folder]) by its id: an entry of a list being put in a new order. */
data class Placed(val id: Long, val folder: Boolean)

/** What importing a bookmark file did ([BookmarkDao.importFile]): its [plan], and the rows it added, for "Undo". */
data class ImportedBookmarks(val plan: BookmarkImport, val bookmarks: List<Long>, val folders: List<Long>)

/**
 * One row per download a Profile started: the Profile's own list of what it downloaded. Okapi
 * writes the file itself, at [fileUri]; a row from before GeckoView names a file of Android's
 * system downloader by [downloadId] instead.
 */
@Entity(
    tableName = "downloads",
    foreignKeys = [
        ForeignKey(entity = ProfileEntity::class, parentColumns = ["id"], childColumns = ["profileId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("profileId", "startedAt")],
)
data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: Long,
    val downloadId: Long,
    val url: String,
    val fileName: String,
    val mimeType: String,
    val startedAt: Long,
    /** A file Okapi saved itself, a page's own, at this address in the Downloads folder; [downloadId] is then 0. */
    @ColumnInfo(defaultValue = "NULL")
    val fileUri: String? = null,
    /** True when [url] is the file's own web address, which a retry fetches again; false for a file a page made. */
    @ColumnInfo(defaultValue = "0")
    val webFile: Boolean = false,
    /** The site's ETag or Last-Modified for the file, which a retry sends to go on where it stopped. */
    @ColumnInfo(defaultValue = "NULL")
    val validator: String? = null,
)

@Dao
abstract class DownloadDao {
    /** A Profile's downloads, newest first. */
    @Query("SELECT * FROM downloads WHERE profileId = :profileId ORDER BY startedAt DESC, id DESC")
    abstract fun observe(profileId: Long): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE fileUri = :fileUri LIMIT 1")
    abstract suspend fun byFile(fileUri: String): DownloadEntity?

    @Insert
    protected abstract suspend fun insertRow(download: DownloadEntity): Long

    @Query("DELETE FROM downloads WHERE id = :id")
    abstract suspend fun delete(id: Long)

    @Query("UPDATE downloads SET fileName = :fileName WHERE fileUri = :fileUri")
    abstract suspend fun rename(fileUri: String, fileName: String)

    /** Lists the download in its Profile. Returns false, and lists nothing, when the Profile is gone. */
    @Transaction
    open suspend fun add(download: DownloadEntity): Boolean {
        if (!profileIsLive(download.profileId)) return false
        insertRow(download)
        return true
    }

    @Query("SELECT EXISTS(SELECT 1 FROM profiles WHERE id = :profileId AND pendingDeletion = 0)")
    protected abstract suspend fun profileIsLive(profileId: Long): Boolean
}

/**
 * One row per Site Rule: Incoming Links whose address [pattern] covers open in [profileId]
 * (SPEC, "Site Rules"). A pattern has one rule, so it never names two Profiles.
 */
@Entity(
    tableName = "site_rules",
    foreignKeys = [
        ForeignKey(entity = ProfileEntity::class, parentColumns = ["id"], childColumns = ["profileId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["pattern"], unique = true), Index("profileId")],
)
data class SiteRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pattern: String,
    val profileId: Long,
    val createdAt: Long,
)

@Dao
abstract class SiteRuleDao {
    /** Every rule, oldest first. */
    @Query("SELECT * FROM site_rules ORDER BY id")
    abstract fun observe(): Flow<List<SiteRuleEntity>>

    @Query("SELECT * FROM site_rules ORDER BY id")
    abstract suspend fun all(): List<SiteRuleEntity>

    @Insert
    protected abstract suspend fun insertRow(rule: SiteRuleEntity): Long

    @Query("UPDATE site_rules SET pattern = :pattern, profileId = :profileId WHERE id = :id")
    protected abstract suspend fun updateRow(id: Long, pattern: String, profileId: Long): Int

    @Query("DELETE FROM site_rules WHERE pattern = :pattern AND id != :exceptId")
    protected abstract suspend fun deleteOthersWith(pattern: String, exceptId: Long)

    @Query("DELETE FROM site_rules WHERE id = :id")
    abstract suspend fun delete(id: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM profiles WHERE id = :profileId AND pendingDeletion = 0)")
    protected abstract suspend fun profileIsLive(profileId: Long): Boolean

    /**
     * Saves a rule: the one with [id] is changed, and without an [id], or when that rule is gone,
     * a new one is added. Another rule with the same pattern is replaced. Returns the rule's id,
     * or null, with nothing saved, when the Profile is gone.
     */
    @Transaction
    open suspend fun save(id: Long?, pattern: String, profileId: Long, createdAt: Long): Long? {
        if (!profileIsLive(profileId)) return null
        deleteOthersWith(pattern, exceptId = id ?: 0)
        if (id != null && updateRow(id, pattern, profileId) > 0) return id
        return insertRow(SiteRuleEntity(pattern = pattern, profileId = profileId, createdAt = createdAt))
    }

    @Query("SELECT EXISTS(SELECT 1 FROM site_rules WHERE pattern = :pattern)")
    protected abstract suspend fun hasPattern(pattern: String): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM site_rules WHERE id = :id)")
    protected abstract suspend fun hasId(id: Long): Boolean

    /**
     * Puts back a rule just deleted, under its old [id] so it keeps its place among rules that
     * cover the same links. Nothing comes back when its Profile is gone or a rule for the pattern
     * was saved meanwhile, which stays. Returns whether it came back.
     */
    @Transaction
    open suspend fun restore(id: Long, pattern: String, profileId: Long, createdAt: Long): Boolean {
        if (!profileIsLive(profileId) || hasPattern(pattern)) return false
        return insertRow(SiteRuleEntity(id = if (hasId(id)) 0 else id, pattern = pattern, profileId = profileId, createdAt = createdAt)) > 0
    }
}

/**
 * One row per thing a Profile remembers about a site (SPEC, "Site permissions and Site
 * settings"): [setting] is a `SiteSetting` key, and [enabled] says allowed (or desktop version
 * on) or blocked. A setting without a row is unset. The site's zoom is the setting `zoom`, with
 * its percentage in [level] (SPEC, "Zoom").
 */
@Entity(
    tableName = "site_settings",
    primaryKeys = ["profileId", "origin", "setting"],
    foreignKeys = [
        ForeignKey(entity = ProfileEntity::class, parentColumns = ["id"], childColumns = ["profileId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class SiteSettingEntity(
    val profileId: Long,
    val origin: String,
    val setting: String,
    val enabled: Boolean,
    val level: Int? = null,
)

@Dao
abstract class SiteSettingDao {
    /** A Profile's settings, by site in alphabetical order. */
    @Query("SELECT * FROM site_settings WHERE profileId = :profileId ORDER BY origin, setting")
    abstract fun observe(profileId: Long): Flow<List<SiteSettingEntity>>

    /** Every Profile's sites that have [setting] on, such as all desktop sites. */
    @Query("SELECT * FROM site_settings WHERE setting = :setting AND enabled = 1")
    abstract fun observeOn(setting: String): Flow<List<SiteSettingEntity>>

    /** Every Profile's rows for [setting], such as all zoomed sites. */
    @Query("SELECT * FROM site_settings WHERE setting = :setting")
    abstract fun observeAll(setting: String): Flow<List<SiteSettingEntity>>

    @Query("SELECT enabled FROM site_settings WHERE profileId = :profileId AND origin = :origin AND setting = :setting")
    abstract suspend fun get(profileId: Long, origin: String, setting: String): Boolean?

    @Upsert
    protected abstract suspend fun upsertRow(row: SiteSettingEntity)

    @Query("DELETE FROM site_settings WHERE profileId = :profileId AND origin = :origin AND setting = :setting")
    abstract suspend fun delete(profileId: Long, origin: String, setting: String)

    @Query("DELETE FROM site_settings WHERE profileId = :profileId")
    abstract suspend fun deleteAll(profileId: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM profiles WHERE id = :profileId AND pendingDeletion = 0)")
    protected abstract suspend fun profileIsLive(profileId: Long): Boolean

    /** Keeps [row], replacing what the site had for that setting. Nothing is kept for a deleted Profile. */
    @Transaction
    open suspend fun set(row: SiteSettingEntity) {
        if (profileIsLive(row.profileId)) upsertRow(row)
    }
}

/**
 * One row per recently closed Tab of a Profile (SPEC, "Reopen closed Tab"): its address and
 * title, and the id and place it had, so Undo puts it back there. A Profile keeps its latest
 * [ClosedTabDao.KEEP].
 */
@Entity(
    tableName = "closed_tabs",
    foreignKeys = [
        ForeignKey(entity = ProfileEntity::class, parentColumns = ["id"], childColumns = ["profileId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("profileId", "closedAt")],
)
data class ClosedTabEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: Long,
    val tabId: Long,
    val url: String,
    val title: String,
    val closedAt: Long,
    /** Its [TabEntity.position] when it closed. */
    @ColumnInfo(defaultValue = "0") val position: Long = 0,
    /** The Folder it was grouped in when it closed (SPEC, "Tabs in Folders"). */
    val folderId: Long? = null,
)

@Dao
abstract class ClosedTabDao {
    /** A Profile's recently closed Tabs, newest first. */
    @Query("SELECT * FROM closed_tabs WHERE profileId = :profileId ORDER BY id DESC")
    abstract fun observe(profileId: Long): Flow<List<ClosedTabEntity>>

    @Query("DELETE FROM closed_tabs WHERE id = :id")
    abstract suspend fun delete(id: Long)

    @Query("SELECT * FROM closed_tabs WHERE id IN (:ids)")
    abstract suspend fun find(ids: List<Long>): List<ClosedTabEntity>

    /** Forgets the Tabs [profileId] closed since [since], in milliseconds since the epoch. */
    @Query("DELETE FROM closed_tabs WHERE profileId = :profileId AND closedAt >= :since")
    abstract suspend fun clear(profileId: Long, since: Long)

    /**
     * Keeps only [profileId]'s latest [keep], once "Undo" for Tabs closed together is no longer
     * offered, and those another offer still [held].
     */
    @Query(
        "DELETE FROM closed_tabs WHERE profileId = :profileId AND id NOT IN (:held) AND id NOT IN " +
            "(SELECT id FROM closed_tabs WHERE profileId = :profileId ORDER BY id DESC LIMIT :keep)",
    )
    abstract suspend fun trim(profileId: Long, keep: Int, held: List<Long>)

    companion object {
        const val KEEP = 10
    }
}

/**
 * One row per Home Screen Shortcut (SPEC, "Add to Home screen"). The launcher holds only [id], a
 * random name; the address and the Profile stay here, so no other app can make a shortcut's
 * intent open a page in a chosen Profile.
 */
@Entity(
    tableName = "shortcuts",
    foreignKeys = [
        ForeignKey(entity = ProfileEntity::class, parentColumns = ["id"], childColumns = ["profileId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("profileId")],
)
data class ShortcutEntity(
    @PrimaryKey val id: String,
    val profileId: Long,
    val url: String,
    val title: String,
    val createdAt: Long,
    /**
     * For a web app's shortcut (SPEC, "Web apps"): the addresses that are its own, at or under
     * this one. Null for a page's shortcut, which opens a Tab.
     */
    val scope: String? = null,
    /** A web app's name, and its bar's and background's opaque colors, or null for Okapi's. */
    val appName: String? = null,
    val themeColor: Int? = null,
    val backgroundColor: Int? = null,
    /** True for a web app that fills the screen (`display: fullscreen`). */
    @ColumnInfo(defaultValue = "0") val fullscreen: Boolean = false,
    /** A web app's `orientation` keyword, or null to follow the device. */
    val orientation: String? = null,
)

@Dao
abstract class ShortcutDao {
    @Query("SELECT * FROM shortcuts WHERE id = :id")
    abstract suspend fun get(id: String): ShortcutEntity?

    @Query("DELETE FROM shortcuts WHERE id = :id")
    abstract suspend fun delete(id: String)

    @Query("SELECT id FROM shortcuts WHERE profileId = :profileId")
    abstract suspend fun idsOf(profileId: Long): List<String>

    @Insert
    protected abstract suspend fun insertRow(row: ShortcutEntity)

    @Query("SELECT EXISTS(SELECT 1 FROM profiles WHERE id = :profileId AND pendingDeletion = 0)")
    protected abstract suspend fun profileIsLive(profileId: Long): Boolean

    /** Keeps [row]. False, with nothing kept, when the Profile is gone. */
    @Transaction
    open suspend fun add(row: ShortcutEntity): Boolean {
        if (!profileIsLive(row.profileId)) return false
        insertRow(row)
        return true
    }
}

@Database(
    entities = [
        ProfileEntity::class, TabEntity::class, HistoryEntity::class, BookmarkEntity::class, DownloadEntity::class,
        SiteRuleEntity::class, FolderEntity::class, SiteSettingEntity::class, ClosedTabEntity::class, ShortcutEntity::class,
        app.jrny.browser.library.ReadingEntity::class, LimitedExtensionEntity::class, ExtensionProfileEntity::class,
        PushSubscriptionEntity::class, app.jrny.browser.library.ReadingCopyEntity::class, TabPagesEntity::class,
        RemovedBookmarkEntity::class, HistoryPageEntity::class, RemovedFolderEntity::class,
    ],
    version = 32,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7),
        AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9),
        AutoMigration(from = 9, to = 10),
        AutoMigration(from = 10, to = 11),
        AutoMigration(from = 11, to = 12),
        AutoMigration(from = 12, to = 13),
        AutoMigration(from = 13, to = 14, spec = JrnyDatabase.ShownWhenUpdated::class),
        AutoMigration(from = 14, to = 15),
        AutoMigration(from = 15, to = 16),
        AutoMigration(from = 16, to = 17),
        AutoMigration(from = 17, to = 18),
        AutoMigration(from = 18, to = 19),
        AutoMigration(from = 19, to = 20),
        AutoMigration(from = 20, to = 21, spec = JrnyDatabase.SyncIds::class),
        AutoMigration(from = 21, to = 22, spec = JrnyDatabase.FoldHistory::class),
        AutoMigration(from = 22, to = 23),
        AutoMigration(from = 23, to = 24),
        AutoMigration(from = 24, to = 25),
        AutoMigration(from = 25, to = 26),
        AutoMigration(from = 26, to = 27),
        AutoMigration(from = 27, to = 28),
        AutoMigration(from = 28, to = 29, spec = HistoryPages.Fill::class),
        AutoMigration(from = 29, to = 30),
        AutoMigration(from = 30, to = 31),
        AutoMigration(from = 31, to = 32),
    ],
)
abstract class JrnyDatabase : RoomDatabase() {
    /** The Tabs from before version 14 count as shown when the app updated, so none is inactive at once. */
    class ShownWhenUpdated : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("UPDATE tabs SET shownAt = CAST(strftime('%s', 'now') AS INTEGER) * 1000")
        }
    }

    /** Version 21 gives every Profile its stable id for sync (ADR 0014). */
    class SyncIds : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("UPDATE profiles SET syncId = lower(hex(randomblob(16))) WHERE syncId = ''")
        }
    }

    /** Version 22 keeps each visit's address and title folded for search ([SearchText]). */
    class FoldHistory : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            val visits = db.query("SELECT id, url, title FROM history").use { rows ->
                buildList { while (rows.moveToNext()) add(Triple(rows.getLong(0), rows.getString(1), rows.getString(2))) }
            }
            db.compileStatement("UPDATE history SET search = ? WHERE id = ?").use { update ->
                visits.forEach { (id, url, title) ->
                    update.bindString(1, SearchText.ofVisit(url, title))
                    update.bindLong(2, id)
                    update.executeUpdateDelete()
                }
            }
        }
    }

    abstract fun profiles(): ProfileDao
    abstract fun tabs(): TabDao
    abstract fun history(): HistoryDao
    abstract fun bookmarks(): BookmarkDao
    abstract fun downloads(): DownloadDao
    abstract fun siteRules(): SiteRuleDao
    abstract fun siteSettings(): SiteSettingDao
    abstract fun closedTabs(): ClosedTabDao
    abstract fun shortcuts(): ShortcutDao
    abstract fun readingList(): app.jrny.browser.library.ReadingDao
    abstract fun extensionLimits(): ExtensionLimitDao
    abstract fun pushSubscriptions(): PushSubscriptionDao
    abstract fun backup(): BackupDao
    abstract fun sync(): SyncDao
    abstract fun tabPages(): TabPagesDao

    companion object {
        fun open(context: Context): JrnyDatabase =
            Room.databaseBuilder(context, JrnyDatabase::class.java, "jrny.db").addCallback(HistoryPages).build()

        /** A throwaway database for tests. */
        fun inMemory(context: Context): JrnyDatabase =
            Room.inMemoryDatabaseBuilder(context, JrnyDatabase::class.java).addCallback(HistoryPages).build()
    }
}
