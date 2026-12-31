package app.jrny.browser

import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import app.jrny.browser.backup.Backup
import app.jrny.browser.backup.BackupException
import app.jrny.browser.backup.BackupFailure
import app.jrny.browser.backup.BookmarkFileTooLarge
import app.jrny.browser.backup.BookmarkSummary
import app.jrny.browser.backup.BookmarksHtml
import app.jrny.browser.backup.BookmarksHtmlReader
import app.jrny.browser.backup.BackupFile
import app.jrny.browser.backup.BackupProblem
import app.jrny.browser.backup.BackupStep
import app.jrny.browser.backup.ExtensionAfterReplace
import app.jrny.browser.backup.ImportMode
import app.jrny.browser.backup.OpenedBackup
import app.jrny.browser.backup.summary
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.jrny.browser.data.RemovedBookmark
import app.jrny.browser.data.RemovedFolder
import app.jrny.browser.data.UndoHolds
import app.jrny.browser.data.ImportedBookmarks
import app.jrny.browser.download.Download
import app.jrny.browser.download.DownloadRequest
import app.jrny.browser.download.DownloadWaits
import app.jrny.browser.download.Failure
import app.jrny.browser.download.failure
import app.jrny.browser.download.FileNotice
import app.jrny.browser.download.DownloadStatus
import app.jrny.browser.download.unlistDownloads
import app.jrny.browser.download.Refetch
import app.jrny.browser.download.goOn
import app.jrny.browser.download.DownloadSource
import app.jrny.browser.download.saveFromPage
import app.jrny.browser.download.FetchedImage
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.EngineAge
import app.jrny.browser.engine.InsecureSites
import app.jrny.browser.engine.UpdateNotice
import app.jrny.browser.engine.ExtensionGate
import app.jrny.browser.engine.GatedPages
import app.jrny.browser.engine.ExtensionLimits
import app.jrny.browser.engine.Extensions
import app.jrny.browser.engine.pageSettings
import app.jrny.browser.engine.darkness
import app.jrny.browser.handoff.AppLink
import app.jrny.browser.handoff.HandoffRules
import app.jrny.browser.library.AddressChange
import app.jrny.browser.library.Bookmark
import app.jrny.browser.library.BookmarkFile
import app.jrny.browser.library.BookmarkImport
import app.jrny.browser.library.FileEntry
import app.jrny.browser.library.Folder
import app.jrny.browser.library.HistoryRange
import app.jrny.browser.library.PageRanking
import app.jrny.browser.library.PinnedItem
import app.jrny.browser.library.ProfilePages
import app.jrny.browser.library.Visit
import app.jrny.browser.library.VisitRecorder
import app.jrny.browser.address.AddressInput
import app.jrny.browser.address.TrackingParameters
import app.jrny.browser.address.WebAddress
import app.jrny.browser.media.MediaPlayback
import app.jrny.browser.media.Recording
import app.jrny.browser.media.RecordingDevice
import app.jrny.browser.notify.NotificationPermissions
import app.jrny.browser.notify.SiteNotifications
import app.jrny.browser.profile.PageHold
import app.jrny.browser.profile.Profile
import app.jrny.browser.settings.Settings
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.settings.Suggestion
import app.jrny.browser.settings.searches
import app.jrny.browser.profile.ProfileLook
import app.jrny.browser.profile.Lock
import app.jrny.browser.profile.Unlocked
import app.jrny.browser.tab.TabPreviews
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.rules.SitePattern
import app.jrny.browser.rules.LinkWrapper
import app.jrny.browser.rules.LinkWrapperList
import app.jrny.browser.rules.SiteRule
import app.jrny.browser.site.Autoplay
import app.jrny.browser.library.SavedPages
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.site.SiteSetting
import app.jrny.browser.site.AskAnswer
import app.jrny.browser.site.answerOf
import app.jrny.browser.site.SiteSettingsEntry
import app.jrny.browser.tab.PermissionAsk
import app.jrny.browser.tab.ClosedTab
import app.jrny.browser.tab.ErrorPages
import app.jrny.browser.tab.Moving
import app.jrny.browser.tab.Moved
import app.jrny.browser.tab.MovedTabs
import app.jrny.browser.shortcut.HomeShortcuts
import androidx.compose.ui.graphics.toArgb
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.PrivateSession
import app.jrny.browser.tab.ShownPageOnly
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabId
import app.jrny.browser.tab.TabSearch
import app.jrny.browser.tab.TabList
import app.jrny.browser.tab.WindowSlot
import app.jrny.browser.tab.WindowChange
import app.jrny.browser.tab.UploadFiles
import app.jrny.browser.tab.Zoom
import app.jrny.browser.library.ReadingItem
import app.jrny.browser.tab.Article
import app.jrny.browser.window.NoSecondWindow
import app.jrny.browser.window.ProfileWindow
import app.jrny.browser.window.OpenWindows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings

/** What Clear browsing data can clear from a Profile (SPEC, "Clear browsing data"). */
enum class BrowsingData { History, Cookies, Cache, SiteSettings, ClosedTabs, SiteIcons, Downloads, SavedPages }

/** The Active Profile with its Tabs, read together so they always belong to each other. */
data class ActiveProfileTabs(val profile: Profile, val tabs: List<SavedTab>) {
    /** The Tab the window shows. */
    val selected: SavedTab get() = tabs.first { it.selected }
}

/** What the window offers for a Tab that an Incoming Link opened (SPEC, "Incoming Links"). */
sealed interface LinkOffer {
    val tab: TabId

    /**
     * The link opened in this Tab: in the Profile [rule] names, or without one in the Active
     * Profile. The window says so and offers "Move to Profile…".
     */
    data class Opened(override val tab: TabId, val rule: SiteRule? = null) : LinkOffer

    /**
     * The person just moved the link to [profile]. The window offers a Site Rule, so links that
     * [pattern] covers open there from now on. When a rule sent this link elsewhere, that is
     * [rule], and the offer is to change it: [pattern] is its own. Without one, [pattern] is the
     * link's site, for a new rule.
     */
    data class Always(override val tab: TabId, val pattern: SitePattern, val profile: Profile, val rule: SiteRule? = null) : LinkOffer

    /** That rule was just made. The window says so, with a way to the Site Rules. */
    data class RuleSaved(override val tab: TabId, val pattern: SitePattern, val profile: Profile) : LinkOffer

    /**
     * The person loaded an address in this Tab that a Site Rule sends to another [profile]. The
     * window says so and offers "Move to Profile…", but nothing moves by itself (SPEC, "Site Rules").
     */
    data class Covered(override val tab: TabId, val profile: Profile) : LinkOffer
}

/**
 * What the browser window shows: the Profiles, the Active Profile and its Tabs.
 *
 * Every Tab is saved in the database, so Tabs come back after Android kills the app. Only a few
 * are live, with a GeckoSession: the shown Tab and the [liveTabLimit] - 1 most recently shown, across
 * all Profiles (SPEC, "Tabs"). The others are unloaded and load again when shown.
 *
 * Create and use it on the main thread.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowserState(
    private val context: Context,
    services: BrowserServices,
    private val scope: CoroutineScope,
    /** The Profile this window showed before Android rebuilt it, from its saved state, or the one it was opened for. */
    private val restoredProfile: ProfileId? = null,
    /** Which browser window this is: its activity's (ADR 0018). */
    override val slot: WindowSlot = WindowSlot.First,
    /**
     * True for a window just opened for [restoredProfile]: should the other window show it, every
     * Tab stays there and this one starts with an empty Tab. False for a rebuilt one, which keeps
     * its own Tabs.
     */
    private val opensNew: Boolean = false,
) : ProfileWindow {
    private val repositories = services.repositories
    private val downloader = services.downloader
    private val clearOnClose = services.clearOnClose
    private val privateTabs = services.privateTabs
    private val settingsRepository = services.settings
    private val searchSuggestions = services.searchSuggestions
    private val profileRepository = repositories.profiles
    private val tabRepository = repositories.tabs
    private val history = repositories.history
    private val bookmarkRepository = repositories.bookmarks
    private val readingListRepository = repositories.readingList
    private val savedPages = services.savedPages
    private val downloadRepository = repositories.downloads
    private val siteRuleRepository = repositories.siteRules
    private val linkWrapperRepository = services.linkWrappers
    private val siteSettingsRepository = repositories.siteSettings
    private val closedTabRepository = repositories.closedTabs
    private val backForward = app.jrny.browser.tab.BackForwardPages(repositories.tabPages, scope)
    private val shortcutRepository = repositories.shortcuts
    private val backups = services.backups

    /** The icons of the sites each Profile has shown, for the Tab list. */
    val siteIcons = services.siteIcons

    val profiles: StateFlow<List<Profile>> = profileRepository.profiles.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** The browser windows, which share the locks, the live-Tab limit and the Profiles between them. */
    private val windows = services.windows

    /** The Profile this window shows, which no other window shows (SPEC, "Two browser windows"). */
    private val windowProfile = MutableStateFlow<ProfileId?>(null)
    override val profile: ProfileId? get() = windowProfile.value

    /** The Active Profile of this window: the one it shows. */
    val activeProfile: StateFlow<Profile?> = combine(profiles, windowProfile) { all, id -> all.firstOrNull { it.id == id } }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** This window's Tab list of the Profile it shows: its own Tabs only, while the other window shows it too (ADR 0018). */
    private val tabList: StateFlow<TabList?> = combine(windowProfile, windows.layout) { id, _ -> id?.let(::listFor) }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** What this window's last [WindowChange] writes, until it is written: both windows' Tab lists wait for it. */
    var joining: Job? = null
        private set

    /**
     * This window's Tab list of [profile] while it shows it, else the list where a Tab of
     * [profile] goes ([BrowserWindows.listFor]).
     */
    private fun listFor(profile: ProfileId): TabList = windows.listFor(profile, this)
    val pendingDeletionCount: StateFlow<Int> = profileRepository.pendingDeletionCount.stateIn(scope, SharingStarted.Eagerly, 0)

    /**
     * The Active Profile and its Tabs: its saved Tabs, then its Private Tabs. A Profile without
     * Tabs gets an empty one first. While one of its Private Tabs is selected, that is the Tab
     * the Profile shows, and none of the saved ones is.
     */
    val active: StateFlow<ActiveProfileTabs?> = combine(activeProfile.filterNotNull(), tabList.filterNotNull(), windows.deleted, ::Triple)
        .filter { (profile, list) -> profile.id == list.profile }
        .flatMapLatest { (profile, list, deleted) ->
            // A deleted Profile shows nothing until the window shows another, so no page of it loads again.
            if (profile.id in deleted) return@flatMapLatest flowOf(null)
            val saved = flow {
                windows.all.forEach { it.joining?.join() }
                emitAll(tabRepository.tabs(list))
            }
                .onEach { if (it.isEmpty()) tabRepository.ensureOne(list) }
                .filter { it.isNotEmpty() }
            combine(saved, privateTabs.session(profile.id)) { normal, session ->
                val listed = session?.tabs.orEmpty().filter(list::has)
                // One shown at most: this window's own, after the other window let go of the Profile.
                val chosen = listed.filter { it.selected }.let { shown -> shown.firstOrNull { it.slot == slot } ?: shown.firstOrNull() }
                val private = listed.map { it.copy(selected = it === chosen) }
                ActiveProfileTabs(profile, normal.map { if (chosen != null) it.copy(selected = false) else it } + private)
            }.onEach { if (list.shared) unloadUnlisted(it) }
        }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** The Active Profile's latest visits, newest first, for the Start Page's recent pages. */
    val visits: StateFlow<List<Visit>> = activeProfile
        .filterNotNull()
        .flatMapLatest { history.visits(it.id) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * The Active Profile's visits whose address or title contains [query], newest first, as many
     * as [wanted] asks for ([HistoryRepository.browse]). It reads the database only while the
     * history panel collects it.
     */
    fun history(query: String, wanted: Flow<Int>): Flow<List<Visit>> = activeProfile
        .filterNotNull()
        .flatMapLatest { history.browse(it.id, query, wanted) }

    /** All of the Active Profile's bookmarks, in their order. */
    val bookmarks: StateFlow<List<Bookmark>> = activeProfile
        .filterNotNull()
        .flatMapLatest { bookmarkRepository.bookmarks(it.id) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * The Active Profile's bookmarks and Folders as the Sidebar lists them under "Pinned" (SPEC,
     * "Pinned Tabs"): its top level in order, each Folder with its bookmarks. Tagged with the
     * Profile, so the list never shows one Profile's bookmarks over another's Tabs in the frames
     * after a switch, before the new Profile's arrive. Null until the first is read.
     */
    val pinned: StateFlow<Pair<ProfileId, List<PinnedItem>>?> = activeProfile
        .filterNotNull()
        .flatMapLatest { profile -> bookmarkRepository.pinned(profile.id).map { profile.id to it } }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * The Active Profile's Pinned Tabs and history for the Start Page, tagged with the Profile
     * they belong to and loaded together. Null until the first Profile's have loaded; after a
     * switch it still holds the previous Profile's until the new ones arrive.
     */
    val startPagePages: StateFlow<ProfilePages?> = activeProfile
        .filterNotNull()
        .flatMapLatest { profile ->
            combine(bookmarkRepository.pinned(profile.id), history.recentPages(profile.id, app.jrny.browser.ui.StartPage.MAX_RECENT)) { pinned, visits ->
                ProfilePages(profile.id, pinned, visits)
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** The Active Profile's downloads, newest first. */
    val downloads: StateFlow<List<Download>> = activeProfile
        .filterNotNull()
        .flatMapLatest { downloadRepository.downloads(it.id) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** The Site Rules, oldest first. They belong to the app, not to one Profile. */
    val siteRules: StateFlow<List<SiteRule>> = siteRuleRepository.rules.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** The Link Wrappers that Site Rules see through: the default list, or the person's own. */
    val linkWrappers: StateFlow<LinkWrapperList> = linkWrapperRepository.list

    /**
     * The Active Profile's recently closed Tabs, newest first (SPEC, "Reopen closed Tab"), tagged
     * with that Profile: right after a switch the last list is still the previous Profile's.
     */
    val recentlyClosed: StateFlow<Pair<ProfileId, List<ClosedTab>>?> = activeProfile
        .filterNotNull()
        .flatMapLatest { profile -> closedTabRepository.closed(profile.id).map { profile.id to it } }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * The Tabs one action just closed, while the window offers "Undo" for them: one, or every Tab
     * a Folder's "Close its Tabs" or the Inactive Tabs' "Close all" closed. Empty when none.
     */
    var justClosed: List<ClosedTab>
        get() = justClosedState
        private set(value) {
            UndoHolds.replace(justClosedState.map { it.id }, value.map { it.id })
            justClosedState = value
        }
    private var justClosedState: List<ClosedTab> by mutableStateOf(emptyList())

    /** Of [justClosed], the Tab that was on screen, which "Undo" shows again. */
    private var justClosedShown: TabId? = null

    fun dismissJustClosed() {
        endJustClosed()
    }

    /**
     * Ends the "Undo" offer: the list of recently closed Tabs keeps its latest 10 again, unless
     * Tabs of the same Profile closing ([closingIn]) take the offer's place, which trimmed it.
     */
    private fun endJustClosed(closingIn: ProfileId? = null) {
        val ended = justClosed
        justClosed = emptyList()
        justClosedShown = null
        val profile = ended.firstOrNull()?.profileId ?: return
        if (ended.size > 1 && profile != closingIn) scope.launch { closedTabRepository.trim(profile) }
    }

    /**
     * Ends the "Undo" offer after a while, even while a panel hides it: longer when the person
     * asked Android for more time to act (Accessibility, "Time to take action").
     */
    private var undoExpiry: Job? = null

    /** The bookmark just unpinned, while the window offers "Undo" for it. One "Undo" shows at a time, the newest. */
    var justUnpinned: RemovedBookmark? by mutableStateOf(null)
        private set

    /** True when [justUnpinned] went by "Unpin", so its bar says "Unpinned", not "Removed bookmark". */
    var justUnpinnedAsPin by mutableStateOf(false)
        private set

    /** The row that keeps [justUnpinned] on disk while its "Undo" is on offer, so a rebuilt window offers it again. */
    private var justUnpinnedRow: Long? = null

    fun dismissJustUnpinned() = endJustUnpinned()

    /**
     * Ends the "Undo" offer for an unpin, and forgets the bookmark it would have put back. Ends a
     * deleted Folder's offer too, which shares its place in the window.
     */
    private fun endJustUnpinned() {
        val row = justUnpinnedRow
        justUnpinned = null
        justUnpinnedRow = null
        row?.let { scope.launch { bookmarkRepository.forgetRemoved(it) } }
        val folderRow = justDeletedFolderRow
        justDeletedFolder = null
        justDeletedFolderRow = null
        folderRow?.let { scope.launch { bookmarkRepository.forgetRemovedFolder(it) } }
        val severalRows = justDeletedBookmarkRows
        justDeletedBookmarks = emptyList()
        justDeletedBookmarkRows = emptyList()
        if (severalRows.isNotEmpty()) scope.launch { severalRows.forEach { bookmarkRepository.forgetRemoved(it) } }
    }

    /** Bookmarks deleted together in the Bookmarks panel, while the window offers "Undo" for them (SPEC, "Pinned Tabs"). */
    var justDeletedBookmarks: List<RemovedBookmark> by mutableStateOf(emptyList())
        private set

    /** The rows that keep [justDeletedBookmarks] on disk while their "Undo" is on offer, so a rebuilt window offers it again. */
    private var justDeletedBookmarkRows: List<Long> = emptyList()

    /** Deletes [bookmarks], picked together, in one step, and offers one "Undo" for them all. */
    fun deleteBookmarks(bookmarks: List<Bookmark>) {
        scope.launch {
            val removed = bookmarkRepository.deleteAll(bookmarks).takeIf { it.isNotEmpty() } ?: return@launch
            offerUndo(removed, removed.map { bookmarkRepository.keepRemoved(it) })
        }
    }

    private fun offerUndo(deleted: List<RemovedBookmark>, rows: List<Long>) {
        endJustClosed()
        endJustMoved()
        endJustUnpinned()
        justDeletedBookmarks = deleted
        justDeletedBookmarkRows = rows
        endUndoLater { if (justDeletedBookmarks === deleted) endJustUnpinned() }
    }

    /** Undo: puts the bookmarks just deleted together back, each in its place, with its Pinned Tab. */
    fun undoDeleteBookmarks() {
        val deleted = justDeletedBookmarks.takeIf { it.isNotEmpty() } ?: return
        val rows = justDeletedBookmarkRows
        justDeletedBookmarks = emptyList()
        justDeletedBookmarkRows = emptyList()
        scope.launch {
            bookmarkRepository.restoreAll(deleted)
            rows.forEach { bookmarkRepository.forgetRemoved(it) }
        }
    }

    /** The "Undo" of bookmarks deleted together, from the rows [saveUndo] named; those rows go once the offer is over. */
    private fun restoreDeletedBookmarks(rows: LongArray, left: Long) {
        scope.launch {
            val deleted = rows.toList().mapNotNull { bookmarkRepository.removed(it) }
            if (deleted.isEmpty() || left <= 0 || justClosed.isNotEmpty() || justMoved != null || removedOffered) {
                return@launch rows.forEach { bookmarkRepository.forgetRemoved(it) }
            }
            justDeletedBookmarks = deleted
            justDeletedBookmarkRows = rows.toList()
            endUndoLater(left, seen = true) { if (justDeletedBookmarks === deleted) endJustUnpinned() }
        }
    }

    /** The Folder just deleted, while the window offers "Undo" for it (SPEC, "Tabs in Folders"). */
    var justDeletedFolder: RemovedFolder? by mutableStateOf(null)
        private set

    /** The row that keeps [justDeletedFolder] on disk while its "Undo" is on offer, so a rebuilt window offers it again. */
    private var justDeletedFolderRow: Long? = null

    /** Whether an unpin's or a deleted Folder's "Undo" is on offer. */
    private val removedOffered get() = justUnpinned != null || justDeletedFolder != null || justDeletedBookmarks.isNotEmpty()

    private fun offerUndo(deleted: RemovedFolder, row: Long) {
        endJustClosed()
        endJustMoved()
        endJustUnpinned()
        justDeletedFolder = deleted
        justDeletedFolderRow = row
        endUndoLater { if (justDeletedFolder === deleted) endJustUnpinned() }
    }

    /** Undo: puts the Folder just deleted back in its place, with what it held and where the delete put it. */
    fun undoDeleteFolder() {
        val deleted = justDeletedFolder ?: return
        val row = justDeletedFolderRow
        justDeletedFolder = null
        justDeletedFolderRow = null
        scope.launch {
            bookmarkRepository.restoreFolder(deleted)
            row?.let { bookmarkRepository.forgetRemovedFolder(it) }
        }
    }

    /** A deleted Folder's "Undo", from the row [saveUndo] named; that row goes once the offer is over. */
    private fun restoreDeletedFolder(row: Long, left: Long) {
        scope.launch {
            val deleted = bookmarkRepository.removedFolder(row) ?: return@launch
            if (left <= 0 || justClosed.isNotEmpty() || justMoved != null || removedOffered) return@launch bookmarkRepository.forgetRemovedFolder(row)
            justDeletedFolder = deleted
            justDeletedFolderRow = row
            endUndoLater(left, seen = true) { if (justDeletedFolder === deleted) endJustUnpinned() }
        }
    }

    /** The Tabs a Move just took to another Profile, while the window offers "Undo" for it (SPEC, "Tabs"). */
    var justMoved: MovedTabs?
        get() = justMovedState
        private set(value) {
            UndoHolds.replace(justMovedState.closedIds(), value.closedIds())
            justMovedState = value
        }
    private var justMovedState: MovedTabs? by mutableStateOf(null)

    private fun MovedTabs?.closedIds(): List<Long> = this?.undoable.orEmpty().mapNotNull { it.closed?.id }

    fun dismissJustMoved() = endJustMoved()

    /** Ends the "Undo" offer for a Move: the source's Recently closed list keeps its latest 10 again. */
    private fun endJustMoved() {
        val ended = justMoved ?: return
        justMoved = null
        if (ended.undoable.size > 1) scope.launch { closedTabRepository.trim(ended.from) }
    }

    private fun offerUndo(moved: MovedTabs) {
        endJustUnpinned()
        endJustClosed()
        endJustMoved()
        justMoved = moved
        endUndoLater { if (justMoved === moved) endJustMoved() }
    }

    /**
     * Undo for a Move: the Tabs it opened close, the originals open again in their places, the
     * one that was on screen shows, and the Profile they were in is the Active Profile again.
     */
    fun undoMove() {
        val moved = justMoved ?: return
        justMoved = null
        moved.undoable.forEach { retire(it.tab) }
        val choice = ++tabChoices
        scope.launch {
            val back = tabRepository.undoMove(listFor(moved.from), moved.undoable, moved.shown)
            if (back.isNotEmpty() && choice == tabChoices) privateTabs.select(listFor(moved.from), null)
            closedTabRepository.trim(moved.from)
        }
    }

    private fun offerUndo(closed: List<ClosedTab>, shown: TabId?) {
        endJustUnpinned()
        endJustMoved()
        endJustClosed(closingIn = closed.first().profileId)
        justClosed = closed
        justClosedShown = shown
        endUndoLater { if (justClosed === closed) endJustClosed() }
    }

    private fun offerUndo(unpinned: RemovedBookmark, row: Long, asPin: Boolean = false) {
        endJustClosed()
        endJustMoved()
        endJustUnpinned()
        justUnpinnedAsPin = asPin
        justUnpinned = unpinned
        justUnpinnedRow = row
        endUndoLater { if (justUnpinned === unpinned) endJustUnpinned() }
    }

    /** How long "Undo" is offered: longer for several Tabs or bookmarks one action closed, moved or deleted, which take longer to take in. */
    private fun undoTime(): Long {
        val several = justClosed.size > 1 || (justMoved?.count ?: 0) > 1 || justDeletedBookmarks.size > 1
        return context.getSystemService(AccessibilityManager::class.java)
            .getRecommendedTimeoutMillis(if (several) UNDO_SEVERAL_MS else UNDO_MS, AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS).toLong()
    }

    /** How the "Undo" offer on screen ends, and whether the window has shown it yet. */
    private var undoEnd: (() -> Unit)? = null
    private var undoSeen = false

    /**
     * The window shows the "Undo" offer: it gets its whole time from now, once, so a window that
     * takes a while to show it, as after a Move into another Profile, doesn't shorten it.
     */
    fun undoShown() {
        val end = undoEnd ?: return
        if (undoSeen || (justClosed.isEmpty() && justMoved == null && !removedOffered)) return
        undoSeen = true
        endUndoLater(seen = true, end = end)
    }

    /** Ends every "Undo" offer, for a newer action that offers its own. */
    fun endUndo() {
        endJustUnpinned()
        endJustClosed()
        endJustMoved()
    }

    private fun endUndoLater(after: Long = undoTime(), seen: Boolean = false, end: () -> Unit) {
        undoEnd = end
        undoSeen = seen
        undoExpiry?.cancel()
        undoUntil = SystemClock.elapsedRealtime() + after
        undoExpiry = scope.launch {
            delay(after)
            end()
        }
    }

    /** When the "Undo" offer on screen ends, on Android's clock since boot. */
    private var undoUntil = 0L

    /**
     * Keeps the "Undo" offer for closed or moved Tabs in [out] when Android rebuilds the window
     * while the app runs, as with "Don't keep activities": only ids of rows the database keeps
     * (Recently closed, Tabs, bookmarks, Profiles), the Tab that was on screen and when the offer
     * ends, never an address or a title. An unpin's Undo names the row that keeps the removed
     * bookmark until the offer ends (removed_bookmarks).
     */
    fun saveUndo(out: Bundle) {
        val moved = justMoved
        when {
            justClosed.isNotEmpty() -> {
                out.putLongArray(KEY_UNDO_CLOSED, justClosed.map { it.id }.toLongArray())
                justClosedShown?.let { out.putLong(KEY_UNDO_SHOWN, it.value) }
            }
            moved != null -> {
                out.putString(KEY_MOVED_FROM, moved.from.value)
                out.putString(KEY_MOVED_TO, moved.to.id.value)
                out.putInt(KEY_MOVED_COUNT, moved.count)
                out.putLongArray(KEY_MOVED_TABS, moved.undoable.map { it.tab.value }.toLongArray())
                out.putLongArray(KEY_MOVED_CLOSED, moved.undoable.map { it.closed?.id ?: NO_ROW }.toLongArray())
                out.putLongArray(KEY_MOVED_BOOKMARKS, moved.undoable.map { it.bookmarkId ?: NO_ROW }.toLongArray())
                moved.shown?.let { out.putLong(KEY_UNDO_SHOWN, it.value) }
            }
            justUnpinnedRow != null -> {
                out.putLong(KEY_UNPINNED, justUnpinnedRow!!)
                out.putBoolean(KEY_UNPINNED_AS_PIN, justUnpinnedAsPin)
            }
            justDeletedFolderRow != null -> out.putLong(KEY_DELETED_FOLDER, justDeletedFolderRow!!)
            justDeletedBookmarkRows.isNotEmpty() -> out.putLongArray(KEY_DELETED_BOOKMARKS, justDeletedBookmarkRows.toLongArray())
            else -> return
        }
        out.putLong(KEY_UNDO_UNTIL, undoUntil)
    }

    /** Offers "Undo" again for what [saveUndo] kept in [saved], for the time it had left. */
    fun restoreUndo(saved: Bundle) {
        val left = saved.getLong(KEY_UNDO_UNTIL) - SystemClock.elapsedRealtime()
        val shown = saved.getLong(KEY_UNDO_SHOWN, 0L).takeIf { saved.containsKey(KEY_UNDO_SHOWN) }?.let(::TabId)
        saved.getLongArray(KEY_MOVED_TABS)?.let { return restoreMove(saved, it, left, shown) }
        if (saved.containsKey(KEY_UNPINNED)) return restoreUnpin(saved.getLong(KEY_UNPINNED), saved.getBoolean(KEY_UNPINNED_AS_PIN), left)
        if (saved.containsKey(KEY_DELETED_FOLDER)) return restoreDeletedFolder(saved.getLong(KEY_DELETED_FOLDER), left)
        saved.getLongArray(KEY_DELETED_BOOKMARKS)?.let { return restoreDeletedBookmarks(it, left) }
        val ids = saved.getLongArray(KEY_UNDO_CLOSED)?.toList() ?: return
        scope.launch {
            val closed = closedTabRepository.find(ids)
            val profile = closed.firstOrNull()?.profileId ?: return@launch
            // Ran out while the window was rebuilt: the list keeps its latest 10 again, as the offer's end does.
            if (left <= 0) return@launch closedTabRepository.trim(profile)
            if (justClosed.isNotEmpty() || justMoved != null || removedOffered) return@launch
            justClosed = closed
            justClosedShown = shown
            endUndoLater(left, seen = true) { if (justClosed === closed) endJustClosed() }
        }
    }

    /** An unpin's "Undo", from the row [saveUndo] named; that row goes once the offer is over. */
    private fun restoreUnpin(row: Long, asPin: Boolean, left: Long) {
        scope.launch {
            val removed = bookmarkRepository.removed(row) ?: return@launch
            if (left <= 0 || justClosed.isNotEmpty() || justMoved != null || removedOffered) return@launch bookmarkRepository.forgetRemoved(row)
            justUnpinnedAsPin = asPin
            justUnpinned = removed
            justUnpinnedRow = row
            endUndoLater(left, seen = true) { if (justUnpinned === removed) endJustUnpinned() }
        }
    }

    /** A Move's "Undo", from the rows [saveUndo] named. A Tab whose original is no longer on Recently closed stays where it went. */
    private fun restoreMove(saved: Bundle, tabs: LongArray, left: Long, shown: TabId?) {
        val from = ProfileId(saved.getString(KEY_MOVED_FROM) ?: return)
        val to = ProfileId(saved.getString(KEY_MOVED_TO) ?: return)
        val closedIds = saved.getLongArray(KEY_MOVED_CLOSED) ?: return
        val bookmarks = saved.getLongArray(KEY_MOVED_BOOKMARKS) ?: return
        val count = saved.getInt(KEY_MOVED_COUNT)
        scope.launch {
            val closed = closedTabRepository.find(closedIds.filter { it != NO_ROW }).associateBy { it.id }
            val undoable = tabs.indices.map { at -> Moved(TabId(tabs[at]), closed[closedIds[at]], bookmarks[at].takeIf { it != NO_ROW }) }.filter { it.undoable }
            if (left <= 0) return@launch closedTabRepository.trim(from)
            val target = profileRepository.profiles.first().firstOrNull { it.id == to } ?: return@launch
            if (undoable.isEmpty() || justClosed.isNotEmpty() || justMoved != null || removedOffered) return@launch
            val moved = MovedTabs(from, target, count, undoable, shown)
            justMoved = moved
            endUndoLater(left, seen = true) { if (justMoved === moved) endJustMoved() }
        }
    }

    /** Undo: opens the Tabs that just closed again, in their old places, and shows the one that was on screen. */
    fun undoClose() {
        val closed = justClosed
        val shown = justClosedShown
        justClosed = emptyList()
        justClosedShown = null
        when {
            closed.size == 1 -> reopen(closed.single(), atEnd = false)
            closed.isNotEmpty() -> {
                val choice = ++tabChoices
                scope.launch {
                    val reopened = tabRepository.reopenAll(closed, shown, listFor(closed.first().profileId))
                    if (shown != null && choice == tabChoices && reopened.isNotEmpty()) privateTabs.select(listFor(closed.first().profileId), null)
                    closedTabRepository.trim(closed.first().profileId)
                }
            }
        }
    }

    /** Opens [closed] again, chosen from "Recently closed", at the end of the Tab list, and shows it. */
    fun reopenClosed(closed: ClosedTab) = reopen(closed, atEnd = true)

    private fun reopen(closed: ClosedTab, atEnd: Boolean) {
        val choice = ++tabChoices
        scope.launch {
            // Opened and taken off the list in one step. Gone already (reopened from the other
            // place, or cleared): nothing opens twice.
            tabRepository.reopen(closed, atEnd, listFor(closed.profileId)) ?: return@launch
            if (justClosed.any { it.id == closed.id }) justClosed = justClosed.filterNot { it.id == closed.id }
            if (choice == tabChoices) privateTabs.select(listFor(closed.profileId), null)
        }
    }

    /**
     * What a closing Tab is remembered by: its web page's address and title. Null for a Private
     * Tab, a Pinned Tab (its bookmark keeps it) or a Tab without a web page, which aren't.
     */
    private fun closedPage(tab: SavedTab): Pair<String, String>? {
        if (tab.isPrivate || tab.isPinned) return null
        val url = currentUrl(tab)?.takeIf(WebAddress::isWebAddress) ?: return null
        return url to (live[tab.id]?.tab?.pageTitle ?: tab.pageTitle.orEmpty())
    }

    /** What the notifications of [tab]'s file may say of it (SPEC, "Private Tabs" and "Locks"). */
    private fun notice(tab: SavedTab) =
        FileNotice(private = tab.isPrivate, locked = isLocked(tab.profileId) || (tab.isPrivate && settings.value.lockPrivateTabs))

    /** The Active Profile's Site settings: its sites with a permission or a Desktop site choice. */
    val siteSettings: StateFlow<Pair<ProfileId, List<SiteSettingsEntry>>?> = activeProfile
        .filterNotNull()
        // Tagged with the Profile they belong to: right after a switch the last list is still
        // the previous Profile's, and must not be shown or changed as the new one's.
        .flatMapLatest { profile -> siteSettingsRepository.sites(profile.id).map { profile.id to it } }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** The app's settings, shared by all Profiles. */
    val settings: StateFlow<Settings> = settingsRepository.settings

    fun updateSettings(change: (Settings) -> Settings) = settingsRepository.update(change)

    private val releases = services.releases

    /** Downloads the newer version the release list named (ADR 0020): [byTap], on any network. */
    private val downloadNewer: (Boolean) -> Unit = services::downloadUpdate

    /** Okapi's installer of its own new versions, in the GitHub build only (ADR 0020). */
    val updater: app.jrny.browser.update.AppUpdater? = services.updater

    /** What [updater] is doing. */
    val updateState: StateFlow<app.jrny.browser.update.UpdateState> = updater?.state ?: MutableStateFlow(app.jrny.browser.update.UpdateState.Idle)

    private fun updateNotice(settings: Settings, known: app.jrny.browser.engine.KnownRelease?, state: app.jrny.browser.update.UpdateState) =
        UpdateNotice.of(
            settings.checkForUpdates, known, app.jrny.browser.engine.AppVersion.parse(BuildConfig.VERSION_NAME), EngineAge.builtAt, Instant.now(),
            // Waiting on Android's "Update this app?" is still ready: backing out of it leaves the bar to install.
            ready = (state as? app.jrny.browser.update.UpdateState.Ready)?.version ?: (state as? app.jrny.browser.update.UpdateState.Confirming)?.version,
            installed = (state as? app.jrny.browser.update.UpdateState.Installed)?.version,
        )

    /** What About says of a newer version or an old engine (SPEC, "About"). */
    val updateNotice: StateFlow<UpdateNotice> = combine(settings, releases.known, updateState, ::updateNotice)
        .stateIn(scope, SharingStarted.Eagerly, updateNotice(settings.value, releases.known.value, updateState.value))

    /** The file of the newer version the release list named, for this build, or null. */
    val newerAsset: StateFlow<app.jrny.browser.engine.ReleaseAsset?> = releases.known.map { known -> known?.asset?.takeIf { known.version != null } }
        .stateIn(scope, SharingStarted.Eagerly, releases.known.value?.let { known -> known.asset?.takeIf { known.version != null } })

    /** Downloads the newer version now, on any network, as the person tapped "Download" (ADR 0020). */
    fun downloadUpdate() = downloadNewer(true)

    /** When the check for new versions last had an answer, for About to say it ran (SPEC, "About"). */
    val releaseCheckedAt: StateFlow<Long?> = releases.known.map { it?.answeredAt }.stateIn(scope, SharingStarted.Eagerly, releases.known.value?.answeredAt)

    private val updateBarDismissals = MutableStateFlow(0)

    private fun updateBar(notice: UpdateNotice) =
        UpdateNotice.bar(notice, settingsRepository.releaseBarDismissed, settingsRepository.engineNoticeDismissedAt, Instant.now())

    /** What the bar at start says of [updateNotice]: an old engine at most once a week, a newer version until dismissed. */
    val updateBar: StateFlow<UpdateNotice> = combine(updateNotice, updateBarDismissals) { notice, _ -> updateBar(notice) }
        .stateIn(scope, SharingStarted.Eagerly, updateBar(updateNotice.value))

    fun dismissUpdateBar() {
        when (val shown = updateBar.value) {
            is UpdateNotice.Newer -> settingsRepository.releaseBarDismissed = shown.version
            is UpdateNotice.Ready -> settingsRepository.releaseBarDismissed = UpdateNotice.readyKey(shown.version)
            is UpdateNotice.Installed -> updater?.acknowledge()
            UpdateNotice.EngineOld -> settingsRepository.engineNoticeDismissedAt = Instant.now()
            UpdateNotice.None -> return
        }
        updateBarDismissals.value++
    }

    /** Asks for the latest release when "Check for new versions" is on and a day has passed (ADR 0016). */
    private fun askForRelease() {
        scope.launch {
            releases.askIfDue()
            // With "Install new versions" on, a newer version downloads by itself on an unmetered network (ADR 0020).
            downloadNewer(false)
        }
    }

    /**
     * True until the offer to hide cookie notices has nothing left to ask: it was answered either
     * way, or the person set "Hide cookie notices" themselves (SPEC, "Cookie notices").
     */
    var cookieOfferDue by mutableStateOf(!settingsRepository.cookieOfferAnswered && !settingsRepository.settings.value.hideCookieNotices)
        private set

    /**
     * The pages the person reached in Tabs in this run. After [COOKIE_BAR_AFTER_PAGES] of them the
     * cookie notice offer shows over a page too, once, for whoever never sees a Start Page.
     */
    var pagesVisited by mutableIntStateOf(0)
        private set

    /** Whether the cookie notice offer shows over the page now, while it is still unanswered. */
    // Derived, so the window doesn't recompose for every page reached, only when this changes.
    val cookieBarDue: Boolean by derivedStateOf { cookieOfferDue && pagesVisited >= COOKIE_BAR_AFTER_PAGES }

    /** Answers the offer to hide cookie notices: [hide] turns "Hide cookie notices" on. Either way it isn't made again. */
    fun answerCookieOffer(hide: Boolean) {
        cookieOfferDue = false
        settingsRepository.cookieOfferAnswered = true
        if (hide) updateSettings { it.copy(hideCookieNotices = true) }
    }

    /** Whether the bar that says nothing saves a sign-in shows now (SPEC, "Browsing features"). */
    var signInNotice by mutableStateOf(false)
        private set

    /** A normal Tab's page sent a sign-in form while Android has no password manager: the bar says so, once ever. */
    fun signedInWithoutManager() {
        if (settingsRepository.signInNoticeShown) return
        settingsRepository.signInNoticeShown = true
        signInNotice = true
    }

    fun dismissSignInNotice() {
        signInNotice = false
    }

    /** True until the person answers the offer to turn on "Check for new versions", either way (SPEC, "About"). */
    private var updateOfferUnanswered by mutableStateOf(!settingsRepository.updateOfferAnswered)

    /** Whether the cookie notice offer was answered before this run. The update offer waits for a later run, so one start asks one thing. */
    private val cookieOfferAnsweredBefore = settingsRepository.cookieOfferAnswered

    /** Whether the Start Page offers to turn on "Check for new versions": once, after the cookie offer, or when there is none ([cookieOfferMade] false). */
    fun updateOfferDue(cookieOfferMade: Boolean): Boolean = updateOfferUnanswered && (cookieOfferAnsweredBefore || !cookieOfferMade)

    /** Whether that offer shows over a page now, after as many pages as the cookie notice offer's bar. */
    fun updateBarDue(cookieOfferMade: Boolean): Boolean = updateOfferDue(cookieOfferMade) && pagesVisited >= COOKIE_BAR_AFTER_PAGES

    /** Answers the offer to turn on "Check for new versions": [check] turns it on. Either way it isn't made again. */
    fun answerUpdateOffer(check: Boolean) {
        updateOfferUnanswered = false
        settingsRepository.updateOfferAnswered = true
        if (check) updateSettings { it.copy(checkForUpdates = true) }
    }

    /**
     * The offer's third answer in the GitHub build: check, and install new versions too (ADR
     * 0020), or null where Okapi can't install them: the Google Play build, or a copy a store updates.
     */
    val answerUpdateOfferInstall: (() -> Unit)? = if (updater != null && updater.managedBy == null) {
        {
            answerUpdateOffer(check = false)
            updateSettings { it.copy(checkForUpdates = true, installUpdates = true) }
        }
    } else {
        null
    }

    /**
     * The pages and Back and Forward pages of the Tabs unloaded in this run, to bring them back
     * when shown. Kept in memory only, never on disk (SPEC, "Tabs").
     */
    private val unloadedStates = services.unloadedStates

    /**
     * Tabs just opened for a link, from another app, a shortcut or another Profile, whose first
     * page is a visit when they go live: the page the link leads to, not the address it was
     * given, so a redirect's stops stay out of the history (SPEC, "Browsing features"). Shared
     * with the other window, which may be the one that shows the Tab.
     */
    private val firstVisits = services.firstVisits

    /** [id] was just opened for a link: its first page is a visit. One already live loaded it as a saved Tab. */
    private fun visitFirstPage(id: TabId) {
        if (id !in live) firstVisits += id
    }

    /**
     * Live Tabs, least recently shown first. Only [shown] moves a Tab to the end: a lookup, as a
     * list of Tabs makes for each row, leaves the order as it is.
     */
    private val live = LinkedHashMap<TabId, LiveTab>(LiveTabLimit.MOST + 1)

    /** How many Tabs may be live at once, across all Profiles: set from the device's memory. */
    val liveTabLimit = services.liveTabLimit

    /**
     * What each Tab's page last looked like, for the Tab Overview's grid: in memory only, within
     * room set by the device's memory, as the live Tabs are (SPEC, "Tab Overview").
     */
    val previews = services.previews

    /**
     * Keeps [image] as [tab]'s preview of [url], unless its Profile has its lock on, or it closed
     * while the picture was being taken.
     */
    fun keepPreview(tab: SavedTab, url: String, image: ImageBitmap) {
        if (isLocked(tab.profileId) || active.value?.tabs?.none { it.id == tab.id } != false) return
        // Nor while a lock's screen covers it, as a locked Private Tab's does.
        if (unlocked.covering(tab.profileId, false, tab.isPrivate, settings.value.lockPrivateTabs).isNotEmpty()) return
        previews.keep(tab.id, tab.profileId, url, image)
    }

    /** A live Tab. [opener] is the Tab whose page opened it as a new window, which stays live while this one is. */
    private class LiveTab(val tab: Tab, val saving: Job?, val saved: SavedTab, val opener: TabId? = null) {
        /** When it was last shown, in [BrowserWindows.tick]s, for the limit across windows. */
        var shownAt = 0L
    }

    /**
     * Every Profile's Desktop site choices, on or off, kept here so a Tab can ask before each page
     * loads. A site without one follows Settings → "Desktop site everywhere".
     */
    private var desktopSites: Map<ProfileId, Map<SiteOrigin, Boolean>> = emptyMap()

    /** Every Profile's zoomed sites, in percent, so each page gets its site's zoom as it starts (SPEC, "Zoom"). */
    private var zoomedSites: Map<ProfileId, Map<SiteOrigin, Int>> = emptyMap()

    /** Every Profile's Autoplay choices, allowed or blocked, for the engine's ask as a page plays. */
    private var autoplaySites: Map<ProfileId, Map<SiteOrigin, Boolean>> = emptyMap()

    /** Every Profile's sites allowed to open pop-ups without a tap (SPEC, "New windows"). */
    private var popupSites: Map<ProfileId, Set<SiteOrigin>> = emptyMap()

    /** Every Profile's sites whose scripts don't run (SPEC, "JavaScript"). */
    private var scriptBlockedSites: Map<ProfileId, Set<SiteOrigin>> = emptyMap()

    /** Each Profile's sites it never translates, whose pages get no offer, Private Tabs too (SPEC, "Translate pages"). */
    private var untranslatedSites: Map<ProfileId, Set<SiteOrigin>> = emptyMap()

    /** Each Profile's sites with their own "Hide cookie notices" choice (SPEC, "Cookie notices"). */
    private var cookieNoticeSites: Map<ProfileId, Map<SiteOrigin, Boolean>> = emptyMap()

    /** Each Profile's sites with their own choice of "Darken pages without a dark theme" (SPEC, "Dark pages"). */
    private var darkSites: Map<ProfileId, Map<SiteOrigin, Boolean>> = emptyMap()

    private fun hidesCookieNotices(profile: ProfileId, origin: SiteOrigin): Boolean =
        cookieNoticeSites[profile]?.get(origin) ?: settings.value.hideCookieNotices

    /** The Profiles each extension works in (SPEC, "Extensions"); null until read. */
    val extensionLimits: StateFlow<ExtensionLimits?> = services.extensionLimits

    /** How many files each Profile has coming from the engine now, such as downloads. */
    private val openFiles = services.openFiles

    /** Keeps each extension to the Profiles the person chose for it, in this window and the others. */
    val extensionGate: ExtensionGate = services.extensionGate

    /** This window's live Tabs, as the gate sees them. */
    private val gatedTabs = object : GatedPages {
        override val liveProfiles: Set<ProfileId> get() = live.values.mapTo(mutableSetOf()) { it.saved.profileId }

        override fun unload(keptOut: (ProfileId) -> Boolean): Boolean {
            // The shown Tab too while the window is away, as another window's Profile is served.
            val ids = live.values.filter { (it.saved.id != shownId || !visible) && keptOut(it.saved.profileId) }.map { it.saved.id }
            ids.forEach(::unload)
            return ids.isNotEmpty()
        }
    }

    /** Counts a file of [profile] as coming until [release] is called, so the gate waits for it. */
    private fun holdFile(profile: ProfileId): () -> Unit {
        openFiles.value = openFiles.value + (profile to (openFiles.value[profile] ?: 0) + 1)
        var released = false
        return {
            if (!released) {
                released = true
                val left = (openFiles.value[profile] ?: 1) - 1
                openFiles.value = if (left > 0) openFiles.value + (profile to left) else openFiles.value - profile
            }
        }
    }

    /**
     * Lets [extension] work in [profiles] only, or in every Profile when null or all of them
     * (SPEC, "Extensions"). One with the cookies permission can't be limited.
     */
    fun setExtensionProfiles(extension: org.mozilla.geckoview.WebExtension, profiles: Set<ProfileId>?) {
        if (profiles != null && !Extensions.canLimit(extension)) return
        val every = profiles == null || this.profiles.value.all { it.id in profiles }
        scope.launch { repositories.extensionLimits.set(extension.id, if (every) null else profiles) }
    }

    /** True while the device is in dark mode; the app's theme "the device's" follows it. */
    private var deviceDark: Boolean = isDeviceDark()

    private fun isDeviceDark(): Boolean =
        context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES

    /** How dark the app and its pages are now (SPEC, "Dark pages"). */
    private fun darkness(current: Settings = settings.value) = current.darkness(deviceDark)

    /** The device switched between light and dark: with the app's theme following it, so do dark pages. */
    fun deviceThemeChanged() {
        deviceDark = isDeviceDark()
        val dark = darkness()
        applyEngineSettings()
        live.values.forEach { it.tab.dark = dark }
    }

    /** Gives the engine the settings that belong to every page: Safe Browsing, text size, dark pages, secure connections, Global Privacy Control, Secure DNS. */
    private fun applyEngineSettings(current: Settings = settings.value) {
        Engine.applyPageSettings(context, current.pageSettings(deviceDark))
    }

    /**
     * Sites' notifications (SPEC, "Web notifications"). Each names its Profile, unless the Profile
     * is locked, and only a site its Profile allows shows one.
     */
    private val siteNotifications = services.siteNotifications

    /** Sites' push, through the chosen distributor (SPEC, "Push"). */
    private val webPush = services.webPush

    /** A window's pages went live: they count toward the limit (SPEC, "Tabs"). */
    private val windowPagesLive = { unloadPast(liveTabLimit) }

    /** Brings this window to the front: the activity sets it. */
    var onBringToFront: () -> Unit = {}

    /** Opens a new browser window with the Profile: the activity sets it. */
    var onOpenWindow: (ProfileId) -> Unit = {}

    /** The window's activity class, where links go while it is the window focused last. */
    var activityClass: Class<*>? = null

    /** True while this window has the focus, in split screen too: only its page is the extensions' "active tab". */
    var hasFocus by mutableStateOf(true)

    /** Closes this window: the activity sets it. */
    var onCloseWindow: () -> Unit = {}

    /** True while the window is on screen, behind another app's window too. State, for [otherWindowOnScreen]. */
    private var visible by mutableStateOf(false)

    /** Grows each time the shown Tab unloads while the window is away, so the window makes it live again on its return. */
    var shownReloads by mutableIntStateOf(0)
        private set
    private var shownUnloaded = false

    /** Memory runs short while the app is in front (SPEC, "Tabs"). */
    private val memoryPressure = { level: Int -> memoryWarning(level) }

    init {
        windows.opened(this)
        // Its "Undo" offers can't end once its work has stopped: their Tabs may be trimmed again.
        scope.coroutineContext[Job]?.invokeOnCompletion { UndoHolds.replace(justClosedState.map { it.id } + justMovedState.closedIds(), emptyList()) }
        // It starts where it left off, else with the Active Profile, never with the other window's.
        scope.launch {
            val all = profiles.first { it.isNotEmpty() }
            windows.active.filterNotNull().first()
            if (windowProfile.value == null) windows.firstProfile(this@BrowserState, restoredProfile, all.map { it.id })?.let(::show) ?: onCloseWindow()
        }
        extensionGate.open(gatedTabs)
        OpenWindows.listen(windowPagesLive)
        MemoryPressure.listen(memoryPressure)
        scope.launch { extensionLimits.collect { if (it != null) Extensions.limits = it } }
        // The extensions follow the Active Profile, a Start Page too (SPEC, "Extensions").
        scope.launch { activeProfile.filterNotNull().collect { extensionGate.serve(it.id) } }
        services.serveSites()
        // Turned on, "Check for new versions" asks at once, unless it asked within the day.
        scope.launch { settings.map { it.checkForUpdates to it.installUpdates }.distinctUntilChanged().drop(1).collect { (check, install) -> if (check || install) askForRelease() } }
        // A saved page goes with its row on the reading list, however the row goes (SPEC, "Saved pages").
        scope.launch { readingListRepository.observeIds().collect { savedPages.keepOnly(readingListRepository::allIds) } }
        // A lock that goes on while a page plays takes its name off them at once, and Listen,
        // which hands the page's text to another app, stops (SPEC, "Listen").
        scope.launch {
            profiles.map { all -> all.filter { it.locked }.map { it.id }.toSet() }.distinctUntilChanged().drop(1).collect { locked ->
                live.values.filter { it.saved.profileId in locked }.forEach { it.tab.stopListening() }
                MediaPlayback.relabel(context)
            }
        }
        // Safe Browsing, text size and dark pages reach the pages that are already open too.
        applyEngineSettings()
        scope.launch {
            settings.drop(1).collect { applyEngineSettings(it) }
        }
        // Tabs closed together keep more than 10 on the list only while "Undo" shows, and it
        // doesn't outlive the process.
        scope.launch { profileRepository.profiles.first().forEach { closedTabRepository.trim(it.id) } }
        // Turned on, it closes the old Tabs at once (SPEC, "Inactive Tabs").
        scope.launch { settings.map { it.closeOldTabs }.distinctUntilChanged().drop(1).collect { closeOldTabs() } }
        scope.launch {
            settings.map { darkness(it) }.distinctUntilChanged().drop(1).collect { dark ->
                live.values.forEach { it.tab.dark = dark }
            }
        }
        scope.launch {
            settings.map { it.hideCookieNotices }.distinctUntilChanged().drop(1).collect {
                // Set in Settings: the offer has nothing left to ask.
                cookieOfferDue = false
                live.values.forEach { it.tab.cookieChoicesChanged() }
            }
        }
        scope.launch {
            settings.map { it.desktopEverywhere }.distinctUntilChanged().drop(1).collect {
                live.values.forEach { it.tab.desktopChoicesChanged() }
            }
        }
        // Every change reaches the open pages, the first one too: at start, a page can be restored
        // before the Profile's desktop sites have been read.
        scope.launch {
            siteSettingsRepository.choices(SiteSetting.Autoplay).collect { autoplaySites = it }
        }
        scope.launch {
            siteSettingsRepository.sitesOn(SiteSetting.Popups).collect { popupSites = it }
        }
        scope.launch {
            // Private Tabs follow their Profile's choice too: they can't make their own.
            siteSettingsRepository.sitesOff(SiteSetting.JavaScript).collect { sites ->
                scriptBlockedSites = sites
                live.values.forEach { it.tab.scriptChoicesChanged() }
            }
        }
        scope.launch {
            siteSettingsRepository.sitesOff(SiteSetting.Translate).collect { untranslatedSites = it }
        }
        scope.launch {
            // Private Tabs follow their Profile's choice, as for scripts.
            siteSettingsRepository.choices(SiteSetting.CookieNotices).collect { sites ->
                cookieNoticeSites = sites
                live.values.forEach { it.tab.cookieChoicesChanged() }
            }
        }
        scope.launch {
            // Private Tabs follow their Profile's choice too.
            siteSettingsRepository.choices(SiteSetting.DarkPages).collect { sites ->
                darkSites = sites
                live.values.forEach { it.tab.darkChoicesChanged() }
            }
        }
        scope.launch {
            siteSettingsRepository.zooms().collect { sites ->
                zoomedSites = sites
                live.values.filter { !it.saved.isPrivate }.forEach { it.tab.zoomChoicesChanged() }
            }
        }
        scope.launch {
            siteSettingsRepository.choices(SiteSetting.DesktopSite).collect { sites ->
                desktopSites = sites
                live.values.filter { !it.saved.isPrivate }.forEach { it.tab.desktopChoicesChanged() }
            }
        }
    }

    /**
     * Zooms the site [tab] shows to [percent] (SPEC, "Zoom"). A Profile remembers it for the site;
     * a Private Tab only until it closes. Every Tab of the Profile on that site takes it at once.
     */
    fun setZoom(tab: SavedTab, live: Tab, percent: Int) {
        val origin = SiteOrigin.of(live.url) ?: return
        if (tab.isPrivate) return live.setZoom(origin, percent)
        val sites = zoomedSites[tab.profileId].orEmpty()
        zoomedSites = zoomedSites + (tab.profileId to if (percent == Zoom.DEFAULT) sites - origin else sites + (origin to percent))
        this.live.values.filter { it.saved.profileId == tab.profileId && !it.saved.isPrivate }.forEach { it.tab.zoomChoicesChanged() }
        scope.launch { siteSettingsRepository.setZoom(tab.profileId, origin, percent) }
    }

    /** Forgets [profile]'s zoom for [origin], in Site settings: its pages show at 100%. */
    fun resetZoom(profile: Profile, origin: SiteOrigin) {
        scope.launch { siteSettingsRepository.setZoom(profile.id, origin, Zoom.DEFAULT) }
    }

    /**
     * Desktop site on or off for the site [tab] shows (SPEC, "Desktop site"). A Profile remembers
     * it for the site; a Private Tab only until it closes. The page loads again.
     */
    fun setDesktopSite(tab: SavedTab, live: Tab, on: Boolean) {
        val origin = SiteOrigin.of(live.url) ?: return
        if (tab.isPrivate) return live.setDesktopSite(origin, on)
        // A choice the same as "Desktop site everywhere" isn't kept: the site follows that setting.
        val follows = on == settings.value.desktopEverywhere
        // Known at once, so the page loads again with it before the database has written it.
        val sites = desktopSites[tab.profileId].orEmpty()
        desktopSites = desktopSites + (tab.profileId to if (follows) sites - origin else sites + (origin to on))
        this.live.values.filter { it.saved.profileId == tab.profileId && !it.saved.isPrivate }.forEach { it.tab.desktopChoicesChanged() }
        scope.launch {
            if (follows) siteSettingsRepository.reset(tab.profileId, origin, SiteSetting.DesktopSite) else siteSettingsRepository.set(tab.profileId, origin, SiteSetting.DesktopSite, on)
        }
    }

    /** Private stores whose session has ended, emptied once their last page is gone. */
    private val endedStores = services.endedStores

    /**
     * An open session without a page for each private store whose session goes on. The engine
     * empties every private store once no private session is open, so without it a closed lock,
     * the live-Tab limit or a memory warning that unloads every Private Tab would sign them all
     * out (SPEC, "Private Tabs"). It loads nothing, so an extension that lists it sees an empty
     * Tab. It closes when the store's session ends.
     */
    private val heldStores = services.heldStores

    private fun holdStore(store: WebProfile) {
        heldStores.getOrPut(store) {
            GeckoSession(GeckoSessionSettings.Builder().contextId(store.name).usePrivateMode(true).build()).apply { open(Engine.runtime(context)) }
        }
    }


    /** The Tab on screen. Its session can't be closed until another Tab replaces it. */
    private var shownId: TabId? = null

    /** Closed Tabs still on screen, destroyed once another Tab is shown. */
    private val retired = mutableSetOf<TabId>()

    /**
     * What the window offers for the Tab an Incoming Link just opened (SPEC, "Incoming Links"),
     * until it's dismissed or taken up, or the person goes on to another Tab.
     */
    var linkOffer: LinkOffer? by mutableStateOf(null)
        private set

    /** The Tab an Incoming Link just opened, while it offers "Move to Profile…". */
    val incomingLinkTab: TabId? get() = (linkOffer as? LinkOffer.Opened)?.tab

    /**
     * True once the [linkOffer]'s Tab has been on screen. Only then does showing another Tab end
     * the offer: the Tab shown before the link can still report itself shown a moment after the
     * link arrived, most of all when the link is what started the app.
     */
    private var linkOfferSeen = false

    private fun offer(offer: LinkOffer) {
        // Its Tab can be on screen already, when the window was quicker than this.
        linkOfferSeen = offer.tab == shownId
        linkOffer = offer
    }

    /** How many Tabs have a live session now. */
    val liveTabCount: Int get() = live.size

    fun isLive(id: TabId): Boolean = live.containsKey(id)

    /**
     * The live Tab for [saved], loading it with its saved address and scroll position if it was
     * unloaded. Call [shown] once it's on screen.
     */
    fun tabFor(saved: SavedTab): Tab =
        live[saved.id]?.tab ?: arrivingWindows[saved.id].let { window -> liveTab(saved, window?.uri, window?.opener) }

    /** A window the engine is about to open at [uri], for [opener]'s page or for a service worker. */
    private class ArrivingWindow(val uri: String, val opener: TabId?)

    /**
     * The windows whose Tabs are saved and whose sessions the engine doesn't have yet, by Tab. Each
     * is here before its Tab is on any list: the screen can ask for a listed Tab before the engine
     * gets its session, and must get the window, not a Tab of its own that loads the address again.
     */
    private val arrivingWindows = java.util.concurrent.ConcurrentHashMap<TabId, ArrivingWindow>()

    /**
     * The search engine of [saved]'s page, which Settings offers to add (SPEC, "Browsing
     * features"), while it is live. Never a Private Tab's: what Settings keeps reaches the disk.
     */
    fun siteSearch(saved: SavedTab): app.jrny.browser.settings.SiteSearch? {
        val page = live[saved.id]?.tab?.takeIf { !saved.isPrivate } ?: return null
        val site = app.jrny.browser.tab.displayHost(page.url).ifEmpty { return null }
        return app.jrny.browser.settings.SiteSearch(site, page::ownSearchName, page::ownSearch)
    }

    /**
     * Makes [saved] live. For a [window] its [opener]'s page opened, the engine opens the session
     * and loads the page; otherwise the saved page loads again.
     */
    private fun liveTab(saved: SavedTab, window: String? = null, opener: TabId? = null): Tab {
        // No page is live in two windows (ADR 0018).
        windows.goingLive(this, saved.id)
        if (saved.isPrivate) return privateTabFor(saved, window, opener)
        // Keep the saved address and title current, so a kill loses at most the scroll position.
        // Saved one at a time, latest first: a burst of changes during a load writes only the last.
        val page = MutableStateFlow(saved.url to saved.title)
        val visits = VisitRecorder(history, scope, saved.profileId)
        val tab = Tab(
            context,
            WebProfile.of(saved.profileId),
            onPageChanged = { page.value = it.url to it.title },
            onVisited = {
                visits.visited(it)
                pagesVisited++
            },
            onPageSeen = visits::seen,
            // Kept with the Profile the page was shown in. A Private Tab's are never kept.
            onIcon = { url, icon -> scope.launch { siteIcons.save(saved.profileId, url, icon) } },
            onPermissionAsk = { tab, ask -> answerPermissionAsk(saved, tab, ask) },
            onHandoff = { tab, link, tapped -> handOff(saved, tab, link, tapped) },
            desktopFor = { origin -> desktopSites[saved.profileId]?.get(origin) ?: settings.value.desktopEverywhere },
            autoplayFor = { origin, audible -> settings.value.autoplay.allows(audible, autoplaySites[saved.profileId]?.get(origin), Autoplay.onCellular(context)) },
            popupsFor = { origin -> origin in popupSites[saved.profileId].orEmpty() },
            scriptsBlockedFor = { origin -> origin in scriptBlockedSites[saved.profileId].orEmpty() },
            cookieNoticesHiddenFor = { origin -> hidesCookieNotices(saved.profileId, origin) },
            translationOfferedFor = { origin -> origin !in untranslatedSites[saved.profileId].orEmpty() },
            zoomFor = { origin -> zoomedSites[saved.profileId]?.get(origin) },
            dark = darkness(),
            darkChoiceFor = { origin -> darkSites[saved.profileId]?.get(origin) },
            colorOf = { profiles.value.firstOrNull { it.id == saved.profileId }?.color },
            onSiteDataCleared = { host -> siteDataCleared(saved, host) },
            onNewWindow = { _, uri -> openWindow(saved, uri) },
            onCloseWindow = { closeWindow(saved.id) },
            onOpenBehind = { _, address -> openInNewTab(saved, address) },
            window = window,
            onSessionState = { backForward.changed(saved.id, saved.profileId, it) },
            visitedOf = { urls -> history.visitedOf(saved.profileId, urls) },
        )
        val saving = scope.launch {
            page.drop(1).collect { (url, title) -> tabRepository.savePage(saved.id, url, title) }
        }
        live[saved.id] = LiveTab(tab, saving, saved, opener).apply { shownAt = windows.tick() }
        if (window == null) {
            saved.url?.let {
                // Once no extension that doesn't work in the Profile runs (SPEC, "Extensions").
                extensionGate.beforeOpening(saved.profileId) {
                    if (live[saved.id]?.tab !== tab) return@beforeOpening
                    val state = unloadedStates.remove(saved.id)?.second
                    val first = firstVisits.remove(saved.id)
                    // A page opened in the Tab while it waited takes the saved page's place.
                    if (tab.started) return@beforeOpening
                    when {
                        first -> tab.load(it)
                        state != null -> tab.restore(it, saved.title, saved.scrollY, state)
                        // After a kill: the pages kept on disk, without their scroll positions,
                        // unless the person opened a page in the Tab meanwhile. The saved title
                        // shows while they are read.
                        else -> scope.launch {
                            tab.showSavedTitle(saved.title)
                            val kept = backForward.of(saved.id)
                            if (live[saved.id]?.tab === tab && !tab.started) tab.restore(it, saved.title, saved.scrollY, kept, scrolls = false)
                        }
                    }
                }
            }
        }
        return tab
    }

    /**
     * A Private Tab's page lives in its session's temporary store, apart from the Profile's own.
     * Its address and title are kept only in memory, and nothing it visits goes into the history.
     */
    private fun privateTabFor(saved: SavedTab, window: String?, opener: TabId?): Tab {
        val session = checkNotNull(privateTabs.current(saved.profileId)) { "No private session" }
        val store = WebProfile.privateOf(saved.profileId, session.session)
        holdStore(store)
        val tab = Tab(
            context,
            store,
            onPageChanged = { privateTabs.savePage(saved.profileId, saved.id, it.url, it.title) },
            onPermissionAsk = { tab, ask -> answerPermissionAsk(saved, tab, ask) },
            onHandoff = { tab, link, tapped -> handOff(saved, tab, link, tapped) },
            // A Private Tab starts with its Profile's desktop sites, and keeps its own choices to itself.
            desktopFor = { origin -> desktopSites[saved.profileId]?.get(origin) ?: settings.value.desktopEverywhere },
            autoplayFor = { origin, audible -> settings.value.autoplay.allows(audible, autoplaySites[saved.profileId]?.get(origin), Autoplay.onCellular(context)) },
            popupsFor = { origin -> origin in popupSites[saved.profileId].orEmpty() },
            scriptsBlockedFor = { origin -> origin in scriptBlockedSites[saved.profileId].orEmpty() },
            cookieNoticesHiddenFor = { origin -> hidesCookieNotices(saved.profileId, origin) },
            translationOfferedFor = { origin -> origin !in untranslatedSites[saved.profileId].orEmpty() },
            zoomFor = { origin -> zoomedSites[saved.profileId]?.get(origin) },
            dark = darkness(),
            darkChoiceFor = { origin -> darkSites[saved.profileId]?.get(origin) },
            colorOf = { profiles.value.firstOrNull { it.id == saved.profileId }?.color },
            onSiteDataCleared = { host -> siteDataCleared(saved, host) },
            onNewWindow = { _, uri -> openWindow(saved, uri) },
            onCloseWindow = { closeWindow(saved.id) },
            onOpenBehind = { _, address -> openInNewTab(saved, address) },
            window = window,
        )
        live[saved.id] = LiveTab(tab, saving = null, saved, opener).apply { shownAt = windows.tick() }
        if (window == null) {
            saved.url?.let {
                extensionGate.beforeOpening(saved.profileId) {
                    if (live[saved.id]?.tab === tab && !tab.started) tab.restore(it, saved.title, saved.scrollY, unloadedStates.remove(saved.id)?.second)
                }
            }
        }
        return tab
    }

    /**
     * [cleared]'s page cleared its site's cookies and site data (SPEC, "Connection security"): the
     * other live Tabs of the same store that show the site load again, so none keeps its page,
     * signed in, from before.
     */
    private fun siteDataCleared(cleared: SavedTab, host: String) =
        reloadSite(cleared.profileId, cleared.isPrivate, host) { it.id != cleared.id }

    /** Loads again the live Tabs of [profile]'s store, private or not, that show [host]'s site and that [which] picks. */
    private fun reloadSite(profile: ProfileId, private: Boolean, host: String, which: (SavedTab) -> Boolean = { true }) {
        val site = WebAddress.splitAtRegistrableDomain(host).second
        live.values.filter { which(it.saved) && it.saved.profileId == profile && it.saved.isPrivate == private }.forEach { other ->
            val url = other.tab.url?.takeIf(WebAddress::isWebAddress) ?: return@forEach
            if (WebAddress.splitAtRegistrableDomain(WebAddress.hostOf(url)).second == site) other.tab.reloadCleared()
        }
    }

    /** The sites that keep cookies or site data in [profile]'s store, for Site settings; null when the engine can't say. */
    fun sitesWithData(profile: Profile, then: (List<String>?) -> Unit) = InsecureSites.sitesWithData(WebProfile.of(profile.id), then)

    /**
     * Clears [site]'s cookies and site data in [profile]'s store only, from Site settings, and
     * loads its open pages there again, so none keeps its sign-in (SPEC, "Site permissions and
     * Site settings"). [then] gets whether the engine cleared them.
     */
    fun clearSiteData(profile: Profile, site: String, then: (Boolean) -> Unit) =
        InsecureSites.clearSiteData(site, WebProfile.of(profile.id)) { cleared ->
            if (cleared) reloadSite(profile.id, private = false, site)
            then(cleared)
        }

    /**
     * A page of [opener] opens a new window at [uri] (SPEC, "New windows"): it becomes a Tab of
     * the same Profile right after [opener], shown at once, and a Private Tab from a Private Tab.
     * Its session goes to the engine, which opens it. Null when the opener has closed meanwhile.
     */
    private fun openWindow(opener: SavedTab, uri: String): GeckoResult<GeckoSession> {
        val address = uri.takeIf { WebAddress.isWebAddress(it) }
        if (opener.isPrivate) {
            tabChoices++
            val id = privateTabs.open(listFor(opener.profileId), address, after = opener.id)
            val saved = privateTabs.find(id) ?: return GeckoResult.fromValue(null)
            return GeckoResult.fromValue(liveTab(saved, window = uri, opener = opener.id).session)
        }
        val choice = ++tabChoices
        val session = GeckoResult<GeckoSession>()
        scope.launch {
            val id = tabRepository.openNextTo(opener.id, address) { arrivingWindows[it] = ArrivingWindow(uri, opener.id) } ?: return@launch session.complete(null)
            if (choice == tabChoices) privateTabs.select(listFor(opener.profileId), null)
            val saved = SavedTab(id, opener.profileId, address, "", 0, selected = true)
            session.complete(tabFor(saved).session)
            arrivingWindows.remove(id)
        }
        return session
    }

    /**
     * Closes [id], a new window's Tab whose page closed it, or that Back left: its opener shows
     * again if it is still open. It isn't remembered as closed, as a sign-in window that closes
     * itself is no page the person would open again.
     */
    private fun closeWindow(id: TabId) {
        val opener = live[id]?.opener
        val profile = active.value?.profile
        closeTab(id, remember = false)
        if (opener != null && profile != null && active.value?.tabs?.any { it.id == opener } == true) selectTab(profile, opener)
    }

    /**
     * Answers a site's ask for the camera, the microphone or location from what [saved]'s Profile
     * remembers, or shows it for the person to answer (SPEC, "Site permissions and Site
     * settings"). A Tab that isn't on screen is refused, and so is a site the Profile blocked. A
     * Private Tab remembers nothing, so only a grant for once counts there.
     */
    private fun answerPermissionAsk(saved: SavedTab, tab: Tab, ask: PermissionAsk) {
        if (saved.id != shownId) {
            ask.deny()
            return tab.closePermissionAsk()
        }
        // After "Stop" ended the site's recording, the person is asked again (SPEC, "Camera and microphone").
        val askAgain = (SiteSetting.Camera in ask.wanted || SiteSetting.Microphone in ask.wanted) && tab.takeAskAgain(ask.origin)
        fun answer(kept: Map<SiteSetting, Boolean?>) =
            tab.settlePermissionAsk(ask, answerOf(ask.wanted, settings.value.blockedPermissions, kept, askAgain) { tab.isAllowedOnce(ask.origin, it) })
        if (saved.isPrivate) return answer(emptyMap())
        scope.launch {
            val kept = ask.wanted.associateWith { siteSettingsRepository.get(saved.profileId, ask.origin, it) }
            // The person may have shown another Tab while the Profile's answer was read.
            if (saved.id != shownId) tab.settlePermissionAsk(ask, AskAnswer.Refuse) else answer(kept)
        }
    }

    /**
     * Hands a link the page opened to its app, or offers it (SPEC, "Links to other apps"). A
     * tapped phone, mail, message or map link in a normal Tab on screen goes at once; anything
     * else waits for "Open". An `intent:` link for a web page loads in the Tab. Whether an app can
     * open the rest can't be known beforehand: Android hides most apps from other apps. So an
     * `intent:` link's fallback page loads only once "Open" found no app.
     */
    private fun handOff(saved: SavedTab, tab: Tab, link: AppLink, tapped: Boolean) {
        // Loaded after GeckoView has finished asking about this navigation.
        fun loadInstead(address: String) {
            android.os.Handler(android.os.Looper.getMainLooper()).post { tab.load(address) }
        }
        link.webAddress?.let { return loadInstead(it) }
        val onScreen = saved.id == shownId
        if (onScreen && HandoffRules.goesAtOnce(link.scheme, tapped, saved.isPrivate) && link.open(context)) return
        tab.offerHandoff(link)
    }

    /** The Tab an "Open in new Tab" just opened behind the shown one, for the window to offer "Show", or null. */
    var openedBehind: SavedTab? by mutableStateOf(null)
        private set

    fun dismissOpenedBehind() {
        openedBehind = null
    }

    /**
     * Opens [url] as a new Tab in [from]'s Profile, at the end of its list, or of [from]'s Folder
     * when it is in one, and keeps [from] shown (SPEC, "Link and image menu"). From a Private Tab
     * it is a Private Tab. With [opened] false, [from] didn't open the page, and it joins no Folder.
     */
    fun openInNewTab(from: SavedTab, url: String, opened: Boolean = true) {
        if (from.isPrivate) {
            val id = privateTabs.open(listFor(from.profileId), url, select = false)
            openedBehind = privateTabs.find(id)
            return
        }
        scope.launch {
            val id = tabRepository.openBehind(listFor(from.profileId), url, opener = from.id.takeIf { opened }) ?: return@launch
            // Its page loads once the Tab shows, and that load is a visit, not a restored page.
            visitFirstPage(id)
            openedBehind = SavedTab(id, from.profileId, url, "", 0, selected = false)
        }
    }

    /**
     * What holding a row in History, Bookmarks or another panel offers while [selected] of
     * [profile] shows (SPEC, "Browsing features"). As in a link's menu, from a Private Tab a new
     * Tab is private too, and no other one is offered. The shown Tab didn't open the page, so
     * its new Tab joins no Folder (SPEC, "Tabs in Folders").
     */
    fun pageActions(selected: SavedTab, profile: Profile) = app.jrny.browser.ui.PageActions(
        openInNewTab = { openInNewTab(selected, it, opened = false) },
        openInPrivateTab = if (selected.isPrivate) null else ({ openInPrivateTab(profile, it) }),
    )

    /**
     * "Always allow" on the notice of the pop-up [live]'s page opened without a tap (SPEC, "New
     * windows"): [from]'s Profile lets the site open pop-ups from now on, in its Tabs and its
     * Private Tabs, and this one opens. One with no address of its own can't, so the page loads
     * again instead. A Private Tab has no "Always allow".
     */
    fun allowPopups(from: SavedTab, live: Tab) {
        val blocked = live.blockedPopup?.takeIf { !it.redirect } ?: return
        if (from.isPrivate) return
        popupSites = popupSites + (from.profileId to popupSites[from.profileId].orEmpty() + blocked.site)
        scope.launch { siteSettingsRepository.set(from.profileId, blocked.site, SiteSetting.Popups, true) }
        if (blocked.target != null) {
            live.showBlockedPopup()
        } else {
            live.dismissBlockedPopup()
            live.reload()
        }
    }

    /** Opens [url] in a new Private Tab of [profile] and shows it. */
    fun openInPrivateTab(profile: Profile, url: String) {
        tabChoices++
        privateTabs.open(listFor(profile.id), url)
    }

    /**
     * Opens a web page an extension asks for in the Active Profile [profile] (SPEC, "Extensions"):
     * a Private Tab while one is shown or when the extension asks for one ([private]), else a Tab.
     */
    fun openFromExtension(profile: Profile, url: String, private: Boolean) {
        if (private || active.value?.selected?.isPrivate == true) openInPrivateTab(profile, url) else openLinkInProfile(profile, url)
    }

    /** Opens [url] as a new Tab in [profile], which becomes the Active Profile: Open in Profile for a link. */
    fun openLinkInProfile(profile: Profile, url: String) {
        scope.launch {
            val opened = tabRepository.openIn(listFor(profile.id), url) ?: return@launch
            privateTabs.select(listFor(profile.id), null)
            visitFirstPage(opened)
        }
    }

    /** The image at [url] that the person held in [live], for "Copy image" and "Share image". */
    suspend fun fetchImage(live: Tab, url: String): FetchedImage? = FetchedImage.fromPage(live, url)

    /**
     * What happened to a file Okapi saved without listing it first ("Save image", or any file of a
     * Private Tab), once it tried: which Tab it came from, its name, and whether it was saved. It
     * shows only in that Tab, so a Private Tab's file is never named in another.
     */
    var pageFileSaved: SavedFileNotice? by mutableStateOf(null)
        private set

    fun dismissPageFileSaved() {
        pageFileSaved = null
    }

    /**
     * Saves the page [live] shows as a PDF in Downloads, named by its title (SPEC, "Share, Copy
     * link and Print"). It is listed like a download, except from a Private Tab, and a bar says
     * once it is saved.
     */
    fun savePageAsPdf(tab: SavedTab, live: Tab) {
        val url = live.url ?: return
        val name = DownloadRequest.safeFileName((live.pageTitle ?: live.displayHost).ifBlank { "page" } + ".pdf")
        pageFileSaved = null
        live.print { pdf ->
            if (pdf == null) {
                pageFileSaved = SavedFileNotice(tab.id, name, saved = false)
            } else {
                // Listed under the page's address; a retry opens the page again, since only it can make the file.
                saveDownload(tab, live, DownloadRequest("", name, PDF, -1, url, DownloadSource.Response(pdf)), announce = true)
            }
        }
    }

    /**
     * Saves the file [live] offered, which the person agreed to keep (SPEC, "Browsing features"),
     * into the Downloads folder. A file the page offered itself goes on the Profile's list at once
     * and is written out there in the background; one fetched from the page ("Save image") is
     * saved whole, then listed. A Private Tab's file is kept but never listed. A bar says once a
     * Private Tab's file, or one to [announce], is saved.
     */
    fun saveDownload(tab: SavedTab, live: Tab, request: DownloadRequest, announce: Boolean = false) {
        // The screen hears of a result only when the notice changes, and the same file failing
        // again would leave it as it was.
        pageFileSaved = null
        when (val source = request.source) {
            is DownloadSource.Response -> {
                val body = source.body ?: return
                // Until the engine has handed over the whole file, no extension that doesn't work in its Profile turns on.
                val release = holdFile(tab.profileId)
                scope.launch {
                    val notice = notice(tab).copy(resumable = !tab.isPrivate && WebAddress.isWebAddress(request.url))
                    val file = withContext(Dispatchers.IO) { downloader.receive(request.fileName, request.mimeType, request.size, body, notice) }
                    if (file == null) {
                        release()
                        val full = withContext(Dispatchers.IO) { !downloader.hasRoom(request.size) }
                        pageFileSaved = SavedFileNotice(tab.id, request.fileName, saved = false, noRoom = full)
                        return@launch
                    }
                    // Listed under the name it has in Downloads, which tells two files of one name apart.
                    val savedAs = withContext(Dispatchers.IO) { downloader.savedName(file) } ?: request.fileName
                    scope.launch {
                        try {
                            while (withContext(Dispatchers.IO) { downloader.savedStatus(file) } is DownloadStatus.Running) delay(SAVED_CHECK_MS)
                        } finally {
                            release()
                        }
                        // Finishing it can still number it, when another app's file has its name.
                        val finalName = withContext(Dispatchers.IO) { downloader.savedName(file) }
                        if (!tab.isPrivate && finalName != null && finalName != savedAs) downloadRepository.rename(file, finalName)
                    }
                    // The Profile was deleted meanwhile: nothing of it is fetched or listed any more.
                    if (!tab.isPrivate && !downloadRepository.addSaved(tab.profileId, file, request.copy(fileName = savedAs))) {
                        release()
                        withContext(Dispatchers.IO) { downloader.cancelSaved(file) }
                        return@launch
                    }
                    // A Private Tab's files aren't listed, so the person hears when it is saved.
                    if (tab.isPrivate || announce) {
                        var status: DownloadStatus
                        do {
                            delay(SAVED_CHECK_MS)
                            status = withContext(Dispatchers.IO) { downloader.savedStatus(file) }
                        } while (status is DownloadStatus.Running)
                        pageFileSaved = SavedFileNotice(tab.id, request.fileName, saved = status is DownloadStatus.Done)
                    }
                }
            }
            DownloadSource.FromPage -> scope.launch {
                val (file, mimeType) = saveFromPage(context, downloader, live, request) ?: (null to request.mimeType)
                if (file != null && !tab.isPrivate) downloadRepository.addSaved(tab.profileId, file, request.copy(mimeType = mimeType))
                pageFileSaved = SavedFileNotice(tab.id, request.fileName, saved = file != null)
            }
        }
    }

    /**
     * Keeps the person's answer to a site's ask in [tab]'s Profile: "Always allow" or "Block".
     * Nothing is kept for a Private Tab.
     */
    fun rememberPermission(tab: SavedTab, origin: SiteOrigin, settings: Set<SiteSetting>, allowed: Boolean) {
        if (tab.isPrivate) return
        scope.launch { settings.forEach { siteSettingsRepository.set(tab.profileId, origin, it, allowed) } }
    }

    /** Opens [url] as a new Tab in the Profile [profile], which becomes the Active Profile; a Private Tab when [private]. */
    fun openInProfile(profile: ProfileId, url: String, private: Boolean = false) {
        scope.launch {
            if (!private) return@launch openLinkInProfileId(profile, url)
            // A Profile deleted meanwhile opens nothing.
            if (profileRepository.profiles.first().none { it.id == profile }) return@launch
            tabChoices++
            privateTabs.open(listFor(profile), url)
            profileRepository.activate(profile)
        }
    }

    /** Opens [url] as a new Tab in the Profile [profile], which becomes the Active Profile. */
    private suspend fun openLinkInProfileId(profile: ProfileId, url: String) {
        val opened = tabRepository.openIn(listFor(profile), url) ?: return
        privateTabs.select(listFor(profile), null)
        visitFirstPage(opened)
    }

    /** Changes [profile]'s [setting] for [origin], in Site settings. */
    fun setSiteSetting(profile: Profile, origin: SiteOrigin, setting: SiteSetting, enabled: Boolean) {
        scope.launch { siteSettingsRepository.set(profile.id, origin, setting, enabled) }
        if (setting == SiteSetting.Notifications) notificationsChanged(profile.id, origin, enabled)
    }

    /** The engine follows the Site settings for [origin]'s notifications, and a site no longer allowed has none on screen. */
    private fun notificationsChanged(profile: ProfileId, origin: SiteOrigin?, allowed: Boolean?) {
        if (origin == null) NotificationPermissions.resetAll(context, profile) else NotificationPermissions.set(context, profile, origin, allowed)
        if (allowed != true) {
            siteNotifications.cancel(profile, origin)
            webPush.stop(profile, origin)
        }
    }

    /**
     * The person tapped a site's notification: the page hears of it, and its site's Tab in its
     * Profile shows, the one shown last, or a new Tab at the page that sent it (SPEC, "Web
     * notifications"). A key this process didn't make opens nothing.
     */
    fun openWebNotification(key: String, action: String? = null) {
        Engine.runtime(context).serviceWorkerDelegate = workerWindows
        val tapped = siteNotifications.tap(key, action) ?: return
        windows.windowFor(tapped.source.profile)?.takeIf { it !== this }?.let { return it.showTapped(tapped) }
        showTapped(tapped)
    }

    /** Shows what a tap on a site's notification asks for, in this window, the one for its Profile. */
    private fun showTapped(tapped: app.jrny.browser.notify.SiteNotifications.Shown) {
        val profile = tapped.source.profile
        tapShowing = scope.launch {
            // A service worker may open its own page on the click: then that shows, and no other Tab.
            if (tapped.page == null) delay(WORKER_WINDOW_WAIT_MS)
            // The Tab at the page that sent it, else another of the site's.
            val tabs = tabRepository.tabsOfProfile(profile).first()
            val tab = tabs.firstOrNull { tapped.page != null && currentUrl(it) == tapped.page }
                ?: tabs.firstOrNull { SiteOrigin.of(currentUrl(it)) == tapped.source.site }
            if (tab != null) {
                profileRepository.activate(profile)
                // The window that lists it shows it, while both windows show the Profile.
                windows.lister(tab)?.takeIf { it !== this@BrowserState }?.let { return@launch it.showListed(tab.id) }
                tabRepository.select(tab.id, listFor(profile).slot)
                privateTabs.select(listFor(profile), null)
            } else {
                openLinkInProfileId(profile, tapped.page ?: tapped.source.site.text)
            }
        }
    }

    /** What the last tap on a notification shows, until a window its service worker opens takes its place. */
    private var tapShowing: kotlinx.coroutines.Job? = null

    /**
     * A service worker's `clients.openWindow()` on a tap on its notification (SPEC, "Push"): a new
     * Tab of the tapped notification's Profile, shown, never another Profile's and never a Private
     * Tab. A Profile with its lock on gets an ordinary Tab, which waits behind the lock, and the
     * worker gets no window. Without such a tap nothing opens.
     */
    private val workerWindows = GeckoRuntime.ServiceWorkerDelegate { url ->
        // Asked once: the tap it answers is then used up.
        val source = siteNotifications.windowFor(url)
        // The window for the notification's Profile opens it, so its Tab is live in that window alone.
        source?.let { windows.windowFor(it.profile) }?.takeIf { it !== this }?.let { return@ServiceWorkerDelegate it.openWorkerWindow(url, source) }
        openWorkerWindow(url, source)
    }

    private fun openWorkerWindow(url: String, source: app.jrny.browser.notify.NotificationSource?): GeckoResult<GeckoSession> {
        val address = url.takeIf { WebAddress.isWebAddress(it) }
        if (source == null || address == null || profiles.value.none { it.id == source.profile }) return GeckoResult.fromValue<GeckoSession>(null)
        tabChoices++
        // The tap's own Tab doesn't show, or shows before the window, never over it.
        val tap = tapShowing?.apply { cancel() }
        if (isLocked(source.profile)) {
            scope.launch {
                tap?.join()
                openLinkInProfileId(source.profile, address)
            }
            return GeckoResult.fromValue<GeckoSession>(null)
        }
        val session = GeckoResult<GeckoSession>()
        scope.launch {
            tap?.join()
            val id = tabRepository.openIn(listFor(source.profile), address) { arrivingWindows[it] = ArrivingWindow(url, opener = null) } ?: return@launch session.complete(null)
            privateTabs.select(listFor(source.profile), null)
            session.complete(tabFor(SavedTab(id, source.profile, address, "", 0, selected = true)).session)
            arrivingWindows.remove(id)
        }
        return session
    }

    /**
     * A recording or media notification was tapped (SPEC, "Camera and microphone", "Media
     * playback"): its Tab shows, in its Profile, behind the Profile's lock when it has one. A Tab
     * of a Custom Tab or a web app isn't the window's, and shows nothing.
     */
    fun showTab(tab: Tab) {
        // The window whose Tab it is shows it, and comes to the front.
        windows.all.firstOrNull { it.holds(tab) }?.takeIf { it !== this }?.let { return it.showTab(tab) }
        val saved = live.values.firstOrNull { it.tab === tab }?.saved ?: return
        tabChoices++
        if (profile != saved.profileId) show(saved.profileId)
        bringToFront()
        scope.launch {
            profileRepository.activate(saved.profileId)
            if (saved.isPrivate) {
                privateTabs.select(listFor(saved.profileId), saved.id)
            } else {
                tabRepository.select(saved.id, listFor(saved.profileId).slot)
                privateTabs.select(listFor(saved.profileId), null)
            }
        }
    }

    /** The devices [id]'s page records with, for its row in the Tab list. */
    fun recordingIn(id: TabId): Set<RecordingDevice> {
        val active = Recording.active
        val tab = live[id]?.tab
        return active.entries.firstOrNull { it.key === tab }?.value.orEmpty()
    }

    /** Unsets [profile]'s [setting] for [origin]: the site asks again. */
    fun resetSiteSetting(profile: Profile, origin: SiteOrigin, setting: SiteSetting) {
        scope.launch { siteSettingsRepository.reset(profile.id, origin, setting) }
        if (setting == SiteSetting.Notifications) notificationsChanged(profile.id, origin, null)
    }

    /** Unsets every Site setting of [profile]. */
    fun resetAllSiteSettings(profile: Profile) {
        scope.launch { siteSettingsRepository.resetAll(profile.id) }
        notificationsChanged(profile.id, null, null)
    }

    /**
     * The window is in front again, perhaps after a Custom Tab or web app window of another
     * Profile: the extensions follow the Profile it shows (SPEC, "Extensions").
     */
    fun foreground() {
        // Each start of the app reads what the other devices changed (SPEC, "Sync").
        sync.syncSoon()
        askForRelease()
        closeOldTabs()
        val profile = live[shownId]?.saved?.profileId ?: activeProfile.value?.id ?: return
        extensionGate.serve(profile)
    }

    /** Sync through a folder the person picks (SPEC, "Sync"). */
    val sync = services.sync

    /**
     * Sends [live]'s page to [device], where it opens as a Tab of the same Profile, and then runs
     * [sent]. A Private Tab sends nothing (SPEC, "Sync").
     */
    fun sendToDevice(tab: SavedTab, live: Tab, device: app.jrny.browser.sync.SyncDevice, sent: () -> Unit) {
        val url = live.url ?: return
        if (tab.isPrivate) return
        scope.launch { if (sync.send(tab.profileId, url, live.pageTitle.orEmpty(), device.id)) sent() }
    }

    /** Turns sync on with [folder], which Okapi keeps the leave to use, and says what it found there. */
    fun startSync(folder: Uri, passphrase: CharArray, name: String, history: Boolean, done: (app.jrny.browser.sync.SyncStart) -> Unit) {
        keepFolder(folder)
        scope.launch {
            val found = sync.start(folder.toString(), passphrase, name, history)
            if (found != app.jrny.browser.sync.SyncStart.Started) releaseFolder(folder.toString())
            done(found)
        }
    }

    /** Uses [folder] in place of one that can't be reached. */
    fun setSyncFolder(folder: Uri) {
        keepFolder(folder)
        val old = sync.config?.folder
        scope.launch {
            sync.setFolder(folder.toString())
            if (old != null && old != folder.toString()) releaseFolder(old)
        }
    }

    /** Removes [device]'s file from the sync folder, for a device that no longer syncs (SPEC, "Sync"). */
    fun removeSyncDevice(device: app.jrny.browser.sync.SyncDevice) {
        scope.launch { sync.remove(device.id) }
    }

    fun setSyncHistory(history: Boolean) {
        scope.launch { sync.setHistory(history) }
    }

    /** Runs [change] on sync in the browser's scope, as the Sync dialog's other choices do. */
    fun changeSync(change: suspend app.jrny.browser.sync.Sync.() -> Unit) {
        scope.launch { sync.change() }
    }

    fun setSyncPassphrase(passphrase: CharArray) {
        scope.launch { sync.setPassphrase(passphrase) }
    }

    fun stopSync() {
        val old = sync.config?.folder
        scope.launch {
            sync.stop()
            old?.let(::releaseFolder)
        }
    }

    private fun keepFolder(folder: Uri) = try {
        context.contentResolver.takePersistableUriPermission(folder, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    } catch (_: SecurityException) {
        // A folder Android doesn't let Okapi keep: the sync says it can't reach it.
    }

    private fun releaseFolder(folder: String) = try {
        context.contentResolver.releasePersistableUriPermission(Uri.parse(folder), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    } catch (_: SecurityException) {
        // Not kept.
    }

    /**
     * [id] is on screen: it becomes the most recently shown, and Tabs past the limit unload. The
     * Tab it replaces was on screen until now, which is when Inactive Tabs count from.
     */
    fun shown(id: TabId) {
        val entry = live.remove(id) ?: return
        live[id] = entry
        entry.shownAt = windows.tick()
        shownUnloaded = false
        val left = shownId
        shownId = id
        // The extensions follow the Profile shown (SPEC, "Extensions").
        extensionGate.serve(entry.saved.profileId)
        scope.launch { listOfNotNull(left, id).distinct().filter { !it.isPrivate }.forEach { tabRepository.markShown(it) } }
        if (id == linkOffer?.tab) {
            linkOfferSeen = true
        } else if (linkOfferSeen) {
            dismissIncomingLink()
        }
        // A closed Tab can come back with its id (Undo): then it is no longer to be destroyed.
        retired.remove(id)
        retired.filter { it != id }.forEach { destroy(it); retired.remove(it) }
        unloadCovered()
        unloadPast(liveTabLimit)
    }

    /**
     * Android warns that memory runs short, with [android.content.ComponentCallbacks2] [level]:
     * Tabs not on screen unload, least recently shown first, as many as [LiveTabLimit.afterWarning]
     * says. A Tab playing sound or recording stays, as at the limit (SPEC, "Tabs").
     */
    fun memoryWarning(level: Int) {
        val keep = LiveTabLimit.afterWarning(level, liveTabLimit) ?: return
        OpenWindows.unloadHidden()
        // The previews give up their room as the live Tabs do: all of it when only the shown Tab stays.
        previews.trim(if (keep == 1) 0.0 else 0.5)
        unloadPast(keep)
    }

    /**
     * Unloads the least recently shown Tabs until at most [limit] are live, less the pages the
     * Custom Tab and web app windows keep live ([OpenWindows]). The shown Tab stays,
     * and so does a Tab whose page opened a window that is still live, so the window can still
     * reach it, as a sign-in window does, a Tab whose site waits for the person to choose a client
     * certificate, since the engine would take the unload as a refusal until the app ends, and a
     * Tab that plays sound or records with the camera or microphone, which the unload would stop
     * or end. Each of those stays even when they are more than the limit. A Private Tab unloads as any other: [heldStores] keeps
     * its store's sign-ins. The limit counts the live Tabs of every browser window, and each
     * window keeps its shown Tab (SPEC, "Two browser windows").
     */
    private fun unloadPast(limit: Int) = windows.keepToLimit(limit, OpenWindows.livePages)

    override val liveCount: Int get() = live.size

    override fun unloadable(): List<Pair<Long, TabId>> {
        val openers = live.values.mapNotNullTo(mutableSetOf()) { it.opener }
        return live.values
            .filter { it.saved.id != shownId && it.saved.id !in openers && it.tab.clientCertificate == null }
            .filter { it.tab.media?.playing != true && it.tab.recording.isEmpty() }
            .map { it.shownAt to it.saved.id }
    }

    /** Whether [tab] is a live Tab here of a Profile with its lock on, which the media notification must not name. */
    fun lockedPage(tab: Tab): Boolean = live.values.firstOrNull { it.tab === tab }?.let { isLocked(it.saved.profileId) } == true

    /** Whether [tab] is one of this window's live Tabs. */
    fun holds(tab: Tab): Boolean = live.values.any { it.tab === tab }

    /** Whether a live Tab here uses [store]. */
    private fun uses(store: WebProfile): Boolean = live.values.any { it.tab.profile == store }

    override fun release(profile: ProfileId) {
        live.values.filter { it.saved.profileId == profile }.map { it.saved.id }.forEach(::unload)
    }

    override fun unloadForOther(id: TabId) = unload(id)

    /**
     * While both windows show the Profile: its live Tabs this window no longer lists, as after a
     * "Move to the other window", unload, keeping their pages for the other window. A closed Tab
     * still on screen waits for the Tab that replaces it.
     */
    private fun unloadUnlisted(tabs: ActiveProfileTabs) {
        val listed = tabs.tabs.mapTo(mutableSetOf()) { it.id }
        live.values.filter { it.saved.profileId == tabs.profile.id && it.saved.id !in listed && it.saved.id !in retired && it.saved.id != shownId }
            .map { it.saved.id }.forEach(::unload)
    }

    /**
     * Shows [profile]. Should the other window show the Profile this one leaves, it gets this
     * window's Tabs of it, and the live ones unload here. Should it show [profile], this window
     * leaves every Tab there and starts with an empty one, unless Android rebuilt it: then it keeps
     * its own (ADR 0018).
     */
    override fun show(profile: ProfileId) {
        val left = windowProfile.value
        val change = WindowChange(slot, left, profile, windows.all.firstOrNull { it !== this }?.profile, fresh = opensNew || left != null)
        change.handsOver?.let(::release)
        privateTabs.apply(change)
        // Both windows' Tab lists wait for it, so neither reads a list half written.
        if (change.handsOver != null || change.joins != null) joining = scope.launch { tabRepository.apply(change) }
        windowProfile.value = profile
        windows.claim(this, profile)
    }

    /**
     * "Move to the other window" for [tab], while both windows show its Profile: it belongs to the
     * other window now, and shows there with its page and its Back history (ADR 0018).
     */
    fun moveToOtherWindow(tab: SavedTab) {
        val other = windows.all.firstOrNull { it !== this && it.profile == tab.profileId } ?: return
        val to = windows.listOf(other, tab.profileId)
        // Its page unloads here as the other window makes it live (BrowserWindows.goingLive).
        other.bringToFront()
        if (tab.isPrivate) {
            privateTabs.moveToWindow(tab.id, to)
        } else {
            scope.launch {
                tabRepository.moveToWindow(tab.id, to)
                privateTabs.select(to, null)
            }
        }
    }

    /**
     * The person closed this window (SPEC, "Two browser windows"): while the other window shows
     * its Profile, every Tab of it is that window's now. Written past this window's end.
     */
    fun handOverOnClose(services: BrowserServices) {
        val change = WindowChange(slot, profile, null, windows.all.firstOrNull { it !== this }?.profile, fresh = false)
        if (change.handsOver == null) return
        privateTabs.apply(change)
        services.outliving { tabRepository.apply(change) }
    }

    override fun bringToFront() = onBringToFront()

    override fun closeWindow() = onCloseWindow()

    /**
     * "Open in new window" (SPEC, "Two browser windows"): [profile] in a new browser window beside
     * this one, the Profile on screen too, or in the other window while two are open, which comes
     * to the front. A Profile one of the two shows already just brings the other to the front.
     */
    fun openInNewWindow(profile: Profile) {
        val other = windows.all.firstOrNull { it !== this }
        // The Profile on screen too: the new window starts with an empty Tab of its own (ADR 0018).
        if (other == null) return onOpenWindow(profile.id)
        if (profile.id == this.profile || profile.id == other.profile) return other.bringToFront()
        other.show(profile.id)
        other.bringToFront()
    }

    /**
     * Ctrl+N (SPEC, "Keyboard shortcuts"): the other browser window comes to the front, or a new
     * one opens with the first Profile this one doesn't show, or with this one's when it is the
     * only Profile, where the Profile menu would offer it: with [room] beside this window. Returns
     * why it didn't, or null.
     */
    fun openAnotherWindow(room: Boolean): NoSecondWindow? {
        val other = windows.all.firstOrNull { it !== this }
        NoSecondWindow.of(liveTabLimit, room, other != null)?.let { return it }
        // With one Profile, the new window shows it too.
        if (other != null) other.bringToFront() else (profiles.value.firstOrNull { it.id != profile } ?: activeProfile.value)?.let(::openInNewWindow)
        return null
    }

    /** The Profile the other browser window shows, or null while there is no other. Compose state. */
    val otherWindowProfile: ProfileId? get() = windows.changes.let { windows.all.firstOrNull { it !== this }?.profile }

    /** Whether the other browser window is on screen, not left behind or floating (SPEC, "Two browser windows"). */
    val otherWindowOnScreen: Boolean get() = windows.changes.let { windows.all.firstOrNull { it !== this }?.let { it.visible && !it.floating } == true }

    /** This window got the focus: links and Profiles no window shows come here, and the extensions follow it. */
    fun focused() {
        windows.focused(this)
        (live[shownId]?.saved?.profileId ?: profile)?.let(extensionGate::serve)
    }

    /**
     * The window is on screen again: a shown Tab that unloaded meanwhile goes live again. A window
     * still [floating] in picture-in-picture, as after the screen turned off and on, counts off screen.
     */
    fun started(floating: Boolean = false) {
        visible = true
        this.floating = floating
        if (floating) windows.floated(fromScreen = false) else windows.started()
        if (shownUnloaded) {
            shownUnloaded = false
            shownReloads++
        }
    }

    /** The window left the screen. Once no window is left, every lock closes (SPEC, "Locks"). */
    fun stopped() {
        visible = false
        // A floating window already counted as off screen. It stops as it closes, or as the screen
        // turns off, when it comes back still floating.
        if (floating) windows.landed(onScreen = false) else windows.stopped()
        // Its shown Tab may now unload, should an extension wait for it.
        extensionGate.pagesChanged()
    }

    fun switchTo(profile: Profile) {
        // A Profile the other window shows, and this one doesn't, is in that window.
        if (profile.id != this.profile) windows.showing(profile.id)?.takeIf { it !== this }?.let { return it.bringToFront() }
        show(profile.id)
        scope.launch { profileRepository.activate(profile.id) }
    }

    /** Puts the Profiles in the order of [order], for the switcher and swiping. */
    fun reorderProfiles(order: List<Profile>) {
        scope.launch { profileRepository.reorder(order.map { it.id }) }
    }

    /**
     * With "Close Tabs after 30 days" on, closes every Profile's Tabs not shown for 30 days onto
     * its Recently closed list (SPEC, "Inactive Tabs"). A Tab closed twice is closed once.
     */
    fun closeOldTabs(now: Long = System.currentTimeMillis()) {
        if (!settings.value.closeOldTabs) return
        scope.launch {
            for (profile in profileRepository.profiles.first()) {
                val old = tabRepository.tabsOfProfile(profile.id).first().filter { it.isOld(now) }.ifEmpty { continue }
                val pages = old.map { it.id to closedPage(it) }
                old.forEach { retire(it.id) }
                // In one step, then Recently closed keeps its 10, unless an "Undo" of the Profile's holds more.
                tabRepository.closeAllRemembering(pages)
                if (justClosed.firstOrNull()?.profileId != profile.id) closedTabRepository.trim(profile.id)
            }
        }
    }

    /** How many Tabs "Close Tabs after 30 days" would close at [now], in every Profile. */
    suspend fun oldTabCount(now: Long = System.currentTimeMillis()): Int =
        profileRepository.profiles.first().sumOf { profile -> tabRepository.tabsOfProfile(profile.id).first().count { it.isOld(now) } }

    /**
     * Closes the Tabs [ids] together, as one action: the Inactive Tabs' "Close all" (SPEC,
     * "Inactive Tabs") or a Folder's "Close its Tabs" (SPEC, "Tabs in Folders"). One "Undo"
     * brings every one back.
     */
    fun closeTabs(ids: List<TabId>) {
        val (private, saved) = ids.partition { it.isPrivate }
        private.forEach(::closeTab)
        val tabs = active.value?.tabs.orEmpty().filter { it.id in saved }
        val shown = shownId?.takeIf { id -> tabs.any { it.id == id } }
        val pages = tabs.map { it.id to closedPage(it) }
        tabs.forEach { retire(it.id) }
        scope.launch {
            val closed = tabRepository.closeAllRemembering(pages)
            if (closed.isNotEmpty()) offerUndo(closed, shown?.takeIf { id -> closed.any { it.tabId == id } })
        }
    }

    /** Puts [profile]'s ordinary Tabs in the order of [order]. */
    fun reorderTabs(profile: Profile, order: List<TabId>) {
        scope.launch { tabRepository.reorder(profile.id, order) }
    }

    fun create(name: String, look: ProfileLook, locked: Boolean = false, clearOnClose: Boolean = false) {
        scope.launch {
            val created = profileRepository.create(name, look.color, look.icon, look.emoji, look.tint, locked, clearOnClose)
            // The person who just made it is the one looking at it.
            if (locked) unlock(setOf(Lock.Profile(created.id)))
        }
    }

    /** What the person has unlocked since they came back to the app, in every window (SPEC, "Locks"). */
    val unlocked: Unlocked get() = windows.unlocked

    /** What a lock's screen covers of [current] now, in its place: empty when it can be shown. */
    fun covering(current: ActiveProfileTabs): Set<Lock> =
        unlocked.covering(current.profile.id, current.profile.locked, current.selected.isPrivate, settings.value.lockPrivateTabs)

    /** The person left the app: every lock that is on closes. */
    fun lockAll() = windows.lockAll()

    /** Whether this window floats in picture-in-picture, where it counts as off screen (SPEC, "Locks"). */
    private var floating by mutableStateOf(false)

    /**
     * The window floats in picture-in-picture, [isFloating], or opens again from it. Android only
     * pauses a floating window, though the person left it, so it counts as off screen, and the
     * locks close once no other window is on screen either.
     */
    fun floatingChanged(isFloating: Boolean) {
        if (isFloating == floating || !visible) return
        floating = isFloating
        if (isFloating) windows.floated() else windows.landed(onScreen = true)
    }

    override fun locksClosed() {
        if (settings.value.lockPrivateTabs) previews.removePrivate()
        unloadCovered()
    }

    /**
     * Unloads every live Tab that a closed lock covers, except the one on screen and the Tabs
     * whose windows it is (SPEC, "Locks"). An extension lists every live Tab of every Profile,
     * so a covered Tab must not stay live behind the screen. The one on screen keeps its page
     * for the unlock: while the screen covers it, no extension's menu can be opened. It unloads
     * once another Tab shows. The unloaded Tabs load again, with their Back and Forward pages,
     * when they are shown after the unlock.
     */
    private fun unloadCovered() {
        val kept = generateSequence(shownId) { live[it]?.opener }.toSet()
        val lockPrivate = settings.value.lockPrivateTabs
        live.values
            .filter { it.saved.id !in kept }
            .filter { unlocked.covering(it.saved.profileId, isLocked(it.saved.profileId), it.saved.isPrivate, lockPrivate).isNotEmpty() }
            .map { it.saved.id }
            .forEach(::unload)
    }

    /** The person proved it is them: [locks] stay open until they leave the app. */
    fun unlock(locks: Set<Lock>) = windows.unlock(locks)

    /** Whether [profile], as stored, has its lock on: a caller's copy may be stale. */
    private fun isLocked(profile: ProfileId): Boolean = profiles.value.firstOrNull { it.id == profile }?.locked == true

    /** The locks still closed of [profiles]: what must be unlocked before their rules show (SPEC, "Locks"). */
    fun locksBefore(profiles: List<Profile>): Set<Lock.Profile> =
        unlocked.before(profiles.map { it.id }.filter(::isLocked)).filterIsInstance<Lock.Profile>().toSet()

    /** What must be unlocked before [profile] is deleted, or its lock turned off. */
    fun locksBefore(profile: Profile): Set<Lock> = unlocked.before(listOf(profile.id).filter(::isLocked))

    /**
     * Turns "Lock Private Tabs when you leave" on or off. Off only once Private Tabs are unlocked,
     * so it is no way past the lock; turned on, they stay open until the person leaves the app.
     */
    fun setLockPrivateTabs(on: Boolean) {
        if (!on && locksBeforePrivateLockOff().isNotEmpty()) return
        if (on) unlock(setOf(Lock.PrivateTabs))
        updateSettings { it.copy(lockPrivateTabs = on) }
    }

    /** What must be unlocked before "Lock Private Tabs when you leave" is turned off. */
    fun locksBeforePrivateLockOff(): Set<Lock> = if (settings.value.lockPrivateTabs) setOf(Lock.PrivateTabs) - unlocked.locks else emptySet()

    /** Shows [profile]'s selected saved Tab in place of its Private Tab, as from a locked Private Tab. */
    fun leavePrivateTabs(profile: Profile) = privateTabs.select(listFor(profile.id), null)

    /** What must be unlocked before a backup reads or replaces every Profile: each one with its lock on. */
    fun locksBeforeBackup(): Set<Lock> = unlocked.before(profiles.value.filter { it.locked }.map { it.id })

    fun update(profile: Profile) {
        // Only the person who can unlock a Profile can take its lock off.
        val kept = if (!profile.locked && locksBefore(profile).isNotEmpty()) profile.copy(locked = true) else profile
        if (kept.locked != isLocked(kept.id)) {
            // Turned on, it stays open until the person leaves the app.
            if (kept.locked) unlock(setOf(Lock.Profile(kept.id)))
            // A locked Profile keeps no previews (SPEC, "Tab Overview").
            if (kept.locked) previews.removeProfile(kept.id)
            // Its notifications already on screen name their sites only while the lock is off.
            siteNotifications.relabel(kept)
        }
        scope.launch { profileRepository.update(kept) }
    }

    /** The UnifiedPush distributor apps installed, for Settings → Push (SPEC, "Push"). */
    fun pushDistributors(): List<app.jrny.browser.push.Distributor> = app.jrny.browser.push.UnifiedPush.distributors(context)

    /**
     * Brings sites' pushes through [distributor] to the sites of [pushing], or turns push off with
     * null, keeping which Profiles had it (SPEC, "Push"). Every subscription ends when the
     * distributor changes, since they belong to the one that made them, and a Profile's end
     * when its push is turned off.
     */
    fun setPush(distributor: String?, pushing: Set<ProfileId>) {
        if (settings.value.pushDistributor != distributor) {
            settingsRepository.update { it.copy(pushDistributor = distributor) }
            webPush.stopAll()
        }
        if (distributor == null) return
        profiles.value.filter { it.push != (it.id in pushing) }.forEach { profile ->
            val push = profile.id in pushing
            scope.launch { profileRepository.setPush(profile.id, push) }
            if (!push) webPush.stop(profile.id)
        }
    }

    /**
     * Deletes [profile]: it disappears, its Tabs close, and its web data is wiped at the next cold
     * start. Nothing happens for the last Profile.
     */
    fun delete(profile: Profile) {
        if (locksBefore(profile).isNotEmpty()) return
        // From now on no window shows it, so none makes its Tab live again while its rows go.
        windows.deleting(profile.id)
        scope.launch {
            // Its Home Screen Shortcuts stop working with it. Their ids go with its rows, so read them first.
            val shortcuts = shortcutRepository.idsOf(profile.id)
            if (profileRepository.delete(profile.id)) {
                HomeShortcuts.disable(context, shortcuts, context.getString(R.string.shortcut_profile_deleted))
                forget(profile.id)
            } else {
                windows.doneDeleting(profile.id)
            }
        }
    }

    /**
     * Lets go of a Profile whose rows were just deleted: its Tabs and Private Tabs close, and its
     * web data and site icons go. Its Home Screen Shortcuts are the caller's to disable.
     */
    private suspend fun forget(profile: ProfileId) {
        windows.deleting(profile)
        previews.removeProfile(profile)
        siteNotifications.cancel(profile)
        webPush.stop(profile)
        // Its pages end before its web data goes, the one on screen too, and its other windows close.
        windows.all.forEach { it.endAll(profile) }
        OpenWindows.close(setOf(profile))
        unloadedStates.values.removeAll { it.first == profile }
        // Its web data goes at once. The next cold start wipes it again, in case a page
        // wrote something as it ended, and only then forgets it.
        WebProfile.of(profile).clear(context)
        // Its Private Tabs close with it.
        privateTabs.closeAll(profile)?.let(::discard)
        siteIcons.clear(profile)
        // Its rows, pages and windows are gone, so nothing shows it now. A database made afresh,
        // as a test makes one, may give its id to a new Profile.
        windows.doneDeleting(profile)
    }

    /** Where an export or import of a backup stands, or null when none is under way (SPEC, "Backup"). */
    var backupStep: BackupStep? by mutableStateOf(null)
        private set

    /** The encrypted backup the person is asked the password of. */
    private var lockedBackup: OpenedBackup.Locked? = null

    /** The backup the person is choosing how to import. */
    private var openedBackup: Backup? = null

    private var backupWork: Job? = null

    /**
     * Writes a backup of every Profile and the settings to [target], a file the person chose:
     * encrypted with [password], or plain JSON without one, and without history unless
     * [history]. The password is wiped once used.
     */
    fun exportBackup(target: Uri, password: CharArray?, history: Boolean) {
        if (locksBeforeBackup().isNotEmpty()) return
        backupWork?.cancel()
        backupStep = BackupStep.Exporting
        backupWork = scope.launch {
            backupStep = try {
                val whole = backups.snapshot(history)
                // Too large with all the history, it keeps the newest visits that fit.
                val (backup, leftOut) = withContext(Dispatchers.Default) { BackupFile.newestVisitsThatFit(whole, password != null) }
                    ?: throw BackupException(BackupProblem.TooLarge)
                val bytes = withContext(Dispatchers.Default) { BackupFile.write(backup, password) }
                withContext(Dispatchers.IO) { writeTo(target, bytes) }
                BackupStep.Exported(leftOut)
            } catch (_: BackupException) {
                // Only TooLarge: nothing else is thrown while writing.
                BackupStep.Failed(BackupFailure.TooLargeToSave)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException || !e.isFileOrDatabaseError()) throw e
                BackupStep.Failed(BackupFailure.CantWrite)
            } finally {
                password?.fill('\u0000')
            }
        }
    }

    private fun writeTo(target: Uri, bytes: ByteArray) {
        val resolver = context.contentResolver
        // "wt" empties a file that was there; a provider without it gets a new, empty file anyway.
        val stream = try {
            resolver.openOutputStream(target, "wt")
        } catch (_: IllegalArgumentException) {
            resolver.openOutputStream(target, "w")
        } ?: throw IOException("No stream")
        stream.use { it.write(bytes) }
    }

    /** Reads the backup file [source] the person chose, to import it. */
    fun openBackup(source: Uri) {
        backupWork?.cancel()
        lockedBackup = null
        openedBackup = null
        backupStep = BackupStep.Reading
        backupWork = scope.launch {
            backupStep = try {
                val bytes = withContext(Dispatchers.IO) { readFrom(source) }
                when (val opened = withContext(Dispatchers.Default) { BackupFile.read(bytes) }) {
                    is OpenedBackup.Plain -> ready(opened.backup)
                    is OpenedBackup.Locked -> {
                        lockedBackup = opened
                        BackupStep.NeedsPassword()
                    }
                }
            } catch (e: BackupException) {
                BackupStep.Failed(BackupFailure.of(e.problem))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException || !e.isFileOrDatabaseError()) throw e
                BackupStep.Failed(BackupFailure.CantRead)
            }
        }
    }

    /**
     * What a file the person chose, or the database, can throw: a provider that is gone or
     * refuses ([SecurityException], [IllegalArgumentException] for an address it doesn't know or
     * a mode it doesn't support), a full or failing disk.
     */
    private fun Exception.isFileOrDatabaseError(): Boolean =
        this is IOException || this is SecurityException || this is IllegalArgumentException || this is android.database.SQLException

    /** The file's bytes, up to one more than a backup can have, so a larger file reads as too large. */
    private fun readFrom(source: Uri): ByteArray {
        val stream = context.contentResolver.openInputStream(source) ?: throw IOException("No stream")
        return stream.use { it.readAtMost(BackupFile.MAX_BYTES + 1) }
    }

    private suspend fun ready(backup: Backup): BackupStep {
        val changes = backups.replaceChanges(backup)
        val adds = backups.importAdds(backup)
        val extensions = Extensions.installed.mapNotNull { extension ->
            changes.limits[extension.id]?.let { ExtensionAfterReplace(app.jrny.browser.ui.nameOf(extension), it, Extensions.isContentBlocker(extension.id)) }
        }
        openedBackup = backup
        return BackupStep.Ready(
            backup.summary.copy(extensions = extensions, defaultLinkWrappers = changes.linkWrappers?.isDefault, siteRules = adds.siteRules, mergeLinkWrappers = adds.mergeLinkWrappers),
        )
    }

    /** Tries [password] on the encrypted backup the person chose. The password is wiped once used. */
    fun unlockBackup(password: CharArray) {
        val locked = lockedBackup ?: return
        backupWork?.cancel()
        backupStep = BackupStep.Reading
        backupWork = scope.launch {
            backupStep = try {
                val backup = withContext(Dispatchers.Default) { BackupFile.unlock(locked, password) }
                lockedBackup = null
                ready(backup)
            } catch (e: BackupException) {
                if (e.problem == BackupProblem.WrongPassword) BackupStep.NeedsPassword(wrong = true) else BackupStep.Failed(BackupFailure.of(e.problem))
            } finally {
                password.fill('\u0000')
            }
        }
    }

    /**
     * Imports the backup the person opened, as [mode] says, with the sites it allows a permission
     * only when [allows]. Replacing deletes every Profile that was here, as deleting one does:
     * Accounts signed in to them are signed out.
     */
    fun importBackup(mode: ImportMode, allows: Boolean) {
        val backup = openedBackup ?: return
        // Replacing deletes every Profile, the locked ones too.
        if (mode == ImportMode.Replace && locksBeforeBackup().isNotEmpty()) return
        backupWork?.cancel()
        backupStep = BackupStep.Importing
        backupWork = scope.launch {
            // One transaction: when the database refuses it, nothing was imported.
            val imported = try {
                backups.restore(backup, mode, allows)
            } catch (_: android.database.SQLException) {
                backupStep = BackupStep.Failed(BackupFailure.CantImport)
                return@launch
            }
            openedBackup = null
            imported.replaced.forEach { forget(it) }
            HomeShortcuts.disable(context, imported.shortcuts, context.getString(R.string.shortcut_profile_deleted))
            backupStep = BackupStep.Imported(mode)
        }
    }

    /** Closes what the window shows of a backup, and forgets a backup that was opened. */
    fun dismissBackup() {
        backupWork?.cancel()
        backupWork = null
        lockedBackup = null
        openedBackup = null
        openedBookmarks = null
        importedBookmarks = null
        backupStep = null
    }

    /** The bookmark file the person is asked about, with the Profile it would go into. */
    private var openedBookmarks: Pair<Profile, BookmarkFile>? = null

    /** What the last bookmark import added, and to which Profile, while its "Undo" is on offer. */
    private var importedBookmarks: Pair<Profile, ImportedBookmarks>? = null

    /** The locks to open before "Undo" of the last bookmark import: its Profile's (SPEC, "Bookmark files"). */
    fun locksBeforeBookmarkUndo(): Set<Lock> = importedBookmarks?.first?.let(::locksBefore).orEmpty()

    /**
     * Writes [profile]'s bookmarks and Folders to [target], a file the person chose, as the
     * `bookmarks.html` other browsers import (SPEC, "Bookmark files"). Nothing while its lock is closed.
     */
    fun exportBookmarks(profile: Profile, target: Uri) {
        if (locksBefore(profile).isNotEmpty()) return
        dismissBackup()
        backupStep = BackupStep.ExportingBookmarks
        backupWork = scope.launch {
            backupStep = try {
                val html = BookmarksHtml.write(bookmarkRepository.pinned(profile.id).first())
                withContext(Dispatchers.IO) { writeTo(target, html.toByteArray(Charsets.UTF_8)) }
                BackupStep.BookmarksExported
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException || !e.isFileOrDatabaseError()) throw e
                BackupStep.Failed(BackupFailure.CantWriteBookmarks)
            }
        }
    }

    /**
     * Reads the bookmark file [source] the person chose, and says what it would add to [profile],
     * so the person can say yes. Nothing while the Profile's lock is closed, since what is there
     * already shows in the counts.
     */
    fun openBookmarks(profile: Profile, source: Uri) {
        if (locksBefore(profile).isNotEmpty()) return
        dismissBackup()
        backupStep = BackupStep.ReadingBookmarks
        backupWork = scope.launch {
            backupStep = try {
                val file = withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openInputStream(source) ?: throw IOException("No stream")
                    BookmarksHtmlReader.read(stream)
                }
                val plan = bookmarkRepository.planImport(profile.id, file)
                val inFolder = bookmarkRepository.planImport(profile.id, file, context.getString(R.string.bookmarks_import_folder_name))
                when {
                    file.entries.none { it is FileEntry.Bookmark } && file.notWeb == 0 -> BackupStep.Failed(BackupFailure.NoBookmarks)
                    plan == null || inFolder == null -> BackupStep.Failed(BackupFailure.CantImportBookmarks)
                    else -> {
                        openedBookmarks = profile to file
                        BackupStep.BookmarksReady(
                            BookmarkSummary(
                                profile.name, plan.bookmarks, plan.folders, plan.already, plan.notWeb, plan.overLimit,
                                newFolder = inFolder.into, foldersInIt = inFolder.folders, inFolder = plan.bookmarks > BookmarkImport.FOLDER_FROM,
                            ),
                        )
                    }
                }
            } catch (_: BookmarkFileTooLarge) {
                BackupStep.Failed(BackupFailure.BookmarksTooLarge)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException || !e.isFileOrDatabaseError()) throw e
                BackupStep.Failed(BackupFailure.CantRead)
            }
        }
    }

    /**
     * Imports the bookmark file the person said yes to, in one step, and offers "Undo". With
     * [inFolder], everything goes in a new collapsed Folder, so the Tab list stays about Tabs.
     */
    fun importBookmarks(inFolder: Boolean = false) {
        val (profile, file) = openedBookmarks ?: return
        if (locksBefore(profile).isNotEmpty()) return
        backupWork?.cancel()
        backupStep = BackupStep.ImportingBookmarks
        backupWork = scope.launch {
            val imported = try {
                bookmarkRepository.importFile(profile.id, file, context.getString(R.string.bookmarks_import_folder_name).takeIf { inFolder })
            } catch (_: android.database.SQLException) {
                null
            }
            openedBookmarks = null
            importedBookmarks = imported?.let { profile to it }
            backupStep = if (imported == null) BackupStep.Failed(BackupFailure.CantImportBookmarks) else BackupStep.BookmarksImported(profile.name, imported.plan.into)
        }
    }

    /** Takes out the bookmarks and Folders the last import added. Nothing while its Profile's lock is closed. */
    fun undoBookmarkImport() {
        val (profile, imported) = importedBookmarks ?: return
        if (locksBefore(profile).isNotEmpty()) return
        importedBookmarks = null
        backupWork?.cancel()
        backupWork = scope.launch {
            backupStep = try {
                bookmarkRepository.undoImport(imported)
                BackupStep.BookmarksUndone
            } catch (_: android.database.SQLException) {
                BackupStep.Failed(BackupFailure.CantImportBookmarks)
            }
        }
    }

    /**
     * Counts the person's choices of which Tab to show. Choosing a saved Tab is written to the
     * database before the Private Tab selection is lifted. If another choice was made meanwhile,
     * the earlier one must not undo it.
     */
    private var tabChoices = 0

    /** Opens an empty Tab in the Active Profile and shows it. */
    fun openTab(profile: Profile) {
        val choice = ++tabChoices
        scope.launch {
            tabRepository.open(listFor(profile.id))
            if (choice == tabChoices) privateTabs.select(listFor(profile.id), null)
        }
    }

    /** Opens an empty Private Tab in [profile] and shows it (SPEC, "Private Tabs"). */
    fun openPrivateTab(profile: Profile) {
        tabChoices++
        privateTabs.open(listFor(profile.id))
    }

    /**
     * "Switch to Tab", chosen among the address field's suggestions in [from]: shows the Tab [to],
     * and closes [from] if it had no page yet, so a new Tab opened to find one isn't left behind
     * (SPEC, "Tab search").
     */
    fun switchToTab(profile: Profile, from: SavedTab, to: TabId) {
        val choice = ++tabChoices
        val empty = !from.isPrivate && !from.isPinned && currentUrl(from).let { it.isNullOrEmpty() || it == "about:blank" }
        scope.launch {
            tabRepository.select(to, listFor(profile.id).slot)
            if (choice == tabChoices) privateTabs.select(listFor(profile.id), null)
            if (empty && from.id != to) {
                retire(from.id)
                tabRepository.close(from.id)
            }
        }
    }

    /** Shows the Tab [id], one of [profile]'s. */
    fun selectTab(profile: Profile, id: TabId) {
        val choice = ++tabChoices
        if (id.isPrivate) {
            privateTabs.select(listFor(profile.id), id)
        } else {
            scope.launch {
                tabRepository.select(id, listFor(profile.id).slot)
                if (choice == tabChoices) privateTabs.select(listFor(profile.id), null)
            }
        }
    }

    /** Closes [id], and puts it on the Recently closed list when [remember] and it may go there. */
    fun closeTab(id: TabId, remember: Boolean = true) {
        val page = active.value?.tabs?.firstOrNull { it.id == id }?.takeIf { remember }?.let(::closedPage)
        retire(id)
        if (id.isPrivate) {
            // Its session ends with the last Private Tab, and the session's store is discarded.
            val tab = privateTabs.find(id) ?: return
            privateTabs.close(tab.profileId, id)?.let(::discard)
        } else if (page != null) {
            // Closed and remembered in one step; "Undo" once both are written.
            scope.launch { tabRepository.closeRemembering(id, page.first, page.second)?.let { offerUndo(listOf(it), id) } }
        } else {
            scope.launch { tabRepository.close(id) }
        }
    }

    private val TabId.isPrivate: Boolean get() = value < 0

    /**
     * Close all Tabs (SPEC, "Tab Overview"): closes every Tab of the Active Profile, its Private
     * Tabs and open Pinned Tabs included, in one step, as "Select Tabs" closes several. Pinned
     * Tabs keep their bookmarks, and the web pages go on Recently closed, all of them while
     * "Undo" is offered, which reopens them; Private Tabs end and can't come back. An empty Tab
     * takes their place.
     */
    fun closeAllTabs() {
        val tabs = active.value?.tabs ?: return
        val saved = tabs.filterNot { it.id.isPrivate }
        val shown = shownId?.takeIf { id -> saved.any { it.id == id } }
        val pages = saved.map { it.id to closedPage(it) }
        tabs.forEach { retire(it.id) }
        tabs.filter { it.id.isPrivate }.forEach { tab ->
            privateTabs.find(tab.id)?.let { privateTabs.close(it.profileId, tab.id) }?.let(::discard)
        }
        scope.launch {
            val closed = tabRepository.closeAllRemembering(pages)
            if (closed.isNotEmpty()) offerUndo(closed, shown?.takeIf { id -> closed.any { it.tabId == id } })
        }
    }

    /**
     * Discards an ended private session's store: now, if none of its pages is still on screen,
     * or as soon as the last one is gone.
     */
    private fun discard(session: PrivateSession) {
        val store = WebProfile.privateOf(session.profile, session.session)
        heldStores.remove(store)?.close()
        endedStores += store
        emptyEndedStore(store)
    }

    private fun emptyEndedStore(store: WebProfile) {
        if (store !in endedStores || windows.all.any { it.uses(store) }) return
        endedStores -= store
        store.clear(context)
        UploadFiles.discard(context, store)
    }

    /**
     * Move: closes [tab] and opens its current address as a new Tab in [profile], which becomes
     * the Active Profile. Only the address goes along (ADR 0003). Nothing happens for a Tab
     * without a web page, such as a blank window a page opened.
     */
    fun moveTab(tab: SavedTab, profile: Profile) = moveTabs(listOf(tab), profile)

    /**
     * Moves [tabs] together to [profile], as [moveTab] moves one, and offers one "Undo" for them
     * all. Each goes on its Profile's Recently closed list as it goes, as a closed Tab would, so
     * "Undo" can bring it back. A Private Tab stays private: it can't become a saved Tab of
     * another Profile.
     */
    fun moveTabs(tabs: List<SavedTab>, profile: Profile) {
        // Only a web page moves: Recently closed, and so "Undo", keeps no other page (ADR 0003).
        val moving = tabs.filter { !it.isPrivate }.mapNotNull { tab -> currentUrl(tab)?.takeIf(WebAddress::isWebAddress)?.let { url -> tab to Moving(tab.id, url, closedPage(tab)?.second) } }
        val from = moving.firstOrNull()?.first?.profileId ?: return
        val shown = shownId
        scope.launch {
            val moved = tabRepository.move(moving.map { it.second }, listFor(profile.id))
            if (moved.isEmpty()) return@launch
            val single = moving.singleOrNull()?.takeIf { moved.size == 1 }
            val wasIncomingLink = single != null && incomingLinkTab == single.first.id
            moving.forEach { (tab, _) ->
                if (linkOffer?.tab == tab.id) dismissIncomingLink()
                retire(tab.id)
            }
            privateTabs.select(listFor(profile.id), null)
            moved.forEach { visitFirstPage(it.tab) }
            val undoable = moved.filter { it.undoable }
            if (undoable.isNotEmpty()) offerUndo(MovedTabs(from, profile, moved.size, undoable, shown))
            if (single == null) return@launch
            val url = single.second.url
            // Moving a link by hand is when a rule for it is wanted, unless one already sends it
            // to that Profile. The rule that decides for this link now is the one to change:
            // a new rule for the whole site would lose to a narrower one that names another
            // Profile. Without a rule, the link's site gets one.
            // A Tab still on a Link Wrapper's page offers the site of the address it carries, and
            // a rule that covers only the wrapper's site isn't changed: every link through that
            // wrapper would follow.
            val wrappers = linkWrappers.value.wrappers
            val carried = wrappers.unwrap(url) ?: url
            val deciding = siteRuleRepository.ruleFor(url, wrappers)
            val changing = deciding?.takeIf { it.pattern.matches(carried) }
            val pattern = changing?.pattern ?: SitePattern.forSiteOf(carried)
            if (wasIncomingLink && pattern != null && deciding?.profileId != profile.id) {
                offer(LinkOffer.Always(moved.single().tab, pattern, profile, changing))
            }
        }
    }

    /** Takes up the offered Site Rule ([LinkOffer.Always]): links to that site open in that Profile from now on. */
    fun acceptRuleOffer() {
        val offered = linkOffer as? LinkOffer.Always ?: return
        scope.launch {
            // The deciding rule is changed in place. Made anew it would be the youngest, and an
            // equally narrow rule that also covers the link would decide instead.
            val saved = siteRuleRepository.save(existing = offered.rule, offered.pattern, offered.profile.id)
            // Still the same offer: the person may have gone on meanwhile.
            if (linkOffer == offered) linkOffer = if (saved) LinkOffer.RuleSaved(offered.tab, offered.pattern, offered.profile) else null
        }
    }

    /** Adds a Site Rule, or changes [existing]: links that [pattern] covers open in [profile]. */
    fun saveSiteRule(existing: SiteRule?, pattern: SitePattern, profile: Profile) {
        scope.launch { siteRuleRepository.save(existing, pattern, profile.id) }
    }

    fun deleteSiteRule(rule: SiteRule) {
        scope.launch { siteRuleRepository.delete(rule) }
    }

    /** Undo for [deleteSiteRule]: [rule] comes back, unless a rule for its site was saved meanwhile. */
    fun restoreSiteRule(rule: SiteRule) {
        scope.launch { siteRuleRepository.restore(rule) }
    }

    /** Adds a Link Wrapper, or puts it in [existing]'s place. The list becomes the person's own. */
    fun saveLinkWrapper(existing: LinkWrapper?, wrapper: LinkWrapper) = linkWrapperRepository.update { it.save(existing, wrapper) }

    fun deleteLinkWrapper(wrapper: LinkWrapper) = linkWrapperRepository.update { it.delete(wrapper) }

    /** Takes the default list of Link Wrappers back, in place of the person's own. */
    fun useDefaultLinkWrappers() = linkWrapperRepository.update { it.useDefault() }

    /** Open in Profile: opens [tab]'s current address as a new Tab in [profile] and shows it. [tab] stays. */
    fun openInProfile(tab: SavedTab, profile: Profile) {
        if (tab.isPrivate) return
        val url = currentUrl(tab)?.takeIf(WebAddress::isWebAddress) ?: return
        scope.launch {
            val opened = tabRepository.openIn(listFor(profile.id), url) ?: return@launch
            privateTabs.select(listFor(profile.id), null)
            visitFirstPage(opened)
        }
    }

    /**
     * Opens an Incoming Link, an address another app handed over, as a new Tab, and offers to
     * move it. A Site Rule that covers the address names the Profile, which becomes the Active
     * Profile; without one the link opens in the Active Profile. The caller checks that [link] is
     * a web address.
     */
    fun openIncomingLink(link: String, app: String? = null, newTab: Boolean = false) {
        scope.launch {
            // Before the rule is chosen, so it judges the address the Tab loads.
            val url = linkWrappers.value.wrappers.withoutTracking(link)
            // The Profile can be deleted between choosing it and opening the Tab. Then nothing is
            // opened there, its rules are gone with it, and the next try chooses again.
            repeat(INCOMING_LINK_ATTEMPTS) {
                val rule = siteRuleRepository.ruleFor(url, linkWrappers.value.wrappers)
                val target = rule?.profileId ?: activeProfile.filterNotNull().first().id
                appTab(app.takeUnless { newTab }, target)?.let { reused ->
                    reused.tab.load(url)
                    appTabs[app!!] = reused.saved.id to WebAddress.hostOf(url)
                    tabRepository.select(reused.saved.id, listFor(target).slot)
                    offer(LinkOffer.Opened(reused.saved.id, rule))
                    privateTabs.select(listFor(target), null)
                    return@launch
                }
                val opened = if (rule != null) tabRepository.openIn(listFor(target), url) else tabRepository.openUrl(listFor(target), url)
                if (opened != null) {
                    if (app != null) {
                        appTabs[app] = opened to WebAddress.hostOf(url)
                        if (appTabs.size > MAX_APP_TABS) appTabs.remove(appTabs.keys.first())
                    }
                    // In the window that will show the Tab: this one, while it shows the Profile too.
                    (windows.windowFor(target)?.takeIf { profile != target } ?: this@BrowserState).offer(LinkOffer.Opened(opened, rule))
                    // Never in a Private Tab, even if that is what the person left the app from.
                    privateTabs.select(listFor(target), null)
                    visitFirstPage(opened)
                    return@launch
                }
            }
        }
    }

    /** [url] without its tracking parameters, unless a Link Wrapper covers it, whose site may check its whole link. */
    fun withoutTracking(url: String): String = linkWrappers.value.wrappers.withoutTracking(url)

    /**
     * After the person loads [url] in [tab] from the address field: says so when a Site Rule sends
     * its site to another Profile, and offers a Move. A Private Tab is never offered one.
     */
    fun addressLoaded(tab: SavedTab, url: String) {
        if (tab.isPrivate || !WebAddress.isWebAddress(url)) return
        scope.launch {
            val rule = siteRuleRepository.ruleFor(url, linkWrappers.value.wrappers) ?: return@launch
            if (rule.profileId == tab.profileId) return@launch
            val target = profiles.value.firstOrNull { it.id == rule.profileId } ?: return@launch
            // Only while that Tab is shown. Its address may already be another, after https or a redirect.
            if (shownId == tab.id) offer(LinkOffer.Covered(tab.id, target))
        }
    }

    /**
     * The Tab each app's latest Incoming Link opened, by the name the app gave
     * (`Browser.EXTRA_APPLICATION_ID`), with the site the link opened. In memory only, so no
     * app's name reaches the disk.
     */
    private val appTabs = LinkedHashMap<String, Pair<TabId, String>>()

    /**
     * [app]'s Tab from its latest link, which its next link loads in (SPEC, "Incoming Links"):
     * while the Tab is live in this window, shown in [profile], an ordinary Tab, and still on the
     * site the link opened, so the person hasn't taken it to another one.
     */
    private fun appTab(app: String?, profile: ProfileId): LiveTab? {
        val (id, host) = appTabs[app ?: return null] ?: return null
        if (this.profile != profile) return null
        val held = live[id]?.takeIf { !it.saved.isPrivate && !it.saved.isPinned && it.saved.profileId == profile } ?: return null
        return held.takeIf { WebAddress.hostOf(it.tab.url) == host }
    }

    /**
     * What to offer while [text] is typed in [tab]'s address field: pages from the Active
     * Profile's bookmarks and whole history that match, in [PageRanking]'s order, then searches
     * the search engine suggests.
     *
     * The text goes to the search engine only if the setting is on and it would be searched for
     * anyway: an address, or text shaped like credentials, is never sent. Text that starts with an
     * engine's keyword offers only that engine's searches, and sends the rest to it, if it has a
     * suggestions address (ADR 0015). A Private Tab offers nothing: what is typed there stays
     * there, and it has no history to draw on.
     *
     * The engine can take seconds to answer. Before it is asked, [shown] gets what is known
     * without it: the pages, or the keyword's own search, so they show and complete the text at
     * once. The engine's searches come after them in the list that is returned.
     */
    /** The folds of the bookmarks [suggest] ranks, kept from one keystroke to the next. */
    private val bookmarkFolds = PageRanking.BookmarkFolds()

    suspend fun suggest(tab: SavedTab, text: String, shown: (List<Suggestion>) -> Unit = {}): List<Suggestion> {
        val query = text.trim()
        if (query.isEmpty() || tab.isPrivate) return emptyList()
        val current = settings.value
        current.searches.keyworded(query)?.let { (engine, rest) ->
            // Text shaped like credentials goes to no engine, so it isn't offered as a search.
            if (current.searches.searchWith(engine, rest) == null) return emptyList()
            val keyworded = { searches: List<String> ->
                (listOf(rest) + searches).distinct().take(1 + MAX_SEARCH_SUGGESTIONS).map { Suggestion(it, null, Suggestion.Kind.Search, engine = engine) }
            }
            if (!current.suggestions || engine.suggestTemplate == null || !AddressInput.isSearch(rest)) return keyworded(emptyList())
            shown(keyworded(emptyList()))
            return keyworded(searchSuggestions.fetch(engine, rest))
        }
        // The Profile's other open Tabs come first: a page already open is shown, not opened twice.
        val open = TabSearch.find(query, active.value?.tabs.orEmpty().filter { !it.isPrivate && it.id != tab.id && it.profileId == tab.profileId })
            .take(MAX_TAB_SUGGESTIONS)
            .map { Suggestion(it.pageTitle ?: it.displayHost, it.url, Suggestion.Kind.OpenTab, it.id) }
        val visited = history.matching(tab.profileId, query)
        val marked = bookmarks.value
        // Ranking 10,000 bookmarks, and going through what it ranked, takes the main thread too
        // long for a keystroke: both are done beside it.
        val pages = withContext(Dispatchers.Default) {
            open + PageRanking.withSites(query, PageRanking.rank(query, PageRanking.candidates(visited, marked), System.currentTimeMillis(), bookmarkFolds.of(marked)))
                .asSequence()
                .filter { page -> open.none { it.url == page.url } }
                .map { Suggestion(it.title.ifBlank { it.url }, it.url, if (it.bookmarked) Suggestion.Kind.Bookmark else Suggestion.Kind.History) }
                // One page can be on record under more than one address. It is offered once.
                .distinctBy { it.text to WebAddress.hostOf(it.url) }
                .take(MAX_TAB_SUGGESTIONS + MAX_PAGE_SUGGESTIONS)
        }
        // A name Go searches for, such as "node.js", is offered as a site too, and first once the
        // Profile has been there, as Go then opens it (SPEC, "Browsing features").
        AddressInput.searchedSite(query)?.let { site ->
            val search = Suggestion(query, null, Suggestion.Kind.Search)
            val asSite = Suggestion(query, site, Suggestion.Kind.Site)
            return if (visitedSite(tab, site)) listOf(asSite) + pages + search else listOf(search, asSite) + pages
        }
        // An engine of the person's own is asked only when they gave its suggestions address.
        if (!current.suggestions || current.searchEngine.suggestTemplate == null || !AddressInput.isSearch(query)) return pages
        shown(pages)
        return pages + searchSuggestions.fetch(current.searchEngine, query).take(MAX_SEARCH_SUGGESTIONS).map { Suggestion(it, null, Suggestion.Kind.Search) }
    }

    /**
     * Whether [tab]'s Profile has visited [site], an address [AddressInput.searchedSite] gave, so
     * Go opens it instead of searching. Never in a Private Tab, which draws on no history.
     */
    suspend fun visitedSite(tab: SavedTab, site: String): Boolean =
        !tab.isPrivate && history.visitedHost(tab.profileId, WebAddress.hostOf(site))

    /** The Active Profile's reading list (SPEC, "Reading list"). */
    val readingList: StateFlow<List<ReadingItem>> = activeProfile
        .filterNotNull()
        .flatMapLatest { readingListRepository.items(it.id) }
        .combine(savedPages.saved) { items, saved -> items.map { it.copy(savedPage = it.id in saved) } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * Puts [url] on [tab]'s Profile's reading list, with Reader view's copy of the page when it
     * has one, or takes it off. Never from a Private Tab.
     */
    fun toggleReading(tab: SavedTab, url: String, title: String) {
        if (tab.isPrivate) return
        val there = readingList.value.firstOrNull { it.url == url }
        val live = live[tab.id]?.tab
        scope.launch {
            if (there != null) return@launch readingListRepository.delete(there)
            readingListRepository.add(tab.profileId, url, title, live?.articleOf(url)?.toJson())
        }
    }

    /**
     * "Save page" (SPEC, "Saved pages"): keeps the page [tab] shows as it is shown, with its style
     * and pictures, on its Profile's reading list, which it joins if it isn't there, with Reader
     * view's copy as "Add to reading list" keeps it. [done] hears whether it was kept: a page too
     * large, or gone meanwhile, isn't. Never from a Private Tab, whose pages stay off the disk.
     */
    fun savePage(tab: SavedTab, done: (Boolean) -> Unit) {
        val live = live[tab.id]?.tab
        if (tab.isPrivate || live == null || live.profile.isPrivate) return done(false)
        scope.launch {
            val (url, page) = live.savePage(SavedPages.MAX_CHARS) ?: return@launch done(false)
            readingListRepository.add(tab.profileId, url, live.pageTitle.orEmpty(), live.articleOf(url)?.toJson())
            val id = readingListRepository.idOf(tab.profileId, url) ?: return@launch done(false)
            savedPages.write(id, page, readingListRepository::allIds, readingListRepository.idsOf(tab.profileId))
            done(id in savedPages.saved.value)
        }
    }

    /** The page saved of [url] in [profile], to show when it can't load, or null. */
    suspend fun savedPage(profile: ProfileId, url: String): app.jrny.browser.library.SavedPage? =
        readingListRepository.idOf(profile, url)?.let { savedPages.read(it) }

    /** The reading list's copy of the page at [url] in [profile], to show when it can't load. */
    suspend fun readingCopy(profile: ProfileId, url: String): Article? =
        readingListRepository.copyOf(profile, url)?.let(Article::parse)

    /** The person opened [item] from the reading list: it counts as read. */
    fun openedReading(item: ReadingItem) = setRead(item, true)

    /** Marks [item] read or unread. */
    fun setRead(item: ReadingItem, read: Boolean) {
        scope.launch { readingListRepository.setRead(item, read) }
    }

    /** Takes [item] off its Profile's reading list. */
    fun deleteReading(item: ReadingItem) {
        scope.launch { readingListRepository.delete(item) }
    }

    /**
     * Bookmarks the page [tab] shows, [url], in its Profile, or removes the bookmark if that
     * Profile has one. A newly bookmarked page's Tab becomes its Pinned Tab. A Private Tab stays
     * what it is: its page is only bookmarked. A removal offers "Undo", which brings the bookmark
     * back with its name, Folder and place, as [deleteBookmark] does.
     */
    fun toggleBookmark(tab: SavedTab, url: String, title: String) {
        scope.launch {
            var removed: RemovedBookmark? = null
            bookmarkRepository.toggle(tab.profileId, url, title, pinTab = tab.id.takeUnless { tab.isPrivate }) { removed = it }
            removed?.let { offerUndo(it, bookmarkRepository.keepRemoved(it)) }
        }
    }

    /** "Undo" for a page just bookmarked: the bookmark goes again, with nothing to undo in turn. */
    fun undoBookmarked(tab: SavedTab, url: String) {
        scope.launch { bookmarkRepository.remove(tab.profileId, url) }
    }

    /**
     * Pins [tab]: bookmarks the page it shows and makes the Tab that bookmark's Pinned Tab, which
     * the Sidebar lists under "Pinned". Nothing happens for a Private Tab or a Tab without a web page.
     */
    fun pinTab(tab: SavedTab) {
        if (tab.isPrivate) return
        val live = live[tab.id]?.tab
        val url = live?.url ?: tab.url ?: return
        val title = live?.pageTitle ?: tab.pageTitle.orEmpty()
        scope.launch { bookmarkRepository.pin(tab.id, url, title) }
    }

    /**
     * Shows [bookmark] as a Pinned Tab: its open Tab if it has one, else a new Tab that loads its
     * address. Either way a Private Tab is no longer the one shown.
     */
    fun openPinned(profile: Profile, bookmark: Bookmark) {
        val choice = ++tabChoices
        scope.launch {
            val list = listFor(profile.id)
            val shown = tabRepository.openPinned(bookmark.id, list) ?: return@launch
            // Open in the other window, it shows there (ADR 0018).
            if (shown.slot != list.slot) return@launch otherWindowShows(shown.id)
            if (choice == tabChoices) privateTabs.select(list, null)
        }
    }

    /** [id] is the other window's Tab: that window shows it and comes to the front. */
    private fun otherWindowShows(id: TabId) {
        windows.all.firstOrNull { it !== this }?.showListed(id)
    }

    /**
     * Shows [id], one of this window's Tabs that the other window was asked for, and comes to the
     * front (ADR 0018). It never takes a Tab from the other window's list.
     */
    fun showListed(id: TabId) {
        val list = profile?.let(::listFor) ?: return
        val choice = ++tabChoices
        bringToFront()
        scope.launch {
            if (id.isPrivate) return@launch privateTabs.select(list, id)
            tabRepository.select(id, list.slot)
            if (choice == tabChoices) privateTabs.select(list, null)
        }
    }

    /**
     * Shows [bookmark] as a Pinned Tab, chosen on the Start Page of [tab] (SPEC, "Start Page").
     * A closed one opens in [tab], which becomes its Pinned Tab, so no empty Tab is left behind;
     * it loads as a Pinned Tab opened from the Tab list does. An open one is shown, and [tab]
     * closes. A Private Tab never becomes a Pinned Tab: from one, the bookmark opens as
     * [openPinned] opens it.
     */
    fun openPinnedHere(profile: Profile, tab: SavedTab, bookmark: Bookmark) {
        if (tab.isPrivate) return openPinned(profile, bookmark)
        val choice = ++tabChoices
        scope.launch {
            val list = listFor(profile.id)
            val shown = tabRepository.openPinnedIn(tab.id, bookmark.id, list) ?: return@launch
            when {
                shown.slot != list.slot -> return@launch otherWindowShows(shown.id)
                shown.id == tab.id -> live[tab.id]?.tab?.restore(bookmark.url, bookmark.title, scrollY = 0)
                else -> retire(tab.id)
            }
            if (choice == tabChoices) privateTabs.select(listFor(profile.id), null)
        }
    }

    /**
     * Removes [bookmark]: unpins it. A Tab that showed it stays open as an ordinary Tab. "Undo" is
     * offered for a while, named [asPin] as the person asked: "Unpin" or a bookmark's removal
     * (SPEC, "Pinned Tabs").
     */
    fun deleteBookmark(bookmark: Bookmark, asPin: Boolean = false) {
        scope.launch { bookmarkRepository.delete(bookmark)?.let { offerUndo(it, bookmarkRepository.keepRemoved(it), asPin) } }
    }

    /** Undo: puts the bookmark just unpinned back in its place, with its Pinned Tab. */
    fun undoUnpin() {
        val unpinned = justUnpinned ?: return
        val row = justUnpinnedRow
        justUnpinned = null
        justUnpinnedRow = null
        scope.launch {
            bookmarkRepository.restore(unpinned)
            row?.let { bookmarkRepository.forgetRemoved(it) }
        }
    }

    fun renameBookmark(bookmark: Bookmark, title: String) {
        scope.launch { bookmarkRepository.rename(bookmark, title) }
    }

    /** Gives [bookmark] the address [typed]. Its name, place and Pinned Tab stay. */
    suspend fun setBookmarkAddress(bookmark: Bookmark, typed: String): AddressChange = bookmarkRepository.setAddress(bookmark, typed)

    /** Moves [bookmark] to the end of [folder], or of the top level with null. */
    fun moveBookmark(bookmark: Bookmark, folder: Folder?) {
        scope.launch { bookmarkRepository.move(bookmark, folder) }
    }

    /** Adds a Folder to [profile], in [parent] or at the top level, and, with [first], moves that bookmark into it. */
    fun addFolder(profile: Profile, name: String, first: Bookmark? = null, parent: Folder? = null) {
        scope.launch {
            val id = bookmarkRepository.addFolder(profile.id, name, parent) ?: return@launch
            if (first != null) bookmarkRepository.move(first, Folder(id, name))
        }
    }

    /** Moves [folder], with what it holds, into [into] or to the top level (ADR 0021). A move into itself does nothing. */
    fun moveFolder(folder: Folder, into: Folder?) {
        scope.launch { bookmarkRepository.moveFolder(folder, into) }
    }

    /** Groups [tab] in [folder], or takes it out with null (SPEC, "Tabs in Folders"). A Private Tab never is. */
    fun moveTabToFolder(tab: SavedTab, folder: Folder?) {
        if (tab.isPrivate) return
        scope.launch { tabRepository.setFolder(tab.id, folder?.id) }
    }

    /** A new Folder named [name], with [tabs] grouped in it. A Private Tab never is, and with only Private Tabs no Folder is made. */
    fun addFolderWithTabs(profile: Profile, name: String, tabs: List<SavedTab>) {
        val grouped = tabs.filterNot { it.isPrivate }.ifEmpty { return }
        scope.launch {
            val id = bookmarkRepository.addFolder(profile.id, name) ?: return@launch
            grouped.forEach { tabRepository.setFolder(it.id, id) }
        }
    }

    /** Pins each of [tabs], in their order, as "Pin Tab" pins one (SPEC, "Pinned Tabs"). */
    fun pinTabs(tabs: List<SavedTab>) {
        val pages = tabs.filterNot { it.isPrivate || it.isPinned }.mapNotNull { tab ->
            val live = live[tab.id]?.tab
            val url = (live?.url ?: tab.url)?.takeIf(WebAddress::isWebAddress) ?: return@mapNotNull null
            Triple(tab.id, url, live?.pageTitle ?: tab.pageTitle.orEmpty())
        }
        scope.launch { pages.forEach { (id, url, title) -> bookmarkRepository.pin(id, url, title) } }
    }

    fun renameFolder(folder: Folder, name: String) {
        scope.launch { bookmarkRepository.renameFolder(folder, name) }
    }

    fun setFolderCollapsed(folder: Folder, collapsed: Boolean) {
        scope.launch { bookmarkRepository.setCollapsed(folder, collapsed) }
    }

    /** Marks [folder]'s rows and cards with [color], one of the Profile colors, or with none. */
    fun setFolderColor(folder: Folder, color: ProfileColor?) {
        scope.launch { bookmarkRepository.setFolderColor(folder, color) }
    }

    /** Deletes [folder]. What it holds goes to its parent, or to the top level. "Undo" is offered for a while. */
    fun deleteFolder(folder: Folder) {
        scope.launch { bookmarkRepository.deleteFolder(folder)?.let { offerUndo(it, bookmarkRepository.keepRemovedFolder(it)) } }
    }

    /** Puts one of [profile]'s lists of bookmarks and Folders, its top level or one Folder's, in the order of [items]. */
    fun reorderPinned(profile: Profile, items: List<PinnedItem>) {
        scope.launch { bookmarkRepository.reorder(profile.id, items) }
    }

    /** Removes [visits] from history in one step (SPEC, "History"). */
    fun deleteVisits(visits: List<Visit>) {
        scope.launch { history.delete(visits) }
    }

    /** Deletes every visit the Active Profile made to [visit]'s page. */
    fun deletePage(visit: Visit) {
        val profile = active.value?.profile?.id ?: return
        scope.launch { history.deletePage(profile, visit.url) }
    }

    /** Deletes every visit the Active Profile made to [site] and its subdomains, once the person said so. */
    fun deleteSite(site: String) {
        val profile = active.value?.profile?.id ?: return
        scope.launch { history.deleteSite(profile, site) }
    }

    /** Removes every visit [tab]'s Profile made to the page at [url], as a long press on a suggestion from its history does. Never from a Private Tab. */
    fun forgetPage(tab: SavedTab, url: String) {
        if (tab.isPrivate) return
        scope.launch { history.deletePage(tab.profileId, url) }
    }

    /** Clears [profile]'s history over [range], and the icons of every site it no longer has a visit, bookmark or open Tab of. */
    fun clearHistory(profile: Profile, range: HistoryRange = HistoryRange.Everything) =
        clearBrowsingData(profile, setOf(BrowsingData.History), range)

    /** Keeps only the icons of [profile]'s bookmarks, open Tabs and, with [visited], its kept history. */
    private suspend fun keepIcons(profile: Profile, visited: Boolean) {
        // What its live Tabs show now counts too: a page just opened may not be in its Tab's
        // saved row yet. A closed Tab still on screen is not one of them.
        val showing = live.entries
            .filter { (id, tab) -> id !in retired && tab.saved.profileId == profile.id && !tab.saved.isPrivate }
            .mapNotNull { it.value.tab.url }
        val pages = if (visited) history.pageAddresses(profile.id) else emptyList()
        val kept = bookmarkRepository.bookmarks(profile.id).first().map { it.url } + tabRepository.tabsOfProfile(profile.id).first().mapNotNull { it.url } + showing + pages
        siteIcons.keepOnly(profile.id, kept)
    }

    /**
     * Forgets the Back and Forward pages of [profile]'s Tabs, live, unloaded and kept on disk, as
     * its history goes. Each keeps its shown page, with what was typed into it and its scroll, in
     * memory. A Private Tab keeps its own: it has no history to clear.
     */
    private suspend fun forgetBackForward(profile: ProfileId) {
        // Both windows may show the Profile, each with live Tabs of its own and pages on their way to disk.
        windows.all.forEach { window ->
            window.liveNormalTabs(profile).forEach(Tab::purgeHistory)
            window.backForward.drop(profile)
        }
        // A Custom Tab or web app window of the Profile visited too.
        OpenWindows.tabsOf(profile).forEach(Tab::purgeHistory)
        unloadedStates.entries.filter { (id, state) -> state.first == profile && !id.isPrivate }.forEach { entry ->
            val shown = ShownPageOnly.of(entry.value.second)
            if (shown == null) unloadedStates.remove(entry.key) else unloadedStates[entry.key] = profile to shown
        }
        backForward.clear(profile)
    }

    /**
     * Clears what [choices] names from [profile] (SPEC, "Clear browsing data"). Cookies and site
     * data go from the Profile's own store only. The engine's cache is kept apart for each
     * Profile but can only be cleared for all of them at once. Icons of its bookmarks and open
     * Tabs stay. History and recently closed Tabs go over [range]; the engine can clear the rest
     * only from all time.
     */
    fun clearBrowsingData(profile: Profile, choices: Set<BrowsingData>, range: HistoryRange = HistoryRange.Everything) {
        if (choices.isEmpty()) return
        val since = range.since(System.currentTimeMillis(), ZoneId.systemDefault())
        val cookies = BrowsingData.Cookies in choices
        val visits = BrowsingData.History in choices
        // Done once the history is cleared, which waits for the open pages to end.
        val historyCleared = kotlinx.coroutines.CompletableDeferred<Unit>()
        if (!visits) historyCleared.complete(Unit)
        if (cookies) {
            // Its service workers go with its site data, and their subscriptions with them.
            webPush.stop(profile.id)
        }
        if (cookies || visits) {
            // An open page keeps its sign-in and a tracker its id in memory, and would write them
            // back. The engine also keeps the color of a visited link while a page that shows it
            // is open, in the background, behind Back or in another window, and gives it to the
            // next page that shows the link without asking the history again. So the Profile's
            // open pages end first, and load again once the wipe and the history are done.
            // A wipe the extension never answers for still answers (Engine.clearContext).
            // A second clear while the first runs: the pages load again only after the last one,
            // or a page loaded after the first could write back during the second.
            wipesRunning[profile.id] = (wipesRunning[profile.id] ?: 0) + 1
            if (cookies) signedOutWipes += profile.id
            // A page asked for meanwhile waits too: the engine would drop its answer.
            val store = WebProfile.of(profile.id)
            PageHold.hold(store)
            holdOpenPages(profile.id) {
                var waiting = 1
                val one = {
                    if (--waiting == 0) {
                        PageHold.unhold(store)
                        val left = (wipesRunning[profile.id] ?: 1) - 1
                        if (left > 0) {
                            wipesRunning[profile.id] = left
                        } else {
                            wipesRunning.remove(profile.id)
                            reloadOpenPages(profile.id, signedOut = signedOutWipes.remove(profile.id))
                        }
                    }
                }
                if (cookies) {
                    waiting++
                    store.clear(context) { one() }
                }
                if (visits) {
                    waiting++
                    scope.launch {
                        try {
                            history.clear(profile.id, since)
                            // The Back and Forward pages kept for each Tab carry no time: all of them go,
                            // and only the page each Tab shows stays.
                            forgetBackForward(profile.id)
                        } finally {
                            historyCleared.complete(Unit)
                            one()
                        }
                    }
                }
                one()
            }
        }
        if (BrowsingData.Cache in choices) Engine.clearCaches(context)
        scope.launch {
            historyCleared.await()
            if (BrowsingData.SiteSettings in choices) {
                // "Block fingerprinters" is on again too: the engine keeps those exceptions itself.
                WebProfile.of(profile.id).clearTrackingExceptions(context)
                siteSettingsRepository.resetAll(profile.id)
                notificationsChanged(profile.id, null, null)
            }
            // Recently closed Tabs are part of what the Profile visited.
            if (BrowsingData.ClosedTabs in choices || BrowsingData.History in choices) {
                closedTabRepository.clear(profile.id, since)
                if (justClosed.any { it.profileId == profile.id }) endJustClosed()
                if (justMoved?.from == profile.id) endJustMoved()
            }
            if (BrowsingData.SiteIcons in choices || BrowsingData.History in choices) keepIcons(profile, visited = BrowsingData.SiteIcons !in choices)
            if (BrowsingData.Downloads in choices) unlistDownloads(downloadRepository, downloader, profile.id, since)
            // The reading list stays, without the pages saved on it.
            if (BrowsingData.SavedPages in choices) savedPages.delete(readingListRepository.idsOf(profile.id))
        }
    }

    /** How many wipes of each Profile's store "Cookies and site data" started that haven't answered. */
    private val wipesRunning = mutableMapOf<ProfileId, Int>()

    /** The Profiles whose running wipes include their cookies: their pages then load again from the site. */
    private val signedOutWipes = mutableSetOf<ProfileId>()

    /**
     * Ends the pages of the live normal Tabs and windows of [profile], so none can write back what
     * it holds in memory, and runs [then] once all of them have unloaded (SPEC, "Clear browsing data").
     */
    private fun holdOpenPages(profile: ProfileId, then: () -> Unit) {
        val tabs = windows.all.flatMap { it.liveNormalTabs(profile) } + OpenWindows.tabsOf(profile)
        var waiting = 1
        val one = { if (--waiting == 0) then() }
        tabs.forEach { tab -> if (tab.holdForWipe(one)) waiting++ }
        one()
    }

    /** Loads the pages [holdOpenPages] ended again, in the live Tabs and windows of [profile], from the site when [signedOut]. */
    private fun reloadOpenPages(profile: ProfileId, signedOut: Boolean) {
        (windows.all.flatMap { it.liveNormalTabs(profile) } + OpenWindows.tabsOf(profile)).forEach { it.resumeAfterWipe(signedOut) }
    }

    /**
     * Pins a shortcut to the page [live] shows to the launcher, which opens it in [tab]'s Profile
     * (SPEC, "Add to Home screen"). A page whose manifest asks for a window of its own pins its
     * web app, with the manifest's start and icon (SPEC, "Web apps"). Either goes by [name], which
     * the person may have changed. Never for a Private Tab.
     */
    fun addToHomeScreen(tab: SavedTab, live: Tab, profile: Profile, name: String) {
        if (tab.isPrivate) return
        val url = live.url?.takeIf(WebAddress::isWebAddress) ?: return
        val title = name.trim().take(app.jrny.browser.window.WebApp.MAX_NAME).ifEmpty { live.pageTitle ?: live.displayHost }
        val webApp = live.webApp?.copy(name = title)
        scope.launch {
            val shortcut = shortcutRepository.add(tab.profileId, url, title, webApp) ?: return@launch
            // Android takes a pin request only from an app in the foreground. If the person left
            // while the icon was made, nothing is asked, and nothing is kept.
            fun foreground() = (context as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.currentState?.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) != false
            val (letter, color) = app.jrny.browser.ui.siteLetterMark(url) ?: ("?" to androidx.compose.ui.graphics.Color.Gray)
            val mark = profile.emoji ?: profile.name.take(1).uppercase()
            // The manifest's icon, fetched from the page as the page would, else the site's.
            val manifestIcon = webApp?.icon?.let { live.fetchFromPage(it) }?.let { HomeShortcuts.decodeIcon(it.bytes) }
            val icon = manifestIcon ?: siteIcons.load(tab.profileId, url)
            val asked = foreground() && HomeShortcuts.pin(
                context,
                shortcut,
                siteIcon = icon,
                siteLetter = letter,
                siteColor = color.toArgb(),
                profileColor = profile.color.argb.toInt(),
                profileMark = mark,
                maskable = manifestIcon != null && webApp.iconMaskable,
            )
            if (!asked) shortcutRepository.remove(shortcut)
        }
    }

    /**
     * Opens the page of the Home Screen Shortcut [id] in its own Profile, which becomes the Active
     * Profile. Site Rules don't apply. Returns false when there is no such shortcut, as when its
     * Profile was deleted.
     */
    suspend fun openShortcut(id: String): Boolean {
        val shortcut = shortcutRepository.find(id) ?: return false
        val opened = tabRepository.openIn(listFor(shortcut.profileId), TrackingParameters.strip(shortcut.url)) ?: return false
        privateTabs.select(listFor(shortcut.profileId), null)
        visitFirstPage(opened)
        return true
    }

    /** Where each of [downloads] stands, by its list id. */
    suspend fun downloadStatuses(downloads: List<Download>): Map<Long, DownloadStatus> = withContext(Dispatchers.IO) {
        val byDownloadId = downloader.statuses(downloads.filter { it.fileUri == null }.map { it.downloadId })
        downloads.associate { download ->
            val saved = download.fileUri
            download.id to when {
                // Once the file is written again, its own progress; until then it runs from the tap.
                download.id in retrying -> saved?.let { downloader.savedStatus(it) as? DownloadStatus.Running } ?: DownloadStatus.Running()
                saved != null -> downloader.savedStatus(saved)
                else -> byDownloadId[download.downloadId] ?: DownloadStatus.Gone
            }
        }
    }

    /**
     * Tries a failed download of [profile] again (SPEC, "Browsing features"): fetches its file
     * again in the Profile's store, going on where it stopped when the site allows that, and
     * writes it into the same file. A file a page made, or one the site doesn't send again, opens
     * its address in a new Tab instead, where the site can offer it anew, but only on the person's
     * own tap ([byTap]). A site that can't be reached opens nothing: the file stays failed, and
     * goes on once the device is online again ([networkReturned]).
     */
    fun retryDownload(profile: Profile, download: Download, byTap: Boolean = true) {
        // A second tap while the file is fetched again would write it twice.
        if (!retrying.add(download.id)) return
        // A tap gives the file its few tries by itself again.
        if (byTap) autoResumes.remove(download.id)
        downloadsRetried++
        scope.launch {
            try {
                retry(profile, download, byTap)
            } finally {
                retrying -= download.id
            }
        }
    }

    /**
     * "Retry" on the notification of a failed download: the listed file at [fileUri] is tried
     * again in its own Profile, as from its row. Nothing happens for a file no longer listed, or
     * one of a Profile whose lock is closed, whose notification offers no "Retry".
     */
    fun retrySaved(fileUri: String) {
        scope.launch {
            val (profileId, download) = downloadRepository.byFile(fileUri) ?: return@launch
            if (isLocked(profileId)) return@launch
            val profile = profileRepository.profiles.first().firstOrNull { it.id == profileId } ?: return@launch
            // The file is fetched only while its Profile shows ([retry]): the tap shows it.
            if (profile.id != this@BrowserState.profile) switchTo(profile)
            retryDownload(profile, download)
        }
    }

    /** Counts the calls of [retryDownload] that fetch again, the ones [networkReturned] makes too, so an open list asks where each download stands. */
    var downloadsRetried by mutableIntStateOf(0)
        private set

    /** The downloads being fetched again by [retryDownload], by list id; they count as running. */
    private val retrying = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()

    private suspend fun retry(profile: Profile, download: Download, byTap: Boolean) {
        val file = download.fileUri?.takeIf { download.webFile }
        // Fetched only while the Profile is shown, so no extension that doesn't work in it sees the request (SPEC, "Extensions").
        if (file != null) extensionGate.awaitServing(profile.id)
        val release = holdFile(profile.id)
        try {
            retryFetch(profile, download, file, byTap)
        } finally {
            release()
        }
    }

    private suspend fun retryFetch(profile: Profile, download: Download, file: String?, byTap: Boolean) {
        val refetch = file?.let { goOn(context, downloader, profile.id, download, it, isLocked(profile.id)) }
        // A Tab would show only the engine's error page, or open with no tap; another fetch has the file.
        if (refetch is Refetch.Got || refetch == Refetch.Unreached || refetch == Refetch.Taken || !byTap) return
        val id = tabRepository.openBehind(listFor(profile.id), download.url) ?: return
        openedBehind = SavedTab(id, profile.id, download.url, "", 0, selected = false)
    }

    /** Opens a finished download. False when no app can show it, or the file is gone. */
    fun openDownload(download: Download): Boolean = downloader.open(download)

    /** Pauses a running download. It keeps what it got, and "Resume" retries it from there. */
    fun pauseDownload(download: Download) {
        val saved = download.fileUri ?: return
        scope.launch(Dispatchers.IO) { downloader.pauseSaved(saved) }
    }

    /** Deletes [download]'s finished file and takes it off the list. False, with both kept, when the file couldn't be deleted. */
    suspend fun deleteDownload(download: Download): Boolean {
        val saved = download.fileUri ?: return false
        if (!withContext(Dispatchers.IO) { downloader.deleteSaved(saved) }) return false
        downloadRepository.remove(download)
        return true
    }

    /**
     * The device is online again, as Android says when a network becomes the default while the
     * window shows. The Active Profile's downloads that a broken connection stopped go on by
     * themselves, as in Chrome, each at most [MAX_AUTO_RESUMES] times while the app runs. A shown
     * page that failed for want of a connection loads again, as Chrome's does (SPEC, "Error
     * pages"). A page that failed while online, a name not found or a site that timed out, waits
     * for "Try again": the network coming back says nothing about it.
     */
    fun networkReturned(): Set<String> {
        active.value?.selected?.let { live[it.id]?.tab }?.takeIf { it.loadError == ErrorPages.Kind.Offline }?.reload()
        val profile = active.value?.profile ?: return emptySet()
        // With the window in the background, a Profile whose lock closed waits for its unlock.
        if (isLocked(profile.id)) return emptySet()
        val listed = downloads.value
        scope.launch {
            val broken = withContext(Dispatchers.IO) {
                listed.filter { download ->
                    download.webFile && download.id !in retrying &&
                        download.fileUri?.let(downloader::savedStatus).failure == Failure.Network
                }
            }
            // Asked again here: the window's callback and the background's may both have asked.
            broken.filter { it.id !in retrying && autoResumes.merge(it.id, 1, Int::plus)!! <= MAX_AUTO_RESUMES }.forEach { retryDownload(profile, it, byTap = false) }
        }
        return listed.mapNotNullTo(HashSet()) { it.fileUri }
    }

    /**
     * The network is back while downloads wait, with the window in front or not ([DownloadWaits]).
     * The window takes those of its Profile; the others go on without it.
     */
    private val onNetworkBack: (Set<String>) -> Set<String> = { waiting: Set<String> -> networkReturned() intersect waiting }.also { DownloadWaits.listen(it) }

    /** How often each download went on by itself, by list id ([networkReturned]). */
    private val autoResumes = java.util.concurrent.ConcurrentHashMap<Long, Int>()

    /**
     * Takes [download] off the list. One that is still running is stopped first; a finished file
     * stays on the device. Whether it is running is asked now, not taken from what the list last
     * showed, so a download never keeps running without a row.
     */
    fun removeDownload(download: Download) {
        scope.launch {
            val saved = download.fileUri
            withContext(Dispatchers.IO) {
                if (saved == null) {
                    val status = downloader.statuses(listOf(download.downloadId))[download.downloadId]
                    if (status is DownloadStatus.Running) downloader.cancel(download.downloadId)
                } else {
                    // One still being written stops; one left unfinished when the app ended goes too.
                    val status = downloader.savedStatus(saved)
                    if (status is DownloadStatus.Running || status is DownloadStatus.Failed) downloader.cancelSaved(saved)
                }
            }
            downloadRepository.remove(download)
        }
    }

    /** Ends the [linkOffer], whichever it is. */
    fun dismissIncomingLink() {
        linkOffer = null
        linkOfferSeen = false
    }

    /** The address [tab] shows now: the live page's, which can be newer than the saved one. */
    /** The address [tab] shows, without making it live, so a Tab behind a lock stays unloaded. */
    fun currentUrl(tab: SavedTab): String? = live[tab.id]?.tab?.url ?: tab.url

    /**
     * Saves the live Tabs' scroll positions, and that the Tab on screen was shown until now, in
     * case Android ends the app before another Tab takes its place. GeckoView writes cookies to
     * disk by itself.
     */
    fun flush() {
        shownId?.takeIf { !it.isPrivate }?.let { scope.launch { tabRepository.markShown(it) } }
        live.values.forEach(::saveScroll)
        live.values.forEach { backForward.keepNow(it.saved.id, it.tab.sessionState) }
    }

    /** [profile]'s live normal Tabs in this window. */
    private fun liveNormalTabs(profile: ProfileId): List<Tab> = live.values.filter { it.saved.profileId == profile && !it.saved.isPrivate }.map { it.tab }

    /**
     * Ends this window's live Tabs of [profile], which was deleted, the one on screen too: the
     * window shows nothing of the Profile any more ([active]), so none waits for a Tab to replace it.
     */
    private fun endAll(profile: ProfileId) {
        val ending = live.values.filter { it.saved.profileId == profile }.map { it.saved.id }
        ending.forEach { previews.remove(it); retired -= it; destroy(it) }
        if (shownId in ending) shownId = null
    }

    fun destroy() {
        DownloadWaits.stopListening(onNetworkBack)
        // Its "Undo" offers end with it: the other window's closes may trim their Tabs again.
        justClosed = emptyList()
        justMoved = null
        windows.closed(this)
        Extensions.windowClosed(this)
        extensionGate.close(gatedTabs)
        OpenWindows.stopListening(windowPagesLive)
        MemoryPressure.stopListening(memoryPressure)
        live.keys.toList().forEach(::destroy)
        // The other window's Private Tabs still use their stores.
        if (windows.all.isEmpty()) {
            heldStores.values.forEach(GeckoSession::close)
            heldStores.clear()
        }
    }

    /**
     * The window closed (SPEC, "Clear when Okapi closes"): the Tabs and windows of each Profile
     * with it on end now, and the Profile is cleared.
     */
    fun clearProfilesOnClose() {
        // Of the Profiles this window showed last, while another window stays (SPEC, "Two browser windows").
        val ids = windows.endingWith(this, profiles.value.filter { it.clearOnClose }.map { it.id })
        if (ids.isEmpty()) return
        live.values.filter { it.saved.profileId in ids && !it.saved.isPrivate }.map { it.saved.id }.forEach(::destroy)
        unloadedStates.entries.removeAll { (id, state) -> state.first in ids && !id.isPrivate }
        ids.forEach(previews::removeProfile)
        OpenWindows.close(ids)
        clearOnClose.clearSoon(ids)
    }

    /**
     * Closes every Profile's Private Tabs and discards their stores, when the person closes the
     * app's window. Android may keep the process for a while, and nothing private may be there
     * when the app opens again.
     */
    fun closeAllPrivateTabs() {
        // While another window stays, only the Profiles this one showed last, that the other doesn't show.
        val ending = windows.endingWith(this, profiles.value.map { it.id }).takeIf { windows.all.any { it !== this } }
        if (ending == null) previews.removePrivate() else previews.removePrivate(ending)
        (ending?.mapNotNull(privateTabs::closeAll) ?: privateTabs.closeAll()).forEach { session ->
            // Destroyed at once, even the one on screen: the window is going away.
            session.tabs.forEach { destroy(it.id) }
            discard(session)
        }
    }

    /** Destroys a closed Tab, or, if it's on screen, once another Tab replaces it. */
    private fun retire(id: TabId) {
        previews.remove(id)
        if (id == shownId) retired += id else destroy(id)
    }

    /** Frees [id]'s session, keeping it saved so it loads again when shown. */
    override fun unload(id: TabId) {
        val entry = live[id] ?: return
        if (id == shownId) shownUnloaded = true
        saveScroll(entry)
        val state = entry.tab.sessionState
        backForward.keepNow(id, state)
        destroy(id)
        state?.let { unloadedStates[id] = entry.saved.profileId to it }
    }

    /** Frees [id]'s session and forgets its pages: it closed, or it is being unloaded. */
    private fun destroy(id: TabId) {
        unloadedStates.remove(id)
        firstVisits.remove(id)
        val entry = live.remove(id) ?: return
        entry.saving?.cancel()
        entry.tab.destroy()
        emptyEndedStore(entry.tab.profile)
    }

    private fun saveScroll(entry: LiveTab) {
        val saved = entry.saved
        val scrollY = entry.tab.scrollY
        if (saved.isPrivate) {
            privateTabs.saveScroll(saved.profileId, saved.id, scrollY)
        } else {
            scope.launch { tabRepository.saveScroll(saved.id, scrollY) }
        }
    }

    companion object {
        private const val INCOMING_LINK_ATTEMPTS = 3

        /** At most this many apps' Tabs are remembered for their next link. */
        private const val MAX_APP_TABS = 16

        /** How often a Private Tab's download is checked, to tell the person once it is saved. */
        private const val SAVED_CHECK_MS = 250L

        /** How often one download goes on by itself once the device is online again. */
        const val MAX_AUTO_RESUMES = 3
        private const val PDF = "application/pdf"

        /** How long "Undo" for a closed Tab is offered. */
        internal const val UNDO_MS = 6_000
        private const val UNDO_SEVERAL_MS = 10_000
        private const val KEY_UNDO_CLOSED = "undo-closed"
        private const val KEY_UNDO_SHOWN = "undo-shown"
        private const val KEY_UNDO_UNTIL = "undo-until"
        private const val KEY_UNPINNED = "undo-unpinned"
        private const val KEY_DELETED_FOLDER = "undo-deleted-folder"
        private const val KEY_DELETED_BOOKMARKS = "undo-deleted-bookmarks"
        private const val KEY_UNPINNED_AS_PIN = "undo-unpinned-as-pin"
        private const val KEY_MOVED_FROM = "undo-moved-from"
        private const val KEY_MOVED_TO = "undo-moved-to"
        private const val KEY_MOVED_COUNT = "undo-moved-count"
        private const val KEY_MOVED_TABS = "undo-moved-tabs"
        private const val KEY_MOVED_CLOSED = "undo-moved-closed"
        private const val KEY_MOVED_BOOKMARKS = "undo-moved-bookmarks"

        /** In place of a row id that a moved Tab doesn't have: Room's ids start at 1. */
        private const val NO_ROW = 0L

        /** How long a tap on a service worker's notification waits for the worker to open its own page before opening the site's. */
        private const val WORKER_WINDOW_WAIT_MS = 1_500L
        private const val MAX_PAGE_SUGGESTIONS = 3
        const val COOKIE_BAR_AFTER_PAGES = 3
        private const val MAX_TAB_SUGGESTIONS = 2
        private const val MAX_SEARCH_SUGGESTIONS = 5
    }
}

/** A file Okapi tried to save for the Tab [tab]: its name, whether it was saved, and whether the device had no room for it. */
data class SavedFileNotice(val tab: TabId, val fileName: String, val saved: Boolean, val noRoom: Boolean = false)
