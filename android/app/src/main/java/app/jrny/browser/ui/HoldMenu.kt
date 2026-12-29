package app.jrny.browser.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.jrny.browser.R

/**
 * A tap runs [onClick], and holding, the mouse's right button or a screen reader's long press
 * opens the item's menu with [onMenu], read out as "More actions". A screen reader's long press
 * asks for the menu itself, with no finger to wait for, so it is set before the click handling.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.holdForMenu(onMenu: () -> Unit, onClick: () -> Unit, role: Role = Role.Button): Modifier {
    val moreActions = stringResource(R.string.more_actions)
    return mouseActions(onMenu = onMenu, onMiddle = null)
        .semantics {
            onLongClick(moreActions) {
                onMenu()
                true
            }
        }
        .combinedClickable(role = role, onLongClickLabel = moreActions, onLongClick = onMenu, onClick = onClick)
}

/** An item of a held item's menu: [onClick] runs once [close] has closed the menu. */
@Composable
fun HoldMenuItem(text: Int, tag: String, icon: ImageVector?, close: () -> Unit, onClick: () -> Unit): Unit =
    HoldMenuItem(stringResource(text), tag, icon, close, onClick)

/** An item of a held item's menu, named [text]. */
@Composable
fun HoldMenuItem(text: String, tag: String, icon: ImageVector?, close: () -> Unit, onClick: () -> Unit): Unit =
    HoldMenuItem(text, null, tag, icon, close, onClick)

/** An item of a held item's menu, named [text], with a [detail] under it when there is one. */
@Composable
fun HoldMenuItem(text: String, detail: String?, tag: String, icon: ImageVector?, close: () -> Unit, onClick: () -> Unit): Unit = DropdownMenuItem(
    text = {
        if (detail == null) {
            Text(text)
        } else {
            Column {
                Text(text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    },
    leadingIcon = icon?.let { { Icon(it, contentDescription = null) } },
    onClick = {
        close()
        onClick()
    },
    modifier = Modifier.testTag(tag),
)
