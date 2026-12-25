package app.jrny.browser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.tab.Zoom

/**
 * The page menu's zoom row (SPEC, "Zoom"): "Zoom", then smaller, the site's zoom and larger. The
 * percentage resets it to 100%. The menu stays open, so the page can be watched as it changes.
 * Without [onZoom] (no web page) the buttons are off.
 */
@Composable
fun ZoomControl(percent: Int, onZoom: ((Int) -> Unit)?) {
    val smaller = Zoom.smaller(percent)
    val larger = Zoom.larger(percent)
    val shown = stringResource(R.string.zoom_percent, percent)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.heightIn(min = 48.dp).padding(start = 12.dp, end = 4.dp).testTag("menu-zoom"),
    ) {
        Icon(JrnyIcons.Zoom, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.zoom), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(start = 12.dp).weight(1f, fill = false))
        IconButton(onClick = { smaller?.let { onZoom?.invoke(it) } }, enabled = onZoom != null && smaller != null, modifier = Modifier.padding(start = 8.dp).testTag("menu-zoom-out")) {
            Icon(JrnyIcons.ZoomOut, stringResource(R.string.zoom_out))
        }
        val reset = stringResource(R.string.zoom_reset)
        Text(
            shown,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .widthIn(min = 48.dp)
                .heightIn(min = 48.dp)
                .clickable(enabled = onZoom != null && percent != Zoom.DEFAULT, onClickLabel = reset, role = Role.Button) { onZoom?.invoke(Zoom.DEFAULT) }
                .padding(vertical = 14.dp)
                .semantics { contentDescription = shown }
                .testTag("menu-zoom-level"),
        )
        IconButton(onClick = { larger?.let { onZoom?.invoke(it) } }, enabled = onZoom != null && larger != null, modifier = Modifier.testTag("menu-zoom-in")) {
            Icon(JrnyIcons.ZoomIn, stringResource(R.string.zoom_in))
        }
    }
}
