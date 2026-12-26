package app.jrny.browser.ui

import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.jrny.browser.R
import app.jrny.browser.address.WebAddress

/** An item of a held row's menu, which a screen reader offers as one of the row's actions too. */
class RowAction(val label: Int, val tag: String, val icon: ImageVector?, val run: () -> Unit)

/** How a page of a panel opens other than over the shown page (SPEC, "History"). */
class PageActions(
    /** Opens the address in a new Tab behind the shown one. */
    val openInNewTab: (String) -> Unit = {},
    /** Opens the address in a new Private Tab and shows it. Null while a Private Tab is shown, as for a link. */
    val openInPrivateTab: ((String) -> Unit)? = null,
)

/**
 * What holding a page's row in a panel offers: "Open in new Tab", "Open in Private Tab", "Copy
 * link" and "Share", as a link's menu does. A Private Tab shows, so [onShown] closes the panel.
 * A row that isn't a web page offers nothing.
 */
@Composable
internal fun pageRowActions(url: String, title: String, actions: PageActions, onShown: () -> Unit): List<RowAction> {
    if (!WebAddress.isWebAddress(url)) return emptyList()
    val context = LocalContext.current
    val label = stringResource(R.string.link)
    return listOfNotNull(
        RowAction(R.string.open_in_new_tab, "row-new-tab", Icons.Filled.Add) {
            actions.openInNewTab(url)
            // The page's bar that says so is under the panel.
            Toast.makeText(context, R.string.opened_in_new_tab, Toast.LENGTH_SHORT).show()
        },
        actions.openInPrivateTab?.let { open ->
            RowAction(R.string.open_in_private_tab, "row-private-tab", JrnyIcons.Private) {
                open(url)
                onShown()
            }
        },
        RowAction(R.string.copy_link, "row-copy-link", JrnyIcons.ContentCopy) { Sharing.copyAddress(context, label, url, private = false) },
        RowAction(R.string.share, "row-share", Icons.Filled.Share) { Sharing.shareAddress(context, url, title.ifBlank { null }) },
    )
}
