package app.jrny.browser.ui

import androidx.compose.runtime.Composable
import app.jrny.browser.R
import app.jrny.browser.window.WebApp

/**
 * Asks for the name of a Home Screen Shortcut or web app before Android is asked to pin it, with
 * the page's title or the manifest's name filled in, at most as long as a web app's name (SPEC,
 * "Add to Home screen").
 */
@Composable
fun ShortcutNameDialog(initial: String, webApp: Boolean, onAdd: (String) -> Unit, onDismiss: () -> Unit) = NameDialog(
    title = if (webApp) R.string.install_app else R.string.add_to_home_screen,
    label = R.string.name,
    initial = initial.trim().take(WebApp.MAX_NAME),
    confirm = R.string.add_extension,
    maxLength = WebApp.MAX_NAME,
    onConfirm = onAdd,
    onDismiss = onDismiss,
)
