package app.jrny.browser.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.engine.EngineAge
import app.jrny.browser.engine.UpdateNotice
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A library Okapi ships, as res/raw/open_source.json lists it. [text] names the raw file with its
 * license's text, or is `about:license`, the engine's own page with its license and every notice
 * it carries. The build checks that the list covers every library (`checkLicenses`).
 */
@Serializable
data class OpenSourceComponent(val name: String, val by: String, val license: String, val text: String, val groups: List<String>)

/** Where the privacy policy and the source code are. */
const val PRIVACY_POLICY = "https://cy.my/android-browser/privacy.html"
const val SOURCE_CODE = "https://github.com/cylim/android-browser"

/** What a newer version is said with, or null for any other [notice]. */
@Composable
fun updateText(notice: UpdateNotice): String? = when (notice) {
    is UpdateNotice.Newer -> stringResource(if (notice.newerEngine) R.string.newer_version_engine else R.string.newer_version, notice.version)
    is UpdateNotice.Ready -> stringResource(R.string.update_ready, notice.version)
    is UpdateNotice.Installed -> stringResource(R.string.update_installed, notice.version)
    else -> null
}

/**
 * The end of the settings (SPEC, "Browsing features"): Okapi's version and its engine's, the
 * privacy policy and the source code, which open in a new Tab ([onOpenWeb]), and the open-source
 * licenses, which open in a dialog. Under the versions, "Check for new versions" ([checking],
 * changed with [onChecking]). While a newer version is out or the engine is old ([notice]), it
 * says so, with a way to the newest version. In the GitHub build ([selfUpdate]), "Install new
 * versions" ([installing], changed with [onInstalling]) and the installer's rows (ADR 0020).
 */
@Composable
fun AboutSection(
    version: String,
    onOpenWeb: (String) -> Unit,
    notice: UpdateNotice = UpdateNotice.None,
    checking: Boolean = false,
    /** When the check last had an answer, in milliseconds since 1970, or null. */
    checkedAt: Long? = null,
    onChecking: (Boolean) -> Unit = {},
    selfUpdate: SelfUpdateUi? = null,
    installing: Boolean = false,
    onInstalling: (Boolean) -> Unit = {},
) {
    var licenses by remember { mutableStateOf(false) }
    if (licenses) LicensesDialog(onOpenWeb, onDismiss = { licenses = false })
    SettingsSection(stringResource(R.string.about)) {
        val versions = stringResource(R.string.about_versions, version, org.mozilla.geckoview.BuildConfig.MOZ_APP_VERSION)
        // A Settings search for "version" finds it, as it finds any other row.
        Searchable(stringResource(R.string.about), stringResource(R.string.app_name), versions) {
            Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = PANEL_TEXT_INSET, vertical = 8.dp).testTag("about-version")) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.bodyLarge)
                Text(
                    versions,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val built = EngineAge.builtAt
        when (notice) {
            // Where Okapi downloads it, the installer's rows say it.
            is UpdateNotice.Newer -> if (selfUpdate?.canDownload != true) Link(R.string.get_newest_version, updateText(notice).orEmpty(), "", "about-newer-version") { onOpenWeb(EngineAge.LATEST_RELEASE) }
            is UpdateNotice.Ready, is UpdateNotice.Installed -> Unit
            UpdateNotice.EngineOld -> if (built != null) {
                // Okapi doesn't update itself. Without the check it asks no server: the date is in the app (SPEC, "About").
                val date = remember(built) { DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).format(built.atZone(ZoneId.systemDefault())) }
                Link(R.string.get_newest_version, stringResource(R.string.engine_old, date), "", "about-engine-old") { onOpenWeb(EngineAge.LATEST_RELEASE) }
            }
            UpdateNotice.None -> Unit
        }
        // Turned on, it says that it ran and what it found, so the person knows it works.
        val explanation = stringResource(R.string.check_for_new_versions_explanation)
        val checked = checkedAt?.takeIf { checking && notice !is UpdateNotice.Newer && notice !is UpdateNotice.Ready }?.let { at ->
            val date = remember(at) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(java.time.Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())) }
            stringResource(R.string.checked_no_newer_version, date)
        }
        // Searched as About's version row and "Install new versions" are, so it shows only with them.
        if (selfUpdate != null) Searchable(stringResource(R.string.about), stringResource(R.string.app_name), versions, stringResource(R.string.install_updates)) { SelfUpdateRows(selfUpdate, notice, onOpenWeb) }
        Toggle(R.string.check_for_new_versions, if (checked != null) "$explanation\n$checked" else explanation, checking, "setting-check-for-updates", onChange = onChecking)
        when {
            selfUpdate == null -> Unit
            selfUpdate.managedBy != null -> ManagedByRow(selfUpdate.managedBy)
            else -> Toggle(R.string.install_updates, stringResource(R.string.install_updates_explanation), installing, "setting-install-updates", onChange = onInstalling)
        }
        Link(R.string.privacy_policy, stringResource(R.string.privacy_policy_explanation), "", "about-privacy") { onOpenWeb(PRIVACY_POLICY) }
        Link(R.string.source_code, stringResource(R.string.source_code_explanation), "", "about-source") { onOpenWeb(SOURCE_CODE) }
        Link(R.string.open_source_licenses, stringResource(R.string.open_source_licenses_explanation), "", "about-licenses") { licenses = true }
    }
}

/** Every library Okapi ships, with its license. Choosing one shows that license's text. */
@Composable
private fun LicensesDialog(onOpenWeb: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val components = remember { openSourceComponents(context) }
    var shown by remember { mutableStateOf<OpenSourceComponent?>(null) }
    val text = shown
    if (text != null) {
        AlertDialog(
            onDismissRequest = { shown = null },
            modifier = Modifier.testTag("license-text"),
            title = { Text(text.license) },
            text = {
                val body = remember(text) { licenseText(context, text.text) }
                Text(
                    body,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = { TextButton(onClick = { shown = null }) { Text(stringResource(R.string.close)) } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("licenses-dialog"),
        title = { Text(stringResource(R.string.open_source_licenses)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                components.forEach { component ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button) {
                                if (component.text.startsWith("about:")) {
                                    onDismiss()
                                    onOpenWeb(component.text)
                                } else {
                                    shown = component
                                }
                            }
                            .padding(vertical = 8.dp)
                            .testTag("license-${component.name}"),
                    ) {
                        Text(component.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.license_by, component.by, component.license),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

private val json = Json { ignoreUnknownKeys = true }

fun openSourceComponents(context: Context): List<OpenSourceComponent> =
    json.decodeFromString(context.resources.openRawResource(R.raw.open_source).use { it.readBytes().decodeToString() })

/** Named here, not looked up by name, so the release build's resource shrinking keeps them. */
private val LICENSE_TEXTS = mapOf("license_apache_2_0" to R.raw.license_apache_2_0, "license_gpl_3_0" to R.raw.license_gpl_3_0)

private fun licenseText(context: Context, name: String): String =
    LICENSE_TEXTS[name]?.let { id -> context.resources.openRawResource(id).use { it.readBytes().decodeToString() } }.orEmpty()
