package app.jrny.browser.ui

import android.icu.text.ListFormatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.site.SiteSetting

/** The permissions Settings can refuse to every site, in the order the site's own settings list them. */
internal val DEFAULT_PERMISSIONS = listOf(SiteSetting.Notifications, SiteSetting.Location, SiteSetting.Camera, SiteSetting.Microphone, SiteSetting.ProtectedContent, SiteSetting.PersistentStorage)

@Composable
private fun permissionLabel(setting: SiteSetting): String = stringResource(
    when (setting) {
        SiteSetting.Notifications -> R.string.site_setting_notifications
        SiteSetting.Location -> R.string.site_setting_location
        SiteSetting.Camera -> R.string.site_setting_camera
        SiteSetting.ProtectedContent -> R.string.site_setting_protected_content
        SiteSetting.PersistentStorage -> R.string.site_setting_persistent_storage
        else -> R.string.site_setting_microphone
    },
)

/** The name of each permission Settings can refuse, which the Settings search finds its row by. */
@Composable
internal fun permissionLabels(): List<String> = DEFAULT_PERMISSIONS.map { permissionLabel(it) }

/** What Settings' row says of [blocked]: that sites ask, or which permissions they are refused. */
@Composable
internal fun sitePermissionsSummary(blocked: Set<SiteSetting>): String {
    val names = DEFAULT_PERMISSIONS.filter { it in blocked }.map { permissionLabel(it) }
    if (names.isEmpty()) return stringResource(R.string.site_permissions_all_ask)
    val locale = LocalConfiguration.current.locales[0]
    return stringResource(R.string.site_permissions_blocked, ListFormatter.getInstance(locale).format(names))
}

/**
 * Chooses the permissions every site without its own answer is refused without being asked, in
 * every Profile (SPEC, "Site permissions and Site settings"). A tick takes effect at once.
 */
@Composable
internal fun SitePermissionsDialog(blocked: Set<SiteSetting>, onChange: (Set<SiteSetting>) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("site-permissions-dialog"),
        title = { Text(stringResource(R.string.site_permissions)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.site_permissions_explanation), style = MaterialTheme.typography.bodyMedium)
                Column(Modifier.padding(top = 8.dp)) {
                    DEFAULT_PERMISSIONS.forEach { setting ->
                        val refused = setting in blocked
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .leftOutOfAutofill().toggleable(value = refused, role = Role.Checkbox) { onChange(if (it) blocked + setting else blocked - setting) }
                                .testTag("site-permissions-${setting.key}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Checkbox(checked = refused, onCheckedChange = null)
                            // Each row says what its tick does, so a tick can't read as "allowed".
                            Column {
                                Text(permissionLabel(setting))
                                Text(
                                    stringResource(if (refused) R.string.site_permission_refused else R.string.site_permissions_all_ask),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (refused) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("site-permissions-${setting.key}-state"),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.done)) } },
    )
}
