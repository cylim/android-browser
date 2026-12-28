package app.jrny.browser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.tab.BlockedPopup

/**
 * Shown under a page whose pop-up stayed blocked (SPEC, "New windows"): which site tried, "Show"
 * to open it once as a new Tab, and "Always allow" to let the site open pop-ups in the Profile.
 * A page raises it when it chooses, so both wait a moment before they take a tap ([ArmedButton]).
 * [onShow] is null for a pop-up with no address of its own, and [onAlways] for a Private Tab.
 * A frame's blocked move of the page ([BlockedPopup.redirect]) says where to, with "Open" and no
 * "Always allow".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BlockedPopupPrompt(popup: BlockedPopup, onShow: (() -> Unit)?, onAlways: (() -> Unit)?, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        shape = RoundedCornerShape(12.dp),
        shadowElevation = 6.dp,
        modifier = modifier.widthIn(max = 480.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("popup-blocked-prompt"),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(if (popup.redirect) R.string.redirect_blocked else R.string.popup_blocked, popup.site.host),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                )
                IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, stringResource(R.string.dismiss)) }
            }
            // Side by side when they fit, one under the other at a large font size.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), modifier = Modifier.fillMaxWidth()) {
                val label: @Composable (Int) -> Unit = { Text(stringResource(it), color = MaterialTheme.colorScheme.inversePrimary) }
                if (onAlways != null) ArmedButton(popup, onClick = onAlways, modifier = Modifier.testTag("popup-always")) { label(R.string.always_allow) }
                if (onShow != null) ArmedButton(popup, onClick = onShow, modifier = Modifier.testTag("popup-show")) { label(if (popup.redirect) R.string.open_app else R.string.show) }
            }
        }
    }
}
