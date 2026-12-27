package app.jrny.browser.engine

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.core.content.edit
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.jrny.browser.address.WebAddress
import app.jrny.browser.download.DownloadRequest
import app.jrny.browser.download.DownloadSource
import app.jrny.browser.tab.FileChooserAsk
import app.jrny.browser.tab.PagePrompt
import app.jrny.browser.tab.PromptAnswer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.ContentDelegate
import org.mozilla.geckoview.GeckoSession.NavigationDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.net.URLEncoder
import java.util.WeakHashMap

/**
 * The extensions the person installed, and the ones Okapi installs by default (ADR 0009). They
 * run in the engine for every Profile at once: GeckoView has one set of extensions per runtime.
 * An extension the person limits to some Profiles is turned on and off by [ExtensionGate] as the
 * Profile shown changes, apart from the person's own switch.
 *
 * Okapi shows each extension's own pages: its popup for the shown Tab, in a sheet, and its other
 * pages, such as its settings, in the page's place. It asks the person before an extension is
 * added, before an update that wants more, and before an extension takes an optional permission.
 */
// It holds the application's context, which lives as long as the process: no leak.
@SuppressLint("StaticFieldLeak")
object Extensions : ExtensionSwitch {
    /**
     * Installed on the first start, from a signed copy in the APK. After that each is an extension
     * like any other: the person can turn it off or remove it, and a removed one stays removed.
     */
    val DEFAULTS = listOf(
        // uBlock Origin blocks ads and trackers (ADR 0008), in Private Tabs too.
        DefaultExtension(UBLOCK_ID, "resource://android/assets/extensions/$UBLOCK_ID.xpi", privateTabs = true),
    )

    /** Where people find more: addons.mozilla.org's extensions for Firefox for Android. */
    const val FIND_MORE = "https://addons.mozilla.org/android/"

    private var runtime: GeckoRuntime? = null

    /** The application's context, which lives as long as the process. */
    private var context: Context? = null

    private var prefs: SharedPreferences? = null

    private val scope = MainScope()

    /** Every installed extension except Okapi's own built-in one, by name. Empty until the engine has listed them. */
    val installed = mutableStateListOf<WebExtension>()

    /** Each extension's button, by its id, once it has said what it is. Only these have a popup. */
    val actions = mutableStateMapOf<String, WebExtension.Action>()

    /** Each extension's page action, by its id: a button it shows only on some pages. */
    private val pageActions = mutableStateMapOf<String, WebExtension.Action>()

    /** What each extension's button says for one page's session, such as its badge, by session. */
    private val tabButtons = WeakHashMap<GeckoSession, TabButtons>()

    /** Counts the changes to [tabButtons], which isn't state, so that [buttonFor] is read again. */
    private var tabButtonsChanged by mutableIntStateOf(0)

    private class TabButtons {
        /** The extensions this session already tells about their buttons. */
        val heard = mutableSetOf<String>()
        val browser = mutableMapOf<String, WebExtension.Action>()
        val page = mutableMapOf<String, WebExtension.Action>()
    }

    /** An extension's popup for the shown Tab, while it is open. */
    var popup: ExtensionPage? by mutableStateOf(null)
        private set

    /** Extensions' other pages open in Okapi, the shown one last. */
    val pages = mutableStateListOf<ExtensionPage>()

    /**
     * The browser window that shows [popup] and [pages]: the one with the focus when the last of
     * them opened, or null for any (SPEC, "Two browser windows").
     */
    private var pagesWindow: Any? by mutableStateOf(null)

    /** The browser window with the focus, which the app sets. */
    var focusedWindow: () -> Any? = { null }

    /** Whether [window] shows the extensions' popup and pages. */
    fun shownIn(window: Any?): Boolean = pagesWindow.let { it == null || window == null || it === window }

    /** [window] closes: another one shows what it showed. */
    fun windowClosed(window: Any) {
        if (pagesWindow === window) pagesWindow = null
    }

    private fun opensInFocusedWindow() {
        pagesWindow = focusedWindow()
    }

    /** What Okapi asks about an extension: to add it, to let an update or the extension have more. */
    var ask: ExtensionAsk? by mutableStateOf(null)
        private set

    /** What happened that the person should hear about, such as an extension added or refused. */
    var notice: ExtensionNotice? by mutableStateOf(null)
        private set

    /** True while updates are being checked for. */
    var checkingUpdates by mutableStateOf(false)
        private set

    /**
     * The extensions whose downloaded update applies only at the app's next start, as uBlock
     * Origin's does, by id. Their rows say so, as a quiet daily check tells nobody (SPEC, "Extensions").
     */
    var updatesWaiting: Set<String> by mutableStateOf(emptySet())
        internal set

    /**
     * Opens a web address that an extension asks for, in a new Tab: a Private Tab when the
     * extension asked for one or a Private Tab is shown. The app sets it.
     */
    var openWeb: (url: String, private: Boolean) -> Unit = { _, _ -> }

    /** What one of the extensions' pages asks in a dialog. One at a time. */
    var prompt: PagePrompt? by mutableStateOf(null)
        private set

    /** One of their file fields, waiting for the person to choose a file to import. */
    var fileField: FileChooserAsk? by mutableStateOf(null)
        private set

    /** A file one of their pages made, such as a backup, while the person chooses where it goes. */
    var fileToSave: DownloadRequest? by mutableStateOf(null)
        private set

    /** The ids of extensions Okapi is adding by default, which need no question. */
    private val addingByDefault = mutableSetOf<String>()

    /** The installs the person started, by address, with the site each comes from: null for a file. */
    private val sources = mutableMapOf<String, String?>()

    /** True once the engine has listed the extensions, so a check for updates knows them all. */
    private var listed = false
    private val listedSignal = CompletableDeferred<Unit>()

    /**
     * The Profiles each extension works in, as the person chose (SPEC, "Extensions"). The app
     * keeps it current.
     */
    var limits: ExtensionLimits by mutableStateOf(ExtensionLimits.NONE)

    /**
     * Forgets the limit of the extension with this id: it was removed, or the person let it read
     * cookies, so it works in every Profile. The app sets it.
     */
    var forgetLimit: (String) -> Unit = {}

    /**
     * Starts following the engine's extensions: lists them, adds the defaults not added before, and
     * checks for updates once a day.
     */
    fun start(runtime: GeckoRuntime, context: Context) {
        this.runtime = runtime
        this.context = context.applicationContext
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val controller = runtime.webExtensionController
        controller.promptDelegate = Asks
        controller.setAddonManagerDelegate(Changes)
        // At the first start uBlock Origin isn't there to hold the first pages' requests yet.
        if (prefs?.getBoolean(OFFERED + UBLOCK_ID, false) != true) ContentBlockerStart.hold()
        controller.list().accept({ all ->
            show(all.orEmpty())
            addDefaults(all.orEmpty())
            listed = true
            listedSignal.complete(Unit)
            checkUpdatesIfDue()
        }, {})
    }

    /**
     * Checks for updates quietly when [UpdateChecks] says one is due: a day after the last check
     * that reached every extension's server, or sooner after one that failed, backing off. The app
     * calls it each time it comes to the front (SPEC, "Extensions").
     */
    fun checkUpdatesIfDue() {
        if (listed && dueForUpdates()) checkUpdates(quiet = true)
    }

    // ---- What the person does ----

    /** Adds the extension at [url], a web address, after the person agrees to what it asks for. */
    fun install(url: String) = install(url, null)

    /** Adds the extension in the file at [file], which the person chose, after they agree. */
    fun installFile(file: Uri) {
        val app = context ?: return
        scope.launch {
            // A file of its own for each install: a second file chosen while the first one's
            // prompt is open must not take the place of the file the person agreed to.
            val copy = withContext(Dispatchers.IO) {
                val folder = File(app.cacheDir, "extension-install").apply { mkdirs() }
                val target = runCatching { File.createTempFile("extension", ".xpi", folder) }.getOrNull() ?: return@withContext null
                val copied = runCatching {
                    app.contentResolver.openInputStream(file)?.use { input -> target.outputStream().use { input.copyTo(it) } }
                }.getOrNull()
                if (copied != null && copied > 0L) target else { target.delete(); null }
            }
            if (copy == null) {
                notice = ExtensionNotice.Failed(null, WebExtension.InstallException.ErrorCodes.ERROR_FILE_ACCESS)
                return@launch
            }
            install(Uri.fromFile(copy).toString(), WebExtensionController.INSTALLATION_METHOD_FROM_FILE) { copy.delete() }
        }
    }

    // ---- The gate (ExtensionGate) ----

    override val extensions: List<GatedExtension>?
        get() = if (listed) installed.map { GatedExtension(it.id, it.metaData.disabledFlags and WebExtension.DisabledFlags.APP == 0) } else null

    override suspend fun awaitListed() = listedSignal.await()

    override suspend fun setAppOn(id: String, on: Boolean) {
        val controller = runtime?.webExtensionController ?: return
        val extension = installed.firstOrNull { it.id == id } ?: return
        val source = WebExtensionController.EnableSource.APP
        val changed = suspendCancellableCoroutine { done ->
            (if (on) controller.enable(extension, source) else controller.disable(extension, source))
                .accept({ done.resumeWith(Result.success(it)) }, { done.resumeWith(Result.success(null)) })
        }
        // Known at once, so the gate's next look sees it before the list is read again.
        if (changed != null) {
            val at = installed.indexOfFirst { it.id == id }
            if (at >= 0) installed[at] = changed
        }
        refresh()
    }

    /** Whether the person's own switch for [extension] is on, whatever the gate does with it. */
    fun isOnForPerson(extension: WebExtension): Boolean = extension.metaData.disabledFlags and WebExtension.DisabledFlags.USER == 0

    /**
     * Whether the extension with [id] can be limited to some Profiles: not an installed one with
     * the cookies permission. One that isn't installed is asked again when it is (ADR 0009).
     */
    fun canLimit(id: String): Boolean = installed.firstOrNull { it.id == id }?.let(::canLimit) ?: true

    /** Whether [extension] can be limited to some Profiles: not with the cookies permission (ADR 0009). */
    fun canLimit(extension: WebExtension): Boolean =
        ExtensionLimits.canLimit((extension.metaData.requiredPermissions + extension.metaData.grantedOptionalPermissions).toList())

    fun setEnabled(extension: WebExtension, on: Boolean) {
        val controller = runtime?.webExtensionController ?: return
        val change = if (on) {
            controller.enable(extension, WebExtensionController.EnableSource.USER)
        } else {
            controller.disable(extension, WebExtensionController.EnableSource.USER)
        }
        change.accept({ refresh() }, { refresh() })
    }

    /** Lets [extension] work in Private Tabs, or not. */
    fun setInPrivateTabs(extension: WebExtension, allowed: Boolean) {
        runtime?.webExtensionController?.setAllowedInPrivateBrowsing(extension, allowed)?.accept({ refresh() }, { refresh() })
    }

    /**
     * Gives [extension] one of the optional permissions or sites it declared, or takes it back
     * (SPEC, "Extensions"). Giving a limited extension the cookies permission ends its limit, as
     * its row says first (ADR 0009).
     */
    fun setOptional(extension: WebExtension, permission: String?, origin: String?, granted: Boolean) {
        val controller = runtime?.webExtensionController ?: return
        val permissions = listOfNotNull(permission).toTypedArray()
        val origins = listOfNotNull(origin).toTypedArray()
        val change = if (granted) {
            if (limits.isLimited(extension.id) && !ExtensionLimits.canLimit(permissions.toList())) forgetLimit(extension.id)
            controller.addOptionalPermissions(extension.id, permissions, origins, emptyArray())
        } else {
            controller.removeOptionalPermissions(extension.id, permissions, origins, emptyArray())
        }
        change.accept({ refresh() }, { refresh() })
    }

    /** Removes [extension] with everything it kept. A default one isn't added again. */
    fun remove(extension: WebExtension) {
        closePagesOf(extension.id)
        forgetLimit(extension.id)
        runtime?.webExtensionController?.uninstall(extension)?.accept({ refresh() }, { refresh() })
    }

    /**
     * [extension]'s button for the page in [session], with what the extension changed for that
     * page, such as its badge, or null where it shows none. A page action shows only on the pages
     * the extension shows it on.
     */
    fun buttonFor(extension: WebExtension, session: GeckoSession?): WebExtension.Action? {
        tabButtonsChanged
        val own = session?.let { tabButtons[it] }
        actions[extension.id]?.let { default -> return own?.browser?.get(extension.id)?.withDefault(default) ?: default }
        val default = pageActions[extension.id]
        val page = own?.page?.get(extension.id)?.let { if (default != null) it.withDefault(default) else it } ?: default
        return page?.takeIf { it.enabled == true }
    }

    /** Lets each extension tell [session] what its button says for the page there. Call it once the session is open. */
    fun hearButtons(session: GeckoSession) {
        val buttons = tabButtons.getOrPut(session) { TabButtons() }
        installed.filter { it.id !in buttons.heard }.forEach { extension ->
            buttons.heard += extension.id
            session.webExtensionController.setActionDelegate(extension, Actions)
        }
    }

    /** Opens [extension]'s popup for the page in [session], the shown Tab's. */
    fun openPopup(extension: WebExtension, session: GeckoSession?) {
        buttonFor(extension, session)?.click()
    }

    fun closePopup() {
        popup?.session?.closeShown()
        popup = null
        endAsksWhenClosed()
    }

    /** Opens [extension]'s settings page, if it has one. */
    fun openSettings(extension: WebExtension) {
        val url = extension.metaData.optionsPageUrl ?: return
        opensInFocusedWindow()
        pages += ExtensionPage(extension, newSession(extension).apply { loadUri(url) })
    }

    /** Whether [id] is uBlock Origin, the Content blocker. */
    fun isContentBlocker(id: String): Boolean = id == UBLOCK_ID

    /** uBlock Origin, while it is installed and on: the one that can hide cookie notices. */
    val cookieNoticeBlocker: WebExtension?
        get() = installed.firstOrNull { it.id == UBLOCK_ID && it.metaData.enabled }

    /**
     * Opens uBlock Origin's own page for its "EasyList – Cookie Notices" list, whose Subscribe
     * button turns the list on (SPEC, "uBlock Origin, installed by default"). GeckoView 162 has no
     * cookie banner handling, and uBlock Origin takes no settings from an app (ADR 0008).
     */
    fun openCookieNotices() {
        val ublock = cookieNoticeBlocker ?: return
        opensInFocusedWindow()
        pages += ExtensionPage(ublock, newSession(ublock).apply { loadUri(cookieNoticesAddress(ublock.metaData.baseUrl)) })
    }

    /** Closes the shown page, which shows the one under it, if any. */
    fun closePage() {
        pages.removeLastOrNull()?.session?.closeShown()
        endAsksWhenClosed()
    }

    fun closePages() {
        pages.forEach { it.session.closeShown() }
        pages.clear()
        endAsksWhenClosed()
    }

    /** Checks addons.mozilla.org for a newer version of each extension, and installs it. */
    fun checkUpdates(quiet: Boolean = false) {
        val controller = runtime?.webExtensionController ?: return
        if (checkingUpdates) return
        checkingUpdates = true
        val all = installed.toList()
        var left = all.size
        var updated = 0
        var waiting = 0
        var failed = 0
        fun done() {
            if (--left > 0) return
            checkingUpdates = false
            // Only a check that reached every server counts: one that failed is tried again, later each time.
            val now = System.currentTimeMillis()
            var checks = if (failed == 0) updateChecks().succeeded(now) else updateChecks().failed(now)
            // Quiet checks that keep failing for days are told once.
            val tell = !quiet || (failed > 0 && checks.shouldTell())
            if (failed > 0 && tell) checks = checks.copy(told = true)
            saveUpdateChecks(checks)
            refresh()
            if (tell) notice = if (failed > 0) ExtensionNotice.UpdateCheckFailed else ExtensionNotice.Updated(updated, waiting)
        }
        if (all.isEmpty()) {
            left = 1
            return done()
        }
        all.forEach { extension ->
            controller.update(extension).accept({ newer ->
                if (newer != null && newer.metaData.version != extension.metaData.version) updated++
                done()
            }, { error ->
                // An extension may hold its update until the next start, as uBlock Origin does.
                if ((error as? WebExtension.InstallException)?.code == WebExtension.InstallException.ErrorCodes.ERROR_POSTPONED) {
                    waiting++
                    updatesWaiting = updatesWaiting + extension.id
                } else {
                    failed++
                }
                done()
            })
        }
    }

    fun dismissNotice() {
        notice = null
    }

    fun closePrompt() {
        prompt = null
    }

    /** Hands the chosen file to the file field, or none when the person cancelled. */
    fun answerFileField(file: Uri?) {
        val field = fileField ?: return
        fileField = null
        if (file == null) field.cancel() else scope.launch { field.answer(listOf(file)) }
    }

    /** Writes [fileToSave] to [target], or drops it when the person cancelled. */
    fun saveFile(target: Uri?) {
        val file = fileToSave ?: return
        fileToSave = null
        val body = (file.source as? DownloadSource.Response) ?: return
        val app = context
        if (target == null || app == null) return body.discard()
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val input = checkNotNull(body.body)
                    input.use { checkNotNull(app.contentResolver.openOutputStream(target)).use { output -> input.copyTo(output) } }
                }.isSuccess
            }
            // The page's file was read once and is gone: the person makes it again to retry.
            if (!saved) notice = ExtensionNotice.SaveFailed(file.fileName)
        }
    }

    /** True for a response that is an extension to install, such as addons.mozilla.org's "Add to Firefox". */
    fun isExtension(response: WebResponse): Boolean {
        val type = response.headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value
        return type?.substringBefore(';')?.trim().equals(XPI_TYPE, ignoreCase = true)
    }

    // ---- Following the engine ----

    private fun install(url: String, method: String?, then: () -> Unit = {}) {
        val controller = runtime?.webExtensionController ?: return
        sources[url] = WebAddress.hostOf(url).takeIf { it.isNotEmpty() }
        controller.install(url, method).accept({ added ->
            sources.remove(url)
            then()
            refresh()
            if (added != null) notice = ExtensionNotice.Added(added)
        }, { error ->
            sources.remove(url)
            then()
            val code = (error as? WebExtension.InstallException)?.code
            // The person said no: nothing to tell them.
            if (code != WebExtension.InstallException.ErrorCodes.ERROR_USER_CANCELED) {
                notice = ExtensionNotice.Failed((error as? WebExtension.InstallException)?.extensionName, code)
            }
        })
    }

    private fun addDefaults(present: List<WebExtension>) {
        val controller = runtime?.webExtensionController ?: return
        for (default in DEFAULTS) {
            if (prefs?.getBoolean(OFFERED + default.id, false) == true) continue
            if (present.any { it.id == default.id }) {
                prefs?.edit { putBoolean(OFFERED + default.id, true) }
                if (default.id == UBLOCK_ID) InsecureSites.backgroundStarted(UBLOCK_ID) { ContentBlockerStart.release() }
                continue
            }
            addingByDefault += default.id
            controller.install(default.location, null).accept({ added ->
                addingByDefault -= default.id
                prefs?.edit { putBoolean(OFFERED + default.id, true) }
                if (added != null && default.privateTabs && !added.metaData.allowedInPrivateBrowsing) {
                    controller.setAllowedInPrivateBrowsing(added, true).accept({ refresh() }, { refresh() })
                }
                refresh()
                // Pages wait until it holds their requests itself.
                if (default.id == UBLOCK_ID) InsecureSites.backgroundStarted(UBLOCK_ID) { ContentBlockerStart.release() }
            }, {
                // Tried again at the next start.
                addingByDefault -= default.id
                if (default.id == UBLOCK_ID) ContentBlockerStart.release()
            })
        }
    }

    private fun dueForUpdates(): Boolean = updateChecks().due(System.currentTimeMillis())

    private fun updateChecks(): UpdateChecks = prefs?.let {
        UpdateChecks(
            lastSuccess = it.getLong(LAST_UPDATE_CHECK, 0),
            failures = it.getInt(UPDATE_FAILURES, 0),
            lastFailure = it.getLong(LAST_UPDATE_FAILURE, 0),
            firstFailure = it.getLong(FIRST_UPDATE_FAILURE, 0),
            told = it.getBoolean(UPDATE_FAILURE_TOLD, false),
        )
    } ?: UpdateChecks()

    private fun saveUpdateChecks(checks: UpdateChecks) {
        prefs?.edit {
            putLong(LAST_UPDATE_CHECK, checks.lastSuccess)
            putInt(UPDATE_FAILURES, checks.failures)
            putLong(LAST_UPDATE_FAILURE, checks.lastFailure)
            putLong(FIRST_UPDATE_FAILURE, checks.firstFailure)
            putBoolean(UPDATE_FAILURE_TOLD, checks.told)
        }
    }

    private fun refresh() {
        runtime?.webExtensionController?.list()?.accept({ show(it.orEmpty()) }, {})
    }

    private fun show(all: List<WebExtension>) {
        // Okapi's own built-in extension is part of the browser. Any other is listed, and gated.
        val shown = all.filter { it.id != PageBridge.ID }.sortedBy { it.metaData.name?.lowercase() ?: it.id }
        shown.forEach { extension ->
            extension.setActionDelegate(Actions)
            extension.setTabDelegate(NewPages)
        }
        installed.clear()
        installed += shown
        // An extension that is gone or off has no button.
        val on = shown.filter { it.metaData.enabled }.map { it.id }.toSet()
        actions.keys.retainAll(on)
        pageActions.keys.retainAll(on)
        // A removed extension's buttons go, so one installed again is heard again; and each
        // open page hears from an extension added since it opened.
        val present = shown.map { it.id }.toSet()
        tabButtons.values.forEach { buttons ->
            buttons.heard.retainAll(present)
            buttons.browser.keys.retainAll(present)
            buttons.page.keys.retainAll(present)
        }
        tabButtons.keys.filter { it.isOpen }.forEach(::hearButtons)
        pages.filter { page -> shown.none { it.id == page.extension.id && it.metaData.enabled } }.forEach { closePagesOf(it.extension.id) }
    }

    private fun closePagesOf(id: String) {
        if (popup?.extension?.id == id) closePopup()
        pages.filter { it.extension.id == id }.forEach {
            it.session.closeShown()
            pages.remove(it)
        }
        endAsksWhenClosed()
    }

    private fun close(session: GeckoSession) {
        if (session == popup?.session) {
            closePopup()
        } else {
            pages.firstOrNull { it.session == session }?.let {
                pages.remove(it)
                session.closeShown()
                endAsksWhenClosed()
            }
        }
    }

    /** A dialog or file field outlives no extension page: with none open, it goes. */
    private fun endAsksWhenClosed() {
        if (popup != null || pages.isNotEmpty()) return
        prompt?.dismiss()
        prompt = null
        fileField?.cancel()
        fileField = null
    }

    /** A session for one of [extension]'s pages. It isn't any Profile's: the page is the extension's own. */
    private fun newSession(extension: WebExtension): GeckoSession = GeckoSession().apply {
        navigationDelegate = Navigation
        contentDelegate = Content
        promptDelegate = Prompts
        open(checkNotNull(runtime))
        webExtensionController.setTabDelegate(extension, PageTabs)
    }

    private object Actions : WebExtension.ActionDelegate {
        override fun onBrowserAction(extension: WebExtension, session: GeckoSession?, action: WebExtension.Action) {
            if (session == null) actions[extension.id] = action else heard(session) { it.browser[extension.id] = action }
        }

        override fun onPageAction(extension: WebExtension, session: GeckoSession?, action: WebExtension.Action) {
            if (session == null) pageActions[extension.id] = action else heard(session) { it.page[extension.id] = action }
        }

        private fun heard(session: GeckoSession, change: (TabButtons) -> Unit) {
            change(tabButtons.getOrPut(session) { TabButtons() })
            tabButtonsChanged++
        }

        override fun onTogglePopup(extension: WebExtension, action: WebExtension.Action): GeckoResult<GeckoSession>? {
            if (popup?.extension?.id == extension.id) {
                closePopup()
                return null
            }
            return onOpenPopup(extension, action)
        }

        override fun onOpenPopup(extension: WebExtension, action: WebExtension.Action): GeckoResult<GeckoSession> {
            popup?.session?.closeShown()
            val page = ExtensionPage(extension, newSession(extension))
            opensInFocusedWindow()
            popup = page
            return GeckoResult.fromValue(page.session)
        }
    }

    private object NewPages : WebExtension.TabDelegate {
        override fun onNewTab(source: WebExtension, createDetails: WebExtension.CreateTabDetails): GeckoResult<GeckoSession>? {
            val url = createDetails.url ?: return null
            // A web page opens as a Tab of the Active Profile, where the person browses.
            if (WebAddress.isWebScheme(WebAddress.schemeOf(url))) {
                openWeb(url, createDetails.cookieStoreId == PRIVATE_STORE)
                closePopup()
                return null
            }
            // GeckoView hands over the address but leaves loading it to the app.
            val session = newSession(source)
            session.loadUri(url)
            opensInFocusedWindow()
            pages += ExtensionPage(source, session)
            return GeckoResult.fromValue(session)
        }

        override fun onOpenOptionsPage(source: WebExtension) = openSettings(source)
    }

    private object PageTabs : WebExtension.SessionTabDelegate {
        override fun onCloseTab(source: WebExtension?, session: GeckoSession): GeckoResult<AllowOrDeny> {
            close(session)
            return GeckoResult.allow()
        }
    }

    /** Their pages stay theirs: a link to a web page opens in a Tab instead, and nothing else loads. */
    private object Navigation : NavigationDelegate {
        override fun onLoadRequest(session: GeckoSession, request: NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> {
            val scheme = WebAddress.schemeOf(request.uri)
            if (scheme.equals(EXTENSION_SCHEME, ignoreCase = true)) return GeckoResult.allow()
            if (WebAddress.isWebScheme(scheme)) {
                openWeb(request.uri, false)
                closePopup()
                closePages()
            }
            return GeckoResult.deny()
        }

        override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? = null
    }

    private object Content : ContentDelegate {
        override fun onCloseRequest(session: GeckoSession) = close(session)

        /** A file it made, such as a backup or exported settings. Okapi asks where to save it. */
        override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
            (fileToSave?.source as? DownloadSource.Response)?.discard()
            fileToSave = DownloadRequest.of(response, null)
        }

        override fun onCrash(session: GeckoSession) = close(session)

        override fun onKill(session: GeckoSession) = close(session)
    }

    /** Their dialogs and file fields, shown by Okapi as a page's are, one at a time. */
    private object Prompts : PromptDelegate {
        private fun <P : PromptDelegate.BasePrompt> show(prompt: P, make: (PromptAnswer<P>) -> PagePrompt): GeckoResult<PromptResponse> {
            val answer = PromptAnswer(prompt)
            if (this@Extensions.prompt != null || fileField != null) {
                answer.dismiss()
                return answer.result
            }
            val shown = make(answer)
            prompt.delegate = object : PromptDelegate.PromptInstanceDelegate {
                override fun onPromptDismiss(prompt: PromptDelegate.BasePrompt) {
                    if (this@Extensions.prompt === shown) this@Extensions.prompt = null
                }
            }
            this@Extensions.prompt = shown
            return answer.result
        }

        override fun onAlertPrompt(session: GeckoSession, prompt: PromptDelegate.AlertPrompt) = show(prompt) { PagePrompt.Alert(it) }

        override fun onButtonPrompt(session: GeckoSession, prompt: PromptDelegate.ButtonPrompt) = show(prompt) { PagePrompt.Confirm(it) }

        override fun onTextPrompt(session: GeckoSession, prompt: PromptDelegate.TextPrompt) = show(prompt) { PagePrompt.Text(it) }

        override fun onChoicePrompt(session: GeckoSession, prompt: PromptDelegate.ChoicePrompt) = show(prompt) { PagePrompt.Choice(it) }

        override fun onColorPrompt(session: GeckoSession, prompt: PromptDelegate.ColorPrompt) = show(prompt) { PagePrompt.Color(it) }

        override fun onFilePrompt(session: GeckoSession, prompt: PromptDelegate.FilePrompt): GeckoResult<PromptResponse> {
            val answer = PromptAnswer(prompt)
            val app = context
            if (this@Extensions.prompt != null || fileField != null || app == null || prompt.type != PromptDelegate.FilePrompt.Type.SINGLE) {
                answer.dismiss()
            } else {
                fileField = FileChooserAsk(app, answer)
            }
            return answer.result
        }
    }

    /** The engine asks before an extension gets permissions. Okapi asks the person, one question at a time. */
    private object Asks : WebExtensionController.PromptDelegate {
        override fun onInstallPromptRequest(
            extension: WebExtension,
            permissions: Array<out String>,
            origins: Array<out String>,
            dataCollectionPermissions: Array<out String>,
        ): GeckoResult<WebExtension.PermissionPromptResponse> {
            val default = DEFAULTS.firstOrNull { it.id == extension.id && it.id in addingByDefault }
            if (default != null) return GeckoResult.fromValue(WebExtension.PermissionPromptResponse(true, default.privateTabs, false))
            val answer = GeckoResult<WebExtension.PermissionPromptResponse>()
            if (ask != null) {
                answer.complete(WebExtension.PermissionPromptResponse(false, false, false))
                return answer
            }
            // The engine names the address it installs from; with one install under way, it is that one.
            val source = if (extension.location in sources) sources[extension.location] else sources.values.singleOrNull()
            // Whether Mozilla's Recommended program reviews it, from the signature of its file.
            val recommended = extension.metaData.isRecommended
            ask = ExtensionAsk.Add(extension, ExtensionPermissions.of(permissions, origins, dataCollectionPermissions), source, recommended) { add, privateTabs ->
                ask = null
                answer.complete(WebExtension.PermissionPromptResponse(add, privateTabs, false))
            }
            return answer
        }

        override fun onUpdatePrompt(
            extension: WebExtension,
            newPermissions: Array<out String>,
            newOrigins: Array<out String>,
            newDataCollectionPermissions: Array<out String>,
        ): GeckoResult<AllowOrDeny> = askToAllow(extension, newPermissions, newOrigins, newDataCollectionPermissions, update = true)

        override fun onOptionalPrompt(
            extension: WebExtension,
            permissions: Array<out String>,
            origins: Array<out String>,
            dataCollectionPermissions: Array<out String>,
        ): GeckoResult<AllowOrDeny> = askToAllow(extension, permissions, origins, dataCollectionPermissions, update = false)

        private fun askToAllow(
            extension: WebExtension,
            permissions: Array<out String>,
            origins: Array<out String>,
            data: Array<out String>,
            update: Boolean,
        ): GeckoResult<AllowOrDeny> {
            val answer = GeckoResult<AllowOrDeny>()
            if (ask != null) {
                answer.complete(AllowOrDeny.DENY)
                return answer
            }
            // A limited extension that may read cookies reads every Profile's: its limit ends.
            val endsLimit = limits.isLimited(extension.id) && !ExtensionLimits.canLimit(permissions.toList())
            ask = ExtensionAsk.Allow(extension, ExtensionPermissions.of(permissions, origins, data), update, endsLimit) { allow ->
                ask = null
                if (allow && endsLimit) forgetLimit(extension.id)
                answer.complete(if (allow) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
            }
            return answer
        }
    }

    /** Any install, removal or change, from the person or from an update: the list is read again. */
    private object Changes : WebExtensionController.AddonManagerDelegate {
        override fun onInstalled(extension: WebExtension) = refresh()

        override fun onUninstalled(extension: WebExtension) = refresh()

        override fun onEnabled(extension: WebExtension) = refresh()

        override fun onDisabled(extension: WebExtension) = refresh()

        override fun onOptionalPermissionsChanged(extension: WebExtension) = refresh()
    }

    private const val UBLOCK_ID = "uBlock0@raymondhill.net"

    /** The cookie store an extension names in `tabs.create` for a private tab. */
    private const val PRIVATE_STORE = "firefox-private"

    /** The list Brave also uses to hide cookie notices. uBlock Origin knows this address as its stock list. */
    private const val COOKIE_NOTICE_LIST = "https://ublockorigin.github.io/uAssets/thirdparties/easylist-cookies.txt"
    private const val COOKIE_NOTICE_LIST_TITLE = "EasyList – Cookie Notices"

    /** uBlock Origin's page that shows a list with a Subscribe button, under its [baseUrl]. */
    internal fun cookieNoticesAddress(baseUrl: String): String =
        baseUrl.trimEnd('/') + "/asset-viewer.html?url=" + URLEncoder.encode(COOKIE_NOTICE_LIST, "UTF-8") +
            "&title=" + URLEncoder.encode(COOKIE_NOTICE_LIST_TITLE, "UTF-8") + "&subscribe=1"

    private const val PREFS = "extensions"
    private const val OFFERED = "default-offered:"
    private const val LAST_UPDATE_CHECK = "last-update-check"
    private const val UPDATE_FAILURES = "update-failures"
    private const val LAST_UPDATE_FAILURE = "last-update-failure"
    private const val FIRST_UPDATE_FAILURE = "first-update-failure"
    private const val UPDATE_FAILURE_TOLD = "update-failure-told"
    private const val EXTENSION_SCHEME = "moz-extension"
    private const val XPI_TYPE = "application/x-xpinstall"

    /** Mozilla's site for extensions, where Okapi's "Find extensions" leads. */
    const val ADDONS_HOST = "addons.mozilla.org"
}

/** An extension Okapi installs on the first start, from the signed file at [location] in the APK. */
data class DefaultExtension(val id: String, val location: String, val privateTabs: Boolean)

/** One of an extension's own pages, shown by Okapi: its popup, or a page such as its settings. */
class ExtensionPage(val extension: WebExtension, val session: GeckoSession)

/** A question about an extension that waits for the person. */
sealed class ExtensionAsk {
    abstract val extension: WebExtension
    abstract val permissions: ExtensionPermissions

    /**
     * Add it? It works in Private Tabs only if the person says so. [source] is the site it comes
     * from, or null for a file or a source the engine didn't name.
     */
    class Add(
        override val extension: WebExtension,
        override val permissions: ExtensionPermissions,
        val source: String?,
        /** In Mozilla's Recommended program, whose reviewers check each of its updates. */
        val recommended: Boolean,
        val answer: (add: Boolean, privateTabs: Boolean) -> Unit,
    ) : ExtensionAsk()

    /** An update ([update]) or the extension itself asks for more than it has. */
    class Allow(
        override val extension: WebExtension,
        override val permissions: ExtensionPermissions,
        val update: Boolean,
        /** Allowing it ends the extension's limit to some Profiles, as it asks for cookies. */
        val endsLimit: Boolean,
        val answer: (Boolean) -> Unit,
    ) : ExtensionAsk()
}

/** Something about extensions that the person should hear about. */
sealed class ExtensionNotice {
    class Added(val extension: WebExtension) : ExtensionNotice()

    /** An install that failed: [name] when the engine knows it, and GeckoView's error code. */
    class Failed(val name: String?, val code: Int?) : ExtensionNotice()

    /** Checking for updates is done: [count] updated now, and [waiting] that update at the next start. */
    class Updated(val count: Int, val waiting: Int) : ExtensionNotice()

    /** A file an extension made, [name], couldn't be written where the person chose. */
    class SaveFailed(val name: String) : ExtensionNotice()

    /** addons.mozilla.org couldn't be asked about at least one extension. */
    data object UpdateCheckFailed : ExtensionNotice()
}
