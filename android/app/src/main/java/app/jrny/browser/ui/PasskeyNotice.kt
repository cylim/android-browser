package app.jrny.browser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.site.SiteOrigin

/**
 * Shown under a page whose sign-in offers a passkey (SPEC, "Passkeys"): Okapi can't use one, so
 * it says why the passkey won't come and what works instead. [site] is the shown page's, as the
 * engine reports it.
 */
@Composable
fun PasskeyNoticePrompt(site: SiteOrigin, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        shape = RoundedCornerShape(12.dp),
        shadowElevation = 6.dp,
        modifier = modifier.widthIn(max = 480.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("passkey-notice"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 4.dp)) {
            // Three lines at most, so at a large text size it doesn't cover the field the person
            // is in. A tap shows the rest; a screen reader hears it whole either way.
            var whole by remember(site) { mutableStateOf(false) }
            var cut by remember(site) { mutableStateOf(false) }
            Text(
                stringResource(R.string.passkey_notice, site.host),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (whole) Int.MAX_VALUE else MAX_LINES,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (!whole) cut = it.hasVisualOverflow },
                modifier = Modifier
                    .weight(1f)
                    .then(if (cut || whole) Modifier.clickable(role = Role.Button) { whole = !whole } else Modifier)
                    .padding(vertical = 12.dp)
                    .testTag("passkey-notice-text"),
            )
            IconButton(onClick = onDismiss, modifier = Modifier.testTag("passkey-notice-dismiss")) { Icon(Icons.Filled.Close, stringResource(R.string.dismiss)) }
        }
    }
}

/** The most lines the notice takes until it is tapped. */
private const val MAX_LINES = 3
