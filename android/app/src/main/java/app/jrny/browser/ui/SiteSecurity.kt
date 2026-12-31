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
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import app.jrny.browser.R
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.address.WebAddress
import app.jrny.browser.tab.PageSecurity
import app.jrny.browser.tab.PasswordField
import app.jrny.browser.tab.DangerousSite
import app.jrny.browser.tab.PageSecurity.Connection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
 *
 * [named] is for the Rail, which has no address field beside the mark: a screen reader then hears
 * the site with the connection, a long press shows the site, and a crossed lock takes the error
 * color (SPEC, "Sidebar").
 *
 * A page that isn't secure and has a password field takes the error color too, and while the
 * person types in that field the mark says so, and a screen reader hears it at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiteSecurityButton(
    url: String?,
    security: PageSecurity?,
    private: Boolean,
    onSiteSettings: (() -> Unit)?,
    onClearSiteData: (() -> Unit)? = null,
    named: Boolean = false,
    passwordField: PasswordField = PasswordField.None,
    /** The site Safe Browsing reported, when the page shows only because the person chose "Visit anyway". */
    dangerous: DangerousSite? = null,
) {
    val connection = connectionOf(url, security) ?: return
    var open by rememberSaveable { mutableStateOf(false) }
    val host = security?.host?.ifEmpty { null } ?: WebAddress.hostOf(url)
    // A certificate the person let through is marked apart from plain http, also when the
    // field has no room for "Not secure", and a screen reader reads it as that (SPEC, "Error pages").
    val exception = security?.exception == true
    val password = passwordWarningOf(connection, passwordField)
    val title = stringResource(
        when {
            dangerous != null -> R.string.error_dangerous_title
            exception -> R.string.not_secure
            password == R.string.password_not_secure -> password
            else -> titleOf(connection)
        },
    )
    val warns = dangerous != null || exception || password != null || (named && connection == Connection.NotSecure)
    val mark = @Composable {
        IconButton(
            onClick = { open = true },
            modifier = Modifier.testTag("site-security").semantics { if (password == R.string.password_not_secure) liveRegion = LiveRegionMode.Polite },
        ) {
            Icon(
                iconOf(connection),
                if (named) stringResource(R.string.site_and_connection, host, title) else title,
                tint = if (warns) MaterialTheme.colorScheme.error else LocalContentColor.current,
            )
        }
    }
    if (named) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.End),
            tooltip = { PlainTooltip { Text(host, modifier = Modifier.testTag("site-security-tooltip")) } },
            state = rememberTooltipState(),
        ) { mark() }
    } else {
        mark()
    }
    if (open) {
        SiteSecuritySheet(
            host = host,
            url = url,
            connection = connection,
            // An http page of a site on the web: the engine asked for https first, and had to fall back.
            fellBack = connection == Connection.NotSecure && app.jrny.browser.tab.SecureBefore.httpsOriginOf(url.orEmpty()) != null,
            certificate = security?.certificate,
            private = private,
            dangerous = dangerous,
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
    url: String?,
    connection: Connection,
    fellBack: Boolean,
    certificate: java.security.cert.X509Certificate?,
    private: Boolean,
    onSiteSettings: (() -> Unit)?,
    onClearSiteData: (() -> Unit)?,
    onDismiss: () -> Unit,
    dangerous: DangerousSite? = null,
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
            // Before the connection, which can be secure on a site that still steals passwords.
            dangerous?.let { site ->
                Text(
                    stringResource(R.string.error_dangerous_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 16.dp).testTag("site-security-dangerous"),
                )
                Text(
                    stringResource(dangerTextOf(site.danger)),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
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
            if (fellBack) {
                Text(
                    stringResource(R.string.connection_fell_back, host),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp).testTag("site-security-fell-back"),
                )
            }
            certificate?.let { CertificateDetails(it, private) }
            // What the site may use in this Profile, to change without leaving the page. A Private
            // Tab keeps no Site settings.
            val sites = LocalSiteSettings.current
            val origin = remember(url) { url?.let(SiteOrigin::of) }
            if (!private && sites != null && origin != null) SitePermissionsOf(origin, sites)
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

/**
 * Whom the certificate names, who issued it, until when it is valid, the names it is for and its
 * SHA-256 fingerprint, which a Copy button puts on the clipboard, so a person can compare it with
 * the one the site's owner gives, as on a network that may read its traffic (SPEC, "Connection security").
 */
@Composable
private fun CertificateDetails(certificate: java.security.cert.X509Certificate, private: Boolean) {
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
    val authority by produceState<SslCertificate?>(null, certificate) {
        value = withContext(Dispatchers.IO) {
            CertificateFacts.deviceAuthority(certificate, CertificateFacts.installedAuthorities())?.let(::SslCertificate)
        }
    }
    authority?.let { installed ->
        val name = listOf(installed.issuedTo.oName, installed.issuedTo.cName).firstOrNull { it.isNotBlank() }.orEmpty()
        Text(
            stringResource(R.string.certificate_device_authority, name),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("certificate-device-authority"),
        )
    }
    Line(R.string.certificate_valid_until, DateFormat.getLongDateFormat(context).format(certificate.notAfter))
    val names = remember(certificate) { CertificateFacts.names(certificate) }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column { Line(R.string.certificate_names, names.joinToString("\n")) }
    }
    val fingerprint = remember(certificate) { CertificateFacts.sha256(certificate) }
    val label = stringResource(R.string.certificate_fingerprint)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Text(
                    fingerprint,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.testTag("certificate-fingerprint"),
                )
            }
        }
        IconButton(onClick = { Sharing.copyText(context, label, fingerprint, private) }, modifier = Modifier.testTag("certificate-fingerprint-copy")) {
            Icon(JrnyIcons.ContentCopy, stringResource(R.string.copy_certificate_fingerprint))
        }
    }
}

internal fun iconOf(connection: Connection): ImageVector = when (connection) {
    Connection.Secure -> Icons.Filled.Lock
    Connection.PartlySecure -> Icons.Filled.Info
    Connection.NotSecure -> JrnyIcons.NotSecure
}

/**
 * What the address field says of the page's [field] on a page whose [connection] this is:
 * "Not secure" while the page has a password field, and more plainly while the person types in
 * it, or nothing on a page that is secure (SPEC, "Connection security").
 */
internal fun passwordWarningOf(connection: Connection?, field: PasswordField): Int? = when {
    connection != Connection.NotSecure -> null
    field == PasswordField.Typing -> R.string.password_not_secure
    field == PasswordField.Present -> R.string.not_secure
    else -> null
}

internal fun titleOf(connection: Connection): Int = when (connection) {
    Connection.Secure -> R.string.connection_secure
    Connection.PartlySecure -> R.string.connection_partly_secure
    Connection.NotSecure -> R.string.connection_not_secure
}

private fun bodyOf(connection: Connection): Int = when (connection) {
    Connection.Secure -> R.string.connection_secure_body
    Connection.PartlySecure -> R.string.connection_partly_secure_body
    Connection.NotSecure -> R.string.connection_not_secure_body
}
