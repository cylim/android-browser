package app.jrny.browser.ui

import app.jrny.browser.tab.firstWindow

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.accessibility.disableAccessibilityChecks
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.then
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.toSize
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.BrowserServices
import app.jrny.browser.BrowserState
import app.jrny.browser.FakeDownloader
import app.jrny.browser.Repositories
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.titled
import app.jrny.browser.backup.BackupStep
import app.jrny.browser.data.JrnyDatabase
import app.jrny.browser.download.DownloadRequest
import app.jrny.browser.download.DownloadStatus
import app.jrny.browser.download.Failure
import app.jrny.browser.engine.Extensions
import app.jrny.browser.icons.SiteIconStore
import app.jrny.browser.library.Folder
import app.jrny.browser.rules.LinkWrapperRepository
import app.jrny.browser.rules.SitePattern
import app.jrny.browser.settings.SearchSuggestions
import app.jrny.browser.settings.SettingsRepository
import app.jrny.browser.settings.ThemeChoice
import app.jrny.browser.tab.PrivateTabs
import app.jrny.browser.ui.theme.JrnyTheme
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityViewCheckResult
import com.google.android.apps.common.testing.accessibility.framework.checks.TouchTargetSizeCheck
import com.google.android.apps.common.testing.accessibility.framework.integrations.espresso.AccessibilityViewCheckException
import com.google.android.apps.common.testing.accessibility.framework.integrations.espresso.AccessibilityValidator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.hamcrest.Description
import org.hamcrest.TypeSafeMatcher
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Google's Accessibility Test Framework checks every screen of the browser with content in it:
 * touch targets, labels, contrast and the rest it knows. The window is the real one over a
 * BrowserState whose Profile has a visit, a bookmark in a Folder, a running and a failed
 * download, a Site Rule and uBlock Origin. The walk opens the page menu, the Tab Overview in list
 * and grid, the Profile sheet and editor, every panel, each Settings dialog and the backup
 * dialogs, and scrolls each through. It runs at normal and 200% text, in dark theme and in
 * Arabic. A failure names the screen and the view.
 *
 * The window takes the device's own size, since the checks measure the screen's real pixels: a
 * forced size would scale them. Run it on the phone for the Bottom Bar layout and on the tablet
 * for the Sidebar layout. Compose runs the checks on Android 14 and later.
 */
@SdkSuppress(minSdkVersion = 34)
@RunWith(AndroidJUnit4::class)
class AccessibilityChecksTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val database = JrnyDatabase.inMemory(context)
    private val repositories = Repositories(database)
    private val settingsFile = "test-accessibility-${System.nanoTime()}"
    private val settings = SettingsRepository(context.getSharedPreferences(settingsFile, Context.MODE_PRIVATE))
    private val linkWrappers = LinkWrapperRepository(context.getSharedPreferences(settingsFile, Context.MODE_PRIVATE))
    private val iconFolder = java.io.File(context.cacheDir, "test-accessibility-icons-${System.nanoTime()}")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** What the services do for as long as they live: it ends before the database closes. */
    private val servicesScope = kotlinx.coroutines.MainScope()
    private val downloader = FakeDownloader()
    private lateinit var browser: BrowserState

    /**
     * The whole touch areas of the controls that show only in part, cut by the edge of what
     * scrolls: the checks measure what shows, so they would take it for a small target. It is
     * checked whole once it scrolls into view. An area is the control's size, widened to 48dp
     * where Material widens the touch target of a control at least 40dp in size.
     */
    private var cut: List<androidx.compose.ui.geometry.Rect> = emptyList()

    /**
     * The whole touch areas, at least 48dp, of the controls just above a list whose first row is
     * cut by the list's edge, as in the Sidebar once ten Tabs scroll it to the selected one. Compose
     * takes the cut row's whole area for what covers the control, and tells Android only the part
     * above it, so the checks see the address field 32dp tall and the selection bar's buttons 24dp.
     * Only a control whose own area is 48dp or more is let through so: its size is its node's, not
     * what Android was told.
     */
    private var coveredByCutRows: List<androidx.compose.ui.geometry.Rect> = emptyList()

    private val cutByScrolling = object : TypeSafeMatcher<AccessibilityViewCheckResult>() {
        override fun describeTo(description: Description) {
            description.appendText("a touch target cut by the edge of what scrolls")
        }

        override fun matchesSafely(result: AccessibilityViewCheckResult): Boolean {
            val bounds = result.element?.boundsInScreen ?: return false
            return result.sourceCheckClass == TouchTargetSizeCheck::class.java && (cut + coveredByCutRows).any {
                it.left - 2 <= bounds.left && it.top - 2 <= bounds.top && bounds.right <= it.right + 2 && bounds.bottom <= it.bottom + 2
            }
        }
    }

    @Before
    fun start() {
        runBlocking { repositories.profiles.ensureFirstProfile("Personal") }
        val services = BrowserServices(context, repositories, downloader, PrivateTabs(), settings, linkWrappers, SearchSuggestions { _, _ -> emptyList() }, SiteIconStore(iconFolder), scope = servicesScope)
        browser = onMain { BrowserState(context, services, scope) }
        await("the first Profile", 15_000) { browser.activeProfile.value != null }
        val profile = onMain { browser.activeProfile.value!! }
        runBlocking {
            // Cyan at its strongest tint has the least room for accent text on the tinted lists and cards.
            repositories.profiles.update(profile.copy(color = app.jrny.browser.profile.ProfileColor.Cyan, tint = app.jrny.browser.profile.ProfileTint.Strong))
            repositories.history.record(profile.id, "https://news.example.com/today")
            repositories.bookmarks.add(profile.id, "https://docs.example.com/", "Docs")
            val folder = repositories.bookmarks.addFolder(profile.id, "Work")!!
            val docs = repositories.bookmarks.bookmarks(profile.id).first().first { it.url == "https://docs.example.com/" }
            repositories.bookmarks.move(docs, Folder(folder, "Work"))
            for ((name, status) in listOf("report.pdf" to DownloadStatus.Running(400_000, 1_000_000), "photos.zip" to DownloadStatus.Failed(Failure.NoSpace))) {
                val address = "content://test/accessibility/$name"
                downloader.status[address] = status
                repositories.downloads.addSaved(profile.id, address, DownloadRequest("https://files.example.com/$name", name, "application/octet-stream", 2_000_000))
            }
        }
        onMain { browser.saveSiteRule(null, SitePattern.forSiteOf("https://mail.example.com/")!!, profile) }
        await("the Site Rule", 15_000) { browser.siteRules.value.isNotEmpty() }
        // uBlock Origin, which the engine installs at its first start.
        await("uBlock Origin", 60_000) { Extensions.installed.any { it.id == Extensions.DEFAULTS.first().id } }
        // With a page, so the address field doesn't take focus and open the keyboard by itself.
        await("a Tab", 15_000) { browser.active.value != null }
        // Ten Tabs, so the Tab Overview's list and grid have rows and cards to check, and the
        // Sidebar's list scrolls.
        val count = 10
        repeat(count - 1) { runBlocking { repositories.tabs.openBehind(firstWindow(profile.id), "https://site${it + 2}.example.com/") } }
        await("$count Tabs", 15_000) { browser.active.value?.tabs?.size == count }
        val tab = onMain { browser.tabFor(browser.active.value!!.selected) }
        onMain { tab.load(titled("start")) }
        await("the page", 15_000) { !tab.isLoading && tab.title == "start navigate" }
    }

    @After
    fun close() {
        onMain { browser.destroy() }
        runBlocking { listOf(scope, servicesScope).forEach { it.coroutineContext.job.cancelAndJoin() } }
        database.close()
        context.deleteSharedPreferences(settingsFile)
        iconFolder.deleteRecursively()
    }

    private fun show(fontScale: Float, theme: ThemeChoice, language: String) = compose.setContent {
        DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(fontScale) then DeviceConfigurationOverride.Locales(LocaleList(language))) {
            CompositionLocalProvider(LocalAuthenticator provides Unasked) {
                JrnyTheme(theme) { BrowserScreen(browser) }
            }
        }
    }

    /** Checks what is on screen, which [screen] names in a failure. */
    private fun check(screen: String) {
        compose.waitForIdle()
        // The test's window fills the screen, so its coordinates are the screen's.
        val density = context.resources.displayMetrics.density
        fun area(node: androidx.compose.ui.semantics.SemanticsNode): androidx.compose.ui.geometry.Rect {
            val whole = androidx.compose.ui.geometry.Rect(node.positionInWindow, node.size.toSize())
            return if (whole.minDimension < 40 * density) whole else whole.inflate(maxOf(0f, (48 * density - whole.minDimension) / 2))
        }
        val tappable = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes()
        val cutNodes = tappable.filter { it.size.height > it.boundsInWindow.height + 1 || it.size.width > it.boundsInWindow.width + 1 }
        cut = cutNodes.map(::area)
        coveredByCutRows = (tappable - cutNodes.toSet()).map(::area)
            .filter { whole -> whole.minDimension >= 48 * density - 1 && cut.any { it.overlaps(whole) } }
        try {
            // Only here, where the cut areas were just measured, never on a tap: the tap that
            // changes the screen would be checked against the areas of the screen before.
            compose.enableAccessibilityChecks(AccessibilityValidator().setRunChecksFromRootView(true).setSuppressingResultMatcher(cutByScrolling))
            try {
                compose.onRoot().tryPerformAccessibilityChecks()
            } finally {
                compose.disableAccessibilityChecks()
            }
        } catch (e: Throwable) {
            // The framework names no view for a missing label, so each view's class and place are told,
            // and the nodes that can be tapped with no words.
            val unlabeled = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes().filter {
                it.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty() && it.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty() &&
                    it.children.none { child -> !child.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty() }
            }.joinToString { "${it.config.getOrNull(SemanticsProperties.TestTag)} at ${it.boundsInWindow}" }
            val results = generateSequence(e) { it.cause }.filterIsInstance<AccessibilityViewCheckException>().firstOrNull()?.results.orEmpty()
            val views = results.joinToString { "${it.element?.className} at ${it.element?.boundsInScreen}" }
            throw AssertionError("On $screen: ${e.message}\nViews: $views\nTappable with no words: $unlabeled\nCut by scrolling: $cut\nCovered by cut rows: $coveredByCutRows", e)
        }
    }

    /** What shows of the nodes that scroll, to see when a swipe moves nothing more. */
    private fun shownText(): List<String> = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        .fetchSemanticsNodes().map { "${it.config.getOrNull(SemanticsProperties.Text)}@${it.positionInWindow.y.toInt()}" }

    /** Checks [screen], then swipes [scrolling] up a screen at a time to its end, checking each. */
    private fun checkThrough(screen: String, scrolling: String) {
        check(screen)
        repeat(MAX_SCROLLS) { step ->
            val before = shownText()
            compose.onNodeWithTag(scrolling).performTouchInput { swipeUp() }
            compose.waitForIdle()
            if (shownText() == before) return
            check("$screen, scrolled ${step + 1} times")
        }
    }

    private fun secondTab() = onMain { browser.active.value!!.tabs.first { !it.selected }.id.value }

    private fun shows(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    /** Scrolls to [tag] when it sits in a list, as on the phone, and taps it. */
    private fun tap(tag: String) {
        val node = compose.onNodeWithTag(tag)
        runCatching { node.performScrollTo() }
        node.performClick()
    }

    private fun back() {
        Espresso.pressBack()
        compose.waitForIdle()
    }

    private fun openPanel(item: String, panel: String) {
        compose.onNodeWithTag("page-menu").performClick()
        tap(item)
        compose.waitUntil(5_000) { shows("panel-$panel") }
    }

    /** Opens [row] in Settings, checks what it opens, scrolling [scrolling] when given, and goes back. */
    private fun fromSettings(row: String, opens: String, scrolling: String? = null) {
        tap(row)
        compose.waitUntil(5_000) { shows(opens) }
        if (scrolling != null) checkThrough(row, scrolling) else check(row)
        back()
        compose.waitUntil(5_000) { shows("panel-Settings") }
    }

    private fun walk(fontScale: Float, theme: ThemeChoice = ThemeChoice.Light, language: String = "en") {
        show(fontScale, theme, language)
        check("the window")
        compose.onNodeWithTag("page-menu").performClick()
        check("the page menu")
        back()

        // The Tab Overview of the Bottom Bar layout, in a list and in a grid.
        if (shows("tab-count")) {
            compose.onNodeWithTag("tab-count").performClick()
            compose.waitUntil(5_000) { shows("tab-overview") }
            check("the Tab Overview")
            compose.onNodeWithTag("overview-menu").performClick()
            check("the Tab Overview's menu")
            tap("select-tabs")
            check("the Tab Overview, selecting")
            compose.onNodeWithTag("end-selection").performClick()
            compose.onNodeWithTag("tab-grid-toggle").performClick()
            compose.waitUntil(5_000) { shows("tab-grid") }
            check("the Tab Overview's grid")
            compose.onNodeWithTag("tab-card-${secondTab()}").performTouchInput { longClick() }
            check("a grid card's menu")
            back()
            compose.onNodeWithTag("tab-grid-toggle").performClick()
            compose.onNodeWithTag("close-overview").performClick()
        } else {
            // The Sidebar's rows, selecting.
            compose.onNodeWithTag("tab-row-${secondTab()}").performTouchInput { longClick() }
            tap("tab-select")
            check("the Sidebar, selecting")
            compose.onNodeWithTag("end-selection").performClick()
        }

        // The Profile sheet, or the Sidebar's Profile list, and the editor of a new Profile.
        compose.onNodeWithTag(if (shows("profile-switcher")) "profile-switcher" else "profile-avatar").performClick()
        compose.waitUntil(5_000) { shows("new-profile") }
        check("the Profile list")
        tap("new-profile")
        compose.waitUntil(5_000) { shows("profile-editor") }
        checkThrough("the Profile editor", "profile-editor")
        back()
        if (shows("profile-editor")) back()
        if (shows("new-profile")) back()

        for ((item, panel) in listOf(
            "menu-history" to "History",
            "menu-bookmarks" to "Bookmarks",
            "menu-reading-list" to "ReadingList",
            "menu-downloads" to "Downloads",
            "menu-extensions" to "Extensions",
        )) {
            openPanel(item, panel)
            checkThrough(panel, "panel-$panel")
            back()
        }

        // An extension's own page.
        openPanel("menu-extensions", "Extensions")
        tap("extension-${Extensions.DEFAULTS.first().id}")
        compose.waitUntil(5_000) { shows("extension-permissions") }
        checkThrough("uBlock Origin's page", "panel-Extension")
        back()
        back()

        openPanel("menu-settings", "Settings")
        checkThrough("Settings", "panel-Settings")
        for ((row, opens) in listOf(
            "setting-secure-dns" to "secure-dns-dialog",
            "setting-website-languages" to "website-languages-dialog",
            "setting-push" to "push-dialog",
            "setting-sync" to "sync-dialog",
            "setting-export-backup" to "export-backup-dialog",
            "setting-clear-data" to "clear-data-dialog",
        )) fromSettings(row, opens)
        fromSettings("setting-translations", "panel-Translations", "panel-Translations")
        fromSettings("setting-site-settings", "panel-SiteSettings", "panel-SiteSettings")

        tap("setting-site-rules")
        compose.waitUntil(5_000) { shows("site-rules-list") }
        check("Site Rules")
        tap("add-site-rule")
        compose.waitUntil(5_000) { shows("site-rule-editor") }
        check("the Site Rule editor")
        back()
        tap("site-rules-link-wrappers")
        compose.waitUntil(5_000) { shows("link-wrappers-list") }
        checkThrough("Link Wrappers", "link-wrappers-list")
        tap("add-link-wrapper")
        compose.waitUntil(5_000) { shows("link-wrapper-editor") }
        check("the Link Wrapper editor")
        back()
        back()
        back()

        // A backup file the person opened: first its password, then what it holds.
        val file = android.net.Uri.fromFile(java.io.File(context.cacheDir, "$settingsFile.okapibackup"))
        onMain { browser.exportBackup(file, "a long backup password".toCharArray(), history = true) }
        await("the backup", 15_000) { browser.backupStep == BackupStep.Exported() }
        compose.waitUntil(5_000) { shows("backup-ok") }
        check("the backup's done")
        tap("backup-ok")
        onMain { browser.openBackup(file) }
        compose.waitUntil(15_000) { shows("backup-password-dialog") }
        check("the backup's password")
        onMain { browser.unlockBackup("a long backup password".toCharArray()) }
        compose.waitUntil(15_000) { shows("import-backup-dialog") }
        checkThrough("the backup's import", "import-backup-dialog")
        back()
        java.io.File(context.cacheDir, "$settingsFile.okapibackup").delete()
    }

    @Test
    fun theScreensPassTheChecks() = walk(1f)

    @Test
    fun theScreensPassTheChecksAt200PercentText() = walk(2f)

    @Test
    fun theScreensPassTheChecksInDarkTheme() = walk(1f, ThemeChoice.Dark)

    @Test
    fun theScreensPassTheChecksInArabicAt200PercentText() = walk(2f, language = "ar")

    /** The walk never unlocks anything. */
    private object Unasked : Authenticator {
        override val available = false
        override fun ask(title: String, onUnlocked: () -> Unit) {}
    }

    private companion object {
        /** Enough to reach the end of Settings at 200% text on a phone. */
        const val MAX_SCROLLS = 16
    }
}
