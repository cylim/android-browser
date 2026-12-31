package app.jrny.browser

import android.content.Context
import android.widget.FrameLayout
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import android.view.ViewTreeObserver
import androidx.annotation.StringRes
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import app.jrny.browser.address.WebAddress
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabListOrder
import app.jrny.browser.tab.Zoom
import app.jrny.browser.ui.Panel

/**
 * The browser's keyboard shortcuts, Chrome's (SPEC, "Keyboard shortcuts"), and the mouse's Forward
 * button, which Android sends as [KeyEvent.KEYCODE_FORWARD]. They work while the page has the
 * keyboard's focus too: [ShortcutKeys] sees them before the keyboard app and any view do. Meta+/
 * lists them in Android's shortcut helper. [modifiers] are exactly the ones held, from [CTRL],
 * [SHIFT] and [ALT]; [tab] is the place in the Tab list that Ctrl and a digit goes to.
 */
enum class Shortcut(val keyCode: Int, val modifiers: Int, @StringRes val label: Int, val tab: Int? = null) {
    NewTab(KeyEvent.KEYCODE_T, CTRL, R.string.new_tab),
    NewPrivateTab(KeyEvent.KEYCODE_N, CTRL or SHIFT, R.string.new_private_tab),
    NewWindow(KeyEvent.KEYCODE_N, CTRL, R.string.new_window),
    CloseTab(KeyEvent.KEYCODE_W, CTRL, R.string.close_tab),
    ReopenClosedTab(KeyEvent.KEYCODE_T, CTRL or SHIFT, R.string.shortcut_reopen_closed_tab),
    NextTab(KeyEvent.KEYCODE_TAB, CTRL, R.string.shortcut_next_tab),
    PreviousTab(KeyEvent.KEYCODE_TAB, CTRL or SHIFT, R.string.shortcut_previous_tab),
    NextTabPage(KeyEvent.KEYCODE_PAGE_DOWN, CTRL, R.string.shortcut_next_tab),
    PreviousTabPage(KeyEvent.KEYCODE_PAGE_UP, CTRL, R.string.shortcut_previous_tab),
    Tab1(KeyEvent.KEYCODE_1, CTRL, R.string.shortcut_tab_n, tab = 1),
    Tab2(KeyEvent.KEYCODE_2, CTRL, R.string.shortcut_tab_n, tab = 2),
    Tab3(KeyEvent.KEYCODE_3, CTRL, R.string.shortcut_tab_n, tab = 3),
    Tab4(KeyEvent.KEYCODE_4, CTRL, R.string.shortcut_tab_n, tab = 4),
    Tab5(KeyEvent.KEYCODE_5, CTRL, R.string.shortcut_tab_n, tab = 5),
    Tab6(KeyEvent.KEYCODE_6, CTRL, R.string.shortcut_tab_n, tab = 6),
    Tab7(KeyEvent.KEYCODE_7, CTRL, R.string.shortcut_tab_n, tab = 7),
    Tab8(KeyEvent.KEYCODE_8, CTRL, R.string.shortcut_tab_n, tab = 8),
    LastTab(KeyEvent.KEYCODE_9, CTRL, R.string.shortcut_last_tab),
    FocusAddress(KeyEvent.KEYCODE_L, CTRL, R.string.shortcut_address),
    FocusAddressAlt(KeyEvent.KEYCODE_D, ALT, R.string.shortcut_address),
    Back(KeyEvent.KEYCODE_DPAD_LEFT, ALT, R.string.back),
    Forward(KeyEvent.KEYCODE_DPAD_RIGHT, ALT, R.string.forward),
    MouseForward(KeyEvent.KEYCODE_FORWARD, 0, R.string.forward),
    Reload(KeyEvent.KEYCODE_R, CTRL, R.string.reload),
    ReloadF5(KeyEvent.KEYCODE_F5, 0, R.string.reload),
    Stop(KeyEvent.KEYCODE_ESCAPE, 0, R.string.stop),
    Find(KeyEvent.KEYCODE_F, CTRL, R.string.find_in_page),
    Bookmark(KeyEvent.KEYCODE_D, CTRL, R.string.bookmark_page),
    Print(KeyEvent.KEYCODE_P, CTRL, R.string.print),
    History(KeyEvent.KEYCODE_H, CTRL, R.string.history),
    Downloads(KeyEvent.KEYCODE_J, CTRL, R.string.downloads),
    Bookmarks(KeyEvent.KEYCODE_O, CTRL or SHIFT, R.string.bookmarks),
    ZoomIn(KeyEvent.KEYCODE_EQUALS, CTRL, R.string.zoom_in),
    ZoomOut(KeyEvent.KEYCODE_MINUS, CTRL, R.string.zoom_out),
    ZoomReset(KeyEvent.KEYCODE_0, CTRL, R.string.zoom_reset),
    ;

    companion object {
        /**
         * The shortcut [event] presses, with exactly its modifiers held. Never with Meta, which is
         * Android's own, or the right Alt, which is AltGr on many keyboards and types letters.
         * Ctrl and + is Ctrl, Shift and = on most keyboards, and the number pad's keys count as
         * the main ones.
         */
        fun of(event: KeyEvent): Shortcut? {
            if (event.isMetaPressed || event.metaState and KeyEvent.META_ALT_RIGHT_ON != 0) return null
            val key = SAME_KEYS[event.keyCode] ?: event.keyCode
            var held = (if (event.isCtrlPressed) CTRL else 0) or (if (event.isShiftPressed) SHIFT else 0) or (if (event.isAltPressed) ALT else 0)
            if (event.keyCode == KeyEvent.KEYCODE_PLUS || (key == KeyEvent.KEYCODE_EQUALS && held == CTRL or SHIFT)) held = held and SHIFT.inv()
            return entries.firstOrNull { it.keyCode == key && it.modifiers == held }
        }

        /**
         * Ctrl and a mouse wheel's turn: away from the person zooms in and toward them out, as in
         * Chrome and Firefox on a computer. A wheel without Ctrl scrolls as before.
         */
        fun ofScroll(event: MotionEvent): Shortcut? {
            if (event.actionMasked != MotionEvent.ACTION_SCROLL || !event.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) return null
            if (event.metaState and KeyEvent.META_CTRL_ON == 0 || event.metaState and (KeyEvent.META_META_ON or KeyEvent.META_ALT_ON) != 0) return null
            val turn = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            return when {
                turn > 0 -> ZoomIn
                turn < 0 -> ZoomOut
                else -> null
            }
        }

        private val SAME_KEYS = mapOf(
            KeyEvent.KEYCODE_PLUS to KeyEvent.KEYCODE_EQUALS,
            KeyEvent.KEYCODE_NUMPAD_ADD to KeyEvent.KEYCODE_EQUALS,
            KeyEvent.KEYCODE_NUMPAD_SUBTRACT to KeyEvent.KEYCODE_MINUS,
            KeyEvent.KEYCODE_NUMPAD_0 to KeyEvent.KEYCODE_0,
        )

        /** The list Android's shortcut helper (Meta+/) shows. */
        fun group(context: Context): KeyboardShortcutGroup = KeyboardShortcutGroup(
            context.getString(R.string.app_name),
            entries.map { shortcut ->
                val label = shortcut.tab?.let { context.getString(shortcut.label, it) } ?: context.getString(shortcut.label)
                KeyboardShortcutInfo(label, shortcut.keyCode, shortcut.modifiers)
            },
        )
    }
}

private const val CTRL = KeyEvent.META_CTRL_ON
private const val SHIFT = KeyEvent.META_SHIFT_ON
private const val ALT = KeyEvent.META_ALT_ON

/**
 * The activity's root view, which hands each key to [take] before the keyboard app gets it.
 * Android gives a hardware key to the keyboard app before the activity sees it, and Gboard can
 * keep one for itself: on a device that had just started, it kept Ctrl+Shift+Tab. [take] returns
 * true for a key it used.
 *
 * It sees keys only on their way to the view with the focus, so it holds the focus itself while
 * no other view does, as after a touch or once a closed Tab's page is gone. Android 10 and 12 also
 * use up the first Tab, arrow or Page key then, to give some view the focus, and Ctrl+Tab did
 * nothing. Views inside it come first whenever the window gives out the focus.
 */
class ShortcutKeys(context: Context, private val take: (KeyEvent) -> Boolean) : FrameLayout(context) {
    private val holdFocus = ViewTreeObserver.OnGlobalFocusChangeListener { _, new -> if (new == null) takeFocus() }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
        // Only the keys need it: TalkBack passes it by, and nothing is drawn over the window.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        defaultFocusHighlightEnabled = false
    }

    override fun dispatchKeyEventPreIme(event: KeyEvent): Boolean = take(event) || super.dispatchKeyEventPreIme(event)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnGlobalFocusChangeListener(holdFocus)
        if (rootView.findFocus() == null) takeFocus()
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnGlobalFocusChangeListener(holdFocus)
        super.onDetachedFromWindow()
    }

    /** Takes the focus itself, where requestFocus alone would hand it to a view inside. */
    private fun takeFocus() {
        descendantFocusability = FOCUS_BEFORE_DESCENDANTS
        requestFocus()
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
    }
}

/**
 * What a shortcut asks of the window: the address field's focus, each [requestAddress] raising
 * [address], read by the address field wherever it is shown; a [panel] in the page's place, which
 * the window opens and clears; and [print], which needs the activity.
 */
class ShortcutRequests(
    val print: (Tab) -> Unit = {},
    /** Whether Android puts a second window beside this one (`roomForSecondWindow`). */
    val roomForSecondWindow: () -> Boolean = { false },
    /** Tells the person something, such as why Ctrl+N opened no window. */
    val say: (Int) -> Unit = {},
) {
    val address = mutableIntStateOf(0)
    val panel = mutableStateOf<Panel?>(null)

    fun requestAddress() {
        address.intValue++
    }
}

val LocalShortcutRequests = compositionLocalOf { ShortcutRequests() }

/**
 * Does what [shortcut] stands for in the Active Profile, on its selected Tab, and says whether
 * the key was used. Esc is used only to stop a page loading, so it still reaches the page and
 * the address field otherwise. Behind a lock's screen nothing happens, and the key goes no
 * further: the screen offers its own ways out (SPEC, "Locks").
 */
fun BrowserState.run(shortcut: Shortcut, requests: ShortcutRequests): Boolean {
    val current = active.value ?: return true
    if (covering(current).isNotEmpty()) return true
    val selected = current.selected
    val order = { TabListOrder.of(current.tabs, pinned.value?.takeIf { it.first == current.profile.id }?.second.orEmpty(), selected.id, settings.value.inactiveTabs, System.currentTimeMillis()) }
    // Round the list, in the order the Tab list shows it, past either end.
    fun neighbour(step: Int): SavedTab = order().let { it[(it.indexOfFirst { tab -> tab.id == selected.id } + step).mod(it.size)] }
    val web = currentUrl(selected)?.takeIf(WebAddress::isWebAddress)
    fun zoom(to: (Int) -> Int?) {
        val live = tabFor(selected)
        if (web != null) to(live.zoom)?.let { setZoom(selected, live, it) }
    }
    when (shortcut) {
        Shortcut.NewTab -> openTab(current.profile)
        Shortcut.NewPrivateTab -> openPrivateTab(current.profile)
        // Where the Profile menu wouldn't offer a window, nor does Ctrl+N, and it says why.
        Shortcut.NewWindow -> openAnotherWindow(requests.roomForSecondWindow())?.let { requests.say(it.reason) }
        Shortcut.CloseTab -> closeTab(selected.id)
        // The Tab that just closed, or else the newest on the list of recently closed Tabs.
        Shortcut.ReopenClosedTab -> if (justClosed.isNotEmpty()) {
            undoClose()
        } else {
            recentlyClosed.value?.takeIf { it.first == current.profile.id }?.second?.firstOrNull()?.let(::reopenClosed)
        }
        Shortcut.NextTab, Shortcut.NextTabPage -> selectTab(current.profile, neighbour(1).id)
        Shortcut.PreviousTab, Shortcut.PreviousTabPage -> selectTab(current.profile, neighbour(-1).id)
        // Ctrl+1 to 8 go to that place in the list, if it has one; Ctrl+9 to the last.
        Shortcut.Tab1, Shortcut.Tab2, Shortcut.Tab3, Shortcut.Tab4, Shortcut.Tab5, Shortcut.Tab6, Shortcut.Tab7, Shortcut.Tab8 ->
            order().getOrNull(shortcut.tab!! - 1)?.let { selectTab(current.profile, it.id) }
        Shortcut.LastTab -> selectTab(current.profile, order().last().id)
        Shortcut.FocusAddress, Shortcut.FocusAddressAlt -> requests.requestAddress()
        Shortcut.Back -> tabFor(selected).goBack()
        Shortcut.Forward, Shortcut.MouseForward -> tabFor(selected).goForward()
        Shortcut.Reload, Shortcut.ReloadF5 -> tabFor(selected).reload()
        Shortcut.Stop -> {
            val live = tabFor(selected)
            if (!live.isLoading) return false
            live.stop()
        }
        // As in the page menu: only on a web page.
        Shortcut.Find -> if (web != null) tabFor(selected).findInPage.open()
        Shortcut.Bookmark -> if (web != null) toggleBookmark(selected, web, tabFor(selected).pageTitle.orEmpty())
        Shortcut.Print -> if (web != null) requests.print(tabFor(selected))
        Shortcut.History -> requests.panel.value = Panel.History
        Shortcut.Downloads -> requests.panel.value = Panel.Downloads
        Shortcut.Bookmarks -> requests.panel.value = Panel.Bookmarks
        Shortcut.ZoomIn -> zoom(Zoom::larger)
        Shortcut.ZoomOut -> zoom(Zoom::smaller)
        Shortcut.ZoomReset -> zoom { Zoom.DEFAULT }
    }
    return true
}
