package app.jrny.browser.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.union
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import app.jrny.browser.profile.Profile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.delay
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.tab.Tab

/** The Bottom Bar's address field is a pill. */
private val FIELD_SHAPE = RoundedCornerShape(24.dp)

/** Space above the controls, and the least space below them. */
private val BAR_GAP = 8.dp

/** Icon buttons are 48dp with a 24dp icon, so 4dp puts the outer icons 16dp from the screen edges. */
private val BAR_SIDE_PADDING = 4.dp

/** Five suggestion rows; more scroll. */
private val SUGGESTIONS_MAX_HEIGHT = 288.dp

/** Below a panel's last row, so it can scroll clear of the gesture handle. */
private val PANEL_BOTTOM_SPACE = 24.dp

/** Between the Incoming Link prompt and the page's edges. */
private val PROMPT_GAP = 16.dp

/** How long the Bottom Bar takes to slide the rest of the way in or out. */
private const val BAR_SLIDE_MS = 150

/** How long after a page has loaded its picture is taken for the grid: time for it to draw. */
private const val PREVIEW_AFTER_LOAD_MS = 1_000L

/** Between the Tab Overview's cards and the screen's sides. */
private val OVERVIEW_GUTTER = 8.dp
private val OVERVIEW_ROW_SHAPE = RoundedCornerShape(12.dp)

/**
 * The narrow-window layout: the page, with back, the Active Profile's avatar, the address field
 * (reload sits inside it), the Tab count and the page menu along the bottom (SPEC, "Bottom Bar").
 * Forward has its own button only where there's room; otherwise it's in the page menu.
 * Swiping along the bar switches Tabs, and the Tab count opens the Tab Overview. It runs edge to
 * edge: the page starts at the top edge (only a status bar kept under a camera cutout pushes it
 * down), and the bar leaves just enough room below for the gesture handle.
 */
@Composable
fun BottomBarLayout(
    tab: Tab,
    tabs: TabsUi,
    profiles: ProfilesUi,
    slots: WindowSlots,
    /** False in a narrow window, where Forward is in the page menu instead. */
    showForward: Boolean,
    editingAddress: Boolean = false,
    /** True when the person put the address bar at the top (SPEC, "Bottom Bar"). */
    onTop: Boolean = false,
) {
    var sheet by rememberSaveable { mutableStateOf(false) }
    var overview by rememberSaveable { mutableStateOf(false) }
    // A link from another app shows at once, not behind the Tab Overview.
    LaunchedEffect(tabs.incomingLink) { if (tabs.incomingLink) overview = false }
    // The Tab Overview replaces the page and the bar. Left underneath, they would still take
    // keyboard focus and be read by a screen reader.
    val panel = slots.panel
    if (overview) {
        TabOverview(tabs, profileTint(profiles.active), slots.undoPrompt, others = profiles.all.filter { it.id != profiles.active.id }, onClose = { overview = false })
    } else if (panel != null) {
        // Full screen, like the Tab Overview: clear of side buttons, cutouts and what's at the top,
        // with the list running to the bottom edge under the gesture handle.
        Surface(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .windowInsetsPadding(WindowInsets.tappableElement.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .padding(overviewTopSpace()),
            ) {
                panel(PaddingValues(bottom = PANEL_BOTTOM_SPACE))
                // "Undo" for what was just deleted in a panel, such as a Folder, over its foot.
                Box(Modifier.align(Alignment.BottomCenter).padding(PROMPT_GAP)) { slots.undoPrompt() }
            }
        }
    } else {
        BarAndPage(
            tab, tabs, profiles, slots, showForward, editingAddress, onTop,
            onProfiles = { sheet = true },
            // The grid shows the page as it is now: its picture is taken before the page goes, for
            // the list too, as the grid can be turned on in it. The page can't be captured once gone.
            onTabs = { capturePreview(tab, tabs.selected, tabs.keepPreview) { overview = true } },
        )
    }
    if (sheet) ProfileSheet(profiles, onDismiss = { sheet = false })
}

@Composable
private fun BarAndPage(
    tab: Tab,
    tabs: TabsUi,
    profiles: ProfilesUi,
    slots: WindowSlots,
    showForward: Boolean,
    editingAddress: Boolean,
    onTop: Boolean,
    onProfiles: () -> Unit,
    onTabs: () -> Unit,
) {
    // While the person uses the grid, a page that has loaded and drawn becomes its Tab's preview,
    // so a Tab left by a swipe along the bar has one too.
    val selected by rememberUpdatedState(tabs.selected)
    LaunchedEffect(tab, tab.isLoading, tab.url, tabs.grid) {
        if (!tabs.grid || tab.isLoading) return@LaunchedEffect
        delay(PREVIEW_AFTER_LOAD_MS)
        capturePreview(tab, selected, tabs.keepPreview)
    }
    // The bar slides away while the person scrolls the page down (SPEC, "Bottom Bar"), except
    // while something needs it, or the person, in view.
    val bar = remember { DynamicBar() }
    val talkBack = rememberTalkBack()
    val startPage = slots.startPage
    val density = LocalDensity.current
    // The keyboard pushes the bar up and the page's end with it, as before the bar slid.
    val keyboard = WindowInsets.ime.getBottom(density)
    val keepShown = editingAddress || slots.findBar != null || startPage != null || talkBack || tab.asks || tab.crashed ||
        tab.fullscreen != null || slots.suggestions != null || slots.pasteAndGo != null || keyboard > 0
    LaunchedEffect(keepShown) {
        bar.enabled = !keepShown
        if (keepShown) bar.show()
    }
    // At the top it slides up as far as the status bar, a freeform window's title bar or a cutout.
    val topInset = if (onTop) pageTopInsets().getTop(density) else 0
    val topInsetNow by rememberUpdatedState(topInset)
    SideEffect { bar.atTop = onTop }
    LaunchedEffect(onTop) { bar.show() }
    // Another Tab, another address, or a page starting to load shows the site's name again.
    LaunchedEffect(tab, tab.url) { bar.show() }
    LaunchedEffect(tab, tab.isLoading) { if (tab.isLoading) bar.show() }
    // The bar follows the finger, and eases the rest of the way once it is lifted.
    LaunchedEffect(bar) {
        snapshotFlow { bar.offsetPx to bar.dragging }.collectLatest { (target, dragging) ->
            if (dragging) {
                bar.drawnPx = target
            } else {
                animate(bar.drawnPx, target, animationSpec = tween(BAR_SLIDE_MS)) { value, _ -> bar.drawnPx = value }
            }
        }
    }
    val barHeight = with(density) { bar.heightPx.toDp() }
    val keyboardNow by rememberUpdatedState(keyboard)
    val barShown = with(density) { bar.shownPx.toDp() }
    // At the top, the page runs to the bottom edge, clear of 3-button navigation and the
    // keyboard, and what floats over it keeps clear of the gesture handle too.
    val buttons = WindowInsets.tappableElement.getBottom(density)
    val handle = if (keyboard > 0) 0 else (WindowInsets.navigationBars.getBottom(density) - buttons).coerceAtLeast(0)
    Box(
        Modifier
            .fillMaxSize()
            // 3-button navigation on the left or right of a landscape window. Zero with gestures.
            .windowInsetsPadding(WindowInsets.tappableElement.only(WindowInsetsSides.Horizontal))
            .testTag("bottom-bar-layout"),
    ) {
        // What floats over the page: the address field's suggestions, else the page's prompt, right
        // above the bar as far as it shows. "Paste and go" keeps the prompt on screen, above it,
        // so an "Undo" isn't hidden while it lasts.
        val floating: @Composable BoxScope.() -> Unit = {
            Box(Modifier.fillMaxSize().padding(bottom = if (bar.overlaid && !onTop) barShown else 0.dp)) {
                val suggestions = slots.suggestions ?: slots.pasteAndGo
                val offer: @Composable (Modifier) -> Unit = { modifier ->
                    if (suggestions != null) {
                        // What the address field offers, over the page and right next to the bar, tinted like it.
                        Surface(color = profileTint(profiles.active), modifier = modifier.fillMaxWidth()) {
                            suggestions(Modifier.heightIn(max = SUGGESTIONS_MAX_HEIGHT).padding(top = if (onTop) 0.dp else BAR_GAP, bottom = if (onTop) BAR_GAP else 0.dp))
                        }
                    }
                }
                val prompt: @Composable (Modifier) -> Unit = { modifier ->
                    if (slots.suggestions == null) Box(modifier.padding(PROMPT_GAP)) { slots.pagePrompt() }
                }
                if (onTop) {
                    offer(Modifier.align(Alignment.TopCenter))
                    prompt(Modifier.align(Alignment.BottomCenter).padding(bottom = with(density) { handle.toDp() }))
                } else {
                    Column(Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally) {
                        prompt(Modifier)
                        offer(Modifier)
                    }
                }
            }
        }
        // Under a bar at the top, the page has no status bar or title bar to keep clear of.
        val pageInsets = if (onTop) WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal) else pageTopInsets()
        // The page ends above the bar, and runs under it while the bar slides (DynamicBar).
        val pageEnd = if (onTop) {
            with(density) { maxOf(keyboard, buttons).toDp() }
        } else {
            with(density) { keyboard.toDp() } + if (bar.overlaid) 0.dp else barHeight
        }
        CompositionLocalProvider(LocalDynamicBar provides bar) {
            // At the top the page's layout starts under the status bar, and its view below the bar,
            // where the bar ends as it slides ([PageGeckoView.moveWithBar]).
            val pageTop = if (onTop) with(density) { topInset.toDp() } else 0.dp
            Box(Modifier.fillMaxSize().padding(top = pageTop, bottom = pageEnd)) {
                PageView(
                    tab,
                    Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(pageInsets),
                    covered = startPage != null,
                    onClose = { tabs.close(tabs.selected.id) },
                    overlay = if (startPage == null) floating else ({}),
                )
                if (startPage != null) {
                    // Runs up to the top edge, under a status bar kept for a cutout, with its content
                    // below it, and ends a gap above the bar.
                    startPage(PaddingValues(bottom = BAR_GAP + if (onTop) with(density) { handle.toDp() } else 0.dp), pageInsets)
                    Box(Modifier.fillMaxSize().windowInsetsPadding(pageInsets), content = floating)
                }
            }
        }
        // Tinted with the Active Profile's color, like the Sidebar.
        Surface(
            color = profileTint(profiles.active),
            modifier = Modifier
                .align(if (onTop) Alignment.TopCenter else Alignment.BottomCenter)
                // Its height over the page: what the keyboard pushes it up by is the page's own room.
                .onSizeChanged { bar.heightPx = (it.height - if (onTop) topInsetNow else keyboardNow).coerceAtLeast(0) }
                .offset { IntOffset(0, (if (onTop) -bar.drawnPx else bar.drawnPx).roundToInt()) }
                .testTag("bottom-bar-surface"),
        ) {
            Column(Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
                // On the edge next to the page.
                if (!onTop) LoadProgress(tab)
                val passwordLine = passwordLineFor(tab) && !editingAddress && slots.findBar == null
                if (passwordLine && !onTop) PasswordWarningLine()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        // Swiping along the bar switches to the next or previous Tab (SPEC, "Bottom Bar"),
                        // also across the address field, except while typing, when a drag moves the cursor.
                        .horizontalSwipe(tabs.selected.id, tabs.all, beforeChildren = !editingAddress) { step ->
                            tabs.neighbour(step)?.let { tabs.select(it.id) }
                        }
                        .then(
                            if (onTop) {
                                // Below the status bar, a freeform window's title bar or a camera cutout.
                                Modifier.windowInsetsPadding(pageTopInsets().only(WindowInsetsSides.Top))
                                    .padding(start = BAR_SIDE_PADDING, end = BAR_SIDE_PADDING, top = BAR_GAP, bottom = BAR_GAP)
                            } else {
                                Modifier.padding(start = BAR_SIDE_PADDING, end = BAR_SIDE_PADDING, top = BAR_GAP, bottom = bottomEdgeSpace(BAR_GAP))
                            },
                        )
                        .testTag("bottom-bar"),
                ) {
                    val findBar = slots.findBar
                    if (findBar != null) {
                        // Find in page takes the address bar's place, above the keyboard (SPEC, "Find in page").
                        findBar(Modifier.weight(1f), FIELD_SHAPE)
                    } else {
                        // While typing, back and forward give their room to the address field, so its
                        // hint shows whole beside the QR code and voice buttons (SPEC, "Bottom Bar").
                        if (!editingAddress) {
                            BackButton(tab)
                            if (showForward) ForwardButton(tab)
                        }
                        // The Profile sheet: switch, create, edit (SPEC, "Bottom Bar").
                        ProfileAvatar(profiles.active, onClickLabel = stringResource(R.string.switch_profile), onClick = onProfiles)
                        slots.addressField(Modifier.weight(1f), FIELD_SHAPE)
                        TabCountButton(tabs.all.size, onClick = onTabs)
                        slots.pageMenu()
                    }
                }
                if (passwordLine && onTop) PasswordWarningLine(Modifier.padding(bottom = BAR_GAP))
                if (onTop) LoadProgress(tab)
            }
        }
        // The status bar keeps the Profile's tint while the bar at the top slides up under it.
        if (onTop && bar.drawnPx > 0f) {
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(with(density) { topInset.toDp() }).background(profileTint(profiles.active)))
        }
    }
}

/**
 * The Tab Overview: all the Active Profile's Tabs, full screen over the page. Choosing a Tab shows
 * it; the bar at the bottom opens a new Tab or goes back to the page, as Back does. Above the
 * bar, closing a Tab offers "Undo" (SPEC, "Reopen closed Tab"). A Tab's row swipes away to close
 * it, and the bar's menu closes them all. The list's
 * text and close buttons line up with the bar's icons, [OVERVIEW_GUTTER] plus a row's own inset
 * from the screen's edges.
 */
@Composable
private fun TabOverview(tabs: TabsUi, tint: Color, undoPrompt: @Composable () -> Unit, others: List<Profile>, onClose: () -> Unit) {
    // It follows a back swipe, and the page shows again behind it (SPEC, "Layout").
    val back = rememberPredictiveBack(enabled = true, onBack = onClose)
    // Several Tabs picked at once (SPEC, "Select Tabs"). Back stops selecting first.
    val selection = rememberTabSelection(tabs.selected.profileId)
    Surface(color = tint, modifier = Modifier.fillMaxSize().backPreview(back).testTag("tab-overview")) {
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.tappableElement.only(WindowInsetsSides.Horizontal))
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
            ) {
                // The grid or the list, whichever the person picked last. Each Profile has its own,
                // so what was typed to find one Profile's Tabs doesn't show over another's.
                key(tabs.selected.profileId) { if (tabs.grid) {
                    TabGrid(
                        tabs,
                        selectedColor = MaterialTheme.colorScheme.surface,
                        contentPadding = PaddingValues(top = OVERVIEW_GUTTER, bottom = OVERVIEW_GUTTER) + overviewTopSpace(),
                        onChosen = onClose,
                        modifier = Modifier.weight(1f).padding(horizontal = OVERVIEW_GUTTER),
                        selection = selection,
                    )
                } else {
                    TabList(
                        tabs,
                        shape = OVERVIEW_ROW_SHAPE,
                        selectedColor = MaterialTheme.colorScheme.surface,
                        contentPadding = PaddingValues(top = OVERVIEW_GUTTER) + overviewTopSpace(),
                        onChosen = onClose,
                        modifier = Modifier.weight(1f).padding(horizontal = OVERVIEW_GUTTER),
                        swipeToClose = true,
                        selection = selection,
                    )
                } }
                // "Undo" for a Tab closed here, above the bar, as over the page.
                Box(Modifier.fillMaxWidth().padding(horizontal = PROMPT_GAP), contentAlignment = Alignment.Center) { undoPrompt() }
                if (selection.active) {
                    TabSelectionBar(
                        selection,
                        tabs,
                        others,
                        Modifier.padding(start = OVERVIEW_GUTTER, end = OVERVIEW_GUTTER, top = BAR_GAP, bottom = bottomEdgeSpace(BAR_GAP)),
                    )
                } else Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(
                        start = OVERVIEW_GUTTER + BAR_SIDE_PADDING,
                        end = OVERVIEW_GUTTER + BAR_SIDE_PADDING,
                        top = BAR_GAP,
                        bottom = bottomEdgeSpace(BAR_GAP),
                    ),
                ) {
                    IconButton(
                        onClick = {
                            tabs.open()
                            onClose()
                        },
                        modifier = Modifier.testTag("new-tab"),
                    ) {
                        Icon(Icons.Filled.Add, stringResource(R.string.open_new_tab))
                    }
                    Text(
                        pluralStringResource(R.plurals.tab_count, tabs.all.size, tabs.all.size),
                        style = MaterialTheme.typography.titleSmall,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                    IconToggleButton(checked = tabs.grid, onCheckedChange = tabs.setGrid, modifier = Modifier.leftOutOfAutofill().testTag("tab-grid-toggle")) {
                        Icon(JrnyIcons.GridView, stringResource(R.string.tab_grid))
                    }
                    OverviewMenu(tabs, onSelectTabs = { selection.start() })
                    TextButton(onClick = onClose, modifier = Modifier.testTag("close-overview")) {
                        Text(stringResource(R.string.done))
                    }
                }
            }
            // Rows that scroll up pass under the status bar, which the cutout keeps on screen: the
            // overview's color stays behind the clock and the icons.
            Spacer(
                Modifier.fillMaxWidth()
                    .windowInsetsTopHeight(WindowInsets.captionBar.union(WindowInsets.statusBars).union(WindowInsets.displayCutout))
                    .background(tint)
                    .testTag("overview-status-scrim"),
            )
        }
    }
}

/**
 * The Tab Overview's menu, and the Sidebar's beside its "Tabs" label: "Select Tabs", "Close
 * all Tabs", which asks first, and "Close Private Tabs" while the Profile has some. [button] opens it.
 */
@Composable
internal fun OverviewMenu(
    tabs: TabsUi,
    onSelectTabs: () -> Unit,
    button: @Composable (open: () -> Unit) -> Unit = { open ->
        IconButton(onClick = open, modifier = Modifier.testTag("overview-menu")) {
            Icon(Icons.Filled.MoreVert, stringResource(R.string.more))
        }
    },
) {
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    Box {
        button { menu = true }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(12.dp)) {
            HoldMenuItem(R.string.select_tabs, "select-tabs", Icons.Filled.Check, close = { menu = false }, onClick = onSelectTabs)
            DropdownMenuItem(
                text = { Text(stringResource(R.string.close_all_tabs)) },
                leadingIcon = { Icon(Icons.Filled.Close, contentDescription = null) },
                onClick = {
                    menu = false
                    confirm = true
                },
                modifier = Modifier.testTag("close-all-tabs"),
            )
            // Private Tabs end on their own, as in Chrome's and Firefox's private views, and the others stay.
            val privateIds = tabs.all.filter { it.isPrivate }.map { it.id }
            if (privateIds.isNotEmpty()) {
                HoldMenuItem(R.string.close_private_tabs, "close-private-tabs", JrnyIcons.Private, close = { menu = false }) { tabs.closeInactive(privateIds) }
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            modifier = Modifier.testTag("close-all-tabs-dialog"),
            title = { Text(pluralStringResource(R.plurals.close_all_tabs_title, tabs.all.size, tabs.all.size)) },
            text = { Text(stringResource(R.string.close_all_tabs_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirm = false
                        tabs.closeAll()
                    },
                    modifier = Modifier.testTag("confirm-close-all-tabs"),
                ) { Text(stringResource(R.string.close_all)) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/**
 * What the page keeps clear of at the top and sides: a freeform window's title bar (statusBars
 * doesn't include it), the status bar (zero while hidden; under a top cutout it shows), and the
 * display cutout.
 */
@Composable
private fun pageTopInsets(): WindowInsets =
    WindowInsets.captionBar.union(WindowInsets.statusBars)
        .union(WindowInsets.displayCutout.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))

/** Above the Tab Overview's list: a freeform window's title bar, a status bar kept under a top cutout, and the cutout. */
@Composable
private fun overviewTopSpace(): PaddingValues =
    WindowInsets.captionBar.union(WindowInsets.statusBars).union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Top)
        .asPaddingValues()

@Composable
internal operator fun PaddingValues.plus(other: PaddingValues): PaddingValues {
    val direction = LocalLayoutDirection.current
    return PaddingValues(
        start = calculateStartPadding(direction) + other.calculateStartPadding(direction),
        top = calculateTopPadding() + other.calculateTopPadding(),
        end = calculateEndPadding(direction) + other.calculateEndPadding(direction),
        bottom = calculateBottomPadding() + other.calculateBottomPadding(),
    )
}

/** The Profile sheet, from the Bottom Bar's avatar: the same list as the Sidebar's menu. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileSheet(profiles: ProfilesUi, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, dragHandle = { SheetHandle() }, modifier = Modifier.testTag("profile-sheet")) {
        // Many Profiles can outgrow the sheet, so the list scrolls.
        ProfileList(
            profiles,
            onDone = onDismiss,
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(bottom = BAR_GAP),
        )
    }
}
