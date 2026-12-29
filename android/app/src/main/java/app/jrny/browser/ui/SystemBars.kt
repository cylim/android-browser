package app.jrny.browser.ui

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import app.jrny.browser.ui.theme.appColors
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.util.WeakHashMap

/**
 * Hides the status bar, so the page and controls run to the top edge with no reserved strip.
 * A swipe from the top edge shows it over the app for a moment.
 *
 * It stays visible when a camera cutout sits along the top edge (phones in portrait): the page
 * has to stay clear of the cutout anyway, so hiding the status bar would only lose the clock.
 *
 * With [fullscreen], a video fills the screen, and the navigation bar hides too (SPEC,
 * "Fullscreen video").
 */
@Composable
fun HideStatusBar(fullscreen: Boolean = false) {
    val window = LocalActivity.current?.window ?: return
    val topCutout = WindowInsets.displayCutout.getTop(LocalDensity.current) > 0
    DisposableEffect(window, topCutout, fullscreen) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        fun apply() {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            when {
                fullscreen -> controller.hide(WindowInsetsCompat.Type.systemBars())
                topCutout -> controller.show(WindowInsetsCompat.Type.systemBars())
                else -> {
                    controller.show(WindowInsetsCompat.Type.navigationBars())
                    controller.hide(WindowInsetsCompat.Type.statusBars())
                }
            }
        }
        apply()
        // Before Android 11 the bars hide by a flag on the window's view, which a menu or dialog
        // that takes the focus clears, so the window hides them again when it gets the focus back.
        val refocused = ViewTreeObserver.OnWindowFocusChangeListener { focused -> if (focused) apply() }
        val observer = window.decorView.viewTreeObserver
        if (Build.VERSION.SDK_INT < 30) observer.addOnWindowFocusChangeListener(refocused)
        onDispose {
            if (Build.VERSION.SDK_INT < 30 && observer.isAlive) observer.removeOnWindowFocusChangeListener(refocused)
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

/**
 * While [secure], the window can't be captured: no screenshots, no screen recording, and a blank
 * card in the recent-apps list (SPEC, "Private Tabs"). Dialogs, menus and sheets opened from the
 * window take the same protection. The window stays secure while any caller asks: a Private Tab,
 * or a locked Profile before Android 13 (see [HiddenFromRecents]).
 */
@Composable
fun SecureWindow(secure: Boolean) {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window, secure) {
        if (!secure) return@DisposableEffect onDispose {}
        secureAsks[window] = (secureAsks[window] ?: 0) + 1
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            val left = (secureAsks[window] ?: 1) - 1
            if (left > 0) {
                secureAsks[window] = left
            } else {
                secureAsks.remove(window)
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }
}

/** Makes [window] secure for the rest of its life, counted with the [SecureWindow] asks. Main thread only. */
fun keepSecure(window: Window) {
    secureAsks[window] = (secureAsks[window] ?: 0) + 1
    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
}

/** How many [SecureWindow] calls ask each window to be secure now. Main thread only. */
private val secureAsks = WeakHashMap<Window, Int>()

/**
 * Dark mode doesn't recreate the activity (`configChanges` includes `uiMode`), so the status and
 * navigation bar icons are switched between light and dark here.
 */
@Composable
fun SystemBarsFollowTheme(dark: Boolean = isSystemInDarkTheme()) {
    val activity = LocalActivity.current as? ComponentActivity ?: return
    DisposableEffect(activity, dark) {
        val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
        activity.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        onDispose {}
    }
}

/**
 * The window's own color, which shows where nothing of Okapi's is drawn, such as the strip
 * behind the status bar of a window in split screen: the theme's surface. The window's theme
 * picked a light or dark one when it was made, by Android's dark mode then, and neither Okapi's
 * own theme setting nor a later change of dark mode rebuilds the window.
 */
@Composable
fun WindowFollowsTheme(dark: Boolean) {
    val window = LocalActivity.current?.window ?: return
    val surface = appColors(LocalContext.current, dark).surface.toArgb()
    DisposableEffect(window, surface) {
        window.setBackgroundDrawable(ColorDrawable(surface))
        onDispose {}
    }
}

/** The most room the gesture handle gets below the controls. It's drawn about 14–18dp up. */
private val GESTURE_HANDLE_SPACE = 24.dp

/**
 * The space to leave below controls at the bottom edge:
 * - with the keyboard up, the keyboard's height plus [gap];
 * - with 3-button navigation, the buttons' height plus [gap];
 * - with gesture navigation, just enough for the handle, never less than [gap]. The handle
 *   draws over the app, so it needs no strip of its own.
 */
@Composable
fun bottomEdgeSpace(gap: Dp): Dp {
    val density = LocalDensity.current
    val ime = WindowInsets.ime.getBottom(density)
    val buttons = WindowInsets.tappableElement.getBottom(density)
    val navigation = WindowInsets.navigationBars.getBottom(density)
    return with(density) {
        when {
            ime > 0 -> ime.toDp() + gap
            buttons > 0 -> buttons.toDp() + gap
            else -> navigation.toDp().coerceIn(gap, GESTURE_HANDLE_SPACE)
        }
    }
}

/**
 * How far something floating over an edge-to-edge page stays from the bottom edge: [gap], or
 * enough to sit [gap] / 2 above the gesture handle. 3-button navigation and the keyboard already
 * push the page up, so they add nothing here.
 */
@Composable
fun floatingBottomSpace(gap: Dp): Dp {
    val density = LocalDensity.current
    if (WindowInsets.tappableElement.getBottom(density) > 0 || WindowInsets.ime.getBottom(density) > 0) return gap
    val handle = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }.coerceAtMost(GESTURE_HANDLE_SPACE)
    return maxOf(gap, handle + gap / 2)
}

/**
 * Keeps the status bar hidden while this dialog shows, as [HideStatusBar] does for the window. A
 * dialog laid out in the whole window takes over the system bars from Android 11, and the status
 * bar it shows would push the window under it down by its height. Call it inside the dialog.
 */
@Composable
fun DialogHidesStatusBar() {
    val window = (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window ?: return
    // As the browser window has it: the dialog's own window isn't laid out under the cutout.
    val topCutout = (LocalActivity.current?.window?.decorView?.rootWindowInsets?.displayCutout?.safeInsetTop ?: 0) > 0
    DisposableEffect(window, topCutout) {
        if (!topCutout) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.statusBars())
        }
        onDispose {}
    }
}
