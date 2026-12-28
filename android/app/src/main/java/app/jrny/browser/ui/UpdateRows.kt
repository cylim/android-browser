package app.jrny.browser.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.engine.EngineAge
import app.jrny.browser.engine.UpdateNotice
import app.jrny.browser.update.UpdateFailure
import app.jrny.browser.update.UpdateState

/**
 * Okapi's installer of its own new versions as the screen sees it (ADR 0020), in the GitHub
 * build only. [canDownload] while "Install new versions" is on and the release list named a newer
 * version with a file for this build, of [size] bytes.
 */
class SelfUpdateUi(
    val state: UpdateState = UpdateState.Idle,
    /** The store that installed this copy and updates it, by name, or null when Okapi may. */
    val managedBy: String? = null,
    val canDownload: Boolean = false,
    val size: Long = 0,
    val download: () -> Unit = {},
    val cancel: () -> Unit = {},
    val install: () -> Unit = {},
    /** Whether Android lets Okapi ask to install apps already. */
    val mayInstallApps: () -> Boolean = { true },
)

/**
 * Installs the version that is ready, after saying what Android asks next while Android doesn't
 * let Okapi install apps yet: then Android's own screen comes, which asks to allow it, and then
 * the one that asks to install. Returns what "Install" does.
 */
@Composable
fun rememberInstaller(ui: SelfUpdateUi?): () -> Unit {
    var explain by remember { mutableStateOf(false) }
    if (explain && ui != null) {
        AlertDialog(
            onDismissRequest = { explain = false },
            modifier = Modifier.testTag("update-permission-dialog"),
            title = { Text(stringResource(R.string.update_permission_title)) },
            text = { Text(stringResource(R.string.update_permission_text)) },
            confirmButton = {
                TextButton(onClick = { explain = false; ui.install() }, modifier = Modifier.heightIn(min = 48.dp).testTag("update-permission-continue")) {
                    Text(stringResource(R.string.update_permission_continue))
                }
            },
            dismissButton = {
                TextButton(onClick = { explain = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    return {
        if (ui != null) {
            if (ui.state is UpdateState.Ready && !ui.mayInstallApps()) explain = true else ui.install()
        }
    }
}

/**
 * About's rows for the installer (SPEC, "About"): a newer version to download, its progress with
 * Cancel, the version that is ready with Install, Android's question, or why it wasn't installed.
 */
@Composable
fun SelfUpdateRows(ui: SelfUpdateUi, notice: UpdateNotice, onOpenWeb: (String) -> Unit) {
    val install = rememberInstaller(ui)
    val context = LocalContext.current
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    when (val state = ui.state) {
        UpdateState.Idle -> if (notice is UpdateNotice.Newer && ui.canDownload) {
            UpdateRow(updateText(notice).orEmpty(), stringResource(R.string.update_download_size, size(ui.size)), stringResource(R.string.download), "about-update-download", onClick = ui.download)
        }
        is UpdateState.Downloading -> UpdateRow(
            stringResource(R.string.update_downloading, state.version, size(state.done), size(state.total)),
            null,
            stringResource(R.string.cancel),
            "about-update-downloading",
            progress = if (state.total > 0) state.done.toFloat() / state.total else 0f,
            onClick = ui.cancel,
        )
        is UpdateState.Ready -> UpdateRow(stringResource(R.string.update_ready, state.version), null, stringResource(R.string.update_install), "about-update-ready", onClick = install)
        // About shows the version this copy is: the bar at start says it was installed.
        is UpdateState.Installed -> Unit
        is UpdateState.Confirming -> UpdateRow(stringResource(R.string.update_confirming, state.version), null, stringResource(R.string.update_install), "about-update-confirming", onClick = install)
        is UpdateState.Failed -> {
            val text = when (state.why) {
                UpdateFailure.Network -> stringResource(R.string.update_failed_network, state.version)
                UpdateFailure.NoRoom -> stringResource(R.string.update_failed_room, state.version, size(state.needed))
                UpdateFailure.NotInstallable -> stringResource(R.string.update_failed_check, state.version)
                UpdateFailure.Declined -> stringResource(R.string.update_failed_declined, state.version)
                UpdateFailure.Android -> stringResource(R.string.update_failed_android, state.version)
            }
            // A file that failed Okapi's checks isn't downloaded again: the release on GitHub is the way on.
            if (state.why == UpdateFailure.NotInstallable || !ui.canDownload) {
                UpdateRow(text, null, stringResource(R.string.get_newest_version), "about-update-failed") { onOpenWeb(EngineAge.LATEST_RELEASE) }
            } else {
                UpdateRow(text, null, stringResource(R.string.error_try_again), "about-update-failed", onClick = ui.download)
            }
        }
    }
}

/**
 * A row that says what the installer does, with one action under it, at the end: under, not
 * beside, so neither is cut at a large text size.
 */
@Composable
private fun UpdateRow(text: String, detail: String?, action: String, tag: String, progress: Float? = null, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(start = PANEL_TEXT_INSET, end = 8.dp, top = 8.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Read out as it changes, so a screen reader hears the download end.
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(end = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
        if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp))
        if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp, end = 8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-action")) { Text(action) }
        }
    }
}

/** Says which store updates this copy, in place of "Install new versions". */
@Composable
fun ManagedByRow(store: String) {
    Text(
        stringResource(R.string.install_updates_managed, store),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = PANEL_TEXT_INSET, vertical = 8.dp).testTag("about-update-managed"),
    )
}
