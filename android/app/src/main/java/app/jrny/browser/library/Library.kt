package app.jrny.browser.library

import android.database.sqlite.SQLiteConstraintException
import app.jrny.browser.address.WebAddress
import app.jrny.browser.data.BookmarkDao
import app.jrny.browser.data.BookmarkEntity
import app.jrny.browser.data.HistoryBound
import app.jrny.browser.data.HistoryDao
import app.jrny.browser.data.HistoryEntity
import app.jrny.browser.data.ImportedBookmarks
import app.jrny.browser.data.Placed
import app.jrny.browser.data.RecordedVisit
import app.jrny.browser.data.RemovedBookmark
import app.jrny.browser.data.RemovedFolder
import app.jrny.browser.data.VisitKey
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.rules.SitePattern
import app.jrny.browser.tab.TabId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A page visit in a Profile's history. */
data class Visit(val id: Long, val url: String, val title: String, val visitedAt: Long)

/** A bookmarked address in a Profile, at the top level or in the Folder [folderId]. [createdAt] is when it was bookmarked. */
data class Bookmark(val id: Long, val url: String, val title: String, val folderId: Long? = null, val createdAt: Long = 0)

/**
 * A named group of a Profile's bookmarks and other Folders, in one order (ADR 0021). The Sidebar
 * hides what it holds while it is [collapsed].
 */
data class Folder(
    val id: Long,
    val name: String,
    val collapsed: Boolean = false,
    /** What it holds, in its order: bookmarks, and Folders with what they hold. */
    val items: List<PinnedItem> = emptyList(),
    /** The color its rows and cards are marked with, one of the Profile colors, or null. */
    val color: ProfileColor? = null,
    /** When it was made. */
    val createdAt: Long = 0,
    /** The Folder it is in, or null at the top level. */
    val parentId: Long? = null,
) {
    /** Its own bookmarks, not those of the Folders in it. */
    val bookmarks: List<Bookmark> get() = items.mapNotNull { (it as? PinnedItem.Page)?.bookmark }

    /** Every bookmark in it and in the Folders in it. */
    val allBookmarks: List<Bookmark> get() = items.allBookmarks()
}

/** An entry of a Profile's top level of bookmarks, or of a Folder: a bookmark, or a Folder with what it holds. */
sealed interface PinnedItem {
    data class Page(val bookmark: Bookmark) : PinnedItem
    data class Group(val folder: Folder) : PinnedItem
}

/** Every bookmark in these entries and in their Folders, in the order a list shows them. */
fun List<PinnedItem>.allBookmarks(): List<Bookmark> = flatMap {
    when (it) {
        is PinnedItem.Page -> listOf(it.bookmark)
        is PinnedItem.Group -> it.folder.allBookmarks
    }
}

/** Every Folder in these entries and in their Folders, each before those it holds. */
fun List<PinnedItem>.allFolders(): List<Folder> = flatMap {
    if (it is PinnedItem.Group) listOf(it.folder) + it.folder.items.allFolders() else emptyList()
}

/** Each Folder's parent, for the rules of the tree ([FolderTree]). */
fun List<PinnedItem>.parents(): Map<Long, Long?> = allFolders().associate { it.id to it.parentId }

/** The Folder [id] wherever it is in these entries, or null. */
fun List<PinnedItem>.folderOf(id: Long?): Folder? = id?.let { wanted -> allFolders().firstOrNull { it.id == wanted } }

/** These entries with Folder [id]'s own entries replaced by [items]. */
fun List<PinnedItem>.withItemsOf(id: Long, items: List<PinnedItem>): List<PinnedItem> = map {
    if (it !is PinnedItem.Group) {
        it
    } else if (it.folder.id == id) {
        PinnedItem.Group(it.folder.copy(items = items))
    } else {
        PinnedItem.Group(it.folder.copy(items = it.folder.items.withItemsOf(id, items)))
    }
}

/**
 * [profile]'s top level of bookmarks and its history, newest first, read together, so what
 * shows them never puts one Profile's pages under another's name.
 */
data class ProfilePages(val profile: ProfileId, val pinned: List<PinnedItem>, val visits: List<Visit>)

/** Rules for a Folder's name. */
object FolderName {
    const val MAX_LENGTH = 40

    /**
     * The name to store, trimmed, or null when [input] can't be a name (blank, or too long). A
     * line break or another control character is a space, so no name looks like a path.
     */
    fun clean(input: String): String? =
        input.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim().takeIf { it.isNotEmpty() && it.length <= MAX_LENGTH }
}

/**
 * Each Profile's history (SPEC, "Browsing features"). Only web pages are kept: every visit of
 * the last [KEEP_DAYS], at least the latest [MIN_VISITS] and at most [MAX_VISITS] per Profile, the
 * oldest going first. [now] gives the time of a visit.
 */
class HistoryRepository(private val dao: HistoryDao, private val now: () -> Long = System::currentTimeMillis) {

    /** [profile]'s latest [SHOWN_VISITS] visits, newest first, for the Start Page's recent pages. */
    fun visits(profile: ProfileId): Flow<List<Visit>> =
        dao.observe(profile.toLong(), SHOWN_VISITS).map { rows -> rows.map(::toVisit) }

    /**
     * [profile]'s visits whose address or title contains each word of [query], in any order and
     * ignoring case, newest first, at most [limit]. An empty [query] matches every visit (SPEC,
     * "Browsing features").
     */
    fun search(profile: ProfileId, query: String, limit: Int): Flow<List<Visit>> {
        return dao.search(profile.toLong(), SearchText.words(query), limit).map { rows -> rows.map(::toVisit) }
    }

    /**
     * What the history panel shows: [profile]'s visits that match [query], newest first, at
     * least as many as [wanted] asks for while there are. The newest [PAGE] and the visits since
     * are read again on each write to the history. The older pages are read [PAGE] at a time
     * from where the last ended, and only once: when a visit among them comes or goes, only
     * their ids are read to drop what went, and they are read again only for one that came, as
     * a sync brings. So scrolling to the 50,000th visit reads each visit once, and a visit made
     * meanwhile reads a few hundred. A title that changes in an older page shows from the next
     * search.
     */
    fun browse(profile: ProfileId, query: String, wanted: Flow<Int>): Flow<List<Visit>> = channelFlow {
        val id = profile.toLong()
        val folded = SearchText.words(query)
        val first = dao.searchBefore(id, folded, Long.MAX_VALUE, Long.MAX_VALUE, PAGE)
        // Where the newest page ends. With less than a page, every match is in it.
        val end = first.takeIf { it.size == PAGE }?.last()
        if (end == null) {
            dao.searchFrom(id, folded, Long.MIN_VALUE, Long.MIN_VALUE).collect { send(it) }
            return@channelFlow
        }
        val older = MutableStateFlow(emptyList<Visit>())
        val lock = Mutex()
        var allRead = false
        launch {
            wanted.collect { count ->
                lock.withLock {
                    while (!allRead && PAGE + older.value.size < count) {
                        val from = older.value.lastOrNull() ?: end
                        val next = dao.searchBefore(id, folded, from.visitedAt, from.id, PAGE)
                        allRead = next.size < PAGE
                        older.value += next
                    }
                }
            }
        }
        launch {
            older.map { it.lastOrNull()?.visitedAt }.distinctUntilChanged().collectLatest { bottom ->
                bottom ?: return@collectLatest
                // Each sum, the first too: a visit may have gone while the last visit read changed.
                dao.changesBetween(id, bottom, end.visitedAt).distinctUntilChanged().collect {
                    lock.withLock {
                        val rows = older.value
                        val last = rows.lastOrNull() ?: return@withLock
                        // Down to the last visit read now: a page read since this sum came may already be in.
                        val keys = if (folded.isEmpty()) dao.keysBetween(id, last.visitedAt, end.visitedAt) else dao.keysMatchingBetween(id, folded, last.visitedAt, end.visitedAt)
                        val known = rows.mapTo(HashSet()) { it.id }
                        // Within the older pages: after the newest page's end, down to the last visit read.
                        fun inOlder(key: VisitKey) = key.newerThan(last.visitedAt, last.id - 1) && !key.newerThan(end.visitedAt, end.id - 1)
                        val there = keys.filter(::inOlder)
                        val came = there.count { it.id !in known }
                        val ids = there.mapTo(HashSet()) { it.id }
                        older.value = if (came == 0) rows.filter { it.id in ids } else dao.searchBefore(id, folded, end.visitedAt, end.id, rows.size + came)
                    }
                }
            }
        }
        dao.searchFrom(id, folded, end.visitedAt, end.id).combine(older) { newest, rest -> newest + rest }.collect { send(it) }
    }

    /** Every visit of [profile]'s latest [pages] distinct pages, newest first, for the Start Page's "Recent". */
    fun recentPages(profile: ProfileId, pages: Int): Flow<List<Visit>> =
        dao.recentPages(profile.toLong(), pages).map { rows -> rows.map(::toVisit) }

    private fun toVisit(row: HistoryEntity) = Visit(row.id, row.url, row.title, row.visitedAt)

    /**
     * Records that [profile] visited [url]. Addresses that aren't web pages are left out, and a
     * repeat of the Profile's latest visit only moves its time. Returns what was written, for
     * [takeBack], or null when nothing was.
     */
    suspend fun record(profile: ProfileId, url: String): RecordedVisit? {
        if (!WebAddress.isWebAddress(url)) return null
        val time = now()
        return dao.record(HistoryEntity(profileId = profile.toLong(), url = url, visitedAt = time), bound(time))
    }

    /**
     * Undoes [recorded], for a visit that turned out to be only a redirect's stop on the way to
     * the real page: a new row goes, and a repeat gets its earlier time back.
     */
    suspend fun takeBack(recorded: RecordedVisit) {
        val earlier = recorded.previousVisitedAt
        if (earlier == null) dao.delete(listOf(recorded.id)) else dao.setVisitedAt(recorded.id, earlier)
    }

    /** Sets the title of [profile]'s latest visit of [url], once the page has one. */
    suspend fun setTitle(profile: ProfileId, url: String, title: String) {
        if (title.isNotBlank()) dao.setTitle(profile.toLong(), url, title)
    }

    /**
     * The pages of [profile]'s whole history that hold each word of [query] in their address or
     * title, at most [MAX_MATCHES], for [PageRanking] to order. The sites that start with it come first, so
     * a rarely visited one isn't left out among the often visited pages that only contain it, and
     * then the pages where it starts a word of the title or a part of the site's name.
     */
    suspend fun matching(profile: ProfileId, query: String): List<PageCandidate> {
        val words = SearchText.words(query)
        if (words.isEmpty()) return emptyList()
        return dao.matching(profile.toLong(), words, now(), MAX_MATCHES)
            .map { PageCandidate(it.url, it.title, it.visits, it.lastVisited, bookmarked = false) }
    }

    /** Whether [profile] has visited a page of [host], such as `wiki.acme`, over https or http. */
    suspend fun visitedHost(profile: ProfileId, host: String): Boolean =
        listOf("https://", "http://").any { dao.visited(profile.toLong(), it + host.lowercase()) }

    /** Which of [urls] [profile] has in its history, for the color of visited links. */
    suspend fun visitedOf(profile: ProfileId, urls: List<String>): Set<String> =
        urls.distinct().chunked(500).flatMapTo(HashSet()) { dao.visitedOf(profile.toLong(), it) }

    /** Each address [profile] has in its history, once. */
    suspend fun pageAddresses(profile: ProfileId): List<String> = dao.pageAddresses(profile.toLong())

    /** Deletes [visits], in one transaction. */
    suspend fun delete(visits: List<Visit>) = dao.delete(visits.map { it.id })

    /** Every visit to the page at [url], under any fragment, goes. */
    suspend fun deletePage(profile: ProfileId, url: String) = dao.deletePage(profile.toLong(), url.substringBefore('#'))

    /**
     * Every visit [profile] made to [site], a site's name such as `example.com`, and to its
     * subdomains goes, in one transaction, as a Site Rule for it would cover them (SPEC, "History").
     */
    suspend fun deleteSite(profile: ProfileId, site: String) {
        val pattern = SitePattern.forSiteOf("https://$site/") ?: return
        dao.delete(dao.addresses(profile.toLong()).filter { pattern.matches(it.url) }.map { it.id })
    }

    /** Deletes [profile]'s visits since [since], or all of them. */
    suspend fun clear(profile: ProfileId, since: Long = Long.MIN_VALUE) = dao.clear(profile.toLong(), since)

    companion object {
        /**
         * The most visits a Profile keeps, a bound on the space history takes, about 45 MB. Only
         * someone who opens over 550 pages a day every day meets it within [KEEP_DAYS].
         */
        const val MAX_VISITS = 50_000

        /** How many visits [browse] reads at a time. */
        const val PAGE = 200

        /** How many of its latest visits a Profile keeps whatever their age. */
        const val MIN_VISITS = 5_000

        /** How long a visit is kept at least, as Chrome keeps its history: 90 days. */
        const val KEEP_DAYS = 90

        /** What a Profile keeps at [now] (SPEC, "Browsing features"). */
        fun bound(now: Long) = HistoryBound(most = MAX_VISITS, least = MIN_VISITS, since = now - KEEP_DAYS * DAY_MS)

        private const val DAY_MS = 24L * 60 * 60 * 1000

        /** How many pages [matching] gives at most. */
        const val MAX_MATCHES = 50

        /** How many of the latest visits [visits] gives, for the Start Page's recent pages. */
        const val SHOWN_VISITS = 500
    }
}

/**
 * Each Profile's bookmarks and the Folders they are in. Only web pages can be bookmarked. The
 * Sidebar lists them as the Profile's Pinned Tabs (SPEC, "Pinned Tabs").
 */
class BookmarkRepository(private val dao: BookmarkDao, private val now: () -> Long = System::currentTimeMillis) {

    /** All of [profile]'s bookmarks, in their order. */
    fun bookmarks(profile: ProfileId): Flow<List<Bookmark>> =
        dao.observe(profile.toLong()).map { rows -> rows.map(::toBookmark) }

    /**
     * [profile]'s top level, in its order: bookmarks and Folders, each Folder with what it holds,
     * in its order. A bookmark whose Folder is gone counts as top level.
     */
    fun pinned(profile: ProfileId): Flow<List<PinnedItem>> =
        combine(dao.observe(profile.toLong()), dao.observeFolders(profile.toLong())) { bookmarks, folders ->
            val known = folders.map { it.id }.toSet()
            val pagesIn = bookmarks.groupBy { it.folderId?.takeIf(known::contains) }
            val foldersIn = folders.groupBy { it.parentId?.takeIf(known::contains) }
            // Each Folder once: the database keeps the tree free of cycles, and this keeps a list finite all the same.
            val placed = HashSet<Long>()
            fun level(parent: Long?): List<PinnedItem> {
                val pages = pagesIn[parent].orEmpty().map { it.position to PinnedItem.Page(toBookmark(it).copy(folderId = parent)) }
                val groups = foldersIn[parent].orEmpty().filter { placed.add(it.id) }.map { folder ->
                    folder.position to PinnedItem.Group(
                        Folder(folder.id, folder.name, folder.collapsed, level(folder.id), ProfileColor.named(folder.color), folder.createdAt, parent),
                    )
                }
                // Both lists are in order already, and a stable sort keeps that among equal places.
                return (pages + groups).sortedBy { it.first }.map { it.second }
            }
            level(null)
        }

    /** Bookmarks [url] in [profile]. Nothing changes if it's already bookmarked there. */
    suspend fun add(profile: ProfileId, url: String, title: String) {
        if (!WebAddress.isWebAddress(url)) return
        dao.add(BookmarkEntity(profileId = profile.toLong(), url = url, title = title, createdAt = now()))
    }

    suspend fun remove(profile: ProfileId, url: String) = dao.remove(profile.toLong(), url)

    /**
     * Bookmarks [url] in [profile], or removes the bookmark if that Profile has one. A newly
     * added bookmark takes [pinTab], a Tab of that Profile, as its Pinned Tab. A removed one is
     * handed to [onRemoved], once its removal is done, for [restore]. Returns whether the address
     * is bookmarked afterwards. An address that isn't a web page never is.
     */
    suspend fun toggle(profile: ProfileId, url: String, title: String, pinTab: TabId? = null, onRemoved: (RemovedBookmark) -> Unit = {}): Boolean {
        if (!WebAddress.isWebAddress(url)) return false
        var removed: RemovedBookmark? = null
        val bookmarked = dao.toggle(BookmarkEntity(profileId = profile.toLong(), url = url, title = title, createdAt = now()), pinTab?.value) { removed = it }
        removed?.let(onRemoved)
        return bookmarked
    }

    /**
     * Pins the Tab [tab], which shows [url]: bookmarks the address in the Tab's Profile, unless it
     * is bookmarked already, and makes the Tab that bookmark's Pinned Tab. False, with nothing
     * changed, when the address isn't a web page or the Tab is gone.
     */
    suspend fun pin(tab: TabId, url: String, title: String): Boolean {
        if (!WebAddress.isWebAddress(url)) return false
        // The Tab's own Profile is filled in from its row.
        return dao.pin(tab.value, BookmarkEntity(profileId = 0, url = url, title = title, createdAt = now())) != null
    }

    /**
     * Removes [bookmark]. A Tab that showed it as a Pinned Tab stays open as an ordinary Tab.
     * Returns what [restore] needs to put it back, or null when it was gone already.
     */
    suspend fun delete(bookmark: Bookmark): RemovedBookmark? = dao.delete(bookmark.id)

    /** Removes [bookmarks] in one step, as picked together in the Bookmarks panel. Returns what [restoreAll] needs. */
    suspend fun deleteAll(bookmarks: List<Bookmark>): List<RemovedBookmark> = dao.deleteAll(bookmarks.map { it.id })

    /** Puts back bookmarks [deleteAll] removed, each in its place, in one step. */
    suspend fun restoreAll(removed: List<RemovedBookmark>): Int = dao.restoreAll(removed)

    /** Puts back a bookmark [delete] removed, in its place, with its Pinned Tab (SPEC, "Pinned Tabs"). */
    suspend fun restore(removed: RemovedBookmark): Boolean = dao.restore(removed)

    /** Keeps [removed] on disk while its "Undo" is on offer, so the offer outlives a rebuilt window. Returns its row's id. */
    suspend fun keepRemoved(removed: RemovedBookmark): Long = dao.keepRemoved(removed)

    /** The bookmark kept as [id] by [keepRemoved], or null once forgotten. */
    suspend fun removed(id: Long): RemovedBookmark? = dao.removed(id)

    /** Forgets the bookmark kept as [id]: its "Undo" ended. */
    suspend fun forgetRemoved(id: Long) = dao.forgetRemoved(id)

    /** Forgets every removed bookmark, at Okapi's start: no "Undo" outlives the app. */
    suspend fun forgetAllRemoved() {
        dao.forgetAllRemoved()
        dao.forgetAllRemovedFolders()
    }

    /**
     * Gives [bookmark] the address [typed], as the address field would read it: `example.com/new`
     * is `http://example.com/new`. Its name, place and Pinned Tab stay.
     */
    suspend fun setAddress(bookmark: Bookmark, typed: String): AddressChange {
        val url = BookmarkAddress.parse(typed) ?: return AddressChange.NotAnAddress
        if (url == bookmark.url) return AddressChange.Done
        return try {
            dao.setUrl(bookmark.id, url)
            AddressChange.Done
        } catch (_: SQLiteConstraintException) {
            AddressChange.AlreadyBookmarked
        }
    }

    /** Gives [bookmark] another name. A blank one is refused. */
    suspend fun rename(bookmark: Bookmark, title: String) {
        if (title.isNotBlank()) dao.rename(bookmark.id, title.trim())
    }

    /** Moves [bookmark] to the end of [folder], or of the top level with null. */
    suspend fun move(bookmark: Bookmark, folder: Folder?) = dao.move(bookmark.id, folder?.id)

    /**
     * Adds an empty Folder to [profile], at the end of [parent] or of the top level. Returns its id,
     * or null when the name can't be one, the Profile is gone or [parent] is as deep as a Folder goes.
     */
    suspend fun addFolder(profile: ProfileId, name: String, parent: Folder? = null): Long? =
        FolderName.clean(name)?.let { dao.addFolder(profile.toLong(), it, now(), parent?.id) }

    /** Moves [folder], with what it holds, to the end of [into] or of the top level. Nothing changes for a move into itself. */
    suspend fun moveFolder(folder: Folder, into: Folder?): Boolean = dao.moveFolder(folder.id, into?.id)

    suspend fun renameFolder(folder: Folder, name: String) {
        FolderName.clean(name)?.let { dao.renameFolder(folder.id, it) }
    }

    suspend fun setCollapsed(folder: Folder, collapsed: Boolean) = dao.setCollapsed(folder.id, collapsed)

    /** Marks [folder]'s rows and cards with [color], or with none. */
    suspend fun setFolderColor(folder: Folder, color: ProfileColor?) = dao.setFolderColor(folder.id, color?.name)

    /** Deletes [folder]. What it holds goes to its parent, or to the top level. */
    suspend fun deleteFolder(folder: Folder): RemovedFolder? = dao.deleteFolder(folder.id)

    /** Puts back a Folder [deleteFolder] deleted, with what it held. Returns whether it came back. */
    suspend fun restoreFolder(removed: RemovedFolder): Boolean = dao.restoreFolder(removed)

    /** Keeps [removed] on disk while its "Undo" is on offer, so a rebuilt window offers it again. */
    suspend fun keepRemovedFolder(removed: RemovedFolder): Long = dao.keepRemovedFolder(removed)

    /** The Folder [keepRemovedFolder] kept as [id], or null once it is forgotten. */
    suspend fun removedFolder(id: Long): RemovedFolder? = dao.removedFolder(id)

    suspend fun forgetRemovedFolder(id: Long) = dao.forgetRemovedFolder(id)

    /** Puts one of [profile]'s lists, its top level or what one Folder holds, in the order of [items]. */
    suspend fun reorder(profile: ProfileId, items: List<PinnedItem>) = dao.reorder(
        profile.toLong(),
        items.map {
            when (it) {
                is PinnedItem.Page -> Placed(it.bookmark.id, folder = false)
                is PinnedItem.Group -> Placed(it.folder.id, folder = true)
            }
        },
    )

    /** What [file] would add to [profile] now, or null for a Profile that is gone (SPEC, "Bookmark files"). */
    suspend fun planImport(profile: ProfileId, file: BookmarkFile, into: String? = null): BookmarkImport? = dao.planImport(profile.toLong(), file, into)

    /** Adds what [file] holds and [profile] doesn't, in one step, in a new Folder named after [into] if given. Null for a Profile that is gone. */
    suspend fun importFile(profile: ProfileId, file: BookmarkFile, into: String? = null): ImportedBookmarks? = dao.importFile(profile.toLong(), file, now(), into)

    /** Takes out again what [importFile] added. */
    suspend fun undoImport(imported: ImportedBookmarks) = dao.undoImport(imported)

    private fun toBookmark(row: BookmarkEntity) = Bookmark(row.id, row.url, row.title, row.folderId, row.createdAt)
}

private fun ProfileId.toLong(): Long = value.toLong()
