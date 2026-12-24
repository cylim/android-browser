package app.jrny.browser

import android.content.Context
import android.widget.FrameLayout
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import androidx.annotation.StringRes
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableIntStateOf
import app.jrny.browser.address.WebAddress
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.TabListOrder

/**
 * The browser's keyboard shortcuts, all with Ctrl (SPEC, "Keyboard shortcuts"). They work while
 * the page has the keyboard's focus too: [ShortcutKeys] sees them before the keyboard app and any
 * view do. Meta+/ lists them in Android's shortcut helper.
 */
enum class Shortcut(val keyCode: Int, val shift: Boolean, @StringRes val label: Int) {
    NewTab(KeyEvent.KEYCODE_T, shift = false, R.string.new_tab),
    NewPrivateTab(KeyEvent.KEYCODE_N, shift = true, R.string.new_private_tab),
    CloseTab(KeyEvent.KEYCODE_W, shift = false, R.string.close_tab),
    ReopenClosedTab(KeyEvent.KEYCODE_T, shift = true, R.string.shortcut_reopen_closed_tab),
    NextTab(KeyEvent.KEYCODE_TAB, shift = false, R.string.shortcut_next_tab),
    PreviousTab(KeyEvent.KEYCODE_TAB, shift = true, R.string.shortcut_previous_tab),
    FocusAddress(KeyEvent.KEYCODE_L, shift = false, R.string.shortcut_address),
    Reload(KeyEvent.KEYCODE_R, shift = false, R.string.reload),
    Find(KeyEvent.KEYCODE_F, shift = false, R.string.find_in_page),
    ;

    companion object {
        /** The shortcut [event] presses: Ctrl, with Shift or without, and no Alt or Meta. */
        fun of(event: KeyEvent): Shortcut? {
            if (!event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) return null
            return entries.firstOrNull { it.keyCode == event.keyCode && it.shift == event.isShiftPressed }
        }

        /** The list Android's shortcut helper (Meta+/) shows. */
        fun group(context: Context): KeyboardShortcutGroup = KeyboardShortcutGroup(
            context.getString(R.string.app_name),
            entries.map { shortcut ->
                val modifiers = KeyEvent.META_CTRL_ON or (if (shortcut.shift) KeyEvent.META_SHIFT_ON else 0)
                KeyboardShortcutInfo(context.getString(shortcut.label), shortcut.keyCode, modifiers)
            },
        )
    }
}

/**
 * The activity's root view, which hands each key to [take] before the keyboard app gets it.
 * Android gives a hardware key to the keyboard app before the activity sees it, and Gboard can
 * keep one for itself: on a device that had just started, it kept Ctrl+Shift+Tab. [take] returns
 * true for a key it used.
 */
class ShortcutKeys(context: Context, private val take: (KeyEvent) -> Boolean) : FrameLayout(context) {
    override fun dispatchKeyEventPreIme(event: KeyEvent): Boolean = take(event) || super.dispatchKeyEventPreIme(event)
}

/**
 * Asks the address field for the keyboard's focus: each [request] that raises the count. Set by
 * Ctrl+L, read by the address field wherever it is shown.
 */
class AddressFocusRequests {
    val count = mutableIntStateOf(0)

    fun request() {
        count.intValue++
    }
}

val LocalAddressFocusRequests = compositionLocalOf { AddressFocusRequests() }

/**
 * Does what [shortcut] stands for in the Active Profile, on its selected Tab. Behind a lock's
 * screen it does nothing: the screen offers its own ways out (SPEC, "Locks").
 */
fun BrowserState.run(shortcut: Shortcut, address: AddressFocusRequests) {
    val current = active.value ?: return
    if (covering(current).isNotEmpty()) return
    val selected = current.selected
    // Round the list, in the order the Tab list shows it.
    fun neighbour(step: Int): SavedTab {
        val order = TabListOrder.of(current.tabs, pinned.value, selected.id, settings.value.inactiveTabs, System.currentTimeMillis())
        return order[(order.indexOfFirst { it.id == selected.id } + step).mod(order.size)]
    }
    when (shortcut) {
        Shortcut.NewTab -> openTab(current.profile)
        Shortcut.NewPrivateTab -> openPrivateTab(current.profile)
        Shortcut.CloseTab -> closeTab(selected.id)
        // The Tab that just closed, or else the newest on the list of recently closed Tabs.
        Shortcut.ReopenClosedTab -> if (justClosed.isNotEmpty()) {
            undoClose()
        } else {
            recentlyClosed.value?.takeIf { it.first == current.profile.id }?.second?.firstOrNull()?.let(::reopenClosed)
        }
        // Round the list, past either end.
        Shortcut.NextTab -> selectTab(current.profile, neighbour(1).id)
        Shortcut.PreviousTab -> selectTab(current.profile, neighbour(-1).id)
        Shortcut.FocusAddress -> address.request()
        Shortcut.Reload -> tabFor(selected).reload()
        // As in the page menu: only on a web page.
        Shortcut.Find -> if (WebAddress.isWebAddress(selected.url)) tabFor(selected).findInPage.open()
    }
}
