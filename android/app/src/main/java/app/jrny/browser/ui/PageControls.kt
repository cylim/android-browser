package app.jrny.browser.ui

import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.background
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.toArgb
import app.jrny.browser.R
import app.jrny.browser.ShortcutKeys
import app.jrny.browser.tab.HistoryPage
import app.jrny.browser.tab.Tab
import kotlinx.coroutines.channels.Channel
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import java.util.WeakHashMap

/** The Tab's page, or the "page stopped working" screen after its content process died. */
@Composable
fun PageView(
    tab: Tab,
    modifier: Modifier = Modifier,
    /**
     * True while something opaque, the Start Page, lies over the whole page: the page is then
     * left out of what a screen reader reads and of where the keyboard's focus moves.
     */
    covered: Boolean = false,
    /** Closes the Tab, or the window it is in, from the "page stopped working" screen; [closeLabel] says which. */
    onClose: (() -> Unit)? = null,
    @androidx.annotation.StringRes closeLabel: Int = R.string.close_tab,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    // Shown, or shown again with a new session: a page Android ended meanwhile loads again.
    LaunchedEffect(tab, tab.session) { tab.showing() }
    // The page's own Print button (`window.print()`).
    val context = LocalContext.current
    LaunchedEffect(tab, tab.pagePrint) {
        val asked = tab.takePagePrint() ?: return@LaunchedEffect
        Sharing.printPdf(context, Sharing.printName(context, tab), asked.pdf) {
            asked.finish(printed = true)
            tab.printEnded()
        }
    }
    PageTakesFocus(tab, covered)
    // In the page's color where the engine has drawn nothing yet: GeckoView's own cover
    // (coverUntilFirstPaint) can't color a TextureView, so a new view would show the window
    // behind it until the page's first frame.
    Box(modifier.testTag("page").background(MaterialTheme.colorScheme.surface)) {
        // A new session replaces a dead one (Tab.replaceDeadSession), so key the view on it.
        // While the page shows a video fullscreen, it is shown over the whole window instead, and
        // this view stays without it: removed, the view would take the page's focus with it, and
        // the engine would end fullscreen. A new window's session can be shown only once the
        // engine has opened it.
        val fullscreen = tab.fullscreen != null
        if (!tab.opening) key(tab.session) {
            // A link dropped on the page opens in this Tab (SPEC, "Drag and drop").
            SessionHost(tab.session, shows = !fullscreen, covered = covered, onPull = if (LocalPullToRefresh.current) tab::reload else null, onLinkDropped = { tab.load(it) })
        }
        // Reader view over the page, which stays loaded beneath it (SPEC, "Reader view").
        val reader = tab.reader
        if (reader != null && !fullscreen) key(reader.session) {
            SessionHost(reader.session, Modifier.testTag("reader-page"), covered = covered)
        }
        // Floats over the page.
        overlay()
        if (tab.crashed) CrashedPage(tab, onClose, closeLabel)
    }
}

/**
 * Gives the page on screen its window's focus whenever nothing else there has it, as in other
 * browsers ([ShortcutKeys] holds it only while nothing else wants it). Otherwise the first tap on
 * the page gives it, and a page that is busy can handle the tap before it hears of the focus: the
 * engine then refuses what it gives only to the focused page, such as fullscreen. Reader view,
 * while it is open, takes it instead of the page under it.
 *
 * Not while the "page stopped working" screen shows, whose buttons keys must reach: nothing has
 * the focus then, so the page takes it once it is loaded again. Not for a keyboard or a D-pad
 * either, which the page would keep: they move the focus there themselves. Nor with TalkBack,
 * whose place on the screen would move along. And only in the window the person uses: of two
 * windows, the other one's page would take the engine's focus from it.
 */
@Composable
private fun PageTakesFocus(tab: Tab, covered: Boolean) {
    val session = tab.reader?.session ?: tab.session
    val touch = LocalInputModeManager.current.inputMode == InputMode.Touch
    val may = touch && !rememberTalkBack() && !covered && !tab.opening && tab.url != null
    val takes = may && LocalWindowInfo.current.isWindowFocused
    val window = LocalView.current
    // The page view that last had the focus, until something else takes it. A view that leaves the
    // window with the focus, as Reader view's does when it closes and a page's when it crashes,
    // makes Android give the focus to the first view that takes it: the address field, which would
    // bring the keyboard up.
    val last = remember { arrayOfNulls<View>(1) }
    val freed = remember { Channel<Unit>(Channel.CONFLATED) }
    fun free(holder: View?) = holder == null || holder is ShortcutKeys || last[0]?.isAttachedToWindow == false
    // Also while a menu or a dialog has the window's focus: what it does can take a page away.
    DisposableEffect(window) {
        val listener = ViewTreeObserver.OnGlobalFocusChangeListener { _, holder ->
            if (holder is PageGeckoView) last[0] = holder else if (free(holder)) freed.trySend(Unit) else last[0] = null
        }
        window.viewTreeObserver.addOnGlobalFocusChangeListener(listener)
        onDispose { window.viewTreeObserver.removeOnGlobalFocusChangeListener(listener) }
    }
    LaunchedEffect(session, may, takes, tab.crashed) {
        // Whoever takes the focus from here on, such as an empty Tab's address field, keeps it. A
        // page that still has it, as one whose address goes for a moment does, stays the last.
        if (!may) last[0] = window.rootView.findFocus() as? PageGeckoView
        if (!takes) return@LaunchedEffect
        freed.trySend(Unit)
        for (once in freed) {
            // By the next frame a page just shown is laid out: a view with no size takes no focus.
            // What asked for the focus meanwhile, such as another field, has it by then.
            withFrameNanos {}
            val holder = window.rootView.findFocus()
            if (tab.crashed) {
                val left = last[0]?.isAttachedToWindow == false
                last[0] = null
                if (left) holder?.clearFocus()
                continue
            }
            val under = tab.reader != null && holder != null && holder === SessionViews.viewOf(tab.session)
            if (free(holder) || under) SessionViews.viewOf(session)?.requestFocus()
        }
    }
}

/** Whether pulling down on a page scrolled to its top reloads it: the setting (SPEC, "Pull to refresh"). */
val LocalPullToRefresh = staticCompositionLocalOf { false }

/**
 * Which GeckoView shows each session. A session can be in one view at a time, and moves to a new
 * one when the window switches layouts, so the view it leaves gives it up first.
 */
internal object SessionViews {
    private val shown = WeakHashMap<GeckoSession, GeckoView>()

    fun show(view: GeckoView, session: GeckoSession) {
        if (view.session == session && shown[session] === view) return
        val before = shown[session]?.takeIf { it !== view && it.session == session }
        // The focus goes with the page, and the engine never hears that the page lost it on the
        // way: it refuses fullscreen to a page it doesn't take as focused, so the move to the
        // fullscreen view would end the fullscreen the page has just asked for.
        val focused = before?.hasFocus() == true
        if (before is PageGeckoView) before.handOver() else before?.releaseSession()
        if (view.session != null) release(view)
        view.setSession(session)
        session.setActive(true)
        shown[session] = view
        if (focused && !view.requestFocus()) view.post { if (view.session == session) view.requestFocus() }
    }

    fun release(view: GeckoView) {
        val session = view.session ?: return
        view.releaseSession()
        if (shown[session] === view) {
            shown.remove(session)
            session.setActive(false)
        }
    }

    /** The view showing [session] now, or null. */
    fun viewOf(session: GeckoSession): GeckoView? = shown[session]?.takeIf { it.session == session }
}

/** Gives the keyboard's focus to [tab]'s page, as after Go in the address field. */
fun focusPage(tab: Tab) {
    SessionViews.viewOf(tab.session)?.requestFocus()
}

/**
 * Shows [session] in a GeckoView, unless [shows] is false: another view shows it then. With
 * [onPull], it sits in a pull-to-refresh layout, which takes a pull only when the page can't
 * scroll up and doesn't take the touch itself ([PageGeckoView]).
 *
 * The view draws into a TextureView, so it is clipped to the page's rounded corners and lies
 * under whatever floats over the page, like any other view.
 */
@Composable
internal fun SessionHost(
    session: GeckoSession,
    modifier: Modifier = Modifier,
    shows: Boolean = true,
    covered: Boolean = false,
    onPull: (() -> Unit)? = null,
    onLinkDropped: ((String) -> Unit)? = null,
) {
    val accent = MaterialTheme.colorScheme.primary.toArgb()
    val background = MaterialTheme.colorScheme.surface.toArgb()
    val bar = LocalDynamicBar.current
    val privateFill = LocalPrivatePasswordFill.current
    AndroidView(
        factory = { context ->
            val view = PageGeckoView(context).apply {
                setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW)
                keepOneSurface()
                coverUntilFirstPaint(background)
                tag = "page-view"
            }
            PullToRefreshLayout(context, view)
        },
        // Hidden from a screen reader while covered. Set each time, as the session can move to
        // another layout or be shown again later.
        update = { layout ->
            val view = layout.page
            if (shows) SessionViews.show(view, session)
            pageAutofill(view, session.settings.usePrivateMode, privateFill)
            // Read here, so the engine hears each change of the bar's height and place.
            view.bar = bar
            bar?.run { heightPx; drawnPx; overlaid; atTop }
            view.applyBar()
            view.moveWithBar()
            view.setOnDragListener(onLinkDropped?.let(LinkDrop::pageListener))
            view.importantForAccessibility =
                if (covered) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            layout.isEnabled = onPull != null && !covered
            layout.setColorSchemeColors(accent)
            layout.setOnRefreshListener {
                onPull?.invoke()
                // The load's own progress bar shows from here.
                layout.isRefreshing = false
            }
        },
        onRelease = { layout -> SessionViews.release(layout.page) },
        // Out of the keyboard's focus order while covered. Only moving focus skips it: the page
        // can still be handed focus directly, as the address field does after Go.
        modifier = modifier.fillMaxSize().focusProperties { canFocus = !covered },
    )
}

/**
 * Says which site's page stopped working, and offers to load it again or to close it. It is
 * drawn over the page view, so it shows wherever the Tab's page does: the browser window, the
 * second window, a Custom Tab or a page's own window. The host is written left to right.
 */
@Composable
private fun CrashedPage(tab: Tab, onClose: (() -> Unit)?, @androidx.annotation.StringRes closeLabel: Int) {
    Surface(Modifier.fillMaxSize().testTag("page-crashed")) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxSize().padding(32.dp),
        ) {
            val host = tab.displayHost
            if (host.isNotEmpty()) {
                Text(
                    labelsInOrder(host),
                    style = MaterialTheme.typography.titleMedium.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(bottom = 8.dp).testTag("page-crashed-site"),
                )
            }
            Text(stringResource(R.string.page_crashed), textAlign = TextAlign.Center)
            Button(onClick = tab::reload, modifier = Modifier.padding(top = 16.dp)) {
                Text(stringResource(R.string.reload))
            }
            if (onClose != null) {
                androidx.compose.material3.OutlinedButton(onClick = onClose, modifier = Modifier.padding(top = 8.dp).testTag("page-crashed-close")) {
                    Text(stringResource(closeLabel))
                }
            }
        }
    }
}

/**
 * A thin bar showing load progress, shown only while the page loads, or waits for uBlock Origin
 * at the first start (SPEC, "uBlock Origin, installed by default").
 */
@Composable
fun LoadProgress(tab: Tab, modifier: Modifier = Modifier) =
    if (tab.waitsForContentBlocker) LoadProgress(true, 0, modifier) else LoadProgress(tab.isLoading, tab.progress, modifier)

/**
 * The load's [progress] while [loading]. Until the site answers, the engine reports 15% at most
 * and then nothing, so a server that is slow to send its first byte would leave a sliver that
 * doesn't move: the bar runs across the whole width instead, as Chrome's does, so the person
 * sees at once that the page is on its way.
 */
@Composable
internal fun LoadProgress(loading: Boolean, progress: Int, modifier: Modifier = Modifier) {
    if (!loading) return
    ProgressLine(if (progress < ANSWERED_PROGRESS) null else progress / 100f, modifier.fillMaxWidth().height(2.dp).testTag("load-progress"))
}

/**
 * Material's progress bar, which runs when [progress] is null. Material's own reaches 10 dp
 * further up and down for a screen reader, which cuts that much from the buttons beside it.
 * This one is told at the size it has.
 */
@Composable
internal fun ProgressLine(progress: Float?, modifier: Modifier = Modifier) {
    val range = progress?.let { ProgressBarRangeInfo(it, 0f..1f) } ?: ProgressBarRangeInfo.Indeterminate
    Box(modifier.semantics { progressBarRangeInfo = range }) {
        val bar = Modifier.fillMaxWidth().clearAndSetSemantics {}
        if (progress == null) LinearProgressIndicator(modifier = bar) else LinearProgressIndicator(progress = { progress }, modifier = bar)
    }
}

/** What GeckoView reports once the site's answer arrives and the page's address changes (GeckoViewProgress). */
private const val ANSWERED_PROGRESS = 30

@Composable
fun BackButton(tab: Tab) = HistoryButton(tab, forward = false)

@Composable
fun ForwardButton(tab: Tab) = HistoryButton(tab, forward = true)

/**
 * Back or Forward. Holding it, its right click or a screen reader's "More actions" lists the
 * pages it goes to, nearest first, as in Firefox and Chrome, and picking one goes there at once
 * (SPEC, "Tabs"). The list lives in the Tab's memory only, a Private Tab's too.
 */
@Composable
private fun HistoryButton(tab: Tab, forward: Boolean) {
    val enabled = if (forward) tab.canGoForward else tab.canGoBack
    val step = if (forward) tab::goForward else tab::goBack
    var pages by remember { mutableStateOf<List<HistoryPage>>(emptyList()) }
    Box {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .then(
                    if (enabled) {
                        Modifier.holdForMenu(onMenu = { pages = tab.historyPages(forward) }, onClick = step)
                    } else {
                        Modifier.semantics(mergeDescendants = true) {
                            role = Role.Button
                            disabled()
                        }
                    },
                )
                .testTag(if (forward) "forward" else "back"),
        ) {
            Icon(
                if (forward) Icons.AutoMirrored.Filled.ArrowForward else Icons.AutoMirrored.Filled.ArrowBack,
                stringResource(if (forward) R.string.forward else R.string.back),
                tint = LocalContentColor.current.copy(alpha = if (enabled) 1f else 0.38f),
            )
        }
        DropdownMenu(expanded = pages.isNotEmpty(), onDismissRequest = { pages = emptyList() }, modifier = Modifier.testTag("history-list")) {
            pages.forEach { page ->
                // The site under the title, so two pages with one title tell apart.
                val site = app.jrny.browser.tab.displayHost(page.url).takeIf { page.title.isNotBlank() && it.isNotEmpty() }
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(page.title.ifBlank { page.url }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (site != null) {
                                Text(
                                    labelsInOrder(site),
                                    style = MaterialTheme.typography.bodySmall.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.StartEllipsis,
                                    modifier = Modifier.testTag("history-${page.index}-site"),
                                )
                            }
                        }
                    },
                    onClick = {
                        pages = emptyList()
                        tab.goToHistory(page)
                    },
                    modifier = Modifier.testTag("history-${page.index}"),
                )
            }
        }
    }
}

/** Stop while the page loads, otherwise reload. */
@Composable
fun ReloadOrStopButton(tab: Tab) {
    if (tab.isLoading) {
        IconButton(onClick = tab::stop) {
            Icon(Icons.Filled.Close, stringResource(R.string.stop))
        }
    } else {
        IconButton(onClick = tab::reload, enabled = tab.url != null) {
            Icon(Icons.Filled.Refresh, stringResource(R.string.reload))
        }
    }
}
