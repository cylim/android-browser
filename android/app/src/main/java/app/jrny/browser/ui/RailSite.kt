package app.jrny.browser.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.address.WebAddress
import app.jrny.browser.tab.PageSecurity.Connection
import app.jrny.browser.tab.Tab

/**
 * The site of the page on screen and its connection, across the top of the page whenever the
 * Rail shows a web page (SPEC, "Sidebar"). The Rail has no address field, and its column is too
 * narrow for a site's name, so this is where a person sees whose page it is before they type or
 * tap anything: the owner's domain in full, as the address field shows it, so a look-alike site
 * can't hide. A page that isn't secure says "Not secure" in the error color before the site. It
 * pushes the page down, as Find in page does, so it covers none of it, and a screen reader hears
 * the new site as a page of another site comes.
 */
@Composable
fun RailSiteLine(tab: Tab, modifier: Modifier = Modifier) {
    val connection = connectionOf(tab.url, tab.security) ?: return
    val host = tab.security?.host?.ifEmpty { null } ?: WebAddress.hostOf(tab.url)
    val notSecure = connection == Connection.NotSecure || tab.security?.exception == true
    val heard = stringResource(R.string.site_and_connection, host, stringResource(if (notSecure) R.string.not_secure else titleOf(connection)))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .padding(horizontal = 16.dp)
            .semantics {
                contentDescription = heard
                liveRegion = LiveRegionMode.Polite
                testTag = "rail-site"
            },
    ) {
        Icon(
            iconOf(connection),
            contentDescription = null,
            tint = if (notSecure) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(24.dp),
        )
        // The line's description says it all: a screen reader skips its parts.
        Box(Modifier.weight(1f).padding(start = 8.dp).semantics { hideFromAccessibility() }) {
            CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.bodyLarge) {
                SiteWithWarning(host, notSecure)
            }
        }
    }
}
