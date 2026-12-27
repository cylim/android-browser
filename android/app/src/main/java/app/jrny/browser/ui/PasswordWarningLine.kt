package app.jrny.browser.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.tab.Tab

/**
 * Whether the Bottom Bar gives [tab]'s password warning a line of its own: while the person types
 * a password on a page that isn't secure. On a phone the field has room for the site's name or
 * the warning, not both, and the person needs both then (SPEC, "Connection security").
 */
internal fun passwordLineFor(tab: Tab): Boolean =
    passwordWarningOf(connectionOf(tab.url, tab.security), tab.passwordField) == R.string.password_not_secure

/**
 * "Not secure for passwords", in the error color, on its own line along the bar's edge next to
 * the page. The connection mark's live region already says it to a screen reader as it comes.
 */
@Composable
internal fun PasswordWarningLine(modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.password_not_secure),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp).testTag("password-warning-line"),
    )
}
