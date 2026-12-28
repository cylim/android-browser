package app.jrny.browser.ui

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
            Text(
                stringResource(R.string.passkey_notice, site.host),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).padding(vertical = 12.dp),
            )
            IconButton(onClick = onDismiss, modifier = Modifier.testTag("passkey-notice-dismiss")) { Icon(Icons.Filled.Close, stringResource(R.string.dismiss)) }
        }
    }
}
