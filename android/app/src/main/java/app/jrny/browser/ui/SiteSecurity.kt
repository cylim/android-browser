package app.jrny.browser.ui

import android.net.http.SslCertificate
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import app.jrny.browser.R
import app.jrny.browser.address.WebAddress
import app.jrny.browser.tab.PageSecurity
import app.jrny.browser.tab.PageSecurity.Connection

/**
 * The connection of a web page at [url], as [security] says, or as its scheme says until the
 * engine has reported: an `http` page is never secure, and an `https` one is secure only once the
 * engine says so. Null for a page that isn't on the web, such as the Start Page.
 */
fun connectionOf(url: String?, security: PageSecurity?): Connection? = when {
    !WebAddress.isWebAddress(url) -> null
    security != null -> security.connection
    url!!.startsWith("http:", ignoreCase = true) -> Connection.NotSecure
    else -> null
}

/**
 * The mark for the page's connection at the start of the address field (SPEC,
 * "Connection security"): a lock for a secure one, an info mark for one partly secure, and a
 * crossed lock for one that isn't. A tap shows the site, the connection and its certificate, with
 * [onSiteSettings] the way to the site's settings, and with [onClearSiteData] a way to clear the
 * site's cookies and data where the page keeps them.
 */
@Composable
fun SiteSecurityButton(
    url: String?,
    security: PageSecurity?,
    private: Boolean,
    onSiteSettings: (() -> Unit)?,
    onClearSiteData: (() -> Unit)? = null,
) {
    val connection = connectionOf(url, security) ?: return
    var open by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = Modifier.testTag("site-security")) {
        // A certificate the person let through is marked apart from plain http, also when the
        // field has no room for "Not secure", and a screen reader reads it as that (SPEC, "Error pages").
        Icon(
            iconOf(connection),
            stringResource(if (security?.exception == true) R.string.not_secure else titleOf(connection)),
            tint = if (security?.exception == true) MaterialTheme.colorScheme.error else LocalContentColor.current,
        )
    }
    if (open) {
        SiteSecuritySheet(
            host = security?.host?.ifEmpty { null } ?: WebAddress.hostOf(url),
            connection = connection,
            certificate = security?.certificate,
            private = private,
            onSiteSettings = onSiteSettings?.let { { open = false; it() } },
            onClearSiteData = onClearSiteData?.let { { open = false; it() } },
            onDismiss = { open = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SiteSecuritySheet(
    host: String,
    connection: Connection,
    certificate: java.security.cert.X509Certificate?,
    private: Boolean,
    onSiteSettings: (() -> Unit)?,
    onClearSiteData: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // The sheet is a window of its own: over a Private Tab it can't be captured either.
        properties = ModalBottomSheetProperties(securePolicy = if (private) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit),
        modifier = Modifier.testTag("site-security-sheet"),
        dragHandle = { SheetHandle() },
    ) {
        // Above Android's navigation bar or gesture handle, so the last button isn't under it.
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            Text(
                host,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }.testTag("site-security-host"),
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 16.dp)) {
                Icon(iconOf(connection), contentDescription = null, modifier = Modifier.size(24.dp))
                Text(
                    stringResource(titleOf(connection)),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(start = 16.dp).testTag("site-security-connection"),
                )
            }
            Text(
                stringResource(bodyOf(connection)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            certificate?.let { CertificateDetails(it) }
            if (onSiteSettings != null) {
                // Its text lines up with the text above: the button's own padding reaches past it.
                TextButton(onClick = onSiteSettings, modifier = Modifier.padding(top = 8.dp).offset(x = (-12).dp).testTag("site-security-settings")) {
                    Text(stringResource(R.string.site_settings))
                }
            }
            if (onClearSiteData != null) {
                val site = remember(host) { WebAddress.splitAtRegistrableDomain(host).second }
                TextButton(onClick = { confirmClear = true }, modifier = Modifier.offset(x = (-12).dp).testTag("site-security-clear")) {
                    Text(stringResource(R.string.clear_site_data))
                }
                if (confirmClear) {
                    AlertDialog(
                        onDismissRequest = { confirmClear = false },
                        title = { Text(stringResource(R.string.clear_site_data_title, site)) },
                        text = { Text(stringResource(if (private) R.string.clear_site_data_body_private else R.string.clear_site_data_body, site)) },
                        confirmButton = {
                            TextButton(onClick = { confirmClear = false; onClearSiteData() }, modifier = Modifier.testTag("site-security-clear-confirm")) {
                                Text(stringResource(R.string.clear), color = MaterialTheme.colorScheme.error)
                            }
                        },
                        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } },
                        properties = DialogProperties(securePolicy = if (private) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit),
                    )
                }
            }
        }
    }
}

/** Whom the certificate names, who issued it and until when it is valid. */
@Composable
private fun CertificateDetails(certificate: java.security.cert.X509Certificate) {
    val context = LocalContext.current
    val ssl = remember(certificate) { SslCertificate(certificate) }
    Text(
        stringResource(R.string.certificate),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 24.dp).semantics { heading() },
    )
    @Composable
    fun Line(label: Int, value: String) {
        if (value.isBlank()) return
        Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium)
        }
    }
    Line(R.string.certificate_issued_to, listOf(ssl.issuedTo.cName, ssl.issuedTo.oName).filter { it.isNotBlank() }.distinct().joinToString("\n"))
    Line(R.string.certificate_issued_by, listOf(ssl.issuedBy.oName, ssl.issuedBy.cName).filter { it.isNotBlank() }.distinct().joinToString("\n"))
    Line(R.string.certificate_valid_until, DateFormat.getLongDateFormat(context).format(certificate.notAfter))
}

private fun iconOf(connection: Connection): ImageVector = when (connection) {
    Connection.Secure -> Icons.Filled.Lock
    Connection.PartlySecure -> Icons.Filled.Info
    Connection.NotSecure -> JrnyIcons.NotSecure
}

private fun titleOf(connection: Connection): Int = when (connection) {
    Connection.Secure -> R.string.connection_secure
    Connection.PartlySecure -> R.string.connection_partly_secure
    Connection.NotSecure -> R.string.connection_not_secure
}

private fun bodyOf(connection: Connection): Int = when (connection) {
    Connection.Secure -> R.string.connection_secure_body
    Connection.PartlySecure -> R.string.connection_partly_secure_body
    Connection.NotSecure -> R.string.connection_not_secure_body
}
