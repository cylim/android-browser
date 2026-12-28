package app.jrny.browser.window

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.ui.JrnyIcons
import app.jrny.browser.ui.Sharing
import app.jrny.browser.ui.SiteSecurityButton
import app.jrny.browser.ui.SiteName

/** An item of the window's menu, after Okapi's own: a Custom Tab's caller adds its own here. */
class WindowMenuItem(val label: String, val tag: String, val onClick: () -> Unit)

/** A button on the bar, before the menu: a Custom Tab caller's one action. */
class WindowBarButton(val icon: Bitmap, val label: String, val onClick: () -> Unit)

/**
 * The bar of a Custom Tab or a web app window (SPEC, "Custom Tabs", "Web apps"): close, the
 * page's connection mark and site (with its title when [showTitle]), [button], and the menu with
 * Share, Find in page, "Open in Okapi" and [items]. In [color] when given, with black or white
 * on it, whichever reads better.
 */
@Composable
fun WindowBar(
    window: PageWindowState,
    color: Int?,
    showTitle: Boolean,
    onClose: () -> Unit,
    items: List<WindowMenuItem> = emptyList(),
    button: WindowBarButton? = null,
    /** A web app's name, shown alone in place of close, the connection mark and the site, on its own pages. */
    appName: String? = null,
    /** Whether "Open in Okapi" closes the window: a Custom Tab's does, a web app's stays. */
    closesForOkapi: Boolean = true,
) {
    val tab = window.tab
    val context = LocalContext.current
    val background = color?.let(::Color) ?: MaterialTheme.colorScheme.surfaceContainer
    val content = color?.let { Color(ToolbarColors.contentOn(it)) } ?: MaterialTheme.colorScheme.onSurface
    var menu by remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalContentColor provides content) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(background)
                .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)))
                .heightIn(min = if (appName != null) 48.dp else 56.dp)
                .padding(horizontal = 4.dp)
                .testTag("window-bar"),
        ) {
            if (appName != null) {
                Text(
                    appName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp).testTag("window-app-name"),
                )
            } else {
                IconButton(onClick = onClose, modifier = Modifier.testTag("window-close")) {
                    Icon(Icons.Filled.Close, stringResource(R.string.close))
                }
                SiteSecurityButton(tab.url, tab.security, private = window.private, onSiteSettings = null, onClearSiteData = { tab.clearSiteData() }, passwordField = tab.passwordField, dangerous = tab.visitedDanger)
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    val title = tab.pageTitle
                    if (showTitle && title != null) {
                        Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("window-title"))
                    }
                    SiteName(tab.displayHost, prefixColor = content.copy(alpha = 0.8f))
                }
            }
            if (button != null) {
                IconButton(onClick = button.onClick, modifier = Modifier.testTag("window-action")) {
                    Image(button.icon.asImageBitmap(), contentDescription = button.label, modifier = Modifier.size(24.dp))
                }
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.testTag("window-menu")) {
                    Icon(Icons.Filled.MoreVert, stringResource(R.string.more_actions))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    fun pick(action: () -> Unit): () -> Unit = {
                        menu = false
                        action()
                    }
                    val url = tab.url
                    if (url != null) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.share)) },
                            leadingIcon = { Icon(Icons.Filled.Share, null) },
                            onClick = pick { Sharing.shareAddress(context, url, tab.pageTitle) },
                            modifier = Modifier.testTag("window-share"),
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.find_in_page)) },
                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                        onClick = pick { tab.findInPage.open() },
                        modifier = Modifier.testTag("window-find"),
                    )
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(stringResource(if (window.private) R.string.open_in_private_tab else R.string.open_in_okapi))
                                Text(window.profile.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        },
                        leadingIcon = { Icon(if (window.private) JrnyIcons.Private else JrnyIcons.OpenInNew, null) },
                        onClick = pick {
                            window.openInOkapi()
                            if (closesForOkapi) onClose()
                        },
                        modifier = Modifier.testTag("window-open-in-okapi"),
                    )
                    if (items.isNotEmpty()) HorizontalDivider()
                    items.forEach { item ->
                        DropdownMenuItem(text = { Text(item.label, maxLines = 2, overflow = TextOverflow.Ellipsis) }, onClick = pick(item.onClick), modifier = Modifier.testTag(item.tag))
                    }
                }
            }
        }
    }
}
