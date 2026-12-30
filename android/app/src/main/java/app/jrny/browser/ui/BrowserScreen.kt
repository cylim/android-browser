package app.jrny.browser.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.produceState
import app.jrny.browser.engine.ContentBlockerStart
import app.jrny.browser.engine.Extensions
import app.jrny.browser.engine.Engine
import app.jrny.browser.engine.EngineAge
import app.jrny.browser.engine.UpdateNotice
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import app.jrny.browser.BrowserState
import app.jrny.browser.BuildConfig
import app.jrny.browser.LinkOffer
import app.jrny.browser.address.AddressInput
import app.jrny.browser.shortcut.HomeShortcuts
import app.jrny.browser.library.ProfilePages
import app.jrny.browser.settings.Suggestion
import app.jrny.browser.settings.searches
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.site.SiteSetting
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.Lock
import app.jrny.browser.backup.ImportMode
import app.jrny.browser.download.DownloadStatus
import app.jrny.browser.LocalShortcutRequests
import app.jrny.browser.R
import app.jrny.browser.address.WebAddress
import androidx.compose.ui.res.stringResource
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.displayHost
import app.jrny.browser.ui.theme.ProfileTheme

/** The address field, placed by a layout with its own modifier and shape. */
typealias AddressFieldSlot = @Composable (Modifier, Shape) -> Unit

/** What [BrowserWindow] builds once and each layout places where it belongs. */
class WindowSlots(
    val addressField: AddressFieldSlot,
    /** The "More" button with the page menu. */
    val pageMenu: @Composable () -> Unit,
    /** The Incoming Link prompt, floating at the bottom of the page. Empty when there's nothing to offer. */
    val pagePrompt: @Composable () -> Unit,
    /** "Undo" for the Tab that just closed, the Pinned Tab just unpinned or the Folder just deleted, for the Tab Overview and an open panel, where the page's prompt doesn't show. Empty otherwise. */
    val undoPrompt: @Composable () -> Unit = {},
    /**
     * The open panel (history or bookmarks), which the layout shows in the page's place, or null.
     * The layout passes the space its list must keep clear at the bottom.
     */
    val panel: (@Composable (PaddingValues) -> Unit)? = null,
    /** What the address field offers for the text typed so far, or null when there is nothing. */
    val suggestions: (@Composable (Modifier) -> Unit)? = null,
    /**
     * "Paste and go", while nothing is typed and the clipboard holds text, or null. The bottom bar
     * shows it where suggestions go; the Sidebar shows it above the Tab list, which stays.
     */
    val pasteAndGo: (@Composable (Modifier) -> Unit)? = null,
    /**
     * The Start Page, while the Tab has no web page, or null. The layout draws it over the page,
     * under the prompts and suggestions. It passes the space the content must keep clear at the
     * bottom, and the system's insets the content must keep clear of, while the Start Page's
     * color runs under them.
     */
    val startPage: (@Composable (contentPadding: PaddingValues, contentInsets: WindowInsets) -> Unit)? = null,
    /**
     * Find in page while it is open, or null (SPEC, "Find in page"). The Bottom Bar shows it in
     * the address bar's place; the Sidebar layout across the top of the page.
     */
    val findBar: (@Composable (Modifier, Shape) -> Unit)? = null,
    /** The page's connection mark named with its site, for the Rail, which has no address field (SPEC, "Sidebar"). */
    val siteMark: @Composable () -> Unit = {},
)

/**
 * The browser: the Active Profile's selected Tab in [BrowserWindow], and the Profile editor when
 * it's open. Switching Profiles or Tabs shows the other Tab, which keeps its page while it's live.
 */
@Composable
fun BrowserScreen(browser: BrowserState, onSetDefaultBrowser: (() -> Unit)? = null) {
    val all by browser.profiles.collectAsState()
    val active by browser.active.collectAsState()
    val pending by browser.pendingDeletionCount.collectAsState()
    val current = active ?: return
    val profile = current.profile
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    // What the editor is open for: NEW_PROFILE_DRAFT creates a Profile, a Profile's id changes
    // it. Only the id is kept when Android rebuilds the window, and only for an unlocked Profile.
    val unlockedOnly = androidx.compose.runtime.saveable.Saver<String?, String>(
        save = { id -> id?.takeIf { it == NEW_PROFILE_DRAFT || all.none { p -> p.id.value == it && p.locked } } },
        restore = { it },
    )
    var editingId by rememberSaveable(stateSaver = unlockedOnly) { mutableStateOf(null) }
    val editing = editingId?.let { id -> if (id == NEW_PROFILE_DRAFT) EditorTarget(null) else all.firstOrNull { it.id.value == id }?.let(::EditorTarget) }
    val elsewhere = browser.otherWindowProfile
    val view = androidx.compose.ui.platform.LocalView.current
    // A window of its own for another Profile, where Android puts it beside this one (SPEC, "Two browser windows").
    val roomForTwo = app.jrny.browser.window.roomForSecondWindow(
        androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp,
        (context as? android.app.Activity)?.isInMultiWindowMode == true,
        android.os.Build.VERSION.SDK_INT,
    )
    val openInWindow: ((Profile) -> Unit)? = if (app.jrny.browser.window.NoSecondWindow.of(browser.liveTabLimit, roomForTwo, elsewhere != null) == null) {
        { other ->
            browser.openInNewWindow(other)
            @Suppress("DEPRECATION")
            view.announceForAccessibility(resources.getString(R.string.opened_in_other_window))
        }
    } else {
        null
    }
    val profiles = ProfilesUi(all, profile, pending, browser::switchTo, edit = { editingId = it?.id?.value ?: NEW_PROFILE_DRAFT }, reorder = browser::reorderProfiles, elsewhere = elsewhere, elsewhereOnScreen = browser.otherWindowOnScreen, openInWindow = openInWindow)
    // Only the Active Profile's own bookmarks; none while they are still being read.
    val pinned = browser.pinned.collectAsState().value?.takeIf { it.first == profile.id }?.second.orEmpty()
    val startPagePages by browser.startPagePages.collectAsState()
    val tabs = TabsUi(
        all = current.tabs,
        selected = current.selected,
        select = { browser.selectTab(profile, it) },
        switchTo = { browser.switchToTab(profile, current.selected, it) },
        close = browser::closeTab,
        reorder = { browser.reorderTabs(profile, it) },
        inactiveTabs = browser.settings.collectAsState().value.inactiveTabs,
        grid = browser.settings.collectAsState().value.tabGrid,
        setGrid = { on -> browser.updateSettings { it.copy(tabGrid = on) } },
        sidebarCollapsed = browser.settings.collectAsState().value.sidebarCollapsed,
        setSidebarCollapsed = { on -> browser.updateSettings { it.copy(sidebarCollapsed = on) } },
        preview = browser.previews::of,
        keepPreview = browser::keepPreview,
        closeInactive = browser::closeTabs,
        closeAll = browser::closeAllTabs,
        open = { browser.openTab(profile) },
        openPrivate = { browser.openPrivateTab(profile) },
        move = { browser.moveTab(current.selected, it) },
        moveTabs = browser::moveTabs,
        otherWindow = all.firstOrNull { it.id == elsewhere },
        moveToOtherWindow = browser::moveToOtherWindow,
        pinTabs = browser::pinTabs,
        openIn = { browser.openInProfile(current.selected, it) },
        linkOffer = browser.linkOffer?.takeIf { it.tab == current.selected.id },
        dismissIncomingLink = browser::dismissIncomingLink,
        addressLoaded = { browser.addressLoaded(current.selected, it) },
        withoutTracking = browser::withoutTracking,
        acceptRuleOffer = browser::acceptRuleOffer,
        recording = browser::recordingIn,
        pins = PinsUi(
            items = pinned,
            open = { browser.openPinned(profile, it) },
            pin = browser::pinTab,
            unpin = { browser.deleteBookmark(it, asPin = true) },
            reset = { bookmark ->
                current.tabs.firstOrNull { it.bookmarkId == bookmark.id }?.let { open ->
                    browser.tabFor(open).load(bookmark.url)
                    browser.selectTab(profile, open.id)
                }
            },
            rename = browser::renameBookmark,
            setAddress = browser::setBookmarkAddress,
            move = browser::moveBookmark,
            addFolder = { name, first -> browser.addFolder(profile, name, first) },
            renameFolder = browser::renameFolder,
            setCollapsed = browser::setFolderCollapsed,
            setFolderColor = browser::setFolderColor,
            deleteFolder = browser::deleteFolder,
            reorder = { browser.reorderPinned(profile, it) },
            openHere = { browser.openPinnedHere(profile, current.selected, it) },
            moveTab = browser::moveTabToFolder,
            addFolderWithTabs = { name, tabs -> browser.addFolderWithTabs(profile, name, tabs) },
            addFolderIn = { name, parent -> browser.addFolder(profile, name, parent = parent) },
            moveFolder = browser::moveFolder,
        ),
    )

    val askNotifications = rememberNotificationAsk()
    // What an action of the page menu just did, told over the page.
    var note by remember { mutableStateOf<PageNote?>(null) }
    // A newer action's "Undo" replaces a bookmark's: one "Undo" at a time.
    LaunchedEffect(browser.justClosed, browser.justMoved, browser.justUnpinned, browser.justDeletedFolder, browser.justDeletedBookmarks) {
        if (note is PageNote.Bookmarked && (browser.justClosed.isNotEmpty() || browser.justMoved != null || browser.justUnpinned != null || browser.justDeletedFolder != null || browser.justDeletedBookmarks.isNotEmpty())) note = null
    }
    val visits by browser.visits.collectAsState()
    val bookmarks by browser.bookmarks.collectAsState()
    val downloads by browser.downloads.collectAsState()
    val library = LibraryUi(
        visits = visits,
        history = browser::history,
        bookmarks = bookmarks,
        toggleBookmark = { url, title ->
            val adding = bookmarks.none { it.url == url }
            browser.toggleBookmark(current.selected, url, title)
            // A Private Tab's page is bookmarked without its Tab pinned.
            note = if (adding && !current.selected.isPrivate) PageNote.Bookmarked(url, title) else null
            // One "Undo" at a time, for the newest action.
            if (note != null) browser.endUndo()
        },
        deleteBookmark = browser::deleteBookmark,
        deleteBookmarks = browser::deleteBookmarks,
        deleteVisits = browser::deleteVisits,
        deletePage = browser::deletePage,
        deleteSite = browser::deleteSite,
        clearHistory = { browser.clearHistory(profile, it) },
        downloads = downloads,
        startDownload = {
            askNotifications()
            browser.saveDownload(current.selected, browser.tabFor(current.selected), it)
        },
        downloadStatuses = browser::downloadStatuses,
        openDownload = browser::openDownload,
        removeDownload = browser::removeDownload,
        retryDownload = { browser.retryDownload(profile, it) },
        downloadsRetried = browser.downloadsRetried,
        pauseDownload = browser::pauseDownload,
        deleteDownload = browser::deleteDownload,
        // Only the Active Profile's own list; none while it is still being read.
        recentlyClosed = browser.recentlyClosed.collectAsState().value?.takeIf { it.first == profile.id }?.second.orEmpty(),
        reopenClosed = browser::reopenClosed,
        otherTabs = browser.sync.otherTabs.collectAsState().value[profile.id].orEmpty(),
        readingList = browser.readingList.collectAsState().value,
        toggleReading = { url, title -> browser.toggleReading(current.selected, url, title) },
        openedReading = browser::openedReading,
        setRead = browser::setRead,
        deleteReading = browser::deleteReading,
        readingCopy = { url -> if (current.selected.isPrivate) null else browser.readingCopy(profile.id, url) },
        savedPage = { url -> if (current.selected.isPrivate) null else browser.savedPage(profile.id, url) },
        savePage = {
            browser.savePage(current.selected) { saved ->
                note = if (saved) PageNote.PageSaved else PageNote.PageNotSaved
            }
        },
        pageActions = browser.pageActions(current.selected, profile),
    )

    val appSettings by browser.settings.collectAsState()
    // A lock that is on asks the person before what would show or remove what it keeps (SPEC, "Locks").
    val authenticator = rememberAuthenticator()
    val unlockTitle = stringResource(R.string.unlock_title)
    fun guarded(locks: Set<Lock>, action: () -> Unit) {
        if (locks.isEmpty()) {
            action()
        } else {
            authenticator.ask(unlockTitle) {
                browser.unlock(locks)
                action()
            }
        }
    }
    val backup = BackupUi(
        step = browser.backupStep,
        export = { target, password, history -> guarded(browser.locksBeforeBackup()) { browser.exportBackup(target, password, history) } },
        open = browser::openBackup,
        unlock = browser::unlockBackup,
        import = { mode, allows ->
            val locks = if (mode == ImportMode.Replace) browser.locksBeforeBackup() else emptySet()
            guarded(locks) { browser.importBackup(mode, allows) }
        },
        dismiss = browser::dismissBackup,
        here = appSettings,
        // The Active Profile's bookmarks, only once its lock is open (SPEC, "Bookmark files").
        exportBookmarks = { target -> guarded(browser.locksBefore(profile)) { browser.exportBookmarks(profile, target) } },
        openBookmarks = { source -> guarded(browser.locksBefore(profile)) { browser.openBookmarks(profile, source) } },
        importBookmarks = { inFolder -> guarded(browser.locksBefore(profile)) { browser.importBookmarks(inFolder) } },
        undoBookmarks = { guarded(browser.locksBeforeBookmarkUndo()) { browser.undoBookmarkImport() } },
    )
    // Okapi's installer of its own new versions, in the GitHub build only (ADR 0020).
    val selfUpdate = browser.updater?.let { updater ->
        val asset = browser.newerAsset.collectAsState().value
        SelfUpdateUi(
            state = browser.updateState.collectAsState().value,
            managedBy = updater.managedBy,
            canDownload = appSettings.installUpdates && updater.managedBy == null && asset != null,
            size = asset?.size ?: 0,
            download = browser::downloadUpdate,
            cancel = updater::cancel,
            install = updater::install,
            mayInstallApps = updater::mayInstallApps,
        )
    }
    val settings = SettingsUi(
        appSettings,
        browser::updateSettings,
        pending,
        BuildConfig.VERSION_NAME,
        clearBrowsingData = { chosen, range -> browser.clearBrowsingData(profile, chosen, range) },
        backup = backup,
        lockPrivateTabs = { on -> guarded(if (on) emptySet() else browser.locksBeforePrivateLockOff()) { browser.setLockPrivateTabs(on) } },
        canLock = authenticator.available,
        setExtensionProfiles = browser::setExtensionProfiles,
        pushDistributors = browser::pushDistributors,
        profiles = all,
        setPush = browser::setPush,
        sync = SyncUi(
            status = browser.sync.status.collectAsState().value,
            config = browser.sync.config,
            start = browser::startSync,
            syncNow = browser.sync::syncSoon,
            setHistory = browser::setSyncHistory,
            setPassphrase = browser::setSyncPassphrase,
            setFolder = browser::setSyncFolder,
            stop = browser::stopSync,
            devices = browser.sync.devices.collectAsState().value,
            remove = browser::removeSyncDevice,
            setSites = { on -> browser.changeSync { setSites(on) } },
            setRules = { on -> browser.changeSync { setRules(on) } },
            offers = browser.sync.offers.collectAsState().value,
            addOffers = { browser.changeSync { addOffers() } },
            declineOffers = { browser.changeSync { declineOffers() } },
        ),
        countOldTabs = browser::oldTabCount,
        safeBrowsingStale = { app.jrny.browser.engine.SafeBrowsingLists.stale(context) },
        updateNotice = browser.updateNotice.collectAsState().value,
        releaseCheckedAt = browser.releaseCheckedAt.collectAsState().value,
        siteSearch = browser.siteSearch(current.selected),
        cookieOffer = if (browser.cookieOfferDue) browser::answerCookieOffer else null,
        updateOffer = if (browser.updateOfferDue(browser.cookieOfferDue) && !appSettings.checkForUpdates) browser::answerUpdateOffer else null,
        updateOfferInstall = browser.answerUpdateOfferInstall,
        selfUpdate = selfUpdate,
    )

    val rules by browser.siteRules.collectAsState()
    val wrappers by browser.linkWrappers.collectAsState()
    val siteRules = SiteRulesUi(
        rules,
        browser::saveSiteRule,
        browser::deleteSiteRule,
        wrappers,
        browser::saveLinkWrapper,
        browser::deleteLinkWrapper,
        browser::useDefaultLinkWrappers,
        locked = browser.locksBefore(all).map { it.id }.toSet(),
        unlock = { then -> guarded(browser.locksBefore(all), then) },
        restore = browser::restoreSiteRule,
    )

    val links = LinksUi(
        openInNewTab = { browser.openInNewTab(current.selected, it) },
        openInPrivateTab = { browser.openInPrivateTab(profile, it) },
        openInProfile = browser::openLinkInProfile,
        fetchImage = { browser.fetchImage(browser.tabFor(current.selected), it) },
        openedBehind = browser.openedBehind?.takeIf { it.profileId == profile.id },
        dismissOpenedBehind = browser::dismissOpenedBehind,
        // Only in the Tab the file came from.
        pageFileSaved = browser.pageFileSaved?.takeIf { it.tab == current.selected.id }?.let { it.fileName to it.saved },
        dismissPageFileSaved = browser::dismissPageFileSaved,
        update = browser.updateBar.collectAsState().value,
        dismissUpdate = browser::dismissUpdateBar,
        cookieOffer = if (browser.cookieBarDue) browser::answerCookieOffer else null,
        updateOffer = if (browser.updateBarDue(browser.cookieOfferDue) && !appSettings.checkForUpdates) browser::answerUpdateOffer else null,
        updateOfferInstall = browser.answerUpdateOfferInstall,
        selfUpdate = selfUpdate,
        signInNotice = browser.signInNotice,
        signedInWithoutManager = browser::signedInWithoutManager,
        dismissSignInNotice = browser::dismissSignInNotice,
        setDesktopSite = { on -> browser.setDesktopSite(current.selected, browser.tabFor(current.selected), on) },
        setZoom = { percent -> browser.setZoom(current.selected, browser.tabFor(current.selected), percent) },
        allowPopups = { browser.allowPopups(current.selected, browser.tabFor(current.selected)) },
        addToHomeScreen = if (current.selected.isPrivate || !HomeShortcuts.supported(LocalContext.current)) {
            null
        } else {
            { name -> browser.addToHomeScreen(current.selected, browser.tabFor(current.selected), profile, name) }
        },
        savePdf = { browser.savePageAsPdf(current.selected, browser.tabFor(current.selected)) },
        sendToDevice = browser.sync.devices.collectAsState().value.takeUnless { current.selected.isPrivate || profile.locked || profile.clearOnClose }.orEmpty(),
        send = { device, sent -> browser.sendToDevice(current.selected, browser.tabFor(current.selected), device, sent) },
        justClosed = browser.justClosed.filter { it.profileId == profile.id },
        undoClose = browser::undoClose,
        dismissJustClosed = browser::dismissJustClosed,
        justUnpinned = browser.justUnpinned?.row?.takeIf { ProfileId(it.profileId.toString()) == profile.id }?.let { it.title.ifBlank { displayHost(it.url) } },
        unpinnedAsPin = browser.justUnpinnedAsPin,
        undoUnpin = browser::undoUnpin,
        dismissJustUnpinned = browser::dismissJustUnpinned,
        justDeletedFolder = browser.justDeletedFolder?.row?.takeIf { ProfileId(it.profileId.toString()) == profile.id }?.name,
        undoDeleteFolder = browser::undoDeleteFolder,
        justDeletedBookmarks = browser.justDeletedBookmarks.count { ProfileId(it.row.profileId.toString()) == profile.id },
        undoDeleteBookmarks = browser::undoDeleteBookmarks,
        justMoved = browser.justMoved?.takeIf { it.to.id == profile.id }?.let { it.count to it.to.name },
        undoMove = browser::undoMove,
        dismissJustMoved = browser::dismissJustMoved,
        undoShown = browser::undoShown,
        note = note,
        showNote = { note = it },
        dismissNote = { note = null },
        undoBookmark = { browser.undoBookmarked(current.selected, it.url) },
    )

    val sitesOfProfile by browser.siteSettings.collectAsState()
    val siteSettings = SiteSettingsUi(
        // Only the Active Profile's own list; none while it is still being read.
        sites = sitesOfProfile?.takeIf { it.first == profile.id }?.second.orEmpty(),
        set = { origin, setting, enabled -> browser.setSiteSetting(profile, origin, setting, enabled) },
        reset = { origin, setting -> browser.resetSiteSetting(profile, origin, setting) },
        resetAll = { browser.resetAllSiteSettings(profile) },
        resetZoom = { origin -> browser.resetZoom(profile, origin) },
        rememberPermission = { origin, settings, allowed -> browser.rememberPermission(current.selected, origin, settings, allowed) },
        autoplay = appSettings.autoplay,
        hideCookieNotices = appSettings.hideCookieNotices,
        darkenPages = appSettings.darkenPages,
        sitesWithData = { then -> browser.sitesWithData(profile, then) },
        clearSiteData = { site, then -> browser.clearSiteData(profile, site, then) },
    )

    // A web page that an extension opens, or that its pages link to, opens in a new Tab of the Active Profile, a Private Tab while one shows.
    // The window with the focus, of two (SPEC, "Two browser windows").
    SideEffect { if (browser.hasFocus) Extensions.openWeb = { url, private -> browser.openFromExtension(profile, url, private) } }

    @Composable
    fun Editor() = editing?.let { target ->
        val existing = target.profile
        ProfileEditorDialog(
            profile = existing,
            canDelete = all.size > 1,
            onSave = { name, look, switches ->
                if (existing == null) {
                    browser.create(name, look, switches.locked, switches.clearOnClose)
                } else {
                    browser.update(
                        existing.copy(name = name, color = look.color, icon = look.icon, emoji = look.emoji, tint = look.tint, locked = switches.locked, clearOnClose = switches.clearOnClose),
                    )
                }
                editingId = null
            },
            onDelete = {
                existing?.let { guarded(browser.locksBefore(it)) { browser.delete(it) } }
                editingId = null
            },
            onDismiss = { editingId = null },
            canLock = authenticator.available,
            unlockFirst = { then -> guarded(existing?.let(browser::locksBefore).orEmpty(), then) },
        )
    }

    HiddenFromRecents(profile.locked)
    // While locked, nothing of the Profile is drawn, and its Tab isn't made live: a link that
    // opened in it waits for the unlock.
    val covering = browser.covering(current)
    if (covering.isNotEmpty()) {
        ProfileTheme(profile.color.color) {
            LockedScreen(
                covering,
                profiles,
                onUnlock = { guarded(covering) {} },
                onLeavePrivate = { browser.leavePrivateTabs(profile) },
            )
            Editor()
        }
        return
    }

    val selected = current.selected.id
    // Read again when the window returns after its shown Tab unloaded for another window's extensions.
    val reloads = browser.shownReloads
    val tab = browser.tabFor(current.selected)
    LaunchedEffect(selected, reloads) { browser.shown(selected) }
    // The Active Profile's site icons. Made anew when one is saved, so the Tab list looks again.
    val iconVersion by browser.siteIcons.version.collectAsState()
    val siteIcons = remember(profile.id, iconVersion) {
        SiteIconSource(
            cached = { browser.siteIcons.cached(profile.id, it)?.asImageBitmap() },
            load = { browser.siteIcons.load(profile.id, it)?.asImageBitmap() },
        )
    }
    // The browser wears the Active Profile's color: its accents here, its tint in the layouts.
    CompositionLocalProvider(LocalSiteIcons provides siteIcons, LocalPrivatePasswordFill provides appSettings.privatePasswordFill, LocalSiteSettings provides siteSettings) {
    ProfileTheme(profile.color.color) {
        PrivateTextInput(current.selected.isPrivate) {
        BrowserWindow(
            tab,
            tabs,
            profiles,
            library,
            onSetDefaultBrowser,
            settings,
            suggest = { text, shown -> browser.suggest(current.selected, text, shown) },
            visitedSite = { browser.visitedSite(current.selected, it) },
            forgetPage = { browser.forgetPage(current.selected, it) },
            siteRules = siteRules,
            startPagePages = startPagePages,
            siteSettings = siteSettings,
            links = links,
            window = browser,
            focused = browser.hasFocus,
        )
        }
        // Outside the Settings panel: replacing every Profile can take the window elsewhere.
        BackupStepDialog(backup)

        Editor()
    }
    }
}

private class EditorTarget(val profile: Profile?)

/**
 * The browser window for [tab]. It shows the Sidebar layout in windows at least 840dp wide and the
 * Bottom Bar layout otherwise, and switches live when the window resizes (rotation, split screen,
 * folding). The Tab and its page survive the switch.
 */
@Composable
fun BrowserWindow(
    tab: Tab,
    tabs: TabsUi,
    profiles: ProfilesUi,
    library: LibraryUi = LibraryUi(),
    onSetDefaultBrowser: (() -> Unit)? = null,
    settings: SettingsUi = SettingsUi(),
    /**
     * What to offer for the text typed in the address field so far. What is known without the
     * search engine goes to the second argument first.
     */
    suggest: suspend (String, (List<Suggestion>) -> Unit) -> List<Suggestion> = { _, _ -> emptyList() },
    /** Whether the Profile has visited a site such as `http://node.js`, which Go then opens instead of searching for. */
    visitedSite: suspend (String) -> Boolean = { false },
    /** Removes every visit to a page from the Profile's history. */
    forgetPage: (String) -> Unit = {},
    siteRules: SiteRulesUi = SiteRulesUi(),
    /**
     * The Pinned Tabs and history the Start Page shows, with the Profile they belong to, or null
     * until they have loaded. The Start Page shows them only once they are the Active Profile's.
     */
    startPagePages: ProfilePages? = ProfilePages(profiles.active.id, tabs.pins.items, library.visits),
    siteSettings: SiteSettingsUi = SiteSettingsUi(),
    links: LinksUi = LinksUi(),
    /** Which of two browser windows this is, for the extensions' popup and pages, which show in one (SPEC, "Two browser windows"). */
    window: Any? = null,
    /** False while the other browser window has the focus: then this page isn't the extensions' "active tab". */
    focused: Boolean = true,
) {
    // Back closes Reader view, then goes back in the page's history. Past a new window's first
    // page, it closes the window's Tab, and its opener shows again.
    BackHandler(enabled = tab.reader != null || tab.canGoBack || tab.isWindow) {
        if (tab.reader != null || tab.canGoBack) tab.goBack() else tab.closeWindow()
    }
    // Find in page closes before anything else on the page.
    BackHandler(enabled = tab.findInPage.state != null) { tab.findInPage.close() }
    // Install on the update bar, whose dialog outlives the bar it dismisses (ADR 0020).
    val installUpdate = rememberInstaller(links.selfUpdate)
    // The person's own choice is kept for the next start; opening it for an edit isn't.
    var sidebarCollapsed by rememberSaveable { mutableStateOf(tabs.sidebarCollapsed) }
    // The Profile picker for Move or Open in Profile, opened from the page menu or the Incoming
    // Link prompt. It belongs to the Tab it was opened for: if another Tab is shown meanwhile
    // (an Incoming Link, say), it closes, so a choice never moves a Tab the person didn't mean.
    var pick by remember(tabs.selected.id) { mutableStateOf<ProfilePick?>(null) }
    // A link from the link menu, while the person chooses a Profile to open it in.
    var linkToPick by remember(tabs.selected.id) { mutableStateOf<String?>(null) }
    // Fetching an image for Copy or Share outlives the menu it was chosen in.
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // The history or bookmarks, shown in the page's place. Back closes it before anything else.
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    // The extension the Extension panel shows, and where Back leads from the list of them:
    // Settings when it was opened there, else the page.
    var extensionId by rememberSaveable { mutableStateOf<String?>(null) }
    var extensionsBack by rememberSaveable { mutableStateOf<Panel?>(null) }
    // The site Site settings opened at, from the page's connection sheet.
    var siteSettingsAt by remember { mutableStateOf<SiteOrigin?>(null) }
    // The file whose download just started, named over the page with a way to the Downloads list.
    var downloading by remember(tab) { mutableStateOf<StartedDownload?>(null) }
    // Translate page's dialog is open for the shown Tab (SPEC, "Translate pages").
    var askTranslate by remember(tab) { mutableStateOf(false) }
    var namingShortcut by remember(tab) { mutableStateOf(false) }
    var sendingToDevice by remember(tab) { mutableStateOf(false) }
    // The site just allowed notifications that push doesn't reach, for the note that offers to turn it on.
    var pushHint by remember(tab) { mutableStateOf<String?>(null) }
    var choosingPush by remember { mutableStateOf(false) }
    // The site the person turned push on for from the note, kept in memory while they get a
    // distributor app, so the Push dialog opens again with it once they come back.
    var pushFor by remember { mutableStateOf<String?>(null) }
    var awaitingDistributor by remember { mutableStateOf(false) }
    LifecycleResumeEffect(awaitingDistributor) {
        if (awaitingDistributor && settings.settings.pushDistributor == null && settings.pushDistributors().isNotEmpty()) {
            awaitingDistributor = false
            choosingPush = true
        }
        onPauseOrDispose {}
    }
    // The engine's offer to translate the page, or what its translation is doing.
    val translation = tab.translation
    val translationStatus = translation.status
    val translating = translationStatus?.translation
    val translationPrompt: (@Composable () -> Unit)? = when {
        translating != null && !translation.noteClosed -> {
            {
                TranslatedPrompt(
                    translating.first,
                    translating.second,
                    done = translationStatus.translated,
                    failed = translationStatus.failed,
                    onShowOriginal = translation::showOriginal,
                    onDismiss = translation::closeNote,
                )
            }
        }
        translation.offered && translating == null && translationStatus?.foreign == true -> {
            {
                TranslateOfferPrompt(
                    translationStatus.page!!,
                    onTranslate = {
                        translation.dismissOffer()
                        scope.launch { translateOrAsk(translation, translationStatus.page, translationStatus.person!!) { askTranslate = true } }
                    },
                    onDismiss = translation::dismissOffer,
                )
            }
        }
        else -> null
    }
    // The Site Rules and Site settings are reached from the settings, and Back leads there again.
    val panelBack = rememberPredictiveBack(enabled = panel != null) {
        panel = when (panel) {
            Panel.SiteRules, Panel.SiteSettings, Panel.Translations -> Panel.Settings
            Panel.LinkWrappers -> Panel.SiteRules
            Panel.Extension -> Panel.Extensions
            Panel.Extensions -> extensionsBack
            else -> null
        }
    }
    // Extensions' own pages lie over any panel, and Back closes them first.
    BackHandler(enabled = Extensions.pages.isNotEmpty() && Extensions.shownIn(window), onBack = Extensions::closePage)
    // Extensions' popups and their "active tab" are the page's that shows.
    val engine = Engine.runtime(context).webExtensionController
    DisposableEffect(tab.session, tab.opening, focused) {
        // A new window's session isn't open yet. Of two browser windows, only the focused one's page.
        val session = tab.session.takeIf { !tab.opening && focused }
        session?.let { engine.setTabActive(it, true) }
        onDispose { session?.let { engine.setTabActive(it, false) } }
    }
    // A link from another app shows at once, with its Move offer, not behind an open panel.
    LaunchedEffect(tabs.incomingLink) {
        if (tabs.incomingLink) {
            panel = null
            Extensions.closePopup()
            Extensions.closePages()
        }
    }
    HideStatusBar(fullscreen = tab.fullscreen != null)
    // One address field that moves between the layouts, and its draft kept here, so a
    // half-typed address survives a resize across 840dp.
    val draft = remember(tab) { AddressDraft() }
    val private = tabs.selected.isPrivate
    // A sign-in the page sent, which nothing saves when Android has no password manager: said once (SPEC, "Browsing features").
    val signedIn = tab.signedIn
    LaunchedEffect(tab, signedIn) {
        if (signedIn && tab.takeSignIn() && !private && passwordManager(context) == null) links.signedInWithoutManager()
    }
    val searches = settings.settings.searches
    // Read when the Tab first shows: a Tab opened at a link is no empty Tab, even while its page waits to start.
    val linked = tabs.selected.url != null
    val movableAddressField = remember(tab, private, searches) {
        movableContentOf { modifier: Modifier, shape: Shape, layout: BrowserLayout ->
            AddressField(
                tab, draft, modifier, shape, layout, private, searches, linked,
                // A Private Tab remembers nothing for its sites (SPEC, "Private Tabs").
                onSiteSettings = if (private) null else ({
                    siteSettingsAt = SiteOrigin.of(tab.url)
                    panel = Panel.SiteSettings
                }),
                visitedSite = visitedSite,
                // A bar, not a toast, which Android cuts to two lines.
                onNotWebAddress = { links.showNote(PageNote.NotWebAddress) },
            )
        }
    }

    // Suggestions for what is typed, asked for a moment after the last keystroke. Just focusing
    // the field, which selects the page's own address, asks for nothing.
    var suggestions by remember(tab) { mutableStateOf(emptyList<Suggestion>()) }
    // What was typed, without the inline completion, and what was typed before it.
    val typed = draft.value?.let(InlineCompletion::typed)
    val typedBefore = remember(tab) { arrayOf("") }
    LaunchedEffect(tab, typed) {
        val text = typed?.trim().orEmpty()
        // Typed on, not cut back as backspace does: only then is the text completed.
        val grew = typed != null && !typedBefore[0].startsWith(typed)
        typedBefore[0] = typed.orEmpty()
        if (text.isEmpty() || text == tab.url) {
            suggestions = emptyList()
        } else {
            delay(SUGGESTION_DELAY_MS)
            // The pages show, and complete the text, before the search engine answers. Its
            // searches join them after the pages, so no row moves.
            var first: List<Suggestion>? = null
            val show: (List<Suggestion>) -> Unit = { offered ->
                // A page forgotten while the engine was asked stays gone.
                suggestions = first?.let { shown -> offered.filter { it in suggestions || it !in shown } } ?: offered
                // The best page's site completes the text, while the field still holds what was
                // asked about. Never in a Private Tab, which draws on no history.
                if (first == null) {
                    first = offered
                    draft.value?.takeIf { !private && InlineCompletion.typed(it) == typed }?.let { current ->
                        draft.value = InlineCompletion.complete(current, grew, offered.mapNotNull { it.url })
                    }
                }
            }
            show(suggest(text, show))
        }
    }
    // "Paste and go" while nothing is typed yet, never in a Private Tab (SPEC, "Browsing features").
    val pasteOffered = !private && rememberCopiedTextOffered()
    val focusManager = LocalFocusManager.current
    val load: (String?) -> Unit = { address ->
        if (address != null) {
            tab.load(address)
            tabs.addressLoaded(address)
            draft.value = null
            suggestions = emptyList()
            // As after Go: the page takes the focus, and the keyboard closes.
            focusManager.clearFocus(force = true)
            focusPage(tab)
        }
    }
    val openSuggestion: (Suggestion) -> Unit = { suggestion ->
        val open = suggestion.tab
        val engine = suggestion.engine
        when {
            open != null -> {
                draft.value = null
                suggestions = emptyList()
                focusManager.clearFocus(force = true)
                tabs.switchTo(open)
            }
            suggestion.url != null -> load(suggestion.url)
            engine != null -> load(searches.searchWith(engine, suggestion.text))
            // A suggested search goes to the chosen engine, whatever word it starts with.
            else -> load(AddressInput.toAddress(suggestion.text, searches.chosen.searchTemplate))
        }
    }
    // The end button of a suggestion: its address, or its search, to go on typing. A search
    // named by its engine's keyword keeps the keyword.
    val fillIn: (Suggestion) -> Unit = { suggestion ->
        val text = suggestion.url ?: (listOfNotNull(suggestion.engine?.keyword, suggestion.text).joinToString(" ") + " ")
        draft.value = TextFieldValue(text, TextRange(text.length))
    }
    val forget: ((Suggestion) -> Unit)? = if (private) {
        null
    } else {
        { suggestion ->
            suggestion.url?.let(forgetPage)
            suggestions = suggestions - suggestion
        }
    }
    EndSignInNoticeOnNextPage(tab, links.signInNotice && !private, links.dismissSignInNotice)
    // While a search is typed with no keyword, the other engines are offered for it, this once.
    val searchedFor = typed?.trim()?.takeIf { it.isNotEmpty() && it != tab.url && searches.keyworded(it) == null && (AddressInput.isSearch(it) || AddressInput.searchedSite(it) != null) }
    val otherEngines = if (searchedFor != null) searches.all.filter { it.key != searches.chosen.key } else emptyList()
    // Leaving the Start Page gives up an address being typed, and the keyboard closes.
    val leaveStartPage = {
        draft.value = null
        suggestions = emptyList()
        focusManager.clearFocus(force = true)
    }
    // Ctrl+H, Ctrl+J and Ctrl+Shift+O open their panel (SPEC, "Keyboard shortcuts").
    val requests = LocalShortcutRequests.current
    val requested = requests.panel.value
    LaunchedEffect(requested) {
        if (requested != null) {
            leaveStartPage()
            panel = requested
            requests.panel.value = null
        }
    }
    // What a Private Tab shows can't be captured (SPEC, "Private Tabs").
    SecureWindow(private)

    // One line a row or two, as the settings say, for every Tab list in the window.
    CompositionLocalProvider(
        // A locked Profile's or a Private Tab's typing never outlives the window (SPEC, "Profiles").
        LocalKeepDrafts provides (!profiles.active.locked && !private),
        LocalCompactTabs provides settings.settings.compactTabs,
        LocalPullToRefresh provides settings.settings.pullToRefresh,
        LocalReaderStyle provides settings.settings.reader,
        LocalSetReaderStyle provides { style -> settings.update { it.copy(reader = style) } },
    ) {
    // Reader view takes a new style at once, as the person changes it (SPEC, "Reader view").
    val readerLook = readerLook()
    LaunchedEffect(tab.reader, readerLook) { tab.reader?.restyle(readerLook) }
    OfflineCopy(tab, library.readingCopy, library.savedPage)
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val layout = BrowserLayout.forWindowWidth(maxWidth.value)
            val addressField: AddressFieldSlot = { modifier, shape -> movableAddressField(modifier, shape, layout) }
            // Mid-edit when the window widens: open the Sidebar, which holds the address field,
            // even if it was collapsed to the Rail.
            LaunchedEffect(layout) {
                if (layout == BrowserLayout.Sidebar && draft.value != null) sidebarCollapsed = false
            }
            // A Bottom Bar at least this wide (a tablet in portrait) has room for the Forward
            // button. A narrower one keeps Forward in the page menu.
            val forwardInBar = maxWidth >= BOTTOM_BAR_FORWARD_MIN_WIDTH
            // It goes by itself after a while (BrowserState).
            val undoPrompt: @Composable () -> Unit = {
                val unpinned = links.justUnpinned
                val moved = links.justMoved
                val folder = links.justDeletedFolder
                val bookmarksDeleted = links.justDeletedBookmarks
                // Its time counts from when it is first on screen, which a Move into another
                // Profile's window can delay.
                LaunchedEffect(moved, unpinned, folder, bookmarksDeleted, links.justClosed) { links.undoShown() }
                if (moved != null) {
                    MovedPrompt(moved.first, moved.second, onUndo = links.undoMove, onDismiss = links.dismissJustMoved)
                } else if (unpinned != null) {
                    UnpinnedPrompt(unpinned, links.unpinnedAsPin, onUndo = links.undoUnpin, onDismiss = links.dismissJustUnpinned)
                } else if (folder != null) {
                    FolderDeletedPrompt(folder, onUndo = links.undoDeleteFolder, onDismiss = links.dismissJustUnpinned)
                } else if (bookmarksDeleted > 0) {
                    BookmarksDeletedPrompt(bookmarksDeleted, onUndo = links.undoDeleteBookmarks, onDismiss = links.dismissJustUnpinned)
                } else {
                    links.justClosed.takeIf { it.isNotEmpty() }?.let { JustClosedPrompt(it, onUndo = links.undoClose, onDismiss = links.dismissJustClosed) }
                }
            }
            val slots = WindowSlots(
                addressField = addressField,
                siteMark = {
                    val context = LocalContext.current
                    SiteSecurityButton(
                        tab.url, tab.security, private,
                        onSiteSettings = if (private) null else ({
                            siteSettingsAt = SiteOrigin.of(tab.url)
                            panel = Panel.SiteSettings
                        }),
                        onClearSiteData = {
                            tab.clearSiteData { cleared -> if (cleared) android.widget.Toast.makeText(context, R.string.site_data_cleared, android.widget.Toast.LENGTH_SHORT).show() }
                        },
                        named = true,
                        passwordField = tab.passwordField,
                        dangerous = tab.visitedDanger,
                    )
                },
                undoPrompt = undoPrompt,
                pageMenu = {
                    PageMenu(
                        tab,
                        tabs,
                        profiles,
                        library,
                        showForward = layout == BrowserLayout.BottomBar && !forwardInBar,
                        onPick = { pick = it },
                        onPanel = {
                            // A panel takes the page's place, so an address being typed is given up.
                            draft.value = null
                            focusManager.clearFocus(force = true)
                            // From the page menu, Back from the list of extensions goes back to the page.
                            if (it == Panel.Extensions) extensionsBack = null
                            panel = it
                        },
                        onSetDefaultBrowser = onSetDefaultBrowser,
                        onFind = {
                            draft.value = null
                            tab.findInPage.open()
                        },
                        onDesktopSite = links.setDesktopSite,
                        onZoom = links.setZoom,
                        onTranslate = { askTranslate = true },
                        onAddToHome = links.addToHomeScreen?.let { { namingShortcut = true } },
                        onSavePdf = links.savePdf,
                        onSendToDevice = if (links.sendToDevice.isNotEmpty()) ({ sendingToDevice = true }) else null,
                        onListen = if (private || profiles.active.locked) {
                            null
                        } else {
                            {
                                draft.value = null
                                tab.listen(readerLook, settings.settings.listenRate) { android.widget.Toast.makeText(context, R.string.reader_view_none, android.widget.Toast.LENGTH_LONG).show() }
                            }
                        },
                        extensions = Extensions.installed.filter { it.metaData.enabled }
                            .mapNotNull { extension -> Extensions.buttonFor(extension, tab.session)?.let { extension to it } },
                        onExtension = { Extensions.openPopup(it, tab.session) },
                        onHome = settings.settings.homepage?.let { home -> { load(home) } },
                    )
                },
                findBar = if (tab.findInPage.state != null) {
                    { modifier, shape -> FindBar(tab, shape, modifier) }
                } else {
                    null
                },
                pagePrompt = {
                    val started = downloading
                    val savedFile = links.pageFileSaved
                    // A file that couldn't be saved after all says so, in place of "Downloading". Read
                    // from the notice as it is, so the same file failing twice is told twice.
                    val failed = savedFile != null && !savedFile.second && savedFile.first == started?.requested
                    val behind = links.openedBehind
                    val handoff = tab.handoff
                    val popup = tab.blockedPopup
                    val closed = links.justClosed
                    val hinted = pushHint
                    val offer = tabs.linkOffer
                    val undo = closed.isNotEmpty() || links.justUnpinned != null || links.justMoved != null || links.justDeletedFolder != null || links.justDeletedBookmarks > 0
                    val present = buildSet {
                        if (undo) add(PageBar.Undo)
                        if (links.note is PageNote.Bookmarked) add(PageBar.Bookmarked) else if (links.note != null) add(PageBar.Note)
                        if (showsContentBlockerWait(tab)) add(PageBar.ContentBlockerWait)
                        if (hinted != null) add(PageBar.PushHint)
                        if (started != null && !failed) add(PageBar.DownloadStarted)
                        if (savedFile != null) add(PageBar.FileSaved)
                        if (handoff != null) add(PageBar.Handoff)
                        if (popup != null) add(PageBar.BlockedPopup)
                        if (tab.passkeyNotice != null) add(PageBar.PasskeyNotice)
                        if (links.signInNotice && !private) add(PageBar.SignInNotice)
                        if (behind != null) add(PageBar.OpenedBehind)
                        // With one Profile there's nowhere to move the page to, so nothing to offer.
                        if ((offer is LinkOffer.Opened || offer is LinkOffer.Covered) && profiles.all.size > 1) add(PageBar.IncomingLink)
                        if (offer is LinkOffer.Always) add(PageBar.RuleOffer)
                        if (offer is LinkOffer.RuleSaved) add(PageBar.RuleSaved)
                        // An Incoming Link's own offer comes before the page's.
                        if (offer !is LinkOffer.Always && offer !is LinkOffer.RuleSaved) {
                            if (translationPrompt != null) add(PageBar.Translation)
                            if (offer == null && links.update != UpdateNotice.None) add(PageBar.Update)
                            // The Start Page asks in its own card.
                            if (offer == null && !private && !StartPage.shows(tab.url) && links.cookieOffer != null) add(PageBar.CookieOffer)
                            if (offer == null && !private && !StartPage.shows(tab.url) && links.updateOffer != null) add(PageBar.UpdateOffer)
                        }
                        if (tab.listen != null) add(PageBar.Listen)
                        if (ContentBlockerStart.installFailed) add(PageBar.ContentBlockerFailed)
                    }
                    when (PageBar.shown(present)) {
                        PageBar.Undo -> undoPrompt()
                        PageBar.Bookmarked, PageBar.Note -> links.note?.let {
                            PageNotePrompt(it, onReadingList = { panel = Panel.ReadingList }, onUndoBookmark = links.undoBookmark, onDismiss = links.dismissNote)
                        }
                        PageBar.ContentBlockerWait -> ContentBlockerWaitPrompt(tab)
                        PageBar.ContentBlockerFailed -> ContentBlockerFailedPrompt()
                        PageBar.PushHint -> PushHintPrompt(
                            hinted!!,
                            onTurnOn = {
                                pushHint = null
                                pushFor = hinted
                                choosingPush = true
                            },
                            onDismiss = { pushHint = null },
                        )
                        PageBar.DownloadStarted -> {
                            // A note, not a question: it goes by itself, as "Opened in a new Tab" does.
                            // Under the name the list gave it, and once it is done, with Open.
                            val row = started!!.rowIn(library.downloads)
                            val done by produceState(false, row?.id) {
                                while (row != null && !value) {
                                    value = library.downloadStatuses(listOf(row))[row.id] is DownloadStatus.Done
                                    if (!value) delay(DOWNLOAD_CHECK_MS)
                                }
                            }
                            val accessibility = LocalAccessibilityManager.current
                            // Its whole time again once it is done, as when it finished behind a question.
                            LaunchedEffect(started, done) {
                                delay(accessibility?.calculateRecommendedTimeoutMillis(OPENED_BEHIND_MS, containsIcons = true, containsText = true, containsControls = true) ?: OPENED_BEHIND_MS)
                                downloading = null
                            }
                            DownloadStartedPrompt(
                                row?.fileName ?: started.requested,
                                done = done,
                                onShow = {
                                    if (done && row != null) {
                                        if (!library.openDownload(row)) panel = Panel.Downloads
                                    } else {
                                        panel = Panel.Downloads
                                    }
                                    downloading = null
                                },
                                onDismiss = { downloading = null },
                            )
                        }
                        PageBar.FileSaved -> PageFileSavedPrompt(
                            savedFile!!.first,
                            savedFile.second,
                            // A Private Tab's files aren't on the list.
                            onShow = if (private) null else ({
                                panel = Panel.Downloads
                                links.dismissPageFileSaved()
                            }),
                            onDismiss = {
                                links.dismissPageFileSaved()
                                if (failed) downloading = null
                            },
                        )
                        PageBar.Handoff -> HandoffPrompt(
                            link = handoff!!,
                            appName = remember(handoff) { handoff.appName(context) },
                            canOpen = handoff.openable,
                            onOpen = {
                                val fallback = handoff.fallback
                                when {
                                    handoff.open(context) -> tab.dismissHandoff()
                                    // No app took it: the link's own web page instead, when it names one.
                                    fallback != null -> {
                                        tab.dismissHandoff()
                                        tab.load(fallback)
                                    }
                                    else -> tab.offerHandoff(handoff.unopenable(context))
                                }
                            },
                            onFindApp = {
                                handoff.openStore(context)
                                tab.dismissHandoff()
                            },
                            onDismiss = tab::dismissHandoff,
                        )
                        PageBar.SignInNotice -> PagePrompt(
                            text = stringResource(R.string.sign_in_not_saved),
                            action = stringResource(R.string.sign_in_choose_manager),
                            onAction = {
                                links.dismissSignInNotice()
                                choosePasswordManager(context)
                            },
                            onDismiss = links.dismissSignInNotice,
                            tag = "sign-in-notice",
                        )
                        PageBar.BlockedPopup -> BlockedPopupPrompt(
                            popup!!,
                            onShow = if (popup.target != null) tab::showBlockedPopup else null,
                            // A Private Tab keeps nothing for a site (SPEC, "Private Tabs").
                            onAlways = links.allowPopups?.takeIf { !private && !popup.redirect },
                            onDismiss = tab::dismissBlockedPopup,
                        )
                        PageBar.PasskeyNotice -> tab.passkeyNotice?.let { PasskeyNoticePrompt(it, onDismiss = tab::dismissPasskeyNotice) }
                        PageBar.OpenedBehind -> {
                            // A note, not a question: it goes by itself.
                            val accessibility = LocalAccessibilityManager.current
                            LaunchedEffect(behind) {
                                // Longer when the person asked Android for more time to act.
                                delay(accessibility?.calculateRecommendedTimeoutMillis(OPENED_BEHIND_MS, containsIcons = true, containsText = true, containsControls = true) ?: OPENED_BEHIND_MS)
                                links.dismissOpenedBehind()
                            }
                            OpenedBehindPrompt(
                                onShow = {
                                    tabs.select(behind!!.id)
                                    links.dismissOpenedBehind()
                                },
                                onDismiss = links.dismissOpenedBehind,
                            )
                        }
                        PageBar.IncomingLink -> IncomingLinkPrompt(
                            (offer as? LinkOffer.Covered)?.profile?.name ?: profiles.active.name,
                            onMove = { pick = ProfilePick.Move },
                            onDismiss = tabs.dismissIncomingLink,
                            byRule = (offer as? LinkOffer.Opened)?.rule != null,
                            covered = offer is LinkOffer.Covered,
                        )
                        PageBar.RuleOffer -> (offer as LinkOffer.Always).let {
                            SiteRuleOfferPrompt(it.pattern.text, it.profile.name, onAlways = tabs.acceptRuleOffer, onDismiss = tabs.dismissIncomingLink)
                        }
                        PageBar.RuleSaved -> (offer as LinkOffer.RuleSaved).let {
                            SiteRuleSavedPrompt(
                                it.pattern.text,
                                it.profile.name,
                                onShow = {
                                    panel = Panel.SiteRules
                                    tabs.dismissIncomingLink()
                                },
                                onDismiss = tabs.dismissIncomingLink,
                            )
                        }
                        PageBar.Translation -> translationPrompt?.invoke()
                        PageBar.Update -> {
                            // With "Install new versions" on, the bar downloads or installs; else it leads to GitHub (ADR 0020).
                            val downloads = links.update is UpdateNotice.Newer && links.selfUpdate?.canDownload == true
                            // "Okapi was updated" only tells: it goes by itself, as the other notes do.
                            if (links.update is UpdateNotice.Installed) {
                                val accessibility = LocalAccessibilityManager.current
                                LaunchedEffect(links.update) {
                                    delay(accessibility?.calculateRecommendedTimeoutMillis(OPENED_BEHIND_MS, containsIcons = true, containsText = true, containsControls = true) ?: OPENED_BEHIND_MS)
                                    links.dismissUpdate()
                                }
                            }
                            UpdatePrompt(
                                links.update,
                                action = when {
                                    // Only said: there is nothing to do.
                                    links.update is UpdateNotice.Installed -> null
                                    links.update is UpdateNotice.Ready -> stringResource(R.string.update_install)
                                    downloads -> stringResource(R.string.download)
                                    else -> stringResource(R.string.get_newest_version)
                                },
                                onGet = {
                                    // A version ready to install keeps its bar until it is installed, so
                                    // backing out of Android's question leaves a way to try again.
                                    if (links.update !is UpdateNotice.Ready) links.dismissUpdate()
                                    when {
                                        links.update is UpdateNotice.Ready -> installUpdate()
                                        downloads -> links.selfUpdate?.download?.invoke()
                                        else -> links.openInProfile(profiles.active, EngineAge.LATEST_RELEASE)
                                    }
                                },
                                onDismiss = links.dismissUpdate,
                            )
                        }
                        PageBar.CookieOffer -> links.cookieOffer?.let { OfferPrompt(OneTimeOffer.CookieNotices, it) }
                        PageBar.UpdateOffer -> links.updateOffer?.let { OfferPrompt(if (links.updateOfferInstall != null) OneTimeOffer.UpdatesAndInstall else OneTimeOffer.Updates, it, more = links.updateOfferInstall) }
                        PageBar.Listen -> tab.listen?.let { listen ->
                            ListenBar(
                                listen,
                                onRate = { rate ->
                                    settings.update { it.copy(listenRate = rate) }
                                    listen.changeRate(rate)
                                },
                                onClose = tab::stopListening,
                            )
                        }
                        null -> Unit
                    }
                },
                suggestions = if ((suggestions.isNotEmpty() || otherEngines.isNotEmpty()) && draft.value != null) {
                    { modifier ->
                        SuggestionList(
                            suggestions,
                            openSuggestion,
                            modifier,
                            onFillIn = fillIn,
                            onForget = forget,
                            engines = otherEngines,
                            onSearchWith = { engine -> searchedFor?.let { load(searches.searchWith(engine, it)) } },
                            fromBottom = layout == BrowserLayout.BottomBar && !settings.settings.addressBarTop,
                        )
                    }
                } else {
                    null
                },
                pasteAndGo = if (pasteOffered && typed.let { it != null && (it.isEmpty() || it == tab.url) }) {
                    { modifier ->
                        PasteAndGoRow(
                            onPaste = { copied ->
                                // A copied link loses its tracking parameters, as a tapped one does. Other text is searched for as typed.
                                val address = AddressInput.toAddress(copied, "search:%s")?.takeIf(WebAddress::isWebAddress)
                                if (address != null) load(tabs.withoutTracking(address)) else openSuggestion(Suggestion(copied, null, Suggestion.Kind.Search))
                            },
                            modifier,
                        )
                    }
                } else {
                    null
                },
                // A Tab without a web page shows the Start Page in the page's place. A dead
                // page's message comes first, though it is unlikely there, and a new window its
                // opener writes into has no address but is a page.
                startPage = if (StartPage.shows(tab.url) && !tab.crashed && !tab.isWindow) {
                    { padding, insets ->
                        StartPage(
                            profile = profiles.active,
                            private = private,
                            pages = startPagePages,
                            onOpenPinned = { bookmark ->
                                leaveStartPage()
                                tabs.pins.openHere(bookmark)
                            },
                            onOpenPage = { address ->
                                leaveStartPage()
                                tab.load(address)
                            },
                            onShowHistory = {
                                leaveStartPage()
                                panel = Panel.History
                            },
                            pins = tabs.pins,
                            onRemovePage = library.deletePage,
                            cookieOffer = settings.cookieOffer,
                            updateOffer = settings.updateOffer,
                            updateOfferInstall = settings.updateOfferInstall,
                            contentPadding = padding,
                            contentInsets = insets,
                            onlyProfile = profiles.all.size <= 1,
                        )
                    }
                } else {
                    null
                },
                panel = if (Extensions.pages.isNotEmpty() && Extensions.shownIn(window)) {
                    { padding -> ExtensionPagePanel(window, padding, profiles.all) }
                } else panel?.let { open ->
                    // The panel follows a back swipe (SPEC, "Layout").
                    { padding -> Box(Modifier.backPreview(panelBack)) {
                        if (open == Panel.Settings) {
                            SettingsPanel(
                                settings,
                                profileId = profiles.active.id.value,
                                onClose = { panel = null },
                                contentPadding = padding,
                                siteRules = siteRules.rules.size,
                                onSiteRules = { panel = Panel.SiteRules },
                                onTranslations = { panel = Panel.Translations },
                                profileName = profiles.active.name,
                                sites = siteSettings.sites.size,
                                onSiteSettings = {
                                    siteSettingsAt = null
                                    panel = Panel.SiteSettings
                                },
                                extensions = Extensions.installed.size,
                                onExtensions = {
                                    extensionsBack = Panel.Settings
                                    panel = Panel.Extensions
                                },
                                onOpenWeb = {
                                    panel = null
                                    links.openInProfile(profiles.active, it)
                                },
                            )
                        } else if (open == Panel.Extensions) {
                            ExtensionsPanel(
                                profiles = profiles.all,
                                active = profiles.active,
                                other = profiles.all.firstOrNull { it.id == profiles.elsewhere },
                                onOpen = {
                                    extensionId = it.id
                                    panel = Panel.Extension
                                },
                                onFindMore = {
                                    Extensions.openWeb(Extensions.FIND_MORE, false)
                                    panel = null
                                },
                                onBack = { panel = extensionsBack },
                                onClose = { panel = null },
                                contentPadding = padding,
                            )
                        } else if (open == Panel.Extension) {
                            ExtensionPanel(
                                id = extensionId.orEmpty(),
                                profiles = profiles.all,
                                onWorksIn = settings.setExtensionProfiles,
                                onBack = { panel = Panel.Extensions },
                                onClose = { panel = null },
                                contentPadding = padding,
                            )
                        } else if (open == Panel.SiteSettings) {
                            // What the panel read, such as the sites with data, is the Profile's it was read for.
                            androidx.compose.runtime.key(profiles.active.id) {
                                SiteSettingsPanel(
                                    siteSettings,
                                    profileName = profiles.active.name,
                                    at = siteSettingsAt,
                                    onBack = { panel = Panel.Settings },
                                    onClose = { panel = null },
                                    contentPadding = padding,
                                )
                            }
                        } else if (open == Panel.SiteRules) {
                            SiteRulesPanel(
                                siteRules,
                                profiles,
                                // A Private Tab's page is named nowhere outside it.
                                pageUrl = if (private) null else tab.url,
                                onBack = { panel = Panel.Settings },
                                onLinkWrappers = { panel = Panel.LinkWrappers },
                                onClose = { panel = null },
                                contentPadding = padding,
                            )
                        } else if (open == Panel.Translations) {
                            TranslationsPanel(
                                onBack = { panel = Panel.Settings },
                                onClose = { panel = null },
                                contentPadding = padding,
                                alwaysTranslate = settings.settings.alwaysTranslate,
                                onStopAlways = { code -> settings.update { it.copy(alwaysTranslate = it.alwaysTranslate - code) } },
                            )
                        } else if (open == Panel.LinkWrappers) {
                            LinkWrappersPanel(
                                siteRules,
                                onBack = { panel = Panel.SiteRules },
                                onClose = { panel = null },
                                contentPadding = padding,
                            )
                        } else if (open == Panel.ReadingList) {
                            ReadingListPanel(
                                library.readingList,
                                profileName = profiles.active.name,
                                onOpen = {
                                    // A Private Tab leaves no mark on the Profile's list.
                                    if (!tabs.selected.isPrivate) library.openedReading(it)
                                    tab.load(it.url)
                                    panel = null
                                },
                                onSetRead = library.setRead,
                                onDelete = library.deleteReading,
                                onClose = { panel = null },
                                actions = library.pageActions,
                                contentPadding = padding,
                            )
                        } else LibraryPanel(
                            panel = open,
                            library = library,
                            profileName = profiles.active.name,
                            onOpen = {
                                tab.load(it)
                                panel = null
                            },
                            onClose = { panel = null },
                            contentPadding = padding,
                            pins = tabs.pins,
                            onOpenBookmark = {
                                tabs.pins.open(it)
                                panel = null
                            },
                        )
                    } }
                },
            )
            when (layout) {
                BrowserLayout.Sidebar ->
                    SidebarLayout(tab, tabs, profiles, slots, sidebarCollapsed, onCollapsedChange = {
                        sidebarCollapsed = it
                        tabs.setSidebarCollapsed(it)
                    })
                BrowserLayout.BottomBar ->
                    BottomBarLayout(tab, tabs, profiles, slots, showForward = forwardInBar, editingAddress = draft.value != null, onTop = settings.settings.addressBarTop)
            }
            // Over everything, while the page's video is fullscreen.
            FullscreenVideoHost(tab)
        }
    }
    }

    // What the page asks for: permissions, files and a sign-in.
    PageAsks(
        tab,
        profiles.active.name,
        private,
        onRemember = siteSettings.rememberPermission,
        onNotificationsAllowed = { origin ->
            if (!pushReaches(profiles.active, settings.settings.pushDistributor, settings.pushDistributors())) pushHint = origin.host
        },
    )
    if (choosingPush) {
        val distributors = remember { settings.pushDistributors() }
        val resources = androidx.compose.ui.platform.LocalResources.current
        PushDialog(
            settings.settings.pushDistributor,
            distributors,
            settings.profiles,
            onChoose = { distributor, pushing ->
                settings.setPush(distributor, pushing)
                choosingPush = false
                // Says that it works, and what the site needs: to subscribe again, which it does as its page loads.
                val name = distributors.firstOrNull { it.packageName == distributor }?.label
                val site = pushFor
                if (name != null && site != null) {
                    android.widget.Toast.makeText(context, resources.getString(R.string.push_on_reload, name, site), android.widget.Toast.LENGTH_LONG).show()
                }
                pushFor = null
            },
            onDismiss = {
                choosingPush = false
                pushFor = null
            },
            onOpenWeb = { page ->
                choosingPush = false
                awaitingDistributor = true
                links.openInProfile(profiles.active, page)
            },
            // Asked from the note, so the only distributor installed is the one meant.
            suggest = true,
        )
    }
    // What its scripts and form fields ask: alerts, questions, lists, dates and colors.
    PagePrompts(tab)
    ExtensionPopup(window, private, profiles.all)
    ExtensionAsks()

    // Translate page: the languages, and the models' size before anything downloads (SPEC, "Translate pages").
    if (sendingToDevice && links.sendToDevice.isNotEmpty()) {
        val resources = androidx.compose.ui.platform.LocalResources.current
        SendToDeviceDialog(
            links.sendToDevice,
            onSend = { device ->
                sendingToDevice = false
                links.send(device) {
                    android.widget.Toast.makeText(context, resources.getString(R.string.send_to_device_sent, device.name), android.widget.Toast.LENGTH_LONG).show()
                }
            },
            onDismiss = { sendingToDevice = false },
        )
    }
    val addToHome = links.addToHomeScreen
    if (namingShortcut && addToHome != null) {
        ShortcutNameDialog(
            initial = tab.webApp?.name ?: tab.pageTitle ?: tab.displayHost,
            webApp = tab.webApp != null,
            onAdd = { namingShortcut = false; addToHome(it) },
            onDismiss = { namingShortcut = false },
        )
    }
    if (askTranslate) {
        val status = tab.translation.status
        TranslateDialog(
            page = status?.page,
            person = status?.person,
            onTranslate = { from, to ->
                askTranslate = false
                tab.translation.translate(from, to)
            },
            onDismiss = { askTranslate = false },
            // A Private Tab changes nothing that is kept.
            alwaysTranslate = settings.settings.alwaysTranslate.takeUnless { tabs.selected.isPrivate },
            onAlwaysTranslate = { language, always ->
                settings.update { it.copy(alwaysTranslate = if (always) it.alwaysTranslate + language else it.alwaysTranslate - language) }
            },
            // Kept in the Profile's Site settings. A Private Tab's dialog doesn't offer it.
            neverTranslate = SiteOrigin.of(tab.url ?: "")?.takeUnless { tabs.selected.isPrivate }?.let { site ->
                site.host to (siteSettings.sites.firstOrNull { it.origin == site }?.settings?.get(SiteSetting.Translate) == false)
            },
            onNeverTranslate = { never ->
                SiteOrigin.of(tab.url ?: "")?.let { site -> if (never) siteSettings.set(site, SiteSetting.Translate, false) else siteSettings.reset(site, SiteSetting.Translate) }
            },
        )
    }

    // A page can only offer a file. It downloads once the person agrees.
    tab.download?.let { request ->
        DownloadDialog(
            request,
            onDownload = {
                library.startDownload(request)
                // A file saved in the background is named over the page, with a way to the list.
                // A Private Tab's files aren't on the list, and a file fetched from the page is
                // saved first: both say so once saved instead (BrowserState.saveDownload).
                if (!private && request.savedInBackground) downloading = StartedDownload(request.url, request.fileName)
                // Its response is now Okapi's to read.
                tab.dismissDownload(kept = true)
            },
            onDismiss = tab::dismissDownload,
        )
    }

    // Holding a link or an image is felt, as the menu opens.
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(tab.pressed) { if (tab.pressed != null) haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    tab.pressed?.let { item ->
        LinkMenu(
            item,
            private = private,
            canUseOtherProfile = profiles.all.size > 1,
            links = links,
            onSaveFile = { tab.offerFile(it) },
            onPickProfile = { linkToPick = it },
            onDismiss = tab::dismissPressed,
            scope = scope,
        )
    }

    linkToPick?.let { url ->
        ProfilePickerDialog(
            pick = ProfilePick.OpenIn,
            others = profiles.all.filter { it.id != profiles.active.id },
            onChoose = { target ->
                links.openInProfile(target, url)
                linkToPick = null
            },
            onDismiss = { linkToPick = null },
        )
    }

    pick?.let { action ->
        ProfilePickerDialog(
            pick = action,
            others = profiles.all.filter { it.id != profiles.active.id },
            onChoose = { target ->
                if (action == ProfilePick.Move) tabs.move(target) else tabs.openIn(target)
                pick = null
            },
            onDismiss = { pick = null },
        )
    }
}

/** How long "Opened in a new Tab", and "Okapi was updated", stay before they go by themselves. */
private const val OPENED_BEHIND_MS = 4_000L

/** How often the download bar asks whether its file is done. */
private const val DOWNLOAD_CHECK_MS = 500L

/** How long typing has to pause before suggestions are asked for. */
private const val SUGGESTION_DELAY_MS = 150L

/** From this window width up, the Bottom Bar shows the Forward button itself. */
private val BOTTOM_BAR_FORWARD_MIN_WIDTH = 600.dp
